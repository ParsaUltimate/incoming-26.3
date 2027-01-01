package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Ephemeral per-operator view. The packet never supplies the target, position or a hit result. */
public record CameraLink(int id, float yaw, float pitch) implements CustomPacketPayload {
    public static final Type<CameraLink> TYPE = new Type<>(Incoming.id("camera_link"));
    public static final StreamCodec<ByteBuf, CameraLink> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CameraLink::id, ByteBufCodecs.FLOAT, CameraLink::yaw,
            ByteBufCodecs.FLOAT, CameraLink::pitch, CameraLink::new);
    private static final AttachmentType<View> VIEW = AttachmentRegistry.create(Incoming.id("operator_view"));
    private record View(UUID shot, Vec3 direction, long tick) {}
    @Override public Type<CameraLink> type() { return TYPE; }

    void receive(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || Math.abs(pitch) > 90 || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !(p.level().getEntity(id) instanceof Strike s) || !s.airborne()
                || s.getType() != Content.DRONE && s.getType() != Content.LOITER
                || !p.getUUID().equals(s.owner()) || s.distanceToSqr(p) > 320 * 320) return;
        ((AttachmentTarget) p).setAttached(VIEW, new View(s.getUUID(), Vec3.directionFromRotation(pitch, yaw), p.level().getGameTime()));
    }

    static FireGrad.Sight sight(ServerPlayer p, Strike s) {
        View v = ((AttachmentTarget)p).getAttached(VIEW);
        if (v == null || !v.shot.equals(s.getUUID()) || !p.getUUID().equals(s.owner())) return null;
        long age = p.level().getGameTime() - v.tick;
        if (age < 0 || age > 10) return null;
        return FireGrad.sight(p.level(), s, v.direction, 1024);
    }

    static boolean frames(ServerPlayer p, Strike s, Vec3 at) {
        View v = ((AttachmentTarget) p).getAttached(VIEW);
        if (v == null || !v.shot.equals(s.getUUID()) || !p.isAlive() || p.isSpectator()) return false;
        long age = p.level().getGameTime() - v.tick;
        Vec3 to = at.subtract(s.getEyePosition());
        double distance = to.length();
        return age >= 0 && age <= 10 && distance <= 1024
                && (distance < 1e-6 || to.dot(v.direction) >= distance * Math.cos(Math.toRadians(25)));
    }
}
