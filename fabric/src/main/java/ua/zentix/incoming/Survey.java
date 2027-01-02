package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.levelgen.Heightmap;

/** One asynchronous surface lookup per player. A survey never commits an order. */
public record Survey(BlockPos column) implements CustomPacketPayload {
    public static final Type<Survey> ASK = new Type<>(Incoming.id("survey"));
    public static final StreamCodec<ByteBuf, Survey> CODEC = BlockPos.STREAM_CODEC.map(Survey::new, Survey::column);
    @Override public Type<Survey> type() { return ASK; }

    public record Surface(BlockPos point) implements CustomPacketPayload {
        public static final Type<Surface> TYPE = new Type<>(Incoming.id("surface"));
        static final StreamCodec<ByteBuf, Surface> CODEC = BlockPos.STREAM_CODEC.map(Surface::new, Surface::point);
        @Override public Type<Surface> type() { return TYPE; }
    }

    private record Request(ServerLevel world, BlockPos column, long start) {}

    static boolean within(ServerPlayer player, BlockPos at) {
        double x = at.getX() + 0.5 - player.getX(), z = at.getZ() + 0.5 - player.getZ();
        return x * x + z * z <= VirtualFlights.RANGE * VirtualFlights.RANGE
                && player.level().getWorldBorder().isWithinBounds(at);
    }

    private static boolean eligible(ServerPlayer player, BlockPos at) {
        return player.isAlive() && !player.isSpectator() && player.getMainHandItem().getItem() == Content.DESIGNATOR
                && player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER) && within(player, at);
    }

    static void initialize() {
        var waiting = new HashMap<ServerPlayer, Request>();
        PayloadTypeRegistry.serverboundPlay().register(ASK, CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Surface.TYPE, Surface.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ASK, (packet, ctx) -> {
            var player = ctx.player();
            var w = player.level();
            if (waiting.containsKey(player) || !eligible(player, packet.column)) return;
            waiting.put(player, new Request(w, packet.column, w.getGameTime()));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((h,s) -> waiting.remove(h.player));
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> waiting.clear());
        ServerTickEvents.END_SERVER_TICK.register(s -> waiting.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            var q = entry.getValue();
            var w = q.world;
            long age = w.getGameTime() - q.start;
            if (w != p.level() || !eligible(p, q.column) || age > 300) return true;
            if (age < 10 || age % 5 != 0) return false;
            int x = q.column.getX(), z = q.column.getZ();
            if (!VirtualFlights.get(w).prepare(w, q.column) || !w.isPositionEntityTicking(q.column)) return false;
            var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) return false;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            var at = new BlockPos(x, y, z);
            if (!chunk.getBlockState(at).isAir() && p.mayInteract(w, at)) ServerPlayNetworking.send(p, new Surface(at));
            return true;
        }));
    }
}
