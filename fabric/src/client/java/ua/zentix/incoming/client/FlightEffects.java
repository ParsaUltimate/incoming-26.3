package ua.zentix.incoming.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.Impact;
import ua.zentix.incoming.Strike;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.sound.Noise;
import ua.zentix.incoming.util.Wind;

/** The original sprite sequences run through the native 26.3 atlas and particle budget. */
final class FlightEffects extends SingleQuadParticle {
    private final SpriteSet frames;
    private final SimpleParticleType kind;
    private final float start;

    static void initialize() {
        for (var type : new SimpleParticleType[]{Content.SMOKE, Content.FIRE, Content.SPARK,
                Content.FLASH, Content.RING, Content.FIREBALL}) {
            ParticleProviderRegistry.getInstance().register(type, frames ->
                    (options, level, x, y, z, vx, vy, vz, random) ->
                            new FlightEffects(type, frames, level, x, y, z, vx, vy, vz));
        }
        ClientPlayNetworking.registerGlobalReceiver(Impact.TYPE, (packet, context) -> impact(context.client(), packet));
    }

    private FlightEffects(SimpleParticleType type, SpriteSet sprites, ClientLevel world,
                          double x, double y, double z, double vx, double vy, double vz) {
        super(world, x, y, z, sprites.get(0, 1));
        frames = sprites;
        kind = type;
        xd = vx;
        yd = vy;
        zd = vz;
        lifetime = 8;
        quadSize = 0.3f;
        friction = 0.93f;
        hasPhysics = false;
        if (type == Content.SMOKE) {
            lifetime = 35 + random.nextInt(25);
            gravity = -0.035f;
            roll = oRoll = random.nextFloat() * 6.28f;
        } else if (type == Content.SPARK) {
            lifetime = 12 + random.nextInt(12);
            gravity = 0.8f;
            hasPhysics = true;
            quadSize = 0.12f;
        } else if (type == Content.FIREBALL) {
            lifetime = 48;
            quadSize = 2.8f;
            gravity = -0.09f;
        } else if (type == Content.FLASH || type == Content.RING) {
            lifetime = type == Content.FLASH ? 3 : 12;
            quadSize = type == Content.FLASH ? 4 : 1;
        }
        start = quadSize;
    }

    @Override public Layer getLayer() { return Layer.TRANSLUCENT; }
    @Override public int getLightCoords(float delta) {
        return kind == Content.SMOKE ? super.getLightCoords(delta) : LightCoordsUtil.FULL_BRIGHT;
    }

    @Override public void tick() {
        super.tick();
        if (age >= lifetime) return;
        setSpriteFromAge(frames);
        float t = (float) age / lifetime;
        if (kind == Content.SMOKE) {
            var wind = Wind.at(level.getGameTime());
            xd += wind.x() * 0.0007;
            zd += wind.z() * 0.0007;
            quadSize = start + t * 1.8f;
            roll += 0.012f;
        }
        if (kind == Content.RING) quadSize = 1 + 11 * t;
        if (kind == Content.FIREBALL) quadSize = start + 3 * t;
        setAlpha((1 - t) * (kind == Content.SMOKE ? 0.68f : 1));
    }

    static boolean trail(Minecraft mc, Entity e) {
        var type = e.getType();
        if (type != Content.ROCKET && type != Content.MISSILE && type != Content.DRONE
                && type != Content.BALLISTIC && type != Content.SAM_SHOT) return false;
        if (type == Content.DRONE && ((Strike) e).flightAge() > 12) return false;
        if (e.distanceToSqr(mc.player) > 160 * 160) return false;
        var tail = e.position().subtract(e.getViewVector(1).scale(type == Content.MISSILE ? 3 : 1));
        mc.level.addParticle(Content.SMOKE, tail.x, tail.y, tail.z, 0, 0.015, 0);
        mc.level.addParticle(Content.FIRE, tail.x, tail.y, tail.z, 0, 0, 0);
        return true;
    }

    private static void impact(Minecraft mc, Impact event) {
        var world = mc.level;
        var listener = mc.getCameraEntity();
        var p = event.point();
        if (world == null || listener == null || !p.isFinite() || !Float.isFinite(event.power())) return;
        double d = listener.position().distanceTo(p);
        if (d > 512) return;
        int n = Math.clamp((int) event.power(), 1, 7);
        var sound = d < 48 ? ModSounds.BLAST_NEAR : d < 150 ? ModSounds.BLAST_MID : ModSounds.BLAST_FAR;
        var cue = new SimpleSoundInstance(sound.location(), SoundSource.HOSTILE, (float) (0.95 / (1 + d / 180)),
                1.1f - n * 0.035f, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, p.x, p.y, p.z, false);
        mc.getSoundManager().playDelayed(cue, (int) (d * 20 / Noise.SOUND));
        if (d > 192) return;
        if (!mc.options.hideLightningFlash().get()) world.addParticle(Content.FLASH, p.x, p.y, p.z, 0, 0, 0);
        world.addParticle(Content.RING, p.x, p.y, p.z, 0, 0, 0);
        world.addParticle(Content.FIREBALL, p.x, p.y + 0.5, p.z, 0, 0.12, 0);
        var rng = world.getRandom();
        for (int i = 0; i < n * 4; i++) {
            double theta = rng.nextDouble() * 2 * Math.PI, speed = rng.nextDouble() * 0.6;
            double x = speed * Math.cos(theta), z = speed * Math.sin(theta);
            world.addParticle(Content.SPARK, p.x, p.y, p.z, x, 0.15 + rng.nextDouble() * 0.7, z);
            world.addParticle(Content.SMOKE, p.x, p.y + 0.5, p.z, x * 0.5, 0.12 + speed * 0.3, z * 0.5);
        }
    }
}
