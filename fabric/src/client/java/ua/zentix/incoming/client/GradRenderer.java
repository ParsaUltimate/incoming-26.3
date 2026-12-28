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
import ua.zentix.incoming.Strike;
import net.minecraft.world.entity.Entity;
import java.util.HashMap;
import java.util.Map;
import ua.zentix.incoming.Incoming;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/** Bake the original generated quad meshes once per renderer reload. */
final class GradRenderer<T extends Entity> extends EntityRenderer<T, GradRenderer.State> {
    static final class State extends EntityRenderState {
        float yaw, pitch, age, release;
    }
    record Vertex(float[] p, float[] uv, float[] normal, boolean glow) {}
    private record Mesh(List<Vertex> near, List<Vertex> far) {}
    private final Map<String, Mesh> parts = new HashMap<>();
    private final String kind;

    GradRenderer(EntityRendererProvider.Context context, String kind, String... extras) {
        super(context);
        this.kind = kind;
        load(context.getResourceManager(), "body");
        for (var part : extras) load(context.getResourceManager(), part);
    }

    private void load(ResourceProvider resources, String part) {
        var name = kind + "_" + part;
        var near = read(resources, name);
        var far = kind.equals("interceptor") || part.startsWith("door") ? near : read(resources, name + "_lod1");
        parts.put(part, new Mesh(near, far));
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(T e, State state, float delta) {
        super.extractRenderState(e, state, delta);
        state.yaw = (float) Math.toRadians(-e.getYRot(delta));
        state.pitch = (float) Math.toRadians(e.getXRot(delta));
        state.age = e instanceof Strike s ? s.flightAge() + delta : state.ageInTicks;
        state.release = e instanceof Strike s ? s.releaseAge() + delta : 0;
    }

    @Override public void submit(State s, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera) {
        if (s.isInvisible) return;
        pose.pushPose();
        float roll = kind.equals("rocket") ? s.age * 0.5f : kind.equals("bomb") ? s.age * 0.05f : 0;
        pose.rotate(new Quaternionf().rotationYXZ(s.yaw, s.pitch, roll));
        draw("body", s, pose, nodes);
        if (parts.containsKey("booster") && s.age < 12) draw("booster", s, pose, nodes);
        if (kind.equals("loiter")) {
            float open = Math.clamp((s.age - 2) / 6, 0, 1);
            float span = 0.15f + 0.85f * open * open * (3 - 2 * open);
            pose.pushPose();
            pose.scale(span, span, 1);
            draw("wings", s, pose, nodes);
            pose.popPose();
        }
        if (parts.containsKey("prop")) {
            pose.rotate(new Quaternionf().rotationZ(s.age * (kind.equals("loiter") ? 2.2f : 2)));
            draw("prop", s, pose, nodes);
        }
        if (kind.equals("missile")) {
            for (int sign : new int[]{-1, 1}) {
                pose.pushPose();
                pose.translate(sign * 0.21f, 0, 0.45f);
                pose.rotate(new Quaternionf().rotationY(sign * 1.570796f * Math.clamp((12 - s.age) / 10, 0, 1)));
                pose.translate(-sign * 0.21f, 0, -0.45f);
                draw(sign > 0 ? "wing_l" : "wing_r", s, pose, nodes);
                pose.popPose();
            }
            pose.translate(0, 0.16f * Math.clamp((14 - s.age) / 6, 0, 1), 0);
            draw("intake", s, pose, nodes);
        }
        if (kind.equals("bomber")) {
            float open = Math.clamp((s.release + 10) / 10, 0, 1) * Math.clamp((40 - s.release) / 20, 0, 1);
            for (int side : new int[]{-1, 1}) {
                for (int hinge : new int[]{-1, 1}) {
                    float x = side * (hinge < 0 ? 0.4f : 3), y = hinge < 0 ? -0.93f : -0.68f;
                    pose.pushPose();
                    pose.translate(x, y, 0);
                    pose.rotate(new Quaternionf().rotationZ(side * hinge * open * 1.45f));
                    pose.translate(-x, -y, 0);
                    draw("door_" + (side > 0 ? "l" : "r") + (hinge < 0 ? "_in" : "_out"), s, pose, nodes);
                    pose.popPose();
                }
            }
        }
        pose.popPose();
    }

    private void draw(String part, State state, PoseStack pose, SubmitNodeCollector nodes) {
        var mesh = parts.get(part);
        var model = state.distanceToCameraSq > 96 * 96 ? mesh.far : mesh.near;
        drawGeometry(pose, nodes, model, kind, state.lightCoords);
    }

    static void drawGeometry(PoseStack pose, SubmitNodeCollector nodes, List<Vertex> model, String kind, int light) {
        nodes.submitCustomGeometry(pose, RenderTypes.entityCutout(Incoming.id("textures/block/weapon/" + kind + ".png")),
                (matrix, buffer) -> {
                    for (var v : model) {
                        buffer.addVertex(matrix, v.p[0], v.p[1], v.p[2]).setColor(-1)
                                .setUv(v.uv[0], v.uv[1]).setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(v.glow ? LightCoordsUtil.FULL_BRIGHT : light)
                                .setNormal(matrix, v.normal[0], v.normal[1], v.normal[2]);
                    }
                });
    }

    private static float[] values(String[] fields, int n) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) out[i] = Float.parseFloat(fields[i + 1]);
        return out;
    }

    static List<Vertex> read(ResourceProvider resources, String name) {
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
