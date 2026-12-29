package ua.zentix.incoming;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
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

/** Insertion-only ammunition storage. Owner and mission survive chunk unloads. */
public final class Device extends BlockEntity implements WorldlyContainer {
    private UUID owner;
    private final NonNullList<ItemStack> stock;
    private final int[] slots;
    private int rails, reload;
    private Vec3 aim;
    private Loadout mission;
    private long ready;
    private int contacts;
    private int scan;
    private boolean restoring;

    Device(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        int size = state.getBlock() == Content.SAM ? 2 : state.getBlock() == Content.LAUNCHER ? 9 : 0;
        stock = NonNullList.withSize(size, ItemStack.EMPTY);
        slots = java.util.stream.IntStream.range(0, size).toArray();
    }

    public static BlockEntityType<Device> radarType() { return Content.SAM.deviceType(); }

    void claim(ServerPlayer player) { owner = player.getUUID(); setChanged(); }
    private boolean authorized(ServerPlayer player) {
        return owner != null && owner.equals(player.getUUID())
                && (player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)
                    || player.level().getGameRules().get(WorldRules.EVERYONE));
    }

    boolean program(ServerPlayer p, Loadout order, Vec3 point) {
        if (getBlockState().getBlock() != Content.LAUNCHER || !authorized(p)
                || order.nuclear() || order.weapon() == WeaponType.BUNKER
                || point.distanceToSqr(Vec3.atCenterOf(getBlockPos())) > VirtualFlights.RANGE * VirtualFlights.RANGE) return false;
        mission = order;
        aim = point;
        setChanged();
        return true;
    }

    @Override public int getContainerSize() { return stock.size(); }
    @Override public boolean isEmpty() { return stock.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return stock.get(slot); }
    @Override public ItemStack removeItem(int slot, int amount) {
        var removed = ContainerHelper.removeItem(stock, slot, amount);
        if (!removed.isEmpty()) setChanged();
        return removed;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) { return ContainerHelper.takeItem(stock, slot); }
    @Override public void setItem(int slot, ItemStack value) {
        stock.set(slot, value);
        setChanged();
    }
    @Override public void clearContent() { stock.clear(); setChanged(); }
    @Override public boolean stillValid(Player p) { return Container.stillValidBlockEntity(this, p); }
    @Override public int[] getSlotsForFace(Direction side) { return slots; }
    @Override public boolean canTakeItemThroughFace(int slot, ItemStack value, Direction side) { return false; }
    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack value, Direction side) {
        return canPlaceItem(slot, value);
    }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= stock.size() || stack.isEmpty()) return false;
        var item = stack.getItem();
        if (getBlockState().getBlock() == Content.SAM) return item == Content.INTERCEPTOR;
        // Each Grad pack has its own rounds component after a partial salvo.
        if (item == Content.GRAD_ROCKETS) return stock.get(slot).isEmpty() && stack.getCount() == 1;
        return item == Content.SHAHED || item == Content.LANCET || item == Content.CRUISE_MISSILE;
    }

    int count() { return rails + available(null); }
    int onRails() { return rails; }

    private int available(Item requested) {
        int n = 0;
        for (var stack : stock) {
            if (stack.isEmpty() || requested != null && stack.getItem() != requested) continue;
            n += stack.getItem() == Content.GRAD_ROCKETS ? FireGrad.rounds(stack) : stack.getCount();
        }
        return n;
    }

    private void spend(Item item, int amount) {
        for (int i = 0; i < stock.size() && amount > 0; i++) {
            var stack = stock.get(i);
            if (stack.getItem() != item) continue;
            if (item == Content.GRAD_ROCKETS) {
                int n = FireGrad.rounds(stack);
                if (n > amount) stack.set(Content.ROUNDS, n - amount);
                else stock.set(i, ItemStack.EMPTY);
                amount -= n;
            } else {
                amount -= stack.split(amount).getCount();
            }
        }
        setChanged();
    }

    boolean load(ItemStack held) {
        if (held.isEmpty()) return false;
        var single = held.copyWithCount(1);
        for (int i = 0; i < stock.size(); i++) {
            if (!canPlaceItem(i, single)) continue;
            var current = stock.get(i);
            if (current.isEmpty()) stock.set(i, single);
            else if (ItemStack.isSameItemSameComponents(current, single) && current.getCount() < current.getMaxStackSize()) current.grow(1);
            else continue;
            setChanged();
            return true;
        }
        return false;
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
        if (sam) p.sendOverlayMessage(Component.translatable("incoming.sam.scope", rails, available(Content.INTERCEPTOR), contacts));
        else if (mission == null) p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.no_mission", count()));
        else p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.status", mission.weapon().displayName(),
                    mission.count(), (int) aim.x, (int) aim.z, mission.spread(), count()));
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (getLevel() instanceof ServerLevel w) {
            for (var stack : stock) if (!stack.isEmpty()) Block.popResource(w, getBlockPos(), stack);
            if (rails > 0) Block.popResource(w, getBlockPos(), new ItemStack(Content.INTERCEPTOR, rails));
            rails = 0;
            stock.clear();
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
        } else {
            if (rails < w.getGameRules().get(WorldRules.RAILS) && available(Content.INTERCEPTOR) > 0) {
                if (++reload >= w.getGameRules().get(WorldRules.RELOAD) * 20) {
                    spend(Content.INTERCEPTOR, 1);
                    rails++;
                    reload = 0;
                }
                setChanged();
            } else reload = 0;
            if ((w.getGameTime() + pos.asLong()) % 10 == 0) sweep(w);
        }
    }

    private void fire(ServerLevel w, ServerPlayer p) {
        if (mission == null || aim == null || !aim.isFinite() || mission.nuclear() || mission.weapon() == WeaponType.BUNKER
                || ready > w.getGameTime() || !mission.equals(WorldRules.read(w.getGameRules()).clamp(mission))
                || available(Orders.ammunition(mission.weapon())) < mission.count()) return;
        Vec3 origin = Vec3.atCenterOf(getBlockPos()).add(0, 2, 0);
        if (origin.distanceToSqr(aim) > (VirtualFlights.RANGE + 5) * (VirtualFlights.RANGE + 5) || !w.getBlockState(getBlockPos().above()).isAir()) return;
        boolean grad = mission.weapon() == WeaponType.ROCKET;
        int delay = grad ? FireGrad.launch(w, p, origin, aim, mission) : Orders.launch(w, origin, aim, mission, owner, p);
        if (delay == 0) return;
        spend(Orders.ammunition(mission.weapon()), mission.count());
        ready = w.getGameTime() + delay;
        setChanged();
    }

    private void sweep(ServerLevel w) {
        var pos = getBlockPos();
        Vec3 from = Vec3.atCenterOf(pos).add(0, 1.5, 0);
        var targets = w.getEntitiesOfClass(Strike.class, new AABB(pos).inflate(128), s -> detectable(w, from, s));
        contacts = targets.size();
        if (rails == 0 || targets.isEmpty() || !w.getBlockState(pos.above()).isAir()
                || !w.getBlockState(pos.above(2)).isAir()) return;
        var engaged = new java.util.HashSet<UUID>();
        for (var shot : w.getEntitiesOfClass(Strike.class, new AABB(pos).inflate(256),
                s -> s.getType() == Content.SAM_SHOT && s.tracking() != null)) engaged.add(shot.tracking());
        var hostile = targets.stream().filter(s -> !engaged.contains(s.getUUID())).filter(s -> s.getType() != Content.BALLISTIC && s.getType() != Content.BOMB)
                .min(Comparator.comparingDouble(s -> s.distanceToSqr(from))).orElse(null);
        if (hostile == null || !w.addFreshEntity(Strike.intercept(w, from, hostile, owner))) return;
        rails--;
        setChanged();
    }

    private boolean detectable(ServerLevel w, Vec3 from, Strike s) {
        if (!s.airborne() || s.getType() == Content.SAM_SHOT || owner != null && owner.equals(s.owner())) return false;
        if (owner != null && s.owner() != null && w.getPlayerByUUID(owner) instanceof ServerPlayer operator
                && w.getPlayerByUUID(s.owner()) instanceof ServerPlayer shooter && operator.isAlliedTo(shooter)) return false;
        var type = s.getType();
        double signature = type == Content.MISSILE ? 0.7 : type == Content.LOITER ? 0.5 :
                type == Content.BOMBER ? 0.15 : type == Content.BOMB ? 0.1 : 1;
        double range = 128 * signature;
        if (s.distanceToSqr(from) > range * range || !FireGrad.loaded(w, from, s.position(), 1)) return false;
        return w.clip(new ClipContext(from, s.position(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, s)).getType() == HitResult.Type.MISS;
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
        ContainerHelper.saveAllItems(out, stock);
        out.putInt("rails", rails);
        out.putInt("reload", reload);
        if (mission != null && aim != null) {
            out.store("mission", Loadout.CODEC, mission);
            out.store("target", Vec3.CODEC, aim);
        }
        out.putLong("ready", ready);
    }

    @Override protected void loadAdditional(ValueInput in) {
        super.loadAdditional(in);
        owner = in.read("owner", UUIDUtil.CODEC).orElse(null);
        ContainerHelper.loadAllItems(in, stock);
        if (isEmpty() && !stock.isEmpty()) in.read("stock", ItemStack.OPTIONAL_CODEC).ifPresent(item -> stock.set(0, item));
        rails = Math.clamp(in.getIntOr("rails", 0), 0, 16);
        reload = Math.clamp(in.getIntOr("reload", 0), 0, 12000);
        aim = in.read("target", Vec3.CODEC).orElse(null);
        mission = aim == null ? null : in.read("mission", Loadout.CODEC).orElse(null);
        ready = in.getLongOr("ready", 0);
    }
}
