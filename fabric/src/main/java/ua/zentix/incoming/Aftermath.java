package ua.zentix.incoming;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import ua.zentix.incoming.registry.ModSounds;

/** Immediate pulse and sound. Deferred block and radiation work belongs to NuclearHistory. */
final class Aftermath {
    private Aftermath() {}

    static void tick(ServerLevel w, Strike burst, int age, boolean air) {
        if (!w.getGameRules().get(WorldRules.NUCLEAR) || burst.yieldKt() < 1) {
            burst.discard();
            return;
        }
        if (age == 1) {
            var history = NuclearHistory.get(w);
            var event = history.record(w, burst.blockPosition(), burst.yieldKt(), air);
            event.front = NuclearFront.start(w, event, burst);
            history.exposure.pulse(w, burst, air);
            if (w.getGameRules().get(WorldRules.DESTRUCTION)) GridNetwork.nuclear(w, burst, air);
        }
        for (var player : w.players()) {
            double distance = player.distanceTo(burst);
            if (distance < 500 && age == 1 + (int) (distance / 17)) {
                Strike.notifyAt(player, distance < 96 ? ModSounds.NUKE_CRACK : ModSounds.NUKE_CRACK_FAR,
                        SoundSource.HOSTILE, 1, 1);
            }
        }
    }
}
