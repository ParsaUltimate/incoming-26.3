package ua.zentix.incoming.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.Device;
import ua.zentix.incoming.client.render.LaunchModels;
import ua.zentix.incoming.entity.Launcher;
import ua.zentix.incoming.entity.LauncherEntity;
import ua.zentix.incoming.entity.LauncherMount;
import ua.zentix.incoming.entity.LauncherRack;

/** Capture rack orientation during extraction. Submission never reads the entity or the world. */
final class LauncherRenderer extends EntityRenderer<LauncherEntity, LauncherRenderer.State> {
    private record Pose(float yaw, float angle, LauncherRack rack, LauncherMount mount) {
        static Pose of(Launcher e, long time, float partial, boolean equipped) {
            return new Pose((float)-Math.toRadians(e.yaw()), (float)-Math.toRadians(e.deployedElevation(time, partial)),
                    equipped ? e.rack() : null, e.mount());
        }

        void draw(PoseStack stack, SubmitNodeCollector nodes, List<GradRenderer.Vertex> tubes, int light) {
            stack.pushPose();
            stack.rotate(new Quaternionf().rotationY(yaw));
            (mount == LauncherMount.TRAILER ? LaunchModels.TRAILER : LaunchModels.PAD).draw(stack, nodes, light);
            if (rack != null) {
                stack.translate(0, mount.up, -mount.back);
                stack.rotate(new Quaternionf().rotationX(angle));
                switch (rack) {
                    case ROCKET -> GradRenderer.drawGeometry(stack, nodes, tubes, "rocket_rack", light);
                    case MISSILE -> LaunchModels.MISSILE_RACK.draw(stack, nodes, light);
                    case DRONE -> LaunchModels.DRONE_RACK.draw(stack, nodes, light);
                    case LOITER -> LaunchModels.LOITER_RACK.draw(stack, nodes, light);
                }
            }
            stack.popPose();
        }
    }

    static void initialize() {
        EntityRendererRegistry.register(Content.TRAILER, LauncherRenderer::new);
        BlockEntityRendererRegistry.register(Device.padType(), Pad::new);
    }

    static final class State extends EntityRenderState { Pose rack; }
    private final List<GradRenderer.Vertex> tubes;
    private LauncherRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        tubes = GradRenderer.read(ctx.getResourceManager(), "rocket_rack_body");
    }

    @Override public State createRenderState() { return new State(); }
    @Override public void extractRenderState(LauncherEntity e, State state, float partial) {
        super.extractRenderState(e, state, partial);
        state.rack = Pose.of(e, e.level().getGameTime(), partial, true);
    }

    @Override public void submit(State state, PoseStack stack, SubmitNodeCollector nodes, CameraRenderState camera) {
        if (!state.isInvisible) state.rack.draw(stack, nodes, tubes, state.lightCoords);
    }

    static final class PadState extends BlockEntityRenderState { Pose rack; }
    private static final class Pad implements BlockEntityRenderer<Device, PadState> {
        private final List<GradRenderer.Vertex> tubes;
        Pad(BlockEntityRendererProvider.Context ctx) {
            tubes = GradRenderer.read(Minecraft.getInstance().getResourceManager(), "rocket_rack_body");
        }

        @Override public PadState createRenderState() { return new PadState(); }
        @Override public boolean shouldRenderOffScreen() { return true; }
        @Override public int getViewDistance() { return 160; }

        @Override public void extractRenderState(Device e, PadState state, float partial, Vec3 camera,
                                                 ModelFeatureRenderer.CrumblingOverlay overlay) {
            BlockEntityRenderer.super.extractRenderState(e, state, partial, camera, overlay);
            var level = e.getLevel();
            state.rack = Pose.of(e, level == null ? 0 : level.getGameTime(), partial, e.programmed());
            if (level != null) state.lightCoords = LightCoordsUtil.getLightCoords(level, e.getBlockPos().above());
        }

        @Override public void submit(PadState state, PoseStack stack, SubmitNodeCollector nodes, CameraRenderState camera) {
            stack.pushPose();
            stack.translate(0.5, 0, 0.5);
            state.rack.draw(stack, nodes, tubes, state.lightCoords);
            stack.popPose();
        }
    }
}
