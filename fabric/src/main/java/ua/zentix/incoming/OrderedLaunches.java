package ua.zentix.incoming;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.LaunchPlaces;
import ua.zentix.incoming.strike.LaunchSite;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Operator-selected launch sites. Each job owns one ticket until its last shot departs.
 * A nonnegative clock counts ticks waiting for terrain. Negative clocks hold an already
 * launched salvo, so loading a saved job cannot recreate its projectiles. */
final class OrderedLaunches extends SavedData {
    // TicketStorage.addTicketWithRadius measures from FULL. The outermost candidate
    // must also tick entities, otherwise its queued projectiles never leave the rails.
    private static final int RADIUS = LaunchPlaces.DISTANCE + ChunkLevel.byStatus(FullChunkStatus.FULL)
            - ChunkLevel.byStatus(FullChunkStatus.ENTITY_TICKING);
    private static final TicketType AREA = Registry.register(BuiltInRegistries.TICKET_TYPE,
            Incoming.id("launch_place"), new TicketType(LaunchPlaces.KEEP, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
    private record Job(Vec3 site, Vec3 target, Loadout order, Optional<UUID> owner, int clock) {
        static final Codec<Job> CODEC = RecordCodecBuilder.create(i -> i.group(
                Vec3.CODEC.fieldOf("site").forGetter(Job::site),
                Vec3.CODEC.fieldOf("target").forGetter(Job::target),
                Loadout.CODEC.fieldOf("order").forGetter(Job::order),
                UUIDUtil.CODEC.optionalFieldOf("owner").forGetter(Job::owner),
                Codec.INT.fieldOf("clock").forGetter(Job::clock)
        ).apply(i, Job::new));
        Job at(int tick) { return new Job(site, target, order, owner, tick); }
        ChunkPos chunk() { return ChunkPos.containing(BlockPos.containing(site)); }
    }
    private static final Codec<OrderedLaunches> CODEC = Job.CODEC.listOf().fieldOf("jobs").codec()
            .xmap(OrderedLaunches::new, data -> List.copyOf(data.jobs));
    private static final SavedDataType<OrderedLaunches> TYPE = new SavedDataType<>(Incoming.id("launch_places"),
            () -> new OrderedLaunches(List.of()), CODEC, null);
    private final List<Job> jobs;
    private int ticks;
    private final java.util.Map<ChunkPos, Integer> recovering = new java.util.HashMap<>();
    private OrderedLaunches(List<Job> jobs) { this.jobs = new ArrayList<>(jobs); }

    static void initialize() { ServerTickEvents.END_LEVEL_TICK.register(level -> get(level).tick(level)); }
    static OrderedLaunches get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    boolean offer(ServerLevel level, ServerPlayer issuer, Vec3 site, Vec3 target, Loadout order) {
        var job = new Job(site, target, order, Optional.ofNullable(issuer).map(ServerPlayer::getUUID), 0);
        // Bound simultaneous 15 x 15 chunk regions per level. Ticket keys must be unique.
        if (!valid(level, job) || jobs.size() >= 2 || jobs.stream().anyMatch(other -> other.chunk().equals(job.chunk())))
            return false;
        jobs.add(job);
        setDirty();
        return true;
    }

    private static boolean valid(ServerLevel level, Job job) {
        int range = job.order.weapon() == WeaponType.ROCKET ? 2048 : VirtualFlights.RANGE;
        return !job.order.nuclear() && job.site.isFinite() && job.target.isFinite()
                && job.site.subtract(job.target).horizontalDistanceSqr() <= range * range
                && level.getWorldBorder().isWithinBounds(BlockPos.containing(job.site))
                && level.getWorldBorder().isWithinBounds(BlockPos.containing(job.target));
    }

    int clear(ServerLevel level) {
        int n = 0;
        for (var job : jobs) {
            level.getChunkSource().removeTicketWithRadius(AREA, job.chunk(), RADIUS);
            if (job.clock >= 0) n += job.order.count();
        }
        if (!jobs.isEmpty()) setDirty();
        jobs.clear();
        recovering.clear();
        return n;
    }

    private void tick(ServerLevel level) {
        if (jobs.isEmpty()) return;
        var it = jobs.listIterator();
        while (it.hasNext()) {
            var job = it.next();
            var chunks = level.getChunkSource();
            if (ticks % 40 == 0 || job.clock == 0)
                chunks.addTicketWithRadius(AREA, job.chunk(), RADIUS);
            var next = advance(level, job);
            if (next != null) it.set(next);
            else {
                it.remove();
                chunks.removeTicketWithRadius(AREA, job.chunk(), RADIUS);
            }
        }
        ticks++;
        setDirty();
    }

    private Job advance(ServerLevel level, Job job) {
        if (job.clock < 0) {
            if (!LaunchPlaces.ready(level, job.site)) {
                if (recovering.merge(job.chunk(), 1, Integer::sum) <= LaunchPlaces.WAIT) return job;
                recovering.remove(job.chunk());
                return null;
            }
            recovering.remove(job.chunk());
            return job.clock == -1 ? null : job.at(job.clock + 1);
        }
        if (!valid(level, job)) return null;
        if (job.clock < LaunchPlaces.WAIT && (job.clock % 5 != 0 || !LaunchPlaces.ready(level, job.site)))
            return job.at(job.clock + 1);
        ServerPlayer player = job.owner.map(level.getServer().getPlayerList()::getPlayer).orElse(null);
        if (job.owner.isPresent() && (player == null || player.level() != level
                || !player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))) return null;
        var post = LaunchSite.Post.ordered(level, job.site, job.target, job.owner.orElse(null));
        if (post != null && level.isPositionEntityTicking(BlockPos.containing(post.center()))) {
            var order = WorldRules.read(level.getGameRules()).clamp(job.order);
            var rack = LaunchOrders.place(level, post, player, order.weapon(), job.target);
            var origin = post.center().add(0, 3.5, 0);
            int wait = order.weapon() == WeaponType.ROCKET
                    ? FireGrad.launch(level, player, origin, job.target, order, rack)
                    : Orders.fromPad(level, rack, origin, job.target, order, post.owner(), player);
            if (wait > 0) return job.at(-wait - 20);
        }
        if (player != null) player.sendSystemMessage(Component.translatable("incoming.launch_failed"));
        return null;
    }
}
