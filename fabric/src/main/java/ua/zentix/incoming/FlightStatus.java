package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.entity.FlightPhase;
import ua.zentix.incoming.strike.WeaponType;

/** Operator telemetry survives a transition between the entity tracker and virtual flight. */
public record FlightStatus(long tick, List<Row> rows) implements CustomPacketPayload {
    // Operator route up to 30,000 plus the off-map lead and room for a second approach.
    static final double CARRIER_LIMIT = 45000;
    private static boolean within(Vec3 position, Vec3 target, boolean carrier) {
        double limit = carrier ? CARRIER_LIMIT : 8192;
        return position.distanceToSqr(target) <= limit * limit;
    }

    public static final int PERIOD = 5, LIMIT = 128;
    public static final Type<FlightStatus> TYPE = new Type<>(Incoming.id("flight_status"));
    public record Row(UUID id, WeaponType weapon, Vec3 position, Vec3 target, int phaseId, int eta, boolean nuclear) {
        public FlightPhase phase() { return FlightPhase.byId(phaseId); }
        public Row {
            if (!position.isFinite() || !target.isFinite() || !within(position, target, weapon == WeaponType.BUNKER)
                    || eta < 0 || eta > 100000 || phaseId < 0 || phaseId >= FlightPhase.values().length)
                throw new IllegalArgumentException("Invalid flight status");
        }
        static final StreamCodec<ByteBuf, Row> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Row::id, WeaponType.STREAM_CODEC, Row::weapon,
                Vec3.STREAM_CODEC, Row::position, Vec3.STREAM_CODEC, Row::target,
                ByteBufCodecs.VAR_INT, Row::phaseId, ByteBufCodecs.VAR_INT, Row::eta,
                ByteBufCodecs.BOOL, Row::nuclear, Row::new);
    }
    public FlightStatus {
        rows = List.copyOf(rows);
        if (rows.size() > LIMIT) throw new IllegalArgumentException("Too many flights");
    }
    public static final StreamCodec<ByteBuf, FlightStatus> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, FlightStatus::tick, Row.CODEC.apply(ByteBufCodecs.list(LIMIT)),
            FlightStatus::rows, FlightStatus::new);
    @Override public Type<FlightStatus> type() { return TYPE; }

    private static final class Delivery {
        static final AttachmentType<Boolean> SHOWN = AttachmentRegistry.create(Incoming.id("flights_shown"));
        static void initialize() {}
    }

    static void initialize() {
        Delivery.initialize();
        PayloadTypeRegistry.clientboundPlay().register(TYPE, CODEC);
        ServerTickEvents.END_LEVEL_TICK.register(FlightStatus::send);
    }

    private static void send(ServerLevel level) {
        if (level.players().isEmpty() || level.getGameTime() % PERIOD != 0) return;
        var batches = new HashMap<UUID, List<Row>>();
        for (var p : level.players()) {
            if (p.isAlive() && !p.isSpectator() && ServerPlayNetworking.canSend(p, TYPE))
                batches.put(p.getUUID(), new ArrayList<>());
        }
        if (batches.isEmpty()) return;
        VirtualFlights.get(level).visit(e -> collect(e, batches));
        for (var p : level.players()) {
            var rows = batches.get(p.getUUID());
            if (rows == null) continue;
            var target = (AttachmentTarget)p;
            if (rows.isEmpty()) {
                if (!target.hasAttached(Delivery.SHOWN)) continue;
                target.removeAttached(Delivery.SHOWN);
            } else if (!target.hasAttached(Delivery.SHOWN)) target.setAttached(Delivery.SHOWN, true);
            ServerPlayNetworking.send(p, new FlightStatus(level.getGameTime(), rows));
        }
    }

    static void collect(Entity e, java.util.Map<UUID,List<Row>> batches) {
        UUID owner = e instanceof Strike s ? s.owner() : e instanceof GradRocket r ? r.owner() : null;
        if (owner == null || e.isRemoved() || e.isInvisible()) return;
        var rows = batches.get(owner);
        if (rows == null || rows.size() >= LIMIT) return;
        Vec3 target = e instanceof Strike s ? s.aim() : ((GradRocket)e).aim();
        if (target == null || !target.isFinite() || !e.position().isFinite()
                || !within(e.position(), target, e.getType() == Content.BOMBER)) return;
        var row = e instanceof Strike s ? s.status() : ((GradRocket)e).status();
        if (row != null) rows.add(row);
    }
}
