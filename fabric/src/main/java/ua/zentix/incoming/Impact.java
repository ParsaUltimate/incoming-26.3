package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** One cue per impact. Rendering, debris and the sound arrival clock run on each client. */
public record Impact(Vec3 point, float power) implements CustomPacketPayload {
    public static final Type<Impact> TYPE = new Type<>(Incoming.id("impact"));
    public static final StreamCodec<ByteBuf, Impact> CODEC = StreamCodec.composite(
            Vec3.STREAM_CODEC, Impact::point, ByteBufCodecs.FLOAT, Impact::power, Impact::new);
    @Override public Type<Impact> type() { return TYPE; }

    static void send(ServerLevel level, Vec3 point, float power) {
        var packet = new Impact(point, power);
        for (var player : PlayerLookup.around(level, point, 400)) {
            if (ServerPlayNetworking.canSend(player, TYPE)) ServerPlayNetworking.send(player, packet);
        }
    }
}
