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
            w.explode(burst, burst.getX(), burst.getY(), burst.getZ(), 7, Strike.damageMode(w));
        }
        for (var player : w.players()) {
            double distance = player.distanceTo(burst);
            if (distance >= 500) continue;
            int arrival = 1 + (int) (distance / 17);
            if (age == arrival) {
                Strike.notifyAt(player, distance < 96 ? ModSounds.NUKE_CRACK : ModSounds.NUKE_CRACK_FAR,
                        SoundSource.HOSTILE, 1, 1);
            }
            if (air || age % 20 != 0 || distance > radius * 4 || player.isSpectator()) continue;
            if (player.isHolding(Content.GEIGER_COUNTER)) {
                Strike.notifyAt(player, ModSounds.GEIGER_CLICK, SoundSource.PLAYERS, 0.7f,
                        (float) (1.7 - distance / (radius * 4)));
            }
            if (!player.isCreative() && distance < radius * 2 && w.canSeeSky(player.blockPosition())) {
                player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100));
            }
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
