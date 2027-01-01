package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.entity.Launcher;
import ua.zentix.incoming.entity.LauncherEntity;
import ua.zentix.incoming.guidance.FlightController;
import ua.zentix.incoming.strike.WeaponType;

/** Mobile racks require loaded, open ground. Airborne orders can still use a direct launch. */
final class LaunchSite {
    private LaunchSite() {}

    static Launcher mobile(ServerPlayer p, WeaponType weapon, Vec3 target) {
        if (weapon.spec().rack() == null) return null;
        var level = p.level();
        var origin = p.position();
        for (var e : level.getEntitiesOfClass(LauncherEntity.class, p.getBoundingBox().inflate(24),
                l -> p.getUUID().equals(l.ownerId()) && l.weapon() == weapon && !l.isRemoved())) {
            e.turnTo(FlightController.anglesTo(e.position(), target)[0], level.getGameTime());
            return e;
        }
        Vec3 forward = target.subtract(origin).horizontal().normalize();
        if (forward.lengthSqr() < 0.5) return null;
        var side = new Vec3(forward.z, 0, -forward.x);
        for (int offset : new int[]{6,-6,10,-10,14,-14}) {
            var sample = origin.add(side.scale(offset));
            if (!FireGrad.loaded(level, sample, sample, 8)) continue;
            var base = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.containing(sample));
            if (Math.abs(base.getY() - origin.y) > 5 || !level.getWorldBorder().isWithinBounds(base)
                    || !p.mayInteract(level, base) || !level.getBlockState(base.below()).isSolid()) continue;
            Vec3 center = Vec3.atBottomCenterOf(base);
            float yaw = FlightController.anglesTo(center, target)[0];
            var volume = new AABB(center.add(-4,0,-4), center.add(4,6,4));
            if (!level.noCollision(volume) || !level.getEntitiesOfClass(LauncherEntity.class, volume).isEmpty()) continue;
            var trailer = LauncherEntity.create(level, center, yaw, weapon, p.getUUID());
            if (level.addFreshEntity(trailer)) return trailer;
        }
        return null;
    }
}
