package ua.zentix.incoming;

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.model.FuelFireball;
import ua.zentix.incoming.nuclear.model.PulseIgnition;
import ua.zentix.incoming.registry.ModTags;
import ua.zentix.incoming.util.Air;
import ua.zentix.incoming.util.Stability;

/** Fuel pulse traversal from the original Craters ignition queue, without chunk tickets. */
final class FuelPulse {
    private static final Direction[] DIRECTIONS = Direction.values();
    static final int FIREBALL_CELLS = 40_000, PORTION = 256;

    private final Vec3 pos;
    private final double ballKg;
    /** Ball path calculated in first work unit when world wind matches visible ball. */
    private FuelFireball.Sweep ball;
    /** Air-cell exposure calculated once on traversal insertion. */
    private final Long2DoubleOpenHashMap pulse = new Long2DoubleOpenHashMap();
    private final LongOpenHashSet seen = new LongOpenHashSet();
    /** Fuel-block decision: ignition (once per block), whether fire already placed. */
    private final Long2BooleanOpenHashMap burns = new Long2BooleanOpenHashMap();
    private final LongOpenHashSet lit = new LongOpenHashSet();
    /** Near-to-far by air distance ({@link #FIREBALL_CELLS}). */
    private final LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
    /** Starting cell height: below it traversal runs even above column ceilings ({@link #ceiling}). */
    private int startY;
    /** Column traversal ceiling ({@link #ceiling}). */
    private final Long2IntOpenHashMap tops = new Long2IntOpenHashMap();
    private int cells;

    FuelPulse(Vec3 pos, double fuelKg) {
        this.pos = pos;
        this.ballKg = FuelFireball.ballKg(fuelKg);
    }

    boolean step(ServerLevel level) {
        if (ball == null) start(level);
        else portion(level);
        return !queue.isEmpty() && cells < FIREBALL_CELLS;
    }

    private int start(ServerLevel level) {
        Air air = Air.of(level);
        double alpha = Stability.alpha(air.stability()), u = air.wind().at(10, alpha);
        ball = FuelFireball.Sweep.of(ballKg, 0, u * air.wind().x(), u * air.wind().z(), alpha);
        BlockPos start = BlockPos.containing(pos);
        if (!FuelFires.ready(level, start)) return 0;
        if (!passes(level, start, level.getBlockState(start))) start = start.above();
        startY = start.getY();
        seen.add(start.asLong());
        pulse.put(start.asLong(), exposure(ball, pos, start));
        queue.enqueue(start.asLong());
        return portion(level);
    }

    /** Traverse up to {@link #PORTION} cells; return count. */
    private int portion(ServerLevel level) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos n = new BlockPos.MutableBlockPos();
        int done = 0;
        while (!queue.isEmpty() && cells < FIREBALL_CELLS && done < PORTION) {
            p.set(queue.dequeueLong());
            if (!level.isInWorldBounds(p) || !FuelFires.ready(level, p)) continue;
            BlockState here = level.getBlockState(p);
            if (!passes(level, p, here)) continue;
            cells++;
            done++;
            double q = pulse.get(p.asLong());
            for (Direction dir : DIRECTIONS) {
                n.setWithOffset(p, dir);
                if (!FuelFires.ready(level, n)) continue;
                BlockState s = level.getBlockState(n);
                if (s.ignitedByLava() || s.is(ModTags.PULSE_GRASS) || s.is(ModTags.PULSE_PAPER) || s.is(ModTags.PULSE_FABRIC) || s.is(ModTags.PULSE_LEAVES)) {
                    long key = n.asLong();
                    if (!burns.containsKey(key)) {
                        double share = PulseIgnition.share(q, fuel(s));
                        burns.put(key, share > 0 && level.getRandom().nextDouble() < share);
                    }
                    if (burns.get(key) && !lit.contains(key) && light(level, p, here, n.immutable(), s, dir)) lit.add(key);
                }
                if (seen.add(n.asLong())) {
                    if (n.getY() > startY && n.getY() > ceiling(level, n.getX(), n.getZ())) continue;
                    double qn = exposure(ball, pos, n);
                    if (qn < PulseIgnition.FLOOR) continue;
                    pulse.put(n.asLong(), qn);
                    queue.enqueue(n.asLong());
                }
            }
        }
        return done;
    }

    /**
     * Above column/neighbors' highest block ({@link Heightmap.Types#MOTION_BLOCKING}, leaves included), air
     * touches no face; do not traverse there. Missile ball rises 26 m, sky above has hundreds of thousands of
     * cells above {@link PulseIgnition#FLOOR} but no fuel. Air connectivity remains: strip over wall top,
     * down wall into yard/window. At/below burst height include all ({@link #startY}), otherwise airburst
     * over roof hole disconnected from ground below (review #467).
     */
    private int ceiling(ServerLevel level, int x, int z) {
        long key = (long) x << 32 | (z & 0xFFFFFFFFL);
        int known = tops.getOrDefault(key, Integer.MIN_VALUE);
        if (known != Integer.MIN_VALUE) return known;
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        for (Direction d : Direction.Plane.HORIZONTAL) top = Math.max(top, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x + d.getStepX(), z + d.getStepZ()));
        tops.put(key, top);
        return top;
    }

    private static double exposure(FuelFireball.Sweep ball, Vec3 pos, BlockPos at) {
        return ball.exposure(at.getX() + 0.5 - pos.x, at.getY() + 0.5 - pos.y, at.getZ() + 0.5 - pos.z);
    }

    /** The four thin fuel classes are supplied by datapack tags. */
    static PulseIgnition.Fuel fuel(BlockState s) {
        if (s.is(ModTags.PULSE_LEAVES)) return PulseIgnition.Fuel.LEAVES;
        if (s.is(ModTags.PULSE_PAPER)) return PulseIgnition.Fuel.PAPER;
        if (s.is(ModTags.PULSE_GRASS)) return PulseIgnition.Fuel.GRASS;
        if (s.is(ModTags.PULSE_FABRIC)) return PulseIgnition.Fuel.FABRIC;
        return PulseIgnition.Fuel.SOLID;
    }

    private static boolean light(ServerLevel level, BlockPos air, BlockState here, BlockPos fuel, BlockState s, Direction dir) {
        // Shapeless plant (grass, flowers, crops, sugar cane): vanilla-style fire in place.
        if (s.getCollisionShape(level, fuel).isEmpty() && s.getFluidState().isEmpty()) return FuelFires.igniteIn(level, fuel);
        if (!here.isAir()) return false;
        BlockPos below = air.below();
        if (dir != Direction.DOWN && level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) return false;
        return FuelFires.igniteIn(level, air.immutable());
    }

    private static boolean passes(ServerLevel level, BlockPos p, BlockState s) {
        return s.isAir() || s.getCollisionShape(level, p).isEmpty() && s.getFluidState().isEmpty();
    }
}
