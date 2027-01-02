package ua.zentix.incoming;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.Vec3;
import ua.zentix.incoming.strike.Loadout;
import ua.zentix.incoming.strike.WeaponType;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

abstract class DeviceBlock extends Block implements EntityBlock {
    private BlockEntityType<Device> type;

    DeviceBlock(Properties props) { super(props); }
    BlockEntityType<Device> deviceType() { return type; }

    static final class Launcher extends DeviceBlock {
        Launcher(Properties p) { super(p); registerDefaultState(defaultBlockState().setValue(TRIGGERED, false)); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(TRIGGERED); }
    }

    static class Radar extends DeviceBlock {
        Radar(Properties p) { super(p); registerDefaultState(defaultBlockState().setValue(HORIZONTAL_FACING, Direction.NORTH)); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(HORIZONTAL_FACING); }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
        }
    }

    static final class Station extends Radar {
        Station(Properties p) { super(p); registerDefaultState(defaultBlockState().setValue(POWERED, true)); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
            b.add(HORIZONTAL_FACING, POWERED);
        }
    }

    static void initialize() {
        for (var block : List.of(Content.SAM, Content.LAUNCHER, Content.GRID)) {
            block.type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, BuiltInRegistries.BLOCK.getKey(block),
                    FabricBlockEntityTypeBuilder.create((pos, state) -> new Device(block.type, pos, state), block).build());
        }
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            var pos = hit.getBlockPos();
            if (player.isSpectator() || !(world.getBlockEntity(pos) instanceof Device device)
                    || device.getBlockState().getBlock() == Content.GRID) return InteractionResult.PASS;
            var held = player.getItemInHand(hand);
            if (player.isShiftKeyDown() && held.getItem() != Content.DESIGNATOR) return InteractionResult.PASS;
            if (player instanceof ServerPlayer p && p.mayInteract(p.level(), pos)) device.use(p, held);
            return InteractionResult.SUCCESS;
        });
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Device(type, pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> t) {
        if (level.isClientSide() || t != type) return null;
        return (w, pos, current, entity) -> ((Device) entity).tick((net.minecraft.server.level.ServerLevel) w, current);
    }
    @Override public void setPlacedBy(Level w, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (placer instanceof ServerPlayer player && w.getBlockEntity(pos) instanceof Device device) device.claim(player);
    }

    static void link(ServerPlayer p, ItemStack held, BlockPos pos) {
        var links = new ArrayList<>(held.getOrDefault(Content.LAUNCHERS, List.<GlobalPos>of()));
        var link = GlobalPos.of(p.level().dimension(), pos);
        boolean removed = links.remove(link);
        if (!removed && links.size() >= 16) {
            p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.links_full", 16));
            return;
        }
        if (!removed) links.add(link);
        if (links.isEmpty()) held.remove(Content.LAUNCHERS);
        else held.set(Content.LAUNCHERS, List.copyOf(links));
        p.sendOverlayMessage(Component.translatable("incoming.fixed_launcher." + (removed ? "unlinked" : "linked"), links.size()));
    }

    static boolean assign(ServerPlayer player, ItemStack held, Loadout order, Vec3 aim) {
        var links = held.getOrDefault(Content.LAUNCHERS, List.<GlobalPos>of());
        if (links.isEmpty()) return false;
        if (order.nuclear() || order.weapon() == WeaponType.BUNKER) {
            player.sendOverlayMessage(Component.translatable(order.nuclear() ?
                    "incoming.fixed_launcher.no_nuke" : "incoming.fixed_launcher.unsupported", order.weapon().displayName()));
            return true;
        }
        var w = player.level();
        int assigned = 0;
        for (var link : links) {
            BlockPos pos = link.pos();
            if (link.dimension() != w.dimension() || w.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                    || !player.mayInteract(w, pos) || !(w.getBlockEntity(pos) instanceof Device d)) continue;
            if (d.program(player, order, aim)) assigned++;
        }
        player.sendOverlayMessage(Component.translatable("incoming.fixed_launcher.assigned", assigned, links.size()));
        return true;
    }
}
