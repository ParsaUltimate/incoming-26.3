package ua.zentix.incoming.util;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** Read loaded columns only. Never request chunks for an obstacle test. */
public final class Terrain {
    private Terrain() {}

    public static boolean ready(ServerLevel level, net.minecraft.core.BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && ready(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static boolean ready(ServerLevel level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    public static int height(net.minecraft.world.level.Level level, Heightmap.Types type, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk == null ? level.getMinY() : chunk.getHeight(type, x & 15, z & 15) + 1;
    }

    public static Vec3 readyUntil(ServerLevel level, Vec3 from, Vec3 to) {
        double t = GridWalk.walk(from.x, from.z, to.x, to.z, 16, (x, z) -> ready(level, x, z));
        if (t >= 1) return to;
        // Stop inside the last ready chunk, including on negative-coordinate edges.
        double inset = 0.01 / Math.max(1.0e-9, Math.hypot(to.x - from.x, to.z - from.z));
        return from.lerp(to, Math.max(0, t - inset));
    }
}
