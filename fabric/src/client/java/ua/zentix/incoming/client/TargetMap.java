package ua.zentix.incoming.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.MapShot;
import ua.zentix.incoming.strike.Loadout;

/** North-up, sampled once on open and when zoom changes. No world requests for missing columns. */
final class TargetMap extends Screen {
    private static final int SIZE = 81;
    private final int[] colors = new int[SIZE * SIZE];
    private final BlockPos[] surface = new BlockPos[SIZE * SIZE];
    private int step = 2, cell, left, top, selected = -1;
    private Button fire;
    private Loadout order;

    TargetMap() { super(Component.translatable("incoming.map.title")); }

    @Override protected void init() {
        cell = Math.max(1, Math.min(height - 74, width - 18) / SIZE);
        left = (width - cell * SIZE) / 2;
        top = (height - cell * SIZE - 20) / 2;
        fire = addRenderableWidget(Button.builder(Component.translatable("incoming.remote.fire"), b -> fire())
                .bounds(width / 2 - 46, height - 23, 92, 20).build());
        sample();
    }

    private void sample() {
        fire.active = false;
        selected = -1;
        var w = minecraft.level;
        var p = minecraft.player;
        if (w == null || p == null) return;
        order = p.getMainHandItem().getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
        for (int i = 0; i < surface.length; i++) {
            int x = p.getBlockX() + (i % SIZE - SIZE / 2) * step;
            int z = p.getBlockZ() + (i / SIZE - SIZE / 2) * step;
            var chunk = w.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
            surface[i] = null;
            colors[i] = 0xff17212b;
            if (chunk == null) continue;
            var pos = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z);
            var state = chunk.getBlockState(pos);
            if (state.isAir()) continue;
            surface[i] = pos;
            int slope = i < SIZE || surface[i - SIZE] == null ? 0 : pos.getY() - surface[i - SIZE].getY();
            var color = state.getMapColor(w, pos);
            colors[i] = color == MapColor.NONE ? 0xff90a1b0 : color.calculateARGBColor(
                    slope == 0 ? MapColor.Brightness.NORMAL : slope > 0 ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW);
        }
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        step = Math.clamp(vertical > 0 ? step / 2 : step * 2, 1, 8);
        sample();
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        int x = (int) e.x() - left, z = (int) e.y() - top;
        if (e.button() != InputConstants.MOUSE_BUTTON_LEFT || x < 0 || z < 0 || x >= SIZE * cell || z >= SIZE * cell) {
            return super.mouseClicked(e, doubleClick);
        }
        selected = z / cell * SIZE + x / cell;
        fire.active = surface[selected] != null;
        return true;
    }

    @Override public boolean keyPressed(KeyEvent key) {
        if (key.key() != InputConstants.KEY_RETURN) return super.keyPressed(key);
        fire();
        return true;
    }

    private void fire() {
        if (!fire.active || selected < 0 || surface[selected] == null || !ClientPlayNetworking.canSend(MapShot.TYPE)) return;
        ClientPlayNetworking.send(new MapShot(order.weapon(), surface[selected]));
        onClose();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        if (order == null) return;
        g.centeredText(font, title.copy().append("  ·  ").append(order.weapon().displayName())
                .append("  ×" + order.count()), width / 2, top - 15, -1);
        g.fill(left - 2, top - 2, left + SIZE * cell + 2, top + SIZE * cell + 2, 0xff98aeb2);
        for (int i = 0; i < colors.length; i++) {
            int a = left + i % SIZE * cell, b = top + i / SIZE * cell;
            g.fill(a, b, a + cell, b + cell, colors[i]);
        }
        mark(g, colors.length / 2, 0xffffffff);
        if (fire.active) {
            mark(g, selected, 0xffff4937);
            g.centeredText(font, Component.translatable("incoming.map.selected", surface[selected].toShortString()),
                    width / 2, top + SIZE * cell + 6, -1);
        } else {
            g.centeredText(font, Component.translatable("incoming.fabric.map", step),
                    width / 2, top + SIZE * cell + 6, -1);
        }
    }

    private void mark(GuiGraphicsExtractor g, int i, int color) {
        int x = left + i % SIZE * cell + cell / 2, y = top + i / SIZE * cell + cell / 2;
        g.fill(x - 4, y - 1, x + 5, y + 2, 0xff111111);
        g.fill(x - 1, y - 4, x + 2, y + 5, 0xff111111);
        g.fill(x - 4, y, x + 5, y + 1, color);
        g.fill(x, y - 4, x + 1, y + 5, color);
    }

    @Override public boolean isPauseScreen() { return false; }
}
