package ua.zentix.incoming;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.UUID;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

/** Detached projectiles use their normal flight step, without ticking an entity in an unloaded chunk. */
final class VirtualFlights extends SavedData {
    static final int RANGE = 4096;
    static final int LIMIT = 512;
    private static final TicketType APPROACH = Registry.register(BuiltInRegistries.TICKET_TYPE,
            Incoming.id("approach"), new TicketType(100, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
    private static final Codec<VirtualFlights> CODEC = CompoundTag.CODEC.listOf().fieldOf("flights").codec()
            .xmap(VirtualFlights::new, VirtualFlights::snapshot);
    private static final SavedDataType<VirtualFlights> TYPE = new SavedDataType<>(
            Incoming.id("virtual_flights"), VirtualFlights::new, CODEC, null);

    // Live entities are saved by vanilla. This transient index keeps telemetry proportional
    // to the number of projectiles instead of scanning every entity in the dimension.
    private final java.util.Set<Entity> tracked = new java.util.LinkedHashSet<>();
    private final List<Entity> flights = new ArrayList<>();
    private final List<CompoundTag> pending = new ArrayList<>();
    private final HashMap<ChunkPos, Long> leases = new HashMap<>();
    private int first;

    private VirtualFlights() {}
    private VirtualFlights(List<CompoundTag> tags) { pending.addAll(tags); }

    static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((e, w) -> {
            if (e instanceof Strike || e instanceof GradRocket) get(w).tracked.add(e);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((e, w) -> {
            if (e instanceof Strike || e instanceof GradRocket) get(w).tracked.remove(e);
        });
        ServerTickEvents.END_LEVEL_TICK.register(w -> get(w).advance(w));
    }

    static VirtualFlights get(ServerLevel w) {
        return w.getDataStorage().computeIfAbsent(TYPE);
    }

    void visit(java.util.function.Consumer<Entity> visitor) {
        tracked.forEach(visitor);
        flights.forEach(visitor);
    }

    int size() { return flights.size() + pending.size(); }

    // Tickets expire on their own, even when a mission is cancelled or a server stops.
    boolean prepare(ServerLevel w, BlockPos at) {
        long now = w.getGameTime();
        ChunkPos pos = ChunkPos.containing(at);
        Long last = leases.get(pos);
        if (last != null && now - last < 40) return true;
        if (last == null && leases.size() >= 8) return false;
        leases.put(pos, now);
        w.getChunkSource().addTicketWithRadius(APPROACH, pos, 3);
        return true;
    }

    // A long approach may outlive the ticket acquired while detached. Keep its existing
    // centre alive across reattachment without reserving new sites for local shots.
    static void sustain(ServerLevel w, Vec3 pos, Vec3 aim) {
        if (aim == null || pos.subtract(aim).horizontalDistanceSqr() > 192 * 192) return;
        var data = get(w);
        var site = BlockPos.containing(aim);
        if (data.leases.containsKey(ChunkPos.containing(site))) data.prepare(w, site);
    }

    private static CompoundTag save(Entity e) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, e.registryAccess());
        e.saveWithoutId(out);
        out.putString("flight_type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
        return out.buildResult();
    }

    private static Entity restore(ServerLevel w, CompoundTag tag) {
        Entity e = switch (tag.getStringOr("flight_type", "")) {
            case "drone" -> new Strike(Content.DRONE, w);
            case "loiter" -> new Strike(Content.LOITER, w);
            case "cruise_missile" -> new Strike(Content.MISSILE, w);
            case "bomber" -> new Strike(Content.BOMBER, w);
            case "bunker_buster" -> new Strike(Content.BOMB, w);
            case "icbm" -> new Strike(Content.BALLISTIC, w);
            case "rocket" -> new GradRocket(Content.ROCKET, w);
            default -> null;
        };
        if (e != null) e.load(TagValueInput.create(ProblemReporter.DISCARDING, w.registryAccess(), tag));
        return e;
    }

    List<CompoundTag> snapshot() {
        var result = new ArrayList<>(pending);
        for (Entity e : flights) if (!e.isRemoved()) result.add(save(e));
        return result;
    }

    static void park(ServerLevel w, Entity e) { park(w, e, e.position()); }

    static void park(ServerLevel w, Entity e, Vec3 next) {
        var data = get(w);
        var detached = restore(w, save(e));
        if (detached != null) {
            detached.setPos(next);
            data.flights.add(detached);
            data.setDirty();
        }
        e.discard();
    }

    private void hydrate(ServerLevel w) {
        if (pending.isEmpty()) return;
        for (var tag : pending) {
            Entity e = restore(w, tag);
            if (e != null && w.getEntity(e.getUUID()) == null) flights.add(e);
        }
        pending.clear();
        setDirty();
    }

    int clear(ServerLevel w, UUID owner) {
        hydrate(w);
        var removed = flights.stream().filter(e -> owner == null || e instanceof Strike s && owner.equals(s.owner())
                && s.yieldKt() == 0 && s.getType() != Content.BOMB
                || e instanceof GradRocket r && owner.equals(r.owner())).toList();
        if (!removed.isEmpty()) {
            SalvoRefund.cancel(w.getServer(), removed);
            flights.removeAll(removed);
            setDirty();
        }
        return removed.size();
    }

    private void advance(ServerLevel w) {
        leases.values().removeIf(t -> w.getGameTime() - t >= 100);
        hydrate(w);
        if (flights.isEmpty()) return;
        long deadline = System.nanoTime() + 2_000_000;
        int remaining = flights.size();
        while (remaining-- > 0) {
            if (first >= flights.size()) first = 0;
            Entity e = flights.get(first);
            Vec3 aim = e instanceof GradRocket r ? r.approach() : ((Strike) e).aim();
            boolean done = aim == null || !aim.isFinite() || w.getEntity(e.getUUID()) != null
                    || !w.getWorldBorder().isWithinBounds(BlockPos.containing(aim));
            if (!done) {
                double distance = aim.subtract(e.position()).horizontalDistance();
                boolean ready = w.isPositionEntityTicking(BlockPos.containing(aim))
                        && FireGrad.loaded(w, aim, aim, 16);
                // A high arc can spend minutes nearly stationary over the destination.
                // Only ask for simulation during its last five seconds.
                boolean highArc = e instanceof Strike s && s.highArc();
                if (!highArc && distance <= 192) {
                    // A still-ticking destination can already have lost its lease.
                    // Reserve again before attaching, including the B-2 release leg.
                    prepare(w, BlockPos.containing(aim));
                }
                if (distance > 160 || ready || highArc) {
                    // Cross the boundary before attempting to attach. Otherwise the still-ticking
                    // departure column can repeatedly reclaim a projectile at the very same step.
                    if (e instanceof GradRocket r) r.advance(w, true);
                    else ((Strike) e).advance(w, true);
                    done = e.isRemoved();
                    if (!done && !(highArc && distance <= 192) && w.isPositionEntityTicking(e.blockPosition())
                            && FireGrad.loaded(w, e.position(), e.position(), 12)) {
                        if (e instanceof GradRocket r) r.reconnect(w);
                        else ((Strike) e).reconnect(w);
                        done = w.addFreshEntity(e);
                    }
                }
            }
            if (done) flights.remove(first);
            else first++;
            if (System.nanoTime() >= deadline) break;
        }
        setDirty();
    }
}
