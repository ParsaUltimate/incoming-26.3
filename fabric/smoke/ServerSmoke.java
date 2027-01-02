package ua.zentix.incoming;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import ua.zentix.incoming.strike.Loadout;

/** Loaded only by the isolated smoke harness. */
public final class ServerSmoke implements DedicatedServerModInitializer {
    private ServerPlayer shooter;
    private BlockPos target;
    private int stage;
    private BlockPos launcher;
    private long startTick;
    private boolean flew, denied;

    private void exercise(MinecraftServer server) {
        if (shooter == null || stage == 5) return;
        var world = shooter.level();
        var rockets = world.getEntities(Content.ROCKET, r -> true);
        var inventory = shooter.getInventory();
        if (stage == 0 && !denied && shooter.getCooldowns().isOnCooldown(shooter.getMainHandItem())) {
            if (!rockets.isEmpty() || FireGrad.available(inventory) != 80) throw new AssertionError("Unauthorized shot");
            System.out.println("INCOMING_SMOKE_DENIED");
            denied = true;
        } else if (stage == 0 && denied && !shooter.getCooldowns().isOnCooldown(shooter.getMainHandItem())) {
            // A client with a slow frame can process several cooldown ticks in one frame.
            // Signal the next click only after the server is ready to accept it.
            if (!rockets.isEmpty() || FireGrad.available(inventory) != 80) throw new AssertionError("Premature payment");
            System.out.println("INCOMING_SMOKE_COOLDOWN_EXPIRED");
            server.getGameRules().set(WorldRules.EVERYONE, true, server);
            server.getGameRules().set(WorldRules.SPREAD, 0, server);
            stage++;
        } else if (stage == 1 && !rockets.isEmpty()) {
            if (rockets.size() != 7 || FireGrad.available(inventory) != 73) throw new AssertionError("Salvo payment");
            var racks = world.getEntities(Content.TRAILER, e -> shooter.getUUID().equals(e.ownerId()));
            if (racks.size() != 1 || racks.getFirst().weapon() != ua.zentix.incoming.strike.WeaponType.ROCKET
                    || rockets.stream().map(GradRocket::position).distinct().count() != 7
                    || rockets.stream().anyMatch(e -> !e.isInvisible())) throw new AssertionError("Grad rail placement");
            System.out.println("INCOMING_SMOKE_RACK tubes=7");
            System.out.println("INCOMING_SMOKE_PAID");
            startTick = world.getGameTime();
            stage++;
        } else if (stage == 2) {
            flew |= rockets.stream().anyMatch(r -> !r.isInvisible() && r.distanceToSqr(shooter) > 100);
            if (rockets.isEmpty() && ConventionalBlasts.get(world).size() == 0) {
                boolean damaged = false;
                for (var pos : BlockPos.betweenClosed(target.offset(-4, -3, -3), target.offset(4, 0, 4))) {
                    damaged |= world.getBlockState(pos).isAir();
                }
                if (!flew || !damaged) throw new AssertionError("No flight or impact");
                System.out.println("INCOMING_SMOKE_IMPACT ticks=" + (world.getGameTime() - startTick));
                var order = Loadout.DEFAULT.withWeapon(ua.zentix.incoming.strike.WeaponType.ROCKET).withCount(4).withSpread(0);
                FireGrad.fire(shooter, shooter.getMainHandItem(), order, net.minecraft.world.phys.Vec3.atCenterOf(target));
                if (FireGrad.available(inventory) != 69) throw new AssertionError("Reserve four rockets");
                var source = server.createCommandSourceStack();
                server.getCommands().performPrefixedCommand(source, "incoming clear");
                if (FireGrad.available(inventory) != 72 || !world.getEntities(Content.TRAILER, e -> true).isEmpty())
                    throw new AssertionError("Expected three returned rounds and trailer cleanup");
                server.getCommands().performPrefixedCommand(source, "incoming clear");
                if (FireGrad.available(inventory) != 72) throw new AssertionError("Double refund");
                System.out.println("INCOMING_SMOKE_REFUND paid=4 returned=3 duplicate=false");
                server.getGameRules().set(WorldRules.NUCLEAR, true, server);
                server.getGameRules().set(WorldRules.DESTRUCTION, false, server);
                launcher = shooter.blockPosition().offset(4, 0, 0);
                world.setBlockAndUpdate(launcher, Content.LAUNCHER.defaultBlockState());
                var device = (Device) world.getBlockEntity(launcher);
                device.claim(shooter);
                var held = shooter.getMainHandItem();
                device.use(shooter, held);
                if (!device.load(Content.SHAHED.getDefaultInstance()) || !DeviceBlock.assign(shooter, held,
                        Loadout.DEFAULT.withWeapon(ua.zentix.incoming.strike.WeaponType.DRONE),
                        net.minecraft.world.phys.Vec3.atCenterOf(target))) throw new AssertionError("Launcher program");
                device.use(shooter, held);
                world.setBlockAndUpdate(launcher.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                stage++;
            }
        } else if (stage == 3) {
            if (!world.getEntities(Content.DRONE, r -> r.airborne()).isEmpty()) {
                if (((Device) world.getBlockEntity(launcher)).count() != 0) throw new AssertionError("Launcher payment");
                System.out.println("INCOMING_SMOKE_LAUNCHER linked=true signal=true stock=0");
                // The map test selects a cell relative to the pilot. Keep the cloud beyond the
                // 1 kt pressure shell (57.5 blocks), so knockback cannot move that reference.
                var cloud = target.offset(0, 0, 40);
                world.setBlockAndUpdate(cloud, Blocks.STONE.defaultBlockState());
                var testOrder = Loadout.DEFAULT.withNuke(new Loadout.Nuke(1, false, true));
                if (Orders.launch(world, net.minecraft.world.phys.Vec3.atCenterOf(cloud).add(0, 12, -12),
                        net.minecraft.world.phys.Vec3.atCenterOf(cloud), testOrder, shooter.getUUID(), shooter) == 0) {
                    throw new AssertionError("Test carrier launch failed");
                }
                world.setBlockAndUpdate(target.above(3), Blocks.STONE.defaultBlockState());
                shooter.getInventory().setItem(2, Content.LANCET.getDefaultInstance());
                server.getGameRules().set(WorldRules.SPREAD, 1, server);
                stage++;
            }
        } else if (stage == 4) {
            var aircraft = world.getEntities(Content.LOITER, e -> e.airborne());
            if (!aircraft.isEmpty()) {
                var point = net.minecraft.world.phys.Vec3.atCenterOf(target.above(3)).add(0, 0.5, 0);
                if (!aircraft.getFirst().aim().equals(point) || !shooter.getInventory().getItem(2).isEmpty()) {
                    throw new AssertionError("Map expected " + point + " got " + aircraft.getFirst().aim()
                            + " pilot=" + shooter.position() + " inventory=" + shooter.getInventory().getItem(2));
                }
                System.out.println("INCOMING_SMOKE_SURFACE " + point);
                server.getGameRules().set(WorldRules.SPREAD, 2, server);
                stage++;
            }
        }
    }

    @Override
    public void onInitializeServer() {
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("bomber-only"))) {
            new RangeProbe().registerBomber();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("course-only"))) {
            new RangeProbe().registerCourse();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("site-only"))) {
            new RangeProbe().registerSite();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("range-only"))) {
            new RangeProbe().register();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("weapons-only"))) {
            new WeaponsProbe().register();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("pressure-only"))) {
            new RangeProbe().registerPressure();
            return;
        }
        if (Files.exists(Path.of("incoming-smoke-only")) && Files.exists(Path.of("salvo-only"))) {
            new SalvoProbe().register();
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(ServerSmoke::check);
        if (Files.exists(Path.of("pair-only"))) {
            ServerLifecycleEvents.SERVER_STARTED.register(s -> {
                s.overworld().setChunkForced(0,0,true);
                s.overworld().setChunkForced(0,1,true);
            });
            new PairProbe().register();
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(this::exercise);
        ServerPlayConnectionEvents.JOIN.register((connection, sender, server) -> {
            connection.player.setItemInHand(InteractionHand.MAIN_HAND, Content.DESIGNATOR.getDefaultInstance());
            shooter = connection.player;
            var world = shooter.level();
            BlockPos base = new BlockPos(8, 245, 8);
            for (var pad : BlockPos.betweenClosed(base.offset(-16,0,-22), base.offset(16,0,6)))
                world.setBlockAndUpdate(pad, Blocks.STONE.defaultBlockState());
            shooter.teleportTo(base.getX() + 0.5, 246, base.getZ() + 0.5);
            target = base.offset(0, 2, 24);
            for (var pos : BlockPos.betweenClosed(target.offset(-4, -3, -3), target.offset(4, 0, 4))) {
                world.setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState());
            }
            world.setBlockAndUpdate(base.offset(5, 1, 12), Content.SAM.defaultBlockState());
            world.setBlockAndUpdate(base.offset(-5, 1, 12), Content.GRID.defaultBlockState());
            shooter.getInventory().setItem(1, new ItemStack(Content.GRAD_ROCKETS, 2));
            System.out.println("INCOMING_SMOKE_JOINED " + base);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((connection, server) -> server.halt(false));
    }

    private static void check(MinecraftServer server) {
        if (!Files.isRegularFile(Path.of("incoming-smoke-only"))) throw new IllegalStateException("Missing smoke marker");
        var item = Content.DESIGNATOR.getDefaultInstance();
        if (!Loadout.DEFAULT.equals(item.get(Content.LOADOUT))) throw new AssertionError("Default loadout");
        for (String name : new String[]{"strike_designator", "shahed_vanilla", "lancet_vanilla",
                "grad_rockets", "bunker_buster", "icbm_vanilla", "interceptor_vanilla",
                "nuclear_warhead", "cruise_missile_vanilla", "sam_vanilla", "substation", "fixed_launcher_vanilla"}) {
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
            if (Files.exists(Path.of("await-client"))) return;
        } else {
            server.getGameRules().set(WorldRules.SALVO, 7, server);
            if (!level.setBlockAndUpdate(pos, trinitite.defaultBlockState())) throw new AssertionError("Placement");
            System.out.println("INCOMING_SMOKE_PLACED");
        }
        server.halt(false);
    }
}
