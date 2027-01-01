package ua.zentix.incoming.client.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import ua.zentix.incoming.client.FlightMonitor;

@Mixin(Camera.class)
abstract class FlightCameraMixin {
    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void incoming$lens(float partial, CallbackInfoReturnable<Float> cir) {
        if (FlightMonitor.viewing()) cir.setReturnValue(cir.getReturnValue() * 0.75f);
    }

    @ModifyArgs(method = "alignWithEntity(F)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setRotation(FF)V"))
    private void incoming$gimbal(Args args) {
        if (FlightMonitor.viewing()) {
            args.set(0, FlightMonitor.yaw());
            args.set(1, FlightMonitor.pitch());
        }
    }
}
