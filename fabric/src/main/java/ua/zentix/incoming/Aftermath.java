package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.Blocks;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.util.Wind;
import ua.zentix.incoming.nuclear.model.FalloutModel;
import net.minecraft.network.chat.Component;

/** Scaled local effects. Advance the saved scan even over inactive chunks. */
final class Aftermath {
    private Aftermath() {}

    static int tick(ServerLevel w, Strike burst, int age, int cursor, boolean air) {
        if (!w.getGameRules().get(WorldRules.NUCLEAR) || burst.yieldKt() < 1) {
            burst.discard();
            return cursor;
        }
        var center = burst.blockPosition();
        int radius = Math.clamp((int) CraterModel.radius(burst.yieldKt(), CraterModel.Soil.DRY) / 4, 6, 24);
        if (age == 1 && FireGrad.loaded(w, burst.position(), burst.position(), 16)) {
            Device.blackout(w, burst.position(), 64);
            w.explode(burst, burst.getX(), burst.getY(), burst.getZ(), 7, Strike.fires(w), Strike.damageMode(w));
        }
        // The pressure front travels in shells. Query nearby living entities only while it is moving.
        if (age <= 12) {
            double front = radius * 2.5 * age / 12;
            for (var e : w.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, burst.getBoundingBox().inflate(front))) {
                var delta = e.position().subtract(burst.position());
                double range = delta.length();
                if (e.isSpectator() || e.isInvulnerable() || range > front || range <= front - radius * 2.5 / 12) continue;
                e.push(delta.normalize().add(0, 0.3, 0).scale(1.6 * (1 - range / (radius * 2.5))));
                if (e instanceof net.minecraft.server.level.ServerPlayer player) {
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(e));
                }
            }
        }
        var wind = Wind.at(w.getGameTime() - age);
        var fallout = new FalloutModel(burst.yieldKt(), 0, wind.direction(), wind.speed());
        for (var player : w.players()) {
            double distance = player.distanceTo(burst);
            if (distance >= 500) continue;
            int arrival = 1 + (int) (distance / 17);
            if (age == arrival) {
                Strike.notifyAt(player, distance < 96 ? ModSounds.NUKE_CRACK : ModSounds.NUKE_CRACK_FAR,
                        SoundSource.HOSTILE, 1, 1);
            }
            if (air || age % 20 != 0 || distance > radius * 8 || player.isSpectator()) continue;
            double rate = fallout.doseRate((player.getX() - burst.getX()) * 10,
                    (player.getZ() - burst.getZ()) * 10, age / 1000.0);
            if (!w.canSeeSky(player.blockPosition())) rate *= 0.02;
            if (player.isHolding(Content.GEIGER_COUNTER)) {
                player.sendOverlayMessage(Component.translatable("incoming.geiger.rate",
                        String.format(java.util.Locale.ROOT, "%.1f R/h", rate)));
                if (rate >= 1) Strike.notifyAt(player, ModSounds.GEIGER_CLICK, SoundSource.PLAYERS, 0.7f,
                        (float) Math.clamp(0.65 + 0.2 * Math.log10(rate), 0.65, 1.8));
            }
            if (!player.isCreative() && rate > 1000) player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100));
        }
        if (air || !w.getGameRules().get(WorldRules.DESTRUCTION)) return cursor;
        int width = 2 * radius + 1;
        int depth = radius / 2;
        int end = Math.min(cursor + 128, width * width * (depth + 3));
        var glass = BuiltInRegistries.BLOCK.getValue(Incoming.id("trinitite"));
        for (; cursor < end; cursor++) {
            int x = cursor % width - radius, z = cursor / width % width - radius;
            int y = 2 - cursor / (width * width);
            double r = Math.hypot(x, z);
            if (r >= radius) continue;
            int floor = -(int) Math.ceil(CraterModel.bowl(r, radius, depth));
            if (y < floor) continue;
            BlockPos pos = center.offset(x, y, z);
            if (w.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                    || !w.getWorldBorder().isWithinBounds(pos)) continue;
            var block = w.getBlockState(pos);
            if (block.isAir() || block.hasBlockEntity() || !block.getFluidState().isEmpty()) continue;
            float hardness = block.getDestroySpeed(w, pos);
            if (hardness < 0 || hardness >= 50) continue;
            w.setBlockAndUpdate(pos, (y == floor ? glass : Blocks.AIR).defaultBlockState());
        }
        return cursor;
    }
}
