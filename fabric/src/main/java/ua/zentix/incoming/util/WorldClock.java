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

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var w = server.overworld();
            var c = w.getDataStorage().computeIfAbsent(Store.TYPE);
            long day = w.getOverworldClockTime();
            if (c.lastDay != Long.MIN_VALUE) c.ticks += c.steps.step(day - c.lastDay);
            c.lastDay = day;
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
