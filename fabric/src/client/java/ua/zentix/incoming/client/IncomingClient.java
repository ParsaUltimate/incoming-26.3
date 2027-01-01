package ua.zentix.incoming.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.FireGrad;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import ua.zentix.incoming.LoadoutLimits;
import ua.zentix.incoming.SetLoadout;
import ua.zentix.incoming.strike.Loadout;

public final class IncomingClient implements ClientModInitializer {
    // Client thread only. Never retain the previous server's policy.
    private static LoadoutLimits limits = LoadoutLimits.DEFAULT;

    static LoadoutLimits limits() {
        return limits;
    }

    @Override
    public void onInitializeClient() {
        PlumeVolume.initialize();
        FlightEffects.initialize();
        new ua.zentix.incoming.client.fx.FuelEffects().initialize();
        ClientPlayNetworking.registerGlobalReceiver(ua.zentix.incoming.Survey.Surface.TYPE, (packet, context) -> {
            if (context.client().gui.screen() instanceof TargetMap map) map.receive(packet.point());
        });
        SamRenderer.initialize();
        LauncherRenderer.initialize();
        Scope.initialize();
        new FlightView().initialize();
        EntityRendererRegistry.register(Content.ROCKET, c -> new GradRenderer<>(c, "rocket"));
        EntityRendererRegistry.register(Content.DRONE, c -> new GradRenderer<>(c, "drone", "prop", "booster"));
        EntityRendererRegistry.register(Content.MISSILE, c -> new GradRenderer<>(c, "missile", "booster", "wing_l", "wing_r", "intake"));
        EntityRendererRegistry.register(Content.LOITER, c -> new GradRenderer<>(c, "loiter", "prop", "wings"));
        EntityRendererRegistry.register(Content.BOMBER, c -> new GradRenderer<>(c, "bomber", "door_l_in", "door_l_out", "door_r_in", "door_r_out"));
        EntityRendererRegistry.register(Content.BOMB, c -> new GradRenderer<>(c, "bomb"));
        EntityRendererRegistry.register(Content.BALLISTIC, c -> new GradRenderer<>(c, "icbm"));
        EntityRendererRegistry.register(Content.SAM_SHOT, c -> new GradRenderer<>(c, "interceptor"));
        EntityRendererRegistry.register(Content.BURST, CloudRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(LoadoutLimits.TYPE, (packet, context) -> limits = packet);
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> limits = LoadoutLimits.DEFAULT);
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (!level.isClientSide() || !player.isShiftKeyDown() || player.isSpectator()) return InteractionResult.PASS;
            var held = player.getItemInHand(hand);
            if (held.getItem() != Content.DESIGNATOR || !ClientPlayNetworking.canSend(SetLoadout.TYPE)) {
                return InteractionResult.PASS;
            }
            Minecraft.getInstance().gui.setScreen(new DesignatorScreen(hand, held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT)));
            return InteractionResult.SUCCESS;
        });
        ItemTooltipCallback.EVENT.register((stack, context, flags, lines) -> {
            if (stack.getItem() == Content.GRAD_ROCKETS) {
                lines.add(Component.translatable("item.incoming.munition.rounds", FireGrad.rounds(stack), FireGrad.PACK));
            }
            if (stack.getItem() == Content.DESIGNATOR) {
                var chosen = stack.getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
                lines.add(Component.translatable("item.incoming.strike_designator.loadout", chosen.weapon().displayName(),
                        chosen.count(), chosen.spread()).withStyle(ChatFormatting.GOLD));
                lines.add(Component.translatable("item.incoming.strike_designator.hint.menu").withStyle(ChatFormatting.GRAY));
            }
        });
    }
}
