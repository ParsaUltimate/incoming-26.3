package ua.zentix.incoming;

import java.util.Locale;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import ua.zentix.incoming.nuclear.model.FalloutModel;
import ua.zentix.incoming.nuclear.model.SicknessModel;
import ua.zentix.incoming.nuclear.radiation.GeigerFormat;
import ua.zentix.incoming.nuclear.radiation.RadiationDose;
import ua.zentix.incoming.nuclear.radiation.Shielding;
import ua.zentix.incoming.registry.ModSounds;

/** Personal dose survives logout and dimension changes. Death starts a fresh exposure history. */
final class Fallout {
    private Fallout() {}
    static void initialize() { Illness.initialize(); }
    static final AttachmentType<RadiationDose> DOSE = AttachmentRegistry.createPersistent(
            Incoming.id("radiation_dose"), RadiationDose.CODEC);

    static RadiationDose step(RadiationDose old, long now, double field, double integrated, double hours,
                              double elapsed, double shield, boolean rain, boolean wet, boolean creative) {
        double dust = old.contamination() * Math.pow(Math.max(FalloutModel.MIN_DECAY_HOURS, hours - elapsed)
                / Math.max(FalloutModel.MIN_DECAY_HOURS, hours), FalloutModel.DECAY_EXP);
        if (rain) dust = Math.max(dust, Math.min(dust + field * 0.05, field * 2));
        if (wet) dust *= 0.8;
        if (dust < 0.01) dust = 0;
        double dose = old.doseGy() + (creative ? 0 : (integrated * shield + dust * elapsed) * 0.01);
        long exposed = old.isExposed() || dose < SicknessModel.MIN_DOSE ? old.exposedAt() : now;
        return new RadiationDose((float) dose, (float) dust, exposed, (float) (field * shield + dust));
    }

    static double integral(NuclearHistory.Event e, double x, double z, double from, double to) {
        double first = Math.max(0, from / 3600), last = to / 3600;
        if (last <= first) return 0;
        double arriving = e.field.arrivalHours(x, z);
        double deposit = !e.air && last >= arriving
                ? e.field.doseRateAtH1(x, z) * FalloutModel.decayHours(Math.max(first, arriving), last) : 0;
        double rain = e.blackRain ? e.rain.depositH1(x, z, to) : 0;
        if (rain > 0) deposit += rain * FalloutModel.decayHours(Math.max(first, e.rain.startSeconds(x, z) / 3600), last);
        return deposit;
    }

    static void tick(ServerPlayer p, NuclearHistory history) {
        var target = (AttachmentTarget) p;
        var old = target.getAttachedOrElse(DOSE, RadiationDose.NONE);
        boolean counter = p.isHolding(Content.GEIGER_COUNTER);
        if (history.events.isEmpty() && old.equals(RadiationDose.NONE) && !counter) return;
        double rate = 0, integrated = 0, elapsed = 1.0 / 3600, newest = Double.POSITIVE_INFINITY;
        boolean rain = false;
        for (var e : history.events) {
            double hours = e.seconds / 3600;
            double x = p.getX() - e.at.getX(), z = p.getZ() - e.at.getZ();
            double before = Math.max(0, e.previous / 3600);
            integrated += integral(e, x, z, e.previous, e.seconds);
            double h1 = e.blackRain ? e.rain.depositH1(x, z, e.seconds) : 0;
            if (!e.air && hours >= e.field.arrivalHours(x,z)) {
                rate += e.field.doseRate(x,z,hours);
            }
            if (h1 > 0) {
                rate += h1 * Math.pow(Math.max(FalloutModel.MIN_DECAY_HOURS, hours), -FalloutModel.DECAY_EXP);
                rain |= e.rain.raining(x,z,e.seconds);
            }
            if (hours < newest) {
                newest = hours;
                elapsed = Math.max(0, hours - before);
            }
        }
        if (!Double.isFinite(newest)) newest = 1;
        var w = p.level();
        double shield = rate > 0 || integrated > 0
                ? Shielding.fallout(w, p.position().add(0, p.getBbHeight() / 2, 0)) : 1;
        rain = rain && w.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                p.getBlockX(), p.getBlockZ()) <= p.getEyeY();
        var dose = step(old, ua.zentix.incoming.util.WorldClock.ticks(w), rate, integrated, newest, elapsed,
                shield, rain, p.isInWater(), p.isCreative());
        if (!old.equals(dose)) target.setAttached(DOSE, dose);
        if (counter) {
            p.sendOverlayMessage(Component.translatable("incoming.geiger.rate", GeigerFormat.rate(dose.rate()))
                    .append("  ").append(Component.translatable("incoming.geiger.dose", String.format(Locale.ROOT,"%.3f",dose.doseGy()))));
            if (dose.rate() > 0.001 || p.getRandom().nextFloat() < 0.08f)
                Strike.notifyAt(p, ModSounds.GEIGER_CLICK, SoundSource.PLAYERS, 0.7f,
                        (float) Math.clamp(0.85 + 0.18 * Math.log10(Math.max(0.01,dose.rate())), 0.65, 1.8));
        }
        if (!p.isCreative()) Illness.sickness(w, p, dose);
    }
}
