package ua.zentix.incoming.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Quaternionf;
import ua.zentix.incoming.GradRocket;
import ua.zentix.incoming.Incoming;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/** Bake the original generated quad meshes once per renderer reload. */
final class GradRenderer extends EntityRenderer<GradRocket, GradRenderer.State> {
    static final class State extends EntityRenderState {
        float yaw, pitch;
    }
    private record Vertex(float[] p, float[] uv, float[] normal, boolean glow) {}
    private final List<Vertex> near, far;

    GradRenderer(EntityRendererProvider.Context context) {
        super(context);
        near = read(context.getResourceManager(), "rocket_body");
        far = read(context.getResourceManager(), "rocket_body_lod1");
    }

    @Override public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(GradRocket rocket, State state, float delta) {
        super.extractRenderState(rocket, state, delta);
        state.yaw = (float) Math.toRadians(-rocket.getYRot(delta));
        state.pitch = (float) Math.toRadians(rocket.getXRot(delta));
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera) {
        if (state.isInvisible) return;
        var model = state.distanceToCameraSq > 96 * 96 ? far : near;
        int light = state.lightCoords;
        pose.pushPose();
        pose.rotate(new Quaternionf().rotationYXZ(state.yaw, state.pitch, state.ageInTicks * 0.5f));
        nodes.submitCustomGeometry(pose, RenderTypes.entityCutout(Incoming.id("textures/block/weapon/rocket.png")),
                (matrix, buffer) -> {
                    for (var v : model) {
                        buffer.addVertex(matrix, v.p[0], v.p[1], v.p[2]).setColor(-1)
                                .setUv(v.uv[0], v.uv[1]).setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(v.glow ? LightCoordsUtil.FULL_BRIGHT : light)
                                .setNormal(matrix, v.normal[0], v.normal[1], v.normal[2]);
                    }
                });
        pose.popPose();
    }

    private static float[] values(String[] fields, int n) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) out[i] = Float.parseFloat(fields[i + 1]);
        return out;
    }

    private static List<Vertex> read(ResourceProvider resources, String name) {
        var positions = new ArrayList<float[]>();
        var normals = new ArrayList<float[]>();
        var uvs = new ArrayList<float[]>();
        var vertices = new ArrayList<Vertex>();
        boolean glow = false;
        try (var reader = resources.openAsReader(Incoming.id("models/weapon/" + name + ".obj"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] f = line.trim().split("\\s+");
                switch (f[0]) {
                    case "v" -> positions.add(values(f, 3));
                    case "vt" -> uvs.add(values(f, 2));
                    case "vn" -> normals.add(values(f, 3));
                    case "usemtl" -> glow = f[1].equals("glow");
                    case "f" -> {
                        if (f.length != 5) throw new IOException("Expected quads in " + name);
                        for (int i = 1; i <= 4; i++) {
                            String[] index = f[i].split("/");
                            vertices.add(new Vertex(positions.get(Integer.parseInt(index[0]) - 1),
                                    uvs.get(Integer.parseInt(index[1]) - 1),
                                    normals.get(Integer.parseInt(index[2]) - 1), glow));
                        }
                    }
                }
            }
            if (vertices.isEmpty()) throw new IOException("Empty mesh " + name);
            return List.copyOf(vertices);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
