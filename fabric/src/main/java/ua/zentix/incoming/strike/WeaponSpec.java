package ua.zentix.incoming.strike;

/** The portion of the weapon table used to edit and persist a loadout. */
public record WeaponSpec(Salvo salvo, Warhead warhead) {
    public record LaunchProfile(int ignitionTicks, int boostTicks, double boostAccel, int railTicks, float boostEndPitch) {}
    public record Salvo(int count, int spread) {}
    public record Warhead(boolean always, boolean optional, boolean chooseBurst) {}

    private static final Salvo SINGLE = new Salvo(1, 0);
    private static final Warhead CONVENTIONAL = new Warhead(false, false, false);
    public static final WeaponSpec DRONE = new WeaponSpec(SINGLE, CONVENTIONAL);
    public static final WeaponSpec MISSILE = new WeaponSpec(SINGLE, new Warhead(false, true, true));
    public static final WeaponSpec BUNKER = new WeaponSpec(SINGLE, new Warhead(false, true, false));
    public static final WeaponSpec NUKE = new WeaponSpec(SINGLE, new Warhead(true, false, true));
    public static final WeaponSpec ROCKET = new WeaponSpec(new Salvo(12, 15), CONVENTIONAL);
    public static final WeaponSpec LOITER = new WeaponSpec(SINGLE, CONVENTIONAL);
}
