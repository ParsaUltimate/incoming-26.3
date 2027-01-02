package ua.zentix.incoming;

import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import ua.zentix.incoming.strike.Loadout;

/** Vanilla owns world persistence and operator checks. Only the rule definitions are static. */
final class WorldRules {
    static final GameRule<Boolean> OPS_ONLY = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("nuke_ops_only"));
    static final GameRule<Integer> KEY_DISTANCE = GameRuleBuilder.forInteger(16).range(2, 128)
            .buildAndRegister(Incoming.id("second_key_distance"));
    static final GameRule<Integer> KEY_WINDOW = GameRuleBuilder.forInteger(30).range(5, 300)
            .buildAndRegister(Incoming.id("second_key_window"));
    static final GameRule<Integer> RAILS = GameRuleBuilder.forInteger(4).range(1, 16)
            .buildAndRegister(Incoming.id("sam_rails"));
    static final GameRule<Integer> RELOAD = GameRuleBuilder.forInteger(8).range(0, 600)
            .buildAndRegister(Incoming.id("sam_reload_seconds"));
    static final GameRule<Boolean> FIRES = GameRuleBuilder.forBoolean(false)
            .buildAndRegister(Incoming.id("blast_fires"));
    static final GameRule<Integer> GRID_RADIUS = GameRuleBuilder.forInteger(512).range(16, 4096)
            .buildAndRegister(Incoming.id("grid_node_radius"));
    static final GameRule<Integer> GRID_SPEED = GameRuleBuilder.forInteger(60).range(1, 10000)
            .buildAndRegister(Incoming.id("grid_cascade_speed"));
    static final GameRule<Integer> GRID_SPREAD = GameRuleBuilder.forInteger(90).range(0, 3600)
            .buildAndRegister(Incoming.id("grid_restore_spread_seconds"));
    static final GameRule<Integer> OUTAGE = GameRuleBuilder.forInteger(18000).range(0, 12096000)
            .buildAndRegister(Incoming.id("outage_ticks"));
    static final GameRule<Integer> LOITER = GameRuleBuilder.forInteger(25).range(0, 600)
            .buildAndRegister(Incoming.id("loiter_seconds"));
    static final GameRule<Integer> FLIGHT = GameRuleBuilder.forInteger(1800).range(200, 72000)
            .buildAndRegister(Incoming.id("nuke_flight_time"));
    static final GameRule<Boolean> DESTRUCTION = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("block_damage"));
    static final GameRule<Boolean> NUCLEAR = GameRuleBuilder.forBoolean(false)
            .buildAndRegister(Incoming.id("nuclear_enabled"));
    static final GameRule<Boolean> RADIATION = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("nuke_radiation"));
    static final GameRule<Boolean> MOB_RADIATION = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("nuke_mob_radiation"));
    static final GameRule<Boolean> BLACK_RAIN = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("nuke_black_rain"));
    static final GameRule<Boolean> WARNINGS = GameRuleBuilder.forBoolean(true)
            .buildAndRegister(Incoming.id("early_warning"));
    static final GameRule<Boolean> EVERYONE = GameRuleBuilder.forBoolean(false)
            .buildAndRegister(Incoming.id("designator_for_everyone"));
    static final GameRule<Integer> SALVO = GameRuleBuilder.forInteger(LoadoutLimits.DEFAULT.maxSalvo())
            .range(1, Loadout.MAX_COUNT).buildAndRegister(Incoming.id("max_salvo"));
    static final GameRule<Integer> SPREAD = GameRuleBuilder.forInteger(LoadoutLimits.DEFAULT.maxSpread())
            .range(0, Loadout.MAX_SPREAD).buildAndRegister(Incoming.id("max_spread"));
    static final GameRule<Integer> YIELD = GameRuleBuilder.forInteger(LoadoutLimits.DEFAULT.maxYield())
            .range(1, Loadout.Nuke.MAX_YIELD).buildAndRegister(Incoming.id("max_yield"));
    static final GameRule<Boolean> CARRIERS = GameRuleBuilder.forBoolean(LoadoutLimits.DEFAULT.carrierNukes())
            .buildAndRegister(Incoming.id("carrier_nukes"));

    private WorldRules() {}

    static LoadoutLimits read(GameRules rules) {
        return new LoadoutLimits(rules.get(SALVO), rules.get(SPREAD), rules.get(YIELD), rules.get(CARRIERS));
    }

    static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((connection, sender, server) ->
                send(connection.player, read(server.getGameRules())));
        GameRuleEvents.changeCallback(SALVO).register(WorldRules::refresh);
        GameRuleEvents.changeCallback(SPREAD).register(WorldRules::refresh);
        GameRuleEvents.changeCallback(YIELD).register(WorldRules::refresh);
        GameRuleEvents.changeCallback(CARRIERS).register(WorldRules::refresh);
    }

    private static void refresh(Object value, MinecraftServer server) {
        if (server == null) return;
        var limits = read(server.getGameRules());
        for (var player : server.getPlayerList().getPlayers()) send(player, limits);
    }

    private static void send(ServerPlayer player, LoadoutLimits limits) {
        if (ServerPlayNetworking.canSend(player, LoadoutLimits.TYPE)) ServerPlayNetworking.send(player, limits);
    }
}
