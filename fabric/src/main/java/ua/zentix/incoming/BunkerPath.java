package ua.zentix.incoming;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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

/** Adapt the reference material map to the current Fabric block registry and block tags. */
final class BunkerPath {
    private record Medium(Penetration.Kind kind, double value, double thickness) {}
    private static final Medium DEFAULT = new Medium(Penetration.Kind.ROCK, 1, 1);
    private static final Map<Identifier, Medium> BLOCKS = new HashMap<>();
    private static final Map<TagKey<Block>, Medium> TAGS = new LinkedHashMap<>();
    private static final Vec3 DOWN = new Vec3(0,-1,0);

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
                        data.has("thickness") ? data.get("thickness").getAsDouble() : 1);
                if (key.startsWith("#")) TAGS.put(TagKey.create(Registries.BLOCK,Identifier.parse(key.substring(1))), medium);
                else BLOCKS.put(Identifier.parse(key),medium);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read Incoming block material table",ex);
        }
    }

    private static Medium lookup(BlockState state) {
        var direct = BLOCKS.get(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        if (direct != null) return direct;
        for (var entry : TAGS.entrySet()) if (state.is(entry.getKey())) return entry.getValue();
        return DEFAULT;
    }

    static Vec3 resolve(ServerLevel w, Vec3 at, Strike bomb) {
        var article = WeaponSpec.BUNKER.payload().article();
        var run = new Penetration.Run(Penetration.body(article), article.impact().speed());
        BlockPos pos = BlockPos.containing(at.add(0,-0.001,0));
        Vec3 end = at;
        for (int n = 0; n < 64 && w.isInWorldBounds(pos) && !run.stopped(); n++, pos = pos.below()) {
            var state = w.getBlockState(pos);
            if (state.hasBlockEntity() || state.getDestroySpeed(w,pos) < 0) break;
            if (state.isAir()) {
                if (n > 0) break;
                run.gap();
                continue;
            }
            var material = lookup(state);
            if (material.kind == Penetration.Kind.STOP) break;
            double y = Math.min(at.y, pos.getY() + 1.0);
            double length = state.getFluidState().isEmpty()
                    ? MaterialPath.inside(state.getCollisionShape(w,pos),pos,new Vec3(at.x,y,at.z),DOWN,y-pos.getY())
                    : y - pos.getY();
            if (length <= 0) { run.gap(); continue; }
            run.through(material.kind,material.value,length * material.thickness);
            end = Vec3.atCenterOf(pos);
            if (!run.stopped() && w.getGameRules().get(WorldRules.DESTRUCTION) && state.getFluidState().isEmpty())
                w.destroyBlock(pos,false,bomb,512);
        }
        return end;
    }
}
