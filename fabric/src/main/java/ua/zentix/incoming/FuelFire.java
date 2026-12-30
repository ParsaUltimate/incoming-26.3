package ua.zentix.incoming;

import java.util.List;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record FuelFire(int id, List<BlockPos> cells, long smothered, int weapon, long blastTick) implements CustomPacketPayload {
    public static final Type<FuelFire> TYPE = new Type<>(Incoming.id("fuel_fire"));
    /** Maximum packet cells: {@link #smothered} fits one long (missile: 9). */
    public static final int MAX_CELLS = 64;
    public static final StreamCodec<ByteBuf, FuelFire> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, FuelFire::id, BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CELLS)), FuelFire::cells,
            ByteBufCodecs.VAR_LONG, FuelFire::smothered, ByteBufCodecs.VAR_INT, FuelFire::weapon, ByteBufCodecs.VAR_LONG,
            FuelFire::blastTick, FuelFire::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
