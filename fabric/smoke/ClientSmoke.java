package ua.zentix.incoming.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import java.nio.file.Path;
import java.nio.file.Files;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.SetLoadout;
import ua.zentix.incoming.strike.WeaponType;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.strike.Loadout;

/** Allow the resource reload and several rendered frames before probing the editor. */
public final class ClientSmoke implements ClientModInitializer {
    private int ticks;
    private boolean sent;
    private int titleTicks;
    private int editorTicks;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 200 == 0) {
                System.out.println("Smoke screen " + client.gui.screen() + " overlay " + client.gui.overlay());
            }
            if (client.gui.screen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen failed) {
                throw new AssertionError("Loopback disconnected: " + failed.getNarrationMessage().getString());
            }
            if (ticks > 1600) throw new AssertionError("Timed out waiting for title, editor or settings sync");
            if (client.gui.overlay() != null) return;
            if (client.gui.screen() instanceof TitleScreen && ++titleTicks == 20) {
                if (client.getSoundManager().getSoundEvent(ua.zentix.incoming.Incoming.id("designator.lock")) == null) {
                    throw new AssertionError("No designator lock event after reload");
                }
                System.out.println("INCOMING_SMOKE_TITLE");
                client.gui.setScreen(new DesignatorScreen(InteractionHand.MAIN_HAND, Loadout.DEFAULT));
            } else if (client.gui.screen() instanceof DesignatorScreen && ++editorTicks == 20) {
                System.out.println("INCOMING_SMOKE_EDITOR");
                if (!Files.exists(Path.of("test-port"))) {
                    client.stop();
                    return;
                }
                String host;
                try {
                    host = "127.0.0.1:" + Integer.parseInt(Files.readString(Path.of("test-port")).trim());
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException(ex);
                }
                ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(host),
                        new ServerData("Incoming smoke", host, ServerData.Type.OTHER), false, null);
            } else if (client.player != null && client.player.getMainHandItem().getItem() == Content.DESIGNATOR
                    && IncomingClient.limits().maxSalvo() == 7 && ClientPlayNetworking.canSend(SetLoadout.TYPE)) {
                if (!sent) {
                    sent = true;
                    ClientPlayNetworking.send(new SetLoadout(InteractionHand.MAIN_HAND,
                            Loadout.DEFAULT.withWeapon(WeaponType.ROCKET).withCount(99)));
                } else {
                    var result = client.player.getMainHandItem().get(Content.LOADOUT);
                    if (result != null && result.weapon() == WeaponType.ROCKET && result.count() == 7) {
                        System.out.println("INCOMING_SMOKE_SERVER_CLAMP");
                        client.stop();
                    }
                }
            }
        });
    }
}
