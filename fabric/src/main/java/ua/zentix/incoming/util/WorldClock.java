package ua.zentix.incoming.util;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import ua.zentix.incoming.Incoming;

/** A shared monotonic world clock across dimensions, including sleep and paused daylight. */
public final class WorldClock extends SavedData {
    public static final double HOUR = 1000;
    public static final double SECONDS_PER_TICK = 3600 / HOUR;
    public static final double REAL_RATE = HOUR / 72_000;

    private double ticks;
    /** Clock at the end of each of the last {@link #PACE_TICKS} + 1 server ticks, by game time (not saved). */
    private final double[] recent = new double[PACE_TICKS + 1];
    private long recentAt = Long.MIN_VALUE, filled;

    private long lastDay = Long.MIN_VALUE;
    private final Steps steps = new Steps();
    private WorldClock(double ticks) { this.ticks = ticks; }
    private static final class Store {
        static final SavedDataType<WorldClock> TYPE = new SavedDataType<>(Incoming.id("world_clock"),
                () -> new WorldClock(0), Codec.DOUBLE.fieldOf("ticks").codec().xmap(WorldClock::new, c -> c.ticks), null);
    }

    public static long ticks(ServerLevel w) {
        return (long) w.getServer().overworld().getDataStorage().computeIfAbsent(Store.TYPE).ticks;
    }

    /** Span of {@link #lastSecond}, server ticks. */
    public static final int PACE_TICKS = 20;

    /**
     * World-clock ticks over the last {@link #PACE_TICKS} server ticks ({@link #PACE_TICKS} under a vanilla day; less under a
     * slow or stopped day; more across a sleep): paces game-tick timers (effect durations) to the clock.
     */
    public static double lastSecond(ServerLevel level) {
        if (level.getServer() == null) return PACE_TICKS;
        WorldClock c = level.getServer().overworld().getDataStorage().computeIfAbsent(Store.TYPE);
        if (c.recentAt == Long.MIN_VALUE) return PACE_TICKS;
        long oldest = c.recentAt - PACE_TICKS;
        int filled = (int) Math.min(PACE_TICKS, c.filled);
        if (filled < PACE_TICKS) return PACE_TICKS;
        // whole ticks: a timer sampled on every PACE_TICKS-th game tick keeps the fractions of a slow day (successive windows
        // telescope); sampling on its own remainder would not (BurnsEffect)
        return Math.floor(c.ticks) - Math.floor(c.recent[(int) Math.floorMod(oldest, (long) c.recent.length)]);
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var w = server.overworld();
            var c = w.getDataStorage().computeIfAbsent(Store.TYPE);
            long day = w.getOverworldClockTime();
            if (c.lastDay != Long.MIN_VALUE) c.ticks += c.steps.step(day - c.lastDay);
            c.lastDay = day;
            long game = w.getGameTime();
            c.filled = c.recentAt == game - 1 ? c.filled + 1 : 0;
            c.recentAt = game;
            c.recent[(int) Math.floorMod(game, (long) c.recent.length)] = c.ticks;
            c.setDirty();
        });
    }

    public static final class Steps {
        /** Real time not yet covered by the day's advance, clock ticks; negative — the day is ahead (at most one tick). */
        private double debt;

        /** World-clock ticks for one server tick in which the time of day changed by {@code dayDelta}. */
        public double step(long dayDelta) {
            if (dayDelta > 1) {
                // a jump (sleep, /time add) or a fast day: the day itself, nothing carried
                debt = 0;
                return dayDelta;
            }
            double day = Math.max(dayDelta, 0);
            debt = Math.max(debt + REAL_RATE - day, -1);
            if (debt <= 0) return day;
            double owed = debt;
            debt = 0;
            return day + owed;
        }
    }
}
