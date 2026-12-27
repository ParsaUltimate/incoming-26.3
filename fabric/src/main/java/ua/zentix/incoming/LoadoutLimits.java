package ua.zentix.incoming;

import ua.zentix.incoming.strike.Loadout;

/** Server-side limits for stored settings, independent of launch permission. */
public record LoadoutLimits(int maxSalvo, int maxSpread, int maxYield, boolean carrierNukes) {
    public static final LoadoutLimits DEFAULT = new LoadoutLimits(30, 150, Loadout.Nuke.DEFAULT_MAX_YIELD, true);

    public LoadoutLimits {
        if (maxSalvo < 1 || maxSalvo > Loadout.MAX_COUNT || maxSpread < 0 || maxSpread > Loadout.MAX_SPREAD
                || maxYield < 1 || maxYield > Loadout.Nuke.MAX_YIELD) {
            throw new IllegalArgumentException("Invalid Incoming loadout limits");
        }
    }

    public Loadout clamp(Loadout request) {
        var nuke = request.nuke();
        var bounded = request.withNuke(new Loadout.Nuke(Math.min(maxYield, nuke.yieldKt()),
                nuke.airBurst(), carrierNukes && nuke.onCarrier()));
        if (bounded.nuclear()) return bounded.withCount(1).withSpread(0);
        return bounded.withCount(Math.min(maxSalvo, bounded.count()))
                .withSpread(Math.min(maxSpread, bounded.spread()));
    }
}
