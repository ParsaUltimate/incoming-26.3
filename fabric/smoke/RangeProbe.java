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
        if (returned && restored && ledger.size() == 0 && w.getEntities(Content.MISSILE, r -> true).isEmpty()) {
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
