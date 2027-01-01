package ua.zentix.incoming.strike;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.util.Terrain;

/** The position search covers a 96 block radius plus trailer clearance. */
public final class LaunchPlaces {
    public static final int DISTANCE = (int) Math.ceil(LaunchSite.PLACE_REACH / 16);
    public static final int WAIT = 600;
    public static final int KEEP = 100;

    private LaunchPlaces() {}

    public static boolean ready(ServerLevel level, Vec3 at) {
        var c = ChunkPos.containing(BlockPos.containing(at));
        for (int x = c.x() - DISTANCE; x <= c.x() + DISTANCE; x++) {
            for (int z = c.z() - DISTANCE; z <= c.z() + DISTANCE; z++) {
                if (!Terrain.ready(level, x, z) || !level.isPositionEntityTicking(new BlockPos(x << 4, 0, z << 4)))
                    return false;
            }
        }
        return true;
    }
}
