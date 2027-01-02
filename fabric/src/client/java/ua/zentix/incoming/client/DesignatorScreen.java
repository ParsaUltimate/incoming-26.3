package ua.zentix.incoming.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.ClearLinks;
import ua.zentix.incoming.SetLoadout;
import ua.zentix.incoming.strike.Loadout;

/** Settings editor. Closing without Done leaves the original component untouched. */
final class DesignatorScreen extends Screen {
    private final InteractionHand hand;
    private Loadout selected;
    private Button weapon;
    private Button count;
    private Button spread, payload, burst, power;

    DesignatorScreen(InteractionHand hand, Loadout selected) {
        super(Component.translatable("incoming.remote.title"));
        this.hand = hand;
        this.selected = selected;
    }

    @Override
    protected void init() {
        int left = width / 2 - 100;
        int top = height / 2 - 80;
        weapon = button(left, top, 200, Component.empty(), () -> select(selected.withWeapon(selected.weapon().next())));
        count = row(left, top + 24, () -> select(selected.withCount(selected.count() - 1)),
                () -> select(selected.withCount(selected.count() + 1)));
        spread = row(left, top + 48, () -> select(selected.withSpread(selected.spread() - 1)),
                () -> select(selected.withSpread(selected.spread() + 1)));
        payload = button(left, top + 72, 200, Component.empty(),
                () -> select(selected.withNuke(selected.nuke().withOnCarrier(!selected.nuke().onCarrier()))));
        power = row(left, top + 96, () -> adjust(-1), () -> adjust(1));
        burst = button(left, top + 120, 200, Component.empty(),
                () -> select(selected.withNuke(selected.nuke().withAirBurst(!selected.nuke().airBurst()))));
        button(left, top + 148, 98, CommonComponents.GUI_CANCEL, this::onClose);
        button(left + 102, top + 148, 98, CommonComponents.GUI_DONE, () -> {
            if (minecraft.player != null && minecraft.player.getItemInHand(hand).getItem() == Content.DESIGNATOR
                    && ClientPlayNetworking.canSend(SetLoadout.TYPE)) {
                ClientPlayNetworking.send(new SetLoadout(hand, selected));
            }
            onClose();
        });
        if (minecraft.player != null && minecraft.player.getItemInHand(hand).has(Content.LAUNCHERS)) {
            button(left, top + 172, 200, Component.translatable("incoming.fabric.unlink"), () -> {
                if (ClientPlayNetworking.canSend(ClearLinks.TYPE)) ClientPlayNetworking.send(new ClearLinks(hand));
                onClose();
            });
        }
        select(selected);
    }

    private Button row(int x, int y, Runnable minus, Runnable plus) {
        button(x, y, 22, Component.literal("−"), minus);
        button(x + 178, y, 22, Component.literal("+"), plus);
        Button label = button(x + 24, y, 152, Component.empty(), () -> {});
        label.active = false;
        return label;
    }

    private Button button(int x, int y, int w, Component label, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, w, 20).build());
    }

    private void adjust(int amount) {
        if (selected.nuclear()) select(selected.withNuke(selected.nuke().withYield(selected.nuke().yieldKt() + amount)));
    }

    private void select(Loadout requested) {
        selected = IncomingClient.limits().clamp(requested);
        boolean nuclear = selected.nuclear();
        payload.active = IncomingClient.limits().carrierNukes() && Loadout.carriesNuke(selected.weapon());
        payload.setMessage(Component.translatable("incoming.remote.warhead." + (nuclear ? "nuclear" : "conventional")));
        burst.active = nuclear && selected.weapon().spec().warhead().chooseBurst();
        burst.setMessage(Component.translatable("incoming.remote.burst." +
                (burst.active && selected.nuke().airBurst() ? "air" : "ground")));
        power.setMessage(nuclear ? Component.translatable("incoming.remote.yield", selected.nuke().yieldKt(), "") : Component.literal("—"));
        weapon.setMessage(selected.weapon().displayName());
        count.setMessage(Component.translatable("incoming.remote.count", selected.count()));
        spread.setMessage(Component.translatable("incoming.remote.spread", selected.spread()));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 97, 0xFFFFFFFF);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
