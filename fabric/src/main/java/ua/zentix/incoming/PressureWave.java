package ua.zentix.incoming;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import ua.zentix.incoming.nuclear.model.BlastDamage;
import ua.zentix.incoming.nuclear.model.BlastModel;
import ua.zentix.incoming.nuclear.world.BlockResponse;
import ua.zentix.incoming.registry.ModTags;
import ua.zentix.incoming.util.Terrain;

/** Charge rays and enclosed gas from StagedExplosion, restricted to ready terrain. */
final class PressureWave implements BlastBody.Wave {
    private final long waveId;
    private Room room;
    private static final Direction[] DIRECTIONS = Direction.values();
    private final double charge, breakReach;
    private final Vec3 centre;
    private final SlabBreach.Origin breach;
    private final LongArrayList breachPath = new LongArrayList();
    private int nextRay;
    private final LinkedHashMap<BlockPos, Block> selected;

    PressureWave(ServerLevel level, Vec3 point, Vec3 axis, double charge, long waveId, LinkedHashMap<BlockPos, Block> selected) {
        this.charge = charge;
        this.waveId = waveId;
        this.selected = selected;
        breakReach = breakReach(charge);
        breach = SlabBreach.locate(level, point, charge, SlabBreach.Placement.SURFACE, axis);
        centre = breach == null ? point : breach.at();
    }

    private void choose(ServerLevel level, BlockPos p) {
        selected.putIfAbsent(p, level.getBlockState(p).getBlock());
    }

    private static boolean protectedCell(ServerLevel level, BlockPos p, BlockState s) {
        return s.getBlock().getExplosionResistance() >= BLAST_PROOF || BunkerPath.protectedBlock(level, p, s);
    }

    private static final double[] RAY_X, RAY_Y, RAY_Z;

    static {
        List<double[]> dirs = new ArrayList<>(1352);
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int l = 0; l < 16; l++) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (double) ((float) j / 15.0F * 2.0F - 1.0F);
                        double d1 = (double) ((float) k / 15.0F * 2.0F - 1.0F);
                        double d2 = (double) ((float) l / 15.0F * 2.0F - 1.0F);
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        dirs.add(new double[]{d0 / d3, d1 / d3, d2 / d3});
                    }
                }
            }
        }
        RAY_X = new double[dirs.size()];
        RAY_Y = new double[dirs.size()];
        RAY_Z = new double[dirs.size()];
        for (int i = 0; i < dirs.size(); i++) {
            RAY_X[i] = dirs.get(i)[0];
            RAY_Y[i] = dirs.get(i)[1];
            RAY_Z[i] = dirs.get(i)[2];
        }
    }

    static int rays() {
        return RAY_X.length;
    }

    static final int ROOM_CELLS = 4000;
    /** Vanilla-blast-resistant blocks (obsidian 1200, protected mod blocks) stop wave. */
    private static final float BLAST_PROOF = 1200;
    /** Ray step, blocks, like vanilla. */
    private static final double STEP = 0.3;

    /** Maximum reach where {@code tntKg} charge wave breaks anything: weakest block at lowest jitter, blocks. */
    static double breakReach(double tntKg) {
        return reachFor(BlockResponse.FRAGILE_PSI, tntKg) + 1;
    }

    /** Charge wave body reach: glass-fragment threshold ({@code BlastBody}: no injury below), blocks. */
    static double hitReach(double tntKg) {
        return BlastModel.rangeForSurfaceOverpressure(BlastModel.kpa(BlockResponse.FRAGILE_PSI), tntKg);
    }

    /** Open-field break reach for {@code psi} threshold at lowest jitter, blocks. */
    static double reachFor(double psi, double tntKg) {
        double pc = BlastModel.kpa(psi);
        double lo = 0.05, hi = 1e4;
        if (!breaksOpen(lo, tntKg, pc)) return 0;
        for (int i = 0; i < 60; i++) {
            double m = Math.sqrt(lo * hi);
            if (breaksOpen(m, tntKg, pc)) lo = m;
            else hi = m;
        }
        return lo;
    }

    /** Like {@code BlockResponse.breaksAt} at lowest jitter: divide pressure/impulse by {@code JITTER_MIN}. */
    private static boolean breaksOpen(double r, double tntKg, double pcKpa) {
        double j = BlockResponse.JITTER_MIN;
        return BlastDamage.breaks(BlastModel.surfaceOverpressureKpa(r, tntKg) / j, BlastModel.chemicalImpulse(r, tntKg, true) / j, pcKpa);
    }

    boolean rays(ServerLevel level) {
        int end = Math.min(rays(), nextRay + 128);
        boolean[] liquid = new boolean[1];
        for (int r = nextRay; r < end; r++) {
            double dx = RAY_X[r], dy = RAY_Y[r], dz = RAY_Z[r];
            // Into a contacted solid the contact-breach law applies. Starting an air wave there would bypass the
            // entire slab thickness (and remove a metre of concrete for a sub-metre Lancet charge).
            if (breach == null || !breach.inward(dx, dy, dz))
                wave(level, centre, dx, dy, dz, 0, 1, Long.MIN_VALUE);
            // Breach: ray into contacted obstacle; reaching void removes traversed blocks, wave continues
            // into void.
            if (breach == null || !breach.inward(dx, dy, dz)) continue;
            liquid[0] = false;
            double out = SlabBreach.march(level, breach, dx, dy, dz, breachPath, liquid);
            if (out < 0) continue;
            for (int i = 0; i < breachPath.size(); i++) {
                choose(level, BlockPos.of(breachPath.getLong(i)));
            }
            // Approximation: wave beyond breach as open field at same center distance (breach energy
            // not deducted), upper estimate behind slab.
            if (!liquid[0]) wave(level, breach.at(), dx, dy, dz, out, 1, breachPath.getLong(breachPath.size() - 1));
        }
        nextRay = end;
        return nextRay == rays();
    }

    /**
     * Wave from {@code from} along {@code (dx, dy, dz)} starting at {@code d0}: Kinney–Graham at charge-center
     * distance, {@code share} fraction; {@code last} already traversed, leave alone.
     */
    private void wave(ServerLevel level, Vec3 from, double dx, double dy, double dz, double d0, double share, long last) {
        for (double d = d0; d <= breakReach; d += STEP) {
            double x = from.x + dx * d, y = from.y + dy * d, z = from.z + dz * d;
            BlockPos pos = BlockPos.containing(x, y, z);
            long key = pos.asLong();
            if (key == last) {
                continue;
            }
            last = key;
            if (!Terrain.ready(level, pos)) break;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            if (state.getBlock() instanceof LiquidBlock || protectedCell(level, pos, state)) break;
            BlockResponse response = BlockResponse.of(state);
            if (response.kind() == BlockResponse.Kind.NONE || response.kind() == BlockResponse.Kind.GROUND) break;
            double range = Math.max(0.25, from == centre ? d : Math.sqrt((x - centre.x) * (x - centre.x) + (y - centre.y) * (y - centre.y)
                    + (z - centre.z) * (z - centre.z)));
            double psi = BlastModel.psi(BlastModel.surfaceOverpressureKpa(range, charge)) * share;
            double impulse = BlastModel.chemicalImpulse(range, charge, true) * share;
            int seed = Mth.murmurHash3Mixer(Long.hashCode(key));
            boolean breaks = response.breaksAt(psi, impulse, seed);
            // Shapeless grass/flowers/crops/torches have no mass in wave path: broken or not,
            // wave passes without loss.
            boolean massless = state.getCollisionShape(level, pos).isEmpty();
            Direction entry = SlabBreach.exitFace(pos, new Vec3(x, y, z), new Vec3(-dx, -dy, -dz));
            if (!massless && (entry == null || SurfaceBlocks.backed(level, pos, entry))) break;
            if (breaks) choose(level, pos);
            if (massless) continue;
            if (!breaks) break;
            share *= response.passes(psi, impulse, seed);
            if (share < 1e-3) break;
        }
    }

    void gas(ServerLevel level) {
        room = Room.find(level, centre, selected.keySet());
        if (room != null) {
            double kpa = BlastDamage.quasiStaticKpa(charge, room.cells().size());
            room = new Room(room.cells(), room.walls(), room.vents(), kpa);
            double seconds = BlastDamage.ventSeconds(room.cells().size(), room.vents());
            double psi = BlastModel.psi(kpa), impulse = Double.isInfinite(seconds) ? Double.MAX_VALUE : kpa * 1000 * seconds;
            for (BlockPos p : room.walls()) {
                BlockState s = level.getBlockState(p);
                BlockResponse response = BlockResponse.of(s);
                if (response.kind() == BlockResponse.Kind.NONE || response.kind() == BlockResponse.Kind.GROUND) continue;
                // Gas loads a wall normally from every adjacent room cell. The vector from the charge is not that
                // normal (a tall wall above a floor-level charge must not be mistaken for a backed horizontal slab).
                boolean free = false;
                for (Direction dir : DIRECTIONS) {
                    if (room.cells().contains(p.relative(dir).asLong()) && !SurfaceBlocks.backed(level, p, dir)) {
                        free = true;
                        break;
                    }
                }
                if (!free) continue;
                if (protectedCell(level, p, s)) continue;
                if (response.breaksAt(psi, impulse, Mth.murmurHash3Mixer(Long.hashCode(p.asLong())))) choose(level, p);
            }
        }
    }

    record Room(LongOpenHashSet cells, List<BlockPos> walls, int vents, double kpa) {
        boolean contains(BlockPos pos) { return cells.contains(pos.asLong()); }

        /**
         * Enclosure at {@code centre}; null if air extends beyond {@link #ROOM_CELLS} (outdoors) or into unready
         * chunk.
         */
        @Nullable
        static Room find(ServerLevel level, Vec3 centre, Set<BlockPos> broken) {
            LongOpenHashSet seen = new LongOpenHashSet();
            LongOpenHashSet cells = new LongOpenHashSet();
            LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
            List<BlockPos> walls = new ArrayList<>();
            int vents = 0;
            BlockPos start = BlockPos.containing(centre);
            seen.add(start.asLong());
            queue.enqueue(start.asLong());
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            boolean first = true;
            while (!queue.isEmpty()) {
                p.set(queue.dequeueLong());
                if (!Terrain.ready(level, p)) return null;
                BlockState s = level.getBlockState(p);
                // Charge bursts at struck surface: center block counts as room air too.
                if (!first && !passes(level, p, s)) {
                    BlockPos wall = p.immutable();
                    walls.add(wall);
                    if (broken.contains(wall) || vent(s)) vents++;
                    continue;
                }
                first = false;
                cells.add(p.asLong());
                if (cells.size() > ROOM_CELLS) return null;
                for (Direction dir : DIRECTIONS) {
                    long n = BlockPos.offset(p.asLong(), dir);
                    if (seen.add(n)) queue.enqueue(n);
                }
            }
            return new Room(cells, walls, vents, 0);
        }

        private static boolean passes(ServerLevel level, BlockPos p, BlockState s) {
            return s.isAir() || s.getCollisionShape(level, p).isEmpty();
        }

        /** Vent: glass/fragile (first broken at 0.8 psi), wooden doors/trapdoors. */
        private static boolean vent(BlockState s) {
            return s.is(ModTags.SHATTERS) || BlockResponse.of(s).thresholdPsi() <= BlockResponse.FRAGILE_PSI
                    || s.is(BlockTags.WOODEN_DOORS) || s.is(BlockTags.WOODEN_TRAPDOORS);
        }

    }

    @Override
    public Vec3 centre() {
        return centre;
    }

    /** Open-field wave, at least charge-room gas pressure indoors. */
    @Override
    public double overpressureKpa(Vec3 p) {
        double free = BlastModel.surfaceOverpressureKpa(p.distanceTo(centre), charge);
        return room != null && room.contains(BlockPos.containing(p)) ? Math.max(free, room.kpa()) : free;
    }

    @Override
    public double dynamicPressureKpa(Vec3 p) {
        return BlastModel.dynamicPressureKpa(BlastModel.surfaceOverpressureKpa(p.distanceTo(centre), charge));
    }

    @Override
    public double windSpeed(Vec3 p) {
        return BlastModel.windSpeed(BlastModel.surfaceOverpressureKpa(p.distanceTo(centre), charge));
    }

    @Override
    public double phaseSeconds(Vec3 p) {
        return BlastModel.chemicalPhaseSeconds(p.distanceTo(centre), charge, true);
    }

    @Override
    public double hitKpa() {
        return BlastModel.kpa(BlockResponse.FRAGILE_PSI);
    }

    @Override
    public boolean wind(ServerLevel level, LivingEntity e) {
        return FireGrad.loaded(level, airOrigin(), e.position(), 2) && ServerExplosion.getSeenPercent(airOrigin(), e) > 0;
    }

    @Override
    public boolean reaches(ServerLevel level, LivingEntity e) {
        return room != null && (room.contains(e.blockPosition()) || room.contains(BlockPos.containing(e.getEyePosition())));
    }

    @Override
    public long id() {
        return waveId;
    }

    @Override
    public String damage() {
        return "strike";
    }

    /** A point just outside the contacted face; vanilla clipping treats a start exactly on a solid face as inside. */
    private Vec3 airOrigin() {
        return breach != null && breach.open() != null ? centre.add(breach.open().scale(1e-5)) : centre;
    }
}
