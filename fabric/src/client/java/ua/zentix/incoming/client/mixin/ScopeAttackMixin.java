package ua.zentix.incoming.client.mixin;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.Orders;
import ua.zentix.incoming.FireGrad;
import ua.zentix.incoming.client.Scope;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

@Mixin(Minecraft.class)
abstract class ScopeAttackMixin {
    // Read scoped attacks before vanilla drains clicks during item use.
    @Inject(method = "handleKeybinds()V", at = @At("HEAD"))
    private void incomingFire(CallbackInfo ci) {
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() != null || !Scope.active(mc.player)) return;
        var held = mc.player.getUseItem();
        if (!mc.options.keyAttack.consumeClick()) return;
        var kind = held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT).weapon();
        if (kind == WeaponType.ROCKET && ClientPlayNetworking.canSend(FireGrad.TYPE)) {
            ClientPlayNetworking.send(new FireGrad());
        } else if (kind != WeaponType.ROCKET && ClientPlayNetworking.canSend(Orders.TYPE)) {
            ClientPlayNetworking.send(new Orders(kind));
        }
    }
}
