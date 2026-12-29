package ua.zentix.incoming;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Real server physics in a disposable test range. */
final class WeaponsProbe {
    private final List<WeaponType> weapons = List.of(WeaponType.DRONE, WeaponType.MISSILE,
            WeaponType.LOITER, WeaponType.BUNKER, WeaponType.NUKE);
    private final Vec3 from = new Vec3(8.5, 214, 0.5);
    private final Vec3 point = new Vec3(8.5, 201, 24.5);
    private final UUID owner = UUID.randomUUID();
    private int index, tick, launchTick, defenseTicks;
    private boolean tracked, down;
    private final BlockPos radar = new BlockPos(8, 201, 0);
    private final BlockPos station = new BlockPos(5, 205, 4);
    private final BlockPos lamp = station.east(2);
    private boolean released, flying;

    void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var world = server.overworld();
            for (int x = -2; x <= 3; x++) {
                for (int z = -2; z <= 4; z++) world.setChunkForced(x, z, true);
            }
            server.getGameRules().set(WorldRules.LOITER, 2, server);
            server.getGameRules().set(WorldRules.FLIGHT, 200, server);
        });
        ServerTickEvents.END_SERVER_TICK.register(this::step);
    }

    private void step(MinecraftServer server) {
        var w = server.overworld();
        if (++tick > 1400) throw new AssertionError("Weapons timeout, stage " + index);
        if (index == weapons.size()) return;
        if (!FireGrad.loaded(w, from, point, 32) || !w.isPositionEntityTicking(BlockPos.containing(point))) return;
        if (defenseTicks < 110) {
            devices(server, w);
            return;
        }
        var kind = weapons.get(index);
        var glass = BlockPos.betweenClosed(new BlockPos(3, 191, 19), new BlockPos(13, 200, 29));
        if (launchTick == 0) {
            for (var pos : glass) w.setBlockAndUpdate(pos, (kind == WeaponType.NUKE && pos.getY() < 199
                    ? Blocks.STONE : Blocks.GLASS).defaultBlockState());
            var order = Loadout.DEFAULT.withWeapon(kind).withNuke(new Loadout.Nuke(1, false));
            if (kind == WeaponType.NUKE) {
                if (Orders.launch(w, from, point, order, owner, null) != 0) throw new AssertionError("Disabled nuke");
                server.getGameRules().set(WorldRules.NUCLEAR, true, server);
            }
            if (Orders.launch(w, from, point, order, owner, null) == 0) throw new AssertionError("Launch " + kind);
            launchTick = tick;
            return;
        }
        var type = switch (kind) {
            case DRONE -> Content.DRONE;
            case MISSILE -> Content.MISSILE;
            case LOITER -> Content.LOITER;
            case BUNKER -> Content.BOMBER;
            case NUKE -> Content.BALLISTIC;
            default -> throw new AssertionError();
        };
        var projectiles = w.getEntities(type, r -> true);
        flying |= projectiles.stream().anyMatch(e -> e.airborne() && owner.equals(e.owner()));
        var bombs = w.getEntities(Content.BOMB, e -> true);
        released |= !bombs.isEmpty();
        if (!projectiles.isEmpty() || !bombs.isEmpty()) return;
        if (!flying || kind == WeaponType.BUNKER && !released) throw new AssertionError("No flight " + kind);
        if (kind == WeaponType.NUKE) {
            var bursts = w.getEntities(Content.BURST, b -> b.yieldKt() == 1);
            if (bursts.size() != 1) throw new AssertionError("Missing burst");
            if (bursts.getFirst().flightAge() < 80) return;
        }
        int removed = 0, melted = 0;
        var trinitite = BuiltInRegistries.BLOCK.getValue(Incoming.id("trinitite"));
        for (var pos : glass) {
            var block = w.getBlockState(pos);
            if (block.isAir()) removed++;
            if (block.is(trinitite)) melted++;
        }
        if (removed == 0 || kind == WeaponType.NUKE && melted == 0) throw new AssertionError("No damage " + kind);
        System.out.println("INCOMING_WEAPONS_" + kind + " ticks=" + (tick - launchTick)
                + " removed=" + removed + " trinitite=" + melted);
        launchTick = 0;
        flying = false;
        if (++index == weapons.size()) {
            var source = server.createCommandSourceStack().withPosition(from);
            server.getCommands().performPrefixedCommand(source, "incoming salvo shahed 2 0 at 8 201 24");
            if (w.getEntities(Content.DRONE, r -> true).size() != 2) throw new AssertionError("Command salvo");
            server.getCommands().performPrefixedCommand(source, "incoming clear");
            if (!w.getEntities(Content.DRONE, r -> true).isEmpty() || !w.getEntities(Content.BURST, r -> true).isEmpty()) {
                throw new AssertionError("Command clear");
            }
            System.out.println("INCOMING_WEAPONS_COMMANDS queued=2 cleared=true");
            verifyKeys(server, w);
            System.out.println("INCOMING_WEAPONS_COMPLETE");
            server.halt(false);
        }
    }

    private void devices(MinecraftServer server, net.minecraft.server.level.ServerLevel w) {
        if (++defenseTicks == 1) {
            w.setBlockAndUpdate(radar, Content.SAM.defaultBlockState());
            var sam = (Device) w.getBlockEntity(radar);
            var rest = net.minecraft.world.level.block.entity.HopperBlockEntity.addItem(null, sam,
                    Content.INTERCEPTOR.getDefaultInstance(), net.minecraft.core.Direction.DOWN);
            var wrong = net.minecraft.world.level.block.entity.HopperBlockEntity.addItem(null, sam,
                    Content.SHAHED.getDefaultInstance(), net.minecraft.core.Direction.DOWN);
            if (!rest.isEmpty() || wrong.isEmpty() || sam.count() != 1 || sam.onRails() != 0) throw new AssertionError("SAM stock");
            server.getGameRules().set(WorldRules.RELOAD, 0, server);
            if (sam.canTakeItemThroughFace(0, sam.getItem(0), net.minecraft.core.Direction.DOWN)) {
                throw new AssertionError("SAM allowed hopper extraction");
            }
            System.out.println("INCOMING_WEAPONS_HOPPER loaded=1 wrongRejected=true extraction=false");
            var order = Loadout.DEFAULT.withWeapon(WeaponType.LOITER);
            if (Orders.launch(w, from.add(0, 36, 0), point, order, owner, null) == 0) throw new AssertionError("Threat");
            w.setBlockAndUpdate(station, Content.GRID.defaultBlockState());
            w.setBlockAndUpdate(lamp.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            w.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(
                    net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true));
            server.getGameRules().set(WorldRules.OUTAGE, 60, server);
            Device.blackout(w, Vec3.atCenterOf(station), 12);
        }
        tracked |= !w.getEntities(Content.SAM_SHOT, r -> true).isEmpty();
        boolean powered = w.getBlockState(station).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED);
        boolean lit = w.getBlockState(lamp).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT);
        down |= !powered && !lit;
        if (defenseTicks == 3 && ((Device) w.getBlockEntity(radar)).onRails() != 1) {
            throw new AssertionError("SAM did not load a rail");
        }
        if (defenseTicks == 40) {
            if (!tracked || !w.getEntities(Content.LOITER, r -> true).isEmpty()
                    || !w.getEntities(Content.SAM_SHOT, r -> true).isEmpty() || ((Device) w.getBlockEntity(radar)).count() != 0) {
                throw new AssertionError("Interception failed");
            }
            System.out.println("INCOMING_WEAPONS_INTERCEPT spent=1 remaining=0");
            var sam = (Device) w.getBlockEntity(radar);
            server.getGameRules().set(WorldRules.RELOAD, 1, server);
            server.getGameRules().set(WorldRules.RAILS, 2, server);
            for (int i = 0; i < 32; i++) if (!sam.load(Content.INTERCEPTOR.getDefaultInstance())) {
                throw new AssertionError("SAM slot capacity " + i);
            }
            if (sam.load(Content.INTERCEPTOR.getDefaultInstance())) throw new AssertionError("Overfilled stock");
        }
        if (defenseTicks == 55 || defenseTicks == 65 || defenseTicks == 105) {
            var sam = (Device) w.getBlockEntity(radar);
            int expected = defenseTicks == 55 ? 0 : defenseTicks == 65 ? 1 : 2;
            if (sam.count() != 32 || sam.onRails() != expected) throw new AssertionError("Reload at " + defenseTicks);
            if (defenseTicks == 105) System.out.println("INCOMING_WEAPONS_RELOAD rails=2 stored=30");
        }
        if (defenseTicks == 110) {
            if (!down || !powered || !lit) throw new AssertionError("Power transition failed");
            System.out.println("INCOMING_WEAPONS_GRID down=true restored=true");
            for (var pos : List.of(radar, station, lamp, lamp.below())) w.removeBlock(pos, false);
        }
    }

    private void verifyKeys(MinecraftServer server, net.minecraft.server.level.ServerLevel w) {
        var owner = net.fabricmc.fabric.api.entity.FakePlayer.get(w,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "OperatorA"));
        var friend = net.fabricmc.fabric.api.entity.FakePlayer.get(w,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "OperatorB"));
        owner.snapTo(from);
        friend.snapTo(from.add(32, 0, 0));
        var order = Loadout.DEFAULT.withNuke(new Loadout.Nuke(2, true, true));
        var held = Content.DESIGNATOR.getDefaultInstance();
        held.set(Content.LOADOUT, order);
        var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        owner.setItemInHand(hand, held);
        owner.getInventory().setItem(1, Content.CRUISE_MISSILE.getDefaultInstance());
        owner.getInventory().setItem(2, Content.NUCLEAR_WARHEAD.getDefaultInstance());
        var keys = new SecondKey.Queue();
        server.getGameRules().set(WorldRules.EVERYONE, true, server);
        server.getGameRules().set(WorldRules.OPS_ONLY, false, server);
        keys.offer(owner, point, order, hand, List.of(owner, friend));
        if (keys.confirm(owner) || keys.confirm(friend)) throw new AssertionError("Invalid confirmation");
        friend.snapTo(from.add(2, 0, 0));
        held.set(Content.LOADOUT, Loadout.DEFAULT);
        if (keys.confirm(friend)) throw new AssertionError("Changed order");
        held.set(Content.LOADOUT, order);
        keys.offer(owner, point, order, hand, List.of(owner, friend));
        if (!keys.confirm(friend) || keys.confirm(friend)) throw new AssertionError("Second key not single-use");
        var shots = w.getEntities(Content.MISSILE, e -> e.isInvisible() && e.yieldKt() == 2 && e.airBurst());
        if (shots.size() != 1 || shots.getFirst().flightAge() > -1800)
            throw new AssertionError("Missing warning delay or nuclear order");
        if (!owner.isCreative() && (!owner.getInventory().getItem(1).isEmpty() || !owner.getInventory().getItem(2).isEmpty()))
            throw new AssertionError("Missing payment");
        shots.getFirst().discard();
        var lancet = Strike.queue(w, from, point, Loadout.DEFAULT.withWeapon(WeaponType.LOITER), owner.getUUID(), 0);
        if (!w.addFreshEntity(lancet)) throw new AssertionError("No Lancet");
        friend.setItemInHand(hand, Content.DESIGNATOR.getDefaultInstance());
        owner.getCooldowns().removeCooldown(owner.getCooldowns().getCooldownGroup(held));
        var subject = new net.minecraft.world.entity.decoration.ArmorStand(w, from.x, from.y, from.z + 8);
        if (!w.addFreshEntity(subject)) throw new AssertionError("Missing moving target");
        lancet.sight(subject.getUUID());
        var forward = new CameraLink(lancet.getId(), 0, 0);
        forward.receive(friend);
        lancet.follow(w, owner);
        if (!point.equals(lancet.aim())) throw new AssertionError("Foreign view");
        forward.receive(owner);
        lancet.follow(w, owner);
        Vec3 seen = subject.getBoundingBox().getCenter();
        if (!seen.equals(lancet.aim())) throw new AssertionError("No camera lock");
        subject.snapTo(from.add(1,0,8));
        lancet.follow(w, owner);
        seen = subject.getBoundingBox().getCenter();
        if (!seen.equals(lancet.aim())) throw new AssertionError("Lost moving target");
        subject.snapTo(from.add(0,0,-8));
        lancet.follow(w, owner);
        if (!seen.equals(lancet.aim())) throw new AssertionError("Tracked out of frame");
        subject.discard();
        System.out.println("INCOMING_WEAPONS_TRACK foreign=false moving=true outside=false");
        var dive = new GuideLoiter(lancet.getId(), false);
        if (dive.apply(friend) || !dive.apply(owner) || lancet.redirect(point, true))
            throw new AssertionError("Lancet must accept one dive from its operator");
        lancet.discard();
        System.out.println("INCOMING_WEAPONS_DIVE foreign=false owner=true replay=false");
        System.out.println("INCOMING_WEAPONS_KEYS self=false distant=false stale=false nearby=true replay=false delay=1800");
    }
}
