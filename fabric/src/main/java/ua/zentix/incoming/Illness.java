package ua.zentix.incoming;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.Entity;
import ua.zentix.incoming.nuclear.model.SicknessModel;
import ua.zentix.incoming.nuclear.radiation.BurnsEffect;
import ua.zentix.incoming.nuclear.radiation.RadiationDose;
import ua.zentix.incoming.util.WorldClock;

/** The player ticker drives the marker. Only exposed mobs need an effect tick. */
public final class Illness {
    private Illness() {}
    private static final Identifier HEALTH_PENALTY = Incoming.id("radiation_sickness");
    public static final Holder<MobEffect> BURNS = Registry.registerForHolder(
            BuiltInRegistries.MOB_EFFECT, Incoming.id("burns"), new BurnsEffect());
    public static final Holder<MobEffect> RADIATION_SICKNESS = Registry.registerForHolder(
            BuiltInRegistries.MOB_EFFECT, HEALTH_PENALTY, new MobEffect(MobEffectCategory.HARMFUL, 0x6B8E23) {
                @Override public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
                    return duration % 20 == 0;
                }
                @Override public boolean applyEffectTick(ServerLevel w, LivingEntity e, int amplifier) {
                    return e instanceof Player || tickMob(w, e);
                }
                @Override public void removeAttributeModifiers(net.minecraft.world.entity.ai.attributes.AttributeMap map) {
                    var hp = map.getInstance(Attributes.MAX_HEALTH);
                    if (hp != null) hp.removeModifier(HEALTH_PENALTY);
                }
            });

    static void initialize() {}

    public static DamageSource damage(ServerLevel w, String key, Entity owner) {
        var type = ResourceKey.create(Registries.DAMAGE_TYPE, Incoming.id(key));
        return new DamageSource(w.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(type), null, owner);
    }

    static RadiationDose dose(LivingEntity e) {
        return ((AttachmentTarget)e).getAttachedOrElse(Fallout.DOSE, RadiationDose.NONE);
    }

    static boolean affectsMob(LivingEntity e) {
        return e instanceof Mob && !e.typeHolder().is(EntityTypeTags.UNDEAD);
    }

    static void addDose(LivingEntity e, float gy, long at) {
        RadiationDose r = dose(e);
        float total = r.doseGy() + gy;
        var next = new RadiationDose(total, r.contamination(),
                r.isExposed() || total < SicknessModel.MIN_DOSE ? r.exposedAt() : at, r.rate());
        ((AttachmentTarget)e).setAttached(Fallout.DOSE, next);
        if (affectsMob(e) && next.isExposed() && !e.hasEffect(RADIATION_SICKNESS))
            e.addEffect(new MobEffectInstance(RADIATION_SICKNESS, MobEffectInstance.INFINITE_DURATION, 0, true, false, false));
    }

    public static boolean preventHealing(LivingEntity e) {
        if (!(e.level() instanceof ServerLevel w) || !e.hasEffect(RADIATION_SICKNESS)) return false;
        if (e instanceof Player && !w.getGameRules().get(WorldRules.RADIATION)) return false;
        var r = dose(e);
        var stage = stage(e, r);
        return (stage == SicknessModel.Stage.MANIFEST || stage == SicknessModel.Stage.FATAL)
                && SicknessModel.noRegeneration(r.doseGy());
    }

    private static SicknessModel.Stage stage(LivingEntity e, RadiationDose r) {
        if (!r.isExposed()) return SicknessModel.Stage.NONE;
        return SicknessModel.stage(r.doseGy(), hoursSinceExposure(e, r), SicknessModel.fated(r.doseGy(), fate(e, r)));
    }

    /**
     * Exposed subject randomness 0..1 ({@link SicknessModel#fated}): unique per subject and exposure, from UUID and the time
     * dose crossed 1 Gy. Does not change as dose grows: only dose determines death.
     */
    static double fate(LivingEntity e, RadiationDose r) {
        long h = HashCommon.mix(e.getUUID().getMostSignificantBits() ^ HashCommon.mix(e.getUUID().getLeastSignificantBits() ^ r.exposedAt()));
        return (h >>> 11) * 0x1.0p-53;
    }

    /** World-clock hours since dose crossed 1 Gy ({@link WorldClock}). */
    private static double hoursSinceExposure(LivingEntity e, RadiationDose r) {
        return (WorldClock.ticks((ServerLevel)e.level()) - r.exposedAt()) / WorldClock.HOUR;
    }

    /**
     * One second of mob sickness (from {@link #RADIATION_SICKNESS}). Nothing before prodrome, then the same stages
     * as a player; false — recovered, course ended, remove effect.
     */
    static boolean tickMob(ServerLevel level, LivingEntity e) {
        RadiationDose r = dose(e);
        if (!r.isExposed()) return false;
        if (hoursSinceExposure(e, r) < SicknessModel.onsetHours(r.doseGy())) return true;
        sickness(level, e, r);
        return stage(e, r) != SicknessModel.Stage.NONE;
    }

    /**
     * Radiation sickness stages: nausea and vomiting, latent period, manifest illness (weakness, hunger, reduced health), death;
     * at a cerebral dose, ataxia throughout.
     */
    static void sickness(ServerLevel level, LivingEntity p, RadiationDose r) {
        SicknessModel.Stage stage = stage(p, r);
        AttributeInstance health = p.getAttribute(Attributes.MAX_HEALTH);
        double penalty = stage == SicknessModel.Stage.MANIFEST || stage == SicknessModel.Stage.FATAL ? SicknessModel.maxHealthPenalty(r.doseGy()) : 0;
        // cerebral form: ataxia for everyone from prodrome onset to death
        int ataxia = SicknessModel.ataxiaSlowness(r.doseGy());
        if (ataxia >= 0 && stage != SicknessModel.Stage.NONE) p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 60, ataxia, true, false, false));
        if (!(p instanceof ServerPlayer player)) {
            cap(health, penalty);
            // mob sickness effect drives its own course (removed when tickMob returns false); nausea means nothing to a mob
            if (stage == SicknessModel.Stage.MANIFEST || stage == SicknessModel.Stage.FATAL) manifest(level, p, r, stage);
            return;
        }
        if (stage == SicknessModel.Stage.NONE) {
            player.removeEffect(RADIATION_SICKNESS);
            cap(health, 0);
            return;
        }
        var marker = player.getEffect(RADIATION_SICKNESS);
        if (marker == null || marker.getAmplifier() != stage.ordinal() - 1 || marker.getDuration() < 40)
            player.addEffect(new MobEffectInstance(RADIATION_SICKNESS, 60, stage.ordinal() - 1, true, false, true));
        cap(health, penalty);
        switch (stage) {
            case PRODROMAL -> {
                player.addEffect(new MobEffectInstance(MobEffects.NAUSEA, 100, 0, true, false, false));
                if (level.getRandom().nextFloat() < 0.04f) vomit(level, player);
            }
            case MANIFEST, FATAL -> {
                int hunger = (int) Math.round(SicknessModel.hungerMultiplier(r.doseGy()) * 2) - 2;
                if (hunger >= 0) player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 60, hunger, true, false, false));
                manifest(level, player, r, stage);
                if (stage == SicknessModel.Stage.FATAL && level.getRandom().nextFloat() < 0.05f) vomit(level, player);
            }
            default -> {}
        }
    }

    private static void cap(AttributeInstance health, double penalty) {
        if (health == null) return;
        if (penalty <= 0) health.removeModifier(HEALTH_PENALTY);
        else health.addOrUpdateTransientModifier(new AttributeModifier(HEALTH_PENALTY, -penalty,
                AttributeModifier.Operation.ADD_VALUE));
    }

    /** Manifest illness for everyone: weakness, and at lethal dose, damage every second. */
    private static void manifest(ServerLevel level, LivingEntity e, RadiationDose r, SicknessModel.Stage stage) {
        int weakness = SicknessModel.weaknessAmplifier(r.doseGy());
        if (weakness >= 0) e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, weakness, true, false, false));
        if (stage == SicknessModel.Stage.FATAL) e.hurtServer(level, damage(level, "radiation", null), Math.max(1, r.doseGy() / 5));
    }

    private static void vomit(ServerLevel level, ServerPlayer p) {
        p.getFoodData().setFoodLevel(Math.max(0, p.getFoodData().getFoodLevel() - 3));
        p.addEffect(new MobEffectInstance(MobEffects.NAUSEA, 200, 0, true, false, false));
        level.playSound(null, p.blockPosition(), SoundEvents.PLAYER_BURP, SoundSource.PLAYERS, 1.0f, 0.6f);
        level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, Items.ROTTEN_FLESH),
                p.getX(), p.getEyeY() - 0.2, p.getZ(), 12, 0.1, 0.1, 0.1, 0.12);
    }
}
