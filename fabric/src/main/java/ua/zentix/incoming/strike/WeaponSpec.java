package ua.zentix.incoming.strike;

/** The portion of the weapon table used to edit and persist a loadout. */
public record WeaponSpec(Salvo salvo, Warhead warhead, Route route, Airframe striker, Airframe payload) {
    public record LaunchProfile(int ignitionTicks, int boostTicks, double boostAccel, int railTicks, float boostEndPitch) {}
    public record Route(double reach) {
        public boolean waypoints() { return reach > 0; }
    }
    public record Salvo(int count, int spread) {}
    public record Warhead(boolean always, boolean optional, boolean chooseBurst) {}

    public record Airframe(Article article) {}
    public double charge() { return striker == null ? 0 : striker.article().warhead().tnt(); }

    // Copy the impact data of the shared WeaponSpec. Engine data is not used by these models.
    private static final Airframe DRONE_FRAME = new Airframe(new Article(150, 200, 3.5, 0.5, 2.5, 0.3, null, null,
            new Article.Envelope(51.4, 105, 2000), new Article.Impact(99, 60), new Article.Charge(50, 40, 10, 0.4), 30, null));
    private static final Airframe MISSILE_FRAME = new Airframe(new Article(925, 1310, 5.56, 0.52, 2.67, 0.078, null, null,
            new Article.Envelope(250, 250, 40), new Article.Impact(250, 45), new Article.Charge(150, 120, 190, 0.5), 275, null));
    private static final Airframe ROCKET_FRAME = new Airframe(new Article(46.6, 66.6, 2.87, 0.122, 0.122, 0.0034, null, null,
            new Article.Envelope(683, 683, 0), new Article.Impact(337, 62), new Article.Charge(6.4, 6.4, 12, 0.122), 0, null));
    private static final Airframe LOITER_FRAME = new Airframe(new Article(12, 12, 1.65, 0.2, 1.2, 0.028, null, null,
            new Article.Envelope(30.6, 83, 700), new Article.Impact(82, 70), new Article.Charge(3, 2.3, 0.7, 0.12), 0, null));
    private static final Airframe BOMB_FRAME = new Airframe(new Article(13_600, 13_600, 6.2, 0.8, 0.8, 0.15, null, null,
            new Article.Envelope(250, 511, 12_000), new Article.Impact(511, 64), new Article.Charge(2423, 2423, 9_900, 0.8), 0,
            new Article.Penetrator(6)));

    private static final Salvo SINGLE = new Salvo(1, 0);
    private static final Warhead CONVENTIONAL = new Warhead(false, false, false);
    public static final WeaponSpec DRONE = new WeaponSpec(SINGLE, CONVENTIONAL, new Route(30000), DRONE_FRAME, null);
    public static final WeaponSpec MISSILE = new WeaponSpec(SINGLE, new Warhead(false, true, true), new Route(30000), MISSILE_FRAME, null);
    public static final WeaponSpec BUNKER = new WeaponSpec(SINGLE, new Warhead(false, true, false), new Route(30000), null, BOMB_FRAME);
    public static final WeaponSpec NUKE = new WeaponSpec(SINGLE, new Warhead(true, false, true), new Route(0), null, null);
    public static final WeaponSpec ROCKET = new WeaponSpec(new Salvo(12, 15), CONVENTIONAL, new Route(0), ROCKET_FRAME, null);
    public static final WeaponSpec LOITER = new WeaponSpec(SINGLE, CONVENTIONAL, new Route(15000), LOITER_FRAME, null);
}
