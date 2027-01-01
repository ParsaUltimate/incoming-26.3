package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import ua.zentix.incoming.entity.Launcher;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;

import java.util.ArrayList;

/** A click only. The server resolves the active hand, loadout, line of sight and ammunition. */
public record FireGrad() implements CustomPacketPayload {
    public static final Type<FireGrad> TYPE = new Type<>(Incoming.id("fire_grad"));
    public static final StreamCodec<ByteBuf, FireGrad> CODEC = StreamCodec.unit(new FireGrad());
    public static final int PACK = 40;
    @Override public Type<FireGrad> type() { return TYPE; }

    static boolean loaded(ServerLevel level, Vec3 a, Vec3 b, int pad) {
        BlockPos low = BlockPos.containing(Math.min(a.x, b.x) - pad, 0, Math.min(a.z, b.z) - pad);
        BlockPos high = BlockPos.containing(Math.max(a.x, b.x) + pad, 0, Math.max(a.z, b.z) + pad);
        for (int x = low.getX() >> 4; x <= high.getX() >> 4; x++) {
            for (int z = low.getZ() >> 4; z <= high.getZ() >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    record Sight(Vec3 point, java.util.UUID subject) {}

    static Vec3 target(ServerPlayer player) {
        var sight = sight(player);
        return sight == null ? null : sight.point();
    }

    static Sight sight(ServerPlayer player) {
        return sight(player.level(), player, player.getViewVector(1), 400);
    }

    static Sight sight(ServerLevel world, net.minecraft.world.entity.Entity source, Vec3 look, int range) {
        Vec3 eye = source.getEyePosition();
        Vec3 end = eye;
        for (int distance = 4; distance <= range; distance += 4) {
            Vec3 next = eye.add(look.scale(distance));
            if (!loaded(world, end, next, 1)) break;
            end = next;
        }
        var wall = world.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, source));
        Vec3 point = wall.getLocation();
        var hit = ProjectileUtil.getEntityHitResult(source, eye, point,
                source.getBoundingBox().expandTowards(point.subtract(eye)).inflate(1),
                e -> e.isPickable() && !e.isSpectator() && !(e instanceof Strike) && !(e instanceof GradRocket), eye.distanceToSqr(point));
        if (hit != null) return new Sight(hit.getLocation(), hit.getEntity().getUUID());
        return wall.getType() == HitResult.Type.BLOCK ? new Sight(point, null) : null;
    }

    static void fire(ServerPlayer player, ItemStack held, Loadout choice, Vec3 point) {
        var level = player.level();
        var inventory = player.getInventory();
        int count = choice.count();
        int available = available(inventory);
        if (!player.isCreative() && available < count) {
            player.sendOverlayMessage(Component.translatable("incoming.munitions.short.rounds",
                    Content.GRAD_ROCKETS.getDefaultInstance().getHoverName(), count, available, PACK));
            return;
        }
        Vec3 origin = player.getEyePosition().add(0, 2, 0);
        int delay = launch(level, player, origin, point, choice, LaunchOrders.mobile(player, choice.weapon(), point), !player.isCreative());
        if (delay == 0) {
            player.sendOverlayMessage(Component.translatable("incoming.launch_failed"));
            return;
        }
        if (!player.isCreative()) pay(inventory, count);
        player.getCooldowns().addCooldown(held, delay);
        player.sendOverlayMessage(Component.translatable("incoming.salvo.started.rocket", count, choice.spread()));
    }

    static int launch(ServerLevel level, ServerPlayer player, Vec3 origin, Vec3 point, Loadout choice) {
        return launch(level, player, origin, point, choice, null);
    }

    static int launch(ServerLevel level, ServerPlayer player, Vec3 origin, Vec3 point, Loadout choice, Launcher rack) {
        return launch(level, player, origin, point, choice, rack, false);
    }

    private static int launch(ServerLevel level, ServerPlayer player, Vec3 origin, Vec3 point, Loadout choice,
                              Launcher rack, boolean paid) {
        int count = choice.count();
        if (VirtualFlights.get(level).size() + count > VirtualFlights.LIMIT
                || origin.distanceToSqr(point) > 2048 * 2048) return 0;
        var rounds = new ArrayList<GradRocket>();
        int delay = 13;
        for (int i = 0; i < count; i++) {
            int radius = choice.spread(), dx = 0, dz = 0;
            for (int j = 0; radius > 0 && j < 9; j++) {
                dx = level.getRandom().nextIntBetweenInclusive(-radius, radius);
                dz = level.getRandom().nextIntBetweenInclusive(-radius, radius);
                if (dx * dx + dz * dz <= radius * radius) break;
                dx = dz = 0;
            }
            Vec3 aim = point.add(dx, 0, dz);
            if (origin.distanceToSqr(aim) > 2304 * 2304
                    || !level.getWorldBorder().isWithinBounds(BlockPos.containing(aim))
                    || player != null && !player.mayInteract(level, BlockPos.containing(aim))) {
                return 0;
            }
            Vec3 rail = origin;
            if (rack != null) {
                var cell = rack.reserve(level.getGameTime(), delay, rack.rack().busyTicks());
                rail = rack.railPoint(cell[0]);
                delay = cell[1];
                if (!FireGrad.loaded(level, rail, rail, 1) || !level.getWorldBorder().isWithinBounds(BlockPos.containing(rail))) return 0;
            }
            var rocket = GradRocket.queued(level, rail, aim, delay);
            if (paid && i > 0) rocket.markPaid();
            rounds.add(rocket);
            delay += level.getRandom().nextIntBetweenInclusive(8, 12);
        }
        for (var round : rounds) {
            if (player != null) round.setOperator(player);
            if (!level.addFreshEntity(round)) {
                rounds.forEach(GradRocket::discard);
                return 0;
            }
        }
        if (level.getGameRules().get(WorldRules.WARNINGS)) Strike.warn(level, point, choice);
        return delay;
    }

    public static int rounds(ItemStack stack) {
        return Math.clamp(stack.getOrDefault(Content.ROUNDS, PACK), 1, PACK);
    }

    static int available(Inventory inventory) {
        int sum = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var s = inventory.getItem(i);
            if (s.getItem() == Content.GRAD_ROCKETS) sum += rounds(s) * s.getCount();
        }
        return sum;
    }

    private static void pay(Inventory inventory, int count) {
        for (int i = 0; count > 0 && i < inventory.getContainerSize(); i++) {
            var s = inventory.getItem(i);
            if (s.getItem() != Content.GRAD_ROCKETS) continue;
            int size = rounds(s);
            int packs = Math.min(s.getCount(), (count + size - 1) / size);
            int left = packs * size - count;
            var remainder = s.copyWithCount(1);
            inventory.removeItem(i, packs);
            count -= packs * size;
            if (left > 0) {
                remainder.set(Content.ROUNDS, left);
                inventory.placeItemBackInInventory(remainder, Prediction.SERVER_ONLY);
            }
        }
    }
}
