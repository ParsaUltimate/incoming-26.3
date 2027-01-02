package ua.zentix.incoming;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.Detonation;
import ua.zentix.incoming.nuclear.model.ThermalModel;

/** Per-event pressure arrivals. The visual burst may unload or expire while the front is travelling.
 * Keep identifiers, time and nearby obstacles, never live references or chunk tickets. */
final class NuclearFront implements BlastBody.Wave {
    private record Arrival(UUID body, int tick, Vec3 at, boolean wall, boolean glass) {
        static final Codec<Arrival> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("body").forGetter(Arrival::body),
                Codec.INT.fieldOf("tick").forGetter(Arrival::tick),
                Vec3.CODEC.fieldOf("at").forGetter(Arrival::at),
                Codec.BOOL.fieldOf("wall").forGetter(Arrival::wall),
                Codec.BOOL.fieldOf("glass").forGetter(Arrival::glass)
        ).apply(i, Arrival::new));
    }

    private final PriorityQueue<Arrival> pending = new PriorityQueue<>(
            Comparator.comparingInt(Arrival::tick).thenComparing(Arrival::body));
    private final Detonation d;
    private final UUID owner;

    NuclearFront(Detonation d, UUID owner) {
        this.d = d;
        this.owner = owner;
    }

    static NuclearFront start(ServerLevel level, NuclearHistory.Event event, Strike burst) {
        var pos = burst.position();
        double visibility = level.isThundering() ? ThermalModel.VISIBILITY_THUNDER :
                level.isRaining() ? ThermalModel.VISIBILITY_RAIN : ThermalModel.VISIBILITY_CLEAR;
        var model = new Detonation(burst.getUUID().hashCode(), pos, pos.y - (event.air ? 24 : 0), event.kt,
                !event.air, event.born, (float) event.wind.direction(), (float) event.wind.speed(), (float) visibility,
                burst.getUUID().getLeastSignificantBits(), 1, true, 0.35f, Detonation.NO_DAY_TIME,
                Strike.fires(level), event.blackRain);
        var front = new NuclearFront(model, burst.owner());
        double max = model.blastReach();
        for (var body : level.getEntities(EntityTypeTest.forClass(LivingEntity.class),
                e -> e.isAlive() && !e.isSpectator() && !e.isInvulnerable() && e.distanceToSqr(pos) <= max * max)) {
            front.track(level, body);
        }
        return front;
    }

    void track(ServerLevel level, LivingEntity body) {
        var before = BlastBody.before(level, this, body);
        pending.add(new Arrival(body.getUUID(), arrival(body.position()), before.at(), before.backed(), before.glass()));
    }

    private int arrival(Vec3 p) {
        return (int) Math.ceil(d.arrivalTicks(p.distanceTo(d.burst())));
    }

    boolean empty() { return pending.isEmpty(); }

    boolean advance(ServerLevel level, long now) {
        long age = now - d.gameTime();
        if (pending.isEmpty() || pending.peek().tick > age) return false;
        var a = pending.remove();
        var subject = level.getEntity(a.body);
        // SavedData can resume a few ticks before the entity section. Retry only briefly
        // without requesting chunks or applying historical waves on a much later login.
        if (subject == null && age < arrival(a.at) + 40) {
            pending.add(new Arrival(a.body, (int) age + 1, a.at, a.wall, a.glass));
        } else if (subject instanceof LivingEntity e && e.isAlive() && !e.isSpectator() && !e.isInvulnerable()) {
            int due = arrival(e.position());
            if (due > age) {
                if (e.distanceToSqr(centre()) <= d.blastReach() * d.blastReach())
                    pending.add(new Arrival(a.body, due, a.at, a.wall, a.glass));
            } else {
                var before = new BlastBody.Before(a.at, a.wall, a.glass, 0).drifted(e.position());
                BlastBody.hit(level, this, e, owner == null ? null : level.getPlayerByUUID(owner), before);
            }
        }
        return true;
    }

    void save(CompoundTag tag) {
        tag.store("front", Detonation.CODEC, d);
        tag.storeNullable("operator", UUIDUtil.CODEC, owner);
        tag.store("arrivals", Arrival.CODEC.listOf(), new ArrayList<>(pending));
    }

    static NuclearFront load(CompoundTag tag) {
        var model = tag.read("front", Detonation.CODEC);
        if (model.isEmpty()) return null;
        var front = new NuclearFront(model.get(), tag.read("operator", UUIDUtil.CODEC).orElse(null));
        tag.read("arrivals", Arrival.CODEC.listOf()).ifPresent(front.pending::addAll);
        return front;
    }

    @Override public Vec3 centre() { return d.burst(); }
    @Override public double overpressureKpa(Vec3 p) { return d.overpressureKpa(p); }
    @Override public double dynamicPressureKpa(Vec3 p) { return d.dynamicPressureKpa(p); }
    @Override public double windSpeed(Vec3 p) { return d.blastWind(p); }
    @Override public double phaseSeconds(Vec3 p) { return d.positivePhaseSeconds(p); }
    @Override public double hitKpa() { return Detonation.HIT_KPA; }
    @Override public long id() { return d.seed(); }
    @Override public String damage() { return owner == null ? "nuclear_blast" : "player_nuclear_blast"; }

    @Override public boolean wind(ServerLevel level, LivingEntity e) {
        var eye = e.getEyePosition();
        return BlastBody.windAt(level, eye) || ExposureWork.Pulse.visible(level, e, eye, centre());
    }

    @Override public boolean reaches(ServerLevel level, LivingEntity e) {
        return BlastBody.airReaches(level, e);
    }
}
