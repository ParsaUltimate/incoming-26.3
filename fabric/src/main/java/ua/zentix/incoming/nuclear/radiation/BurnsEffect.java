package ua.zentix.incoming.nuclear.radiation;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.resources.Identifier;
import ua.zentix.incoming.Illness;
import ua.zentix.incoming.Incoming;
import ua.zentix.incoming.mixin.EffectDuration;
import ua.zentix.incoming.nuclear.model.BurnInjury;
import ua.zentix.incoming.util.WorldClock;

public final class BurnsEffect extends MobEffect {
    static final int SHOCK = BurnInjury.SHOCK_LEVEL;
    static final Identifier ID = Incoming.id("burns");

    public BurnsEffect() { super(MobEffectCategory.HARMFUL, 0xB5461E); }

    @Override public void addAttributeModifiers(AttributeMap map, int amplifier) {
        var hp = map.getInstance(Attributes.MAX_HEALTH);
        if (hp != null) hp.addOrUpdateTransientModifier(new AttributeModifier(ID, -BurnInjury.lost(amplifier),
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    @Override public void removeAttributeModifiers(AttributeMap map) {
        var hp = map.getInstance(Attributes.MAX_HEALTH);
        if (hp != null) hp.removeModifier(ID);
    }

    @Override public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) { return true; }

    @Override public boolean applyEffectTick(ServerLevel level, LivingEntity e, int amplifier) {
        MobEffectInstance burns = e.getEffect(Illness.BURNS);
        if (burns == null) return false;
        if (amplifier >= SHOCK && burns.getDuration() == 1) {
            e.hurtServer(level, Illness.damage(level, "burn_shock", null), Float.MAX_VALUE);
        } else if (level.getGameTime() % WorldClock.PACE_TICKS == 0) {
            int add = WorldClock.PACE_TICKS - (int) WorldClock.lastSecond(level);
            if (add == 0) return true;
            // Pace both the visible injury and weaker, longer burns hidden beneath it.
            for (var b = burns; b != null; b = ((EffectDuration)(Object)b).incoming$hidden()) {
                if (!b.isInfiniteDuration()) ((EffectDuration)(Object)b).incoming$duration(
                        Math.clamp((long)b.getDuration() + add, 2, Integer.MAX_VALUE / 2));
            }
            if (Math.abs(add) >= WorldClock.PACE_TICKS * 10 && e instanceof ServerPlayer p)
                p.connection.send(new ClientboundUpdateMobEffectPacket(p.getId(), burns, false));
        }
        return true;
    }
}
