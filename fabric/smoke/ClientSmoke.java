package ua.zentix.incoming.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.strike.Loadout;

/** Allow the resource reload and several rendered frames before probing the editor. */
public final class ClientSmoke implements ClientModInitializer {
    private int titleTicks;
    private int editorTicks;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.gui.overlay() != null) return;
            if (client.gui.screen() instanceof TitleScreen && ++titleTicks == 20) {
                System.out.println("INCOMING_SMOKE_TITLE");
                client.gui.setScreen(new DesignatorScreen(InteractionHand.MAIN_HAND, Loadout.DEFAULT));
            } else if (client.gui.screen() instanceof DesignatorScreen && ++editorTicks == 20) {
                System.out.println("INCOMING_SMOKE_EDITOR");
                client.stop();
            }
        });
    }
}
