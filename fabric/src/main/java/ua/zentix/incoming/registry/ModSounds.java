package ua.zentix.incoming.registry;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;
import ua.zentix.incoming.Incoming;

/** Mod sounds. Files and sounds.json are built by tools/build_sounds.py (recordings: SOUND-CREDITS.md; the rest is synthesized). */
public final class ModSounds {
    public static void initialize() {}

    // Loops: client sets volume, pitch and position each tick (Doppler, sound delay).
    public static final SoundEvent DRONE_ENGINE = register("drone.engine");
    public static final SoundEvent DRONE_ENGINE_FAR = register("drone.engine.far");
    public static final SoundEvent MISSILE_ENGINE = register("missile.engine");
    public static final SoundEvent MISSILE_ENGINE_REAR = register("missile.engine.rear");
    public static final SoundEvent MISSILE_ENGINE_FAR = register("missile.engine.far");
    public static final SoundEvent MISSILE_DIVE = register("missile.dive");
    public static final SoundEvent MISSILE_WHISTLE = register("missile.whistle");
    public static final SoundEvent BOMBER_ENGINE = register("bomber.engine");
    public static final SoundEvent BOMBER_ENGINE_FAR = register("bomber.engine.far");
    public static final SoundEvent BOMB_FALL = register("bomb.fall");
    public static final SoundEvent BOMB_FALL_FAR = register("bomb.fall.far");
    public static final SoundEvent BOMB_DRILL = register("bomb.drill");
    public static final SoundEvent BOOSTER_ENGINE = register("booster.engine");
    public static final SoundEvent SIREN = register("siren");

    // One-shots (explosions have multiple sounds.json variants; the game chooses randomly).
    public static final SoundEvent LAUNCH_BOOSTER = register("launch.booster");
    public static final SoundEvent BOOSTER_SEPARATE = register("booster.separate");
    public static final SoundEvent ROCKET_LAUNCH = register("rocket.launch");
    public static final SoundEvent ROCKET_INCOMING = register("rocket.incoming");
    /** Supersonic projectile N-wave: short (dry crack) and long (double boom). */
    public static final SoundEvent SONIC_CRACK = register("sonic.crack");
    public static final SoundEvent SONIC_BOOM = register("sonic.boom");
    public static final SoundEvent LOITER_ENGINE = register("loiter.engine");
    public static final SoundEvent LOITER_ENGINE_FAR = register("loiter.engine.far");
    public static final SoundEvent LOITER_DIVE = register("loiter.dive");
    public static final SoundEvent LOITER_LAUNCH = register("loiter.launch");
    public static final SoundEvent BLAST_NEAR = register("blast.near");
    public static final SoundEvent BLAST_SUB = register("blast.sub");
    public static final SoundEvent BLAST_MID = register("blast.mid");
    public static final SoundEvent BLAST_FAR = register("blast.far");
    public static final SoundEvent DEBRIS_FALL = register("debris.fall");
    public static final SoundEvent BLAST_FIRE = register("blast.fire");
    public static final SoundEvent BLAST_RUMBLE = register("blast.rumble");
    public static final SoundEvent BOMB_IMPACT = register("bomb.impact");
    public static final SoundEvent BOMB_QUAKE = register("bomb.quake");
    public static final SoundEvent BOMB_DEEP = register("bomb.deep");
    public static final SoundEvent BOMB_VENT = register("bomb.vent");
    public static final SoundEvent BOMB_CAVE = register("bomb.cave");
    public static final SoundEvent DESIGNATOR_LOCK = register("designator.lock");
    /** Empty event: vanilla explosion must be silent — client plays our sound with distance delay. */
    public static final SoundEvent SILENT = register("silent");

    // Nuclear strike: client sets volume and timbre from listener pressure at front arrival.
    public static final SoundEvent NUKE_ALARM = register("nuke.alarm");
    public static final SoundEvent NUKE_LAUNCH = register("nuke.launch");
    public static final SoundEvent NUKE_CRACK = register("nuke.crack");
    public static final SoundEvent NUKE_BOOM_FAR = register("nuke.boom_far");
    public static final SoundEvent NUKE_WIND = register("nuke.wind");
    public static final SoundEvent NUKE_GLASS = register("nuke.glass");
    public static final SoundEvent NUKE_TINNITUS = register("nuke.tinnitus");
    public static final SoundEvent NUKE_RAIN = register("nuke.rain");
    // Aftermath: distant crack, burning-city rumble, wind into the fire, ruin collapses.
    public static final SoundEvent NUKE_CRACK_FAR = register("nuke.crack_far");
    public static final SoundEvent NUKE_FIRE = register("nuke.fire");
    public static final SoundEvent NUKE_FIRE_WIND = register("nuke.fire_wind");
    public static final SoundEvent NUKE_COLLAPSE = register("nuke.collapse");
    public static final SoundEvent GEIGER_CLICK = register("geiger.click");

    // Blackout: substation failure (bang, arc, fading hum), district lights off/on, substation hum and sparks.
    public static final SoundEvent GRID_FAIL = register("grid.fail");
    public static final SoundEvent GRID_POWER_DOWN = register("grid.power_down");
    public static final SoundEvent GRID_POWER_UP = register("grid.power_up");
    public static final SoundEvent GRID_HUM = register("grid.hum");
    public static final SoundEvent GRID_SPARK = register("grid.spark");

    private ModSounds() {}

    private static SoundEvent register(String name) {
        return Registry.register(BuiltInRegistries.SOUND_EVENT, Incoming.id(name), SoundEvent.createVariableRangeEvent(Incoming.id(name)));
    }
}
