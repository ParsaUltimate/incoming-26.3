package ua.zentix.incoming;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.nuclear.model.CraterModel;
import ua.zentix.incoming.strike.WeaponSpec;
import ua.zentix.incoming.warhead.BunkerCover;
import ua.zentix.incoming.warhead.BuriedBlast;
import ua.zentix.incoming.warhead.Penetration;

/** The bomb carries its own underground clock. Reloads replan from the current position. */
final class BunkerDrill {
    private final Vec3 direction;
    private double speed, armed, time;
    private Vec3 start;
    private BunkerPath.Path path;
    private int passed;
    private BuriedBlast law;
    private int layer, surface;
    private CraterModel.Soil soil;

    BunkerDrill(Vec3 direction, double speed) {
        this.direction = direction;
        this.speed = speed;
    }

    void save(ValueOutput out) {
        out.store("boreDirection", Vec3.CODEC, direction);
        out.putDouble("boreSpeed", speed);
        out.putDouble("boreSolid", armed);
        if (law != null) {
            out.putInt("boreLayer", layer);
            out.putInt("boreSurface", surface);
            out.putDouble("boreDepth", law.depth());
            out.putInt("boreSoil", soil.ordinal());
        }
    }

    static BunkerDrill load(ValueInput in) {
        Vec3 axis = in.read("boreDirection", Vec3.CODEC).orElse(null);
        if (axis == null || !axis.isFinite() || axis.lengthSqr() < 0.99) return null;
        var drill = new BunkerDrill(axis.normalize(), Math.clamp(in.getDoubleOr("boreSpeed", 0), 0, 2000));
        drill.armed = Math.clamp(in.getDoubleOr("boreSolid", 0), 0, 400);
        int n = in.getIntOr("boreLayer", -1);
        if (n >= 0) {
            drill.law = new BuriedBlast(WeaponSpec.BUNKER.warheadTnt(), Math.clamp(in.getDoubleOr("boreDepth", 0), 0, 4096));
            drill.layer = n;
            drill.surface = in.getIntOr("boreSurface", 0);
            drill.soil = CraterModel.Soil.values()[Math.clamp(in.getIntOr("boreSoil", 0), 0, CraterModel.Soil.values().length - 1)];
        }
        return drill;
    }

    boolean spent() { return law != null; }

    void tick(ServerLevel level, Strike bomb) {
        if (spent()) {
            slice(level, bomb);
            return;
        }
        if (path == null) {
            start = bomb.position();
            path = BunkerPath.plan(level, start, direction, speed, armed);
        }
        time += 0.05;
        while (passed < path.steps().size() && path.steps().get(passed).t() <= time) {
            var step = path.steps().get(passed++);
            armed = step.armed();
            var p = step.pos();
            if (step.solid() && level.getGameRules().get(WorldRules.DESTRUCTION)
                    && level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null) {
                var state = level.getBlockState(p);
                if (!state.isAir() && !BunkerPath.protectedBlock(level, p, state))
                    level.destroyBlock(p, false, bomb, 512);
            }
        }
        double length = path.length();
        if (passed < path.steps().size()) {
            var next = path.steps().get(passed);
            var prev = passed == 0 ? null : path.steps().get(passed - 1);
            double t = prev == null ? 0 : prev.t(), s = prev == null ? 0 : prev.s();
            speed = (next.s() - s) / Math.max(1e-9, next.t() - t);
            length = s + speed * (time - t);
        }
        Vec3 from = bomb.position(), to = start.add(direction.scale(length));
        if (!level.getWorldBorder().isWithinBounds(BlockPos.containing(to)) || !FireGrad.loaded(level, from, to, 1)) {
            detonate(level, bomb);
            return;
        }
        double r = BunkerPath.body().diameter() / 2;
        for (var mob : level.getEntitiesOfClass(LivingEntity.class, new AABB(from, to).inflate(r+0.5), LivingEntity::isAlive)) {
            var box = mob.getBoundingBox().inflate(r);
            if (box.contains(from) || box.clip(from, to).isPresent())
                mob.hurtServer(level, Illness.damage(level, "kinetic", bomb.owner() == null ? null : level.getPlayerByUUID(bomb.owner())), Float.MAX_VALUE);
        }
        bomb.setPos(to);
        if (time >= path.seconds()) detonate(level, bomb);
    }

    private void detonate(ServerLevel level, Strike bomb) {
        Vec3 at = bomb.position();
        if (!FireGrad.loaded(level, at, at, 16)) { bomb.discard(); return; }
        BlockPos c = bomb.blockPosition();
        int[] ring = new int[8];
        int i = 0;
        for (int x = -2; x <= 2; x += 2) for (int z = -2; z <= 2; z += 2)
            if (x != 0 || z != 0) ring[i++] = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX()+x, c.getZ()+z);
        surface = BunkerCover.surface(ring);
        var ground = level.getBlockState(c.atY(surface-1));
        soil = !ground.getFluidState().isEmpty() ? CraterModel.Soil.WET :
                BunkerPath.kind(ground) == Penetration.Kind.SOIL ? CraterModel.Soil.DRY : CraterModel.Soil.ROCK;
        law = new BuriedBlast(WeaponSpec.BUNKER.warheadTnt(), Math.max(0, BunkerCover.depth(surface, at.y)));
        bomb.setInvisible(true);
        double share = law.airShare(BunkerPath.body().area());
        float power = (float)(6 * Math.cbrt(share));
        Impact.send(level, at, power);
        Device.blackout(level, at, 18);
        // Vanilla handles the immediate entity impulse. Block work is sliced independently below.
        level.explode(bomb, at.x, at.y, at.z, power, false, Level.ExplosionInteraction.NONE);
        slice(level, bomb);
    }

    /** One horizontal layer per tick. Do not request chunks or mutate storage blocks. */
    private void slice(ServerLevel level, Strike bomb) {
        if (!level.getGameRules().get(WorldRules.DESTRUCTION)) { bomb.discard(); return; }
        BlockPos c = bomb.blockPosition();
        int limit = (int)Math.ceil(law.crush());
        double crater = law.craterRadius(soil);
        int span = (int)Math.ceil(Math.max(law.crush(), crater));
        int dy = layer++ - limit;
        int y = c.getY() + dy;
        int lastY = Math.max(c.getY()+limit, crater > 0 ? surface-1 : c.getY()+limit);
        if (y > lastY || y > level.getMaxY()) { bomb.discard(); return; }
        if (y < level.getMinY()) return;
        for (int x = -span; x <= span; x++) for (int z = -span; z <= span; z++) {
            double d2 = x*x + z*z, d = Math.sqrt(d2 + dy*dy);
            boolean bowl = crater > 0 && d2 < crater*crater && y < surface
                    && surface - y - 0.5 <= law.craterDepth(soil) * (1 - d2 / (crater*crater));
            if (d > law.crush() && !bowl) continue;
            var p = c.offset(x,dy,z);
            if (!level.getWorldBorder().isWithinBounds(p) || level.getChunkSource().getChunkNow(p.getX()>>4, p.getZ()>>4) == null) continue;
            var state = level.getBlockState(p);
            if (state.isAir() || BunkerPath.protectedBlock(level, p, state)) continue;
            if (d <= law.cavity() || bowl) {
                level.destroyBlock(p, false, bomb, 512);
            } else {
                var kind = BunkerPath.kind(state);
                if (kind != Penetration.Kind.ROCK && kind != Penetration.Kind.CONCRETE) continue;
                var rubble = state.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES) ? Blocks.COBBLED_DEEPSLATE
                        : state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.STONE_ORE_REPLACEABLES)
                        ? Blocks.COBBLESTONE : Blocks.GRAVEL;
                if (!state.is(rubble)) level.setBlockAndUpdate(p, rubble.defaultBlockState());
            }
        }
        if (y == lastY) bomb.discard();
    }
}
