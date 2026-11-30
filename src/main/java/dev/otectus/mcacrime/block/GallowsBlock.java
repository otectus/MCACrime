package dev.otectus.mcacrime.block;

import com.mojang.serialization.MapCodec;
import dev.otectus.mcacrime.block.entity.CrimeBlockEntities;
import dev.otectus.mcacrime.block.entity.GallowsBlockEntity;
import dev.otectus.mcacrime.detention.DetentionKind;
import dev.otectus.mcacrime.detention.DetentionRecord;
import dev.otectus.mcacrime.detention.DetentionService;
import dev.otectus.mcacrime.detention.DeviceFeedback;
import dev.otectus.mcacrime.detention.DeviceLoading;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * The gallows (0.8.0 review H2): a three-block frame whose occupant stands on its trap, in the middle of its
 * footprint, with the noose above them.
 *
 * <ul>
 *   <li>The post and noose (the lower two blocks) work like a pillory's boards: with nobody held, the subject the
 *       actor leads is loaded through {@link DeviceLoading}; with somebody held, they are let down.</li>
 *   <li>The crossbeam (the top block) is the lever, and it is the only thing that opens the trap. It acts only on a
 *       deliberate use, never from redstone and never because somebody is standing there.</li>
 * </ul>
 *
 * <p>Collision is the post alone, so the occupant stands at the frame's own ground level: there is no step onto
 * the trap that a loading check could read as another floor. The trap's plank is selectable and drawn, not solid.
 */
public class GallowsBlock extends BaseEntityBlock {

    /** Which of the three blocks. */
    public enum Part implements StringRepresentable {
        LOWER, MIDDLE, UPPER;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
    /** Whether the trap hangs open: drawn for a moment after a strike, never a hold on its own. */
    public static final BooleanProperty TRAP = BooleanProperty.create("trap");

    private static final Map<Direction, VoxelShape> POST = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> LOWER_SELECT = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> UPPER = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            // Built for a frame facing north (post at the south edge), then rotated.
            VoxelShape post = box(facing, 6.5, 0, 13, 9.5, 16, 16);
            VoxelShape plank = box(facing, 2, 0, 2, 14, 1, 14);
            VoxelShape beam = box(facing, 7, 9, 2, 9, 12, 16);
            POST.put(facing, post);
            LOWER_SELECT.put(facing, Shapes.or(post, plank));
            UPPER.put(facing, Shapes.or(box(facing, 6.5, 0, 13, 9.5, 12, 16), beam));
        }
    }

    /** A box given for a north-facing frame, rotated to {@code facing}. */
    static VoxelShape box(Direction facing, double x0, double y0, double z0, double x1, double y1, double z1) {
        return switch (facing) {
            case SOUTH -> Block.box(16 - x1, y0, 16 - z1, 16 - x0, y1, 16 - z0);
            case EAST -> Block.box(16 - z1, y0, x0, 16 - z0, y1, x1);
            case WEST -> Block.box(z0, y0, 16 - x1, z1, y1, 16 - x0);
            default -> Block.box(x0, y0, z0, x1, y1, z1);
        };
    }

    public static final MapCodec<GallowsBlock> CODEC = simpleCodec(GallowsBlock::new);

    public GallowsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PART, Part.LOWER)
                .setValue(TRAP, Boolean.FALSE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART, TRAP);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    // --- geometry ------------------------------------------------------------------------------------------

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        return switch (state.getValue(PART)) {
            case LOWER -> LOWER_SELECT.get(facing);
            case MIDDLE -> POST.get(facing);
            case UPPER -> UPPER.get(facing);
        };
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(PART) == Part.UPPER ? UPPER.get(state.getValue(FACING)) : POST.get(state.getValue(FACING));
    }

    /** The canonical (lower) position of the gallows any part belongs to. */
    public static BlockPos devicePos(BlockState state, BlockPos pos) {
        if (!state.hasProperty(PART)) {
            return pos.immutable();
        }
        return switch (state.getValue(PART)) {
            case LOWER -> pos.immutable();
            case MIDDLE -> pos.below();
            case UPPER -> pos.below(2);
        };
    }

    /** Where the occupant stands: the middle of the footprint, at its ground level. The same for every facing. */
    public static Vec3 standingPosition(BlockPos devicePos) {
        return new Vec3(devicePos.getX() + 0.5D, devicePos.getY(), devicePos.getZ() + 0.5D);
    }

    /** Whether nobody is held and the trap is shut, for the client outline. */
    public static boolean open(BlockState state) {
        return state.hasProperty(TRAP) && !state.getValue(TRAP);
    }

    // --- placement -----------------------------------------------------------------------------------------------

    @Override
    @Nullable
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Level level = context.getLevel();
        if (pos.getY() >= level.getMaxBuildHeight() - 2
                || !level.getBlockState(pos.above()).canBeReplaced(context)
                || !level.getBlockState(pos.above(2)).canBeReplaced(context)) {
            return null; // no headroom: the item explains why
        }
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /** Why a gallows cannot stand at {@code pos}, or null when it can. For the item's refusal message. */
    @Nullable
    public static String placementProblem(Level level, BlockPos pos, BlockPlaceContext context) {
        if (pos.getY() >= level.getMaxBuildHeight() - 2) {
            return "mcacrime.device.gallows.too_high";
        }
        if (!level.getBlockState(pos.above()).canBeReplaced(context)
                || !level.getBlockState(pos.above(2)).canBeReplaced(context)) {
            return "mcacrime.device.gallows.no_room";
        }
        if (!level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
            return "mcacrime.device.gallows.needs_ground";
        }
        return null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        // Both upper parts at once. Their spaces were checked replaceable a moment ago; if something filled
        // them since, the frame cannot stand, and the lower part is taken back rather than left floating.
        BlockState middle = state.setValue(PART, Part.MIDDLE);
        BlockState upper = state.setValue(PART, Part.UPPER);
        if (!level.getBlockState(pos.above()).canBeReplaced() || !level.getBlockState(pos.above(2)).canBeReplaced()) {
            level.destroyBlock(pos, true);
            return;
        }
        level.setBlock(pos.above(), middle, Block.UPDATE_ALL);
        level.setBlock(pos.above(2), upper, Block.UPDATE_ALL);
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return switch (state.getValue(PART)) {
            case LOWER -> level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
            case MIDDLE -> partAt(level, pos.below(), Part.LOWER);
            case UPPER -> partAt(level, pos.below(), Part.MIDDLE);
        };
    }

    private boolean partAt(LevelReader level, BlockPos pos, Part part) {
        BlockState state = level.getBlockState(pos);
        return state.is(this) && state.getValue(PART) == part;
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbour, LevelAccessor level,
                                  BlockPos pos, BlockPos neighbourPos) {
        Part part = state.getValue(PART);
        boolean intact = switch (part) {
            case LOWER -> direction != Direction.UP || neighbour.is(this) && neighbour.getValue(PART) == Part.MIDDLE;
            case MIDDLE -> (direction != Direction.DOWN || neighbour.is(this) && neighbour.getValue(PART) == Part.LOWER)
                    && (direction != Direction.UP || neighbour.is(this) && neighbour.getValue(PART) == Part.UPPER);
            case UPPER -> direction != Direction.DOWN || neighbour.is(this) && neighbour.getValue(PART) == Part.MIDDLE;
        };
        if (!intact || part == Part.LOWER && direction == Direction.DOWN && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighbour, level, pos, neighbourPos);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    // --- interaction ---------------------------------------------------------------------------------------------------

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    /**
     * 1.21.1 splits the old {@code use}: with nothing usable in hand, or after an item passed, the main hand's use
     * of the gallows lands here, which is the only hand the device ever answered.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player.isCrouching()) {
            return InteractionResult.PASS;
        }
        BlockPos device = devicePos(state, pos);
        BlockState lower = level.getBlockState(device);
        if (!lower.is(this) || !(level.getBlockEntity(device) instanceof GallowsBlockEntity entity)
                || !(player instanceof ServerPlayer actor) || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.PASS;
        }
        if (state.getValue(PART) == Part.UPPER) {
            entity.pullLever(serverLevel, device, lower, actor);
            return InteractionResult.CONSUME;
        }
        CrimeWorldData data = data(level);
        DetentionRecord held = data == null ? null
                : DetentionService.at(data, level.dimension().location(), device).orElse(null);
        if (held != null) {
            if (entity.windingUp()) {
                DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.gallows.busy"));
                return InteractionResult.CONSUME;
            }
            release(serverLevel, device, held, actor);
            return InteractionResult.CONSUME;
        }
        DeviceLoading.request(serverLevel, loadTarget(level, device), actor, null);
        return InteractionResult.CONSUME;
    }

    /** Lets the occupant down: physical only, like opening a pillory. */
    public void release(ServerLevel level, BlockPos device, DetentionRecord held, @Nullable Player actor) {
        CrimeWorldData data = data(level);
        if (data == null) {
            return;
        }
        DetentionService.release(level.getServer(), data, held.id(), DetentionService.ReleaseReason.OPENED);
        CustodyTransitionService.onDetentionEnded(level.getServer(), held, DetentionService.ReleaseReason.OPENED, actor);
        if (level.getBlockEntity(device) instanceof GallowsBlockEntity entity) {
            entity.occupancyChanged();
        }
        dev.otectus.mcacrime.audio.CrimeSounds.gallowsUsed(level, device, false);
        if (actor != null) {
            DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.gallows.released",
                    occupantName(level, held)));
        }
    }

    /** Puts exactly {@code subject} in the noose; one claim, one legal transition. */
    public boolean closeOn(Level level, BlockPos device, LivingEntity subject, @Nullable Player actor) {
        CrimeWorldData data = data(level);
        if (data == null) {
            return false;
        }
        DetentionService.Refusal refusal = DetentionService.claim(data, subject, DetentionKind.GALLOWS,
                level.dimension().location(), device, DetentionKind.GALLOWS.id(),
                actor == null ? null : actor.getUUID(), false);
        if (refusal != DetentionService.Refusal.NONE) {
            if (actor != null && refusal != DetentionService.Refusal.NO_SUBJECT) {
                actor.displayClientMessage(Component.translatable(DetentionService.messageKey(refusal)), true);
            }
            return false;
        }
        CustodyTransitionService.onDetentionBegan(level.getServer(), subject, DetentionKind.GALLOWS, actor);
        if (level.getBlockEntity(device) instanceof GallowsBlockEntity entity) {
            entity.occupancyChanged();
        }
        dev.otectus.mcacrime.audio.CrimeSounds.gallowsUsed(level, device, true);
        if (actor != null) {
            DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.gallows.secured",
                    subject.getDisplayName()));
        }
        return true;
    }

    private static Component occupantName(Level level, DetentionRecord record) {
        var entity = level.getServer() == null ? null
                : dev.otectus.mcacrime.tether.TetherService.find(level.getServer(), record.subject());
        return entity == null ? Component.translatable("mcacrime.device.occupant.unknown") : entity.getDisplayName();
    }

    /** This device as the load operation sees it. */
    public DeviceLoading.Device loadTarget(Level level, BlockPos device) {
        GallowsBlock block = this;
        BlockPos pos = device.immutable();
        return new DeviceLoading.Device() {
            @Override
            public BlockPos pos() {
                return pos;
            }

            @Override
            public Vec3 standing() {
                return standingPosition(pos);
            }

            @Override
            public long generation(Level at) {
                return at.getBlockEntity(pos) instanceof GallowsBlockEntity entity ? entity.generation() : -1L;
            }

            @Override
            public boolean ready(Level at) {
                if (!at.isLoaded(pos)) {
                    return false;
                }
                BlockState state = at.getBlockState(pos);
                CrimeWorldData data = data(at);
                return state.is(block) && state.getValue(PART) == Part.LOWER && !state.getValue(TRAP) && data != null
                        && !DetentionService.occupied(data, at.dimension().location(), pos)
                        && at.getBlockEntity(pos) instanceof GallowsBlockEntity entity && !entity.windingUp();
            }

            @Override
            public boolean close(Level at, LivingEntity subject, @Nullable ServerPlayer actor) {
                return ready(at) && block.closeOn(at, pos, subject, actor);
            }

            @Override
            public String nameKey() {
                return "block.mcacrime.gallows";
            }
        };
    }

    // --- destruction ---------------------------------------------------------------------------------------------------

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && !level.isClientSide() && state.getValue(PART) == Part.LOWER) {
            CrimeWorldData data = data(level);
            DetentionService.releaseAt(level.getServer(), data, level.dimension().location(), pos,
                    DetentionService.ReleaseReason.DEVICE_GONE)
                    .ifPresent(record -> CustodyTransitionService.onDetentionEnded(level.getServer(), record,
                            DetentionService.ReleaseReason.DEVICE_GONE, null));
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative() && state.getValue(PART) != Part.LOWER) {
            // A creative break of an upper part must not drop the frame; take the lower part out quietly.
            BlockPos lower = devicePos(state, pos);
            BlockState base = level.getBlockState(lower);
            if (base.is(this)) {
                level.setBlock(lower, Blocks.AIR.defaultBlockState(), 35);
                level.levelEvent(player, 2001, lower, Block.getId(base));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    // --- block entity --------------------------------------------------------------------------------------------------

    @Override
    @Nullable
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == Part.LOWER ? new GallowsBlockEntity(pos, state) : null;
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || state.getValue(PART) != Part.LOWER) {
            return null;
        }
        return createTickerHelper(type, CrimeBlockEntities.GALLOWS.get(), GallowsBlockEntity::serverTick);
    }

    @Nullable
    static CrimeWorldData data(Level level) {
        return level instanceof ServerLevel server ? CrimeWorldData.get(server.getServer()) : null;
    }
}
