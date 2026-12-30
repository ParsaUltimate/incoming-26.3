package ua.zentix.incoming;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.registry.ModSounds;

/** Immediate pulse and sound. Deferred block and radiation work belongs to NuclearHistory. */
final class Aftermath {
    private Aftermath() {}

    static void tick(ServerLevel w, Strike burst, int age, boolean air) {
        if (!w.getGameRules().get(WorldRules.NUCLEAR) || burst.yieldKt() < 1) {
            burst.discard();
            return;
        }
        var center = burst.blockPosition();
        int radius = (int) Math.ceil(CraterModel.radius(burst.yieldKt(), CraterModel.Soil.DRY));
        if (age == 1) NuclearHistory.get(w).record(w, center, burst.yieldKt(), air);
        if (age == 1) NuclearHistory.get(w).exposure.pulse(w, burst, air);
        if (age == 1 && FireGrad.loaded(w, burst.position(), burst.position(), 16)) {
            if (w.getGameRules().get(WorldRules.DESTRUCTION)) GridNetwork.nuclear(w, burst, air);
            w.explode(burst, burst.getX(), burst.getY(), burst.getZ(), 7, Strike.fires(w), Strike.damageMode(w));
        }
        // The pressure front travels in shells. Query nearby living entities only while it is moving.
        int duration = Math.max(12, (int) Math.ceil(radius * 2.5 / 17));
        if (age <= duration) {
            double front = radius * 2.5 * age / duration;
            for (var e : w.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, burst.getBoundingBox().inflate(front))) {
                var delta = e.position().subtract(burst.position());
                double range = delta.length();
                if (e.isSpectator() || e.isInvulnerable() || range > front || range <= front - radius * 2.5 / duration) continue;
                boolean clear = FireGrad.loaded(w, burst.position(), e.getEyePosition(), 1)
                        && w.clip(new net.minecraft.world.level.ClipContext(burst.position(), e.getEyePosition(),
                        net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, burst)).getType() == net.minecraft.world.phys.HitResult.Type.MISS;
                double pressure = ua.zentix.incoming.nuclear.model.HobBlast.psi(Math.max(1, delta.horizontalDistance()),
                        air ? 24 : 0, burst.yieldKt());
                float damage = (float) (Math.min(30, Math.sqrt(pressure)) * (clear ? 1 : 0.1));
                e.hurtServer(w, w.damageSources().explosion(burst, burst), damage);
                if (!clear) continue;
                if (Strike.fires(w) && !e.hasEffect(Illness.BURNS)) e.igniteForSeconds(4);
                e.push(delta.normalize().add(0, 0.3, 0).scale(1.6 * (1 - range / (radius * 2.5))));
                if (e instanceof net.minecraft.server.level.ServerPlayer player) {
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(e));
                }
            }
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
