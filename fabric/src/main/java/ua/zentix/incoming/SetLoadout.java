package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.strike.Loadout;

/** Protocol 59. Only the settings of a held designator may change. */
public record SetLoadout(InteractionHand hand, Loadout loadout) implements CustomPacketPayload {
    public static final Type<SetLoadout> TYPE = new Type<>(Incoming.id("set_loadout"));
    private static final StreamCodec<ByteBuf, InteractionHand> HAND = ByteBufCodecs.BOOL.map(
            off -> off ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND,
            hand -> hand == InteractionHand.OFF_HAND);
    public static final StreamCodec<ByteBuf, SetLoadout> CODEC = StreamCodec.composite(
            HAND, SetLoadout::hand, Loadout.STREAM_CODEC, SetLoadout::loadout, SetLoadout::new);

    @Override
    public Type<SetLoadout> type() {
        return TYPE;
    }
}
