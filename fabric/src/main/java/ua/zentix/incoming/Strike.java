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
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.guidance.BombDrop;
import ua.zentix.incoming.util.Air;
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
    private GuidedFlight pilot;
    private BomberFlight bomber;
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
            if (this.pilot != null) this.pilot.lost(route.remaining(position(), target));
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
            if (this.pilot != null) this.pilot.lost(route.remaining(position(), target));
            track = null;
            return;
        }
        chased += moved;
        if (this.pilot != null) {
            this.pilot.chase(moved);
            this.pilot.motion(subject.getDeltaMovement());
        }
        target = next;
    }

    private Route route = Route.direct();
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
    private BlockPos underground;

    void bunkerGoal(BlockPos goal) { underground = goal; }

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
        return queue(world, from, aim, order, owner, delay, null, Route.direct());
    }

    static Strike queue(ServerLevel world, Vec3 from, Vec3 aim, Loadout order, UUID owner, int delay,
                        ua.zentix.incoming.entity.Launcher rack, Route route) {
        var type = switch (order.weapon()) {
            case DRONE -> Content.DRONE;
            case MISSILE -> Content.MISSILE;
            case BUNKER -> Content.BOMBER;
            case LOITER -> Content.LOITER;
            case NUKE -> Content.BALLISTIC;
            default -> throw new IllegalArgumentException("Grad uses its own entity");
        };
        var e = new Strike(type, world);
        e.route = route;
        if (type == Content.MISSILE || type == Content.DRONE || type == Content.LOITER) {
            e.pilot = new GuidedFlight(e, world);
            from = e.pilot.start(from, aim, rack, route);
        }
        e.setup(from, aim, owner, delay, order.nuclear() ? order.nuke().yieldKt() : 0,
                order.nuke().airBurst() && type != Content.BOMBER);
        if (type == Content.BOMBER) {
            e.bomber = new BomberFlight(from, aim, route, Vec3.ZERO, Air.of(world), world.getRandom().nextBoolean() ? 1 : -1);
            e.snapTo(from, e.bomber.flight.yaw(), 0);
            e.entityData.set(RELEASE, e.bomber.untilDrop(route.remaining(from, aim)));
        }
        if (e.pilot != null) e.snapTo(from, e.pilot.flight().yaw(), e.pilot.flight().pitch());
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
        entityData.set(YIELD, yield);
        entityData.set(START, (int) level().getGameTime() + delay);
        setInvisible(delay > 0);
        float[] angles = FlightController.anglesTo(from, aim);
        snapTo(from, angles[0], 0);
    }

    boolean redirect(Vec3 point, boolean dive) {
        boolean lancet = getType() == Content.LOITER;
        if ((!lancet && getType() != Content.DRONE) || !point.isFinite() || yieldKt() != 0
                || origin.distanceToSqr(point) > 5000.0 * 5000 || lancet && (pilot == null || !pilot.canRetarget())) return false;
        double moved = target.distanceTo(point);
        if (chased + moved > 3000) return false;
        chased += moved;
        if (pilot != null) pilot.retarget(moved, point, dive);
        route = Route.direct();
        target = point;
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
        } else if (getType() == Content.BOMBER) {
            if (dropTick > 0) {
                phase = FlightPhase.EGRESS;
                eta = 0;
            } else if (bomber != null) {
                eta = delay + bomber.untilDrop(route.remaining(position(), target)) + BomberFlight.LAW.fallTicks();
            }
        } else if (pilot != null) {
            phase = pilot.phase();
            eta = delay + pilot.remaining();
            if (phase != FlightPhase.LOITER)
                eta += (int)Math.ceil(route.remaining(position(), target) / pilot.air.cruiseSpeed());
        } else if (getType() == Content.BOMB) {
            phase = FlightPhase.TERMINAL;
        }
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
                || origin.distanceToSqr(target) > (getType() == Content.BOMBER ? FlightStatus.CARRIER_LIMIT * FlightStatus.CARRIER_LIMIT : 5000 * 5000) || !velocity.isFinite() || age > 74000) {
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
        if (pilot != null) pilot.motion(Vec3.ZERO);
        if (track != null && owner != null && w.getPlayerByUUID(owner) instanceof net.minecraft.server.level.ServerPlayer pilot
                && (getType() == Content.DRONE || getType() == Content.LOITER)) follow(w, pilot);
        if (pilot != null) {
            advanceGuided(w);
            return;
        }
        if (bomber != null) {
            if (bomber.exhausted()) discard();
            else if (getType() == Content.BOMBER) carrier(w);
            else fall(w);
            return;
        }
        if (getType() == Content.BALLISTIC) {
            double t = Math.min(1, (double) age / Math.max(1, duration));
            Vec3 next = origin.lerp(target, t * t * (3 - 2 * t)).add(0, Math.sin(Math.PI * t) * 800, 0);
            if (age >= duration) impact(w, target);
            else moveTo(w, next, age < 20 || duration - age < 20);
            return;
        }
        discard();
    }

    private void advanceGuided(ServerLevel w) {
        if (pilot.exhausted()) {
            if (yieldKt() == 0) impact(w, position());
            else discard();
            return;
        }
        Vec3 step = pilot.step(route, target);
        if (step.lengthSqr() == 0) return;
        boolean armed = pilot.armed(origin);
        if (armed && route.finished() && (getType() != Content.LOITER || pilot.phase() == FlightPhase.TERMINAL)
                && (position().distanceTo(target) <= pilot.speed() + pilot.air.reachPad()
                || air && yieldKt() > 0 && target.subtract(position()).horizontalDistance() <= 2 * pilot.speed() + 12)) {
            impact(w, target);
            return;
        }
        Vec3 next = position().add(step);
        if (!next.isFinite() || !w.getWorldBorder().isWithinBounds(BlockPos.containing(next))) {
            discard();
            return;
        }
        double nose = pilot.air.noseLength();
        Vec3 forward = pilot.flight().forward();
        Vec3 from = position().add(forward.scale(nose * 0.5));
        Vec3 to = next.add(forward.scale(nose));
        if (FireGrad.loaded(w, from, to, 1)) {
            var wall = w.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, this));
            boolean blocked = wall.getType() != HitResult.Type.MISS;
            if (armed && !detached) {
                var victim = ua.zentix.incoming.entity.flight.ProximityFuse.victim(w, this, from,
                        blocked ? wall.getLocation() : to, pilot.speed(), track, owner);
                if (victim != null) {
                    impact(w, victim.getBoundingBox().getCenter());
                    return;
                }
            }
            if (blocked) {
                if (armed) impact(w, wall.getLocation());
                else discard();
                return;
            }
        }
        // Move exactly once even when crossing the simulation boundary. Do not replay
        // an already integrated controller turn or consume the same mission leg twice.
        velocity = step;
        setYRot(pilot.flight().yaw());
        setXRot(pilot.flight().pitch());
        if (!detached && (!w.isPositionEntityTicking(BlockPos.containing(next))
                || !FireGrad.loaded(w, position(), next, 1))) VirtualFlights.park(w, this, next);
        else setPos(next);
    }

    private void carrier(ServerLevel w) {
        Vec3 surface = dropTick > 0 ? target : BomberFlight.surface(w, target);
        if (dropTick == 0 && bomber.release(position(), surface, route)) {
            Vec3 start = position().add(0, -BombDrop.DROP_BELOW, 0);
            var bomb = new Strike(Content.BOMB, w);
            bomb.setup(start, surface, owner, 0, yieldKt(), false);
            bomb.underground = underground;
            bomb.velocity = bomber.velocity();
            bomb.bomber = new BomberFlight(start, surface, bomb.route, bomb.velocity, bomber.weather(), 1);
            bomb.snapTo(start, bomb.bomber.flight.yaw(), bomb.bomber.flight.pitch());
            if (detached) VirtualFlights.park(w, bomb);
            else if (!w.addFreshEntity(bomb)) { discard(); return; }
            dropTick = age;
            entityData.set(RELEASE, age);
        }
        int egress = dropTick > 0 ? age - dropTick : -1;
        if (egress >= BomberFlight.LAW.egressTicks() || detached && egress >= 0) {
            discard();
            return;
        }
        if (egress < 0) {
            int eta = bomber.untilDrop(route.remaining(position(), surface));
            // Keep the doors shut on a missed approach.
            int predicted = eta == 0 ? age + 10 : age + eta;
            if (Math.abs(predicted - entityData.get(RELEASE)) > 1) entityData.set(RELEASE, predicted);
        }
        moveAirframe(w, bomber.fly(position(), surface, route, egress), false);
    }

    private void fall(ServerLevel w) {
        Vec3 step = bomber.fall(position(), underground == null ? target : Vec3.atCenterOf(underground));
        if (position().distanceTo(target) <= bomber.speed() + BombDrop.REACH_PAD) {
            velocity = step;
            setYRot(bomber.flight.yaw());
            setXRot(bomber.flight.pitch());
            impact(w, target);
            return;
        }
        moveAirframe(w, step, true);
    }

    private void moveAirframe(ServerLevel w, Vec3 step, boolean payload) {
        Vec3 next = position().add(step);
        if (!next.isFinite() || !w.getWorldBorder().isWithinBounds(BlockPos.containing(next))) {
            discard();
            return;
        }
        velocity = step;
        setYRot(bomber.flight.yaw());
        setXRot(bomber.flight.pitch());
        if (payload) {
            Vec3 nose = bomber.flight.forward().scale(BombDrop.NOSE);
            Vec3 from = position().add(nose.scale(0.5)), to = next.add(nose);
            if (FireGrad.loaded(w, from, to, 1)) {
                var hit = w.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, this));
                if (hit.getType() != HitResult.Type.MISS) { impact(w, hit.getLocation()); return; }
            }
        }
        if (!detached && (!w.isPositionEntityTicking(BlockPos.containing(next))
                || !FireGrad.loaded(w, position(), next, 1))) {
            if (dropTick > 0) discard();
            else VirtualFlights.park(w, this, next);
        } else setPos(next);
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
                drill = new BunkerDrill(axis, velocity.length() * 20);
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
        if (underground != null) out.store("bunkerGoal", BlockPos.CODEC, underground);
        if (drill != null) drill.save(out);
        if (bomber != null && drill == null) out.store("bombing", net.minecraft.nbt.CompoundTag.CODEC, bomber.save());
        if (pilot != null) out.store("autopilot", net.minecraft.nbt.CompoundTag.CODEC, pilot.save());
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
        entityData.set(YIELD, Math.clamp(in.getIntOr("yield", 0), 0, Loadout.Nuke.MAX_YIELD));
        entityData.set(START, (int) level().getGameTime() - age + delay);
        underground = in.read("bunkerGoal", BlockPos.CODEC).orElse(null);
        drill = getType() == Content.BOMB ? BunkerDrill.load(in) : null;
        if (drill == null && origin != null && target != null && (getType() == Content.BOMBER || getType() == Content.BOMB)) {
            bomber = new BomberFlight(position(), target, route, velocity, Air.of(level()), 1);
            in.read("bombing", net.minecraft.nbt.CompoundTag.CODEC).ifPresent(bomber::load);
            entityData.set(RELEASE, dropTick > 0 ? dropTick : age + bomber.untilDrop(route.remaining(position(), target)));
        }
        setInvisible(delay > 0 || drill != null && drill.spent());
        if (level() instanceof ServerLevel world && (getType() == Content.MISSILE || getType() == Content.DRONE || getType() == Content.LOITER)
                && target != null && origin != null) {
            pilot = new GuidedFlight(this, world);
            var state = in.read("autopilot", net.minecraft.nbt.CompoundTag.CODEC);
            if (state.isPresent()) pilot.load(state.get());
            else pilot.start(position(), target, null, route);
        }
    }
}
