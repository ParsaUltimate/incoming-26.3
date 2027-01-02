package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import ua.zentix.incoming.entity.Launcher;
import java.util.ArrayList;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;
import ua.zentix.incoming.strike.Waypoints;

/** The supplied weapon is a stale-click guard. All order data belong to the server. */
public record Orders(WeaponType weapon) implements CustomPacketPayload {
    public static final Type<Orders> TYPE = new Type<>(Incoming.id("fire"));
    public static final StreamCodec<ByteBuf, Orders> CODEC = WeaponType.STREAM_CODEC.map(Orders::new, Orders::weapon);
    @Override public Type<Orders> type() { return TYPE; }

    private record Review(ServerLevel world, Vec3 point, Loadout order, long tick) {}
    static void initialize(SecondKey.Queue keys) {
        var reviews = new java.util.WeakHashMap<ServerPlayer, Review>();
        PayloadTypeRegistry.serverboundPlay().register(TYPE, CODEC);
        PayloadTypeRegistry.serverboundPlay().register(MapShot.TYPE, MapShot.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(MapShot.Routed.TYPE, MapShot.Routed.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(MapShot.Routed.TYPE, (packet, context) ->
                request(context.player(), packet.shot().weapon(), packet.shot(), reviews, keys, packet.via()));
        ServerPlayNetworking.registerGlobalReceiver(MapShot.TYPE, (packet, context) ->
                request(context.player(), packet.weapon(), packet, reviews, keys, Waypoints.NONE));
        ServerPlayNetworking.registerGlobalReceiver(TYPE, (packet, context) -> {
            if (packet.weapon != WeaponType.ROCKET) request(context.player(), packet.weapon, null, reviews, keys, Waypoints.NONE);
        });
        ServerPlayNetworking.registerGlobalReceiver(FireGrad.TYPE, (packet, context) ->
                request(context.player(), WeaponType.ROCKET, null, reviews, keys, Waypoints.NONE));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> reviews.remove(handler.player));
    }

    private static void request(ServerPlayer p, WeaponType weapon, MapShot map, java.util.Map<ServerPlayer, Review> reviews, SecondKey.Queue keys, Waypoints via) {
        if (!p.isAlive() || p.isSpectator() || map == null && !p.isUsingItem()) return;
        var held = map == null ? p.getItemInHand(p.getUsedItemHand()) : p.getMainHandItem();
        if (held.getItem() != Content.DESIGNATOR || map == null && held != p.getUseItem()
                || p.getCooldowns().isOnCooldown(held)) return;
        var w = p.level();
        var rules = w.getGameRules();
        var order = WorldRules.read(rules).clamp(held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT));
        if (order.weapon() != weapon) return;
        boolean op = p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
        p.getCooldowns().addCooldown(held, 10);
        if (!op && !rules.get(WorldRules.EVERYONE)) {
            p.sendOverlayMessage(Component.translatable("incoming.no_permission"));
            return;
        }
        var sight = map == null ? FireGrad.sight(p) : null;
        var point = map != null ? map.target(p) : sight == null ? null : sight.point();
        if (point == null || !p.mayInteract(w, BlockPos.containing(point))) {
            p.sendOverlayMessage(Component.translatable("incoming.target_not_found.aim"));
            return;
        }
        if (!via.isEmpty()) {
            if (order.nuclear() || held.has(Content.LAUNCHERS) || !weapon.spec().route().waypoints()) {
                p.sendOverlayMessage(Component.translatable("incoming.route.unsupported",weapon.displayName()));
                return;
            }
            for (var mark : via.points()) {
                if (!mark.isFinite() || !Survey.within(p,BlockPos.containing(mark))) {
                    p.sendOverlayMessage(Component.translatable("incoming.route.out_of_range", VirtualFlights.RANGE));
                    return;
                }
            }
            if (!via.within(weapon, p.position(), point)) {
                p.sendOverlayMessage(Component.translatable("incoming.route.too_long", weapon.displayName(),
                        Math.ceil(via.length(p.position(),point) / 1000),weapon.spec().route().reach() / 1000));
                return;
            }
        }
        keys.cancel(p);
        Review prior = reviews.remove(p);
        if (DeviceBlock.assign(p, held, order, point)) return;
        if (weapon == WeaponType.ROCKET) {
            FireGrad.fire(p, held, order, point);
            return;
        }
        if (order.nuclear()) {
            if ((!op && rules.get(WorldRules.OPS_ONLY)) || !rules.get(WorldRules.NUCLEAR)) {
                p.sendOverlayMessage(Component.translatable(rules.get(WorldRules.NUCLEAR) ? "incoming.nuke.ops_only" : "incoming.nuke.disabled"));
                return;
            }
            long now = w.getGameTime();
            if (prior == null || prior.world != w || !prior.order.equals(order) || now - prior.tick > 200
                    || now < prior.tick + 60 || point.distanceToSqr(prior.point) > 1) {
                reviews.put(p, new Review(w, point, order, now));
                p.sendSystemMessage(Component.translatable("incoming.fabric.review", order.nuke().yieldKt(),
                        BlockPos.containing(point).toShortString()));
                return;
            }
            point = prior.point;
            if (!op) {
                keys.offer(p, point, order, map == null ? p.getUsedItemHand() : net.minecraft.world.InteractionHand.MAIN_HAND,
                        w.getServer().getPlayerList().getPlayers());
                return;
            }
        }
        execute(p, held, order, point, false, via, sight == null ? null : sight.subject(), map != null);
    }

    static boolean execute(ServerPlayer p, net.minecraft.world.item.ItemStack held, Loadout order, Vec3 point, boolean warning) {
        return execute(p, held, order, point, warning, Waypoints.NONE, null, false);
    }

    private static boolean execute(ServerPlayer p, net.minecraft.world.item.ItemStack held, Loadout order, Vec3 point,
                                   boolean warning, Waypoints via, UUID sighted, boolean surfaceOrder) {
        var w = p.level();
        var inventory = p.getInventory();
        Item item = ammunition(order.weapon());
        boolean extra = order.nuclear() && order.weapon() != WeaponType.NUKE;
        if (!p.isCreative() && (shortage(p, item, order.count()) || extra && shortage(p, Content.NUCLEAR_WARHEAD, 1))) return false;
        int wait = launch(w, p.getEyePosition().add(0, 2, 0), point, order, p.getUUID(), p, warning, via, sighted, LaunchOrders.mobile(p, order.weapon(), point), !p.isCreative(), surfaceOrder);
        if (wait == 0) {
            p.sendOverlayMessage(Component.translatable("incoming.launch_failed"));
            return false;
        }
        if (!p.isCreative()) {
            consume(inventory, item, order.count());
            if (extra) consume(inventory, Content.NUCLEAR_WARHEAD, 1);
        }
        p.getCooldowns().addCooldown(held, wait);
        p.sendOverlayMessage(order.nuclear() ? Component.translatable("incoming.fabric.armed", order.nuke().yieldKt())
                : Component.translatable("incoming.salvo.started." + order.weapon().getSerializedName(), order.count(), order.spread()));
        return true;
    }

    static Item ammunition(WeaponType weapon) {
        return weapon.spec().munition().item().get();
    }

    static boolean shortage(ServerPlayer player, Item item, int required) {
        Inventory inventory = player.getInventory();
        int total = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.getItem() == item) total += stack.getCount();
        }
        if (total >= required) return false;
        player.sendOverlayMessage(Component.translatable("incoming.munitions.short",
                item.getDefaultInstance().getHoverName(), required, total));
        return true;
    }

    static void consume(Inventory inventory, Item item, int amount) {
        for (int i = 0; i < inventory.getContainerSize() && amount > 0; i++) {
            if (inventory.getItem(i).getItem() == item) amount -= inventory.removeItem(i, amount).getCount();
        }
    }

    static int launch(ServerLevel world, Vec3 from, Vec3 point, Loadout order, UUID owner, ServerPlayer actor) {
        return launch(world, from, point, order, owner, actor, false, Waypoints.NONE);
    }

    static int launch(ServerLevel world, Vec3 from, Vec3 point, Loadout order, UUID owner,
                      ServerPlayer actor, boolean warning, Waypoints via) {
        return launch(world, from, point, order, owner, actor, warning, via, null, null, false, false);
    }

    static int fromPad(ServerLevel world, Launcher pad, Vec3 from, Vec3 point, Loadout order, UUID owner, ServerPlayer p) {
        return launch(world, from, point, order, owner, p, false, Waypoints.NONE, null, pad, false, false);
    }

    private static int launch(ServerLevel world, Vec3 from, Vec3 point, Loadout order, UUID owner,
                              ServerPlayer actor, boolean warning, Waypoints via, UUID sighted, Launcher rack, boolean paid, boolean surfaceOrder) {
        if (order.weapon() == WeaponType.ROCKET || !from.isFinite() || !point.isFinite()
                || VirtualFlights.get(world).size() + order.count() > VirtualFlights.LIMIT
                || from.distanceToSqr(point) > (VirtualFlights.RANGE + 5) * (VirtualFlights.RANGE + 5) || (order.nuclear() && !world.getGameRules().get(WorldRules.NUCLEAR))) return 0;
        var rounds = new ArrayList<Strike>();
        int delay = 10;
        if (warning && order.nuclear()) {
            int flight = order.weapon() == WeaponType.NUKE ? world.getGameRules().get(WorldRules.FLIGHT) : 0;
            delay = Math.max(delay, 1800 - flight);
        }
        var rng = world.getRandom();
        long seed = rng.nextLong();
        for (int i = 0; i < order.count(); i++) {
            double angle = rng.nextDouble() * Math.PI * 2;
            double radius = Math.sqrt(rng.nextDouble()) * order.spread();
            Vec3 aim = point.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            var pos = BlockPos.containing(aim);
            if (!world.getWorldBorder().isWithinBounds(pos) || actor != null && !actor.mayInteract(world, pos)) return 0;
            Vec3 rail = from;
            if (rack != null) {
                var cell = rack.reserve(world.getGameTime(), Math.max(delay, rack.rack().minReady()), rack.rack().busyTicks());
                rail = rack.railPoint(cell[0]);
                delay = cell[1];
                if (!FireGrad.loaded(world, rail, rail, 1) || !world.getWorldBorder().isWithinBounds(BlockPos.containing(rail))) return 0;
            }
            ua.zentix.incoming.guidance.Route route;
            BlockPos underground = null;
            if (order.weapon() == WeaponType.BUNKER) {
                Vec3 surface = BomberFlight.surface(world, aim);
                if (actor != null && !actor.mayInteract(world, BlockPos.containing(surface))) return 0;
                if (!surfaceOrder && surface.y - aim.y >= 4) underground = pos;
                aim = surface;
                var approach = BomberFlight.approach(from, aim, via);
                rail = approach.start();
                route = approach.route();
                if (!world.getWorldBorder().isWithinBounds(BlockPos.containing(rail))) return 0;
            } else route = LaunchOrders.route(rack, order.weapon().spec(), rail, aim, via, seed, i, order.count());
            var strike = Strike.queue(world, rail, aim, order, owner, delay, rack, route);
            if (underground != null) strike.bunkerGoal(underground);
            if (paid && i > 0 && !order.nuclear()) strike.markPaid();
            if (sighted != null) strike.sight(sighted);
            rounds.add(strike);
            delay += order.weapon().spec().salvoGap(rng);
        }
        if (order.weapon() == WeaponType.BUNKER) {
            for (var round : rounds) VirtualFlights.park(world, round);
        } else for (var round : rounds) {
            if (!world.addFreshEntity(round)) {
                rounds.forEach(Strike::discard);
                return 0;
            }
        }
        if (world.getGameRules().get(WorldRules.WARNINGS)) Strike.warn(world, point, order);
        return delay;
    }
}
