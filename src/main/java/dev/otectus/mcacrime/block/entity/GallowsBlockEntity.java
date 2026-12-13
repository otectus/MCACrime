package dev.otectus.mcacrime.block.entity;

import net.minecraft.core.HolderLookup;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.audio.CrimeSounds;
import dev.otectus.mcacrime.block.GallowsBlock;
import dev.otectus.mcacrime.detention.DetentionRecord;
import dev.otectus.mcacrime.detention.DetentionService;
import dev.otectus.mcacrime.detention.DeviceActions;
import dev.otectus.mcacrime.detention.DeviceFeedback;
import dev.otectus.mcacrime.detention.ExecutionAuthorization;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * The gallows' lower block (0.8.0 review H2): holds the occupant on the trap and runs one deliberate activation.
 *
 * <p>What is persisted: the occupancy generation (bumped on every load and release, so nothing pinned to one
 * occupant acts on the next) and the crouch state breakout counting reads. What is never persisted: the wind-up,
 * its order and an unlawful intent. A restart or an unload inside the wind-up therefore cancels the act and keeps
 * the occupant held, exactly as the guillotine's fall does.
 */
public class GallowsBlockEntity extends BlockEntity {

    /** How long the opened trap is drawn after a strike. */
    private static final int TRAP_OPEN_TICKS = 40;
    private static final int SWEEP_INTERVAL_TICKS = 20;

    private long generation;
    private boolean occupantWasCrouching;

    private int windup;
    @Nullable
    private UUID pendingTarget;
    @Nullable
    private UUID pendingActor;
    @Nullable
    private UUID armedOrder;
    private boolean unlawfulIntent;
    private long pendingGeneration;
    private int trapTicks;
    private int sweepCounter;

    public GallowsBlockEntity(BlockPos pos, BlockState state) {
        super(CrimeBlockEntities.GALLOWS.get(), pos, state);
    }

    public long generation() {
        return generation;
    }

    public boolean windingUp() {
        return windup > 0;
    }

    /** A load or a release: anything pending is void. */
    public void occupancyChanged() {
        generation++;
        cancel(null, false);
        setChanged();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        cancel(null, false);
    }

    // --- the lever -------------------------------------------------------------------------------------------

    /** The crossbeam was used. Arms a lawful order, confirms an unlawful use, or cancels a wind-up. */
    public void pullLever(ServerLevel level, BlockPos device, BlockState state, ServerPlayer actor) {
        if (windup > 0) {
            cancel(actor, true);
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        DetentionRecord held = DetentionService.at(data, level.dimension().location(), device).orElse(null);
        Entity found = held == null ? null : TetherService.find(level.getServer(), held.subject());
        if (!(found instanceof LivingEntity occupant) || !occupant.isAlive()) {
            DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.gallows.empty"));
            return;
        }
        if (lawfulOrderPossible(level, occupant)) {
            if (dev.otectus.mcacrime.compat.ReviveCompat.downed(occupant)) {
                DeviceFeedback.say(actor, device, Component.translatable("mcacrime.execution.refused.downed",
                        occupant.getDisplayName()));
                return;
            }
            var armed = ExecutionAuthorization.arm(level.getServer(), occupant.getUUID(), actor.getUUID(), true, false,
                    level.dimension().location(), device, level.getGameTime(), held.occupantGeneration(), held.id());
            if (armed.isPresent()) {
                begin(level, device, occupant, actor, armed.get().orderId(), false, held.occupantGeneration());
                return;
            }
            DeviceFeedback.say(actor, device, DeviceFeedback.refusal(ExecutionAuthorization.lastRefusal(), occupant));
            return;
        }
        switch (DeviceActions.requestUnlawful(actor, level.dimension().location(), device, occupant.getUUID(),
                held.occupantGeneration(), level.getGameTime())) {
            case WARNED -> DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.unlawful.warning",
                    occupant.getDisplayName(), Component.translatable("block.mcacrime.gallows")));
            case CONFIRMED -> {
                DeviceFeedback.say(actor, device, Component.translatable("mcacrime.device.unlawful.committed",
                        occupant.getDisplayName()));
                begin(level, device, occupant, actor, null, true, held.occupantGeneration());
            }
            case DISABLED -> DeviceFeedback.say(actor, device, why(level, occupant));
        }
    }

    /** Why there is no lawful basis, in the order a player can act on. */
    private static Component why(ServerLevel level, LivingEntity occupant) {
        if (!gallowsEnabled()) {
            return Component.translatable("mcacrime.device.gallows.disabled", occupant.getDisplayName());
        }
        if (!ExecutionAuthorization.featureEnabled()) {
            return Component.translatable("mcacrime.execution.refused.disabled");
        }
        return Component.translatable("mcacrime.device.gallows.not_condemned", occupant.getDisplayName());
    }

    private static boolean lawfulOrderPossible(ServerLevel level, LivingEntity occupant) {
        return gallowsEnabled() && ExecutionAuthorization.featureEnabled()
                && ExecutionAuthorization.condemned(level.getServer(), occupant.getUUID());
    }

    private void begin(ServerLevel level, BlockPos device, LivingEntity occupant, ServerPlayer actor,
                       @Nullable UUID order, boolean unlawful, long occupancyGeneration) {
        windup = windupTicks();
        pendingTarget = occupant.getUUID();
        pendingActor = actor.getUUID();
        armedOrder = order;
        unlawfulIntent = unlawful;
        pendingGeneration = occupancyGeneration;
        CrimeSounds.gallowsArmed(level, device);
        // The visible warning: everybody nearby is told, which is also the window in which a rescue, a pardon or
        // a changed occupant cancels the act.
        Component warning = Component.translatable("mcacrime.device.gallows.warning", actor.getDisplayName(),
                occupant.getDisplayName());
        for (ServerPlayer near : level.getEntitiesOfClass(ServerPlayer.class, new AABB(device).inflate(24.0D))) {
            near.displayClientMessage(warning, true);
        }
    }

    private void cancel(@Nullable ServerPlayer actor, boolean say) {
        boolean wasWinding = windup > 0;
        if (pendingTarget != null && armedOrder != null) {
            ExecutionAuthorization.clear(pendingTarget, ExecutionAuthorization.ClearReason.EXPIRED);
        }
        windup = 0;
        pendingTarget = null;
        pendingActor = null;
        armedOrder = null;
        unlawfulIntent = false;
        if (say && wasWinding && actor != null) {
            DeviceFeedback.say(actor, worldPosition, Component.translatable("mcacrime.device.gallows.cancelled"));
        }
    }

    // --- the tick ------------------------------------------------------------------------------------------------

    public static void serverTick(Level level, BlockPos pos, BlockState state, GallowsBlockEntity self) {
        if (!(level instanceof ServerLevel server) || state.getValue(GallowsBlock.PART) != GallowsBlock.Part.LOWER) {
            return;
        }
        if (self.trapTicks > 0 && --self.trapTicks == 0 && state.getValue(GallowsBlock.TRAP)) {
            level.setBlock(pos, state.setValue(GallowsBlock.TRAP, Boolean.FALSE), Block.UPDATE_ALL);
        }
        CrimeWorldData data = CrimeWorldData.get(server.getServer());
        DetentionRecord record = DetentionService.at(data, level.dimension().location(), pos).orElse(null);
        if (record == null) {
            if (self.windup > 0) {
                self.cancel(null, false);
            }
            return;
        }
        Entity subject = TetherService.find(server.getServer(), record.subject());
        if (subject instanceof LivingEntity living && living.isAlive() && living.level() != server) {
            self.sweepCounter = 0;
            DetentionService.release(server.getServer(), data, record.id(),
                    DetentionService.ReleaseReason.ADMINISTRATIVE)
                    .ifPresent(ended -> CustodyTransitionService.onDetentionEnded(server.getServer(), ended,
                            DetentionService.ReleaseReason.ADMINISTRATIVE, null));
            self.occupancyChanged();
            return;
        }
        if (!(subject instanceof LivingEntity occupant) || !occupant.isAlive()) {
            if (++self.sweepCounter >= SWEEP_INTERVAL_TICKS) {
                self.sweepCounter = 0;
                if (subject != null) {
                    DetentionService.release(server.getServer(), data, record.id(),
                            DetentionService.ReleaseReason.OCCUPANT_DIED)
                            .ifPresent(ended -> CustodyTransitionService.onDetentionEnded(server.getServer(), ended,
                                    DetentionService.ReleaseReason.OCCUPANT_DIED, null));
                    self.occupancyChanged();
                }
            }
            return;
        }
        self.sweepCounter = 0;
        hold(pos, state, occupant);
        self.countBreakoutWork(server, pos, state, data, record, occupant);
        if (self.windup > 0 && --self.windup == 0) {
            self.strike(server, pos, state, record, occupant);
        }
    }

    /** Keeps the occupant on the trap, facing out. */
    private static void hold(BlockPos pos, BlockState state, LivingEntity occupant) {
        Vec3 standing = GallowsBlock.standingPosition(pos);
        float yaw = state.getValue(GallowsBlock.FACING).toYRot();
        occupant.setDeltaMovement(Vec3.ZERO);
        if (occupant.position().distanceToSqr(standing) > 1.0E-4D) {
            occupant.teleportTo(standing.x, standing.y, standing.z);
        }
        occupant.setYBodyRot(yaw);
        occupant.setYHeadRot(yaw);
        occupant.setYRot(yaw);
        occupant.fallDistance = 0.0F;
        occupant.hurtMarked = true;
    }

    private void countBreakoutWork(ServerLevel level, BlockPos pos, BlockState state, CrimeWorldData data,
                                   DetentionRecord record, LivingEntity occupant) {
        boolean crouching = occupant.isCrouching() || occupant.isShiftKeyDown();
        if (crouching == occupantWasCrouching) {
            return;
        }
        occupantWasCrouching = crouching;
        setChanged();
        if (!DetentionService.addBreakoutWork(data, record.id())) {
            return;
        }
        DetentionService.release(level.getServer(), data, record.id(), DetentionService.ReleaseReason.BROKE_OUT)
                .ifPresent(ended -> CustodyTransitionService.onDetentionEnded(level.getServer(), ended,
                        DetentionService.ReleaseReason.BROKE_OUT,
                        occupant instanceof net.minecraft.world.entity.player.Player player ? player : null));
        occupancyChanged();
        CrimeSounds.detentionBroken(level, pos);
    }

    /** The trap opens. At most one attributed damage action, for exactly the occupant the act was begun on. */
    private void strike(ServerLevel level, BlockPos pos, BlockState state, DetentionRecord record, LivingEntity occupant) {
        UUID target = pendingTarget;
        UUID order = armedOrder;
        boolean unlawful = unlawfulIntent;
        long generationAtStart = pendingGeneration;
        Entity actor = pendingActor == null ? null : TetherService.find(level.getServer(), pendingActor);
        windup = 0;
        pendingTarget = null;
        pendingActor = null;
        armedOrder = null;
        unlawfulIntent = false;
        level.setBlock(pos, state.setValue(GallowsBlock.TRAP, Boolean.TRUE), Block.UPDATE_ALL);
        trapTicks = TRAP_OPEN_TICKS;
        CrimeSounds.gallowsTrap(level, pos);
        boolean sameOccupant = target != null && target.equals(occupant.getUUID())
                && record.occupantGeneration() == generationAtStart;
        if (!sameOccupant) {
            tell(actor, pos, Component.translatable("mcacrime.device.gallows.void"));
            return;
        }
        if (unlawful) {
            if (DeviceActions.unlawfulAllowed()) {
                DeviceActions.strike(level, occupant, actor, false, null, "gallows");
            }
            return;
        }
        ExecutionAuthorization.StrikeVerdict verdict = ExecutionAuthorization.strikeVerdict(
                gallowsEnabled() && ExecutionAuthorization.featureEnabled(), occupant.isAlive(),
                ExecutionAuthorization.condemned(level.getServer(), target),
                ExecutionAuthorization.pending(target, level.getGameTime()).orElse(null), order, target,
                actor == null ? null : actor.getUUID(), level.dimension().location(), pos,
                record.subject(), record.id(), record.occupantGeneration());
        if (verdict != ExecutionAuthorization.StrikeVerdict.STRIKE) {
            tell(actor, pos, Component.translatable("mcacrime.device.guillotine.order_void",
                    Component.translatable("mcacrime.device.guillotine.verdict."
                            + verdict.name().toLowerCase(java.util.Locale.ROOT))));
            return;
        }
        if (dev.otectus.mcacrime.compat.ReviveCompat.downed(occupant)) {
            ExecutionAuthorization.clear(target, ExecutionAuthorization.ClearReason.ATTEMPTED);
            tell(actor, pos, Component.translatable("mcacrime.execution.refused.downed", occupant.getDisplayName()));
            return;
        }
        DeviceActions.Outcome outcome = DeviceActions.strike(level, occupant, actor, true, order, "gallows");
        if (outcome != DeviceActions.Outcome.KILLED) {
            tell(actor, pos, Component.translatable("mcacrime.device.execution.survived", occupant.getDisplayName()));
        }
    }

    private static void tell(@Nullable Entity actor, BlockPos pos, Component message) {
        if (actor instanceof ServerPlayer player) {
            DeviceFeedback.say(player, pos, message);
        }
    }

    // --- settings ------------------------------------------------------------------------------------------------

    static boolean gallowsEnabled() {
        try {
            return McaCrimeConfig.COMMON.gallowsEnabled.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    static int windupTicks() {
        try {
            return McaCrimeConfig.COMMON.gallowsWindupTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 40;
        }
    }

    // --- persistence -----------------------------------------------------------------------------------------------

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putLong("Generation", generation);
        tag.putBoolean("WasCrouching", occupantWasCrouching);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        generation = tag.getLong("Generation");
        occupantWasCrouching = tag.getBoolean("WasCrouching");
        // A wind-up is never restored: the act is cancelled by the unload, and the occupant stays held.
        windup = 0;
    }
}
