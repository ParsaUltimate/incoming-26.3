package ua.zentix.incoming;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.strike.Loadout;

import java.util.List;
import java.util.function.Function;

import static ua.zentix.incoming.Incoming.id;

public final class Content {
    private Content() {}
    private static final int MAX_LINKS = 16;
    private static final ResourceKey<EntityType<?>> TRAILER_KEY = ResourceKey.create(Registries.ENTITY_TYPE, id("launcher"));
    public static final EntityType<ua.zentix.incoming.entity.LauncherEntity> TRAILER = Registry.register(
            BuiltInRegistries.ENTITY_TYPE, TRAILER_KEY, EntityType.Builder.<ua.zentix.incoming.entity.LauncherEntity>of(
                    ua.zentix.incoming.entity.LauncherEntity::new, MobCategory.MISC).sized(3.2f, 2.4f)
                    .clientTrackingRange(16).updateInterval(20).fireImmune().noSummon().build(TRAILER_KEY));
    private static final ResourceKey<EntityType<?>> ROCKET_KEY = ResourceKey.create(Registries.ENTITY_TYPE, id("rocket"));
    public static final EntityType<GradRocket> ROCKET = Registry.register(BuiltInRegistries.ENTITY_TYPE, ROCKET_KEY,
            EntityType.Builder.<GradRocket>of(GradRocket::new, MobCategory.MISC).sized(0.5f, 0.5f)
                    .clientTrackingRange(20).updateInterval(1).fireImmune().noSummon().build(ROCKET_KEY));

    public static final EntityType<Strike> DRONE = flight("drone", 1.6f, 0.6f, 20);
    public static final EntityType<Strike> MISSILE = flight("cruise_missile", 0.8f, 0.8f, 24);
    public static final EntityType<Strike> LOITER = flight("loiter", 0.67f, 0.33f, 20);
    public static final EntityType<Strike> BOMBER = flight("bomber", 6, 1.5f, 32);
    public static final EntityType<Strike> BOMB = flight("bunker_buster", 0.8f, 0.8f, 24);
    public static final EntityType<Strike> BALLISTIC = flight("icbm", 2, 2, 32);
    public static final EntityType<Strike> SAM_SHOT = flight("interceptor", 0.5f, 0.5f, 24);
    public static final EntityType<Strike> BURST = flight("burst", 1, 1, 32);

    private static EntityType<Strike> flight(String name, float width, float height, int range) {
        var key = ResourceKey.create(Registries.ENTITY_TYPE, id(name));
        return Registry.register(BuiltInRegistries.ENTITY_TYPE, key,
                EntityType.Builder.<Strike>of(Strike::new, MobCategory.MISC).sized(width, height)
                        .clientTrackingRange(range).updateInterval(1).fireImmune().noSummon().build(key));
    }

    public static final DataComponentType<Loadout> LOADOUT = Registry.register(
            BuiltInRegistries.DATA_COMPONENT_TYPE, id("loadout"), DataComponentType.<Loadout>builder()
                    .persistent(Loadout.CODEC).networkSynchronized(Loadout.STREAM_CODEC).build());
    public static final DataComponentType<Integer> ROUNDS = Registry.register(
            BuiltInRegistries.DATA_COMPONENT_TYPE, id("rounds"), DataComponentType.<Integer>builder()
                    .persistent(Codec.intRange(1, Integer.MAX_VALUE)).networkSynchronized(ByteBufCodecs.VAR_INT).build());
    public static final DataComponentType<List<GlobalPos>> LAUNCHERS = Registry.register(
            BuiltInRegistries.DATA_COMPONENT_TYPE, id("launchers"), DataComponentType.<List<GlobalPos>>builder()
                    .persistent(GlobalPos.CODEC.sizeLimitedListOf(MAX_LINKS))
                    .networkSynchronized(GlobalPos.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_LINKS))).build());

    public static final Item DESIGNATOR = item("strike_designator", p ->
            new DesignatorItem(p.stacksTo(1).rarity(Rarity.EPIC).component(LOADOUT, Loadout.DEFAULT)));
    public static final Item GEIGER_COUNTER = item("geiger_counter", p -> new Item(p.stacksTo(1)));
    public static final Item INTERCEPTOR = munition("interceptor", 16, Rarity.COMMON);
    public static final Item SHAHED = munition("shahed", 16, Rarity.COMMON);
    public static final Item LANCET = munition("lancet", 16, Rarity.COMMON);
    public static final Item CRUISE_MISSILE = munition("cruise_missile", 16, Rarity.UNCOMMON);
    public static final Item GRAD_ROCKETS = munition("grad_rockets", 16, Rarity.COMMON);
    public static final Item BUNKER_BUSTER = munition("bunker_buster", 16, Rarity.RARE);
    public static final Item ICBM = munition("icbm", 1, Rarity.EPIC);
    public static final Item NUCLEAR_WARHEAD = munition("nuclear_warhead", 1, Rarity.EPIC);

    private static Item munition(String name, int size, Rarity rarity) {
        return item(name, p -> new Item(p.stacksTo(size).rarity(rarity)));
    }

    private static Item item(String name, Function<Item.Properties, Item> factory) {
        var key = ResourceKey.create(Registries.ITEM, id(name));
        return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(new Item.Properties().setId(key)));
    }

    static final DeviceBlock SAM = device("sam", DeviceBlock.Radar::new);
    static final DeviceBlock LAUNCHER = device("fixed_launcher", DeviceBlock.Launcher::new);
    static final DeviceBlock GRID = device("substation", DeviceBlock.Station::new);

    private static DeviceBlock device(String name, Function<BlockBehaviour.Properties, DeviceBlock> factory) {
        var key = ResourceKey.create(Registries.BLOCK, id(name));
        var block = factory.apply(BlockBehaviour.Properties.of().setId(key).mapColor(MapColor.METAL)
                .strength(4, 12).requiresCorrectToolForDrops().sound(SoundType.METAL).noOcclusion());
        Registry.register(BuiltInRegistries.BLOCK, key, block);
        item(name, p -> new BlockItem(block, p.useBlockDescriptionPrefix()));
        return block;
    }

    public static final SimpleParticleType SMOKE = effect("smoke");
    public static final SimpleParticleType FIRE = effect("fire");
    public static final SimpleParticleType SPARK = effect("spark");
    public static final SimpleParticleType FLASH = effect("flash");
    public static final SimpleParticleType RING = effect("ring");
    public static final SimpleParticleType FIREBALL = effect("fireball");

    private static SimpleParticleType effect(String name) {
        return Registry.register(BuiltInRegistries.PARTICLE_TYPE, id(name), FabricParticleTypes.simple(false));
    }

    static void initialize() {
        DeviceBlock.initialize();
        var key = ResourceKey.create(Registries.BLOCK, id("trinitite"));
        var glass = Registry.register(BuiltInRegistries.BLOCK, key, new Block(BlockBehaviour.Properties.of()
                .setId(key).mapColor(MapColor.COLOR_GREEN).strength(1.5f, 6.0f)
                .requiresCorrectToolForDrops().sound(SoundType.GLASS)));
        Item trinitite = item("trinitite", p -> new BlockItem(glass, p.useBlockDescriptionPrefix()));
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, id("main"));
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, tab, FabricCreativeModeTab.builder()
                .title(Component.translatable("itemGroup.incoming")).icon(DESIGNATOR::getDefaultInstance).build());
        var entries = List.of(DESIGNATOR, GEIGER_COUNTER, trinitite, SHAHED, LANCET, CRUISE_MISSILE,
                GRAD_ROCKETS, BUNKER_BUSTER, ICBM, NUCLEAR_WARHEAD, INTERCEPTOR, SAM.asItem(), LAUNCHER.asItem(), GRID.asItem());
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> entries.reversed().forEach(output::prepend));
        ModSounds.initialize();
        effect("none");
    }
}
