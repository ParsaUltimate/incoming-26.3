package ua.zentix.incoming;

import io.netty.buffer.Unpooled;
import net.minecraft.world.InteractionHand;
import org.junit.jupiter.api.Test;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

import static org.junit.jupiter.api.Assertions.*;

class LoadoutLimitsTest {
    @Test
    void serverCapsAndSingleNuclearRound() {
        var request = Loadout.DEFAULT.withCount(99).withSpread(500)
                .withNuke(new Loadout.Nuke(999, true, true));
        var limited = new LoadoutLimits(8, 10, 5, false);
        var cruise = limited.clamp(request);
        assertFalse(cruise.nuclear());
        assertEquals(8, cruise.count());
        assertEquals(10, cruise.spread());
        assertEquals(5, cruise.nuke().yieldKt());
        for (var weapon : WeaponType.menu()) {
            var result = LoadoutLimits.DEFAULT.clamp(request.withWeapon(weapon).withCount(90));
            boolean nuclear = weapon == WeaponType.NUKE || weapon == WeaponType.MISSILE || weapon == WeaponType.BUNKER;
            assertEquals(nuclear, result.nuclear());
            assertEquals(nuclear ? 1 : 30, result.count());
            assertEquals(nuclear ? 0 : 150, result.spread());
        }
    }

    @Test
    void worldLimitsRoundTripAndRejectInvalidRanges() {
        var limits = new LoadoutLimits(7, 0, 1, false);
        var buffer = Unpooled.buffer();
        try {
            LoadoutLimits.CODEC.encode(buffer, limits);
            assertEquals(limits, LoadoutLimits.CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
        assertThrows(IllegalArgumentException.class, () -> new LoadoutLimits(0, 10, 1, true));
        assertThrows(IllegalArgumentException.class, () -> new LoadoutLimits(1, 501, 1, true));
        assertThrows(IllegalArgumentException.class, () -> new LoadoutLimits(1, 0, 1001, true));
    }

    @Test
    void bothHandsAndAllWeaponIdsRoundTrip() {
        for (var hand : InteractionHand.values()) {
            for (var weapon : WeaponType.menu()) {
                var packet = new SetLoadout(hand, Loadout.DEFAULT.withWeapon(weapon).withPlayer("Test"));
                var buffer = Unpooled.buffer();
                try {
                    SetLoadout.CODEC.encode(buffer, packet);
                    assertEquals(packet, SetLoadout.CODEC.decode(buffer));
                    assertFalse(buffer.isReadable());
                } finally {
                    buffer.release();
                }
            }
        }
    }
}
