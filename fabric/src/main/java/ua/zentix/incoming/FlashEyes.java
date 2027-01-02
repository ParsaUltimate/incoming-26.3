package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.model.EyeInjury;
import ua.zentix.incoming.nuclear.model.FireballModel;
import ua.zentix.incoming.nuclear.radiation.RetinaScars;

/** Player eyes, independent of camera tracking. Scars survive logout and dimension changes but not death. */
public final class FlashEyes {
    private FlashEyes() {}

    private static final class Data {
        static final AttachmentType<RetinaScars> RETINA = AttachmentRegistry.create(Incoming.id("retina"),
                b -> b.persistent(RetinaScars.CODEC).syncWith(RetinaScars.STREAM_CODEC, AttachmentSyncPredicate.targetOnly()));
        static void initialize() {}
    }

    public record Dazzle(int yieldKt, float dark, float fluence, RetinaScars.Scar spot) implements CustomPacketPayload {
        public static final Type<Dazzle> TYPE = new Type<>(Incoming.id("dazzle"));
        static final StreamCodec<ByteBuf, Dazzle> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Dazzle::yieldKt, ByteBufCodecs.FLOAT, Dazzle::dark,
                ByteBufCodecs.FLOAT, Dazzle::fluence, RetinaScars.Scar.STREAM_CODEC, Dazzle::spot, Dazzle::new);
        @Override public Type<Dazzle> type() { return TYPE; }
    }

    static void initialize() {
        Data.initialize();
        PayloadTypeRegistry.clientboundPlay().register(Dazzle.TYPE, Dazzle.CODEC);
    }

    public static RetinaScars scars(Player player) {
        return ((AttachmentTarget)player).getAttachedOrElse(Data.RETINA, RetinaScars.NONE);
    }

    /** Tangent coordinates relative to the eye at the time of the flash, without camera roll. */
    static RetinaScars.Scar project(Vec3 to, Vec3 forward, double yaw, double radius) {
        double depth = to.dot(forward);
        if (depth < 1e-3 || depth < 0.5 * to.length()) return null;
        double angle = Math.toRadians(yaw);
        Vec3 right = new Vec3(-Math.cos(angle), 0, -Math.sin(angle)), up = right.cross(forward);
        return new RetinaScars.Scar((float)(to.dot(right) / depth), (float)(to.dot(up) / depth), (float)(radius / depth));
    }

    static void flash(ServerPlayer p, ExposureWork.Pulse pulse, Player owner, double heat) {
        if (p.isSleeping() || p.isCreative() || p.isSpectator() || owner != null && !p.canHarmPlayer(owner)) return;
        var eye = p.getEyePosition();
        double dark = EyeInjury.darkness(p.level().getMaxLocalRawBrightness(BlockPos.containing(eye)));
        Vec3 to = pulse.at().subtract(eye);
        double radius = FireballModel.maxRadius(pulse.kt(), !pulse.air());
        var scar = project(to, p.getViewVector(1), p.getViewYRot(1), radius);
        if (scar != null && to.length() <= EyeInjury.retinaRange(pulse.kt(), dark, pulse.visibility()))
            ((AttachmentTarget)p).setAttached(Data.RETINA, scars(p).with(scar));
        if (p instanceof FakePlayer || !ServerPlayNetworking.canSend(p, Dazzle.TYPE)) return;
        if (heat < 0.05 && EyeInjury.dazzleSeconds(heat, pulse.kt(), dark) <= 0) return;
        var spot = scar == null || heat < 0.05 ? new RetinaScars.Scar(0, 0, 0)
                : new RetinaScars.Scar(scar.x(), scar.y(), (float)(scar.r() * 2.2 * Math.max(radius, 30) / radius));
        ServerPlayNetworking.send(p, new Dazzle(pulse.kt(), (float)dark, (float)heat, spot));
    }
}
