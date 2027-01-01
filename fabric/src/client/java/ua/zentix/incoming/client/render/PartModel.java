package ua.zentix.incoming.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;

/** Bake the reference trailer's textured cuboids into one batch per block texture. */
public final class PartModel {
    private record Vertex(float x, float y, float z, float u, float v, float nx, float ny, float nz) {}
    private final Map<Identifier,List<Vertex>> faces;
    private PartModel(Map<Identifier,List<Vertex>> parts) { faces = Map.copyOf(parts); }

    public void draw(PoseStack pose, SubmitNodeCollector nodes, int light) {
        faces.forEach((id, vertices) -> nodes.submitCustomGeometry(pose, RenderTypes.entityCutout(id),
                (matrix, out) -> {
                    for (var v : vertices) out.addVertex(matrix, v.x, v.y, v.z).setColor(-1).setUv(v.u, v.v)
                            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(matrix, v.nx, v.ny, v.nz);
                }));
    }

    public static Builder builder() { return new Builder(); }
    public static final class Builder {
        private final Map<Identifier,List<Vertex>> parts = new LinkedHashMap<>();

        public Builder block(Block block, float x, float y, float z, float sx, float sy, float sz) {
            var key = BuiltInRegistries.BLOCK.getKey(block);
            var texture = key.withPath("textures/block/" + key.getPath() + ".png");
            var vertices = parts.computeIfAbsent(texture, id -> new ArrayList<>());
            float[] origin = {x,y,z}, size = {sx,sy,sz};
            for (int axis = 0; axis < 3; axis++) {
                int a = (axis+1)%3, b = (axis+2)%3;
                for (int side : new int[]{-1,1}) {
                    float[] n = new float[3];
                    n[axis] = side;
                    for (int j = 0; j < 4; j++) {
                        int corner = side == 1 ? j : 3-j;
                        float u = corner == 1 || corner == 2 ? 1 : 0;
                        float v = corner >= 2 ? 1 : 0;
                        float[] p = origin.clone();
                        if (side == 1) p[axis] += size[axis];
                        p[a] += u * size[a];
                        p[b] += v * size[b];
                        vertices.add(new Vertex(p[0],p[1],p[2],u,1-v,n[0],n[1],n[2]));
                    }
                }
            }
            return this;
        }

        public PartModel build() { return new PartModel(parts); }
    }
}
