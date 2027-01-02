package ua.zentix.incoming.client.fx;

import java.util.HashMap;
import ua.zentix.incoming.client.SmokeVolume;
import ua.zentix.incoming.client.fx.smoke.History;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.FuelFire;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.strike.WeaponType;
import ua.zentix.incoming.util.Wind;

/** The world clock, not packet receipt time, controls the remaining burn. */
public final class FuelEffects {
    private final Map<Integer, Burn> active = new HashMap<>();

    public void initialize() {
        var smoke = new SmokeVolume();
        smoke.initialize(target -> {
            for (var source : active.values()) {
                if (source.level != Minecraft.getInstance().level) continue;
                var p = source.burn;
                target.append(p.centre(), p.law(), source.start, source.history);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(FuelFire.TYPE, (packet, context) -> {
            var level = context.client().level;
            if (level == null || packet.cells().isEmpty()) return;
            var law = WeaponType.byId(packet.weapon()).spec().pool(packet.cells().size());
            if (law.seconds() <= 0) return;
            var old = active.get(packet.id());
            if (old != null && old.level == level && old.start == packet.blastTick()) {
                old.burn.update(packet.cells(), packet.smothered());
                return;
            }
            var burn = new FuelBurn(packet.id(), law, packet.cells().size(), packet.cells(), packet.smothered());
            if (burn.live().isEmpty()) return;
            active.put(packet.id(), new Burn(level, packet.blastTick(), burn));
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> active.values().removeIf(b -> !b.advance(mc)));
    }

    private static final class Burn {
        final ClientLevel level;
        final long start;
        final FuelBurn burn;
        final History history = new History(1024);
        Crackle sound;
        double lastFire;

        Burn(ClientLevel level, long start, FuelBurn burn) {
            this.level = level;
            this.start = start;
            this.burn = burn;
            // Late joiners still see the plume emitted before the first packet.
            history.record(0, 1);
            lastFire = Math.max(0, (level.getGameTime() - start) / 20.0);
        }

        boolean advance(Minecraft mc) {
            var camera = mc.getCameraEntity();
            double t = (level.getGameTime() - start) / 20.0;
            if (level != mc.level || camera == null) {
                if (sound != null) sound.finish();
                return false;
            }
            if (t < 0) return true;
            double share = burn.share(t);
            history.record(t, share);
            if (share <= 0) {
                if (sound != null) sound.finish();
                return SmokeVolume.enabled() && t - lastFire < SmokeVolume.TAIL_SECONDS;
            }
            lastFire = t;
            double distance = burn.centre().distanceTo(camera.position());
            if (sound == null && t >= distance / 340 && distance < 128) {
                sound = new Crackle(this);
                mc.getSoundManager().play(sound);
            }
            if (distance > 192) return true;
            var wind = Wind.at(level.getGameTime());
            for (var cell : burn.live()) {
                if (level.getRandom().nextDouble() > share * 0.35) continue;
                double x = cell.getX() + level.getRandom().nextDouble();
                double z = cell.getZ() + level.getRandom().nextDouble();
                double up = Math.min(0.4, 0.03 * burn.law.flame());
                level.addParticle(Content.FIRE, x, cell.getY() + 0.45, z, 0, up, 0);
                if (!SmokeVolume.enabled()) level.addParticle(Content.SMOKE, x, cell.getY() + 1, z, wind.x() * 0.05, up, wind.z() * 0.05);
            }
            return true;
        }
    }

    private static final class Crackle extends AbstractTickableSoundInstance {
        final Burn pool;

        Crackle(Burn pool) {
            super(ModSounds.BLAST_FIRE, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            this.pool = pool;
            looping = true;
            attenuation = SoundInstance.Attenuation.NONE;
            tick();
        }

        void finish() { stop(); }

        @Override public void tick() {
            var listener = Minecraft.getInstance().getCameraEntity();
            if (listener == null || listener.level() != pool.level) { stop(); return; }
            var p = pool.burn.centre();
            x = p.x;
            y = p.y;
            z = p.z;
            double d = listener.position().distanceTo(p);
            double share = pool.burn.share((pool.level.getGameTime() - pool.start) / 20.0);
            volume = (float) (Math.sqrt(share) * 0.6 / (1 + d * d / 225));
        }
    }
}
