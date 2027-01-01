package ua.zentix.incoming.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import ua.zentix.incoming.client.map.MapProjection;

/** Cache only client-visible terrain. A telemetry map must never request chunks along a flight. */
final class TerrainOverlay {
    private static final int WIDTH = 48;
    private static final int[] colors = new int[WIDTH * WIDTH];
    private static int step, left, top, cooldown;

    private TerrainOverlay() {}
    static void clear() { step = cooldown = 0; }

    static void sample(Minecraft mc) {
        if (mc.player == null || mc.level == null || cooldown-- > 0) return;
        cooldown = 19;
        step = Math.max(2, mc.options.getEffectiveRenderDistance() * 32 / WIDTH);
        left = mc.player.getBlockX() - WIDTH / 2 * step;
        top = mc.player.getBlockZ() - WIDTH / 2 * step;
        for (int i = 0; i < colors.length; i++) {
            colors[i] = 0;
            int x = left + (i % WIDTH) * step, z = top + (i / WIDTH) * step;
            var chunk = mc.level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
            if (chunk == null) continue;
            var pos = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z);
            var color = chunk.getBlockState(pos).getMapColor(mc.level, pos);
            if (color != MapColor.NONE)
                colors[i] = 0xff000000 | ((color.calculateARGBColor(MapColor.Brightness.NORMAL) >> 2) & 0x3f3f3f);
        }
    }

    static void draw(GuiGraphicsExtractor g, MapProjection map) {
        if (step == 0) return;
        for (int i = 0; i < colors.length; i++) {
            if (colors[i] == 0) continue;
            int x = left + i % WIDTH * step, z = top + i / WIDTH * step;
            int x0 = map.x(x), x1 = map.x(x + step), y0 = map.y(z), y1 = map.y(z + step);
            if (x0 < x1 && y0 < y1 && x1 > 0 && y1 > 0 && x0 < g.guiWidth() && y0 < g.guiHeight())
                g.fill(x0, y0, x1, y1, colors[i]);
        }
    }
}
