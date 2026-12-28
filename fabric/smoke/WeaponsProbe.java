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
    private int index, tick, launchTick;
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
            System.out.println("INCOMING_WEAPONS_COMPLETE");
            server.halt(false);
        }
    }
}
