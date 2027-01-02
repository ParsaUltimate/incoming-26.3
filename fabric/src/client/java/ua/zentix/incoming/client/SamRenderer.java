package ua.zentix.incoming.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import ua.zentix.incoming.Device;

/** The block model is the cabin. The original four-canister rack extends above its section. */
final class SamRenderer implements BlockEntityRenderer<Device, SamRenderer.State> {
    static final class State extends BlockEntityRenderState {
        float yaw;
    }

    private final List<GradRenderer.Vertex> rack;

    static void initialize() {
        BlockEntityRendererRegistry.register(Device.radarType(), SamRenderer::new);
    }

    private SamRenderer(BlockEntityRendererProvider.Context context) {
        rack = GradRenderer.read(Minecraft.getInstance().getResourceManager(), "sam_pack");
    }

    @Override public State createRenderState() { return new State(); }
    @Override public boolean shouldRenderOffScreen() { return true; }
    @Override public int getViewDistance() { return 160; }

    @Override public void extractRenderState(Device device, State state, float partialTick,
                                             Vec3 camera, ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(device, state, partialTick, camera, overlay);
        state.yaw = (float) -Math.toRadians(device.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot());
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.rotate(new Quaternionf().rotationY(state.yaw));
        GradRenderer.drawGeometry(pose, nodes, rack, "sam", state.lightCoords);
        pose.popPose();
    }
}
