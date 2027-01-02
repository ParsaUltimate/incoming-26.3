package ua.zentix.incoming;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.List;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import ua.zentix.incoming.nuclear.NukeClock;
import ua.zentix.incoming.nuclear.model.BlackRainModel;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.nuclear.model.ForestBlowdown;
import ua.zentix.incoming.nuclear.model.FalloutModel;
import ua.zentix.incoming.util.Wind;

/** Independent of entity tracking. The clock and unfinished chunk work survive unload and restart. */
final class NuclearHistory extends SavedData {
    private static final Codec<NuclearHistory> CODEC = CompoundTag.CODEC.listOf().fieldOf("events").codec()
            .xmap(NuclearHistory::new, h -> h.events.stream().map(Event::save).toList());
    private static final SavedDataType<NuclearHistory> TYPE = new SavedDataType<>(Incoming.id("nuclear"),
            NuclearHistory::new, CODEC, null);
    static final double LIFETIME = 7 * 24 * 3600;
    final List<Event> events = new ArrayList<>();
    private int next;
    final ExposureWork exposure = new ExposureWork();

    private NuclearHistory() {}
    private NuclearHistory(List<CompoundTag> tags) {
        for (var tag : tags) events.add(new Event(tag));
    }

    static void initialize() {
        Fallout.initialize();
        ua.zentix.incoming.util.WorldClock.initialize();
        ServerTickEvents.END_LEVEL_TICK.register(w -> get(w).tick(w));
    }

    static NuclearHistory get(ServerLevel w) { return w.getDataStorage().computeIfAbsent(TYPE); }

    Event record(ServerLevel w, BlockPos at, int yield, boolean air) {
        Wind wind = Wind.at(w.getGameTime());
        var state = w.getBlockState(at.below());
        var soil = !state.getFluidState().isEmpty() ? CraterModel.Soil.WET :
                state.getDestroySpeed(w, at.below()) >= 1.5 ? CraterModel.Soil.ROCK : CraterModel.Soil.DRY;
        var e = new Event(at, Math.max(1, yield), air, soil, wind, w.getGameTime(), ua.zentix.incoming.util.WorldClock.ticks(w));
        e.blackRain = w.getGameRules().get(WorldRules.BLACK_RAIN);
        if (w.getGameRules().get(WorldRules.DESTRUCTION)) e.plan();
        events.add(e);
        setDirty();
        return e;
    }

    void clear() {
        events.clear();
        exposure.clear();
        setDirty();
    }

    private void tick(ServerLevel w) {
        if (!w.getGameRules().get(WorldRules.NUCLEAR)) {
            if (!events.isEmpty()) clear();
            return;
        }
        long now = w.getGameTime();
        if (now % 20 == 0) {
            for (var e : events) e.update(now, ua.zentix.incoming.util.WorldClock.ticks(w));
            if (w.getGameRules().get(WorldRules.RADIATION))
                for (var p : w.players()) if (p.isAlive() && !p.isSpectator()) Fallout.tick(p, this);
            if (!events.isEmpty()) {
                events.removeIf(e -> e.seconds >= LIFETIME);
                setDirty();
            }
        }
        if (events.isEmpty()) { exposure.clear(); return; }
        long frontDeadline = System.nanoTime() + 1_000_000;
        int left = 32;
        for (var event : events) {
            if (event.front == null) continue;
            while (left > 0 && event.front.advance(w, now)) {
                setDirty();
                left--;
                if (System.nanoTime() >= frontDeadline) break;
            }
            if (event.front.empty()) event.front = null;
            if (left == 0 || System.nanoTime() >= frontDeadline) break;
        }
        exposure.tick(w, this);
        long until = System.nanoTime() + 2_000_000;
        int work = 0, scans = 0, idle = 0;
        while (work < 192 && scans < 64 && idle < events.size() && System.nanoTime() < until) {
            if (next >= events.size()) next = 0;
            Event e = events.get(next++);
            if (!w.getGameRules().get(WorldRules.DESTRUCTION)) {
                if (!e.queue.isEmpty()) { e.queue.clear(); setDirty(); }
            }
            if (e.queue.isEmpty()) { idle++; continue; }
            idle = 0;
            scans++;
            ChunkWork job = e.queue.removeFirst();
            int cost = Ruins.process(w, e, job);
            if (job.column < 256) {
                if (cost > 0) e.queue.addFirst(job);
                else e.queue.addLast(job);
            }
            if (cost > 0) { setDirty(); work += cost; }
        }
    }

    static final class ChunkWork {
        final int x, z;
        int column;
        ChunkWork(int x, int z, int column) { this.x = x; this.z = z; this.column = column; }
        double distance(BlockPos at) {
            return Math.hypot(x * 16 + 8 - at.getX(), z * 16 + 8 - at.getZ());
        }
    }

    static final class Event {
        final BlockPos at;
        final int kt, radius, depth, extent;
        final boolean air;
        final CraterModel.Soil soil;
        final Wind wind;
        final long born;
        long anchor;
        NuclearFront front;
        boolean blackRain = true;
        double seconds, previous, lastMobPass;
        final FalloutModel field;
        final BlackRainModel rain;
        final ForestBlowdown.Curve conifer, deciduous;
        final ArrayDeque<ChunkWork> queue = new ArrayDeque<>();

        Event(BlockPos at, int kt, boolean air, CraterModel.Soil soil, Wind wind, long born, long anchor) {
            this.at = at;
            this.kt = kt;
            conifer = ForestBlowdown.curve(kt, true);
            deciduous = ForestBlowdown.curve(kt, false);
            this.air = air;
            this.soil = soil;
            this.wind = wind;
            this.born = born;
            this.anchor = anchor;
            radius = air ? 0 : (int) Math.ceil(CraterModel.radius(kt, soil));
            depth = air ? 0 : (int) Math.ceil(CraterModel.depth(kt, soil));
            extent = Math.max(48, (int) Math.ceil(CraterModel.radius(kt, CraterModel.Soil.DRY) * 2));
            field = new FalloutModel(kt, air ? 24 : 0, wind.direction(), wind.speed());
            rain = new BlackRainModel(kt, extent, wind.direction(), wind.speed(), air ? 1 : 0.25);
        }

        void plan() {
            var list = new ArrayList<ChunkWork>();
            for (int x = (at.getX() - extent) >> 4; x <= (at.getX() + extent) >> 4; x++)
                for (int z = (at.getZ() - extent) >> 4; z <= (at.getZ() + extent) >> 4; z++) {
                    var job = new ChunkWork(x,z,0);
                    if (job.distance(at) <= extent + 12) list.add(job);
                }
            list.sort(Comparator.comparingDouble(job -> job.distance(at)));
            queue.addAll(list);
        }

        void update(long now, long worldClock) {
            long age = Math.max(0, now - born);
            if (age <= NukeClock.SHOW_TICKS) anchor = worldClock;
            previous = seconds;
            seconds = Math.max(previous, NukeClock.fromClock(age / 20.0, Math.max(0, worldClock - anchor)));
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            if (front != null && !front.empty()) front.save(tag);
            tag.putLong("center", at.asLong());
            tag.putLong("born", born);
            tag.putLong("anchor", anchor);
            tag.putDouble("seconds", seconds);
            tag.putDouble("mob_pass", lastMobPass);
            tag.putDouble("direction", wind.direction());
            tag.putDouble("wind", wind.speed());
            tag.putInt("kt", kt);
            tag.putBoolean("black_rain", blackRain);
            tag.putBoolean("air", air);
            tag.putString("soil", soil.name());
            int[] tasks = new int[3 * queue.size()];
            int i = 0;
            for (var job : queue) {
                tasks[i++] = job.x;
                tasks[i++] = job.z;
                tasks[i++] = job.column;
            }
            tag.putIntArray("work", tasks);
            return tag;
        }

        Event(CompoundTag tag) {
            this(BlockPos.of(tag.getLongOr("center",0)), Math.clamp(tag.getIntOr("kt",1),1,1000),
                    tag.getBooleanOr("air",false), CraterModel.Soil.valueOf(tag.getStringOr("soil","DRY")),
                    new Wind(tag.getDoubleOr("direction",0), tag.getDoubleOr("wind",0)),
                    tag.getLongOr("born",0), tag.getLongOr("anchor",0));
            front = NuclearFront.load(tag);
            previous = seconds = tag.getDoubleOr("seconds",0);
            blackRain = tag.getBooleanOr("black_rain", true);
            lastMobPass = tag.getDoubleOr("mob_pass", seconds);
            int[] tasks = tag.getIntArray("work").orElseGet(() -> new int[0]);
            for (int i = 0; i + 2 < tasks.length; i += 3) {
                var job = new ChunkWork(tasks[i], tasks[i+1], tasks[i+2]);
                if (job.column >= 0 && job.column < 256 && job.distance(at) <= extent + 12) queue.add(job);
            }
        }
    }
}
