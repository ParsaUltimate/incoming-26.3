package ua.zentix.incoming;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import ua.zentix.incoming.nuclear.model.BlastInjury;
import ua.zentix.incoming.nuclear.model.BlastModel;
import ua.zentix.incoming.nuclear.world.BlockResponse;
import ua.zentix.incoming.registry.ModTags;
import ua.zentix.incoming.util.Terrain;

/** Shared lung, throw, reflection and window injury model. All obstacle queries stop at unloaded cells. */
final class BlastBody {
    /** {@code Direction.values()} copies its array on every call; loops over neighbours read this one. */
    private static final net.minecraft.core.Direction[] DIRECTIONS = net.minecraft.core.Direction.values();
    /** Maximum air cells searched from the body for sky: none found — body is enclosed. */
    private static final int AIR_CELLS = 2048;
    /** Window fragment reach to the body, blocks (table 12.43: 2–4 m from window). */
    static final double GLASS_REACH = 4;
    /**
     * Allowed horizontal body movement by front arrival from the remembered wall/window position ({@link Before}), blocks:
     * wall directly behind — half a block changes it; window up to {@link #GLASS_REACH} ahead — two blocks do not.
     * Beyond that, use the current world.
     */
    private static final double WALL_DRIFT = 0.5, GLASS_DRIFT = 2;
    /**
     * Maximum in-game throw speed, blocks/tick: vanilla rolls back a player moved over 10 per tick; 6 is 120 m/s,
     * certainly fatal (solid impact from 42 m/s).
     */
    private static final double MAX_THROW = 6;
    /** Throw hop, blocks/tick: tumbling lifts the body but no higher than a jump — no fall damage. */
    private static final double HOP = 0.42;

    private BlastBody() {}

    public interface Wave {
        Vec3 centre();

        /** Front overpressure, kPa. */
        double overpressureKpa(Vec3 p);

        /** Dynamic pressure along the ground, kPa. */
        double dynamicPressureKpa(Vec3 p);

        /** Post-front wind, m/s. */
        double windSpeed(Vec3 p);

        /** Positive phase, s. */
        double phaseSeconds(Vec3 p);

        /** Below this strength the wave does not hit the body, kPa. */
        double hitKpa();

        /** Body in post-front wind: open to the wave — thrown. */
        boolean wind(ServerLevel level, LivingEntity e);

        /** Pressure reaches the body even without wind (air through openings). */
        boolean reaches(ServerLevel level, LivingEntity e);

        /** Wave number for body randomness ({@link #fate}). */
        long id();

        /** Damage type. */
        String damage();
    }

    /**
     * Window and wall near the body at {@code at}, as the front found them: wall directly behind (reflection) and glass
     * between body and blast within {@link #GLASS_REACH}.
     *
     * @param drift horizontal blocks the body moved from {@code at} by front arrival
     */
    public record Before(Vec3 at, boolean backed, boolean glass, double drift) {
        /** Body at {@code now} when the front arrives. */
        public Before drifted(Vec3 now) {
            return new Before(at, backed, glass, Math.max(drift, Math.hypot(now.x - at.x, now.z - at.z)));
        }
    }

    /**
     * What the wave does to the body.
     *
     * @param throwSpeed throw speed, m/s (0 — no throw)
     * @param wind       body in post-front wind (open sky, under crown or seeing the ball)
     */
    public record Wound(double death, double injury, double throwSpeed, Vec3 away, boolean wind) {}

    /** Conventional charge: remember glass and reflection before its outward sweep removes nearer blocks. */
    public static Before before(ServerLevel level, Wave wave, LivingEntity e) {
        return new Before(e.position(), wallBehind(level, wave.centre(), e), windowAhead(level, wave.centre(), e), 0);
    }

    private static boolean wallBehind(ServerLevel level, Vec3 centre, LivingEntity e) {
        return march(level, mid(e), away(centre, e), e.getBbWidth() * 0.5 + 0.5, BlastBody::solid) >= 0;
    }

    private static boolean windowAhead(ServerLevel level, Vec3 centre, LivingEntity e) {
        Vec3 eye = e.getEyePosition();
        return march(level, eye, centre.subtract(eye).normalize(), GLASS_REACH, BlastBody::glass) >= 0;
    }

    public static boolean hit(ServerLevel level, Wave wave, LivingEntity e, @Nullable Entity owner, @Nullable Before before) {
        Wound w = wound(level, wave, e, before);
        if (w == null) return false;
        harm(level, wave, e, owner, w.death(), w.injury(), fate(e, wave.id()));
        double v = Math.min(MAX_THROW, w.throwSpeed() / 20);
        if (v > 0) {
            e.push(w.away().x * v, Math.min(HOP, 0.25 * v), w.away().z * v);
            if (e instanceof ServerPlayer player) player.connection.send(new ClientboundSetEntityMotionPacket(e));
        }

        return w.wind();
    }

    /** What wave {@code d} will do to the body; null — will not reach it. */
    @Nullable
    public static Wound wound(ServerLevel level, Wave d, LivingEntity e, @Nullable Before before) {
        double kpa = d.overpressureKpa(e.position());
        if (kpa < d.hitKpa()) return null;
        boolean wind = d.wind(level, e);
        if (!wind && !d.reaches(level, e)) return null;
        Vec3 away = away(d.centre(), e), mid = mid(e);
        double radius = e.getBbWidth() * 0.5;
        Vec3 look = e.getLookAngle();
        double flat = Math.hypot(look.x, look.z);
        double facing = flat < 1e-6 ? 0 : -(look.x * away.x + look.z * away.z) / flat;
        boolean backed = before != null && before.drift() <= WALL_DRIFT ? before.backed() : wallBehind(level, d.centre(), e);
        double eff = BlastInjury.effectiveKpa(kpa, d.dynamicPressureKpa(e.position()), backed, facing);
        double drag = wind ? BlastInjury.HUMAN_DRAG_PER_KG * BlastInjury.HUMAN_WIDTH / Math.max(0.1, e.getBbWidth())
                * (1 - e.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE)) : 0;
        BlastInjury.Throw t = BlastInjury.thrown(kpa, d.windSpeed(e.position()), d.phaseSeconds(e.position()), drag);
        // impact against the first solid object on the body's path, at speed gained by then; none — ground tumbling
        double wall = t.peak() > 0 ? march(level, mid, away, radius + t.stop(), BlastBody::solid) : -1;
        double impact = wall >= 0 ? t.speedAfter(Math.max(0, wall - radius)) : 0;
        boolean glass = BlastModel.psi(kpa) >= BlockResponse.FRAGILE_PSI
                && (before != null && before.drift() <= GLASS_DRIFT ? before.glass() : windowAhead(level, d.centre(), e));
        double death = BlastInjury.any(BlastInjury.lungDeath(eff),
                wall >= 0 ? BlastInjury.impactDeath(impact) : BlastInjury.tumbleDeath(t.peak()));
        double injury = BlastInjury.any(BlastInjury.lungInjury(eff),
                wall >= 0 ? BlastInjury.impactInjury(impact) : BlastInjury.tumbleInjury(t.peak()),
                glass ? BlastInjury.glassInjury(kpa) : 0);
        return new Wound(death, injury, t.peak(), away, wind);
    }

    private static void harm(ServerLevel level, Wave wave, LivingEntity e, @Nullable Entity owner, double death, double injury,
                             double fate) {
        if (e instanceof Player p && p.getAbilities().invulnerable) return;
        double lost = BlastInjury.lostShare(death, injury, fate);
        float dmg = lost >= 1 ? Float.MAX_VALUE : (float) (lost * e.getMaxHealth());
        if (dmg >= 0.5f) e.hurtServer(level, Illness.damage(level, wave.damage(), owner), dmg);
    }

    /** Body randomness 0..1 ({@link BlastInjury#lostShare}): unique per body and wave. */
    static double fate(LivingEntity e, long wave) {
        long h = HashCommon.mix(e.getUUID().getMostSignificantBits() ^ HashCommon.mix(e.getUUID().getLeastSignificantBits() ^ wave));
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Horizontally away from blast (unit vector). */
    private static Vec3 away(Vec3 centre, Entity e) {
        Vec3 away = new Vec3(e.getX() - centre.x, 0, e.getZ() - centre.z);
        return away.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : away.normalize();
    }

    private static Vec3 mid(LivingEntity e) {
        return e.position().add(0, e.getBbHeight() * 0.5, 0);
    }

    /** Only leaves above the point: post-front wind blows through crowns (leaves block rain — use the map excluding them). */
    public static boolean windAt(ServerLevel level, Vec3 p) {
        return Terrain.height(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(p.x), Mth.floor(p.z)) <= p.y;
    }

    /**
     * Whether an air path to sky exists from the body (cell traversal, at most {@link #AIR_CELLS}): air, partial blocks,
     * glass and leaves, wooden and open doors, trapdoors and fence gates. Unready chunk — path exists (cannot see beyond it).
     */
    static boolean airReaches(ServerLevel level, LivingEntity e) {
        LongOpenHashSet seen = new LongOpenHashSet();
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        for (BlockPos start : new BlockPos[]{e.blockPosition(), BlockPos.containing(e.getEyePosition())}) {
            if (seen.add(start.asLong())) queue.enqueue(start.asLong());
        }
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        while (!queue.isEmpty()) {
            p.set(queue.dequeueLong());
            if (!Terrain.ready(level, p)) return true;
            if (p.getY() >= Terrain.height(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ())) return true;
            for (Direction dir : DIRECTIONS) {
                BlockPos n = p.relative(dir);
                if (n.getY() < level.getMinY() || n.getY() > level.getMaxY() || seen.size() >= AIR_CELLS) continue;
                if (!seen.add(n.asLong())) continue;
                if (!Terrain.ready(level, n) || airPasses(level, n)) queue.enqueue(n.asLong());
            }
        }
        return false;
    }

    private static boolean airPasses(ServerLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        VoxelShape shape = s.getCollisionShape(level, p);
        if (shape.isEmpty() || s.is(ModTags.SHATTERS) || s.is(BlockTags.LEAVES)) return true;
        if (s.is(BlockTags.DOORS) || s.is(BlockTags.TRAPDOORS) || s.is(BlockTags.FENCE_GATES)) {
            return s.is(BlockTags.WOODEN_DOORS) || s.is(BlockTags.WOODEN_TRAPDOORS) || s.is(BlockTags.FENCE_GATES)
                    || s.getOptionalValue(BlockStateProperties.OPEN).orElse(false);
        }
        return !Block.isShapeFullBlock(shape);
    }

    private static boolean solid(BlockState s) {
        return !s.is(ModTags.SHATTERS) && !s.is(BlockTags.LEAVES);
    }

    private static boolean glass(BlockState s) {
        return s.is(ModTags.SHATTERS);
    }

    /**
     * Distance to the first {@code material} block whose collision shape intersects a ray from {@code from} along unit
     * {@code dir}, within {@code max} blocks: grid traversal (Amanatides–Woo), actual shape within a cell (carpet underfoot,
     * ladder to the side and slab below the ray are not walls); −1 — none or unready chunk ahead.
     */
    private static double march(ServerLevel level, Vec3 from, Vec3 dir, double max, Predicate<BlockState> material) {
        int x = Mth.floor(from.x), y = Mth.floor(from.y), z = Mth.floor(from.z);
        int sx = dir.x > 0 ? 1 : -1, sy = dir.y > 0 ? 1 : -1, sz = dir.z > 0 ? 1 : -1;
        double ddx = dir.x == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dir.x);
        double ddy = dir.y == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dir.y);
        double ddz = dir.z == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dir.z);
        double tx = dir.x == 0 ? Double.POSITIVE_INFINITY : (dir.x > 0 ? x + 1 - from.x : from.x - x) * ddx;
        double ty = dir.y == 0 ? Double.POSITIVE_INFINITY : (dir.y > 0 ? y + 1 - from.y : from.y - y) * ddy;
        double tz = dir.z == 0 ? Double.POSITIVE_INFINITY : (dir.z > 0 ? z + 1 - from.z : from.z - z) * ddz;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        double t = 0;
        while (t <= max) {
            p.set(x, y, z);
            if (!Terrain.ready(level, p)) return -1;
            double out = Math.min(max, Math.min(tx, Math.min(ty, tz)));
            if (y >= level.getMinY() && y <= level.getMaxY()) {
                BlockState s = level.getBlockState(p);
                VoxelShape shape = material.test(s) ? s.getCollisionShape(level, p) : null;
                if (shape != null && !shape.isEmpty()) {
                    BlockHitResult hit = shape.clip(from.add(dir.scale(t)), from.add(dir.scale(out)), p);
                    if (hit != null) return from.distanceTo(hit.getLocation());
                }
            }
            if (tx <= ty && tx <= tz) {
                t = tx;
                x += sx;
                tx += ddx;
            } else if (ty <= tz) {
                t = ty;
                y += sy;
                ty += ddy;
            } else {
                t = tz;
                z += sz;
                tz += ddz;
            }
        }
        return -1;
    }
}
