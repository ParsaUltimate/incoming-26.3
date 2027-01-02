package ua.zentix.incoming;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.guidance.Autopilot;
import ua.zentix.incoming.guidance.Bearing;
import ua.zentix.incoming.guidance.ClimbOut;
import ua.zentix.incoming.guidance.Craft;
import ua.zentix.incoming.guidance.Dive;
import ua.zentix.incoming.guidance.Orbit;
import ua.zentix.incoming.strike.WeaponSpec;

/** Lancet approach, orbit capture, terminal attack and missed approach from LoiterEntity. */
final class LancetPilot {
    private static final WeaponSpec.Airframe AIR = WeaponSpec.LOITER.airframe();
    private static final WeaponSpec.Handling HANDLING = AIR.handling();
    private static final WeaponSpec.Loiter LAW = HANDLING.loiter();
    private final ClimbOut climb = new ClimbOut();
    private int ticks;
    private Orbit orbit;
    private double altitude;
    private boolean strike;
    private double closest = Double.MAX_VALUE;

    double start(RandomSource random, int seconds, Vec3 from, Vec3 aim, boolean rail) {
        ticks = (int)(seconds * 20 * (LAW.variationMin() + LAW.variationSpread() * random.nextDouble()));
        int side = random.nextBoolean() ? 1 : -1;
        orbit = new Orbit(LAW.radius() * (LAW.variationMin() + LAW.variationSpread() * random.nextDouble()), side);
        altitude = Math.max(from.y + (rail ? LAW.launchClearance() : 0), aim.y + AIR.cruiseHeight());
        return ticks * AIR.cruiseSpeed() + LAW.diveTicks() * AIR.diveSpeed();
    }

    boolean canRetarget(Craft c) { return !strike && c.phase() != FlightPhase.TERMINAL; }

    void retarget(Craft c, Vec3 point, boolean now) {
        strike = now || Bearing.of(c.position(), point).horizontal() < LAW.strikeNow();
        if (!strike && c.phase() == FlightPhase.LOITER) c.setPhase(FlightPhase.CRUISE);
        altitude = Math.max(altitude, point.y + AIR.cruiseHeight());
    }

    int remaining(Craft c) {
        if (c.phase() == FlightPhase.TERMINAL) return 0;
        int elapsed = c.phase() == FlightPhase.LOITER ? c.phaseAge() : 0;
        return LAW.diveTicks() + (strike ? 0 : Math.max(0, ticks - elapsed));
    }

    void fly(Craft c, Vec3 aim, Vec3 nav, boolean finalLeg, Vec3 motion) {
        var b = Bearing.of(c.position(), aim);
        var flight = c.flight();
        var phase = c.phase();
        if (phase == FlightPhase.TERMINAL) {
            closest = Math.min(closest, b.distance());
            if (b.distance() > closest + LAW.missedBy()) {
                strike = true;
                c.setPhase(FlightPhase.LOITER);
            } else {
                Dive.steer(flight, c.position(), c.speed(), aim, motion, HANDLING.dive());
                c.throttle(AIR, AIR.diveSpeed());
            }
            return;
        }
        var pos = c.position();
        double yaw = Math.toRadians(flight.yaw());
        double look = AIR.reliefLookahead();
        double floor = Autopilot.reliefAlong(new double[]{pos.x, pos.z, pos.x - Math.sin(yaw) * look,
                pos.z + Math.cos(yaw) * look}, c.reliefSurvey()) + LAW.terrainClearance();
        c.throttle(AIR, AIR.cruiseSpeed());
        if (phase == FlightPhase.LOITER) {
            c.holdAltitude(Math.max(aim.y + AIR.cruiseHeight(), floor), LAW.altitudeGain(), HANDLING, HANDLING.cruise());
            orbit.steer(flight, pos, aim, motion, c.speed());
            if ((strike || c.phaseAge() >= ticks) && b.pitch() >= LAW.divePitch()) dive(c);
            return;
        }
        boolean climbing = phase == FlightPhase.CLIMB;
        var agility = climbing ? HANDLING.climb() : HANDLING.cruise();
        double gain = climbing ? LAW.climbYawGain() : LAW.cruiseYawGain();
        double reach = Math.min(ClimbOut.REACH, nav.subtract(pos).horizontalDistance());
        climb.measure(c, nav, Autopilot.Turn.of(gain, agility), HANDLING.climbAngle(), reach, orbit.side());
        altitude = Math.max(altitude, climb.ridge() + LAW.terrainClearance());
        c.holdAltitude(Math.max(altitude, floor), LAW.altitudeGain(), HANDLING, agility);
        int circle = climb.circle(pos);
        if (circle != 0) {
            flight.steerYaw(flight.yaw() + circle * 90.0, gain, agility.turnRate(), agility.turnAccel());
        } else if (climbing || !finalLeg || strike) {
            flight.steerYaw(Bearing.of(pos, nav).yaw(), gain, agility.turnRate(), agility.turnAccel());
            if (!climbing && finalLeg && (b.pitch() >= LAW.immediateDivePitch()
                    || b.horizontal() <= orbit.radius() + LAW.immediateDivePad())) dive(c);
        } else {
            orbit.steer(flight, pos, aim, motion, c.speed());
            if (orbit.captured(pos, aim, motion, c.speed(), flight.yaw())) c.setPhase(FlightPhase.LOITER);
        }
        if (climbing && c.phaseAge() > LAW.climbTicks()) c.setPhase(FlightPhase.CRUISE);
    }

    private void dive(Craft c) {
        closest = Double.MAX_VALUE;
        c.setPhase(FlightPhase.TERMINAL);
    }

    void save(CompoundTag tag) {
        tag.putInt("loiter_ticks", ticks);
        tag.putInt("orbit_side", orbit.side());
        tag.putDouble("orbit_radius", orbit.radius());
        tag.putDouble("cruise_alt", altitude);
        tag.putDouble("closest", closest);
        tag.putBoolean("strike_now", strike);
    }

    void load(CompoundTag tag) {
        ticks = Math.max(0, tag.getIntOr("loiter_ticks", 0));
        orbit = new Orbit(tag.getDoubleOr("orbit_radius", LAW.radius()), tag.getIntOr("orbit_side", 1) < 0 ? -1 : 1);
        altitude = tag.getDoubleOr("cruise_alt", 0);
        closest = tag.getDoubleOr("closest", Double.MAX_VALUE);
        strike = tag.getBooleanOr("strike_now", false);
    }
}
