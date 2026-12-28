package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.WeaponType;

/** The screen supplies a column. Only the server chooses its current surface. */
public record MapShot(WeaponType weapon, BlockPos column) implements CustomPacketPayload {
    public static final Type<MapShot> TYPE = new Type<>(Incoming.id("map_shot"));
    public static final StreamCodec<ByteBuf, MapShot> CODEC = StreamCodec.composite(
            WeaponType.STREAM_CODEC, MapShot::weapon, BlockPos.STREAM_CODEC, MapShot::column, MapShot::new);
    @Override public Type<MapShot> type() { return TYPE; }

    Vec3 target(ServerPlayer p) {
        var w = p.level();
        int x = column.getX(), z = column.getZ();
        double dx = x + 0.5 - p.getX(), dz = z + 0.5 - p.getZ();
        if (dx * dx + dz * dz > 400 * 400 || !w.getWorldBorder().isWithinBounds(column)) return null;
        var chunk = w.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return null;
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        var pos = new BlockPos(x, y, z);
        if (!w.isPositionEntityTicking(pos) || chunk.getBlockState(pos).isAir() || !p.mayInteract(w, pos)) return null;
        Vec3 at = Vec3.atCenterOf(pos).add(0, 0.5, 0);
        return at.distanceToSqr(p.getEyePosition()) <= 400 * 400 ? at : null;
    }
}
