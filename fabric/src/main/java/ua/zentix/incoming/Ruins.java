package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import ua.zentix.incoming.nuclear.model.Fragility;
import ua.zentix.incoming.nuclear.model.PulseIgnition;
import ua.zentix.incoming.nuclear.world.BlockResponse;
import ua.zentix.incoming.registry.ModTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.nuclear.model.HobBlast;
import ua.zentix.incoming.nuclear.model.ThermalModel;

/** Process only ready terrain. Each work item resumes at the next unvisited column. */
final class Ruins {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private Ruins() {}

    static int process(ServerLevel w, NuclearHistory.Event e, NuclearHistory.ChunkWork task) {
        var source = w.getChunkSource();
        var chunk = source.getChunkNow(task.x,task.z);
        if (chunk == null) return 0;
        int work = 0;
        for (int i = 0; i < 12 && task.column < 256 && work < 24; i++) {
            int index = task.column;
            int x = (task.x << 4) + (index & 15), z = (task.z << 4) + (index >> 4);
            double distance = Math.hypot(x - e.at.getX(), z - e.at.getZ());
            // A one-block halo avoids synchronous neighbor loads at the edge of a live area.
            if (distance <= e.extent) {
                for (int cx = (x-1)>>4; cx <= (x+1)>>4; cx++)
                    for (int cz = (z-1)>>4; cz <= (z+1)>>4; cz++)
                        if (source.getChunkNow(cx,cz) == null) return work;
            }
            task.column++;
            work++;
            if (distance > e.extent) continue;
            int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x & 15,z & 15);
            var surface = new BlockPos(x,top,z);
            if (!w.isInWorldBounds(surface) || !w.getWorldBorder().isWithinBounds(surface)) continue;
            if (distance < e.radius) {
                int floor = e.at.getY() - (int) Math.ceil(CraterModel.bowl(distance,e.radius,e.depth));
                int ceiling = Math.min(top,e.at.getY()+e.depth);
                if (floor > ceiling) continue;
                for (int y = ceiling; y >= Math.max(floor,w.getMinY()); --y) {
                    var pos = new BlockPos(x,y,z);
                    var state = chunk.getBlockState(pos);
                    if (state.isAir()) continue;
                    if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) break;
                    float strength = state.getDestroySpeed(w,pos);
                    if (strength < 0 || strength >= 50) break;
                    var block = y == floor ? BuiltInRegistries.BLOCK.getValue(Incoming.id("trinitite")) : Blocks.AIR;
                    w.setBlock(pos,block.defaultBlockState(),FLAGS);
                    work++;
                }
                continue;
            }
            work += pressureColumn(w, chunk, e, surface, distance);
        }
        return work;
    }

    /** Work down exposed structures. Stop at ground, shielding, liquid or a protected inventory.
     * Use the same column seed all along a trunk so its segments fall together. */
    private static int pressureColumn(ServerLevel w, LevelChunk chunk, NuclearHistory.Event event, BlockPos top, double range) {
        double pressure = HobBlast.psi(Math.max(1, range), event.air ? 24 : 0, event.kt);
        double visibility = w.isThundering() ? ThermalModel.VISIBILITY_THUNDER :
                w.isRaining() ? ThermalModel.VISIBILITY_RAIN : ThermalModel.VISIBILITY_CLEAR;
        double q = ThermalModel.fluenceCalPerCm2(Math.hypot(range, top.getY() - event.at.getY()),
                event.kt, !event.air, visibility);
        int column = Mth.murmurHash3Mixer(Long.hashCode(top.atY(0).asLong()));
        int work = 0;
        for (int drop = 0; drop < 64 && top.getY() - drop >= w.getMinY(); drop++) {
            var pos = top.below(drop);
            var state = chunk.getBlockState(pos);
            if (state.isAir()) continue;
            if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) break;
            var response = BlockResponse.of(state);
            int seed = Mth.murmurHash3Mixer(Long.hashCode(pos.asLong()));
            if (response.kind() == BlockResponse.Kind.NONE) break;
            if (response.kind() == BlockResponse.Kind.GROUND) {
                if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK)) {
                    boolean stripped = Fragility.hit(pressure, 8, 0.25, noise(column));
                    if (stripped || Fragility.hit(q, 15, 0.35, noise(seed ^ 7))) {
                        Block bare = stripped ? (Math.floorMod(seed, 3) == 0 ? Blocks.DIRT : Blocks.COARSE_DIRT)
                                : Fragility.hit(q, 30, 0.45, noise(seed ^ 19)) ? Blocks.PODZOL : Blocks.DIRT;
                        w.setBlock(pos, bare.defaultBlockState(), FLAGS);
                        work++;
                    }
                }
                if (event.radius > 0 && Math.abs(pos.getY() - event.at.getY()) < 4 && state.isSolidRender()) {
                    int rim = (int) Math.round(CraterModel.rim(range, event.radius, event.depth));
                    for (int n = 1; n <= rim && pos.getY() + n <= w.getMaxY(); n++) {
                        if (!chunk.getBlockState(pos.above(n)).isAir()) break;
                        w.setBlock(pos.above(n), Blocks.COARSE_DIRT.defaultBlockState(), FLAGS);
                        work++;
                    }
                }
                break;
            }
            boolean tree = response.kind() == BlockResponse.Kind.LOG;
            boolean breaks = tree ? (state.is(ModTags.NUKE_CONIFERS) ? event.conifer : event.deciduous)
                    .falls(pressure, noise(column)) : response.breaksAt(pressure, seed);
            if (breaks || state.is(ModTags.NUKE_PLANTS) && Fragility.hit(q, 6, 0.4, noise(seed))) {
                w.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                work++;
                continue;
            }
            if (Strike.fires(w) && !w.isRainingAt(pos.above())) {
                boolean kindling = state.is(ModTags.PULSE_DRY) || state.is(ModTags.PULSE_PAPER) || state.is(ModTags.PULSE_FABRIC);
                double chance = kindling ? PulseIgnition.share(q, FuelPulse.fuel(state), event.kt) :
                        (tree || state.is(BlockTags.PLANKS)) && q > ThermalModel.ignite(event.kt) ? 0.125 : 0;
                if (chance > (Integer.toUnsignedLong(seed) + 0.5) / 4294967296.0 && FuelFires.igniteIn(w, pos.above())) work++;
            }
            break;
        }
        return work;
    }

    private static double noise(int seed) {
        return Fragility.inverse((Integer.toUnsignedLong(seed) + 0.5) / 4294967296.0);
    }
}
