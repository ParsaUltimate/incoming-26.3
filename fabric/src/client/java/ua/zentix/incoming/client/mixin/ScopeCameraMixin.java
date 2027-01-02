package ua.zentix.incoming.client.mixin;

import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ua.zentix.incoming.client.Scope;

@Mixin(AbstractClientPlayer.class)
abstract class ScopeCameraMixin {
    @Inject(method = "getFieldOfViewModifier(ZF)F", at = @At("HEAD"), cancellable = true)
    private void incomingZoom(boolean firstPerson, float scale, CallbackInfoReturnable<Float> result) {
        if (firstPerson && Scope.active((AbstractClientPlayer) (Object) this)) result.setReturnValue(1f / Scope.ZOOM);
    }
}
