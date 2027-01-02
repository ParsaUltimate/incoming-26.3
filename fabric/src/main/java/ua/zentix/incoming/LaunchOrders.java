package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.entity.Launcher;
import ua.zentix.incoming.entity.flight.ProximityFuse;
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.strike.Waypoints;
import ua.zentix.incoming.strike.WeaponSpec;
import ua.zentix.incoming.util.Local;
import ua.zentix.incoming.guidance.FlightController;
import ua.zentix.incoming.strike.LaunchSite;
import ua.zentix.incoming.strike.WeaponType;

/** Placement and heading policy for player and operator orders. */
final class LaunchOrders {
    private LaunchOrders() {}

    static Launcher mobile(ServerPlayer p, WeaponType weapon, Vec3 target) {
        return place(p.level(), LaunchSite.Post.of(p), p, weapon, target);
    }

    private static Route loop(Vec3 start, Vec3 aim, Vec3 direction, WeaponSpec spec, double travelled, int side) {
        double length = spec.airframe().cruiseSpeed() * spec.route().seconds() * 20;
        double entry = Math.max(spec.finalLeg(), aim.subtract(start).horizontalDistance() + 150);
        return Route.plan(start, aim, direction, Math.max(0, length - travelled), entry, side);
    }

    /** Keep the initial path on the checked rail heading through the arming gate. */
    static Route route(Launcher rack, WeaponSpec spec, Vec3 rail, Vec3 aim, Waypoints via,
                       long seed, int round, int total) {
        boolean guidedRail = rack != null && spec.launch() == WeaponSpec.Launch.GUIDED;
        var start = guidedRail ? rail.add(Local.horizontal(rack.yaw()).scale(ProximityFuse.ARM_DISTANCE)) : rail;
        Route route;
        if (!via.isEmpty()) route = via.route(start);
        else if (guidedRail) {
            var direction = aim.subtract(rail).horizontal().normalize();
            var left = loop(start, aim, direction, spec, ProximityFuse.ARM_DISTANCE, 1);
            var right = loop(start, aim, direction, spec, ProximityFuse.ARM_DISTANCE, -1);
            var forward = Local.horizontal(rack.yaw());
            route = left.current().subtract(start).dot(forward) > right.current().subtract(start).dot(forward) ? left : right;
        } else return Route.direct();
        var lanes = spec.lanes();
        route = route.inLane(lanes.offset(seed, round, total), lanes.exit(), lanes.converge(), aim);
        return guidedRail ? route.after(start, rail) : route;
    }

    static Launcher place(ServerLevel level, LaunchSite.Post post, ServerPlayer actor, WeaponType weapon, Vec3 target) {
        if (weapon.spec().rack() == null || post == null) return null;
        long now = level.getGameTime();
        boolean guided = weapon.spec().launch() == WeaponSpec.Launch.GUIDED;
        var budget = new LaunchSite.Budget();
        var existing = LaunchSite.existing(level, post, weapon, l -> {
            if (actor != null && !actor.mayInteract(level, l.blockPosition())) return false;
            float yaw = guided ? l.yaw() : l.turnedYaw(FlightController.anglesTo(l.position(), target)[0], now);
            return LaunchSite.clearAhead(level, l.position(), yaw, weapon, target, budget);
        });
        if (existing != null) {
            if (!guided) existing.turnTo(FlightController.anglesTo(existing.position(), target)[0], now);
            return existing;
        }
        if (budget.out()) return null;
        var pick = LaunchSite.findClear(level, post, weapon, target,
                site -> {
                    if (!guided) return new float[]{FlightController.anglesTo(site, target)[0]};
                    var direction = target.subtract(site).horizontal().normalize();
                    int side = level.getRandom().nextBoolean() ? 1 : -1;
                    return new float[]{
                            FlightController.anglesTo(site, loop(site, target, direction, weapon.spec(), 0, side).current())[0],
                            FlightController.anglesTo(site, loop(site, target, direction, weapon.spec(), 0, -side).current())[0]};
                }, guided ? 90 : 0, budget);
        if (pick == null || actor != null && !actor.mayInteract(level, BlockPos.containing(pick.site()))) return null;
        return LaunchSite.deploy(level, pick.site(), pick.yaw(), weapon, post);
    }
}
