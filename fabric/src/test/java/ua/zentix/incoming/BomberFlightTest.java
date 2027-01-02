package ua.zentix.incoming;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import ua.zentix.incoming.guidance.BombDrop;
import ua.zentix.incoming.guidance.Route;
import ua.zentix.incoming.strike.Waypoints;
import ua.zentix.incoming.strike.WeaponType;
import ua.zentix.incoming.util.Air;
import ua.zentix.incoming.util.Wind;

import static org.junit.jupiter.api.Assertions.*;

class BomberFlightTest {
    private final Vec3 aim = new Vec3(8.5, 125.5, 8.5);
    private final Air wind = new Air(new Wind(0.7, 9), 3, 0.5);

    @Test void distantTelemetryIsBounded() {
        var approach = BomberFlight.approach(Vec3.ZERO, aim, Waypoints.NONE);
        var row = new FlightStatus.Row(UUID.randomUUID(), WeaponType.BUNKER, approach.start(), aim, 0, 820, false);
        var buf = Unpooled.buffer();
        try {
            FlightStatus.Row.CODEC.encode(buf, row);
            assertEquals(row, FlightStatus.Row.CODEC.decode(buf));
            assertThrows(IllegalArgumentException.class, () -> new FlightStatus.Row(row.id(), row.weapon(),
                    aim.add(45001, 0, 0), aim, 0, 820, false));
        } finally { buf.release(); }
    }

    @Test void levelRunAndDeparture() {
        var path = BomberFlight.approach(aim.add(0, 0, -24), aim, Waypoints.NONE);
        var pos = path.start();
        assertEquals(9745, pos.subtract(aim).horizontalDistance(), 1e-6);
        assertEquals(170, pos.y - aim.y, 1e-6);
        var pilot = new BomberFlight(pos, aim, path.route(), Vec3.ZERO, wind, -1);
        int ticks = 0;
        while (!pilot.release(pos, aim, path.route())) {
            assertTrue(++ticks <= 802);
            pos = pos.add(pilot.fly(pos, aim, path.route(), -1));
        }
        assertTrue(ticks >= 799);
        assertEquals(0, BombDrop.miss(pos, pilot.velocity(), aim));
        var before = pos;
        for (int t = 0; t < 65; t++) pos = pos.add(pilot.fly(pos, aim, path.route(), t));
        assertTrue(pos.y > before.y && Math.abs(pilot.flight.yaw()) > 40);
    }

    @Test void windAndControlsResumeDuringFall() {
        Vec3 pos = aim.add(0,166,-145);
        var bomb = new BomberFlight(pos, aim, Route.direct(), new Vec3(0,0,12), wind, -1);
        for (int t = 0; t < 6; t++) pos = pos.add(bomb.fall(pos, aim));
        var copy = new BomberFlight(pos, aim, Route.direct(), Vec3.ZERO, Air.CALM, 1);
        copy.load(bomb.save());
        for (int t = 0; t < 30; t++) {
            var step = bomb.fall(pos, aim);
            assertEquals(step, copy.fall(pos, aim));
            assertEquals(bomb.save(), copy.save());
            if (pos.distanceTo(aim) <= bomb.speed() + BombDrop.REACH_PAD) {
                assertTrue(bomb.flight.pitch() > 45);
                return;
            }
            pos = pos.add(step);
        }
        fail("No arrival");
    }

    @Test void waypointsFinishBeforeRelease() {
        var via = new Waypoints(List.of(aim.add(-4200,0,-5200), aim.add(0,0,-4500)));
        var path = BomberFlight.approach(Vec3.ZERO, aim, via);
        Vec3 pos = path.start();
        var pilot = new BomberFlight(pos, aim, path.route(), Vec3.ZERO, wind, 1);
        assertEquals(3, path.route().size());
        for (int t = 0; t < 2100; t++) {
            if (pilot.release(pos, aim, path.route())) {
                assertTrue(path.route().finished());
                assertEquals(0, BombDrop.miss(pos, pilot.velocity(), aim));
                return;
            }
            assertFalse(pilot.exhausted());
            pos = pos.add(pilot.fly(pos, aim, path.route(), -1));
        }
        fail("No release");
    }
}
