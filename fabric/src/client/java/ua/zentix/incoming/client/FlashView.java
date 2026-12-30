package ua.zentix.incoming.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.HitResult;
import ua.zentix.incoming.Strike;
import ua.zentix.incoming.client.far.Sight;
import ua.zentix.incoming.client.nuclear.NukeExposure;
import ua.zentix.incoming.nuclear.model.BlackBody;
import ua.zentix.incoming.nuclear.model.FireballModel;
import ua.zentix.incoming.nuclear.model.FlashLight;
import ua.zentix.incoming.nuclear.model.ThermalModel;
import ua.zentix.incoming.util.Air;

/** At the actual camera, including a tracked projectile. Honor the vanilla reduced-flash option. */
final class FlashView {
    private static final double PEAK = BlackBody.luminance(FireballModel.PEAK_K);

    static int opacity(Minecraft mc, Strike burst) {
        var camera = mc.getCameraEntity();
        var level = mc.level;
        if (mc.options.hideLightningFlash().get() || camera == null || level == null || burst.flightAge() < 0) return 0;
        int kt = Math.max(1, burst.yieldKt());
        double after = burst.flightAge() / 20.0 - FireballModel.secondMaximumSeconds(kt);
        if (after > 4) return 0;
        var eye = camera.getEyePosition();
        var source = burst.position();
        double distance = Math.max(1, source.distanceTo(eye));
        double visibility = Sight.range(level.getRainLevel(1), level.getThunderLevel(1));
        double total = ThermalModel.transmittance(distance, visibility);
        double beam = Math.exp(-Sight.KOSCHMIEDER * distance / visibility);
        int sky = level.getBrightness(LightLayer.SKY, BlockPos.containing(eye));
        // Sample the projected disc rather than the buried centre of a surface event.
        double visible = 0;
        for (int i = 0; i < 5; i++) {
            var target = source.add(0, (i - 2) * 7.2, 0);
            var hit = level.clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, camera));
            if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(target) < 0.25) visible += 0.2;
        }
        double through = FlashLight.transmission(visible, sky, total, beam);
        double radius = FireballModel.maxRadius(kt, !burst.airBurst());
        double peak = PEAK * FlashLight.dilution(radius, distance) * through;
        double fluence = ThermalModel.fluenceCalPerCm2(distance, kt, !burst.airBurst(), visibility);
        var sample = new FlashLight.Eye(0, peak, fluence * through / Math.max(total, 1e-30), through, visible >= 0.5);
        double ambient = Math.clamp(Air.sun(level) * 1.1 - 0.05, 0.12, 1);
        double gain = NukeExposure.overexposure(sample.peak(Sight.exposure(ambient, 0)), after);
        return (int) (255 * sample.strength() * (1 - 1 / gain));
    }

    private FlashView() {}
}
