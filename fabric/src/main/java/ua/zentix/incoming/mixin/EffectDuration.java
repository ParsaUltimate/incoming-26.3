package ua.zentix.incoming.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MobEffectInstance.class)
public interface EffectDuration {
    @Accessor("duration") void incoming$duration(int duration);
    @Accessor("hiddenEffect") MobEffectInstance incoming$hidden();
}
