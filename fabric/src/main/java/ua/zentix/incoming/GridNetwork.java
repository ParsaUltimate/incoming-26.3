package ua.zentix.incoming;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.grid.Districts;
import ua.zentix.incoming.grid.Outage;
import ua.zentix.incoming.grid.PowerGrid;
import ua.zentix.incoming.nuclear.model.HobBlast;
import ua.zentix.incoming.nuclear.model.ThermalModel;
import ua.zentix.incoming.util.WorldClock;

/** Only loaded chunks participate. A chunk loaded after restoration still reconciles any saved dark lamps. */
final class GridNetwork {
    private static final Map<ServerLevel, GridNetwork> LEVELS = new java.util.IdentityHashMap<>();
    private final Map<Long, Set<ChunkPos>> districts = new HashMap<>();
    private final Map<Long, Boolean> powerLoss = new HashMap<>();
    private final ArrayDeque<ChunkPos> pending = new ArrayDeque<>();
    private final Set<ChunkPos> queued = new HashSet<>();

    static void initialize() {
        ServerLevelEvents.UNLOAD.register((server, level) -> LEVELS.remove(level));
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            var net = LEVELS.computeIfAbsent(level, k -> new GridNetwork());
            var pos = chunk.getPos();
            net.districts.computeIfAbsent(Districts.of(pos.x(), pos.z()), k -> new HashSet<>()).add(pos);
            net.schedule(pos);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var net = LEVELS.get(level);
            if (net == null) return;
            var pos = chunk.getPos();
            long district = Districts.of(pos.x(), pos.z());
            var set = net.districts.get(district);
            if (set != null && set.remove(pos) && set.isEmpty()) {
                net.districts.remove(district);
                net.powerLoss.remove(district);
            }
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            var net = LEVELS.get(level);
            if (net != null) net.tick(level);
        });
    }

    private void schedule(ChunkPos pos) {
        if (queued.add(pos)) pending.addLast(pos);
    }

    static boolean dark(ServerLevel w, BlockPos at) {
        return PowerGrid.get(w).dark(at.getX() >> 4, at.getZ() >> 4, WorldClock.ticks(w));
    }

    static Outage trip(ServerLevel w, Vec3 at, double radius) {
        return trip(w, at, radius, -1);
    }

    static Outage trip(ServerLevel w, Vec3 at, double radius, int node) {
        long now = WorldClock.ticks(w);
        int duration = w.getGameRules().get(WorldRules.OUTAGE);
        return PowerGrid.get(w).addOutage(at.x, at.z, radius, now, w.getGameRules().get(WorldRules.GRID_SPEED) / 20.0,
                duration == 0 ? Outage.NEVER : now + duration, 20 * w.getGameRules().get(WorldRules.GRID_SPREAD), node);
    }

    static void nuclear(ServerLevel w, Strike burst, boolean air) {
        double height = air ? 24 : 0, kt = burst.yieldKt();
        double dead = HobBlast.rangeFor(5, height, kt);
        double damaged = Math.max(dead, HobBlast.rangeFor(1, height, kt));
        double light = ThermalModel.rangeForFluence(ThermalModel.BURN_1, kt, !air,
                w.isRaining() ? ThermalModel.VISIBILITY_RAIN : ThermalModel.VISIBILITY_CLEAR);
        double reach = Math.max(HobBlast.rangeFor(0.5, height, kt), Math.sqrt(Math.max(0, light * light - height * height)));
        PowerGrid.get(w).addOutage(new Outage(0, burst.getX(), burst.getZ(), Math.min(16384, reach),
                WorldClock.ticks(w), 50, Outage.NEVER, 0, -1, dead, damaged));
    }

    static int backlog(ServerLevel w) {
        var net = LEVELS.get(w);
        return net == null ? 0 : net.pending.size();
    }

    static int restore(ServerLevel w, Vec3 at, int radius) {
        var grid = PowerGrid.get(w);
        long now = WorldClock.ticks(w);
        int count = 0;
        for (var o : grid.outages()) {
            if (o.over(now)) continue;
            if (at != null && Math.hypot(at.x - o.x(), at.z - o.z()) > radius + o.radius()) continue;
            grid.replace(o.restoring(now, 0));
            count++;
        }
        return count;
    }

    private void tick(ServerLevel w) {
        var grid = PowerGrid.get(w);
        long now = WorldClock.ticks(w);
        if (!grid.outages().isEmpty()) {
            for (var entry : districts.entrySet()) {
                long district = entry.getKey();
                boolean dark = false;
                for (var outage : grid.outages()) {
                    if (outage.dark(district, now)) { dark = true; break; }
                }
                if (powerLoss.getOrDefault(district, false) != dark) {
                    powerLoss.put(district, dark);
                    entry.getValue().forEach(this::schedule);
                }
            }
            for (var o : grid.outages()) if (o.over(now)) grid.swept(o.id(), true, Long.MAX_VALUE);
            grid.prune(now);
        }
        for (int i = 0; i < 16 && !pending.isEmpty(); i++) {
            var pos = pending.removeFirst();
            queued.remove(pos);
            var chunk = w.getChunkSource().getChunkNow(pos.x(), pos.z());
            if (chunk == null) continue;
            boolean dark = grid.dark(pos.x(), pos.z(), now);
            LongPredicate keep = dark ? grid.keepsLit(pos.x(), pos.z(), now) : null;
            var sections = chunk.getSections();
            for (int s = 0; s < sections.length; s++) {
                var section = sections[s];
                if (section.hasOnlyAir() || !section.maybeHas(dark ? GridLights::isLamp : GridLights::isDark)) continue;
                int baseY = w.getMinY() + s * 16;
                for (int j = 0; j < 4096; j++) {
                    int x = j & 15, y = j >> 8, z = (j >> 4) & 15;
                    var state = section.getBlockState(x, y, z);
                    var replacement = GridLights.toward(state, dark);
                    if (replacement == null) continue;
                    var at = new BlockPos(pos.getMinBlockX() + x, baseY + y, pos.getMinBlockZ() + z);
                    if (keep != null && keep.test(at.asLong())) continue;
                    if (replacement.is(Blocks.REDSTONE_LAMP)) {
                        replacement = replacement.setValue(BlockStateProperties.LIT, w.hasNeighborSignal(at));
                    }
                    w.setBlock(at, replacement, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
        }
    }
}
