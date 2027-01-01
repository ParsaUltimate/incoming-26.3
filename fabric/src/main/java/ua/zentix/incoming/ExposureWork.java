package ua.zentix.incoming;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.model.BurnInjury;
import ua.zentix.incoming.nuclear.model.PromptRadiationModel;
import ua.zentix.incoming.nuclear.model.ThermalModel;
import ua.zentix.incoming.nuclear.radiation.FlashBurns;
import ua.zentix.incoming.nuclear.radiation.Shielding;
import ua.zentix.incoming.util.WorldClock;

/** Per-level work queues. Resolve only loaded subjects and never issue chunk tickets for a shielding ray. */
final class ExposureWork {
    private final ArrayDeque<Pulse> pulses = new ArrayDeque<>();
    private final ArrayDeque<Mob> mobs = new ArrayDeque<>();
    private List<Interval> deposits = List.of();
    private long nextPass;

    void clear() {
        pulses.clear();
        mobs.clear();
        deposits = List.of();
        nextPass = 0;
    }

    void pulse(ServerLevel w, Strike burst, boolean air) {
        int kt = burst.yieldKt();
        double visibility = w.isThundering() ? ThermalModel.VISIBILITY_THUNDER :
                w.isRaining() ? ThermalModel.VISIBILITY_RAIN : ThermalModel.VISIBILITY_CLEAR;
        double radius = Math.max(radiusForDose(kt, 50),
                ThermalModel.rangeForFluence(BurnInjury.lowest(kt), kt, !air, visibility));
        var subjects = new ArrayDeque<LivingEntity>();
        for (var e : w.getEntities(EntityTypeTest.forClass(LivingEntity.class),
                e -> e.isAlive() && (e instanceof ServerPlayer || e.distanceToSqr(burst) <= radius * radius))) {
            if (e instanceof ServerPlayer) subjects.addFirst(e);
            else subjects.addLast(e);
        }
        if (!subjects.isEmpty())
            pulses.add(new Pulse(burst.position(), kt, air, visibility, burst.owner(), burst.getUUID().getLeastSignificantBits(),
                    WorldClock.ticks(w), subjects));
    }

    void tick(ServerLevel w, NuclearHistory history) {
        long until = System.nanoTime() + 1_000_000;
        if (!w.getGameRules().get(WorldRules.MOB_RADIATION)) mobs.clear();
        if (mobs.isEmpty() && w.getGameTime() >= nextPass) {
            nextPass = w.getGameTime() + 200;
            var fields = new ArrayList<Interval>();
            for (var e : history.events) {
                if (e.seconds > e.lastMobPass) fields.add(new Interval(e, e.lastMobPass, e.seconds));
                e.lastMobPass = e.seconds;
            }
            deposits = fields;
            if (!fields.isEmpty() && w.getGameRules().get(WorldRules.MOB_RADIATION)) {
                mobs.addAll(w.getEntities(EntityTypeTest.forClass(Mob.class), Illness::affectsMob));
                history.setDirty();
            }
        }
        for (int i = 0; i < 32 && System.nanoTime() < until; i++) {
            if (!pulses.isEmpty()) {
                var pulse = pulses.getFirst();
                var e = pulse.subjects.removeFirst();
                if (e.level() == w && e.isAlive()) pulse.expose(w, e);
                if (pulse.subjects.isEmpty()) pulses.removeFirst();
            } else if (!mobs.isEmpty()) {
                var e = mobs.removeFirst();
                if (e.level() != w || !e.isAlive()) continue;
                double dose = 0;
                for (var field : deposits) dose += field.exposure(e);
                if (dose <= 0) continue;
                double shielding = Shielding.fallout(w, e.position().add(0, e.getBbHeight() / 2, 0));
                Illness.addDose(e, (float)(dose * shielding * 0.01), WorldClock.ticks(w));
            } else break;
        }
    }

    private record Interval(NuclearHistory.Event event, double from, double to) {
        double exposure(Mob e) {
            return Fallout.integral(event, e.getX() - event.at.getX(), e.getZ() - event.at.getZ(), from, to);
        }
    }

    record Pulse(Vec3 at, int kt, boolean air, double visibility, UUID owner, long id, long clock,
                 ArrayDeque<LivingEntity> subjects) {
        void expose(ServerLevel w, LivingEntity e) {
            if (e.isSpectator() || e instanceof Player p && p.isCreative()) return;
            var eye = e.getEyePosition();
            double range = eye.distanceTo(at);
            double heat = ThermalModel.fluenceCalPerCm2(range, kt, !air, visibility);
            if ((e instanceof ServerPlayer || heat >= BurnInjury.lowest(kt)) && visible(w, e, eye, at)) {
                var attacker = owner == null ? null : w.getPlayerByUUID(owner);
                if (e instanceof ServerPlayer p) FlashEyes.flash(p, this, attacker, heat);
                if (heat >= BurnInjury.lowest(kt)) FlashBurns.burn(w, kt, id, e, heat, attacker);
            }
            if (!e.isAlive() || !(e instanceof ServerPlayer || Illness.affectsMob(e))) return;
            double rem = PromptRadiationModel.doseRem(range, kt);
            if (rem < 1) return;
            rem *= Shielding.prompt(w, eye, at);
            if (rem < 1) return;
            if (e instanceof ServerPlayer && !w.getGameRules().get(WorldRules.RADIATION)) return;
            if (e instanceof Mob && !w.getGameRules().get(WorldRules.MOB_RADIATION)) {
                if (rem >= 400) e.hurtServer(w, Illness.damage(w, "radiation", owner == null ? null : w.getPlayerByUUID(owner)),
                        rem >= 1000 ? Float.MAX_VALUE : e.getMaxHealth() * 0.5f);
                return;
            }
            Illness.addDose(e, (float)(rem / PromptRadiationModel.REM_PER_GY), clock);
        }

        private static boolean visible(ServerLevel w, LivingEntity e, Vec3 eye, Vec3 at) {
            // Clip from the subject towards the flash, stopping at the edge of the loaded area.
            Vec3 delta = at.subtract(eye);
            double length = delta.length();
            if (length < 1) return true;
            Vec3 step = delta.scale(1 / length);
            for (double i = 0; i < Math.min(128, length); i += 8) {
                var from = eye.add(step.scale(i));
                var to = eye.add(step.scale(Math.min(i + 8, length)));
                if (!FireGrad.loaded(w, from, to, 0)) break;
                var hit = w.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e));
                if (hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceToSqr(at) > 1) return false;
            }
            return true;
        }
    }

    /** Range where prompt-radiation dose falls to {@code rem}, m (bisection of monotonic model). */
    private static double radiusForDose(double yieldKt, double rem) {
        double lo = 1, hi = 100_000;
        for (int i = 0; i < 60; i++) {
            double m = Math.sqrt(lo * hi);
            if (PromptRadiationModel.doseRem(m, yieldKt) > rem) lo = m;
            else hi = m;
        }
        return lo;
    }
}
