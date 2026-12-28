package ua.zentix.incoming;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.grid.Districts;
import ua.zentix.incoming.registry.ModSounds;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** One ammunition stack per test device. Owner and mission survive chunk unloads. */
final class Device extends BlockEntity {
    private UUID owner;
    private ItemStack stock = ItemStack.EMPTY;
    private Vec3 aim;
    private Loadout mission;
    private long ready;
    private int contacts;
    private int scan;
    private boolean restoring;

    Device(BlockEntityType<?> type, BlockPos pos, BlockState state) { super(type, pos, state); }

    void claim(ServerPlayer player) { owner = player.getUUID(); setChanged(); }
    private boolean authorized(ServerPlayer player) {
        return owner != null && owner.equals(player.getUUID())
                && (player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)
                    || player.level().getGameRules().get(WorldRules.EVERYONE));
    }

    boolean program(ServerPlayer p, Loadout order, Vec3 point) {
        if (getBlockState().getBlock() != Content.LAUNCHER || !authorized(p)
                || order.nuclear() || order.weapon() == WeaponType.BUNKER
                || point.distanceToSqr(Vec3.atCenterOf(getBlockPos())) > 400 * 400) return false;
        mission = order;
        aim = point;
        setChanged();
        return true;
    }

    int count() {
        return stock.getItem() == Content.GRAD_ROCKETS ? FireGrad.rounds(stock) * stock.getCount() : stock.getCount();
    }

    boolean load(ItemStack held) {
        var item = held.getItem();
        if (getBlockState().getBlock() == Content.SAM) {
            if (item != Content.INTERCEPTOR) return false;
        } else if (item != Content.SHAHED && item != Content.LANCET && item != Content.CRUISE_MISSILE
                && item != Content.GRAD_ROCKETS) return false;
        if (held.isEmpty()) return false;
        if (stock.isEmpty()) stock = held.copyWithCount(1);
        else if (item != Content.GRAD_ROCKETS && stock.getItem() == item && stock.getCount() < stock.getMaxStackSize()) stock.grow(1);
        else return false;
        setChanged();
        return true;
    }

    void use(ServerPlayer p, ItemStack held) {
        if (owner == null && p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) claim(p);
        if (!p.getUUID().equals(owner)) {
            p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.not_yours"));
            return;
        }
        boolean sam = getBlockState().getBlock() == Content.SAM;
        if (!sam && held.getItem() == Content.DESIGNATOR) {
            DeviceBlock.link(p, held, getBlockPos());
            return;
        }
        if (load(held)) held.consume(1, p);
        if (sam) p.sendOverlayMessage(Component.translatable("incoming.sam.scope", Math.min(1, count()), Math.max(0, count() - 1), contacts));
        else if (mission == null) p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.no_mission", count()));
        else p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.status", mission.weapon().displayName(),
                    mission.count(), (int) aim.x, (int) aim.z, mission.spread(), count()));
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (getLevel() instanceof ServerLevel w && !stock.isEmpty()) {
            Block.popResource(w, getBlockPos(), stock);
            stock = ItemStack.EMPTY;
        }
        super.preRemoveSideEffects(pos, state);
    }

    void tick(ServerLevel w, BlockState state) {
        var pos = getBlockPos();
        if (state.getBlock() == Content.GRID) {
            if (!state.getValue(POWERED)) gridTick(w, state);
        } else if (state.getBlock() == Content.LAUNCHER) {
            boolean signal = w.hasNeighborSignal(pos);
            if (signal == state.getValue(TRIGGERED)) return;
            w.setBlockAndUpdate(pos, state.setValue(TRIGGERED, signal));
            if (signal && owner != null && w.getPlayerByUUID(owner) instanceof ServerPlayer p
                    && authorized(p) && p.mayInteract(w, pos)) fire(w, p);
        } else if (!stock.isEmpty() && (w.getGameTime() + pos.asLong()) % 10 == 0) sweep(w);
    }

    private void fire(ServerLevel w, ServerPlayer p) {
        if (mission == null || aim == null || !aim.isFinite() || mission.nuclear() || mission.weapon() == WeaponType.BUNKER
                || ready > w.getGameTime() || !mission.equals(WorldRules.read(w.getGameRules()).clamp(mission))
                || stock.getItem() != Orders.ammunition(mission.weapon()) || count() < mission.count()) return;
        Vec3 origin = Vec3.atCenterOf(getBlockPos()).add(0, 2, 0);
        if (origin.distanceToSqr(aim) > 405 * 405 || !w.getBlockState(getBlockPos().above()).isAir()) return;
        boolean grad = mission.weapon() == WeaponType.ROCKET;
        int delay = grad ? FireGrad.launch(w, p, origin, aim, mission) : Orders.launch(w, origin, aim, mission, owner, p);
        if (delay == 0) return;
        if (grad && count() > mission.count()) stock.set(Content.ROUNDS, count() - mission.count());
        else stock.shrink(mission.count());
        ready = w.getGameTime() + delay;
        setChanged();
    }

    private void sweep(ServerLevel w) {
        var pos = getBlockPos();
        Vec3 from = Vec3.atCenterOf(pos).add(0, 1.5, 0);
        var targets = w.getEntitiesOfClass(Strike.class, new AABB(pos).inflate(128),
                s -> s.airborne() && s.getType() != Content.SAM_SHOT && s.distanceToSqr(from) <= 128 * 128
                        && (owner == null || !owner.equals(s.owner())));
        contacts = targets.size();
        if (targets.isEmpty() || ready > w.getGameTime() || !w.getBlockState(pos.above()).isAir()
                || !w.getBlockState(pos.above(2)).isAir()) return;
        var hostile = targets.stream().min(Comparator.comparingDouble(s -> s.distanceToSqr(from))).orElseThrow();
        if (!w.addFreshEntity(Strike.intercept(w, from, hostile, owner))) return;
        stock.shrink(1);
        ready = w.getGameTime() + 40;
        setChanged();
    }

    static void blackout(ServerLevel w, Vec3 at, int radius) {
        if (!w.getGameRules().get(WorldRules.DESTRUCTION)) return;
        int cx = BlockPos.containing(at).getX() >> 4, cz = BlockPos.containing(at).getZ() >> 4;
        int span = (radius + 15) / 16;
        for (int x = cx - span; x <= cx + span; x++) for (int z = cz - span; z <= cz + span; z++) {
            var chunk = w.getChunkSource().getChunkNow(x, z);
            if (chunk == null) continue;
            for (var entity : java.util.List.copyOf(chunk.getBlockEntities().values())) {
                if (!(entity instanceof Device node) || node.getBlockState().getBlock() != Content.GRID) continue;
                var pos = node.getBlockPos();
                if (at.distanceToSqr(Vec3.atCenterOf(pos)) > radius * radius) continue;
                node.ready = w.getGameTime() + w.getGameRules().get(WorldRules.OUTAGE);
                node.scan = 0;
                node.setChanged();
                w.setBlockAndUpdate(pos, node.getBlockState().setValue(POWERED, false));
                w.playSound(null, pos, ModSounds.GRID_FAIL, SoundSource.BLOCKS, 1, 1);
            }
        }
    }

    private void gridTick(ServerLevel w, BlockState state) {
        var center = getBlockPos();
        boolean restore = w.getGameTime() >= ready;
        if (restore != restoring) { scan = 0; restoring = restore; }
        long district = Districts.of(center.getX() >> 4, center.getZ() >> 4);
        // A bounded scan of the local district. Recheck the real signal on restoration.
        int width = 33, cells = width * width * 13;
        for (int i = 0; i < 512 && scan < cells; i++, scan++) {
            var pos = center.offset(scan % width - 16, scan / (width * width) - 6, scan / width % width - 16);
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            var chunk = w.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) continue;
            var lamp = chunk.getBlockState(pos);
            if (lamp.getBlock() != Blocks.REDSTONE_LAMP || Districts.of(cx, cz) != district) continue;
            boolean lit = restore && w.hasNeighborSignal(pos);
            if (lamp.getValue(LIT) != lit) w.setBlockAndUpdate(pos, lamp.setValue(LIT, lit));
        }
        if (scan == cells) {
            scan = 0;
            if (restore) {
                w.setBlockAndUpdate(center, state.setValue(POWERED, true));
                w.playSound(null, center, ModSounds.GRID_POWER_UP, SoundSource.BLOCKS, 1, 1);
            }
        }
    }

    @Override protected void saveAdditional(ValueOutput out) {
        super.saveAdditional(out);
        if (owner != null) out.store("owner", UUIDUtil.CODEC, owner);
        out.store("stock", ItemStack.OPTIONAL_CODEC, stock);
        if (mission != null && aim != null) {
            out.store("mission", Loadout.CODEC, mission);
            out.store("target", Vec3.CODEC, aim);
        }
        out.putLong("ready", ready);
    }

    @Override protected void loadAdditional(ValueInput in) {
        super.loadAdditional(in);
        owner = in.read("owner", UUIDUtil.CODEC).orElse(null);
        stock = in.read("stock", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
        aim = in.read("target", Vec3.CODEC).orElse(null);
        mission = aim == null ? null : in.read("mission", Loadout.CODEC).orElse(null);
        ready = in.getLongOr("ready", 0);
    }
}
