package ua.zentix.incoming;

import java.util.UUID;
import ua.zentix.incoming.entity.FlightPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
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
import ua.zentix.incoming.guidance.FlightController;
import ua.zentix.incoming.guidance.Orbit;
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.guidance.Homing;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Server-authoritative movement shared by active entities and saved virtual flights. */
public final class Strike extends Entity {
    private static final EntityDataAccessor<Integer> START = SynchedEntityData.defineId(Strike.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> OPERATOR = SynchedEntityData.defineId(Strike.class, EntityDataSerializers.INT);
    public int operatorId() { return entityData.get(OPERATOR); }
    private static final EntityDataAccessor<Integer> YIELD = SynchedEntityData.defineId(Strike.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> RELEASE = SynchedEntityData.defineId(Strike.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> AIR = SynchedEntityData.defineId(Strike.class, EntityDataSerializers.BOOLEAN);
    private Vec3 origin, target;
    private Vec3 velocity = Vec3.ZERO;
    private UUID owner, track;
    private double chased;
    void sight(UUID subject) {
        if ((getType() == Content.LOITER || getType() == Content.DRONE) && yieldKt() == 0) track = subject;
    }

    void follow(ServerLevel w, net.minecraft.server.level.ServerPlayer pilot) {
        if (track == null || detached || pilot == null || !pilot.getUUID().equals(owner)) return;
        var subject = w.getEntity(track);
        if (subject == null || !subject.isAlive() || subject.isSpectator()) {
            track = null;
            return;
        }
        Vec3 next = subject.getBoundingBox().getCenter();
        if (!CameraLink.frames(pilot, this, next) || !FireGrad.loaded(w, getEyePosition(), next, 1)
                || !pilot.mayInteract(w, BlockPos.containing(next))
                || w.clip(new ClipContext(getEyePosition(), next, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, this)).getType() != HitResult.Type.MISS) return;
        double moved = next.distanceTo(target);
        if (chased + moved > 3000) {
            track = null;
            return;
        }
        chased += moved;
        target = next;
    }

    private Route route = Route.direct();
    void route(Route value) { route = value; }
    int leg() { return route.index(); }
    private int age, delay, duration, dropTick;
    private boolean air, detached;
    private boolean paid;
    void markPaid() { paid = true; }
    WeaponType cancelPaid() {
        if (!paid || owner == null || age != 0 || yieldKt() != 0 || isRemoved()) return null;
        paid = false;
        var row = status();
        return row == null ? null : row.weapon();
    }
    private BunkerDrill drill;
    private final FlightController steering = new FlightController(0, 0);

    public Strike(EntityType<? extends Strike> type, Level level) { super(type, level); }

    public int flightAge() { return (int) level().getGameTime() - entityData.get(START); }
    public int yieldKt() { return entityData.get(YIELD); }
    public int releaseAge() { return flightAge() - entityData.get(RELEASE); }
    public boolean airBurst() { return entityData.get(AIR); }
    UUID tracking() { return track; }
    public UUID owner() { return owner; }
    public Vec3 aim() { return target; }
    public boolean airborne() { return !isInvisible() && getType() != Content.BURST; }

    // Use the reference draw range for tracked flights. The hit box is much smaller than the plume.
    @Override public boolean shouldRenderAtSqrDistance(double distanceSq) {
        double range = getType() == Content.SAM_SHOT ? 512 : 1024;
        return distanceSq < range * range;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        b.define(START, 0);
        b.define(OPERATOR, -1);
        b.define(YIELD, 0);
        b.define(RELEASE, 0);
        b.define(AIR, false);
    }

    static Strike queue(ServerLevel world, Vec3 from, Vec3 aim, Loadout order, UUID owner, int delay) {
        var type = switch (order.weapon()) {
            case DRONE -> Content.DRONE;
            case MISSILE -> Content.MISSILE;
            case BUNKER -> Content.BOMBER;
            case LOITER -> Content.LOITER;
            case NUKE -> Content.BALLISTIC;
            default -> throw new IllegalArgumentException("Grad uses its own entity");
        };
        if (type == Content.BOMBER) from = new Vec3(from.x, Math.max(from.y, aim.y + 170), from.z);
        var e = new Strike(type, world);
        e.setup(from, aim, owner, delay, order.nuclear() ? order.nuke().yieldKt() : 0,
                order.nuke().airBurst() && type != Content.BOMBER);
        if (type == Content.LOITER) e.duration = world.getGameRules().get(WorldRules.LOITER) * 20;
        if (type == Content.BALLISTIC) e.duration = world.getGameRules().get(WorldRules.FLIGHT);
        return e;
    }

    private void setup(Vec3 from, Vec3 aim, UUID owner, int delay, int yield, boolean air) {
        origin = from;
        target = aim;
        this.owner = owner;
        this.delay = delay;
        this.air = air;
        entityData.set(AIR, air);
        entityData.set(RELEASE, Math.max(0, (int) Math.ceil((from.subtract(aim).horizontalDistance() - 145) / 12)));
        entityData.set(YIELD, yield);
        entityData.set(START, (int) level().getGameTime() + delay);
        setInvisible(delay > 0);
        float[] angles = FlightController.anglesTo(from, aim);
        steering.set(angles[0], 0);
        snapTo(from, angles[0], 0);
    }

    boolean redirect(Vec3 point, boolean dive) {
        boolean lancet = getType() == Content.LOITER;
        if ((!lancet && getType() != Content.DRONE) || !point.isFinite() || yieldKt() != 0
                || origin.distanceToSqr(point) > 5000.0 * 5000 || lancet && (duration <= 0 || age > duration)) return false;
        double moved = target.distanceTo(point);
        if (chased + moved > 3000) return false;
        chased += moved;
        route = Route.direct();
        target = point;
        // Match the reference Lancet's near-target threshold. Keep the remaining orbit time otherwise.
        if (lancet && (dive || position().subtract(point).horizontalDistance() < 140)) duration = Math.max(0, age - 1);
        return true;
    }

    static Strike intercept(ServerLevel world, Vec3 from, Strike hostile, UUID owner) {
        Strike shot = new Strike(Content.SAM_SHOT, world);
        shot.setup(from, hostile.position(), owner, 0, 0, false);
        shot.track = hostile.getUUID();
        shot.velocity = new Vec3(0, 1, 0);
        return shot;
    }

    static void notifyAt(net.minecraft.server.level.ServerPlayer player, SoundEvent event, SoundSource source, float volume, float pitch) {
        var sound = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(event);
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(sound, source,
                player.getX(), player.getY(), player.getZ(), volume, pitch, player.getRandom().nextLong()));
    }

    static void warn(ServerLevel w, Vec3 center, Loadout order) {
        var alert = order.nuclear() ? "incoming.fabric.alarm" :
                order.weapon() == WeaponType.MISSILE || order.weapon() == WeaponType.ROCKET
                        ? "incoming.alert.missile" : "incoming.alert.air_raid";
        for (var p : w.players()) {
            if (p.distanceToSqr(center) < 400 * 400) {
                p.sendSystemMessage(Component.translatable(alert));
                notifyAt(p, order.nuclear() ? ModSounds.NUKE_ALARM : ModSounds.SIREN, SoundSource.HOSTILE, 0.55f, 1);
            }
        }
    }

    static boolean fires(ServerLevel world) {
        return world.getGameRules().get(WorldRules.DESTRUCTION) && world.getGameRules().get(WorldRules.FIRES);
    }

    static Level.ExplosionInteraction damageMode(ServerLevel w) {
        return w.getGameRules().get(WorldRules.DESTRUCTION) ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE;
    }

    private void sound(ServerLevel w, SoundEvent event) {
        w.playSound(null, blockPosition(), event, SoundSource.HOSTILE, 2, 1);
    }

    @Override public void tick() {
        super.tick();
        if (level() instanceof ServerLevel w) advance(w, false);
    }

    FlightStatus.Row status() {
        WeaponType weapon;
        if (getType() == Content.DRONE) weapon = WeaponType.DRONE;
        else if (getType() == Content.LOITER) weapon = WeaponType.LOITER;
        else if (getType() == Content.MISSILE) weapon = WeaponType.MISSILE;
        else if (getType() == Content.BALLISTIC) weapon = WeaponType.NUKE;
        else if (getType() == Content.BOMB || getType() == Content.BOMBER) weapon = WeaponType.BUNKER;
        else return null;
        double distance = target.subtract(position()).horizontalDistance();
        var phase = FlightPhase.CRUISE;
        int eta = (int)Math.ceil(position().distanceTo(target) / Math.max(1, velocity.length()));
        if (drill != null) {
            phase = FlightPhase.DRILL;
            eta = 0;
        } else if (weapon == WeaponType.NUKE) {
            eta = Math.max(0, duration - age);
            phase = age <= 20 ? FlightPhase.BOOST : eta <= 100 ? FlightPhase.TERMINAL : FlightPhase.CRUISE;
        } else if (weapon == WeaponType.LOITER) {
            if (age <= duration) {
                if (distance <= 64 && route.finished()) phase = FlightPhase.LOITER;
                eta = duration - age + (int)Math.max(0, (distance - 64) / 2.1) + 14;
            } else phase = FlightPhase.TERMINAL;
        } else if (getType() == Content.BOMBER) {
            if (dropTick > 0) phase = FlightPhase.EGRESS;
        } else if (getType() == Content.BOMB || distance < (weapon == WeaponType.MISSILE ? 64 : 42)) {
            phase = FlightPhase.TERMINAL;
        } else if (weapon == WeaponType.MISSILE && distance < 160) phase = FlightPhase.POP_UP;
        else if (velocity.y > 0.2) phase = FlightPhase.CLIMB;
        return new FlightStatus.Row(getUUID(), weapon, position(), target, phase.ordinal(), Math.clamp(eta,0,100000), yieldKt() > 0);
    }

    boolean highArc() { return getType() == Content.BALLISTIC && duration - age > 100; }

    void reconnect(ServerLevel w) {
        entityData.set(START, (int) w.getGameTime() - age + delay);
        if (owner != null && w.getPlayerByUUID(owner) != null) entityData.set(OPERATOR, w.getPlayerByUUID(owner).getId());
    }

    void advance(ServerLevel w, boolean virtual) {
        detached = virtual;
        if (origin == null || target == null || !origin.isFinite() || !target.isFinite()
                || origin.distanceToSqr(target) > 5000 * 5000 || !velocity.isFinite() || age > 74000) {
            discard();
            return;
        }
        if (delay > 0) { delay--; return; }
        if (age++ == 0) {
            paid = false;
            setInvisible(false);
            if (owner != null && w.getPlayerByUUID(owner) != null) entityData.set(OPERATOR, w.getPlayerByUUID(owner).getId());
            entityData.set(START, (int) w.getGameTime());
            if (getType() == Content.BALLISTIC) sound(w, ModSounds.NUKE_LAUNCH);
            if (getType() == Content.LOITER) sound(w, ModSounds.LOITER_LAUNCH);
            if (getType() == Content.DRONE || getType() == Content.MISSILE || getType() == Content.SAM_SHOT) sound(w, ModSounds.LAUNCH_BOOSTER);
        }
        if (getType() == Content.BURST) {
            Aftermath.tick(w, this, age, air);
            if (age >= ua.zentix.incoming.nuclear.model.MushroomModel.lifeSeconds(Math.max(1, yieldKt())) * 20) discard();
            return;
        }
        if (getType() == Content.SAM_SHOT) { pursue(w); return; }
        if (!virtual && !highArc() && dropTick == 0) VirtualFlights.sustain(w, position(), target);
        if (drill != null) {
            drill.tick(w, this);
            return;
        }
        if (track != null && owner != null && w.getPlayerByUUID(owner) instanceof net.minecraft.server.level.ServerPlayer pilot
                && (getType() == Content.DRONE || getType() == Content.LOITER)) follow(w, pilot);
        if (!route.finished()) {
            boolean bomber = getType() == Content.BOMBER;
            route.update(position(), bomber ? 13 : 5);
            if (!route.finished()) {
                if (getType() == Content.LOITER) duration++;
                var wp = route.current();
                double altitude = bomber ? origin.y : Math.max(origin.y,target.y) + (getType() == Content.MISSILE ? 12 : 45);
                var goal = new Vec3(wp.x, altitude, wp.z);
                double speed = bomber ? 12 : getType() == Content.MISSILE ? 4 : 2.1;
                moveTo(w,position().add(goal.subtract(position()).normalize().scale(speed)),!bomber);
                return;
            }
        }
        if (getType() == Content.BOMBER) { carrier(w); return; }
        if (getType() == Content.BOMB) { fall(w); return; }
        if (getType() == Content.BALLISTIC) {
            double t = Math.min(1, (double) age / Math.max(1, duration));
            Vec3 next = origin.lerp(target, t * t * (3 - 2 * t)).add(0, Math.sin(Math.PI * t) * 800, 0);
            if (age >= duration) impact(w, target);
            else moveTo(w, next, age < 20 || duration - age < 20);
            return;
        }
        guided(w);
    }

    private void guided(ServerLevel w) {
        boolean loiter = getType() == Content.LOITER;
        boolean missile = getType() == Content.MISSILE;
        Vec3 diff = target.subtract(position());
        double d = diff.horizontalDistance();
        if (loiter && d > 64 && age <= duration) duration++;
        if (loiter && d <= 64 && age <= duration) {
            var orbit = new Orbit(32, 1);
            orbit.steer(steering, position(), target, Vec3.ZERO, 1.6);
            steering.holdPitch(Math.clamp((getY() - target.y - 45) * 2, -45, 45), 0.3, 6, 2);
            moveTo(w, position().add(steering.forward().scale(1.6)), true);
            return;
        }
        if (age > duration + 18000) { discard(); return; }
        // Climb into the cruise corridor. A short shot transitions directly to its diving leg.
        boolean terminal = loiter && age > duration || d < (missile ? 64 : 42);
        double speed = terminal ? (loiter ? 4 : missile ? 5 : 3) : missile ? 4 : 2.1;
        Vec3 goal = target;
        if (!terminal) {
            double clearance = missile ? 12 : 45;
            if (missile && d < 160) clearance += 36 * (160 - d) / 96;
            double y = Math.max(origin.y, target.y) + clearance;
            Vec3 ahead = position().add(diff.horizontal().normalize().scale(10));
            if (FireGrad.loaded(w, position(), ahead, 1)) {
                var wall = w.clip(new ClipContext(position(), ahead, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
                if (wall.getType() != HitResult.Type.MISS) y = Math.max(y, getY() + 12);
            }
            goal = new Vec3(ahead.x, y, ahead.z);
        }
        if (terminal && diff.length() <= speed) { impact(w, target); return; }
        Vec3 step = goal.subtract(position()).normalize().scale(speed);
        moveTo(w, position().add(step), true);
    }

    private void carrier(ServerLevel w) {
        if (dropTick > 0) {
            if (age - dropTick > 40) discard();
            else moveTo(w, position().add(velocity), false);
            return;
        }
        Vec3 horizontal = target.subtract(position()).horizontal();
        Vec3 step = horizontal.normalize().scale(12);
        if (horizontal.length() <= 145) {
            entityData.set(RELEASE, age);
            Strike bomb = new Strike(Content.BOMB, w);
            bomb.setup(position().add(0, -4, 0), target, owner, 0, yieldKt(), false);
            bomb.duration = Math.max(12, (int) Math.ceil(horizontal.length() / 10));
            if (detached) VirtualFlights.park(w, bomb);
            else if (!w.addFreshEntity(bomb)) { discard(); return; }
            dropTick = age;
        }
        moveTo(w, position().add(step), false);
    }

    private void fall(ServerLevel w) {
        double t = Math.min(1, (double) age / Math.max(1, duration));
        Vec3 next = origin.lerp(target, t);
        next = new Vec3(next.x, origin.y + (target.y - origin.y) * t * t, next.z);
        velocity = next.subtract(position());
        moveTo(w, next, true);
        if (t == 1 && drill == null && !isRemoved()) impact(w, target);
    }

    private void pursue(ServerLevel w) {
        if (track == null || !(w.getEntity(track) instanceof Strike enemy) || age > 160 || !enemy.airborne()) {
            discard();
            return;
        }
        Vec3 lead = Homing.lead(position(), 14, enemy.position(), enemy.velocity);
        Vec3 dir = Homing.turn(velocity.normalize(), lead.subtract(position()).normalize(), 32);
        Vec3 next = position().add(dir.scale(Math.min(14, distanceTo(enemy))));
        if (next.distanceToSqr(enemy.position()) < 16 || distanceToSqr(enemy) < 16) {
            Impact.send(w, enemy.position(), 2);
            enemy.discard();
            discard();
        } else moveTo(w, next, true);
    }

    private void moveTo(ServerLevel w, Vec3 next, boolean collide) {
        if (!next.isFinite() || !w.getWorldBorder().isWithinBounds(BlockPos.containing(next))) { discard(); return; }
        boolean ready = w.isPositionEntityTicking(BlockPos.containing(next)) && FireGrad.loaded(w, position(), next, 1);
        if (!detached && !ready) {
            if (getType() == Content.SAM_SHOT || dropTick > 0) discard();
            else {
                age--;
                VirtualFlights.park(w, this);
            }
            return;
        }
        if (collide && ready) {
            var hit = w.clip(new ClipContext(position(), next, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, this));
            if (hit.getType() == HitResult.Type.BLOCK) { impact(w, hit.getLocation()); return; }
        }
        velocity = next.subtract(position());
        float[] angles = FlightController.anglesTo(position(), next);
        setYRot(angles[0]);
        setXRot(angles[1]);
        setPos(next);
    }

    private void impact(ServerLevel w, Vec3 at) {
        if (getType() == Content.SAM_SHOT || !FireGrad.loaded(w, at, at, 16)
                || !w.getWorldBorder().isWithinBounds(BlockPos.containing(at))) { discard(); return; }
        if (getType() == Content.BOMB) {
            sound(w, ModSounds.BOMB_IMPACT);
            if (yieldKt() == 0) {
                Vec3 axis = velocity.lengthSqr() > 1e-8 ? velocity.normalize() : new Vec3(0,-1,0);
                drill = new BunkerDrill(axis, ua.zentix.incoming.strike.WeaponSpec.BUNKER.payload().article().impact().speed());
                setPos(at);
                Impact.send(w, at, 1);
                return;
            }
        }
        if (yieldKt() > 0) {
            if (w.getGameRules().get(WorldRules.NUCLEAR)) {
                var burst = new Strike(Content.BURST, w);
                if (air) at = at.add(0, 24, 0);
                burst.setup(at, at, owner, 0, yieldKt(), air);
                w.addFreshEntity(burst);
            }
        } else {
            float power = getType() == Content.LOITER ? 2 : getType() == Content.DRONE ? 3 : getType() == Content.MISSILE ? 5 : 6;
            Impact.send(w, at, power);
            Device.blackout(w, at, 18);
            boolean fuel = getType() == Content.DRONE || getType() == Content.MISSILE;
            w.explode(this, at.x, at.y, at.z, power, !fuel && fires(w), damageMode(w));
            if (fuel) FuelFires.impact(w, at, getType() == Content.DRONE ? WeaponType.DRONE : WeaponType.MISSILE);
        }
        discard();
    }

    @Override public boolean hurtServer(ServerLevel w, DamageSource source, float amount) {
        if (!airborne() || getType() == Content.BALLISTIC || amount <= 0) return false;
        discard();
        return true;
    }
    @Override public boolean isPickable() { return airborne(); }
    @Override public boolean canBeHitByProjectile() { return airborne(); }

    @Override protected void addAdditionalSaveData(ValueOutput out) {
        if (origin == null || target == null) return;
        if (!route.finished()) out.store("route", net.minecraft.nbt.CompoundTag.CODEC, route.save());
        out.store("origin", Vec3.CODEC, origin);
        out.store("target", Vec3.CODEC, target);
        out.store("velocity", Vec3.CODEC, velocity);
        if (owner != null) out.store("owner", UUIDUtil.CODEC, owner);
        if (drill != null) drill.save(out);
        out.putDouble("chased", chased);
        if (track != null) out.store("track", UUIDUtil.CODEC, track);
        out.putInt("age", age);
        if (paid) out.putBoolean("paid", true);
        out.putInt("delay", delay);
        out.putInt("duration", duration);
        out.putInt("drop", dropTick);
        out.putInt("yield", yieldKt());
        out.putBoolean("air", air);
    }
    @Override protected void readAdditionalSaveData(ValueInput in) {
        route = in.read("route", net.minecraft.nbt.CompoundTag.CODEC).map(Route::load).orElseGet(Route::direct);
        origin = in.read("origin", Vec3.CODEC).orElse(null);
        target = in.read("target", Vec3.CODEC).orElse(null);
        velocity = in.read("velocity", Vec3.CODEC).orElse(Vec3.ZERO);
        owner = in.read("owner", UUIDUtil.CODEC).orElse(null);
        chased = Math.clamp(in.getDoubleOr("chased", 0), 0, 3000);
        track = in.read("track", UUIDUtil.CODEC).orElse(null);
        age = Math.clamp(in.getIntOr("age", 0), 0, 74001);
        paid = in.getBooleanOr("paid", false);
        delay = Math.clamp(in.getIntOr("delay", 0), 0, 10000);
        duration = Math.clamp(in.getIntOr("duration", 0), 0, 72000);
        dropTick = in.getIntOr("drop", 0);
        air = in.getBooleanOr("air", false);
        entityData.set(AIR, air);
        if (origin != null && target != null) entityData.set(RELEASE, Math.max(0, (int) Math.ceil((origin.subtract(target).horizontalDistance() - 145) / 12)));
        entityData.set(YIELD, Math.clamp(in.getIntOr("yield", 0), 0, Loadout.Nuke.MAX_YIELD));
        entityData.set(START, (int) level().getGameTime() - age + delay);
        drill = getType() == Content.BOMB ? BunkerDrill.load(in) : null;
        setInvisible(delay > 0 || drill != null && drill.spent());
        steering.set(getYRot(), getXRot());
    }
}
