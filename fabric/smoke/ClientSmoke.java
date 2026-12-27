package ua.zentix.incoming.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.strike.Loadout;

/** Allow the resource reload and several rendered frames before probing the editor. */
public final class ClientSmoke implements ClientModInitializer {
    private int ticks;
    private int titleTicks;
    private int editorTicks;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 200 == 0) {
                System.out.println("Smoke screen " + client.gui.screen() + " overlay " + client.gui.overlay());
            }
            if (ticks > 1200) throw new AssertionError("Timed out waiting for menu and editor");
            if (client.gui.overlay() != null) return;
            if (client.gui.screen() instanceof TitleScreen && ++titleTicks == 20) {
                if (client.getSoundManager().getSoundEvent(ua.zentix.incoming.Incoming.id("designator.lock")) == null) {
                    throw new AssertionError("No designator lock event after reload");
                }
                System.out.println("INCOMING_SMOKE_TITLE");
                client.gui.setScreen(new DesignatorScreen(InteractionHand.MAIN_HAND, Loadout.DEFAULT));
            } else if (client.gui.screen() instanceof DesignatorScreen && ++editorTicks == 20) {
                System.out.println("INCOMING_SMOKE_EDITOR");
                client.stop();
            }
        });
    }
}
