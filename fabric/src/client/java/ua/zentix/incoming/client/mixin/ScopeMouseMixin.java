package ua.zentix.incoming.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import ua.zentix.incoming.client.Scope;
import ua.zentix.incoming.client.FlightMonitor;

@Mixin(MouseHandler.class)
abstract class ScopeMouseMixin {
    // After SDL wheel accumulation, screen dispatch and spectator handling, before hotbar selection.
    @Inject(method = "onScroll(JDD)V", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;getInventory()Lnet/minecraft/world/entity/player/Inventory;",
            ordinal = 0))
    private void incomingWheel(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (vertical != 0 && Scope.scroll(vertical)) ci.cancel();
    }

    @ModifyArgs(method = "turnPlayer(D)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void incomingSensitivity(Args args) {
        if (FlightMonitor.viewing()) {
            FlightMonitor.turn((double)args.get(0), (double)args.get(1));
            args.set(0, 0.0);
            args.set(1, 0.0);
            return;
        }
        if (Scope.active(Minecraft.getInstance().player)) {
            args.set(0, (double) args.get(0) / Scope.ZOOM);
            args.set(1, (double) args.get(1) / Scope.ZOOM);
        }
    }
}
