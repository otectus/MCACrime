package dev.otectus.mcacrime.block;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.ItemInteractionResult;
import com.mojang.serialization.MapCodec;
import dev.otectus.mcacrime.block.entity.CordSnareBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * The cord snare (0.8.0 review H4): a visible, nonlethal capture trap loaded with one real restraint item.
 *
 * <p>Lying flat and without collision, so it is stepped into rather than over. Everything about who set it, what it
 * holds and whether it is armed lives in {@link CordSnareBlockEntity}; the {@link #ARMED} property only draws the
 * difference. A piston breaks it rather than moving it, so a moved snare cannot keep an old arming.
 */
public class CordSnareBlock extends BaseEntityBlock {

    public static final BooleanProperty ARMED = BooleanProperty.create("armed");

    private static final VoxelShape SHAPE = Block.box(1.0D, 0.0D, 1.0D, 15.0D, 1.0D, 15.0D);

    public static final MapCodec<CordSnareBlock> CODEC = simpleCodec(CordSnareBlock::new);

    public CordSnareBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(ARMED, Boolean.FALSE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ARMED);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbour, LevelAccessor level,
                                  BlockPos pos, BlockPos neighbourPos) {
        return direction == Direction.DOWN && !state.canSurvive(level, pos) ? Blocks.AIR.defaultBlockState()
                : super.updateShape(state, direction, neighbour, level, pos, neighbourPos);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    /**
     * 1.21.1 offers every hand's use, empty or not, to {@code useItemOn} first; the snare answers each hand exactly
     * as the 1.20.1 {@code use} did, and a hand it does not act on is skipped rather than passed on to
     * {@code useWithoutItem}, so one click is never handled twice.
     */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide()) {
            return ItemInteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer actor) || !(level.getBlockEntity(pos) instanceof CordSnareBlockEntity snare)) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        return snare.use(actor, hand, pos, state).consumesAction()
                ? ItemInteractionResult.CONSUME : ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    public void entityInside(BlockState state, Level level, BlockPos pos, Entity entity) {
        if (level instanceof ServerLevel server && state.getValue(ARMED) && entity instanceof LivingEntity living
                && level.getBlockEntity(pos) instanceof CordSnareBlockEntity snare) {
            snare.stepped(server, pos, state, living);
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && !level.isClientSide()
                && level.getBlockEntity(pos) instanceof CordSnareBlockEntity snare) {
            // The payload comes back exactly once: a spent snare has none left to give.
            snare.dropPayload(level, pos);
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    @Nullable
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CordSnareBlockEntity(pos, state);
    }
}
