package ua.zentix.incoming;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.strike.WeaponType;
import ua.zentix.incoming.util.Terrain;
import ua.zentix.incoming.warhead.Penetration;

/** Dimension-local work queue. An unfinished selection may be recomputed after reload.
 * After the first mutation only the remaining, block-checked positions are replayed. */
final class ConventionalBlasts extends SavedData {
    private record Pending(BlockPos pos, Block block) {
        static final Codec<Pending> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("pos").forGetter(Pending::pos),
                BuiltInRegistries.BLOCK.byNameCodec().fieldOf("block").forGetter(Pending::block)
        ).apply(i, Pending::new));
    }

    private record Snapshot(WeaponType weapon, Vec3 point, Vec3 axis, long id, Optional<UUID> owner, boolean destructive,
                            Optional<List<Pending>> remaining) {
        static final Codec<Snapshot> CODEC = RecordCodecBuilder.create(i -> i.group(
                WeaponType.CODEC.fieldOf("weapon").forGetter(Snapshot::weapon),
                Vec3.CODEC.fieldOf("point").forGetter(Snapshot::point),
                Vec3.CODEC.fieldOf("axis").forGetter(Snapshot::axis),
                Codec.LONG.fieldOf("id").forGetter(Snapshot::id),
                UUIDUtil.CODEC.optionalFieldOf("owner").forGetter(Snapshot::owner),
                Codec.BOOL.fieldOf("destructive").forGetter(Snapshot::destructive),
                Pending.CODEC.listOf().optionalFieldOf("remaining").forGetter(Snapshot::remaining)
        ).apply(i, Snapshot::new));
    }

    private static final Codec<ConventionalBlasts> CODEC = Snapshot.CODEC.listOf().fieldOf("blasts").codec()
            .xmap(ConventionalBlasts::new, data -> data.jobs.stream().map(Job::save).toList());
    private static final SavedDataType<ConventionalBlasts> TYPE = new SavedDataType<>(Incoming.id("conventional"),
            () -> new ConventionalBlasts(List.of()), CODEC, null);
    private final ArrayDeque<Job> jobs = new ArrayDeque<>();

    private ConventionalBlasts(List<Snapshot> saved) {
        for (var entry : saved) {
            if (entry.weapon.spec().charge() > 0 && entry.point.isFinite() && entry.axis.isFinite()) jobs.add(new Job(entry));
        }
    }

    static void initialize() {
        ServerTickEvents.END_LEVEL_TICK.register(w -> get(w).tick(w));
    }

    static ConventionalBlasts get(ServerLevel w) { return w.getDataStorage().computeIfAbsent(TYPE); }
    int size() { return jobs.size(); }
    void clear() {
        if (jobs.isEmpty()) return;
        jobs.clear();
        setDirty();
    }

    static void impact(ServerLevel level, Entity projectile, WeaponType weapon, Vec3 at, Vec3 velocity, float power) {
        Impact.send(level, at, power);
        Device.blackout(level, at, (int)Math.ceil(PressureWave.reachFor(4, weapon.spec().charge())));
        UUID owner = projectile instanceof Strike s ? s.owner() : projectile instanceof GradRocket r ? r.owner() : null;
        long id = projectile == null ? level.getRandom().nextLong() : projectile.getUUID().getLeastSignificantBits();
        boolean destructive = level.getGameRules().get(WorldRules.DESTRUCTION);
        var data = get(level);
        var axis = velocity.lengthSqr() > 1e-8 ? velocity.normalize() : new Vec3(0, -1, 0);
        data.jobs.add(new Job(new Snapshot(weapon, at, axis, id, Optional.ofNullable(owner), destructive, Optional.empty())));
        data.setDirty();
    }

    private void tick(ServerLevel level) {
        if (jobs.isEmpty()) return;
        long deadline = System.nanoTime() + 5_000_000;
        for (int i = 0; i < 64 && !jobs.isEmpty(); i++) {
            if (!advance(level) || System.nanoTime() >= deadline) break;
        }
    }

    /** Do one slice, rotating past sleeping jobs at most once per pass. */
    boolean advance(ServerLevel level) {
        int count = jobs.size();
        while (count-- > 0) {
            var job = jobs.removeFirst();
            if (!level.getWorldBorder().isWithinBounds(BlockPos.containing(job.at))) {
                setDirty();
                continue;
            }
            if (job.destructive && !level.getGameRules().get(WorldRules.DESTRUCTION)) {
                job.destructive = false;
                setDirty();
            }
            if (!job.destructive && job.remaining != null) {
                setDirty();
                continue;
            }
            if (!job.ready(level)) {
                if (job.lastWait != level.getGameTime()) {
                    job.lastWait = level.getGameTime();
                    job.wait++;
                }
                if (job.wait < 6000) jobs.addLast(job);
                else setDirty();
                continue;
            }
            if (!job.step(level)) jobs.addLast(job);
            setDirty();
            return true;
        }
        return false;
    }

    private static final class Job {
        final WeaponType type;
        final Vec3 at, axis;
        final double charge;
        final Optional<UUID> owner;
        final long id;
        boolean destructive;
        long lastWait = Long.MIN_VALUE;
        int wait;
        private PressureWave front;
        private LinkedHashMap<BlockPos, Block> selected;
        private ArrayDeque<Pending> remaining;
        private ServerExplosion explosion;

        Job(Snapshot snapshot) {
            type = snapshot.weapon;
            id = snapshot.id;
            owner = snapshot.owner;
            destructive = snapshot.destructive;
            charge = type.spec().charge();
            at = snapshot.point;
            axis = snapshot.axis;
            remaining = snapshot.remaining.map(ArrayDeque::new).orElse(null);
        }

        Snapshot save() {
            return new Snapshot(type, at, axis, id, owner, destructive, remaining == null ? Optional.empty() : Optional.of(List.copyOf(remaining)));
        }

        boolean ready(ServerLevel level) {
            // The ring of available chunks can shrink across a restart. Reacquire only a
            // previously selected cell, using the same capped leases as an approaching flight.
            if (remaining != null && !remaining.isEmpty()) {
                BlockPos pending = remaining.peekFirst().pos;
                Vec3 point = Vec3.atCenterOf(pending);
                if (level.getWorldBorder().isWithinBounds(pending) && !FireGrad.loaded(level, point, point, 1)) {
                    VirtualFlights.get(level).prepare(level, pending);
                    return false;
                }
            }
            VirtualFlights.sustain(level, at, at);
            if (FireGrad.loaded(level, at, at, 12)) return true;
            VirtualFlights.get(level).prepare(level, BlockPos.containing(at));
            return false;
        }

        boolean step(ServerLevel level) {
            if (remaining == null) {
                if (front == null) {
                    selected = new LinkedHashMap<>();
                    front = new PressureWave(level, at, axis, charge, id, selected);
                }
                if (!front.rays(level)) return false;
                front.gas(level);
                // Resolve once against intact windows and walls. A saved remaining list means this ran already.
                double r = PressureWave.hitReach(charge);
                var actor = owner.map(level::getPlayerByUUID).orElse(null);
                for (var body : level.getEntitiesOfClass(LivingEntity.class, AABB.ofSize(front.centre(), 2 * r, 2 * r, 2 * r))) {
                    if (!body.isAlive() || body.isSpectator() || body.isInvulnerable()
                            || body.distanceToSqr(front.centre()) > r * r) continue;
                    BlastBody.hit(level, front, body, actor, null);
                }
                if (!destructive) return true;
                excavate(level);
                var order = new ArrayList<>(selected.keySet());
                order.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(at)));
                remaining = new ArrayDeque<>();
                for (var p : order) remaining.add(new Pending(p, selected.get(p)));
                front = null;
                selected = null;
                return false;
            }
            if (explosion == null) explosion = new ServerExplosion(level, null, null, null, at,
                    (float)PressureWave.breakReach(charge), false, Explosion.BlockInteraction.DESTROY_WITH_DECAY);
            for (int i = 0; i < 16 && !remaining.isEmpty(); i++) {
                Pending block = remaining.peekFirst();
                BlockPos p = block.pos;
                if (level.getWorldBorder().isWithinBounds(p)
                        && !FireGrad.loaded(level, Vec3.atCenterOf(p), Vec3.atCenterOf(p), 1)) return false;
                remaining.removeFirst();
                if (!Terrain.ready(level, p)) continue;
                var state = level.getBlockState(p);
                if (!state.is(block.block) || BunkerPath.protectedBlock(level, p, state)) continue;
                state.onExplosionHit(level, p, explosion,
                        (ItemStack drop, BlockPos pos) -> Block.popResource(level, pos, drop));
            }
            if (!remaining.isEmpty()) return false;
            if (type == WeaponType.DRONE || type == WeaponType.MISSILE) FuelFires.impact(level, at, type);
            return true;
        }

        private void excavate(ServerLevel level) {
            var center = BlockPos.containing(at.add(0, -1e-5, 0));
            if (!Terrain.ready(level, center)) return;
            var ground = level.getBlockState(center);
            if (ground.isAir()) {
                center = center.below();
                if (!Terrain.ready(level, center)) return;
                ground = level.getBlockState(center);
            }
            if (ground.isAir() || !ground.getFluidState().isEmpty()) return;
            var soil = BunkerPath.kind(ground) == Penetration.Kind.SOIL ? CraterModel.Soil.DRY : CraterModel.Soil.ROCK;
            double radius = CraterModel.chargeRadius(charge, soil);
            double depth = CraterModel.chargeDepth(charge, soil);
            int span = (int)Math.ceil(radius);
            for (int dx = -span; dx <= span; dx++) for (int dz = -span; dz <= span; dz++) {
                var top = center.offset(dx, 0, dz);
                double r = Math.hypot(top.getX() + 0.5 - at.x, top.getZ() + 0.5 - at.z);
                if (r >= radius) continue;
                double amount = CraterModel.bowl(r, radius, depth);
                // A suspended slab is governed by the breach path, not by the ground bowl.
                int count = (int)Math.ceil(amount);
                var support = top.below(count);
                if (!Terrain.ready(level, support) || !SurfaceBlocks.solid(level, support, level.getBlockState(support))) continue;
                for (int i = 0; i < count; i++) {
                    var p = top.below(i);
                    if (!Terrain.ready(level, p)) break;
                    var state = level.getBlockState(p);
                    if (state.isAir() || !state.getFluidState().isEmpty() || BunkerPath.protectedBlock(level, p, state)
                            || state.getBlock().getExplosionResistance() >= SlabBreach.BLAST_PROOF) break;
                    selected.putIfAbsent(p, state.getBlock());
                }
            }
        }
    }
}
