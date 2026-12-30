package ua.zentix.incoming.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ua.zentix.incoming.Illness;

@Mixin(LivingEntity.class)
abstract class HealMixin {
    @Inject(method = "heal", at = @At("HEAD"), cancellable = true)
    private void incoming$heal(float amount, CallbackInfo ci) {
        if (Illness.preventHealing((LivingEntity)(Object)this)) ci.cancel();
    }
}
