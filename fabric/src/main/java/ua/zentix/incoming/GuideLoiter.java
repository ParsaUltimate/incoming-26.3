package ua.zentix.incoming;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

/** Camera click orders a dive. A scoped click instead requests a fresh server ray cast. */
public record GuideLoiter(int entity, boolean sight) implements CustomPacketPayload {
    public static final Type<GuideLoiter> TYPE = new Type<>(Incoming.id("guide_loiter"));
    public static final StreamCodec<ByteBuf, GuideLoiter> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, GuideLoiter::entity, ByteBufCodecs.BOOL, GuideLoiter::sight, GuideLoiter::new);
    @Override public Type<GuideLoiter> type() { return TYPE; }

    boolean apply(ServerPlayer player) {
        var w = player.level();
        if (!player.isAlive() || player.isSpectator()
                || !w.getGameRules().get(WorldRules.EVERYONE)
                && !player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) return false;
        var stack = sight ? player.getUseItem() : player.getMainHandItem();
        if (stack.getItem() != Content.DESIGNATOR || player.getCooldowns().isOnCooldown(stack)
                || sight && stack.getOrDefault(Content.LOADOUT, Loadout.DEFAULT).weapon() != WeaponType.LOITER
                || !(w.getEntity(entity) instanceof Strike strike) || strike.getType() != Content.LOITER && (sight || strike.getType() != Content.DRONE)
                || !player.getUUID().equals(strike.owner()) || strike.yieldKt() != 0
                || !strike.airborne() || strike.isRemoved() || strike.distanceToSqr(player) > 320 * 320) return false;
        var aim = sight ? FireGrad.sight(player) : CameraLink.sight(player, strike);
        if (aim == null) {
            player.sendOverlayMessage(Component.translatable("incoming.target_not_found"));
            return false;
        }
        var point = aim.point();
        var pos = BlockPos.containing(point);
        if (!w.getWorldBorder().isWithinBounds(pos) || !player.mayInteract(w, pos) || !strike.redirect(point, !sight))
            return false;
        strike.sight(aim.subject());
        player.getCooldowns().addCooldown(stack, 5);
        player.sendOverlayMessage(Component.translatable("incoming.retargeted", BlockPos.containing(point).toShortString()));
        return true;
    }
}
