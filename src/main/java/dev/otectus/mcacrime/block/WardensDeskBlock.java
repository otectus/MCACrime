package dev.otectus.mcacrime.block;

import dev.otectus.mcacrime.facility.PrisonManagement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.BlockGetter;

public final class WardensDeskBlock extends Block {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final VoxelShape DESK = box(0, 0, 0, 16, 14, 16);

    public WardensDeskBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return DESK;
    }

    public static final com.mojang.serialization.MapCodec<WardensDeskBlock> CODEC = simpleCodec(WardensDeskBlock::new);

    @Override protected com.mojang.serialization.MapCodec<WardensDeskBlock> codec() { return CODEC; }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                          Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer sender && sender.distanceToSqr(pos.getX() + 0.5,
                pos.getY() + 0.5, pos.getZ() + 0.5) <= 64) {
            if (dev.otectus.mcacrime.facility.PrisonKeys.desk(sender, pos)) return InteractionResult.SUCCESS;
            if (sender.getMainHandItem().is(net.minecraft.world.item.Items.POPPY))
                dev.otectus.mcacrime.facility.PrisonVisits.menu(sender);
            else if (sender.getMainHandItem().is(net.minecraft.world.item.Items.WRITABLE_BOOK))
                dev.otectus.mcacrime.ledger.PetitionCommand.menu(sender, 1);
            else if (!dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(sender, pos))
                PrisonManagement.openDesk(sender);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
