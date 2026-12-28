package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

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

    static Vec3 target(ServerPlayer player) {
        var world = player.level();
        Vec3 eye = player.getEyePosition(), look = player.getViewVector(1);
        Vec3 end = eye;
        for (int distance = 4; distance <= 400; distance += 4) {
            Vec3 next = eye.add(look.scale(distance));
            if (!loaded(world, end, next, 1)) break;
            end = next;
        }
        var wall = world.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        Vec3 point = wall.getLocation();
        var hit = ProjectileUtil.getEntityHitResult(player, eye, point,
                player.getBoundingBox().expandTowards(point.subtract(eye)).inflate(1),
                e -> e.isPickable() && !e.isSpectator(), eye.distanceToSqr(point));
        if (hit != null) return hit.getLocation();
        return wall.getType() == HitResult.Type.BLOCK ? point : null;
    }

    static void request(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || !player.isUsingItem()) return;
        var held = player.getItemInHand(player.getUsedItemHand());
        if (held.getItem() != Content.DESIGNATOR || held != player.getUseItem()
                || player.getCooldowns().isOnCooldown(held)) return;
        var level = player.level();
        var rules = level.getGameRules();
        var choice = WorldRules.read(rules).clamp(held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT));
        if (choice.weapon() != WeaponType.ROCKET) return;
        player.getCooldowns().addCooldown(held, 10);
        if (!rules.get(WorldRules.EVERYONE) && !player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            player.sendOverlayMessage(Component.translatable("incoming.no_permission"));
            return;
        }
        Vec3 point = target(player);
        if (point == null || !player.mayInteract(level, BlockPos.containing(point))) {
            player.sendOverlayMessage(Component.translatable("incoming.target_not_found.aim"));
            return;
        }
        if (DeviceBlock.assign(player, held, choice, point)) return;
        var inventory = player.getInventory();
        int count = choice.count();
        int available = available(inventory);
        if (!player.isCreative() && available < count) {
            player.sendOverlayMessage(Component.translatable("incoming.munitions.short.rounds",
                    Content.GRAD_ROCKETS.getDefaultInstance().getHoverName(), count, available, PACK));
            return;
        }
        Vec3 origin = player.getEyePosition().add(0, 2, 0);
        int delay = launch(level, player, origin, point, choice);
        if (delay == 0) {
            player.sendOverlayMessage(Component.translatable("incoming.launch_failed"));
            return;
        }
        if (!player.isCreative()) pay(inventory, count);
        player.getCooldowns().addCooldown(held, delay);
        player.sendOverlayMessage(Component.translatable("incoming.salvo.started.rocket", count, choice.spread()));
    }

    static int launch(ServerLevel level, ServerPlayer player, Vec3 origin, Vec3 point, Loadout choice) {
        int count = choice.count();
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
            if (!loaded(level, origin, aim, 12) || !level.isPositionEntityTicking(BlockPos.containing(aim))
                    || !level.getWorldBorder().isWithinBounds(BlockPos.containing(aim))
                    || player != null && !player.mayInteract(level, BlockPos.containing(aim))) {
                return 0;
            }
            rounds.add(GradRocket.queued(level, origin, aim, delay));
            delay += level.getRandom().nextIntBetweenInclusive(8, 12);
        }
        for (var round : rounds) {
            if (player != null) round.setOperatorId(player.getId());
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
