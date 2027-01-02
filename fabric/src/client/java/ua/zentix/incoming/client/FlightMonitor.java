package ua.zentix.incoming.client;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.CameraLink;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.FlightStatus;
import ua.zentix.incoming.GradRocket;
import ua.zentix.incoming.Incoming;
import ua.zentix.incoming.Strike;
import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.strike.WeaponType;

/** One client connection. UUID bridges tracking loss, virtual simulation and a new entity ID. */
public final class FlightMonitor {
    private FlightMonitor() {}
    private static final LinkedHashMap<UUID,Track> tracks = new LinkedHashMap<>();
    private static UUID selected;
    private static Entity video;
    private static CameraType saved;
    private static ClientLevel world;
    private static int ticks, number, lost;
    private static boolean shifted;
    private static float yaw, pitch;

    static Collection<Track> tracks() { return tracks.values(); }
    static boolean mapped() { return selected != null && video == null && tracks.containsKey(selected); }
    public static boolean active() { return selected != null; }
    public static boolean viewing() {
        var mc = Minecraft.getInstance();
        return video != null && video == mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson();
    }
    public static float yaw() { return yaw; }
    public static float pitch() { return pitch; }
    public static void turn(double dx, double dy) {
        yaw = net.minecraft.util.Mth.wrapDegrees(yaw + (float)(dx * 0.15));
        pitch = Math.clamp(pitch + (float)(dy * 0.15), -89f, 89f);
    }

    static final class Track {
        private FlightStatus.Row row;
        final int number;
        private Vec3 previous, velocity = Vec3.ZERO;
        private int last;
        private long sampleTick;
        private final ArrayDeque<Vec3> trail = new ArrayDeque<>();
        Track(FlightStatus.Row row, int number, long sampleTick) {
            this.sampleTick = sampleTick;
            this.number = number;
            this.row = row;
            previous = row.position();
            last = ticks;
        }
        void accept(FlightStatus.Row next, long tick) {
            long age = tick - sampleTick;
            sampleTick = tick;
            if (age > 0) {
                previous = row.position();
                velocity = next.position().subtract(previous).scale(1.0 / age);
                if (trail.size() == 96) trail.removeFirst();
                trail.addLast(previous);
            }
            last = ticks;
            row = next;
        }
        Vec3 position(float partial) {
            return previous.lerp(row.position(), Math.clamp((ticks - last + partial) / FlightStatus.PERIOD, 0f, 1f));
        }
        String countdown(float partial) {
            int sec = (int)Math.ceil(Math.max(0, row.eta() - (ticks - last + partial)) / 20.0);
            return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
        }
        Iterable<Vec3> trail() { return trail; }
        Vec3 velocity() { return velocity; }
        Vec3 target() { return row.target(); }
        WeaponType weapon() { return row.weapon(); }
        FlightPhase phase() { return row.phase(); }
        boolean nuclear() { return row.nuclear(); }
    }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(FlightStatus.TYPE, (packet, ctx) -> {
            var mc = ctx.client();
            if (mc.level == null) return;
            if (world != mc.level) reset(mc);
            if (packet.rows().isEmpty()) tracks.clear();
            for (var row : packet.rows()) {
                tracks.computeIfAbsent(row.id(), id -> new Track(row, ++number, packet.tick())).accept(row, packet.tick());
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((connection, mc) -> {
            reset(mc);
            world = null;
        });
        HudElementRegistry.addLast(Incoming.id("flight_monitor"), (g, delta) ->
                draw(g, delta.getGameTimeDeltaPartialTick(false)));
    }

    private static void reset(Minecraft mc) {
        exit(mc);
        tracks.clear();
        ticks = number = 0;
        world = mc.level;
    }
    private static void exit(Minecraft mc) {
        if (video != null && mc.getCameraEntity() == video && mc.player != null) mc.setCameraEntity(mc.player);
        if (saved != null) mc.options.setCameraType(saved);
        video = null;
        saved = null;
        selected = null;
        lost = 0;
        TacticalMap.reset();
    }

    static void tick(Minecraft mc, boolean cycle) {
        if (world != mc.level) reset(mc);
        if (mc.player == null || world == null) return;
        ticks++;
        tracks.values().removeIf(t -> ticks - t.last > 15);
        if (!active() && !cycle) {
            shifted = mc.options.keyShift.isDown();
            return;
        }
        var live = new LinkedHashMap<UUID, Entity>();
        for (var e : world.entitiesForRendering()) {
            if (e.isInvisible() || e.isRemoved()) continue;
            if (e instanceof Strike s && s.operatorId() == mc.player.getId() && s.getType() != Content.BURST
                    && s.getType() != Content.SAM_SHOT || e instanceof GradRocket r && r.operatorId() == mc.player.getId())
                live.put(e.getUUID(), e);
        }
        boolean shift = mc.options.keyShift.isDown();
        boolean close = shift && !shifted;
        shifted = shift;
        if (!mc.player.isAlive() || mc.player.isSpectator() || active() && (close ||
                mc.getCameraEntity() != mc.player && mc.getCameraEntity() != video)) {
            exit(mc);
            return;
        }
        if (cycle && mc.gui.screen() == null) {
            var ids = new java.util.LinkedHashSet<>(tracks.keySet());
            ids.addAll(live.keySet());
            var order = new java.util.ArrayList<>(ids);
            int next = selected == null ? 0 : order.indexOf(selected) + 1;
            if (next >= order.size()) {
                if (!active()) mc.player.sendOverlayMessage(Component.translatable("incoming.camera.none"));
                exit(mc);
                return;
            }
            if (!active()) saved = mc.options.getCameraType();
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            selected = order.get(next);
            lost = 0;
            TacticalMap.reset();
        }
        if (!active()) return;
        Entity current = live.get(selected);
        if (current != video) {
            video = current;
            mc.setCameraEntity(video == null ? mc.player : video);
            if (video != null) {
                yaw = video.getYRot();
                pitch = Math.clamp(video.getXRot() + 8, -89f, 89f);
            }
        }
        if (video == null) {
            Track track = tracks.get(selected);
            if (track != null) {
                TacticalMap.tick(track);
                lost = 0;
            } else if (++lost >= 30) exit(mc);
        } else if (video instanceof Strike s && (s.getType() == Content.LOITER || s.getType() == Content.DRONE)
                && ticks % 2 == 0 && ClientPlayNetworking.canSend(CameraLink.TYPE)) {
            ClientPlayNetworking.send(new CameraLink(s.getId(), yaw, pitch));
        }
    }

    private static void draw(GuiGraphicsExtractor g, float partial) {
        if (!active()) return;
        var mc = Minecraft.getInstance();
        var t = tracks.get(selected);
        int x = g.guiWidth()/2, y = g.guiHeight()/2;
        if (video == null) {
            if (t != null) TacticalMap.render(g, mc.font, t, partial);
            else {
                g.fill(0, 0, g.guiWidth(), g.guiHeight(), 0xff080d0b);
                g.centeredText(mc.font, Component.translatable("incoming.camera.lost"), x, y, 0xffff5050);
            }
        } else if (viewing()) {
            int color = 0xffdbfbe2;
            g.fill(x - 10, y, x - 2, y + 1, color);
            g.fill(x + 3, y, x + 11, y + 1, color);
            g.fill(x, y - 10, x + 1, y - 2, color);
            g.fill(x, y + 3, x + 1, y + 11, color);
            if (t != null) {
                if (t.weapon() == WeaponType.LOITER && t.phase() == FlightPhase.LOITER)
                    g.centeredText(mc.font, Component.translatable("incoming.camera.loiter"), x, g.guiHeight()-40, color);
                g.text(mc.font, Component.translatable("incoming.hud.flight", t.weapon().displayName(), t.number), 9, 8, color);
                g.text(mc.font, t.phase().displayName(), 9, 20, color);
                g.text(mc.font, Component.translatable("incoming.camera.speed", Math.round(t.velocity.length()*72)), 9, 32, color);
                g.text(mc.font, Component.translatable("incoming.camera.range", Math.round(video.position().distanceTo(t.target()))), 9, 44, color);
                g.text(mc.font, Component.translatable("incoming.hud.eta", t.countdown(partial)), 9, 56, 0xffffcf54);
            }
        }
    }
}
