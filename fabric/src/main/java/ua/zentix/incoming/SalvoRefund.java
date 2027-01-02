package ua.zentix.incoming;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.Entity;
import ua.zentix.incoming.strike.WeaponType;

/** Only subsequent, paid salvo rounds waiting for ignition carry a refundable reservation. */
final class SalvoRefund {
    private SalvoRefund() {}
    private record Bill(UUID owner, WeaponType weapon) {}

    static void cancel(MinecraftServer server, List<Entity> removed) {
        var bills = new HashMap<Bill,Integer>();
        for (var entity : removed) {
            if (entity instanceof GradRocket rocket && rocket.cancelPaid()) {
                bills.merge(new Bill(rocket.owner(), WeaponType.ROCKET), 1, Integer::sum);
            } else if (entity instanceof Strike strike) {
                var weapon = strike.cancelPaid();
                if (weapon != null) bills.merge(new Bill(strike.owner(), weapon), 1, Integer::sum);
            }
        }
        bills.forEach((bill, count) -> {
            var owner = server.getPlayerList().getPlayer(bill.owner());
            if (owner != null) give(owner, bill.weapon(), count);
        });
    }

    static void give(ServerPlayer owner, WeaponType weapon, int count) {
        var item = Orders.ammunition(weapon);
        boolean grad = weapon == WeaponType.ROCKET;
        int left = count;
        while (left > 0) {
            var stack = item.getDefaultInstance();
            int units = Math.min(left, grad ? FireGrad.PACK : stack.getMaxStackSize());
            if (grad) {
                if (units != FireGrad.PACK) stack.set(Content.ROUNDS, units);
            } else stack.setCount(units);
            owner.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
            left -= units;
        }
        owner.sendSystemMessage(Component.translatable("incoming.munitions.refunded" + (grad ? ".rounds" : ""),
                item.getDefaultInstance().getHoverName(), count));
    }
}
