package ua.zentix.incoming;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.commands.arguments.coordinates.Vec2Argument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

final class IncomingCommands {
    private IncomingCommands() {}

    static void initialize(SecondKey.Queue keys) {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
            var root = Commands.literal("incoming");
            root.then(Commands.literal("help").executes(ctx -> {
                ctx.getSource().sendSuccess(() -> Component.translatable("incoming.fabric.help"), false);
                return 1;
            }));
            root.then(GridCommand.build());
            root.then(Commands.literal("clear").executes(ctx -> clear(ctx.getSource(), keys)));
            root.then(Commands.literal("give").requires(IncomingCommands::operator)
                    .executes(ctx -> give(ctx.getSource(), List.of(ctx.getSource().getPlayerOrException())))
                    .then(Commands.argument("players", EntityArgument.players())
                            .executes(ctx -> give(ctx.getSource(), EntityArgument.getPlayers(ctx, "players")))));
            var salvo = Commands.literal("salvo").requires(IncomingCommands::operator);
            for (String name : List.of("drone", "shahed", "loiter", "lancet", "missile", "rocket", "grad", "bunker")) {
                var weapon = WeaponType.parse(name);
                root.then(Commands.literal(name).requires(IncomingCommands::operator)
                        .executes(ctx -> launch(ctx.getSource(), weapon, 1, 0, FireGrad.target(ctx.getSource().getPlayerOrException())))
                        .then(Commands.literal("at").then(Commands.argument("pos", Vec3Argument.vec3())
                                .executes(ctx -> launch(ctx.getSource(), weapon, 1, 0, Vec3Argument.getVec3(ctx, "pos")))))
                        .then(Commands.argument("target", EntityArgument.entity()).executes(ctx -> {
                            Entity target = EntityArgument.getEntity(ctx, "target");
                            if (target.level() != ctx.getSource().getLevel()) return 0;
                            return launch(ctx.getSource(), weapon, 1, 0, target.position());
                        })));
                salvo.then(Commands.literal(name).then(Commands.argument("count", IntegerArgumentType.integer(1, Loadout.MAX_COUNT))
                        .then(Commands.argument("spread", IntegerArgumentType.integer(0, Loadout.MAX_SPREAD))
                                .then(Commands.literal("look").executes(ctx ->
                                        salvo(ctx, weapon, FireGrad.target(ctx.getSource().getPlayerOrException())))
                                        .then(Commands.literal("from").then(Commands.argument("site", Vec2Argument.vec2())
                                                .executes(ctx -> ordered(ctx, weapon, FireGrad.target(ctx.getSource().getPlayerOrException()))))))
                                .then(Commands.literal("at").then(Commands.argument("pos", Vec3Argument.vec3())
                                        .executes(ctx -> salvo(ctx, weapon, Vec3Argument.getVec3(ctx, "pos")))
                                        .then(Commands.literal("from").then(Commands.argument("site", Vec2Argument.vec2())
                                                .executes(ctx -> ordered(ctx, weapon, Vec3Argument.getVec3(ctx, "pos"))))))))));
            }
            dispatcher.register(root.then(salvo));
        });
    }

    private static boolean operator(CommandSourceStack s) {
        return s.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static int give(CommandSourceStack source, java.util.Collection<ServerPlayer> players) {
        for (var player : players) player.getInventory().placeItemBackInInventory(
                Content.DESIGNATOR.getDefaultInstance(), Prediction.SERVER_ONLY);
        source.sendSuccess(() -> Component.translatable("incoming.given", players.size()), true);
        return players.size();
    }

    private static int salvo(CommandContext<CommandSourceStack> ctx, WeaponType weapon, Vec3 at) {
        return launch(ctx.getSource(), weapon, IntegerArgumentType.getInteger(ctx, "count"),
                IntegerArgumentType.getInteger(ctx, "spread"), at);
    }

    private static int ordered(CommandContext<CommandSourceStack> ctx, WeaponType weapon, Vec3 target) {
        var source = ctx.getSource();
        var world = source.getLevel();
        Vec3 pos = ctx.getArgument("site", Coordinates.class).getPosition(source);
        var order = WorldRules.read(world.getGameRules()).clamp(Loadout.DEFAULT.withWeapon(weapon)
                .withCount(IntegerArgumentType.getInteger(ctx, "count"))
                .withSpread(IntegerArgumentType.getInteger(ctx, "spread")));
        if (target != null && OrderedLaunches.get(world).offer(world, source.getPlayer(),
                new Vec3(pos.x, 0, pos.z), target, order)) {
            source.sendSuccess(() -> Component.translatable("incoming.salvo.started." + weapon.getSerializedName(),
                    order.count(), order.spread()), true);
            return order.count();
        }
        source.sendFailure(Component.translatable("incoming.launch_failed"));
        return 0;
    }

    private static int launch(CommandSourceStack source, WeaponType weapon, int count, int spread, Vec3 at) {
        var world = source.getLevel();
        var player = source.getPlayer();
        var order = WorldRules.read(world.getGameRules()).clamp(
                Loadout.DEFAULT.withWeapon(weapon).withCount(count).withSpread(spread));
        var origin = source.getPosition().add(0, 3.5, 0);
        if (at != null && at.isFinite() && origin.distanceToSqr(at) <= (VirtualFlights.RANGE + 5) * (VirtualFlights.RANGE + 5)) {
            int delay = weapon == WeaponType.ROCKET ? FireGrad.launch(world, player, origin, at, order)
                    : Orders.launch(world, origin, at, order, player == null ? null : player.getUUID(), player);
            if (delay > 0) {
                source.sendSuccess(() -> Component.translatable("incoming.salvo.started." + weapon.getSerializedName(),
                        order.count(), order.spread()), true);
                return order.count();
            }
        }
        source.sendFailure(Component.translatable("incoming.launch_failed"));
        return 0;
    }

    private static int clear(CommandSourceStack source, SecondKey.Queue keys) {
        boolean all = operator(source);
        var player = source.getPlayer();
        if (all) keys.clear();
        else if (player != null) keys.cancel(player);
        int parked = 0;
        var remove = new ArrayList<Entity>();
        for (var world : source.getServer().getAllLevels()) {
            if (all) {
                parked += OrderedLaunches.get(world).clear(world);
                NuclearHistory.get(world).clear();
                ConventionalBlasts.get(world).clear();
                FuelFires.get(world).clear(world);
            }
            parked += VirtualFlights.get(world).clear(world, all ? null : player.getUUID());
            for (var e : world.getAllEntities()) {
                if (e instanceof ua.zentix.incoming.entity.LauncherEntity rack
                        && (all || player != null && player.getUUID().equals(rack.ownerId()))) remove.add(e);
                if (e instanceof GradRocket r && (all || player != null && player.getUUID().equals(r.owner()))) remove.add(e);
                if (e instanceof Strike s && (all || player != null && player.getUUID().equals(s.owner())
                        && s.yieldKt() == 0 && s.getType() != Content.BOMB)) remove.add(e);
            }
        }
        SalvoRefund.cancel(source.getServer(), remove);
        remove.forEach(Entity::discard);
        int count = parked + remove.size();
        source.sendSuccess(() -> Component.translatable("incoming.fabric.cleared", count), all);
        return count;
    }
}
