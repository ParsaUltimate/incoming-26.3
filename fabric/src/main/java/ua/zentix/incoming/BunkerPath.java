package ua.zentix.incoming;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.WeaponSpec;
import ua.zentix.incoming.warhead.MaterialPath;
import ua.zentix.incoming.warhead.Penetration;
import ua.zentix.incoming.warhead.BreachModel;

/** Adapt the reference material map to the current Fabric block registry and block tags. */
final class BunkerPath {
    record Medium(Penetration.Kind kind, double value, double thickness, BreachModel.Material group) {
        Medium(Penetration.Kind kind, double value, double thickness) { this(kind, value, thickness, null); }

        BreachModel.Material breaching() {
            if (kind == Penetration.Kind.FLUID || kind == Penetration.Kind.STOP) return null;
            if (group != null) return group;
            return kind == Penetration.Kind.SOIL ? BreachModel.Material.EARTH : BreachModel.Material.ROCK;
        }
    }
    private static final Medium DEFAULT = new Medium(Penetration.Kind.ROCK, 1, 1);
    private static final Map<Identifier, Medium> BLOCKS = new HashMap<>();
    private static final Map<TagKey<Block>, Medium> TAGS = new LinkedHashMap<>();
    private static final Medium WATER = new Medium(Penetration.Kind.FLUID, 1000, 1);
    private static final Medium STOP = new Medium(Penetration.Kind.STOP, 0, 1);
    private static final double SENSOR_SOLID = 4, SENSOR_SOFT = 20, MAX_PATH = 400, GRAZE = 1e-6;

    private BunkerPath() {}

    static void initialize() {
        try (var stream = BunkerPath.class.getResourceAsStream("/data/incoming/data_maps/block/penetration.json")) {
            if (stream == null) throw new IllegalStateException("Missing Incoming block material table");
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var entry : json.getAsJsonObject("values").entrySet()) {
                var key = entry.getKey();
                var data = entry.getValue().getAsJsonObject();
                var medium = new Medium(Penetration.Kind.valueOf(data.get("kind").getAsString().toUpperCase(Locale.ROOT)),
                        data.has("s") ? data.get("s").getAsDouble() : 1,
                        data.has("thickness") ? data.get("thickness").getAsDouble() : 1,
                        data.has("breach") ? BreachModel.Material.valueOf(data.get("breach").getAsString().toUpperCase(Locale.ROOT)) : null);
                if (key.startsWith("#")) TAGS.put(TagKey.create(Registries.BLOCK,Identifier.parse(key.substring(1))), medium);
                else BLOCKS.put(Identifier.parse(key),medium);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read Incoming block material table",ex);
        }
    }

    static Medium lookup(BlockState state) {
        var direct = BLOCKS.get(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        if (direct != null) return direct;
        for (var entry : TAGS.entrySet()) if (state.is(entry.getKey())) return entry.getValue();
        return null;
    }


    static Medium medium(BlockState state) {
        var entry = lookup(state);
        return entry == null ? DEFAULT : entry;
    }

    private static Medium material(ServerLevel level, BlockPos p, BlockState state) {
        if (state.hasBlockEntity() || state.getDestroySpeed(level, p) < 0) return STOP;
        return lookup(state);
    }

    static boolean protectedBlock(ServerLevel level, BlockPos p, BlockState state) {
        var m = material(level, p, state);
        return m != null && !carves(m);
    }

    static Penetration.Kind kind(BlockState state) {
        var m = lookup(state);
        return m == null ? null : m.kind();
    }

    /** Bomb body for the penetration law, from the spec. */
    public static Penetration.Body body() {
        return Penetration.body(WeaponSpec.BUNKER.payload().article());
    }

    /** Bomb fully inside: in a void the sensor triggers once the bomb has entered completely, m. */
    public static double voidDepth() {
        return WeaponSpec.BUNKER.payload().article().length();
    }

    /**
     * Underground path from {@code from} along {@code dir} at {@code v} m/s: blocks on the path axis, bomb
     * position over time, and stopping point; {@code solid0} is solid material already behind it (replan after
     * loading). Reads ready chunks only: unready ends the path (detonate there). Medium length in a block equals
     * path axis length inside its collision shape (carpet, slab, stairs are not a full meter); the rest is void
     * or the fluid present. A data-map block without a shape (powder snow) is entirely medium.
     */
    public static Path plan(ServerLevel level, Vec3 from, Vec3 dir, double v, double solid0) {
        Penetration.Run run = new Penetration.Run(body(), v);
        List<Step> steps = new ArrayList<>();
        double s = 0, t = 0, solid = solid0, hollow = 0, depth = voidDepth();
        Path.End end = Path.End.LIMIT;
        while (s < MAX_PATH && steps.size() < 1200) {
            Vec3 at = from.add(dir.scale(s));
            BlockPos b = BlockPos.containing(at.add(dir.scale(1e-4)));
            if (!level.isInWorldBounds(b) || !(level.getWorldBorder().isWithinBounds(b) && level.getChunkSource().getChunkNow(b.getX() >> 4, b.getZ() >> 4) != null)) {
                end = Path.End.EDGE;
                break;
            }
            double len = Math.max(1e-4, exit(at, dir, b));
            BlockState state = level.getBlockState(b);
            FluidState fluid = state.getFluidState();
            Medium entry = material(level, b, state);
            VoxelShape shape = state.getCollisionShape(level, b);
            // Block medium: map entry (or other solid) over the axis length inside the shape; fluid in the remainder.
            double matter = entry != null && shape.isEmpty() ? len : Math.min(len, MaterialPath.inside(shape, b, at, dir, len));
            Medium medium = matter > 0 ? (entry != null ? entry : DEFAULT) : null;
            // Fluid without a map entry (modded) uses water density, not other solid material.
            Medium liquid = fluid.isEmpty() ? null : lookup(fluid.createLegacyBlock());
            if (liquid == null && !fluid.isEmpty()) liquid = WATER;
            double va = run.speed();
            if (va <= 0 || !Double.isFinite(va)) {
                // Speed exhausted (replan after loading on the last tick): stopped here.
                end = Path.End.REST;
                break;
            }
            if (medium != null) {
                hollow = 0;
                // Young consumes represented material; travel/time remain world distances.
                double materialWent = run.through(medium.kind(), medium.value(), matter * medium.thickness());
                double went = materialWent / medium.thickness();
                double vb = run.speed();
                s += went;
                t += went > 0 ? 2 * went / (va + vb) : 0;
                if (arms(medium)) solid += materialWent;
                va = vb;
                if (run.stopped()) {
                    steps.add(new Step(b, s, t, carves(medium), solid));
                    end = Path.End.REST;
                    break;
                }
            }
            double rest = len - matter;
            if (rest < GRAZE) rest = 0;
            if (rest > 0 && liquid != null) {
                hollow = 0;
                double went = run.through(liquid.kind(), liquid.value(), rest);
                double vb = run.speed();
                s += went;
                t += went > 0 ? 2 * went / (va + vb) : 0;
                if (run.stopped()) {
                    steps.add(new Step(b, s, t, medium != null && carves(medium), solid));
                    end = Path.End.REST;
                    break;
                }
            } else if (rest > 0) {
                run.gap();
                if (solid >= SENSOR_SOLID && hollow + rest >= depth) {
                    double went = depth - hollow;
                    s += went;
                    t += went / va;
                    steps.add(new Step(b, s, t, medium != null && carves(medium), solid));
                    end = Path.End.VOID;
                    break;
                }
                hollow += rest;
                s += rest;
                t += rest / va;
            }
            steps.add(new Step(b, s, t, medium != null && carves(medium), solid));
        }
        return new Path(List.copyOf(steps), s, t, end);
    }

    /** Whether to clear the medium block for the bore: solid yes; fluid (water, lava) and impenetrable no. */
    static boolean carves(Medium m) {
        return m.kind() != Penetration.Kind.FLUID && m.kind() != Penetration.Kind.STOP;
    }

    /**
     * Whether the medium arms the void sensor: solid and no softer than S {@value #SENSOR_SOFT}. Deceleration in
     * leaves, wool, and powder snow is tens of times weaker than in ground, so the deceleration-based sensor does
     * not treat them as obstacles (estimate).
     */
    static boolean arms(Medium m) {
        return m.kind() != Penetration.Kind.FLUID && m.kind() != Penetration.Kind.STOP && m.value() < SENSOR_SOFT;
    }

    /** Path length from {@code at} along {@code dir} until exiting block {@code b}, m. */
    private static double exit(Vec3 at, Vec3 dir, BlockPos b) {
        double best = Double.POSITIVE_INFINITY;
        best = Math.min(best, axis(at.x, dir.x, b.getX()));
        best = Math.min(best, axis(at.y, dir.y, b.getY()));
        best = Math.min(best, axis(at.z, dir.z, b.getZ()));
        return best;
    }

    private static double axis(double p, double d, int lo) {
        if (Math.abs(d) < 1e-9) return Double.POSITIVE_INFINITY;
        return ((d > 0 ? lo + 1 : lo) - p) / d;
    }
    /**
     * Path block: location, path length and time from entry to its end, whether solid (cleared for the bore).
     *
     * @param s path from entry to block end, m
     * @param t time from entry to block end, s
     * @param solid solid medium (fluid and void are not cleared for the bore)
     * @param armed solid material traversed by block end that arms the void sensor, m
     */
    public record Step(BlockPos pos, double s, double t, boolean solid, double armed) {}

    /**
     * Underground path.
     *
     * @param length entire path, m
     * @param seconds time until detonation, s
     * @param end how it ended
     */
    public record Path(List<Step> steps, double length, double seconds, End end) {
        static final Path EMPTY = new Path(List.of(), 0, 0, End.LIMIT);

        public enum End {
            /** Stopped. */
            REST,
            /** Void sensor. */
            VOID,
            /** Unready chunk or world edge. */
            EDGE,
            /** Longest path. */
            LIMIT
        }
    }
}
