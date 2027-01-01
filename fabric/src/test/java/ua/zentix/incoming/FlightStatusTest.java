package ua.zentix.incoming;

import io.netty.buffer.Unpooled;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.strike.WeaponType;

import static org.junit.jupiter.api.Assertions.*;

class FlightStatusTest {
    private static FlightStatus.Row sample(WeaponType weapon) {
        return new FlightStatus.Row(UUID.randomUUID(), weapon, new Vec3(-4095, 764, 0), new Vec3(1, 226, 0),
                FlightPhase.CRUISE.ordinal(), 72000, weapon == WeaponType.NUKE);
    }

    @Test void roundTripEveryWeaponAndClear() {
        var buf = Unpooled.buffer();
        try {
            var orders = new FlightStatus(9000000000L, WeaponType.menu().stream().map(FlightStatusTest::sample).toList());
            var clear = new FlightStatus(orders.tick() + FlightStatus.PERIOD, List.of());
            FlightStatus.CODEC.encode(buf, orders);
            FlightStatus.CODEC.encode(buf, clear);
            assertEquals(orders, FlightStatus.CODEC.decode(buf));
            assertEquals(clear, FlightStatus.CODEC.decode(buf));
            assertFalse(buf.isReadable());
        } finally { buf.release(); }
    }

    @Test void boundedSalvo() {
        var buf = Unpooled.buffer();
        try {
            var row = sample(WeaponType.ROCKET);
            var packet = new FlightStatus(123456, Collections.nCopies(FlightStatus.LIMIT, row));
            FlightStatus.CODEC.encode(buf, packet);
            assertTrue(buf.readableBytes() < 10000);
            assertEquals(packet, FlightStatus.CODEC.decode(buf));
            assertThrows(IllegalArgumentException.class, () ->
                    new FlightStatus(0, Collections.nCopies(FlightStatus.LIMIT + 1, row)));
            ByteBufCodecs.VAR_LONG.encode(buf, 42L);
            ByteBufCodecs.VAR_INT.encode(buf, FlightStatus.LIMIT + 1);
            assertThrows(io.netty.handler.codec.DecoderException.class, () -> FlightStatus.CODEC.decode(buf));
        } finally { buf.release(); }
    }

    @Test void invalidPositionsAndPhases() {
        var row = sample(WeaponType.DRONE);
        for (var point : List.of(new Vec3(Double.NaN,0,0), new Vec3(0,0,Double.POSITIVE_INFINITY), new Vec3(0,0,9000)))
            assertThrows(IllegalArgumentException.class, () ->
                    new FlightStatus.Row(row.id(), row.weapon(), point, Vec3.ZERO, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () ->
                new FlightStatus.Row(row.id(), row.weapon(), Vec3.ZERO, Vec3.ZERO, -1, 0, false));
    }
}
