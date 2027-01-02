package ua.zentix.incoming.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import ua.zentix.incoming.Strike;
import ua.zentix.incoming.nuclear.model.FireballModel;
import ua.zentix.incoming.nuclear.model.MushroomModel;
import ua.zentix.incoming.nuclear.model.StemDust;

/** Surface mesh of the shared plume model. Render submissions retain no world or mutable entity state. */
final class CloudRenderer extends EntityRenderer<Strike, CloudRenderer.State> {
    static final class State extends EntityRenderState {
        MushroomModel.Shape shape;
        float scale, heat, opacity;
    }

    CloudRenderer(EntityRendererProvider.Context context) { super(context); }
    @Override public State createRenderState() { return new State(); }
    @Override public boolean affectedByCulling(Strike e) { return false; }

    @Override public void extractRenderState(Strike e, State s, float delta) {
        super.extractRenderState(e, s, delta);
        double t = (e.flightAge() + delta) / 20.0;
        int kt = Math.max(1, e.yieldKt());
        boolean surface = !e.airBurst();
        double height = surface ? 0 : 24;
        // The original dust model computes its table off the rendering thread on first use.
        var dust = StemDust.ready(kt, height, surface, StemDust.CLEAR);
        s.shape = MushroomModel.shape(t, kt, height, surface, Math.max(0, t * 340), dust);
        // The model has no geometry before ignition or after dissipation. States may be reused.
        if (s.shape == null) {
            s.opacity = 0;
            return;
        }
        s.opacity = (float) s.shape.life();
        s.scale = (float) (18 / FireballModel.maxRadius(kt, surface));
        s.heat = (float) Math.clamp(FireballModel.brightness(Math.max(t, 0.001), kt)
                + 0.92 * Math.exp(-Math.max(t, 0) / 5), 0, 1);
    }

    @Override public void submit(State s, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera) {
        var cloud = s.shape;
        if (cloud == null || s.opacity <= 0) return;
        if (PlumeVolume.enabled()) {
            PlumeVolume.submit(s, pose, nodes, camera);
            return;
        }
        pose.pushPose();
        pose.scale(s.scale, s.scale, s.scale);
        float heat = s.heat, opacity = s.opacity;
        var texture = Identifier.withDefaultNamespace("textures/block/white_concrete.png");
        nodes.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(texture), (matrix, buffer) -> {
            // Toroidal cap, central dome, rising stem and dust skirt.
            for (int part = 0; part < 4; part++) {
                double ring = switch (part) { case 0 -> cloud.ringR(); case 3 -> cloud.skirtR(); default -> 0; };
                double radius = switch (part) {
                    case 0 -> cloud.ringA(); case 1 -> cloud.domeR();
                    case 2 -> cloud.stemR(); default -> cloud.skirtW();
                };
                double height = switch (part) {
                    case 0 -> cloud.ringB(); case 1 -> cloud.domeH();
                    case 2 -> cloud.stemTop() / 2; default -> cloud.skirtH();
                };
                double y = switch (part) {
                    case 0 -> cloud.capY(); case 1 -> cloud.domeY(); case 2 -> height; default -> 0;
                };
                if (!(radius > 0 && height > 0) || part == 3 && cloud.skirtTau() <= 0) continue;
                boolean torus = ring > 0;
                int slices = part == 0 ? 48 : 24;
                int bands = torus ? 20 : 12;
                for (int i = 0; i < slices; i++) for (int j = 0; j < bands; j++) {
                    for (int v = 0; v < 4; v++) {
                        double u = (i + (v >= 2 ? 1 : 0)) * 2 * Math.PI / slices;
                        double a = (j + (v == 1 || v == 2 ? 1 : 0)) * Math.PI / bands;
                        a = torus ? a * 2 : a - Math.PI / 2;
                        double nx = Math.cos(u), nz = Math.sin(u), ny = Math.sin(a);
                        double noise = Math.sin(9 * u + 3 * a + cloud.t() * 0.5) * Math.cos(5 * a - cloud.t())
                                + 0.5 * Math.sin(17 * u - 7 * a + cloud.t());
                        double r = Math.max(0, ring + radius * Math.cos(a) * (1 + 0.16 * noise));
                        double h = y + height * ny * (part == 2 ? 1 : 1 + 0.1 * noise);
                        if (part == 2) r = radius * (0.78 + 0.5 * ny * ny + 0.12 * noise);
                        float hot = part < 2 ? heat : heat * 0.3f;
                        double shade = Math.clamp(0.67 + 0.18 * ny + 0.09 * noise + 0.12 * nx, 0.28, 1);
                        int red = (int) Math.min(255, shade * 192 + 220 * hot);
                        int green = (int) Math.min(255, shade * 176 + 135 * hot * hot);
                        int blue = (int) Math.min(255, shade * 159 + 92 * Math.pow(hot, 6));
                        buffer.addVertex(matrix, (float) (r * nx), (float) h, (float) (r * nz))
                                .setColor(red, green, blue, (int) ((part == 3 ? 100 : 238) * opacity))
                                .setUv(0.5f, 0.5f).setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(LightCoordsUtil.FULL_BRIGHT)
                                .setNormal(matrix, (float) (nx * Math.cos(a)), (float) ny, (float) (nz * Math.cos(a)));
                    }
                }
            }
        });
        pose.popPose();
    }
}
