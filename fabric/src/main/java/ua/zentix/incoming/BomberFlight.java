package ua.zentix.incoming;

import java.util.ArrayList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.guidance.Autopilot;
import ua.zentix.incoming.guidance.Bearing;
import ua.zentix.incoming.guidance.BombDrop;
import ua.zentix.incoming.guidance.FlightController;
import ua.zentix.incoming.guidance.Mission;
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.strike.Waypoints;
import ua.zentix.incoming.strike.WeaponSpec;
import ua.zentix.incoming.util.Air;
import ua.zentix.incoming.util.Terrain;
import ua.zentix.incoming.util.Wind;

/** B-2 and its released payload use the same controller on either side of the simulation boundary. */
final class BomberFlight {
    private static final WeaponSpec SPEC = WeaponSpec.BUNKER;
    private static final WeaponSpec.Airframe AIR = SPEC.airframe();
    static final WeaponSpec.Bombing LAW = AIR.handling().bombing();
    private static final double RATIO = SPEC.route().gameFinalLeg() / AIR.gameHeight();
    private static final double LINE = RATIO * AIR.cruiseHeight();
    final FlightController flight;
    private Mission mission;
    private Air weather;
    private double speed;
    private Vec3 drift = Vec3.ZERO;
    private int side;

    record Approach(Vec3 start, Route route) {}

    static Vec3 surface(ServerLevel world, Vec3 aim) {
        int y = Terrain.height(world, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(aim.x), Mth.floor(aim.z));
        return y <= world.getMinY() ? aim : new Vec3(aim.x, y - 0.5, aim.z);
    }

    static Approach approach(Vec3 from, Vec3 aim, Waypoints via) {
        double lead = AIR.cruiseSpeed() * SPEC.route().seconds() * 20 + LINE;
        Vec3 course = aim.subtract(from).horizontal().normalize();
        if (course.lengthSqr() < 1e-6) course = new Vec3(0, 0, 1);
        Vec3 start = via.isEmpty() ? aim.subtract(course.scale(lead)) : via.afar(aim, lead);
        start = new Vec3(start.x, aim.y + AIR.cruiseHeight(), start.z);
        if (via.isEmpty()) return new Approach(start, Route.direct());
        var points = new ArrayList<>(via.points());
        Vec3 last = points.getLast();
        Vec3 dir = aim.subtract(last).horizontal();
        if (dir.lengthSqr() < 1e-6) dir = last.subtract(points.size() > 1 ? points.get(points.size()-2) : start).horizontal();
        if (dir.lengthSqr() < 1e-6) dir = new Vec3(0, 0, 1);
        double run = LINE + 2 * WeaponSpec.turnRadius(AIR.cruiseSpeed(), AIR.turnRate());
        points.add(aim.horizontal().subtract(dir.normalize().scale(run)));
        return new Approach(start, Route.operator(points, start));
    }

    BomberFlight(Vec3 start, Vec3 target, Route route, Vec3 inherited, Air weather, int side) {
        float[] a = inherited.lengthSqr() > 0 ? FlightController.anglesTo(Vec3.ZERO, inherited)
                : FlightController.anglesTo(start, route.finished() ? target : route.current());
        flight = new FlightController(a[0], inherited.lengthSqr() > 0 ? a[1] : 0);
        this.weather = weather;
        this.side = side;
        speed = inherited.lengthSqr() > 0 ? inherited.length() : AIR.cruiseSpeed();
        mission = inherited.lengthSqr() > 0
                ? Mission.of(Math.max(SPEC.payload().range(), start.distanceTo(target) * Mission.PATH_MARGIN))
                : Mission.plan(route.remaining(start, target) + AIR.cruiseHeight(), speed);
    }

    int untilDrop(double distance) {
        return (int)Math.ceil(Math.max(0, distance - LINE) / AIR.cruiseSpeed());
    }

    boolean exhausted() { return mission.exhausted() || !(speed > 0 && speed < 128); }
    Vec3 velocity() { return flight.forward().scale(speed); }
    double speed() { return speed; }
    Air weather() { return weather; }

    boolean release(Vec3 pos, Vec3 drop, Route route) {
        route.update(pos, SPEC.capture());
        return route.finished() && !BombDrop.passed(pos, drop, flight.yaw())
                && BombDrop.releaseNow(pos, velocity(), drop, RATIO);
    }

    Vec3 fly(Vec3 pos, Vec3 drop, Route route, int egress) {
        var climb = AIR.handling().climb();
        var cruise = AIR.handling().cruise();
        if (egress >= 0) {
            flight.holdPitch(LAW.egressPitch(), LAW.egressPitchGain(), climb.pitchRate(), climb.pitchAccel());
            if (egress < LAW.egressTurnTicks()) {
                flight.steerYaw(flight.yaw() + LAW.egressYawLead() * side, LAW.egressYawGain(), climb.turnRate(), climb.turnAccel());
            } else flight.settleYaw(climb.turnAccel());
        } else {
            double error = pos.y - drop.y - AIR.cruiseHeight();
            flight.holdPitch(Mth.clamp(error * LAW.pitchPerBlock(), -LAW.levelChangePitch(), LAW.levelChangePitch()),
                    LAW.cruisePitchGain(), cruise.pitchRate(), cruise.pitchAccel());
            Vec3 nav = route.finished() ? drop : route.current();
            var b = Bearing.of(pos, nav);
            if (!route.finished() || b.horizontal() > LINE + LAW.turnClearance()) {
                if (Autopilot.insideTurn(pos, flight.forward(), speed, nav, AIR.turnRate())) flight.settleYaw(cruise.turnAccel());
                else flight.steerYaw(b.yaw(), LAW.cruiseYawGain(), AIR.turnRate(), cruise.turnAccel());
            }
        }
        speed = AIR.airspeed(speed, AIR.cruiseSpeed(), flight.forward().y);
        mission.spend(speed);
        return velocity();
    }

    Vec3 fall(Vec3 pos, Vec3 aim) {
        speed = BombDrop.steer(flight, pos, speed, aim);
        Vec3 wind = new Vec3(weather.windX(pos.y) / 20, 0, weather.windZ(pos.y) / 20);
        drift = BombDrop.drift(drift, wind, speed);
        Vec3 step = velocity().add(drift);
        mission.spend(step.length());
        return step;
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        flight.save(tag);
        tag.put("mission", mission.save());
        tag.putInt("side", side);
        tag.putDouble("speed", speed);
        tag.putDouble("driftX", drift.x);
        tag.putDouble("driftZ", drift.z);
        tag.putDouble("direction", weather.wind().direction());
        tag.putDouble("wind", weather.wind().speed());
        tag.putDouble("stability", weather.stability());
        return tag;
    }

    void load(CompoundTag tag) {
        flight.load(tag);
        mission = Mission.load(tag.getCompoundOrEmpty("mission"));
        side = tag.getIntOr("side", 1) < 0 ? -1 : 1;
        speed = tag.getDoubleOr("speed", 0);
        drift = new Vec3(tag.getDoubleOr("driftX", 0), 0, tag.getDoubleOr("driftZ", 0));
        weather = new Air(new Wind(tag.getDoubleOr("direction", 0), tag.getDoubleOr("wind", 0)),
                tag.getDoubleOr("stability", 3), 0.5);
    }
}
