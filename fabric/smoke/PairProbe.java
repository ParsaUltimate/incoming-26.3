package ua.zentix.incoming;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Two networked non-operators. No direct calls to the order or second-key receivers. */
final class PairProbe {
    private ServerPlayer lead;
    private int players, elapsed;
    private boolean paid;
    void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var p = handler.player;
            var w = p.level();
            if (p.isCreative() || p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                throw new AssertionError("Expected a non-operator in survival");
            if (++players == 1) {
                lead = p;
                server.getGameRules().set(WorldRules.NUCLEAR,true,server);
                server.getGameRules().set(WorldRules.OPS_ONLY,false,server);
                server.getGameRules().set(WorldRules.EVERYONE,true,server);
                server.getGameRules().set(WorldRules.DESTRUCTION,false,server);
                w.setBlockAndUpdate(new BlockPos(8,245,24),Blocks.STONE.defaultBlockState());
                p.getInventory().setItem(1,Content.ICBM.getDefaultInstance());
            }
            var item = Content.DESIGNATOR.getDefaultInstance();
            item.set(Content.LOADOUT, p == lead ? Loadout.DEFAULT.withWeapon(WeaponType.NUKE) : Loadout.DEFAULT);
            p.setItemInHand(InteractionHand.MAIN_HAND,item);
            w.setBlockAndUpdate(new BlockPos(6 + players * 2,245,8),Blocks.STONE.defaultBlockState());
            p.teleportTo(6.5 + players * 2,246,8.5);
            if (players == 2) {

                System.out.println("INCOMING_PAIR_CONNECTED clients=2");
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (players != 2) return;
            // JOIN runs before all listeners have sent initial limits. Signal both clients after admission.
            if (++elapsed == 20) server.getGameRules().set(WorldRules.SPREAD,120,server);
            if (elapsed > 2200) throw new AssertionError("No second-key response");
            var orders = server.overworld().getEntities(Content.BALLISTIC, r -> true);
            if (orders.size() > 1) throw new AssertionError("Duplicate order");
            if (orders.isEmpty()) {
                if (lead.getInventory().getItem(1).getItem() != Content.ICBM) throw new AssertionError("Early payment");
                return;
            }
            if (!lead.getInventory().getItem(1).isEmpty() || !lead.getUUID().equals(orders.getFirst().owner()))
                throw new AssertionError("Wrong owner or payment");
            if (!paid) {
                paid = true;
                System.out.println("INCOMING_PAIR_PAID clients=2 charged=1 orders=1");
                server.getGameRules().set(WorldRules.SPREAD,121,server);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (!paid) throw new AssertionError("Client left before confirmation");
            if (--players == 0) server.halt(false);
        });
    }
}
