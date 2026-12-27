package ua.zentix.incoming;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import ua.zentix.incoming.strike.Loadout;

/** Loaded only by the isolated smoke harness. */
public final class ServerSmoke implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        ServerLifecycleEvents.SERVER_STARTED.register(ServerSmoke::check);
    }

    private static void check(MinecraftServer server) {
        if (!Files.isRegularFile(Path.of("incoming-smoke-only"))) throw new IllegalStateException("Missing smoke marker");
        var item = Content.DESIGNATOR.getDefaultInstance();
        if (!Loadout.DEFAULT.equals(item.get(Content.LOADOUT))) throw new AssertionError("Default loadout");
        for (String name : new String[]{"strike_designator", "shahed_vanilla", "lancet_vanilla",
                "grad_rockets", "bunker_buster", "icbm_vanilla", "interceptor_vanilla",
                "nuclear_warhead", "cruise_missile_vanilla"}) {
            if (server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, Incoming.id(name))).isEmpty()) {
                throw new AssertionError("Missing recipe " + name);
            }
        }
        var level = server.overworld();
        var pos = new BlockPos(0, 128, 0);
        var trinitite = BuiltInRegistries.BLOCK.getValue(Incoming.id("trinitite"));
        if (trinitite == null || trinitite == Blocks.AIR) throw new AssertionError("Missing trinitite");
        if (Files.exists(Path.of("verify-reload"))) {
            if (WorldRules.read(server.getGameRules()).maxSalvo() != 7) throw new AssertionError("Lost rule");
            if (level.getBlockState(pos).getBlock() != trinitite) throw new AssertionError("Trinitite lost");
            System.out.println("INCOMING_SMOKE_RELOADED");
        } else {
            server.getGameRules().set(WorldRules.SALVO, 7, server);
            if (!level.setBlockAndUpdate(pos, trinitite.defaultBlockState())) throw new AssertionError("Placement");
            System.out.println("INCOMING_SMOKE_PLACED");
        }
        server.halt(false);
    }
}
