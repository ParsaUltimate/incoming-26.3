package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;

/** A confirmation sends no target, player ID, yield or permission data. */
public record SecondKey() implements CustomPacketPayload {
    public static final Type<SecondKey> TYPE = new Type<>(Incoming.id("second_key"));
    public static final StreamCodec<ByteBuf, SecondKey> CODEC = StreamCodec.unit(new SecondKey());
    public static final String KEY = "key.incoming.second_key";
    @Override public Type<SecondKey> type() { return TYPE; }

    private record Pending(ServerLevel world, Vec3 point, Loadout order, InteractionHand hand, long expires) {}

    static final class Queue {
        private final Map<ServerPlayer, Pending> waiting = new LinkedHashMap<>();

        void initialize() {
            PayloadTypeRegistry.serverboundPlay().register(TYPE, CODEC);
            ServerPlayNetworking.registerGlobalReceiver(TYPE, (packet, ctx) -> confirm(ctx.player()));
            ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> cancel(handler.player));
            ServerLifecycleEvents.SERVER_STOPPED.register(server -> waiting.clear());
            ServerTickEvents.END_SERVER_TICK.register(server -> expire());
        }

        void cancel(ServerPlayer owner) { waiting.remove(owner); }
        void clear() { waiting.clear(); }

        private static boolean valid(ServerPlayer owner, Pending request) {
            var world = request.world;
            if (owner.level() != world || owner.isRemoved() || !owner.isAlive() || owner.isSpectator()
                    || world.getGameTime() >= request.expires) return false;
            var rules = world.getGameRules();
            var held = owner.getItemInHand(request.hand);
            return rules.get(WorldRules.NUCLEAR) && rules.get(WorldRules.EVERYONE) && !rules.get(WorldRules.OPS_ONLY)
                    && held.getItem() == Content.DESIGNATOR && !held.has(Content.LAUNCHERS)
                    && request.order.equals(WorldRules.read(rules).clamp(held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT)))
                    && request.point.distanceToSqr(owner.getEyePosition()) <= VirtualFlights.RANGE * VirtualFlights.RANGE;
        }

        private void expire() {
            waiting.entrySet().removeIf(entry -> {
                var owner = entry.getKey();
                if (valid(owner, entry.getValue())) return false;
                owner.sendSystemMessage(Component.translatable("incoming.nuke.key.cancelled"));
                return true;
            });
        }

        private static boolean near(ServerPlayer owner, ServerPlayer by) {
            int radius = owner.level().getGameRules().get(WorldRules.KEY_DISTANCE);
            return !by.getUUID().equals(owner.getUUID()) && by.level() == owner.level()
                    && by.isAlive() && !by.isRemoved() && !by.isSpectator() && by.distanceToSqr(owner) <= radius * radius;
        }

        private static Component what(Loadout order) {
            return Component.translatable("incoming.nuke.key.what", order.weapon().displayName(), order.nuke().yieldKt());
        }

        void offer(ServerPlayer owner, Vec3 point, Loadout order, InteractionHand hand, Collection<ServerPlayer> online) {
            var w = owner.level();
            int seconds = w.getGameRules().get(WorldRules.KEY_WINDOW);
            var request = new Pending(w, point, order, hand, w.getGameTime() + seconds * 20L);
            if (!order.nuclear() || !valid(owner, request)) return;
            if (online.stream().noneMatch(p -> !p.getUUID().equals(owner.getUUID()))) {
                Orders.execute(owner, owner.getItemInHand(hand), order, point, true);
                return;
            }
            waiting.put(owner, request);
            owner.sendSystemMessage(Component.translatable("incoming.nuke.key.wait", what(order),
                    w.getGameRules().get(WorldRules.KEY_DISTANCE), Component.keybind(KEY), seconds));
            var pos = BlockPos.containing(point);
            for (var by : online) if (near(owner, by)) {
                by.sendSystemMessage(Component.translatable("incoming.nuke.key.prompt", owner.getDisplayName(),
                        what(order), pos.getX(), pos.getZ(), Component.keybind(KEY), seconds));
            }
        }

        boolean confirm(ServerPlayer by) {
            expire();
            var it = waiting.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                var owner = entry.getKey();
                var pending = entry.getValue();
                if (!near(owner, by)) continue;
                it.remove();
                if (!owner.mayInteract(pending.world, BlockPos.containing(pending.point))) return false;
                if (!Orders.execute(owner, owner.getItemInHand(pending.hand), pending.order, pending.point, true)) return false;
                var message = Component.translatable("incoming.nuke.key.confirmed", by.getDisplayName(), what(pending.order));
                owner.sendSystemMessage(message);
                by.sendSystemMessage(message);
                return true;
            }
            by.sendOverlayMessage(Component.translatable("incoming.nuke.key.none", by.level().getGameRules().get(WorldRules.KEY_DISTANCE)));
            return false;
        }
    }
}
