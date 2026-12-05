package dev.otectus.mcacrime.item.lock;

import dev.otectus.mcacrime.compat.LocksReforgedBridge;
import dev.otectus.mcacrime.entity.PadlockEntity;
import dev.otectus.mcacrime.entity.PadlockPlacement;
import dev.otectus.mcacrime.locks.ForeignLockPolicy;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTags;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;
import java.util.UUID;

/**
 * The padlock item: places a {@link PadlockEntity} on a block the lock tag allows (M3.4, ledger L01).
 *
 * <p>Three refusals, each deliberate. A block outside {@code mcacrime:lockable_blocks} is refused,
 * which is the specification's "attach only to supported blocks, even if the source description says
 * any block". A target group that already carries a lock is refused, because one canonical owner per
 * group is what stops two access checks from disagreeing. And a target Locks Reforged already owns is
 * refused under {@code locks.foreignLockPolicy = REFUSE}, for the same reason across two mods.
 */
public class PadlockItem extends Item {

    public static final String TAG_LOCK_ID = "LockId";

    public PadlockItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide() || !(context.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        BlockPos clicked = context.getClickedPos();
        if (!LockTags.isLockable(level.getBlockState(clicked))) {
            player.displayClientMessage(Component.translatable("mcacrime.lock.unsupported_block"), true);
            return InteractionResult.FAIL;
        }
        LockTarget target = LockTargetNormalizer.forBlock(level, level.dimension().location(), clicked);
        CrimeWorldData data = LockService.data(level);
        if (data == null) {
            return InteractionResult.FAIL;
        }
        if (LockService.at(data, target).isPresent()) {
            player.displayClientMessage(Component.translatable("mcacrime.lock.already_locked"), true);
            return InteractionResult.FAIL;
        }
        String foreign = LocksReforgedBridge.refusalForNewLock(level, target);
        if (foreign != null) {
            // OWNED, or (0.8.0 review R11) an installed lock mod that could not say: never two locks on one block.
            player.displayClientMessage(Component.translatable(foreign), true);
            return InteractionResult.FAIL;
        }
        ItemStack stack = context.getItemInHand();
        Optional<LockRecord> lock = Optional.empty();
        boolean reusedDetached = false;
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null && customData.contains(TAG_LOCK_ID)) {
            var tag = customData.copyTag();
            if (tag.hasUUID(TAG_LOCK_ID)) {
                UUID existingId = tag.getUUID(TAG_LOCK_ID);
                Optional<LockRecord> existing = LockService.byId(data, existingId);
                if (existing.isPresent() && !existing.get().target().present()) {
                    LockService.setReinforced(data, existingId, false);
                    LockService.setLocked(data, existingId, true);
                    lock = LockService.moveTo(data, existingId, target);
                    reusedDetached = lock.isPresent();
                }
            }
        }
        if (lock.isEmpty()) {
            lock = LockService.create(data, target, player.getUUID());
        }
        if (lock.isEmpty()) {
            return InteractionResult.FAIL;
        }
        Direction face = context.getClickedFace();
        BlockState clickedState = level.getBlockState(clicked);
        BlockPos hangOn = clicked;
        Direction hangs = face.getAxis().isVertical() ? player.getDirection().getOpposite() : face;
        if (clickedState.getBlock() instanceof DoorBlock) {
            // A door's padlock hangs on the lock plate across its seam, from the lower half, on the broad
            // face the player is in front of -- never on the edge, where it would sit in the doorway.
            if (clickedState.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                hangOn = clicked.below();
            }
            hangs = PadlockPlacement.doorSide(face, clickedState.getValue(DoorBlock.FACING),
                    player.position().subtract(Vec3.atCenterOf(clicked)));
        }
        PadlockEntity padlock = new PadlockEntity(level, hangOn, hangs);
        if (!padlock.survives() || !padlock.bindLock(lock.get().lockId())) {
            rollbackFailedPlacement(data, lock.get().lockId(), reusedDetached);
            return InteractionResult.FAIL;
        }
        if (!level.addFreshEntity(padlock)) {
            rollbackFailedPlacement(data, lock.get().lockId(), reusedDetached);
            return InteractionResult.FAIL;
        }
        padlock.playPlacementSound();
        if (!player.isCreative()) {
            stack.shrink(1);
        }
        player.displayClientMessage(Component.translatable("mcacrime.lock.padlock_placed"), true);
        return InteractionResult.CONSUME;
    }

    private static void rollbackFailedPlacement(CrimeWorldData data, UUID lockId, boolean reusedDetached) {
        if (reusedDetached) {
            LockService.detach(data, lockId);
        } else {
            LockService.forget(data, lockId);
        }
    }
}
