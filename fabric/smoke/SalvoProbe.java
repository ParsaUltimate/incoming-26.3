package ua.zentix.incoming;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Dedicated, disposable two-start exercise. Never linked into the distributed mod. */
final class SalvoProbe {
    private final boolean reloading = Files.exists(Path.of("verify-reload"));
    private final ArrayList<Long> durations = new ArrayList<>();
    private int ticks;
    private boolean seen;
    private long start;

    void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            // Keep the test range active without a player. Beyond z=47, entities stop ticking.
            var world = server.overworld();
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 2; z++) world.setChunkForced(x, z, true);
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> start = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(this::step);
    }

    private void step(MinecraftServer server) {
        var world = server.overworld();
        var origin = new Vec3(8.5, 249.62, 0.5);
        var target = new Vec3(8.5, 247.62, 24);
        var glass = BlockPos.betweenClosed(new BlockPos(3, 244, 19), new BlockPos(13, 247, 29));
        var radar = new BlockPos(12, 220, 8);
        var rockets = world.getEntities(Content.ROCKET, r -> true);
        long visible = rockets.stream().filter(r -> !r.isInvisible()).count();
        if (++ticks > 1200) throw new AssertionError("Salvo timeout, remaining " + rockets.size());
        if (!reloading) {
            if (!seen && FireGrad.loaded(world, origin, target, 12)) {
                for (var pos : glass) world.setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState());
                for (int i = 0; i < 30; i++) {
                    if (!world.addFreshEntity(GradRocket.queued(world, origin, target, 13 + 10 * i))) {
                        throw new AssertionError("Rocket spawn failed");
                    }
                }
                world.setBlockAndUpdate(radar, Content.SAM.defaultBlockState());
                if (!((Device) world.getBlockEntity(radar)).load(Content.INTERCEPTOR.getDefaultInstance())) {
                    throw new AssertionError("Failed to arm the SAM");
                }
                var rack = radar.east(2);
                world.setBlockAndUpdate(rack, Content.LAUNCHER.defaultBlockState());
                var magazine = (Device) world.getBlockEntity(rack);
                var pack = Content.GRAD_ROCKETS.getDefaultInstance();
                pack.set(Content.ROUNDS, 13);
                for (int i = 0; i < 9; i++) if (!magazine.load(pack)) throw new AssertionError("Launcher slot " + i);
                if (magazine.load(pack) || magazine.count() != 117) throw new AssertionError("Launcher stock");
                var queued = Strike.queue(world, origin, target, ua.zentix.incoming.strike.Loadout.DEFAULT,
                        java.util.UUID.randomUUID(), 700);
                if (!world.addFreshEntity(queued)) throw new AssertionError("Failed to queue cruise missile");
                seen = true;
            } else if (visible == 3) {
                if (rockets.size() != 30) throw new AssertionError("Lost round before save");
                System.out.println("INCOMING_SALVO_SAVED count=30 visible=3");
                server.halt(false);
            }
            return;
        }
        if (!seen && rockets.size() == 30) {
            if (!(world.getBlockEntity(radar) instanceof Device device) || device.count() != 1) throw new AssertionError("Lost SAM stock");
            if (!(world.getBlockEntity(radar.east(2)) instanceof Device magazine) || magazine.count() != 117) {
                throw new AssertionError("Lost partially used Grad packs");
            }
            var restored = world.getEntities(Content.MISSILE, e -> e.isInvisible() && e.owner() != null && target.equals(e.aim()));
            if (restored.size() != 1) throw new AssertionError("Lost cruise missile state");
            restored.getFirst().discard();
            System.out.println("INCOMING_SALVO_DEVICE_RESTORED interceptors=1 cruise=1 launcherRounds=117");
            if (visible != 3) throw new AssertionError("Wrong visible round count at reload " + visible);
            seen = true;
            System.out.println("INCOMING_SALVO_RESTORED count=30 visible=3");
        }
        if (!seen) return;
        durations.add(System.nanoTime() - start);
        if (!rockets.isEmpty() || VirtualFlights.get(world).size() > 0 || ConventionalBlasts.get(world).size() > 0) return;
        int removed = 0;
        for (var pos : glass) if (world.getBlockState(pos).isAir()) removed++;
        if (removed == 0) throw new AssertionError("Glass target intact");
        Collections.sort(durations);
        int n = durations.size();
        System.out.println("INCOMING_SALVO_CLEARED remaining=0 glassRemoved=" + removed
                + " ticks=" + n + " medianMs=" + durations.get(n / 2) * 1e-6
                + " p95Ms=" + durations.get(n * 95 / 100) * 1e-6 + " maxMs=" + durations.get(n - 1) * 1e-6);
        server.halt(false);
    }
}
