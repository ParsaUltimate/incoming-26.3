package ua.zentix.incoming.client.mixin;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RenderType.class)
public interface RenderTypeAccess {
    @Invoker("create")
    static RenderType incomingCreate(String name, RenderSetup setup) {
        throw new AssertionError("Render type invoker unavailable");
    }
}
