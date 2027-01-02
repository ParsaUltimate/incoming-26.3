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
    private boolean released, flying, drilling, buried;
    private final java.util.Set<UUID> payloads = new java.util.HashSet<>();
    private boolean distant, falling, obstructionChecked;
    private double pitch;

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
        if (++tick > 2100) throw new AssertionError("Weapons timeout, stage " + index);
        if (index == weapons.size()) return;
        if (!FireGrad.loaded(w, from, point, 32) || !w.isPositionEntityTicking(BlockPos.containing(point))) return;
        if (defenseTicks < 110) {
            devices(server, w);
            return;
        }
        if (ConventionalBlasts.get(w).size() > 0) return;
        if (!obstructionChecked) {
            var wall = new BlockPos(8, 214, 4);
            if (!w.getBlockState(wall).isAir()) throw new AssertionError("Wall not damaged");
            for (var p : BlockPos.betweenClosed(wall.offset(-2,-2,0), wall.offset(2,2,0))) w.removeBlock(p, false);
            obstructionChecked = true;
            System.out.println("INCOMING_WEAPONS_OBSTRUCTION lancet=true");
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
        var projectiles = new java.util.ArrayList<Strike>();
        var bombs = new java.util.ArrayList<Strike>();
        VirtualFlights.get(w).visit(e -> {
            if (e instanceof Strike s && !s.isRemoved()) {
                if (s.getType() == type) projectiles.add(s);
                if (s.getType() == Content.BOMB) bombs.add(s);
            }
        });
        if (kind == WeaponType.BUNKER && !distant && !projectiles.isEmpty()) {
            var carrier = projectiles.getFirst();
            double run = carrier.position().subtract(point).horizontalDistance();
            if (run < 9700 || run > 9750 || carrier.status().eta() < 800)
                throw new AssertionError("Short bomber approach " + run);
            distant = true;
            System.out.println("INCOMING_WEAPONS_APPROACH distance=" + run + " eta=" + carrier.status().eta());
        }
        flying |= projectiles.stream().anyMatch(e -> e.airborne() && owner.equals(e.owner()));
        released |= !bombs.isEmpty();
        for (var bomb : bombs) {
            payloads.add(bomb.getUUID());
            if (bomb.status().phase() == ua.zentix.incoming.entity.FlightPhase.TERMINAL) {
                if (bomb.getXRot() > 45 && pitch > 0 && bomb.getXRot() > pitch) falling = true;
                pitch = bomb.getXRot();
            }
            if (bomb.isInvisible()) buried = true;
            else if (bomb.status().phase() == ua.zentix.incoming.entity.FlightPhase.DRILL) {
                drilling = true;
                if (!checkedDrill) checkDrill(w, bomb);
            }
        }
        if (!projectiles.isEmpty() || !bombs.isEmpty()) return;
        if (!flying || kind == WeaponType.BUNKER && !released) throw new AssertionError("No flight " + kind);
        if (kind == WeaponType.BUNKER) {
            if (!distant || !falling || payloads.size() != 1) throw new AssertionError("Missing B-2 sequence");
            System.out.println("INCOMING_WEAPONS_FALL payloads=" + payloads.size() + " pitch=" + pitch);
            if (!drilling || !buried || !checkedDrill) throw new AssertionError("Missing underground phase");
            System.out.println("INCOMING_WEAPONS_DRILL staged=true persisted=true");
        }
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
            var grid = ua.zentix.incoming.grid.PowerGrid.get(w);
            server.getCommands().performPrefixedCommand(source, "incoming grid node add 12 220 12 512");
            var node = grid.nodeAt(new BlockPos(12, 220, 12));
            if (node == null) throw new AssertionError("Node creation");
            server.getCommands().performPrefixedCommand(source, "incoming grid node knockout " + node.id());
            if (grid.downOutage(node.id(), ua.zentix.incoming.util.WorldClock.ticks(w)).isEmpty())
                throw new AssertionError("Node outage");
            server.getCommands().performPrefixedCommand(source, "incoming grid node remove " + node.id());
            server.getCommands().performPrefixedCommand(source, "incoming grid restore");
            if (grid.node(node.id()) != null || GridNetwork.dark(w, lamp)) throw new AssertionError("Grid restore");
            System.out.println("INCOMING_WEAPONS_GRID_COMMANDS add=true knockout=true remove=true restore=true");
            server.getCommands().performPrefixedCommand(source, "incoming salvo shahed 2 0 at 8 201 24");
            if (w.getEntities(Content.DRONE, r -> true).size() != 2) throw new AssertionError("Command salvo");
            server.getCommands().performPrefixedCommand(source, "incoming clear");
            if (!w.getEntities(Content.DRONE, r -> true).isEmpty() || !w.getEntities(Content.BURST, r -> true).isEmpty()) {
                throw new AssertionError("Command clear");
            }
            System.out.println("INCOMING_WEAPONS_COMMANDS queued=2 cleared=true");
            verifyKeys(server, w);
            clinical(w);
            System.out.println("INCOMING_WEAPONS_COMPLETE");
            server.halt(false);
        }
    }

    private BlockPos hotCell;
    private void fuel(MinecraftServer server, net.minecraft.server.level.ServerLevel w) {
        var origin = new BlockPos(20, 221, 18);
        var at = Vec3.atCenterOf(origin);
        var fires = FuelFires.get(w);
        if (defenseTicks == 2) {
            for (var p : BlockPos.betweenClosed(origin.offset(-5, -1, -5), origin.offset(5, -1, 5)))
                w.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            FuelFires.impact(w, at, WeaponType.MISSILE);
            if (!fires.isEmpty()) throw new AssertionError("Fire rule bypass");
            server.getGameRules().set(WorldRules.FIRES, true, server);
            FuelFires.impact(w, at, WeaponType.MISSILE);
            int n = WeaponType.MISSILE.spec().pool().cells();
            if (fires.cells().size() != n) throw new AssertionError("Fuel spill " + fires.cells().size());
            var tag = FuelFires.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE, fires).getOrThrow();
            var copy = FuelFires.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, tag).getOrThrow();
            if (!copy.state().equals(fires.state())) throw new AssertionError("Pool save");
            var buf = io.netty.buffer.Unpooled.buffer();
            try {
                var packet = copy.state().getFirst();
                FuelFire.CODEC.encode(buf, packet);
                int bytes = buf.readableBytes();
                if (!FuelFire.CODEC.decode(buf).equals(packet) || buf.isReadable()) throw new AssertionError("Fire packet");
                System.out.println("INCOMING_WEAPONS_FUEL cells=" + n + " bytes=" + bytes + " saved=true");
            } finally { buf.release(); }
            hotCell = fires.cells().getFirst();
        }
        if (defenseTicks == 4) {
            var test = new BlockPos(22, 249, 22);
            var shield = test.below(4);
            w.setBlockAndUpdate(shield, Blocks.OBSIDIAN.defaultBlockState());
            for (int y = 0; y < 4; y++) w.setBlockAndUpdate(test.below(y), Blocks.GLASS.defaultBlockState());
            w.setBlockAndUpdate(shield.below(), Blocks.GLASS.defaultBlockState());
            var event = new NuclearHistory.Event(test.west(20), 10, true,
                    ua.zentix.incoming.nuclear.model.CraterModel.Soil.DRY, ua.zentix.incoming.util.Wind.at(w.getGameTime()),
                    w.getGameTime(), 0);
            var work = new NuclearHistory.ChunkWork(1, 1, 6 * 16 + 6);
            Ruins.process(w, event, work);
            if (!w.getBlockState(test.below(3)).isAir() || !w.getBlockState(shield).is(Blocks.OBSIDIAN)
                    || !w.getBlockState(shield.below()).is(Blocks.GLASS)) throw new AssertionError("Pressure shielding");
            var response = ua.zentix.incoming.nuclear.world.BlockResponse.of(Blocks.GLASS.defaultBlockState());
            if (response.thresholdPsi() != ua.zentix.incoming.nuclear.world.BlockResponse.FRAGILE_PSI)
                throw new AssertionError("Glass tag");
            System.out.println("INCOMING_WEAPONS_MATERIALS layers=4 stopped=true glassTag=true");
        }
        if (defenseTicks == 6) w.removeBlock(hotCell, false);
        if (defenseTicks == 25) {
            if (!w.getBlockState(hotCell).is(Blocks.FIRE) || fires.relights() == 0) throw new AssertionError("Relight");
            w.setBlockAndUpdate(hotCell, Blocks.STONE.defaultBlockState());
        }
        if (defenseTicks == 30) {
            if (fires.cells().contains(hotCell) || !w.getBlockState(hotCell).is(Blocks.STONE)) throw new AssertionError("Smother");
            server.getGameRules().set(WorldRules.FIRES, false, server);
        }
        if (defenseTicks == 35) {
            if (!fires.isEmpty()) throw new AssertionError("Fire cleanup");
            // The test platform crosses the randomized Lancet dive. Remove all temporary
            // cover before testing impacts against the separate glass target.
            for (var p : BlockPos.betweenClosed(origin.offset(-5, -1, -5), origin.offset(5, 0, 5)))
                w.removeBlock(p, false);
            for (int y = 244; y <= 249; y++) w.removeBlock(new BlockPos(22, y, 22), false);
            System.out.println("INCOMING_WEAPONS_SMOTHER relit=true smothered=true cleanup=true");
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
            server.getGameRules().set(WorldRules.GRID_SPREAD, 0, server);
            w.setBlockAndUpdate(lamp.above(20), Blocks.GLOWSTONE.defaultBlockState());
            for (var entry : GridLights.PAIRS.entrySet()) {
                for (var original : entry.getKey().getStateDefinition().getPossibleStates()) {
                    var dark = entry.getValue().withPropertiesOf(original);
                    if (dark.getLightEmission() != 0 || entry.getKey().withPropertiesOf(dark) != original) {
                        throw new AssertionError("Grid light state " + original);
                    }
                }
            }
            Device.blackout(w, Vec3.atCenterOf(station), 12);
        }
        fuel(server, w);
        tracked |= !w.getEntities(Content.SAM_SHOT, r -> true).isEmpty();
        boolean powered = w.getBlockState(station).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED);
        boolean lit = w.getBlockState(lamp).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT);
        down |= !powered && GridLights.isDark(w.getBlockState(lamp)) && w.getBlockState(lamp).getLightEmission() == 0
                && GridLights.isDark(w.getBlockState(lamp.above(20)));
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
            if (!down || !powered || !lit || !w.getBlockState(lamp).is(Blocks.REDSTONE_LAMP) || !w.getBlockState(lamp.above(20)).is(Blocks.GLOWSTONE)) throw new AssertionError("Power transition failed");
            System.out.println("INCOMING_WEAPONS_GRID down=true restored=true pairs=" + GridLights.PAIRS.size() + " vertical=20");
            for (var pos : List.of(radar, station, lamp, lamp.below(), lamp.above(20))) w.removeBlock(pos, false);
            checkObstruction(w);
        }
    }

    private void checkObstruction(net.minecraft.server.level.ServerLevel w) {
        var wall = new BlockPos(8, 214, 4);
        var cells = BlockPos.betweenClosed(wall.offset(-2, -2, 0), wall.offset(2, 2, 0));
        for (var p : cells) w.setBlockAndUpdate(p, Blocks.GLASS.defaultBlockState());
        var drone = Strike.queue(w, from, point, Loadout.DEFAULT.withWeapon(WeaponType.LOITER), owner, 0);
        for (int i = 0; i < 6 && !drone.isRemoved(); i++) drone.advance(w, false);
        if (!drone.isRemoved() || ConventionalBlasts.get(w).size() != 1) throw new AssertionError("Lancet missed wall");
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
        var mark = BlockPos.containing(lancet.getEyePosition()).south(16);
        w.setBlockAndUpdate(mark, Blocks.STONE.defaultBlockState());
        var batch = new java.util.HashMap<UUID,List<FlightStatus.Row>>();
        batch.put(owner.getUUID(),new java.util.ArrayList<>());
        batch.put(friend.getUUID(),new java.util.ArrayList<>());
        FlightStatus.collect(lancet, batch);
        if (batch.get(owner.getUUID()).size() != 1 || !batch.get(friend.getUUID()).isEmpty())
            throw new AssertionError("Operator telemetry leaked");
        var dive = new GuideLoiter(lancet.getId(), false);
        if (dive.apply(friend) || !dive.apply(owner) || lancet.aim().distanceTo(Vec3.atCenterOf(mark)) > 1 || lancet.redirect(point, true))
            throw new AssertionError("Lancet must accept one dive from its operator");
        w.removeBlock(mark,false);
        System.out.println("INCOMING_WEAPONS_CAMERA ownerOnly=true ray=true");
        lancet.discard();
        System.out.println("INCOMING_WEAPONS_DIVE foreign=false owner=true replay=false");
        System.out.println("INCOMING_WEAPONS_KEYS self=false distant=false stale=false nearby=true replay=false delay=1800");
    }

    /** Exercise effect registration, actual attribute callbacks and the vanilla milk consume effect. */
    private static void clinical(net.minecraft.server.level.ServerLevel w) {
        var patient = net.fabricmc.fabric.api.entity.FakePlayer.get(w,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "DoseTest"));
        patient.snapTo(8.5, 250, 8.5);
        patient.setYRot(0);
        patient.setYHeadRot(0);
        patient.setXRot(0);
        var eye = patient.getEyePosition();
        var flash = new ExposureWork.Pulse(eye.add(0, 0, 25), 1, true, 20000, null, 104, 0,
                new java.util.ArrayDeque<>());
        var wall = BlockPos.containing(eye).south(3);
        for (var pos : BlockPos.betweenClosed(wall.offset(-3, -3, 0), wall.offset(3, 3, 1)))
            w.setBlockAndUpdate(pos, Blocks.IRON_BLOCK.defaultBlockState());
        double behind = ua.zentix.incoming.nuclear.radiation.Shielding.prompt(w, eye, flash.at());
        var rules = w.getServer().getGameRules();
        rules.set(WorldRules.RADIATION, false, w.getServer());
        flash.expose(w, patient);
        if (Illness.dose(patient).doseGy() != 0) throw new AssertionError("Disabled player radiation");
        rules.set(WorldRules.RADIATION, true, w.getServer());
        flash.expose(w, patient);
        if (patient.hasEffect(Illness.BURNS)) throw new AssertionError("Thermal ray crossed the wall");
        if (!FlashEyes.scars(patient).isEmpty()) throw new AssertionError("Flash crossed iron wall");
        for (var pos : BlockPos.betweenClosed(wall.offset(-3, -3, 0), wall.offset(3, 3, 1)))
            w.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        double clear = ua.zentix.incoming.nuclear.radiation.Shielding.prompt(w, eye, flash.at());
        float first = Illness.dose(patient).doseGy();
        patient.setYRot(180);
        patient.setYHeadRot(180);
        if (patient.getViewVector(1).z > -0.99) throw new AssertionError("Patient not facing north");
        FlashEyes.flash(patient, flash, null, 1);
        if (!FlashEyes.scars(patient).isEmpty()) throw new AssertionError("Flash behind gaze");
        patient.setYRot(0);
        patient.setYHeadRot(0);
        flash.expose(w, patient);
        if (FlashEyes.scars(patient).scars().size() != 1) throw new AssertionError("Missing direct retinal burn");
        System.out.println("INCOMING_WEAPONS_EYES wall=false behind=false visible=true");
        if (behind >= 0.4 * clear || Illness.dose(patient).doseGy() <= first * 2 || !patient.hasEffect(Illness.BURNS))
            throw new AssertionError("Flash and shielding " + behind + " " + clear + " " + Illness.dose(patient));
        if (patient.getMaxHealth() > 1.01f) throw new AssertionError("Burn cap " + patient.getMaxHealth());
        var milk = net.minecraft.world.item.consume_effects.ClearAllStatusEffectsConsumeEffect.INSTANCE;
        patient.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SPEED, 80));
        milk.apply(w, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.MILK_BUCKET), patient);
        if (!patient.hasEffect(Illness.BURNS) || patient.hasEffect(net.minecraft.world.effect.MobEffects.SPEED))
            throw new AssertionError("Milk cleared the wrong effects");
        patient.removeEffect(Illness.BURNS);
        if (patient.getMaxHealth() != 20) throw new AssertionError("Permanent burn cap");
        // Pick an exposure whose shared course is in the manifest stage at this instant.
        long now = ua.zentix.incoming.util.WorldClock.ticks(w);
        float amount = (float)(50 * Math.pow(36000.0 / (1.4 * now), 2.0 / 3.0));
        var dose = new ua.zentix.incoming.nuclear.radiation.RadiationDose(amount, 0, 0, 0);
        ((net.fabricmc.fabric.api.attachment.v1.AttachmentTarget)patient).setAttached(Fallout.DOSE, dose);
        Illness.sickness(w, patient, dose);
        patient.setHealth(4);
        patient.heal(3);
        var marker = patient.getEffect(Illness.RADIATION_SICKNESS);
        if (marker == null || marker.getAmplifier() != 2 || patient.getMaxHealth() != 10 || patient.getHealth() != 4)
            throw new AssertionError("Manifest stage " + marker + " cap=" + patient.getMaxHealth() + " hp=" + patient.getHealth());
        milk.apply(w, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.MILK_BUCKET), patient);
        if (!patient.hasEffect(Illness.RADIATION_SICKNESS)) throw new AssertionError("Milk cleared illness");
        var cow = net.minecraft.world.entity.EntityTypes.COW.create(w, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        var undead = net.minecraft.world.entity.EntityTypes.ZOMBIE.create(w, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (cow == null || undead == null || Illness.affectsMob(undead)) throw new AssertionError("Mob categories");
        Illness.addDose(cow, amount, 0);
        if (!cow.hasEffect(Illness.RADIATION_SICKNESS) || !Illness.tickMob(w, cow) || cow.getMaxHealth() >= 10)
            throw new AssertionError("Mob illness");
        var history = NuclearHistory.get(w);
        rules.set(WorldRules.BLACK_RAIN, false, w.getServer());
        history.record(w, wall, 1, false);
        rules.set(WorldRules.BLACK_RAIN, true, w.getServer());
        var dry = new NuclearHistory.Event(history.events.getLast().save());
        if (dry.blackRain) throw new AssertionError("Black rain changed after save");
        history.clear();
        System.out.println("INCOMING_WEAPONS_EXPOSURE behind=" + behind + " clear=" + clear
                + " burnCap=1 recovery=true milk=true manifest=true healingBlocked=true mob=true undead=false rules=true");
    }

    private boolean checkedDrill;

    private void checkDrill(net.minecraft.server.level.ServerLevel w, Strike bomb) {
        var errors = net.minecraft.util.ProblemReporter.DISCARDING;
        var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(errors, w.registryAccess());
        bomb.saveWithoutId(out);
        var copy = new Strike(Content.BOMB, w);
        copy.load(net.minecraft.world.level.storage.TagValueInput.create(errors, w.registryAccess(), out.buildResult()));
        if (copy.status().phase() != ua.zentix.incoming.entity.FlightPhase.DRILL || !copy.position().equals(bomb.position()))
            throw new AssertionError("Lost bore on reload");
        var p = new BlockPos(24, 246, 30);
        var down = new Vec3(0, -1, 0);
        var top = Vec3.atBottomCenterOf(p.above());
        for (int i = 0; i < 24; i++) w.setBlockAndUpdate(p.below(i), (i < 6 ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
        var voidPath = BunkerPath.plan(w, top, down, 350, 0);
        if (voidPath.end() != BunkerPath.Path.End.VOID || Math.abs(voidPath.length() - 6 - BunkerPath.voidDepth()) > 1e-5)
            throw new AssertionError("Void sensor " + voidPath.end() + " " + voidPath.length());
        w.setBlockAndUpdate(p.below(2), Blocks.BEDROCK.defaultBlockState());
        var stopped = BunkerPath.plan(w, top, down, 350, 0);
        if (stopped.end() != BunkerPath.Path.End.REST || stopped.length() != 2) throw new AssertionError("Bedrock crossed");
        var oblique = BunkerPath.plan(w, top, new Vec3(1, -1, 0).normalize(), 350, 0);
        if (oblique.steps().size() < 2 || oblique.steps().get(1).pos().getX() != p.getX() + 1)
            throw new AssertionError("Angle ignored");
        for (int i = 0; i < 6; i++) w.setBlockAndUpdate(p.below(i), Blocks.AIR.defaultBlockState());
        // Place a charge below a high roof to test a contained cavity separately from bore travel.
        var center = new BlockPos(24, 238, 24);
        for (int x : new int[]{-2,0,2}) for (int z : new int[]{-2,0,2})
            w.setBlockAndUpdate(center.offset(x, 18, z), Blocks.STONE.defaultBlockState());
        for (int x : new int[]{0,1,5}) w.setBlockAndUpdate(center.east(x), Blocks.STONE.defaultBlockState());
        w.setBlockAndUpdate(center.west(), Blocks.BEDROCK.defaultBlockState());
        var rules = w.getGameRules();
        rules.set(WorldRules.DESTRUCTION, false, w.getServer());
        var protectedBomb = new Strike(Content.BOMB, w);
        protectedBomb.setPos(Vec3.atCenterOf(center));
        new BunkerDrill(down, 0).tick(w, protectedBomb);
        if (!protectedBomb.isRemoved() || w.getBlockState(center).isAir()) throw new AssertionError("Damage switch");
        rules.set(WorldRules.DESTRUCTION, true, w.getServer());
        var buriedBomb = new Strike(Content.BOMB, w);
        buriedBomb.setPos(Vec3.atCenterOf(center));
        var work = new BunkerDrill(down, 0);
        work.tick(w, buriedBomb);
        if (!work.spent() || buriedBomb.isRemoved()) throw new AssertionError("Cavity was not staged");
        var state = net.minecraft.world.level.storage.TagValueOutput.createWithContext(errors, w.registryAccess());
        work.save(state);
        work = BunkerDrill.load(net.minecraft.world.level.storage.TagValueInput.create(errors, w.registryAccess(), state.buildResult()));
        if (work == null || !work.spent()) throw new AssertionError("Lost cavity on reload");
        for (int i=0; i<100 && !buriedBomb.isRemoved(); i++) work.tick(w, buriedBomb);
        if (!buriedBomb.isRemoved() || !w.getBlockState(center).isAir() || !w.getBlockState(center.east()).isAir()
                || !w.getBlockState(center.east(5)).is(Blocks.COBBLESTONE)
                || !w.getBlockState(center.west()).is(Blocks.BEDROCK) || !w.getBlockState(center.above(18)).is(Blocks.STONE))
            throw new AssertionError("Contained cavity " + w.getBlockState(center) + " " + w.getBlockState(center.east(5)));
        System.out.println("INCOMING_WEAPONS_BURIED protected=true void=true oblique=true bedrock=true crush=true restored=true");
        checkedDrill = true;
    }
}
