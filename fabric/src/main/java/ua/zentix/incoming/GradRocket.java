package ua.zentix.incoming;

import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.strike.WeaponType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.guidance.Ballistics;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.util.Air;
import ua.zentix.incoming.util.Wind;

/** One persistent queued or flying Grad round. Vanilla tracking sends location and rotation. */
public final class GradRocket extends Entity {
    private static final EntityDataAccessor<Integer> OPERATOR = SynchedEntityData.defineId(GradRocket.class, EntityDataSerializers.INT);
    public int operatorId() { return entityData.get(OPERATOR); }
    private java.util.UUID owner;
    java.util.UUID owner() { return owner; }
    Vec3 aim() { return target; }
    FlightStatus.Row status() {
        var phase = elapsed < 20 ? FlightPhase.BOOST : getXRot() > 0 ? FlightPhase.TERMINAL : FlightPhase.CRUISE;
        double time = path == null ? elapsed : path.landing(target.y);
        if (!Double.isFinite(time)) time = path.ticks();
        return new FlightStatus.Row(getUUID(), WeaponType.ROCKET, position(), target, phase.ordinal(),
                Math.max(0, (int)Math.ceil(time) - elapsed), false);
    }

    void setOperator(net.minecraft.server.level.ServerPlayer p) {
        owner = p.getUUID();
        entityData.set(OPERATOR, p.getId());
    }
    private static final Ballistics.Drag DRAG = Ballistics.Drag.of(1e-4);
    private Vec3 origin, target, initial;
    private int delay, elapsed;
    private boolean paid;
    void markPaid() { paid = true; }
    boolean cancelPaid() {
        boolean refund = paid && owner != null && initial == null && !isRemoved();
        paid = false;
        return refund;
    }
    private Air weather;
    private Ballistics.Path path;
    private Vec3 approach;

    // Dispersion and wind can move the descending round several chunks away from the selected column.
    // Rebuild this derived point from the same saved initial conditions as the flight itself.
    Vec3 approach() {
        if (approach != null) return approach;
        if (origin == null || target == null || initial == null || weather == null
                || !origin.isFinite() || !target.isFinite() || !initial.isFinite()
                || initial.lengthSqr() > 1024 || origin.distanceToSqr(target) > 2304 * 2304) return target;
        path = Ballistics.fly(origin, initial, DRAG, Ballistics.Wind.of(weather), target.y - 64, 1200);
        double landing = path.landing(target.y);
        approach = path.at(Double.isFinite(landing) ? landing : path.ticks());
        return approach;
    }

    public GradRocket(EntityType<? extends GradRocket> type, Level level) {
        super(type, level);
    }

    static GradRocket queued(ServerLevel level, Vec3 origin, Vec3 target, int delay) {
        GradRocket rocket = new GradRocket(Content.ROCKET, level);
        rocket.snapTo(origin);
        rocket.origin = origin;
        rocket.target = target;
        rocket.delay = delay;
        rocket.setInvisible(true);
        return rocket;
    }

    // Same dispersion and ground-wind assumptions as RocketEntity.solve in the reference target.
    static Vec3 launchVelocity(Vec3 from, Vec3 to, Air air, Vec3 spread) {
        float elevation = Ballistics.elevationFor(from, to, 50, 50);
        Vec3 v = Ballistics.aim(from, to, elevation, DRAG, Ballistics.Wind.ground(air));
        Vec3 dir = v.normalize();
        Vec3 side = new Vec3(-dir.z, 0, dir.x);
        side = side.lengthSqr() < 1e-9 ? new Vec3(1, 0, 0) : side.normalize();
        double angle = Math.toRadians(0.4);
        return dir.add(side.scale(spread.x * angle)).add(side.cross(dir).scale(spread.y * angle))
                .normalize().scale(v.length() * (1 + spread.z * 0.005));
    }

    @Override
    public void tick() {
        super.tick();
        if (level() instanceof ServerLevel world) advance(world, false);
    }

    void reconnect(ServerLevel w) {
        if (owner != null && w.getPlayerByUUID(owner) instanceof net.minecraft.server.level.ServerPlayer p) setOperator(p);
    }

    void advance(ServerLevel world, boolean virtual) {
        if (origin == null || target == null || !origin.isFinite() || !target.isFinite()
                || origin.distanceToSqr(target) > 2304 * 2304 || elapsed < 0 || elapsed >= 1200) {
            discard();
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        if (initial == null) {
            paid = false;
            weather = Air.of(world);
            initial = launchVelocity(origin, target, weather,
                    new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()));
            setInvisible(false);
            world.playSound(null, blockPosition(), ModSounds.ROCKET_LAUNCH, SoundSource.PLAYERS, 2, 1);
        }
        if (!initial.isFinite() || initial.lengthSqr() > 1024 || weather == null) {
            discard();
            return;
        }
        if (path == null) approach();
        if (!virtual) VirtualFlights.sustain(world, position(), approach);
        Vec3 next = path.at(++elapsed);
        Vec3 step = next.subtract(position());
        if (!next.isFinite() || step.lengthSqr() > 1024) {
            discard();
            return;
        }
        if (!virtual && (!FireGrad.loaded(world, position(), next, 1)
                || !world.isPositionEntityTicking(BlockPos.containing(next)))) {
            elapsed--;
            VirtualFlights.park(world, this);
            return;
        }
        setYRot((float) -Math.toDegrees(Math.atan2(step.x, step.z)));
        setXRot((float) -Math.toDegrees(Math.atan2(step.y, step.horizontalDistance())));
        if (virtual && !FireGrad.loaded(world, position(), next, 1)) {
            if (elapsed >= path.ticks()) discard();
            else setPos(next);
            return;
        }
        var hit = world.clip(new ClipContext(position(), next, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, this));
        if (hit.getType() == HitResult.Type.BLOCK) {
            Vec3 at = hit.getLocation();
            // Temporary vanilla impact in loaded terrain. No synchronous ticket acquisition.
            if (FireGrad.loaded(world, at, at, 12) && world.getWorldBorder().isWithinBounds(BlockPos.containing(at))) {
                Impact.send(world, at, 2);
                Device.blackout(world, at, 12);
                world.explode(this, at.x, at.y, at.z, 2.0f, Strike.fires(world), Strike.damageMode(world));
            }
            discard();
        } else if (elapsed >= path.ticks()) {
            discard();
        } else {
            setPos(next);
        }
    }

    // Use the reference draw range for tracked flights. The hit box is much smaller than the plume.
    @Override public boolean shouldRenderAtSqrDistance(double distanceSq) {
        double range = 1024;
        return distanceSq < range * range;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) { builder.define(OPERATOR, -1); }
    @Override public boolean hurtServer(ServerLevel world, DamageSource source, float amount) { return false; }

    @Override
    protected void addAdditionalSaveData(ValueOutput out) {
        if (origin == null || target == null) return;
        if (owner != null) out.store("owner", net.minecraft.core.UUIDUtil.CODEC, owner);
        out.store("origin", Vec3.CODEC, origin);
        out.store("impact", Vec3.CODEC, target);
        out.putInt("delay", delay);
        out.putInt("elapsed", elapsed);
        if (paid) out.putBoolean("paid", true);
        if (initial != null && weather != null) {
            out.store("velocity", Vec3.CODEC, initial);
            out.putDouble("direction", weather.wind().direction());
            out.putDouble("wind", weather.wind().speed());
            out.putDouble("stability", weather.stability());
        }
    }

    @Override
    protected void readAdditionalSaveData(ValueInput in) {
        owner = in.read("owner", net.minecraft.core.UUIDUtil.CODEC).orElse(null);
        origin = in.read("origin", Vec3.CODEC).orElse(null);
        target = in.read("impact", Vec3.CODEC).orElse(null);
        initial = in.read("velocity", Vec3.CODEC).orElse(null);
        setInvisible(initial == null);
        paid = initial == null && in.getBooleanOr("paid", false);
        delay = Math.clamp(in.getIntOr("delay", 0), 0, 10000);
        elapsed = in.getIntOr("elapsed", 0);
        weather = new Air(new Wind(in.getDoubleOr("direction", 0), in.getDoubleOr("wind", 0)),
                in.getDoubleOr("stability", 3), 0.5);
        path = null;
        approach = null;
    }
}
