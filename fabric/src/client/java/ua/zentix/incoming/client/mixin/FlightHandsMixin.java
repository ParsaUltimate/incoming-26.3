package ua.zentix.incoming.client.mixin;

import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ua.zentix.incoming.client.FlightMonitor;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class FlightHandsMixin {
    @Inject(method = "submitHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void incoming$hideHands(CallbackInfo ci) {
        if (FlightMonitor.active()) ci.cancel();
    }
}
