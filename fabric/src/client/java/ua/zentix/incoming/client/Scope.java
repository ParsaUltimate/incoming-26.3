package ua.zentix.incoming.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.LoadoutLimits;
import ua.zentix.incoming.SetLoadout;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.strike.Loadout;

import java.util.Locale;

/** The sight only displays loaded client terrain. The readout never authorizes a strike. */
public final class Scope {
    public static final float ZOOM = 4;
    private static final double RANGE = 400;
    private Component readout;
    private java.util.UUID locked;

    public static boolean active(AbstractClientPlayer player) {
        var mc = Minecraft.getInstance();
        return player != null && player == mc.player && player == mc.getCameraEntity()
                && mc.options.getCameraType().isFirstPerson() && player.isUsingItem()
                && player.getUseItem().getItem() == Content.DESIGNATOR;
    }

    static void initialize() {
        Scope scope = new Scope();
        ClientTickEvents.END_CLIENT_TICK.register(scope::update);
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, original -> (graphics, delta) -> {
            if (active(Minecraft.getInstance().player)) scope.draw(graphics);
            else original.extractRenderState(graphics, delta);
        });
    }

    public static boolean scroll(double vertical) {
        var p = Minecraft.getInstance().player;
        if (!active(p) || !ClientPlayNetworking.canSend(SetLoadout.TYPE)) return false;
        var hand = p.getUsedItemHand();
        var held = p.getItemInHand(hand);
        if (held.getItem() != Content.DESIGNATOR) return false;
        var current = held.getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
        var next = LoadoutLimits.DEFAULT.clamp(current.withWeapon(
                vertical < 0 ? current.weapon().next() : current.weapon().previous()));
        held.set(Content.LOADOUT, next);
        ClientPlayNetworking.send(new SetLoadout(hand, next));
        p.sendOverlayMessage(Component.translatable("incoming.weapon.selected",
                next.weapon().displayName()).withStyle(ChatFormatting.GOLD));
        return true;
    }

    private void update(Minecraft mc) {
        readout = null;
        var previous = locked;
        locked = null;
        var p = mc.player;
        if (!active(p) || mc.level == null) return;
        var from = p.getEyePosition();
        var wall = p.pick(RANGE, 1, false);
        var end = wall.getLocation();
        var hit = ProjectileUtil.getEntityHitResult(p, from, end,
                p.getBoundingBox().expandTowards(end.subtract(from)).inflate(1),
                candidate -> candidate.isPickable() && !candidate.isSpectator(), from.distanceToSqr(end));
        Component label;
        if (hit != null) {
            locked = hit.getEntity().getUUID();
            if (!locked.equals(previous)) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(ModSounds.DESIGNATOR_LOCK, 1.0f, 0.6f));
            }
            label = hit.getEntity().getDisplayName();
            end = hit.getLocation();
        } else if (wall instanceof BlockHitResult block && wall.getType() == HitResult.Type.BLOCK) {
            label = mc.level.getBlockState(block.getBlockPos()).getBlock().getName();
        } else {
            return;
        }
        readout = Component.translatable("incoming.hud.target", label,
                String.format(Locale.ROOT, "%.0f", from.distanceTo(end)));
    }

    private void draw(GuiGraphicsExtractor g) {
        var mc = Minecraft.getInstance();
        int w = g.guiWidth(), h = g.guiHeight(), cx = w / 2, cy = h / 2;
        var font = mc.font;
        int r = Math.min(w, h) / 2 - 10;

        // Darkened edges: eyepiece.
        g.fill(0, 0, w, cy - r, 0xB0000000);
        g.fill(0, cy + r, w, h, 0xB0000000);
        g.fill(0, cy - r, cx - r, cy + r, 0xB0000000);
        g.fill(cx + r, cy - r, w, cy + r, 0xB0000000);

        int red = locked != null ? 0xFFFF4030 : 0xFFE8E8E8;
        // Gapped crosshair and rangefinder ticks.
        g.fill(cx - 30, cy, cx - 4, cy + 1, red);
        g.fill(cx + 4, cy, cx + 30, cy + 1, red);
        g.fill(cx, cy - 30, cx + 1, cy - 4, red);
        g.fill(cx, cy + 4, cx + 1, cy + 30, red);
        for (int i = 1; i <= 4; i++) g.fill(cx - 3, cy + 6 * i + 4, cx + 4, cy + 6 * i + 5, 0x80E8E8E8);
        g.fill(cx, cy, cx + 1, cy + 1, red);
        var chosen = mc.player.getUseItem().getOrDefault(Content.LOADOUT, Loadout.DEFAULT);
        Component weapon = chosen.count() > 1 || chosen.spread() > 0
                ? Component.translatable("incoming.hud.loadout.salvo", chosen.weapon().displayName(), chosen.count(), chosen.spread())
                : Component.translatable("incoming.hud.loadout", chosen.weapon().displayName());
        g.centeredText(font, readout == null ? Component.translatable("incoming.target_not_found") : readout,
                cx, cy + 40, 0xFFFFFFFF);
        g.centeredText(font, weapon.copy().withStyle(ChatFormatting.GOLD), cx, cy + 52, 0xFFFFFFFF);
    }
}
