package ua.zentix.incoming.client.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RenderPipelines.class)
public interface PipelineAccess {
    @Invoker("register")
    static RenderPipeline incomingRegister(RenderPipeline pipeline) {
        throw new AssertionError("Render pipeline invoker unavailable");
    }
}
