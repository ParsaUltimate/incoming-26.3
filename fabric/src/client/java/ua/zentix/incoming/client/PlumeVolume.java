package ua.zentix.incoming.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.Incoming;
import ua.zentix.incoming.client.mixin.PipelineAccess;
import ua.zentix.incoming.client.mixin.RenderTypeAccess;

/** Ray entry faces for the original MushroomModel ring, dome, rising column and ground skirt. */
final class PlumeVolume {
    private static RenderType volume;
    static final int[][] FACES = {{0,2,6,4}, {1,5,7,3}, {0,4,5,1}, {2,3,7,6}, {0,1,3,2}, {4,6,7,5}};

    private PlumeVolume() {}
    static boolean enabled() { return registered() && !ShaderPacks.active(); }
    static boolean registered() { return volume != null; }

    static void initialize() {
        if (Boolean.getBoolean("incoming.meshClouds")) return;
        volume = pipeline("plume");
    }

    static RenderType pipeline(String name) {
        var base = RenderPipelines.ENTITY_TRANSLUCENT_EMISSIVE;
        var id = Incoming.id("core/" + name);
        var pipeline = RenderPipeline.builder().withLocation(Incoming.id("pipeline/" + name))
                .withVertexShader(Incoming.id("core/plume")).withFragmentShader(id)
                .withVertexBinding(0, base.getVertexFormatBinding(0))
                .withPrimitiveTopology(base.getPrimitiveTopology())
                .withColorTargetState(base.getColorTargetStates().getFirst())
                .withDepthStencilState(new DepthStencilState(base.getDepthStencilState().depthTest(), false))
                .withCull(false);
        for (var layout : base.getBindGroupLayouts()) pipeline.withBindGroupLayout(layout);
        var registered = PipelineAccess.incomingRegister(pipeline.build());
        return RenderTypeAccess.incomingCreate("incoming_" + name, RenderSetup.builder(registered)
                .withTexture("Sampler0", net.minecraft.resources.Identifier.withDefaultNamespace("textures/block/white_concrete.png"))
                .useOverlay().sortOnUpload().createRenderSetup());
    }

    static void submit(CloudRenderer.State s, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera) {
        var m = s.shape;
        var eye = camera.pos.subtract(s.x, s.y, s.z);
        float t = (float) m.t();
        part(pose, nodes, eye, m.capY(), m.ringR(), m.ringA(), m.ringB(), s.scale, t, s.heat, s.opacity, 0);
        part(pose, nodes, eye, m.domeY(), 0, m.domeR(), m.domeH(), s.scale, t, s.heat, s.opacity, 1);
        part(pose, nodes, eye, m.stemTop()/2, 0, m.stemR(), m.stemTop()/2, s.scale, t,
                s.heat * 0.25f, s.opacity * (float) Math.min(1, m.stemTau()), 2);
        part(pose, nodes, eye, 0, m.skirtR(), m.skirtW(), m.skirtH(), s.scale, t,
                0, s.opacity * (float) Math.min(0.82, m.skirtTau()), 3);
    }

    private static void part(PoseStack pose, SubmitNodeCollector nodes, Vec3 eye, double center, double ring,
                             double r, double h, float scale, float t, float heat, float opacity, int kind) {
        if (!(r * scale > 0.02 && h * scale > 0.02 && opacity > 0.005)) return;
        float y = (float) (center * scale);
        float width = (float) ((ring + r) * scale * 1.23);
        float height = (float) (h * scale * 1.23);
        float ex = (float) (eye.x / width), ey = (float) ((eye.y - y) / height), ez = (float) (eye.z / width);
        float major = (float) (ring / (ring + r));
        boolean inside = Math.max(Math.abs(ex), Math.max(Math.abs(ey), Math.abs(ez))) < 1;
        nodes.submitCustomGeometry(pose, volume, (matrix, buffer) -> {
            for (int face = 0; face < 6; face++) {
                float side = face < 2 ? ex : face < 4 ? ey : ez;
                if (!inside && (face % 2 == 0 ? side > -1 : side < 1)) continue;
                for (int v : FACES[face]) {
                    int dx = 2 * (v & 1) - 1, dy = (v & 2) - 1, dz = (v >> 1 & 2) - 1;
                    // The entity layout carries box coordinates in Normal and the local eye in the UV fields.
                    buffer.addVertex(matrix, dx * width, y + dy * height, dz * width)
                            .setColor(major, heat, kind / 3f, opacity).setUv(ex, ey)
                            .setUv1(Math.clamp(Math.round(ez * 128), -32767, 32767), Math.round(t * 32) & 32767)
                            .setUv2(0, 0).setNormal(dx, dy, dz);
                }
            }
        });
    }
}
