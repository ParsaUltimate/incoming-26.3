package ua.zentix.incoming;

import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import ua.zentix.incoming.nuclear.radiation.RetinaScars;
import ua.zentix.incoming.nuclear.radiation.RetinaScars.Scar;

import static org.junit.jupiter.api.Assertions.*;

class FlashEyesTest {
    @Test void rejectBehindOutsideFieldAndZeroDepth() {
        var gaze = new Vec3(0, 0, 1);
        assertNull(FlashEyes.project(Vec3.ZERO, gaze, 0, 2));
        assertNull(FlashEyes.project(new Vec3(0, 0, -3), gaze, 0, 2));
        assertNull(FlashEyes.project(new Vec3(2, 0, 1), gaze, 0, 2));
        assertEquals(new Scar(0.5f, 0.25f, 0.125f), FlashEyes.project(new Vec3(-8, 4, 16), gaze, 0, 2));
    }

    @Test void rotatedEyeHasTheSameProjection() {
        var gaze = new Vec3(-1, 0, 0);
        assertEquals(new Scar(0.5f, 0.25f, 0.125f), FlashEyes.project(new Vec3(-16, 4, -8), gaze, 90, 2));
    }

    @Test void retainEightLatestAcrossStorageAndWire() {
        var scars = RetinaScars.NONE;
        for (int i = 0; i < 12; i++) scars = scars.with(new Scar(i / 16f, 0, 0.2f));
        assertEquals(8, scars.scars().size());
        assertEquals(0.25f, scars.scars().getFirst().x());
        var saved = RetinaScars.CODEC.encodeStart(JsonOps.INSTANCE, scars).getOrThrow();
        assertEquals(scars, RetinaScars.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow());
        var buf = Unpooled.buffer();
        try {
            RetinaScars.STREAM_CODEC.encode(buf, scars);
            assertEquals(scars, RetinaScars.STREAM_CODEC.decode(buf));
            var packet = new FlashEyes.Dazzle(10, 0.9f, 0.4f, scars.scars().getLast());
            FlashEyes.Dazzle.CODEC.encode(buf, packet);
            assertEquals(packet, FlashEyes.Dazzle.CODEC.decode(buf));
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }
}
