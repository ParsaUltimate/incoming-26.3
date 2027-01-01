package ua.zentix.incoming;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.entity.Launcher;
import ua.zentix.incoming.entity.flight.ProximityFuse;
import ua.zentix.incoming.guidance.AltitudeHold;
import ua.zentix.incoming.guidance.Craft;
import ua.zentix.incoming.guidance.DroneAutopilot;
import ua.zentix.incoming.guidance.FlightController;
import ua.zentix.incoming.guidance.MissileAutopilot;
import ua.zentix.incoming.guidance.Mission;
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.strike.WeaponSpec;
import ua.zentix.incoming.strike.WeaponType;
import ua.zentix.incoming.util.Relief;
import ua.zentix.incoming.util.Terrain;

/** Server adapter for the shared autopilots. Both detached and tracked flights use this state. */
final class GuidedFlight implements Craft {
    private final Strike entity;
    private final ServerLevel level;
    private final WeaponSpec spec;
    final WeaponSpec.Airframe air;
    private final DroneAutopilot drone;
    private final MissileAutopilot missile;
    private final LancetPilot lancet;
    private Vec3 motion = Vec3.ZERO;
    private final FlightController flight = new FlightController(0, 0);
    private final AltitudeHold altitude = new AltitudeHold();
    private FlightPhase phase = FlightPhase.CRUISE;
    private int phaseAge;
    private double speed;
    private boolean ground;
    private Mission mission;

    GuidedFlight(Strike entity, ServerLevel level) {
        this.entity = entity;
        this.level = level;
        boolean shahed = entity.getType() == Content.DRONE;
        lancet = entity.getType() == Content.LOITER ? new LancetPilot() : null;
        spec = (shahed ? WeaponType.DRONE : lancet != null ? WeaponType.LOITER : WeaponType.MISSILE).spec();
        air = spec.airframe();
        drone = shahed ? new DroneAutopilot(air) : null;
        missile = shahed || lancet != null ? null : new MissileAutopilot(air);
    }

    Vec3 start(Vec3 from, Vec3 aim, Launcher rack, Route route) {
        ground = rack != null;
        if (ground) {
            flight.set(rack.yaw(), -rack.elevation());
            phase = FlightPhase.READY;
            if (drone != null) drone.fromLauncher(from, aim);
        } else {
            double surface = relief((int)Math.floor(from.x), (int)Math.floor(from.z));
            double y = lancet != null ? from.y : drone != null ? drone.airborneAltitude(from, aim, surface) : missile.airborneAltitude(aim, surface);
            from = new Vec3(from.x, y, from.z);
            speed = air.cruiseSpeed();
            var bearing = FlightController.anglesTo(from, route.finished() ? aim : route.current());
            // An airborne launch inside the final turn circle has already entered
            // the dive. Starting level here would carry it past a close target.
            boolean diving = lancet == null && route.finished() && from.subtract(aim).horizontalDistance() < spec.capture()
                    && bearing[1] > 0;
            flight.set(bearing[0], diving ? bearing[1] : 0);
            if (diving) phase = FlightPhase.TERMINAL;
            if (missile != null) missile.approach(from.subtract(aim).horizontalDistance());
        }
        altitude.reset(from.y);
        mission = Mission.plan(route.remaining(from, aim), air.cruiseSpeed());
        if (lancet != null) mission.extend(lancet.start(level.getRandom(), level.getGameRules().get(WorldRules.LOITER),
                from, aim, ground));
        return from;
    }

    @Override public FlightController flight() { return flight; }
    @Override public Vec3 position() { return entity.position(); }
    @Override public AltitudeHold altitude() { return altitude; }
    @Override public double speed() { return speed; }
    @Override public void setSpeed(double value) { speed = value; }
    @Override public FlightPhase phase() { return phase; }
    @Override public int phaseAge() { return phaseAge; }
    @Override public void setPhase(FlightPhase next) {
        if (phase != next) { phase = next; phaseAge = 0; }
    }
    @Override public double relief(int x, int z) {
        return Terrain.height(level, Heightmap.Types.MOTION_BLOCKING, x, z);
    }
    @Override public Relief reliefSurvey() {
        return new Relief.Survey((cx, cz) -> {
            var chunk = level.getChunkSource().getChunkNow(cx, cz);
            return chunk == null ? (x, z) -> level.getMinY()
                    : (x, z) -> chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
        });
    }

    @Override public double clearAlong(Vec3 to, double margin) {
        var pos = position();
        Vec3 end = Terrain.readyUntil(level, pos, to);
        if (end.distanceToSqr(pos) < 1e-10) return Double.POSITIVE_INFINITY;
        var hit = level.clip(new ClipContext(pos, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, entity));
        if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceTo(to) <= margin)
            return Double.POSITIVE_INFINITY;
        return pos.distanceTo(hit.getLocation());
    }

    boolean armed(Vec3 origin) { return ProximityFuse.armed(phase, position(), ground ? origin : null); }
    boolean canRetarget() { return lancet == null || lancet.canRetarget(this); }
    void retarget(double moved, Vec3 point, boolean dive) {
        mission.retarget(moved);
        motion = Vec3.ZERO;
        if (lancet != null) lancet.retarget(this, point, dive);
    }
    int remaining() { return lancet == null ? 0 : lancet.remaining(this); }
    void motion(Vec3 value) { motion = value.lengthSqr() < 64 ? value : Vec3.ZERO; }
    void chase(double moved) { mission.chase(moved); }
    void lost(double path) { mission.lose(path, air.cruiseSpeed()); }
    boolean exhausted() { return mission.exhausted(); }

    Vec3 step(Route route, Vec3 aim) {
        phaseAge++;
        if (phase == FlightPhase.READY) setPhase(FlightPhase.IGNITION);
        if (phase == FlightPhase.IGNITION) {
            if (phaseAge >= air.launchProfile().ignitionTicks()) setPhase(FlightPhase.BOOST);
            return Vec3.ZERO;
        }
        if (phase == FlightPhase.BOOST) {
            var booster = air.launchProfile();
            speed = booster.boost(flight, speed, phaseAge);
            if (phaseAge >= booster.boostTicks()) setPhase(FlightPhase.CLIMB);
        } else {
            if (!route.finished()) {
                route.update(position(), spec.capture());
                if (route.finished() && missile != null && route.byOperator())
                    missile.approach(position().subtract(aim).horizontalDistance());
            }
            var nav = route.finished() ? aim : new Vec3(route.current().x, aim.y, route.current().z);
            if (lancet != null) lancet.fly(this, aim, nav, route.finished(), motion);
            else if (drone != null) drone.fly(this, aim, nav, route.finished());
            else missile.fly(this, aim, nav, route.finished());
        }
        mission.spend(speed);
        return flight.forward().scale(speed);
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        flight.save(tag);
        tag.putString("phase", phase.getSerializedName());
        tag.putInt("phase_age", phaseAge);
        tag.putDouble("speed", speed);
        tag.putDouble("filter", altitude.filter());
        tag.putBoolean("ground", ground);
        tag.put("mission", mission.save());
        if (lancet != null) lancet.save(tag);
        else if (drone != null) tag.putDouble("cruise_alt", drone.cruiseAlt());
        else tag.putBoolean("pop_up", missile.popUp());
        return tag;
    }

    void load(CompoundTag tag) {
        flight.load(tag);
        phase = FlightPhase.byName(tag.getStringOr("phase", "CRUISE"));
        phaseAge = Math.clamp(tag.getIntOr("phase_age", 0), 0, 74001);
        speed = Math.clamp(tag.getDoubleOr("speed", air.cruiseSpeed()), 0, 128);
        altitude.reset(tag.getDoubleOr("filter", position().y));
        ground = tag.getBooleanOr("ground", false);
        mission = Mission.load(tag.getCompoundOrEmpty("mission"));
        if (lancet != null) lancet.load(tag);
        else if (drone != null) drone.setCruiseAlt(tag.getDoubleOr("cruise_alt", position().y));
        else missile.setPopUp(tag.getBooleanOr("pop_up", true));
    }
}
