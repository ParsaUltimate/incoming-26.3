package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;

public record ClearLinks(InteractionHand hand) implements CustomPacketPayload {
    public static final Type<ClearLinks> TYPE = new Type<>(Incoming.id("clear_links"));
    public static final StreamCodec<ByteBuf, ClearLinks> CODEC = ByteBufCodecs.BOOL.map(
            off -> new ClearLinks(off ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND),
            packet -> packet.hand == InteractionHand.OFF_HAND);
    @Override public Type<ClearLinks> type() { return TYPE; }
}
