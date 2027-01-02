package ua.zentix.incoming;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;

public final class Incoming implements ModInitializer {
    public static final String MOD_ID = "incoming";
    public static final String CAMERA_KEY = "key.incoming.camera";

    public static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(MOD_ID, name);
    }

    @Override
    public void onInitialize() {
        Content.initialize();
        GridLights.initialize();
        GridNetwork.initialize();
        BunkerPath.initialize();
        ConventionalBlasts.initialize();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(
                server -> ua.zentix.incoming.nuclear.world.BlockResponse.clearCache());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(
                (server, resources, success) -> ua.zentix.incoming.nuclear.world.BlockResponse.clearCache());
        VirtualFlights.initialize();
        OrderedLaunches.initialize();
        FlightStatus.initialize();
        FlashEyes.initialize();
        NuclearHistory.initialize();
        PayloadTypeRegistry.clientboundPlay().register(FuelFire.TYPE, FuelFire.CODEC);
        FuelFires.initialize();
        Survey.initialize();
        var keys = new SecondKey.Queue();
        keys.initialize();
        IncomingCommands.initialize(keys);
        PayloadTypeRegistry.clientboundPlay().register(LoadoutLimits.TYPE, LoadoutLimits.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Impact.TYPE, Impact.CODEC);
        WorldRules.initialize();
        PayloadTypeRegistry.serverboundPlay().register(ClearLinks.TYPE, ClearLinks.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ClearLinks.TYPE, (packet, context) -> {
            var p = context.player();
            var stack = p.getItemInHand(packet.hand());
            if (p.isAlive() && !p.isSpectator() && stack.getItem() == Content.DESIGNATOR) stack.remove(Content.LAUNCHERS);
        });
        PayloadTypeRegistry.serverboundPlay().register(FireGrad.TYPE, FireGrad.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(GuideLoiter.TYPE, GuideLoiter.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(GuideLoiter.TYPE, (packet, context) -> packet.apply(context.player()));
        PayloadTypeRegistry.serverboundPlay().register(CameraLink.TYPE, CameraLink.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CameraLink.TYPE, (packet, context) -> packet.receive(context.player()));
        Orders.initialize(keys);
        PayloadTypeRegistry.serverboundPlay().register(SetLoadout.TYPE, SetLoadout.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SetLoadout.TYPE, (packet, context) -> {
            var player = context.player();
            var held = player.getItemInHand(packet.hand());
            if (player.isSpectator() || !player.isAlive() || held.getItem() != Content.DESIGNATOR) return;
            held.set(Content.LOADOUT, WorldRules.read(player.level().getGameRules()).clamp(packet.loadout()));
        });
    }
}
