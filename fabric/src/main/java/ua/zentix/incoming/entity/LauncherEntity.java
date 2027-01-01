package ua.zentix.incoming.entity;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.Content;
import ua.zentix.incoming.strike.WeaponType;

/** Stationary trailer. Each salvo uses the owner's shared per-cell ignition clock. */
public final class LauncherEntity extends Entity implements Launcher {
    public static final int DEPLOY_TICKS = 40;
    private static final EntityDataAccessor<Integer> WEAPON = SynchedEntityData.defineId(LauncherEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> DEPLOYED = SynchedEntityData.defineId(LauncherEntity.class, EntityDataSerializers.LONG);
    private final LaunchQueue queue = new LaunchQueue();
    private UUID owner;
    private Vec3 mark;

    public boolean ordered() { return mark != null; }
    public Vec3 mark() { return mark; }
    public void mark(Vec3 site) { mark = new Vec3(site.x, 0, site.z); }

    public LauncherEntity(EntityType<? extends LauncherEntity> type, Level level) { super(type, level); }

    public static LauncherEntity create(ServerLevel level, Vec3 at, float yaw, WeaponType weapon, UUID owner) {
        var e = new LauncherEntity(Content.TRAILER, level);
        e.snapTo(at, yaw, 0);
        e.owner = owner;
        e.entityData.set(WEAPON, weapon.id());
        e.entityData.set(DEPLOYED, level.getGameTime());
        return e;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        b.define(WEAPON, 0);
        b.define(DEPLOYED, 0L);
    }

    public static float loiterLeft(int slot) { return LauncherRack.loiterLeft(slot); }
    public static float loiterUp(int slot) { return LauncherRack.loiterUp(slot); }
    public UUID ownerId() { return owner; }
    @Override public WeaponType weapon() { return WeaponType.byId(entityData.get(WEAPON)); }
    @Override public float yaw() { return getYRot(); }
    @Override public LauncherMount mount() { return LauncherMount.TRAILER; }
    @Override public long deployedAt() { return entityData.get(DEPLOYED); }
    @Override public LaunchQueue queue() { return queue; }
    @Override public void turnTo(float yaw, long now) {
        if (turnedYaw(yaw, now) == getYRot()) return;
        setYRot(yaw);
        yRotO = yaw;
        entityData.set(DEPLOYED, now);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide() && raisingTicks(level().getGameTime()) > 0 && random.nextInt(3) == 0) {
            var pivot = mount().pivot(position(), yaw());
            level().addParticle(ParticleTypes.CLOUD, pivot.x, pivot.y - 0.6, pivot.z, 0, 0.02, 0);
        }
    }

    @Override public boolean isPickable() { return !isRemoved(); }
    @Override public boolean ignoreExplosion(Explosion explosion) { return true; }
    @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        if (isRemoved() || isInvulnerableToBase(source) || source.getEntity() == null || amount <= 0) return false;
        level.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY()+1.2, getZ(), 20, 1.5, 0.8, 1.5, 0.02);
        level.playSound(null, blockPosition(), SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.5f, 0.6f);
        discard();
        return true;
    }

    @Override protected void addAdditionalSaveData(ValueOutput out) {
        if (owner != null) out.store("owner", UUIDUtil.CODEC, owner);
        if (mark != null) out.store("site", Vec3.CODEC, mark);
        out.putInt("weapon", weapon().id());
        out.putLong("deployed", deployedAt());
    }

    @Override protected void readAdditionalSaveData(ValueInput in) {
        mark = in.read("site", Vec3.CODEC).filter(Vec3::isFinite).orElse(null);
        owner = in.read("owner", UUIDUtil.CODEC).orElse(null);
        entityData.set(WEAPON, WeaponType.byId(in.getIntOr("weapon", 0)).id());
        entityData.set(DEPLOYED, in.getLongOr("deployed", 0));
    }
}
