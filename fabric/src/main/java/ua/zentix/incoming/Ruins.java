package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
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
            var material = chunk.getBlockState(surface);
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
            if (material.hasBlockEntity() || !material.getFluidState().isEmpty() || material.isAir()) continue;
            float strength = material.getDestroySpeed(w,surface);
            if (strength < 0 || strength >= 50) continue;
            double height = e.air ? 24 : 0;
            double pressure = HobBlast.psi(Math.max(1,distance),height,e.kt);
            boolean wood = material.is(BlockTags.LOGS) || material.is(BlockTags.PLANKS);
            if (pressure > 2 && (material.is(BlockTags.LEAVES) || material.is(Blocks.GLASS)
                    || material.is(Blocks.GLASS_PANE) || material.is(Blocks.TORCH))) {
                w.setBlock(surface, Blocks.AIR.defaultBlockState(), FLAGS);
                work++;
            } else if (wood && Strike.fires(w) && w.getRandom().nextInt(8) == 0
                    && ThermalModel.fluenceCalPerCm2(Math.hypot(distance,height), e.kt,!e.air,
                    w.isRaining() ? ThermalModel.VISIBILITY_RAIN : ThermalModel.VISIBILITY_CLEAR) > ThermalModel.ignite(e.kt)) {
                if (w.isEmptyBlock(surface.above())) w.setBlockAndUpdate(surface.above(),Blocks.FIRE.defaultBlockState());
                work++;
            } else if (e.radius > 0 && Math.abs(top - e.at.getY()) < 4 && material.isSolidRender()) {
                int rim = (int) Math.round(CraterModel.rim(distance,e.radius,e.depth));
                for (int n = 1; n <= rim; n++) {
                    if (!w.isEmptyBlock(surface.above(n))) break;
                    w.setBlock(surface.above(n), Blocks.COARSE_DIRT.defaultBlockState(),FLAGS);
                    work++;
                }
            }
        }
        return work;
    }
}
