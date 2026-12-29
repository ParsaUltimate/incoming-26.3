package ua.zentix.incoming.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import ua.zentix.incoming.CameraLink;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.GradRocket;
import ua.zentix.incoming.Incoming;
import ua.zentix.incoming.Strike;
import ua.zentix.incoming.SecondKey;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import ua.zentix.incoming.nuclear.model.FireballModel;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.sound.Noise;

final class FlightView {
    private final Map<Strike, Engine> engines = new HashMap<>();
    private final KeyMapping secondKey = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(SecondKey.KEY, InputConstants.KEY_PERIOD, KeyMapping.Category.MISC));
    private final KeyMapping map = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.incoming.map", InputConstants.KEY_COMMA, KeyMapping.Category.MISC));
    private final KeyMapping camera = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(Incoming.CAMERA_KEY, InputConstants.KEY_N, KeyMapping.Category.MISC));
    private Entity riding;
    private int flash;

    void initialize() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudElementRegistry.addLast(Incoming.id("flash"), (g, delta) -> {
            if (flash > 0) g.fill(0, 0, g.guiWidth(), g.guiHeight(), (flash << 24) | 0xfff3dd);
        });
    }

    private void tick(Minecraft mc) {
        flash = 0;
        engines.entrySet().removeIf(entry -> entry.getKey().isRemoved() || entry.getKey().level() != mc.level);
        if (mc.level == null || mc.player == null) {
            riding = null;
            return;
        }
        if (secondKey.consumeClick() && mc.gui.screen() == null && ClientPlayNetworking.canSend(SecondKey.TYPE)) {
            ClientPlayNetworking.send(new SecondKey());
        }
        if (map.consumeClick() && mc.gui.screen() == null && mc.getCameraEntity() == mc.player
                && mc.player.getMainHandItem().getItem() == Content.DESIGNATOR) mc.gui.setScreen(new TargetMap());
        boolean toggle = camera.consumeClick();
        if (riding != null && (toggle || riding.isRemoved() || riding.level() != mc.level || !mc.player.isAlive()
                || riding != mc.getCameraEntity())) {
            if (mc.getCameraEntity() == riding) mc.setCameraEntity(mc.player);
            riding = null;
            toggle = false;
        }
        if (riding instanceof Strike s && (s.getType() == Content.LOITER || s.getType() == Content.DRONE)
                && mc.player.tickCount % 2 == 0 && ClientPlayNetworking.canSend(CameraLink.TYPE)) {
            ClientPlayNetworking.send(new CameraLink(s.getId(), s.getYRot(), s.getXRot()));
        }
        Entity nearest = null;
        int trailBudget = 48;
        for (var entity : mc.level.entitiesForRendering()) {
            if (entity.isInvisible()) continue;
            if (trailBudget > 0 && FlightEffects.trail(mc, entity)) trailBudget--;
            if (entity instanceof Strike strike) {
                if (strike.getType() == Content.BURST) {
                    if (!mc.options.hideLightningFlash().get() && strike.flightAge() >= 0 && strike.flightAge() < 40) {
                        double b = FireballModel.brightness((strike.flightAge() + 1) / 20.0, Math.max(1, strike.yieldKt()));
                        flash = Math.max(flash, (int) (155 * Math.clamp(b, 0, 1) / (1 + strike.distanceToSqr(mc.player) / 40000)));
                    }
                    continue;
                }
                if (engines.size() < 16 && !engines.containsKey(strike)) {
                    Engine engine = new Engine(strike);
                    engines.put(strike, engine);
                    mc.getSoundManager().play(engine);
                }
                if (strike.operatorId() != mc.player.getId()) continue;
            } else if (!(entity instanceof GradRocket rocket) || rocket.operatorId() != mc.player.getId()) continue;
            if (toggle && (nearest == null || entity.distanceToSqr(mc.player) < nearest.distanceToSqr(mc.player))) nearest = entity;
        }
        if (nearest != null && mc.getCameraEntity() == mc.player) {
            riding = nearest;
            mc.setCameraEntity(riding);
        }
    }

    private static final class Engine extends AbstractTickableSoundInstance {
        private final Strike entity;
        private double previous = -1;

        Engine(Strike e) {
            super(sound(e), SoundSource.HOSTILE, SoundInstance.createUnseededRandom());
            entity = e;
            looping = true;
            attenuation = SoundInstance.Attenuation.NONE;
            tick();
        }

        private static SoundEvent sound(Strike e) {
            var type = e.getType();
            if (type == Content.DRONE) return ModSounds.DRONE_ENGINE;
            if (type == Content.LOITER) return ModSounds.LOITER_ENGINE;
            if (type == Content.MISSILE) return ModSounds.MISSILE_ENGINE;
            if (type == Content.BOMBER) return ModSounds.BOMBER_ENGINE;
            if (type == Content.BOMB) return ModSounds.BOMB_FALL;
            return ModSounds.BOOSTER_ENGINE;
        }

        @Override public void tick() {
            var mc = Minecraft.getInstance();
            var listener = mc.getCameraEntity();
            if (entity.isRemoved() || entity.level() != mc.level || listener == null) { stop(); return; }
            x = entity.getX();
            y = entity.getY();
            z = entity.getZ();
            double distance = entity.distanceTo(listener);
            double radial = previous < 0 ? 0 : Math.clamp((distance - previous) * 20, -140, 180);
            previous = distance;
            float shift = (float) (Noise.SOUND / (Noise.SOUND + radial));
            pitch += (shift - pitch) * 0.3f;
            volume = (float) (0.72 / (1 + distance * distance / 2500));
        }
    }
}
