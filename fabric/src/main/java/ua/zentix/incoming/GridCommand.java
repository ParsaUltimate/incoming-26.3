package ua.zentix.incoming;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import ua.zentix.incoming.grid.Node;
import ua.zentix.incoming.grid.Outage;
import ua.zentix.incoming.grid.PowerGrid;

import java.util.Locale;

/**
 * /incoming grid — power grid and blackout (operators):
 * <pre>
 *   /incoming grid status                                outages, nodes, queue (all dimensions)
 *   /incoming grid node add [x y z] [radius]             grid node (substation on the map) — no block
 *   /incoming grid node remove &lt;number&gt; | node list
 *   /incoming grid node knockout &lt;number&gt;              knock out a node, as a strike would
 *   /incoming grid blackout [x y z] [radius]             cut power to an area (without a node)
 *   /incoming grid restore                               restore lights everywhere (all dimensions)
 *   /incoming grid restore at x y z &lt;radius&gt;            restore lights in an area
 * </pre>
 */
final class GridCommand {
    private static final DynamicCommandExceptionType NO_NODE = new DynamicCommandExceptionType(id -> Component.translatable("incoming.grid.no_node", id));

    private GridCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("grid").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                .then(Commands.literal("status").executes(GridCommand::status))
                .then(Commands.literal("node")
                        .then(Commands.literal("add")
                                .executes(ctx -> addNode(ctx, BlockPos.containing(ctx.getSource().getPosition()), ctx.getSource().getLevel().getGameRules().get(WorldRules.GRID_RADIUS)))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> addNode(ctx, BlockPosArgument.getBlockPos(ctx, "pos"), ctx.getSource().getLevel().getGameRules().get(WorldRules.GRID_RADIUS)))
                                        .then(Commands.argument("radius", IntegerArgumentType.integer(16, 16_384))
                                                .executes(ctx -> addNode(ctx, BlockPosArgument.getBlockPos(ctx, "pos"), IntegerArgumentType.getInteger(ctx, "radius"))))))
                        .then(Commands.literal("remove").then(Commands.argument("id", IntegerArgumentType.integer(1))
                                .executes(GridCommand::removeNode)))
                        .then(Commands.literal("knockout").then(Commands.argument("id", IntegerArgumentType.integer(1))
                                .executes(GridCommand::knockOut)))
                        .then(Commands.literal("list").executes(GridCommand::listNodes)))
                .then(Commands.literal("blackout")
                        .executes(ctx -> blackout(ctx, ctx.getSource().getPosition(), ctx.getSource().getLevel().getGameRules().get(WorldRules.GRID_RADIUS)))
                        .then(Commands.argument("pos", Vec3Argument.vec3())
                                .executes(ctx -> blackout(ctx, Vec3Argument.getVec3(ctx, "pos"), ctx.getSource().getLevel().getGameRules().get(WorldRules.GRID_RADIUS)))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 16_384))
                                        .executes(ctx -> blackout(ctx, Vec3Argument.getVec3(ctx, "pos"), IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("restore")
                        .executes(ctx -> restore(ctx, null, 0))
                        .then(Commands.literal("at").then(Commands.argument("pos", Vec3Argument.vec3())
                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 1_000_000))
                                        .executes(ctx -> restore(ctx, Vec3Argument.getVec3(ctx, "pos"), IntegerArgumentType.getInteger(ctx, "radius")))))));
    }

    /** All dimensions: a nuclear strike in the Nether blacks out the Nether while the operator is in the Overworld. */
    private static int status(CommandContext<CommandSourceStack> ctx) {
        int outages = 0, nodes = 0, queued = 0, lamps = 0;
        for (ServerLevel level : ctx.getSource().getServer().getAllLevels()) {
            PowerGrid grid = PowerGrid.get(level);
            outages += grid.outages().size();
            for (Node ignored : grid.nodes()) nodes++;
            // a world with no blackout has no queues (and no extra state)
            queued += GridNetwork.backlog(level);
        }
        int o = outages, n = nodes, q = queued, l = lamps;
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.status", o, n, q, l), false);
        // why the queue runs at this rate: units per tick within the budget, the next unit's estimate and the longest unit
        for (ServerLevel level : ctx.getSource().getServer().getAllLevels()) {
            // outage times are on the grid clock: hours of the world's day
            long now = ua.zentix.incoming.util.WorldClock.ticks(level);
            String dimension = level.dimension().identifier().toString();
            for (Outage outage : PowerGrid.get(level).outages()) {
                long restore = outage.restoreAt();
                Component when = restore == Outage.NEVER && outage.byDamage()
                        ? Component.translatable("incoming.grid.restore.damage", Math.round(outage.damaged()), Math.round(outage.dead()))
                        : restore == Outage.NEVER ? Component.translatable("incoming.grid.restore.never")
                        : restore <= now ? Component.translatable("incoming.grid.restore.now")
                        : Component.translatable("incoming.grid.restore.in", String.format(Locale.ROOT, "%.1f", (restore - now) / Outage.TICKS_PER_HOUR));
                ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.outage", outage.id(), dimension,
                        Math.round(outage.x()), Math.round(outage.z()), Math.round(outage.radius()), when), false);
            }
        }
        return o;
    }

    private static int addNode(CommandContext<CommandSourceStack> ctx, BlockPos pos, int requested) {
        int radius = Math.min(requested, 16384);
        Node n = PowerGrid.get(ctx.getSource().getLevel()).addNode(pos, radius, false);
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.node.added", n.id(), pos.getX(), pos.getY(), pos.getZ(), radius), true);
        return n.id();
    }

    private static int removeNode(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        int id = IntegerArgumentType.getInteger(ctx, "id");
        if (PowerGrid.get(ctx.getSource().getLevel()).removeNode(id) == null) throw NO_NODE.create(id);
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.node.removed", id), true);
        return 1;
    }

    private static int knockOut(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        int id = IntegerArgumentType.getInteger(ctx, "id");
        ServerLevel level = ctx.getSource().getLevel();
        Node n = PowerGrid.get(level).node(id);
        if (n == null) throw NO_NODE.create(id);
        GridNetwork.trip(level, Vec3.atCenterOf(n.pos()), n.radius(), n.id());
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.node.knocked_out", id), true);
        return 1;
    }

    private static int listNodes(CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        PowerGrid grid = PowerGrid.get(level);
        int count = 0;
        for (Node n : grid.nodes()) {
            count++;
            boolean down = grid.downOutage(n.id(), ua.zentix.incoming.util.WorldClock.ticks(level)).isPresent();
            ctx.getSource().sendSuccess(() -> Component.translatable(down ? "incoming.grid.node.down" : "incoming.grid.node.up", n.id(),
                    n.pos().getX(), n.pos().getY(), n.pos().getZ(), Math.round(n.radius()),
                    Component.translatable(n.block() ? "incoming.grid.node.block" : "incoming.grid.node.marker")), false);
        }
        if (count == 0) ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.node.none"), false);
        return count;
    }

    private static int blackout(CommandContext<CommandSourceStack> ctx, Vec3 at, int radius) {
        Outage o = GridNetwork.trip(ctx.getSource().getLevel(), at, radius);
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.blackout", o.id(), Math.round(at.x), Math.round(at.z), Math.round(o.radius())), true);
        return o.id();
    }

    /** Without a position — in all dimensions; with a position — in the caller's dimension. */
    private static int restore(CommandContext<CommandSourceStack> ctx, @Nullable Vec3 at, int radius) {
        int restored = 0;
        if (at == null) {
            for (ServerLevel level : ctx.getSource().getServer().getAllLevels()) restored += GridNetwork.restore(level, null, 0);
        } else {
            restored = GridNetwork.restore(ctx.getSource().getLevel(), at, radius);
        }
        int n = restored;
        ctx.getSource().sendSuccess(() -> Component.translatable("incoming.grid.restored", n), true);
        return n;
    }
}
