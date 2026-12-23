package dev.otectus.mcacrime.lockpick;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.audio.CrimeSounds;
import dev.otectus.mcacrime.block.entity.SafeBlockEntity;
import dev.otectus.mcacrime.entity.PadlockEntity;
import dev.otectus.mcacrime.locks.LockHolder;
import dev.otectus.mcacrime.locks.LockInteractions;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.LockpickBeginS2CPacket;
import dev.otectus.mcacrime.network.LockpickPhaseS2CPacket;
import dev.otectus.mcacrime.network.LockpickResultS2CPacket;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.restraint.RemovalService;
import dev.otectus.mcacrime.restraint.RestraintDefinition;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.restraint.Session;
import dev.otectus.mcacrime.restraint.SessionCancelCause;
import dev.otectus.mcacrime.restraint.SessionKind;
import dev.otectus.mcacrime.restraint.SessionRegistry;
import dev.otectus.mcacrime.stat.CrimeStats;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

/**
 * The server half of native lockpicking: it owns the session, the meter and the outcome (M3.3).
 *
 * <p>Every one of upstream's exploits is a thing this class refuses to accept from a packet. The
 * actor is the connection's player, never a UUID in a message. The target was pinned when the session
 * opened, never named by an arriving attempt. The meter is drained here on the server tick. The
 * outcome is computed here. The pick is damaged here. There is no success packet, because there is
 * nothing a client could say that would make a lock open.
 *
 * <p>What the client does own is aiming: it draws the dial, it decides when the player pressed the
 * button, and it sends an angle. That is unavoidable in an alignment game and is stated plainly in
 * the specification — a timing game cannot prove a human supplied the input. What it can do, and what
 * this does, is make fabricated completion, arbitrary targets and impossible rates all impossible.
 */
public final class LockpickService {

    /** Phase targets. Server-side, and never derived from anything a client sent. */
    private static final Random RANDOM = new Random();

    private LockpickService() {
    }

    // --- configuration ------------------------------------------------------------------------------

    public static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.enableLockpicking.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    public static int drainDivisor() {
        try {
            return McaCrimeConfig.COMMON.lockpickDrainPerTickDivisor.get();
        } catch (IllegalStateException notLoaded) {
            return 200;
        }
    }

    public static int minAttemptInterval() {
        try {
            return McaCrimeConfig.COMMON.lockpickMinAttemptIntervalTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 2;
        }
    }

    public static double windowBelow() {
        try {
            return McaCrimeConfig.COMMON.lockpickWindowBelowDegrees.get();
        } catch (IllegalStateException notLoaded) {
            return 10.0D;
        }
    }

    public static double windowAbove() {
        try {
            return McaCrimeConfig.COMMON.lockpickWindowAboveDegrees.get();
        } catch (IllegalStateException notLoaded) {
            return 5.0D;
        }
    }

    public static double maxRange() {
        try {
            return McaCrimeConfig.COMMON.lockpickMaxRangeBlocks.get();
        } catch (IllegalStateException notLoaded) {
            return 5.0D;
        }
    }

    public static boolean destructiveOutcome() {
        try {
            return McaCrimeConfig.COMMON.lockpickDestructiveOutcome.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    private static int sessionTimeoutTicks() {
        try {
            return McaCrimeConfig.COMMON.sessionTimeoutTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 200;
        }
    }

    // --- opening a session ---------------------------------------------------------------------------

    /** Opens a session against a lock holder: a cell door, a safe, a padlock. */
    public static InteractionResult begin(@Nullable ServerPlayer player, @Nullable LockHolder holder,
                                          @Nullable LockRecord lock) {
        if (player == null || holder == null || lock == null || !enabled()) {
            return InteractionResult.PASS;
        }
        if (!lock.locked()) {
            return InteractionResult.PASS; // nothing to pick; the ordinary interaction applies
        }
        BlockPos targetPos = lock.target().blockPos().orElse(null);
        if (holder instanceof PadlockEntity padlock) {
            LockpickTarget target = LockpickTarget.padlock(lock.lockId(), lock.bindingRevision(),
                    padlock.getUUID(), targetPos != null ? targetPos : padlock.blockPosition());
            LockpickProfile profile = holder.pickProfile(lock.reinforced());
            return open(player, target, profile.pick(), lock.revision())
                    ? InteractionResult.SUCCESS
                    : InteractionResult.FAIL;
        }
        if (targetPos == null) {
            return InteractionResult.FAIL;
        }
        LockpickTarget target = LockpickTarget.block(lock.lockId(), lock.bindingRevision(), targetPos);
        LockpickProfile profile = holder.pickProfile(lock.reinforced());
        return open(player, target, profile.pick(), lock.revision())
                ? InteractionResult.SUCCESS
                : InteractionResult.FAIL;
    }

    /**
     * Opens a session against something somebody is wearing.
     *
     * <p>The instance id is pinned, not just the slot: a pair of cuffs removed and replaced during the
     * pick is a different pair, and the session that was aimed at the first one must not open the
     * second.
     */
    public static boolean beginRestraint(@Nullable ServerPlayer actor, @Nullable LivingEntity subject,
                                         @Nullable RestraintSlot slot) {
        if (actor == null || subject == null || slot == null || !enabled()) {
            return false;
        }
        PhysicalRestraintState state = RestraintService.state(subject);
        AppliedRestraint worn = state == null ? null : state.slot(slot).orElse(null);
        if (worn == null) {
            return false;
        }
        RestraintDefinition definition = worn.definition().orElse(null);
        Optional<LockpickProfile.Pick> pick = LockpickProfile.of(definition);
        if (pick.isEmpty()) {
            actor.displayClientMessage(Component.translatable("mcacrime.lockpick.not_pickable"), true);
            return false;
        }
        return open(actor, LockpickTarget.restraint(subject.getUUID(), slot, worn.instanceId()),
                pick.get(), state.revision());
    }

    /** Registered iron doors have a Crime lock but no LockHolder block entity. */
    public static boolean beginCell(ServerPlayer player, BlockPos pos) {
        if (!enabled() || !player.level().isLoaded(pos)
                || !dev.otectus.mcacrime.facility.PermanentJails.isPrisonDoor(player.level().getBlockState(pos)))
            return false;
        var lock = dev.otectus.mcacrime.locks.LockProtection.lockAt(player.level(), pos).orElse(null);
        if (lock == null || !lock.locked()) return false;
        var cell = dev.otectus.mcacrime.facility.PrisonKeys.registeredDoor(player, lock);
        if (cell == null) return false;
        var target = LockpickTarget.block(lock.lockId(), lock.bindingRevision(), lock.target().pos());
        var profile = new LockpickProfile.Pick(McaCrimeConfig.COMMON.prisonPickProgress.get(),
                LockpickProfile.CELL_DOOR.speedIncrease());
        return open(player, target, profile, lock.revision(), cell);
    }

    /** The common half: build the session, register it, tell the client to open its dial. */
    private static boolean open(ServerPlayer player, LockpickTarget target, LockpickProfile.Pick pick,
                                long targetRevision) {
        return open(player, target, pick, targetRevision, null);
    }

    private static boolean open(ServerPlayer player, LockpickTarget target, LockpickProfile.Pick pick,
                                long targetRevision, @Nullable dev.otectus.mcacrime.facility.PrisonKeys.Cell cell) {
        InteractionHand hand = heldPickHand(player, null);
        if (hand == null) {
            return false;
        }
        ItemStack held = player.getItemInHand(hand);
        long now = player.level().getGameTime();
        SessionRegistry registry = SessionRegistry.server();
        registry.forActor(player.getUUID())
                .filter(existing -> existing.kind() == SessionKind.LOCKPICK)
                .map(LockpickSession.class::cast)
                .ifPresent(existing -> end(player, existing, LockpickOutcome.CANCELLED,
                        SessionCancelCause.REPLACED));
        LockpickSession session = new LockpickSession(registry.allocateId(), player.getUUID(), target,
                targetRevision, player.level().dimension().location(),
                BuiltInRegistries.ITEM.getKey(held.getItem()), now + sessionTimeoutTicks(), pick,
                nextTarget(), now);
        session.prisonCell = cell;
        Optional<Session> opened = registry.open(session);
        if (opened.isEmpty()) {
            player.displayClientMessage(Component.translatable("mcacrime.lockpick.busy"), true);
            return false;
        }
        CrimeNetwork.sendLockpickBegin(player, new LockpickBeginS2CPacket(session.id(),
                pick.progressIncrease(), pick.speedIncrease(), session.phase(),
                session.phaseTargetMilliDegrees(), session.meter(), drainDivisor()));
        return true;
    }

    private static int nextTarget() {
        return RANDOM.nextInt(LockpickSession.FULL_TURN_MILLI);
    }

    // --- arriving packets ----------------------------------------------------------------------------

    /**
     * One alignment attempt.
     *
     * <p>Validated in this order: the sender owns this session, the session is live, the session is a
     * lockpick session, the picker still holds a pick, the target is still there and still the same
     * one, and only then is the angle scored. Each of those is a thing upstream does not check.
     */
    public static LockpickSession.AttemptResult attempt(@Nullable ServerPlayer player, long sessionId,
                                                        int phase, int angleMilliDegrees) {
        if (player == null || player.level().isClientSide()) {
            return LockpickSession.AttemptResult.WRONG_PHASE;
        }
        long now = player.level().getGameTime();
        LockpickSession session = session(player, sessionId, now);
        if (session == null) {
            return LockpickSession.AttemptResult.WRONG_PHASE;
        }
        Validity validity = validity(player, session);
        if (validity != Validity.VALID) {
            end(player, session, LockpickOutcome.CANCELLED, cause(validity));
            return LockpickSession.AttemptResult.WRONG_PHASE;
        }
        LockpickSession.AttemptResult result = session.attempt(phase,
                LockpickSession.wrap(angleMilliDegrees), now, minAttemptInterval(), windowBelow(),
                windowAbove());
        switch (result) {
            case HIT -> {
                session.setPhaseTarget(nextTarget());
                CrimeSounds.lockpickProgress(player);
                CrimeNetwork.sendLockpickPhase(player, new LockpickPhaseS2CPacket(session.id(),
                        session.phase(), session.phaseTargetMilliDegrees(), session.meter()));
            }
            case WIN -> succeed(player, session);
            case MISS -> CrimeNetwork.sendLockpickPhase(player, new LockpickPhaseS2CPacket(session.id(),
                    session.phase(), session.phaseTargetMilliDegrees(), session.meter()));
            default -> {
                // refused: nothing changes, and the client is told nothing it could learn from
            }
        }
        return result;
    }

    /** The picker asked to stop. */
    public static void cancel(@Nullable ServerPlayer player, long sessionId) {
        if (player == null) {
            return;
        }
        LockpickSession session = session(player, sessionId, player.level().getGameTime());
        if (session != null) {
            end(player, session, LockpickOutcome.CANCELLED, SessionCancelCause.CANCELLED);
        }
    }

    @Nullable
    private static LockpickSession session(ServerPlayer player, long sessionId, long now) {
        return SessionRegistry.server().validate(sessionId, player.getUUID(), now)
                .filter(session -> session.kind() == SessionKind.LOCKPICK)
                .map(LockpickSession.class::cast)
                .orElse(null);
    }

    // --- the tick -------------------------------------------------------------------------------------

    /**
     * Drains every live session, and ends the ones whose world moved on.
     *
     * <p>The drain is the clock of the mini-game, so it has to be a server tick rather than a client
     * frame: on a frame clock, a player with a slow machine has an easier lock than a player with a
     * fast one, which is what upstream ships.
     */
    public static void serverTick(@Nullable MinecraftServer server) {
        if (server == null) {
            return;
        }
        long now = server.overworld().getGameTime();
        List<LockpickSession> live = new ArrayList<>();
        SessionRegistry registry = SessionRegistry.server();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            registry.forActor(player.getUUID())
                    .filter(session -> session.kind() == SessionKind.LOCKPICK)
                    .map(LockpickSession.class::cast)
                    .ifPresent(live::add);
        }
        for (LockpickSession session : live) {
            ServerPlayer player = server.getPlayerList().getPlayer(session.actor());
            if (player == null) {
                registry.cancel(session.id(), SessionCancelCause.LOGOUT);
                continue;
            }
            if (!session.live(now)) {
                end(player, session, LockpickOutcome.CANCELLED, SessionCancelCause.EXPIRED);
                continue;
            }
            Validity validity = validity(player, session);
            if (validity != Validity.VALID) {
                end(player, session, LockpickOutcome.CANCELLED, cause(validity));
                continue;
            }
            if (session.drain(now, drainDivisor())) {
                fail(player, session);
            }
        }
    }

    /**
     * Whether a session may continue: same world, in range, still holding the pick, target unchanged.
     *
     * <p>The revision comparison is what makes a stale session harmless. A lock replaced at the same
     * coordinates has a different id; a rekeyed lock has a different binding revision; a replaced
     * restraint has a different instance id. None of them can be opened by a session pinned to its
     * predecessor.
     */
    private static boolean stillValid(ServerPlayer player, LockpickSession session) {
        return validity(player, session) == Validity.VALID;
    }

    /**
     * Why a session may or may not continue (0.8.0 review R09). Checked at the start, on every attempt and
     * at the commit, because starting legally does not establish permission to finish after the picker was
     * cuffed, put in a device, or moved behind a wall.
     */
    public enum Validity {
        VALID,
        /** Dead, a spectator, in another dimension, or the pick left the main hand. */
        ACTOR,
        /** The picker's own restraints or detention now forbid the hand action. */
        RESTRICTED,
        /** The lock, padlock or worn restraint changed, went away or was rekeyed. */
        TARGET,
        /** Out of range, or a solid block now stands between the picker and the lock's access point. */
        ACCESS
    }

    /** The full check behind {@link #stillValid}. */
    public static Validity validity(ServerPlayer player, LockpickSession session) {
        if (!player.isAlive() || player.isSpectator()) {
            return Validity.ACTOR;
        }
        if (!player.level().dimension().location().equals(session.dimension())) {
            return Validity.ACTOR;
        }
        if (heldPickHand(player, session.sourceItem()) == null) {
            return Validity.ACTOR;
        }
        LockpickTarget target = session.lockTarget();
        boolean selfEscape = target.kind() == LockpickTarget.Kind.RESTRAINT
                && player.getUUID().equals(target.subject());
        if (!handsAllowed(player, target, selfEscape)) {
            return Validity.RESTRICTED;
        }
        CrimeWorldData data = LockService.data(player.getServer());
        return switch (target.kind()) {
            case BLOCK, PADLOCK -> {
                LockRecord lock = data == null ? null : data.lock(target.lockId());
                if (lock == null || !lock.locked()
                        || lock.bindingRevision() != target.bindingRevision()
                        || session.prisonCell != null && (!enabled() || lock.revision() != session.targetRevision()
                        || !session.prisonCell.current(player, lock))) {
                    yield Validity.TARGET;
                }
                BlockPos pos = target.position().orElse(null);
                if (pos == null || player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D,
                        pos.getZ() + 0.5D) > maxRange() * maxRange()) {
                    yield Validity.ACCESS;
                }
                if (target.kind() == LockpickTarget.Kind.PADLOCK
                        && !(subject(player, target.entityId()) instanceof PadlockEntity)) {
                    yield Validity.TARGET; // the padlock this session was opened on was taken off or replaced
                }
                yield accessible(player, pos) ? Validity.VALID : Validity.ACCESS;
            }
            case RESTRAINT -> {
                Entity subject = subject(player, target.subject());
                if (!(subject instanceof LivingEntity living)) {
                    yield Validity.TARGET;
                }
                if (player.distanceToSqr(subject) > maxRange() * maxRange()) {
                    yield Validity.ACCESS;
                }
                PhysicalRestraintState state = RestraintService.state(living);
                AppliedRestraint worn = state == null ? null
                        : state.slot(target.slot()).orElse(null);
                if (worn == null || !worn.instanceId().equals(target.instanceId())) {
                    yield Validity.TARGET;
                }
                yield selfEscape || player.hasLineOfSight(living) ? Validity.VALID : Validity.ACCESS;
            }
        };
    }

    /**
     * Whether the picker may use their hands on this target right now.
     *
     * <p>Picking one's own restraint is the restraint design's protected self-escape, decided by the same
     * policy the right-click route uses; a generic "hands unavailable" answer would make picking one's own
     * cuffs impossible. Anything else needs the hand actions an ordinary pick needs: a cuffed or detained
     * picker cannot finish a session started before they were caught.
     */
    static boolean handsAllowed(ServerPlayer player, LockpickTarget target, boolean selfEscape) {
        if (selfEscape) {
            return dev.otectus.mcacrime.restraint.RestrictionResolver.allows(
                    dev.otectus.mcacrime.enforcement.RestraintHandlers.policy(player),
                    dev.otectus.mcacrime.restraint.ProtectedAction.SELF_ESCAPE);
        }
        dev.otectus.mcacrime.restraint.RestraintAction hand = target.kind() == LockpickTarget.Kind.BLOCK
                ? dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_BLOCK
                : dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_ENTITY;
        return dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(player, hand)
                && dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(player,
                dev.otectus.mcacrime.restraint.RestraintAction.USE_ITEM);
    }

    /**
     * Whether the lock at {@code pos} is reachable from the picker's eyes: a clip toward the block's centre
     * either reaches the block (any face of it, or the other half of a door) or reaches nothing solid. A
     * door handle or padlock is reached at the block, not at a point inside it, so the clip stops at the
     * first collision and that collision must be the lock's own block.
     */
    static boolean accessible(ServerPlayer player, BlockPos pos) {
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 centre = net.minecraft.world.phys.Vec3.atCenterOf(pos);
        net.minecraft.world.phys.BlockHitResult hit = player.level().clip(new net.minecraft.world.level.ClipContext(
                eye, centre, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
            return true;
        }
        BlockPos at = hit.getBlockPos();
        return at.equals(pos) || sameLockedBlock(player.level(), pos, at);
    }

    /** The other half of a two-block door, or the other chest of a double chest, counts as the lock. */
    private static boolean sameLockedBlock(Level level, BlockPos lock, BlockPos hit) {
        if (lock.distManhattan(hit) != 1) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState a = level.getBlockState(lock);
        net.minecraft.world.level.block.state.BlockState b = level.getBlockState(hit);
        return a.getBlock() == b.getBlock();
    }

    @Nullable
    private static Entity subject(ServerPlayer player, @Nullable UUID id) {
        if (id == null || !(player.level() instanceof ServerLevel level)) {
            return null;
        }
        return level.getEntity(id);
    }

    // --- outcomes --------------------------------------------------------------------------------------

    /** The meter hit zero. */
    private static void fail(ServerPlayer player, LockpickSession session) {
        end(player, session, LockpickOutcome.FAILED, SessionCancelCause.EXPIRED);
    }

    /**
     * The meter reached forty. The outcome is resolved here, on the server, or not at all.
     *
     * <p>The commit re-checks everything the session was opened against (0.8.0 review R09): the same lock,
     * holder and revision or the same worn instance, the picker's own hands, and access. Statistics, the
     * tampering observation and anything else that rewards success happen only after the target operation
     * actually changed state (R10): a refused or vanished target ends as CANCELLED and awards nothing.
     */
    private static void succeed(ServerPlayer player, LockpickSession session) {
        Validity validity = validity(player, session);
        if (validity != Validity.VALID) {
            end(player, session, LockpickOutcome.CANCELLED, cause(validity));
            return;
        }
        LockpickTarget target = session.lockTarget();
        CrimeWorldData data = LockService.data(player.getServer());
        LockRecord before = target.kind() == LockpickTarget.Kind.RESTRAINT || data == null ? null
                : data.lock(target.lockId());
        boolean opened = switch (target.kind()) {
            case RESTRAINT -> openRestraint(player, target);
            case PADLOCK -> openPadlock(player, data, target);
            case BLOCK -> openBlock(player, data, target, session.prisonCell != null);
        };
        if (opened) {
            CrimeStats.award(player, CrimeStats.SUCCESSFUL_LOCKPICKS);
            dev.otectus.mcacrime.locks.LockTamperingService.onNativePickSucceeded(player, session, before,
                    destructiveOutcome() && target.kind() == LockpickTarget.Kind.BLOCK);
        }
        end(player, session, opened ? LockpickOutcome.SUCCESS : LockpickOutcome.CANCELLED,
                SessionCancelCause.TARGET_REMOVED);
    }

    /** The session-cancel cause a failed check reports. */
    private static SessionCancelCause cause(Validity validity) {
        return switch (validity) {
            case RESTRICTED -> SessionCancelCause.RESTRICTED;
            case ACCESS -> SessionCancelCause.RANGE_LOST;
            case ACTOR, TARGET, VALID -> SessionCancelCause.TARGET_REMOVED;
        };
    }

    private static boolean openRestraint(ServerPlayer player, LockpickTarget target) {
        Entity subject = subject(player, target.subject());
        if (!(subject instanceof LivingEntity living)) {
            return false;
        }
        return RemovalService.remove(living, target.slot(), RemovalService.Reason.PICKED, player)
                .removed();
    }

    /** A picked padlock comes off and the block it was protecting is untouched. */
    private static boolean openPadlock(ServerPlayer player, @Nullable CrimeWorldData data,
                                       LockpickTarget target) {
        Entity entity = subject(player, target.entityId());
        if (!(entity instanceof PadlockEntity padlock)) {
            return false;
        }
        padlock.pickedOpen();
        return true;
    }

    /**
     * A picked door or safe.
     *
     * <p>Two outcomes, and the default is the non-destructive one (§6.2). {@code true} reproduces the
     * named Cuffed parity outcome — the block is destroyed — and for a safe the contents are moved out
     * <b>before</b> the removal, exactly once, rather than being left to a loot table that may or may
     * not run.
     */
    private static boolean openBlock(ServerPlayer player, @Nullable CrimeWorldData data,
                                     LockpickTarget target, boolean prisonDoor) {
        BlockPos pos = target.position().orElse(null);
        if (pos == null || data == null) {
            return false;
        }
        if (!destructiveOutcome()) {
            boolean unlocked = LockService.setLocked(data, target.lockId(), false).isPresent();
            if (unlocked) {
                CrimeSounds.lockPicked(player.level(), pos);
                notifyHolder(player.level(), pos);
                if (prisonDoor) {
                    var state = player.level().getBlockState(pos);
                    if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door)
                        door.setOpen(player, player.level(), state, pos, true);
                }
            }
            return unlocked;
        }
        Level level = player.level();
        // A denied operation must not first empty a safe or detach its lock (0.8.0 review D1): ask the
        // protection layer (claims, spawn protection, other mods' break handlers) before anything moves.
        if (!mayBreak(player, pos)) {
            player.displayClientMessage(Component.translatable("mcacrime.lockpick.protected"), true);
            return false;
        }
        if (level.getBlockEntity(pos) instanceof SafeBlockEntity safe) {
            Containers.dropContents(level, pos, safe);
            safe.clearContent();
        }
        LockService.detach(data, target.lockId());
        CrimeSounds.lockPicked(level, pos);
        return level.destroyBlock(pos, true, player);
    }

    /** Whether {@code player} may break the block at {@code pos}: build permission and the Forge break event. */
    static boolean mayBreak(ServerPlayer player, BlockPos pos) {
        Level level = player.level();
        if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) {
            return false;
        }
        net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event = new net.neoforged.neoforge.event.level.BlockEvent.BreakEvent(
                level, pos, level.getBlockState(pos), player);
        return !net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(event).isCanceled();
    }

    /** Lets a block entity know its lock changed, when one is there to be told. */
    private static void notifyHolder(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof LockHolder holder) {
            holder.onLockChanged();
        }
    }

    /**
     * Ends a session, damages the pick once, and tells the client what happened.
     *
     * <p>One damage per session, whatever the outcome, which is the source's behaviour and the honest
     * one: a pick is consumed by the attempt, not by the result. Breaking is counted separately from
     * using, because those are two different statistics and the specification says so.
     */
    private static void end(ServerPlayer player, LockpickSession session, LockpickOutcome outcome,
                            SessionCancelCause cause) {
        if (outcome != LockpickOutcome.SUCCESS && session.progressed()) {
            // Real progress on a lock that held is an attempt (0.8.0 review D2); judged once, here.
            CrimeWorldData data = LockService.data(player.getServer());
            LockRecord lock = data == null || session.lockTarget().lockId() == null ? null
                    : data.lock(session.lockTarget().lockId());
            dev.otectus.mcacrime.locks.LockTamperingService.onNativePickAbandoned(player, session, lock);
        }
        session.finish();
        SessionRegistry.server().cancel(session.id(), cause);
        if (outcome != LockpickOutcome.CANCELLED || session.progressed()) {
            damagePick(player, session.sourceItem(), outcome);
        }
        CrimeNetwork.sendLockpickResult(player, new LockpickResultS2CPacket(session.id(), outcome));
    }

    @Nullable
    private static InteractionHand heldPickHand(ServerPlayer player,
                                                @Nullable net.minecraft.resources.ResourceLocation requiredItem) {
        if (matchesPick(player.getMainHandItem(), requiredItem)) {
            return InteractionHand.MAIN_HAND;
        }
        if (matchesPick(player.getOffhandItem(), requiredItem)) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private static boolean matchesPick(ItemStack stack,
                                       @Nullable net.minecraft.resources.ResourceLocation requiredItem) {
        if (!LockInteractions.isLockpick(stack)) {
            return false;
        }
        if (requiredItem == null) {
            return true;
        }
        return requiredItem.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /** Spends {@link PickWear#NATIVE_PICK_WEAR} durability on one pick, splitting multi-item stacks safely. */
    private static void damagePick(ServerPlayer player,
                                   @Nullable net.minecraft.resources.ResourceLocation sourceItem,
                                   LockpickOutcome outcome) {
        InteractionHand hand = heldPickHand(player, sourceItem);
        if (hand == null && sourceItem != null) {
            hand = heldPickHand(player, null);
        }
        if (hand == null || player.getAbilities().instabuild) {
            return;
        }
        ItemStack held = player.getItemInHand(hand);
        if (!LockInteractions.isLockpick(held)) {
            return;
        }
        EquipmentSlot slot = hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
        if (!held.isDamageableItem()) {
            if (outcome == LockpickOutcome.FAILED && held.is(dev.otectus.mcacrime.locks.LockTags.LOCKPICKS)) {
                net.minecraft.world.item.Item brokenItem = held.getItem();
                held.shrink(1);
                player.onEquippedItemBroken(brokenItem, slot);
                CrimeSounds.lockpickBroke(player);
                CrimeStats.award(player, CrimeStats.LOCKPICKS_BROKEN);
            }
            return;
        }
        int wear = PickWear.NATIVE_PICK_WEAR;
        boolean broke;
        if (held.getCount() <= 1) {
            int countBefore = held.getCount();
            held.hurtAndBreak(wear, player, slot);
            broke = held.getCount() < countBefore;
        } else {
            ItemStack wornPick = held.copy();
            wornPick.setCount(1);
            int damageBefore = wornPick.getDamageValue();
            wornPick.hurtAndBreak(wear, player, slot);
            if (wornPick.isEmpty()) {
                held.shrink(1);
                if (!held.isEmpty()) {
                    held.setDamageValue(0);
                }
                broke = true;
            } else {
                broke = false;
                if (wornPick.getDamageValue() != damageBefore) {
                    ItemStack remainder = held.copy();
                    remainder.shrink(1);
                    remainder.setDamageValue(0);
                    player.setItemInHand(hand, wornPick);
                    if (!player.getInventory().add(remainder)) {
                        player.drop(remainder, false);
                    }
                }
            }
        }
        if (broke) {
            CrimeSounds.lockpickBroke(player);
            CrimeStats.award(player, CrimeStats.LOCKPICKS_BROKEN);
        }
    }
}
