package ua.zentix.incoming;

import ua.zentix.incoming.warhead.BreachModel;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import ua.zentix.incoming.warhead.MaterialPath;
import ua.zentix.incoming.nuclear.world.BlockResponse;
import ua.zentix.incoming.util.Terrain;


/**
 * Contact-charge obstacle breach ({@link BreachModel}) in world blocks. From charge contact face ({@link
 * #locate}), blast ray enters obstacle; multiply each shape path by represented thickness, then divide by material breach radius (FM group from {@code
 * incoming:penetration}, {@link BunkerPath.Medium#breaching}). Reaching covered void ({@link #covered}:
 * room, cave, channel under deck, FM free rear face) before sum exceeds 1 removes all traversed blocks: slab
 * breached along ray, wave continues into void. Failure or open-surface exit gives no breach: crater law
 * excavates ground there. Same rule for all blocks: thickness/material to void holds charge, not
 * natural/structure identity. Hole width follows each oblique ray's path as thickness; FM R gives thickness under
 * charge, not hole width, which is ours.
 */
final class SlabBreach {
    /** {@code Direction.values()} copies its array on every call; loops over neighbours read this one. */
    private static final net.minecraft.core.Direction[] DIRECTIONS = net.minecraft.core.Direction.values();
    /** Contact tolerance at a block face, metres; geometric paths use exact shape chords. */
    static final double STEP = 0.1;
    /** Vanilla-blast-resistant block (obsidian 1200, protected mod blocks): charge does not displace it. */
    static final float BLAST_PROOF = 1200;

    private SlabBreach() {}

    /** Charge placement against obstacle. */
    enum Placement {
        /** No contact (airburst, escaped charge share, tests): no breach, wave only. */
        NONE,
        /** On warhead impact face, untamped ({@link BreachModel#UNTAMPED}). */
        SURFACE,
        /** Buried (ground-penetrating bomb), tamped ({@link BreachModel#TAMPED}). */
        BURIED
    }

    /** Block role along breach ray. */
    enum Cell {
        /** Void beyond obstacle: air, fluid, no collision shape (grass, torch). */
        VOID,
        /** Charge cannot displace: indestructible, extremely strong, data-map impenetrable, claim-protected. */
        STOP,
        /** Obstacle. */
        SOLID
    }

    /**
     * Breach ray origin.
     *
     * @param at charge point on face (or buried charge center)
     * @param open outward from obstacle, warhead arrival side; rays only inward (negative dot product); null all
     * directions (buried or slab open both sides)
     * @param tolerance void distance allowed before obstacle while still in contact, blocks
     * @param radius breach radii per material group ({@link BreachModel.Material#ordinal}), m
     */
    record Origin(Vec3 at, @Nullable Vec3 open, double tolerance, double[] radius) {
        /**
         * World reach of a breach ray, m: the largest breach radius beyond contact plus the one cell a represented
         * element occupies (est.: its position and orientation inside the cell are unknown). Material path alone does
         * not bound a ray that runs along a thin element (0.04 m planks): each cell adds 0.04 m, so a 3 kg charge
         * would open a plank roof 16 m out from the hit.
         */
        double reach() {
            double r = 0;
            for (double v : radius) r = Math.max(r, v);
            return r + tolerance + 1;
        }

        /** Ray {@code (dx, dy, dz)} enters obstacle. */
        boolean inward(double dx, double dy, double dz) {
            return open == null || dx * open.x + dy * open.y + dz * open.z < 0;
        }
    }

    /** Block {@code s} at {@code p} for the breach. */
    static Cell cell(ServerLevel level, BlockPos p, BlockState s) {
        if (s.isAir() || s.getBlock() instanceof LiquidBlock || s.getCollisionShape(level, p).isEmpty()) return Cell.VOID;
        if (s.getBlock().getExplosionResistance() >= BLAST_PROOF || BlockResponse.of(s).kind() == BlockResponse.Kind.NONE
                || BunkerPath.medium(s).breaching() == null || BunkerPath.protectedBlock(level, p, s)) return Cell.STOP;
        return Cell.SOLID;
    }

    /**
     * Solid block material ({@link Cell#SOLID}): data map; unlisted (stairs, slabs, walls, doors, mod blocks) by
     * mining tool: axe wood (“good timber”), shovel/hoe soil, pickaxe stone/masonry if no stronger than
     * cobblestone (2); other unknown reinforced concrete, per FM strongest-material rule (3-12c).
     */
    static BreachModel.Material material(BlockState s) {
        BunkerPath.Medium entry = BunkerPath.lookup(s);
        BreachModel.Material m = entry != null ? entry.breaching() : null;
        if (m != null) return m;
        if (s.is(BlockTags.MINEABLE_WITH_AXE)) return BreachModel.Material.POOR;
        if (s.is(BlockTags.MINEABLE_WITH_SHOVEL) || s.is(BlockTags.MINEABLE_WITH_HOE)) return BreachModel.Material.EARTH;
        if (s.is(BlockTags.MINEABLE_WITH_PICKAXE) && s.getBlock().defaultDestroyTime() <= ROCK_HARDNESS) return BreachModel.Material.ROCK;
        return BreachModel.Material.REINFORCED;
    }

    /** Cobblestone/brick strength (vanilla mining time): stronger is not ordinary masonry. */
    private static final float ROCK_HARDNESS = 2;

    /**
     * Where {@code tnt} kg TNT centered at {@code centre} contacts obstacle; null if not (air center beyond
     * charge radius from all faces, unready chunk, impenetrable). Surface placement ({@link Placement#SURFACE}):
     * center in solid (aim half-block into ground) rests on open face (void neighbor) through which warhead
     * arrived ({@code axis}, impact heading). One-block deck has both faces open, full thickness from impact face
     * rather than half from center; rays inward from face, FM surface thickness (external charge R is full
     * thickness). No heading: face from sum of open directions (one-block deck: center all directions). Center in
     * void near face (nose impact): from same point inward.
     */
    @Nullable
    static Origin locate(ServerLevel level, Vec3 centre, double tnt, Placement placement, @Nullable Vec3 axis) {
        if (placement == Placement.NONE || !(tnt > 0)) return null;
        double c = placement == Placement.BURIED ? BreachModel.TAMPED : BreachModel.UNTAMPED;
        double[] radius = new double[BreachModel.Material.values().length];
        for (BreachModel.Material m : BreachModel.Material.values()) radius[m.ordinal()] = m.radius(tnt, c);
        double rc = BreachModel.chargeRadius(tnt);
        BlockPos cell = BlockPos.containing(centre);
        if (!Terrain.ready(level, cell)) return null;
        // Buried: charge/bore (bomb channel) are void inside charge block, then rock.
        if (placement == Placement.BURIED) return new Origin(centre, null, rc + 1, radius);
        Cell here = cell(level, cell, level.getBlockState(cell));
        if (here == Cell.STOP) return null;
        double x = 0, y = 0, z = 0, gap = Double.MAX_VALUE;
        // Warhead entry face: where reverse heading exits block if open; otherwise
        // open face whose outward normal most opposes heading.
        Direction entry = axis != null && here == Cell.SOLID ? exitFace(cell, centre, axis.scale(-1)) : null;
        Direction hit = null;
        double facing = 0;
        for (Direction d : DIRECTIONS) {
            BlockPos n = cell.relative(d);
            if (!Terrain.ready(level, n)) return null;
            Cell k = cell(level, n, level.getBlockState(n));
            if (here == Cell.SOLID ? k == Cell.VOID : k == Cell.SOLID) {
                x += d.getStepX();
                y += d.getStepY();
                z += d.getStepZ();
            }
            if (here == Cell.VOID && k == Cell.SOLID) gap = Math.min(gap, faceDistance(cell, centre, d));
            if (here == Cell.SOLID && k == Cell.VOID && axis != null) {
                double f = d == entry ? Double.MAX_VALUE : -(d.getStepX() * axis.x + d.getStepY() * axis.y + d.getStepZ() * axis.z);
                if (hit == null || f > facing) {
                    hit = d;
                    facing = f;
                }
            }
        }
        if (hit != null) {
            Vec3 open = new Vec3(hit.getStepX(), hit.getStepY(), hit.getStepZ());
            return new Origin(face(level, cell, centre, open), open, rc + STEP, radius);
        }
        Vec3 sum = new Vec3(x, y, z);
        if (here == Cell.VOID) {
            // In void: contact only within charge-sphere radius of face; outward from solid neighbors.
            if (gap > rc + 1e-9) return null;
            return new Origin(centre, sum.lengthSqr() < 1e-9 ? null : sum.scale(-1).normalize(), rc + STEP, radius);
        }
        if (sum.lengthSqr() < 1e-9) return new Origin(centre, null, rc + STEP, radius);
        Vec3 open = sum.normalize();
        return new Origin(face(level, cell, centre, open), open, rc + STEP, radius);
    }

    /** Contact face of the actual shape: a lower slab's upper face is half a block below the cell boundary. */
    private static Vec3 face(ServerLevel level, BlockPos cell, Vec3 centre, Vec3 open) {
        Vec3 at = exit(cell, centre, open);
        var shape = level.getBlockState(cell).getCollisionShape(level, cell);
        if (shape.isEmpty()) return at;
        if (Math.abs(open.x) > 0.999) return new Vec3(cell.getX() + (open.x > 0 ? shape.max(Direction.Axis.X) : shape.min(Direction.Axis.X)), at.y, at.z);
        if (Math.abs(open.y) > 0.999) return new Vec3(at.x, cell.getY() + (open.y > 0 ? shape.max(Direction.Axis.Y) : shape.min(Direction.Axis.Y)), at.z);
        if (Math.abs(open.z) > 0.999) return new Vec3(at.x, at.y, cell.getZ() + (open.z > 0 ? shape.max(Direction.Axis.Z) : shape.min(Direction.Axis.Z)));
        return at;
    }

    /** Distance from {@code p} in {@code cell} to face {@code d}. */
    private static double faceDistance(BlockPos cell, Vec3 p, Direction d) {
        return switch (d) {
            case DOWN -> p.y - cell.getY();
            case UP -> cell.getY() + 1 - p.y;
            case NORTH -> p.z - cell.getZ();
            case SOUTH -> cell.getZ() + 1 - p.z;
            case WEST -> p.x - cell.getX();
            case EAST -> cell.getX() + 1 - p.x;
        };
    }

    /**
     * Void {@code p} covered: above in same column below ground top (no-leaves heightmap), a solid nonleaf block
     * exists. Open-sky void (surface near impact, terrain ledge, bomb bore, open water) is ground surface for
     * crater-law ejecta ({@code CraterModel}, bomb {@link BuriedBlast}), not slab rear face.
     */
    static boolean covered(ServerLevel level, BlockPos p) {
        int top = Terrain.height(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(p.getX(), p.getY(), p.getZ());
        for (int y = p.getY() + 1; y < top; y++) {
            BlockState s = level.getBlockState(m.setY(y));
            if (!s.is(BlockTags.LEAVES) && !s.getCollisionShape(level, m).isEmpty()) return true;
        }
        return false;
    }

    /** Where ray from {@code p} along {@code dir} exits {@code cell}. */
    static Vec3 exit(BlockPos cell, Vec3 p, Vec3 dir) {
        double t = Double.MAX_VALUE;
        t = Math.min(t, axisExit(p.x, dir.x, cell.getX()));
        t = Math.min(t, axisExit(p.y, dir.y, cell.getY()));
        t = Math.min(t, axisExit(p.z, dir.z, cell.getZ()));
        return t == Double.MAX_VALUE ? p : p.add(dir.scale(t));
    }

    /** Exit face of {@code cell} for ray from {@code p} along {@code dir}; null if no ray. */
    @Nullable
    static Direction exitFace(BlockPos cell, Vec3 p, Vec3 dir) {
        double tx = axisExit(p.x, dir.x, cell.getX()), ty = axisExit(p.y, dir.y, cell.getY()), tz = axisExit(p.z, dir.z, cell.getZ());
        double t = Math.min(tx, Math.min(ty, tz));
        if (t == Double.MAX_VALUE) return null;
        if (t == tx) return dir.x > 0 ? Direction.EAST : Direction.WEST;
        if (t == ty) return dir.y > 0 ? Direction.UP : Direction.DOWN;
        return dir.z > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static double axisExit(double p, double d, int lo) {
        if (d > 1e-9) return (lo + 1 - p) / d;
        if (d < -1e-9) return (lo - p) / d;
        return Double.MAX_VALUE;
    }

    /**
     * Breach ray from {@code o} along {@code (dx, dy, dz)}: obstacle blocks in {@code path}. Result distance from
     * {@code o.at()} to void exit beyond obstacle (breach); −1 if no breach (path sum >1, impenetrable, excess
     * pre-contact void, unready chunk, world edge); {@code liquid[0]} marks fluid exit (wave stops).
     */
    static double march(ServerLevel level, Origin o, double dx, double dy, double dz,
                        LongArrayList path, boolean[] liquid) {
        return march(level, o, dx, dy, dz, path, liquid, null);
    }

    /**
     * Same; non-null {@code used} gives sum of obstacle paths divided by respective breach radius ({@code
     * used[0]}) and geometric shape path ({@code used[1]}, world metres) until exit/stop.
     */
    static double march(ServerLevel level, Origin o, double dx, double dy, double dz,
                        LongArrayList path, boolean[] liquid, @Nullable double[] used) {
        path.clear();
        if (used != null) used[0] = used[1] = 0;
        double sum = 0, distance = 0;
        Vec3 direction = new Vec3(dx, dy, dz).normalize();
        BlockPos anchor = BlockPos.containing(o.at());
        Vec3 start = o.at().subtract(Vec3.atLowerCornerOf(anchor));
        // Grid traversal instead of 0.1 m samples: thin represented material can cross many world blocks.
        // The ready chunk boundary is a hard stop; no chunk is requested by a breach ray.
        double reach = o.reach();
        while (distance <= reach) {
            // Local coordinates avoid false void chords at distant world coordinates (GameTest uses ±15M).
            Vec3 at = start.add(direction.scale(distance));
            BlockPos local = BlockPos.containing(at.add(direction.scale(1e-7)));
            BlockPos pos = anchor.offset(local);
            if (!Terrain.ready(level, pos)) return -1;
            double length = Math.min(axisExit(at.x, direction.x, local.getX()),
                    Math.min(axisExit(at.y, direction.y, local.getY()), axisExit(at.z, direction.z, local.getZ())));
            if (length <= 1e-7) {
                distance += 1e-7;
                continue;
            }
            BlockState state = level.getBlockState(pos);
            Cell cell = cell(level, pos, state);
            if (cell == Cell.STOP) return -1;
            double matter = cell == Cell.SOLID
                    ? MaterialPath.inside(state.getCollisionShape(level, pos), local, at, direction, length) : 0;
            if (matter > 1e-9) {
                path.add(pos.asLong());
                double radius = o.radius()[material(state).ordinal()];
                if (!(radius > 0)) return -1;
                sum += matter * BunkerPath.medium(state).thickness() / radius;
                if (used != null) {
                    used[0] = sum;
                    used[1] += matter;
                }
                if (sum > 1 + 1e-9) return -1;
            } else if (!path.isEmpty()) {
                // Open-sky exits belong to excavation, as before; roof/cave/deck exits permit breach.
                if (!covered(level, pos)) return -1;
                liquid[0] = state.getBlock() instanceof LiquidBlock;
                return distance;
            } else if (distance + length > o.tolerance()) {
                return -1;
            }
            distance += length;
        }
        return -1;
    }
}
