package ua.zentix.incoming.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import ua.zentix.incoming.FlashEyes;
import ua.zentix.incoming.Incoming;
import ua.zentix.incoming.nuclear.model.EyeInjury;
import ua.zentix.incoming.nuclear.model.FireballModel;
import ua.zentix.incoming.nuclear.radiation.RetinaScars;

/** Eye effects are independent of the short camera flash and of the cloud's tracking distance. */
final class EyeOverlay {
    private static final Identifier SCAR = Incoming.id("retina_disc"), GLOW = Incoming.id("retina_glow");
    private static final int SIZE = 256;
    private LocalPlayer player;
    private double start, duration, darkness, imageStart, imageDuration, imageStrength;
    private float x, y, size;
    private boolean textures;

    void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(FlashEyes.Dazzle.TYPE, (packet, ctx) -> receive(ctx.client(), packet));
        HudElementRegistry.addLast(Incoming.id("eyes"), (g, delta) -> draw(g, delta.getGameTimeDeltaPartialTick(false)));
    }

    void tick(Minecraft mc) {
        if (player != mc.player || mc.options.hideLightningFlash().get()) {
            player = mc.player;
            imageDuration = duration = start = imageStart = 0;
        }
    }

    private void receive(Minecraft mc, FlashEyes.Dazzle d) {
        tick(mc);
        if (player == null || mc.options.hideLightningFlash().get()) return;
        double seconds = EyeInjury.dazzleSeconds(d.fluence(), d.yieldKt(), d.dark());
        double peak = player.tickCount + 20 * FireballModel.secondMaximumSeconds(d.yieldKt());
        if (seconds > 0 && peak + seconds * 20 > start + duration * 20) {
            start = peak;
            duration = seconds;
            darkness = d.dark();
        }
        var spot = d.spot();
        if (spot.r() <= 0) return;
        double scale = scale(mc);
        imageStart = player.tickCount;
        imageDuration = 20 * Math.clamp(5 + d.fluence() * 2.5, 5, 30);
        imageStrength = Math.min(1, d.fluence() * 0.75);
        x = (float)(0.5 + spot.x() * scale * mc.getWindow().getHeight() / Math.max(1, mc.getWindow().getWidth()));
        y = (float)(0.5 - spot.y() * scale);
        size = (float)(spot.r() * scale);
    }

    private static double scale(Minecraft mc) {
        return 0.5 / Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
    }

    private void draw(GuiGraphicsExtractor g, float partial) {
        var mc = Minecraft.getInstance();
        if (player == null || player != mc.player || !player.isAlive() || player.isCreative()
                || player.isSpectator() || FlightMonitor.active()) return;
        int w = g.guiWidth(), h = g.guiHeight();
        var scars = FlashEyes.scars(player);
        if (!scars.isEmpty()) drawScars(g, scars, w, h, scale(mc) * h);
        if (mc.options.hideLightningFlash().get()) return;
        double now = player.tickCount + (double)partial;
        double elapsed = (now - start) / 20;
        if (elapsed >= 0 && elapsed < duration) {
            double life = 1 - elapsed / duration;
            double opacity = 0.9 * life * life * Math.min(1, duration / EyeInjury.EDGE_S);
            double base = 0.45 * (1 - darkness);
            double c = 255 * (base + (1 - base) * Math.exp(-elapsed / 2));
            g.fill(0, 0, w, h, (int)(opacity*255) << 24 | (int)c << 16 | (int)(0.96*c) << 8 | (int)(0.88*c));
        }
        if (imageDuration > 0 && now < imageStart + imageDuration) {
            double life = 1 - (now - imageStart) / imageDuration;
            double opacity = Math.min(0.6, life * 1.3) * imageStrength;
            float radius = Math.clamp(size * h, 14, 400);
            drawSpot(g, GLOW, x*w, y*h, radius, opacity, 0xff8130);
            drawSpot(g, GLOW, x*w, y*h, radius / 3, opacity * 0.5, 0xffce70);
        }
    }

    private void drawScars(GuiGraphicsExtractor g, RetinaScars scars, int w, int h, double scale) {
        for (var scar : scars.scars()) {
            double off = Math.toDegrees(Math.atan(Math.hypot(scar.x(), scar.y())));
            double alpha = 0.85 / (1 + Math.pow(off / 14, 2));
            drawSpot(g, SCAR, w * 0.5 + scar.x() * scale, h * 0.5 - scar.y() * scale,
                    Math.max(2, scar.r() * scale) * 1.5, alpha, 0x0d0d0d);
        }
    }

    private void drawSpot(GuiGraphicsExtractor g, Identifier id, double cx, double cy, double r, double a, int rgb) {
        if (!(a > 0.004 && r > 0) || cx+r < 0 || cy+r < 0 || cx-r > g.guiWidth() || cy-r > g.guiHeight()) return;
        if (!textures) {
            mask(SCAR, false);
            mask(GLOW, true);
            textures = true;
        }
        int half = (int)Math.min(Math.ceil(r), 32768);
        g.blit(RenderPipelines.GUI_TEXTURED, id, (int)Math.round(cx) - half, (int)Math.round(cy) - half,
                0, 0, half*2, half*2, SIZE, SIZE, SIZE, SIZE, (int)(255*a) << 24 | rgb);
    }

    // Sample the reference flare profile and the disc's half-radius fade once, outside the frame loop.
    private static void mask(Identifier id, boolean glow) {
        var texture = new DynamicTexture(id::toString, SIZE, SIZE, false);
        var pixels = texture.getPixels();
        for (int j = 0; j < SIZE; j++) for (int i = 0; i < SIZE; i++) {
            double r = Math.hypot(2.0*(i+0.5)/SIZE - 1, 2.0*(j+0.5)/SIZE - 1);
            double a = Math.clamp(3*(1-r), 0, 1);
            if (glow) {
                double t = Math.clamp((1-r)/0.3, 0, 1);
                a = (0.6*Math.exp(-r*r/0.0225) + 0.4*Math.exp(-r*r/0.25)) * t*t*(3-2*t);
            }
            pixels.setPixel(i, j, (int)(255*a) << 24 | 0xffffff);
        }
        texture.upload();
        Minecraft.getInstance().getTextureManager().register(id, texture);
    }
}
