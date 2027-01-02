package ua.zentix.incoming.mixin;

import java.util.List;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.consume_effects.ClearAllStatusEffectsConsumeEffect;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ua.zentix.incoming.Illness;

/** Milk should clear other effects normally. Leave /effect clear and death alone. */
@Mixin(ClearAllStatusEffectsConsumeEffect.class)
abstract class RemedyMixin {
    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void incoming$remedy(Level level, ItemStack food, LivingEntity e, CallbackInfoReturnable<Boolean> cir) {
        if (!e.hasEffect(Illness.BURNS) && !e.hasEffect(Illness.RADIATION_SICKNESS)) return;
        boolean changed = false;
        if (!level.isClientSide()) for (var effect : List.copyOf(e.getActiveEffects())) {
            var type = effect.getEffect();
            if (!type.equals(Illness.BURNS) && !type.equals(Illness.RADIATION_SICKNESS))
                changed |= e.removeEffect(type);
        }
        cir.setReturnValue(changed);
    }
}
