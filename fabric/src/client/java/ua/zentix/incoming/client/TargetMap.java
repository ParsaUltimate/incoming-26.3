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
import ua.zentix.incoming.Survey;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.Waypoints;
import net.minecraft.world.phys.Vec3;

/** North-up, sampled once on open and when zoom changes. Only a selected unknown column can request a server survey. */
final class TargetMap extends Screen {
    private static final int SIZE = 81;
    private final int[] colors = new int[SIZE * SIZE];
    private final BlockPos[] surface = new BlockPos[SIZE * SIZE];
    private int step = 2, cell, left, top, selected = -1;
    private final java.util.List<Vec3> points = new java.util.ArrayList<>();
    private int panX, panZ;
    private BlockPos survey;
    private int pendingTicks;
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
        survey = null;
        var w = minecraft.level;
        var p = minecraft.player;
        if (w == null || p == null) return;
        order = p.getMainHandItem().getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
        for (int i = 0; i < surface.length; i++) {
            int x = p.getBlockX() + panX + (i % SIZE - SIZE / 2) * step;
            int z = p.getBlockZ() + panZ + (i / SIZE - SIZE / 2) * step;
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
        step = Math.clamp(vertical > 0 ? step / 2 : step * 2, 1, 64);
        sample();
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        int x = (int) e.x() - left, z = (int) e.y() - top;
        if (e.button() == InputConstants.MOUSE_BUTTON_RIGHT && !points.isEmpty()) {
            points.removeLast();
            return true;
        }
        if (e.button() != InputConstants.MOUSE_BUTTON_LEFT || x < 0 || z < 0 || x >= SIZE * cell || z >= SIZE * cell) {
            return super.mouseClicked(e, doubleClick);
        }
        if (e.hasShiftDown() && minecraft.player != null && !order.nuclear() && order.weapon().spec().route().waypoints()) {
            if (points.size() < Waypoints.MAX) points.add(new Vec3(
                    minecraft.player.getBlockX() + panX + (x / cell - SIZE / 2) * step + 0.5, 0,
                    minecraft.player.getBlockZ() + panZ + (z / cell - SIZE / 2) * step + 0.5));
            return true;
        }
        selected = z / cell * SIZE + x / cell;
        fire.active = surface[selected] != null;
        survey = null;
        var p = minecraft.player;
        if (!fire.active && p != null && ClientPlayNetworking.canSend(Survey.ASK)) {
            survey = new BlockPos(p.getBlockX() + panX + (selected % SIZE - SIZE / 2) * step, 0,
                    p.getBlockZ() + panZ + (selected / SIZE - SIZE / 2) * step);
            pendingTicks = 0;
            ClientPlayNetworking.send(new Survey(survey));
        }
        return true;
    }

    @Override public boolean keyPressed(KeyEvent key) {
        if (key.key() == InputConstants.KEY_SPACE) {
            panX = panZ = 0;
            sample();
            return true;
        }
        int dx = key.key() == InputConstants.KEY_RIGHT ? 1 : key.key() == InputConstants.KEY_LEFT ? -1 : 0;
        int dz = key.key() == InputConstants.KEY_DOWN ? 1 : key.key() == InputConstants.KEY_UP ? -1 : 0;
        if (dx != 0 || dz != 0) {
            panX = Math.clamp(panX + dx * 10 * step, -4096, 4096);
            panZ = Math.clamp(panZ + dz * 10 * step, -4096, 4096);
            sample();
            return true;
        }
        if (key.key() != InputConstants.KEY_RETURN) return super.keyPressed(key);
        fire();
        return true;
    }

    void receive(BlockPos point) {
        if (survey == null || selected < 0 || survey.getX() != point.getX() || survey.getZ() != point.getZ()) return;
        survey = null;
        surface[selected] = point;
        colors[selected] = 0xff719666;
        fire.active = true;
    }

    @Override public void tick() {
        if (survey != null && ++pendingTicks > 310) survey = null;
    }

    private void fire() {
        if (!fire.active || selected < 0 || surface[selected] == null || !ClientPlayNetworking.canSend(MapShot.TYPE)) return;
        var shot = new MapShot(order.weapon(), surface[selected]);
        if (points.isEmpty()) ClientPlayNetworking.send(shot);
        else if (ClientPlayNetworking.canSend(MapShot.Routed.TYPE))
            ClientPlayNetworking.send(new MapShot.Routed(shot, new Waypoints(points)));
        else return;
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
        int px = SIZE / 2 - Math.round((float) panX / step), pz = SIZE / 2 - Math.round((float) panZ / step);
        if (minecraft.player != null) {
            int x0 = px, z0 = pz;
            for (int i = 0; i < points.size(); i++) {
                var point = points.get(i);
                int x1 = px + (int) Math.round((point.x - minecraft.player.getBlockX() - 0.5) / step);
                int z1 = pz + (int) Math.round((point.z - minecraft.player.getBlockZ() - 0.5) / step);
                leg(g,x0,z0,x1,z1);
                if (x1 >= 0 && z1 >= 0 && x1 < SIZE && z1 < SIZE) {
                    mark(g,z1*SIZE+x1,0xfff4c56c);
                    g.centeredText(font, Component.literal(Integer.toString(i + 1)), left+x1*cell+cell/2,top+z1*cell-11,-1);
                }
                x0 = x1;
                z0 = z1;
            }
            if (fire.active) leg(g,x0,z0,selected % SIZE,selected / SIZE);
        }
        if (px >= 0 && pz >= 0 && px < SIZE && pz < SIZE) mark(g, pz * SIZE + px, 0xffffffff);
        if (survey != null) {
            mark(g, selected, 0xfff5be53);
            g.centeredText(font, Component.translatable("incoming.fabric.survey", survey.getX(), survey.getZ()),
                    width / 2, top + SIZE * cell + 6, -1);
            return;
        }
        if (fire.active) {
            mark(g, selected, 0xffff4937);
            g.centeredText(font, Component.translatable("incoming.map.selected", surface[selected].toShortString()),
                    width / 2, top + SIZE * cell + 6, -1);
        } else {
            g.centeredText(font, Component.translatable("incoming.fabric.map", step),
                    width / 2, top + SIZE * cell + 6, -1);
        }
    }

    private void leg(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
        int steps = Math.clamp(Math.max(Math.abs(x1-x0),Math.abs(y1-y0)) * cell / 3,1,256);
        for (int i=0; i<=steps; i++) {
            int x = (x0*cell) + (x1-x0)*cell*i/steps + cell/2;
            int y = (y0*cell) + (y1-y0)*cell*i/steps + cell/2;
            if (x>=0 && x<SIZE*cell && y>=0 && y<SIZE*cell) g.fill(left+x,top+y,left+x+1,top+y+1,0xfff4c56c);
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
