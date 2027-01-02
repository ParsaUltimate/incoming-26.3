package ua.zentix.incoming;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** No separate item for a dark lamp. Both states share the vanilla loot table. */
final class GridLights {
    static final Map<Block, Block> PAIRS = new IdentityHashMap<>();
    private static final Map<Block, Block> ORIGINAL = new IdentityHashMap<>();

    private GridLights() {}

    static void initialize() {
        for (var block : new Block[]{Blocks.GLOWSTONE, Blocks.SEA_LANTERN, Blocks.SHROOMLIGHT}) pair(block, Block::new);
        for (var block : new Block[]{Blocks.OCHRE_FROGLIGHT, Blocks.VERDANT_FROGLIGHT, Blocks.PEARLESCENT_FROGLIGHT}) {
            pair(block, p -> new RotatedPillarBlock(p) {});
        }
        pair(Blocks.LANTERN, p -> new LanternBlock(p) {});
        pair(Blocks.SOUL_LANTERN, p -> new LanternBlock(p) {});
        pair(Blocks.END_ROD, p -> new EndRodBlock(p) {
            @Override public void animateTick(BlockState state, net.minecraft.world.level.Level world,
                    net.minecraft.core.BlockPos pos, net.minecraft.util.RandomSource random) {}
        });
        pair(Blocks.LIGHT, p -> new LightBlock(p) {});
        pair(Blocks.REDSTONE_LAMP, Lamp::new);
        for (var bulb : Blocks.COPPER_BULB.asList()) pair(bulb, Bulb::new);
    }

    private static void pair(Block on, Function<BlockBehaviour.Properties, Block> factory) {
        var key = ResourceKey.create(Registries.BLOCK, Incoming.id("unlit_" + BuiltInRegistries.BLOCK.getKey(on).getPath()));
        var off = factory.apply(BlockBehaviour.Properties.ofFullCopy(on).setId(key)
                .overrideLootTable(on.getLootTable()).lightLevel(state -> 0));
        Registry.register(BuiltInRegistries.BLOCK, key, off);
        PAIRS.put(on, off);
        ORIGINAL.put(off, on);
    }

    static boolean isDark(BlockState state) { return ORIGINAL.containsKey(state.getBlock()); }
    static boolean isLamp(BlockState state) { return PAIRS.containsKey(state.getBlock()); }

    static BlockState toward(BlockState state, boolean dark) {
        var block = (dark ? PAIRS : ORIGINAL).get(state.getBlock());
        return block == null ? null : block.withPropertiesOf(state);
    }

    private static class Lamp extends Block {
        Lamp(Properties properties) { super(properties); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.LIT);
        }
    }

    private static final class Bulb extends Lamp {
        Bulb(Properties properties) { super(properties); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(BlockStateProperties.POWERED);
        }
        @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }
        @Override protected int getAnalogOutputSignal(BlockState state, net.minecraft.world.level.Level level,
                net.minecraft.core.BlockPos pos, net.minecraft.core.Direction side) {
            return state.getValue(BlockStateProperties.LIT) ? 15 : 0;
        }
    }
}
