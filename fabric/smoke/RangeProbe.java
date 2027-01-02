package ua.zentix.incoming;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Only the two test sites are prepared. The middle of the corridor must stay unloaded. */
final class RangeProbe {
    private final boolean restart = Files.exists(Path.of("verify-reload"));
    private final BlockPos site = new BlockPos(1032, 225, 8);
    private final Vec3 start = new Vec3(8.5, 235, 8.5);
    private final Vec3 aim = Vec3.atCenterOf(site);
    private int ticks;
    private final java.util.Set<UUID> rounds = new java.util.HashSet<>();
    private final java.util.Set<UUID> arrived = new java.util.HashSet<>();
    private boolean sawDrift, arcParked;
    private int arcStarted;
    private boolean launched, returned, restored, turned;
    private static void pressureShelter(net.minecraft.server.level.ServerLevel level, boolean restart, BlockPos center) {
        var c = center.offset(0, 15, 0);
        var outside = c.offset(5, 0, 0);
        var inside = c.offset(-5, 0, 0);
        var history = NuclearHistory.get(level);
        if (!restart) {
            for (var p : BlockPos.betweenClosed(inside.offset(-2,-1,-2), inside.offset(2,3,2)))
                if (Math.abs(p.getX()-inside.getX()) == 2 || Math.abs(p.getZ()-inside.getZ()) == 2
                        || p.getY() == inside.getY()-1 || p.getY() == inside.getY()+3)
                    level.setBlockAndUpdate(p, Blocks.OBSIDIAN.defaultBlockState());
            var unprotected = cow(level, outside);
            var protectedBody = cow(level, inside);
            var rules = level.getGameRules();
            rules.set(WorldRules.NUCLEAR, true, level.getServer());
            rules.set(WorldRules.DESTRUCTION, false, level.getServer());
            var event = history.record(level, c, 1, false);
            rules.set(WorldRules.DESTRUCTION, true, level.getServer());
            var model = new ua.zentix.incoming.nuclear.Detonation(17, Vec3.atCenterOf(c), c.getY(), 1, true,
                    level.getGameTime() + 30, 0, 1, 20000, 13, 1, false, 0.35f);
            event.front = new NuclearFront(model, null);
            event.front.track(level, unprotected);
            event.front.track(level, protectedBody);
            if (BlastBody.wound(level, event.front, protectedBody, null) != null)
                throw new AssertionError("Nuclear wave entered a sealed room");
            if (BlastBody.wound(level, event.front, unprotected, null) == null)
                throw new AssertionError("Missing open-air arrival");
            return;
        }
        var box = new net.minecraft.world.phys.AABB(c).inflate(8);
        var living = level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box, e -> e.isAlive()
                && e.getType() == net.minecraft.world.entity.EntityTypes.COW);
        if (living.size() != 1 || !living.getFirst().blockPosition().equals(inside)
                || living.getFirst().getHealth() != living.getFirst().getMaxHealth()
                || history.events.getFirst().front != null) throw new AssertionError("Nuclear front reload " + living);
        System.out.println("INCOMING_PRESSURE_SHELTER sealed=1 exposed=0 pending=0");
    }

    /** Restart after exactly one mutation slice. Glass behind the shield and a replacement must survive. */
    void registerPressure() {
        var c = BlockPos.containing(start);
        var replacement = c.offset(5, 3, 0);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                s.overworld().setChunkForced(x, z, true);
            if (restart && (NuclearHistory.get(s.overworld()).events.size() != 1
                    || NuclearHistory.get(s.overworld()).events.getFirst().front == null))
                throw new AssertionError("Missing front on load");
            if (restart && ConventionalBlasts.get(s.overworld()).size() != 1)
                throw new AssertionError("Missing or repeated work on load");
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (++ticks > 500) throw new AssertionError("Pressure timeout");
            var w = server.overworld();
            var data = ConventionalBlasts.get(w);
            if (!FireGrad.loaded(w, start, start, 14) || !w.isPositionEntityTicking(c)) return;
            if (restart && (ticks < 40 || data.size() != 0)) return;
            if (!restart) {
                for (int y = -4; y <= 4; y++) for (int z = -4; z <= 4; z++) {
                    w.setBlockAndUpdate(c.offset(5,y,z), Blocks.GLASS.defaultBlockState());
                    w.setBlockAndUpdate(c.offset(-5,y,z), Blocks.GLASS.defaultBlockState());
                    w.setBlockAndUpdate(c.offset(-3,y,z), Blocks.OBSIDIAN.defaultBlockState());
                }
                w.setBlockAndUpdate(c.offset(0,0,3), Blocks.BEDROCK.defaultBlockState());
                w.setBlockAndUpdate(c.offset(0,0,-3), Blocks.CHEST.defaultBlockState());
                var exposed = cow(w, c.offset(2,0,0));
                var shielded = cow(w, c.offset(-4,0,0));
                ConventionalBlasts.impact(w, null, WeaponType.MISSILE, start, Vec3.ZERO, 5);
                for (int i = 0; i < (PressureWave.rays() + 127) / 128 + 1; i++)
                    if (!data.advance(w)) throw new AssertionError("Stalled conventional blast");
                if (exposed.isAlive() || shielded.getHealth() != shielded.getMaxHealth()
                        || shielded.getDeltaMovement().lengthSqr() > 0) throw new AssertionError("Body shielding");
                if (!w.getBlockState(replacement).is(Blocks.GLASS)) throw new AssertionError("Slice exceeded");
                w.setBlockAndUpdate(replacement, Blocks.STONE.defaultBlockState());
            }
            int removed = 0;
            for (int y = -4; y <= 4; y++) for (int z = -4; z <= 4; z++) {
                if (w.getBlockState(c.offset(5,y,z)).isAir()) removed++;
                if (!w.getBlockState(c.offset(-5,y,z)).is(Blocks.GLASS)
                        || !w.getBlockState(c.offset(-3,y,z)).is(Blocks.OBSIDIAN)) throw new AssertionError("Shield leak");
            }
            if (!w.getBlockState(replacement).is(Blocks.STONE)
                    || !w.getBlockState(c.offset(0,0,3)).is(Blocks.BEDROCK)
                    || w.getBlockEntity(c.offset(0,0,-3)) == null) throw new AssertionError("Protected block changed");
            pressureShelter(w, restart, c);
            if (!restart) {
                if (removed != 16 || data.size() != 1) throw new AssertionError("First batch " + removed);
                System.out.println("INCOMING_PRESSURE_SAVED removed=" + removed + " shield=81 bodies=2");
            } else {
                if (removed <= 16) throw new AssertionError("Did not resume");
                w.setBlockAndUpdate(c.offset(2,0,2), Blocks.GLASS.defaultBlockState());
                server.getGameRules().set(WorldRules.DESTRUCTION, false, server);
                var exposed = cow(w, c.offset(2,0,0));
                ConventionalBlasts.impact(w, null, WeaponType.MISSILE, start, Vec3.ZERO, 5);
                for (int i = 0; i < 32 && data.size() > 0; i++) data.advance(w);
                if (data.size() != 0 || exposed.isAlive() || !w.getBlockState(c.offset(2,0,2)).is(Blocks.GLASS))
                    throw new AssertionError("Entity-only rule");
                server.getGameRules().set(WorldRules.DESTRUCTION, true, server);
                ConventionalBlasts.impact(w, null, WeaponType.MISSILE, start, Vec3.ZERO, 5);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "incoming clear");
                if (data.size() != 0) throw new AssertionError("Clear left work");
                System.out.println("INCOMING_PRESSURE_RESTORED removed=" + removed + " shield=81 replacement=true rules=true clear=true");
            }
            server.halt(false);
        });
    }

    private static net.minecraft.world.entity.LivingEntity cow(net.minecraft.server.level.ServerLevel w, BlockPos p) {
        var cow = net.minecraft.world.entity.EntityTypes.COW.create(w, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (cow == null) throw new AssertionError("No body");
        cow.setPos(Vec3.atBottomCenterOf(p));
        cow.setNoGravity(true);
        cow.setNoAi(true);
        if (!w.addFreshEntity(cow)) throw new AssertionError("Spawn failed");
        return cow;
    }


    /** Restart once in distant cruise and once after separation, before the payload has rejoined terrain. */
    void registerBomber() {
        boolean released = Files.exists(Path.of("verify-hold"));
        Path saved = Path.of("saved-bomber"), payload = Path.of("saved-payload");
        ServerLifecycleEvents.SERVER_STARTED.register(s -> s.getGameRules().set(WorldRules.NUCLEAR, true, s));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var w = server.overworld();
            var data = VirtualFlights.get(w);
            if (++ticks > 1300) throw new AssertionError("B-2 timeout " + data.size());
            if (w.getChunkSource().getChunkNow(-240, 0) != null) throw new AssertionError("Loaded flight corridor");
            if (!restart && !launched) {
                data.prepare(w, site);
                if (!w.isPositionEntityTicking(site)) return;
                for (var p : BlockPos.betweenClosed(site.offset(-6,-3,-6), site.offset(6,0,6)))
                    w.setBlockAndUpdate(p, Blocks.GLASS.defaultBlockState());
                var order = Loadout.DEFAULT.withWeapon(WeaponType.BUNKER).withCount(1).withSpread(0)
                        .withNuke(new Loadout.Nuke(1, false, true));
                if (Orders.launch(w, start, aim, order, UUID.randomUUID(), null) == 0)
                    throw new AssertionError("B-2 launch rejected");
                launched = true;
                return;
            }
            var flights = new java.util.ArrayList<Strike>();
            data.visit(e -> {
                if (e instanceof Strike s && !s.isRemoved() && (s.getType() == Content.BOMBER
                        || s.getType() == Content.BOMB)) flights.add(s);
            });
            if (flights.size() > 1) throw new AssertionError("Duplicate virtual flight");
            try {
                if (!flights.isEmpty()) {
                    var shot = flights.getFirst();
                    if (shot.yieldKt() != 1 || shot.airBurst()) throw new AssertionError("Payload changed");
                    if (!restart) {
                        if (shot.isInvisible() || shot.status().eta() > 720) return;
                        if (shot.getType() != Content.BOMBER || data.size() != 1) throw new AssertionError("Missing aircraft");
                        Files.writeString(saved, shot.getUUID().toString());
                        System.out.println("INCOMING_BOMBER_SAVED eta=" + shot.status().eta());
                        server.halt(false);
                    } else if (!released) {
                        if (shot.getType() == Content.BOMBER) {
                            if (!shot.getUUID().toString().equals(Files.readString(saved))
                                    || shot.status().eta() > 720) throw new AssertionError("Cruise reset");
                            restored = true;
                        } else if (shot.getXRot() > 6) {
                            if (!restored || data.size() != 1) throw new AssertionError("Unexpected release");
                            Files.writeString(payload, shot.getUUID().toString());
                            System.out.println("INCOMING_BOMBER_DROP restored=true pitch=" + shot.getXRot());
                            server.halt(false);
                        }
                    } else {
                        if (shot.getType() != Content.BOMB || !shot.getUUID().toString().equals(Files.readString(payload))
                                || shot.getXRot() <= 6) throw new AssertionError("Fall reset");
                        returned = true;
                    }
                }
            } catch (java.io.IOException ex) { throw new AssertionError(ex); }
            if (!released || !returned || !flights.isEmpty() || data.size() != 0) return;
            var events = NuclearHistory.get(w).events;
            if (events.isEmpty()) return;
            if (events.size() != 1 || events.getFirst().at.distSqr(site) > 4)
                throw new AssertionError("Surface burst missed target or repeated");
            System.out.println("INCOMING_BOMBER_IMPACT uuid=true surface=true corridor=false remaining=0");
            server.halt(false);
        });
    }

    void registerCourse() {
        var phases = new java.util.EnumMap<WeaponType, java.util.Set<ua.zentix.incoming.entity.FlightPhase>>(WeaponType.class);
        var aims = java.util.Map.of(WeaponType.DRONE, new BlockPos(8, 225, 312),
                WeaponType.MISSILE, new BlockPos(24, 225, 312));
        var hits = new java.util.HashSet<WeaponType>();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var level = server.overworld();
            for (int x = 0; x < 2; x++) {
                level.setChunkForced(x, 0, true);
                level.setChunkForced(x, 19, true);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var w = server.overworld();
            var data = VirtualFlights.get(w);
            if (++ticks > 1950) throw new AssertionError("Guidance timeout " + phases + " hits " + hits);
            if (!launched) {
                for (var aim : aims.values()) {
                    if (!w.isPositionEntityTicking(aim) || !w.isPositionEntityTicking(aim.offset(0, 0, -304))) return;
                }
                for (var pair : aims.entrySet()) {
                    var type = pair.getKey();
                    var aim = pair.getValue();
                    var base = aim.offset(0, 0, -304);
                    for (var p : BlockPos.betweenClosed(base.offset(-6,0,-6), base.offset(6,0,6)))
                        w.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
                    for (var p : BlockPos.betweenClosed(aim.offset(-4,-3,-4), aim.offset(4,0,4)))
                        w.setBlock(p, Blocks.GLASS.defaultBlockState(), 2);
                    var target = Vec3.atCenterOf(aim);
                    var post = ua.zentix.incoming.strike.LaunchSite.Post.ordered(w, Vec3.atCenterOf(base), target, UUID.randomUUID());
                    var rack = LaunchOrders.place(w, post, null, type, target);
                    if (rack == null || rack.position().distanceToSqr(Vec3.atBottomCenterOf(base.above())) > 0.01)
                        throw new AssertionError("Missing rail " + type);
                    var order = Loadout.DEFAULT.withWeapon(type).withCount(1).withSpread(0);
                    if (Orders.fromPad(w, rack, rack.position(), target, order, post.owner(), null) == 0)
                        throw new AssertionError("Rejected launch " + type);
                    phases.put(type, java.util.EnumSet.noneOf(ua.zentix.incoming.entity.FlightPhase.class));
                }
                launched = true;
                return;
            }
            data.visit(e -> {
                if (e instanceof Strike s && s.status() != null && phases.containsKey(s.status().weapon())) {
                    var row = s.status();
                    if (phases.get(row.weapon()).add(row.phase()) || ticks % 200 == 0)
                        System.out.println("INCOMING_COURSE_PHASE " + row.weapon() + " " + row.phase() + " at=" + s.position() + " leg=" + s.leg());
                }
            });
            for (var pair : aims.entrySet()) {
                if (w.getBlockState(pair.getValue()).isAir()) hits.add(pair.getKey());
            }
            if (hits.size() != 2 || data.size() != 0 || ConventionalBlasts.get(w).size() != 0) return;
            for (var list : phases.values()) {
                for (var name : java.util.List.of("READY", "IGNITION", "BOOST", "CLIMB", "CRUISE", "TERMINAL"))
                    if (!list.contains(ua.zentix.incoming.entity.FlightPhase.valueOf(name)))
                        throw new AssertionError("Missing phase " + name + " in " + phases);
            }
            System.out.println("INCOMING_COURSE_COMPLETE hits=2 ticks=" + ticks + " phases=" + phases);
            server.halt(false);
        });
    }

    void registerSite() {
        final boolean holding = Files.exists(Path.of("verify-hold"));
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            if (!restart) s.overworld().setChunkForced(64, 0, true);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var w = server.overworld();
            if (++ticks > 700) throw new AssertionError("Ordered site did not start");
            if (w.getChunkSource().getChunkNow(32, 0) != null) throw new AssertionError("Launch corridor loaded");
            if (!restart) {
                if (!w.isPositionEntityTicking(site)) return;
                for (var pos : BlockPos.betweenClosed(site.offset(-6, 0, -6), site.offset(6, 0, 6)))
                    w.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                w.setChunkForced(64, 0, false);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                        "incoming salvo grad 4 0 at 1032 225 240 from 1032 8");
                if (!OrderedLaunches.get(w).isDirty()) throw new AssertionError("Command did not queue");
                System.out.println("INCOMING_SITE_QUEUED restart=true");
                server.halt(false);
                return;
            }
            var racks = w.getEntities(Content.TRAILER, e -> e.ordered());
            if (racks.isEmpty()) return;
            if (racks.size() != 1 || racks.getFirst().position().distanceToSqr(Vec3.atBottomCenterOf(site.above())) > 0.01
                    || racks.getFirst().mark().distanceToSqr(new Vec3(1032.5, 0, 8.5)) > 0.01)
                throw new AssertionError("Incorrect ordered trailer " + racks.getFirst().position());
            var rockets = w.getEntities(Content.ROCKET, r -> true);
            if (rockets.size() > 4) throw new AssertionError("Duplicated rockets");
            if (rockets.size() < 4) return;
            if (!holding) {
                if (ticks >= 600 || !ua.zentix.incoming.strike.LaunchPlaces.ready(w, new Vec3(1032.5, 0, 8.5)))
                    throw new AssertionError("Site readiness timed out");
                try {
                    Files.writeString(Path.of("ordered-ids"), rockets.stream().map(r -> r.getUUID().toString()).sorted().toList().toString());
                } catch (java.io.IOException ex) { throw new AssertionError(ex); }
                System.out.println("INCOMING_SITE_RELOADED tubes=4 ticks=" + ticks);
            } else {
                if (rockets.stream().anyMatch(r -> r.isInvisible())) return;
                try {
                    if (!Files.readString(Path.of("ordered-ids")).equals(rockets.stream().map(r -> r.getUUID().toString()).sorted().toList().toString()))
                        throw new AssertionError("Recreated salvo after restart");
                } catch (java.io.IOException ex) { throw new AssertionError(ex); }
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "incoming clear");
                if (!w.getEntities(Content.ROCKET, e -> true).isEmpty() || !w.getEntities(Content.TRAILER, e -> true).isEmpty())
                    throw new AssertionError("Clear failed");
                System.out.println("INCOMING_SITE_HELD ids=4 launches=4 duplicate=false corridor=false clear=true");
            }
            server.halt(false);
        });
    }

    void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            if (!restart) {
                s.overworld().setChunkForced(0, 0, true);
                VirtualFlights.get(s.overworld()).prepare(s.overworld(), site);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(this::check);
    }

    private void check(MinecraftServer server) {
        var w = server.overworld();
        var ledger = VirtualFlights.get(w);
        if (++ticks > 2700) throw new AssertionError("Range timeout " + ledger.size() + " " +
                w.getEntities(Content.MISSILE, r -> true).stream().map(e -> e.position().toString()).toList());
        if (w.getChunkSource().getChunkNow(32, 0) != null) throw new AssertionError("Loaded the corridor");
        if (!restart) {
            if (!launched) {
                ledger.prepare(w, site);
                if (!w.isPositionEntityTicking(site) || !w.isPositionEntityTicking(BlockPos.containing(start))) return;
                for (var p : BlockPos.betweenClosed(site.offset(-4,-2,-4), site.offset(4,0,4)))
                    w.setBlockAndUpdate(p, Blocks.GLASS.defaultBlockState());
                var order = Loadout.DEFAULT.withWeapon(WeaponType.MISSILE).withCount(1).withSpread(0);
                var route = new ua.zentix.incoming.strike.Waypoints(java.util.List.of(
                        new Vec3(256,0,136), new Vec3(768,0,136)));
                if (Orders.launch(w, start, aim, order, UUID.randomUUID(), null, false, route) == 0)
                    throw new AssertionError("Launch rejected");
                launched = true;
            } else if (ledger.size() == 1) {
                var shot = ledger.snapshot().getFirst();
                try {
                    Files.writeString(Path.of("saved-flight"), shot.read("UUID", net.minecraft.core.UUIDUtil.CODEC).orElseThrow().toString());
                } catch (java.io.IOException ex) { throw new AssertionError(ex); }
                ExposureProbe.seed(w);
                System.out.println("INCOMING_RANGE_PARKED distance=1024");
                server.halt(false);
            }
            return;
        }
        if (arcStarted > 0) {
            arcParked |= ledger.size() > 0;
            if (ticks - arcStarted < 800 || !w.isPositionEntityTicking(site)
                    || !w.getBlockState(site).isAir()) return;
            if (!arcParked || ledger.size() != 0 || !w.getEntities(Content.BALLISTIC, r -> true).isEmpty()
                    || NuclearHistory.get(w).events.stream().noneMatch(e -> e.at.distSqr(site) < 9))
                throw new AssertionError("Missing long arc arrival");
            System.out.println("INCOMING_RANGE_ARC parked=true impact=true corridor=false ticks=" + (ticks - arcStarted));
            server.halt(false);
            return;
        }
        if (!rounds.isEmpty()) {
            var live = w.getEntities(Content.ROCKET, r -> rounds.contains(r.getUUID()));
            if (w.getChunkSource().getChunkNow(0, 62) != null) throw new AssertionError("Grad corridor loaded");
            for (var round : live) {
                if (round.getZ() < 1600) continue;
                if (round.position().subtract(round.approach()).horizontalDistance() <= 32) {
                    arrived.add(round.getUUID());
                    if (round.approach().distanceTo(round.aim()) > 16) sawDrift = true;
                }
            }
            if (live.isEmpty() && ledger.size() == 0) {
                if (!rounds.equals(arrived) || !sawDrift) throw new AssertionError("Grad arrivals " + arrived.size());
                // On a slow ballistic approach a 100-tick ticket used to expire before impact.
                ledger.prepare(w, site);
                if (!w.isPositionEntityTicking(site)) return;
                System.out.println("INCOMING_RANGE_GRAD rounds=8 arrived=8 drift=true corridor=false remaining=0");
                w.setBlockAndUpdate(site, Blocks.GLASS.defaultBlockState());
                server.getGameRules().set(WorldRules.FLIGHT, 800, server);
                var order = Loadout.DEFAULT.withWeapon(WeaponType.NUKE).withNuke(new Loadout.Nuke(1,false))
                        .withCount(1).withSpread(0);
                if (Orders.launch(w, start, aim, order, UUID.randomUUID(), null) <= 0)
                    throw new AssertionError("Arc rejected");
                arcStarted = ticks;
            }
            return;
        }
        if (ledger.size() == 1 && !restored) {
            restored = true;
            System.out.println("INCOMING_RANGE_RELOADED");
        }
        if (ledger.size() == 1 && !turned) {
            var data = ledger.snapshot().getFirst();
            turned = data.getCompoundOrEmpty("route").getIntOr("next",0) == 1;
        }
        for (var e : w.getEntities(Content.MISSILE, r -> true)) {
            if (e.getX() < 960) continue;
            try {
                if (!e.getUUID().toString().equals(Files.readString(Path.of("saved-flight"))))
                    throw new AssertionError("Flight identity changed");
            } catch (java.io.IOException ex) { throw new AssertionError(ex); }
            returned = true;
        }
        if (returned && restored && ConventionalBlasts.get(w).size() == 0 && ledger.size() == 0 && w.getEntities(Content.MISSILE, r -> true).isEmpty()) {
            if (!w.getBlockState(site).isAir()) throw new AssertionError("Target survived");
            if (!turned) throw new AssertionError("Route did not survive restart");
            ExposureProbe.verify(w);
            System.out.println("INCOMING_RANGE_IMPACT distance=1024 uuid=true waypoints=2 corridor=false remaining=0 ticks=" + ticks);
            // Each round must rejoin simulation at its own wind- and dispersion-adjusted approach.
            // A hit on one small platform is not a reliable assertion for an unguided volley.
            for (int i = 0; i < 8; ++i) {
                var round = GradRocket.queued(w, start, start.add(0, -10, 1984), 10 + 10 * i);
                round.getRandom().setSeed(4000 + i);
                rounds.add(round.getUUID());
                if (!w.addFreshEntity(round)) throw new AssertionError("Grad queue failed");
            }
        }
    }
}
