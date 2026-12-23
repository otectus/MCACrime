package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.jail.CellBlueprint;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.JailRegion;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Shared server-side implementation for manual permanent-prison release overrides.
 *
 * <p>Both the Warden's Desk ({@link PrisonManagement}, {@link PrisonExitSelection}) and
 * {@code /crime facility exit ...} ({@link dev.otectus.mcacrime.command.JailFacilityCommand}) route every
 * inspection, validation, update and reset through this class, so permissions, distance limits, safety checks,
 * audit logging and live screen invalidation are identical across both interfaces.
 *
 * <p><b>Distance limit:</b> A manual release destination must sit within {@link #MAX_OVERRIDE_DISTANCE} blocks
 * (48 blocks, Euclidean 3D distance) of the prison's operational bounding box {@code min..max}, in the same
 * dimension, and strictly outside confinement areas. This allows placing the release point just beyond a new
 * front gate or courtyard while preventing cross-world teleports and never force-loading chunks.
 */
public final class PrisonReleaseExit {

    /** Maximum 3D Euclidean distance from the prison's operational bounds to its manual release point. */
    public static final int MAX_OVERRIDE_DISTANCE = 48;

    private PrisonReleaseExit() {
    }

    public enum Mode {
        AUTOMATIC,
        MANUAL;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Validation / refusal outcome. Each non-OK value has a localized explanation and fix guidance. */
    public enum Reason {
        OK,
        READ_ONLY,
        DENIED,
        STALE,
        NOT_ACTIVE,
        WRONG_DIMENSION,
        TOO_FAR,
        INSIDE_CONFINEMENT,
        UNLOADED,
        OUT_OF_BOUNDS,
        HAZARD,
        NO_FOOTING,
        NO_CLEARANCE,
        OCCUPIED;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String messageKey() {
            return "mcacrime.facility.exit.reason." + code();
        }

        public String shortKey() {
            return "gui.mcacrime.prison.exit_reason." + code();
        }

        public Component message() {
            if (this == TOO_FAR) {
                return Component.translatable(messageKey(), MAX_OVERRIDE_DISTANCE);
            }
            return Component.translatable(messageKey());
        }

        public Component shortLabel() {
            if (this == TOO_FAR) {
                return Component.translatable(shortKey(), MAX_OVERRIDE_DISTANCE);
            }
            return Component.translatable(shortKey());
        }

        @Nullable
        public static Reason fromCode(@Nullable String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            for (Reason reason : values()) {
                if (reason.name().equalsIgnoreCase(raw)) {
                    return reason;
                }
            }
            return null;
        }
    }

    /** Read-only snapshot of a prison's release configuration and live override health. */
    public record Status(Mode mode, @Nullable BlockPos manualExit, BlockPos automaticExit, BlockPos effectiveExit,
                         Reason overrideHealth, boolean usingFallback) {
    }

    /** Outcome of a set/reset mutation. */
    public record MutationResult(boolean ok, Reason reason, @Nullable PermanentJail updated, boolean changed) {
        static MutationResult ok(PermanentJail updated, boolean changed) {
            return new MutationResult(true, Reason.OK, updated, changed);
        }

        static MutationResult refuse(Reason reason) {
            return new MutationResult(false, reason, null, false);
        }
    }

    /** Outcome of resolving the release exit at actual prisoner release time. */
    public record ReleaseResolution(@Nullable BlockPos destination, boolean usedOverride, boolean fellBack,
                                    Reason fallbackReason) {
    }

    /** Pure probe for unit-testable validation without a live world. */
    @FunctionalInterface
    public interface Probe {
        enum Question {
            LOADED,
            IN_BOUNDS,
            FLOOR_HAZARD,
            BODY_HAZARD,
            FLOOR_SOLID,
            BODY_CLEAR,
            UNOCCUPIED
        }

        boolean test(Question question, BlockPos feet);
    }

    // --- pure geometry & validation ---------------------------------------------------------------------------

    /** Shortest 3D Euclidean squared distance from {@code pos} to the inclusive box {@code [min..max]}. */
    public static double distanceToBoxSqr(BlockPos min, BlockPos max, BlockPos pos) {
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        int dx = pos.getX() < minX ? minX - pos.getX() : (pos.getX() > maxX ? pos.getX() - maxX : 0);
        int dy = pos.getY() < minY ? minY - pos.getY() : (pos.getY() > maxY ? pos.getY() - maxY : 0);
        int dz = pos.getZ() < minZ ? minZ - pos.getZ() : (pos.getZ() > maxZ ? pos.getZ() - maxZ : 0);
        return (double) dx * dx + (double) dy * dy + (double) dz * dz;
    }

    public static boolean withinDistance(PermanentJail jail, BlockPos feet) {
        return distanceToBoxSqr(jail.min(), jail.max(), feet)
                <= (double) MAX_OVERRIDE_DISTANCE * MAX_OVERRIDE_DISTANCE;
    }

    /**
     * Whether standing at {@code feet} (occupying {@code feet} and {@code feet.above()}) lies inside
     * {@code jail}'s confinement area. Allows safe positions immediately outside the prison's outer boundary.
     */
    public static boolean isInsideJailConfinement(PermanentJail jail, BlockPos feet) {
        if (jail == null || feet == null) {
            return false;
        }
        BlockPos head = feet.above();
        if (jail.isInsideOperationalPrison(feet)
                || jail.isInsideOperationalPrison(head)) {
            return true;
        }
        for (PermanentJail.Slot slot : jail.slots()) {
            if (slot.containsInterior(feet) || slot.containsInterior(head)) {
                return true;
            }
            if (slot.door() != null && (feet.equals(slot.door()) || feet.equals(slot.door().above())
                    || head.equals(slot.door()) || head.equals(slot.door().above()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pure validation pipeline shared by tests and live server checks. Checks loaded state before any block
     * inspection so chunks are never force-loaded.
     */
    public static Reason validate(Probe probe, @Nullable PermanentJail jail, @Nullable ResourceLocation targetDim,
                                  @Nullable BlockPos feet, Predicate<BlockPos> insideOtherConfinement) {
        if (jail == null || !jail.active()) {
            return Reason.NOT_ACTIVE;
        }
        if (targetDim == null || !jail.dimension().equals(targetDim)) {
            return Reason.WRONG_DIMENSION;
        }
        if (feet == null) {
            return Reason.OUT_OF_BOUNDS;
        }
        if (!withinDistance(jail, feet)) {
            return Reason.TOO_FAR;
        }
        if (isInsideJailConfinement(jail, feet)
                || (insideOtherConfinement != null && insideOtherConfinement.test(feet))) {
            return Reason.INSIDE_CONFINEMENT;
        }
        if (probe == null || !probe.test(Probe.Question.LOADED, feet)) {
            return Reason.UNLOADED;
        }
        if (!probe.test(Probe.Question.IN_BOUNDS, feet)) {
            return Reason.OUT_OF_BOUNDS;
        }
        if (probe.test(Probe.Question.FLOOR_HAZARD, feet) || probe.test(Probe.Question.BODY_HAZARD, feet)) {
            return Reason.HAZARD;
        }
        if (!probe.test(Probe.Question.FLOOR_SOLID, feet)) {
            return Reason.NO_FOOTING;
        }
        if (!probe.test(Probe.Question.BODY_CLEAR, feet)) {
            return Reason.NO_CLEARANCE;
        }
        if (!probe.test(Probe.Question.UNOCCUPIED, feet)) {
            return Reason.OCCUPIED;
        }
        return Reason.OK;
    }

    /** Live validation on a loaded level. Never force-loads chunks. */
    public static Reason validate(@Nullable ServerLevel level, @Nullable PermanentJailStore store,
                                  @Nullable PermanentJail jail, @Nullable BlockPos feet,
                                  @Nullable Entity ignoredOccupant) {
        if (jail == null || !jail.active()) {
            return Reason.NOT_ACTIVE;
        }
        if (level == null) {
            return Reason.UNLOADED;
        }
        ResourceLocation dim = level.dimension().location();
        Predicate<BlockPos> otherConfinement = pos -> isInsideAnyOtherConfinement(level.getServer(), store, jail, dim, pos);
        return validate(liveProbe(level, ignoredOccupant), jail, dim, feet, otherConfinement);
    }

    private static boolean isInsideAnyOtherConfinement(@Nullable MinecraftServer server,
                                                       @Nullable PermanentJailStore store,
                                                       PermanentJail self, ResourceLocation dim, BlockPos feet) {
        if (store != null) {
            for (PermanentJail other : store.jailsIn(dim)) {
                if (other.id().equals(self.id()) || !other.active()) {
                    continue;
                }
                if (isInsideJailConfinement(other, feet)) {
                    return true;
                }
            }
        }
        if (server != null) {
            CrimeWorldData data = CrimeWorldData.get(server);
            for (HoldingCell cell : data.holdingCells()) {
                if (JailRegion.contains(cell.anchor(), CellBlueprint.INTERIOR_RADIUS + 1, cell.dim(), feet, dim)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Probe liveProbe(ServerLevel level, @Nullable Entity ignoredOccupant) {
        return (question, feet) -> {
            try {
                BlockPos below = feet.below();
                BlockPos head = feet.above();
                return switch (question) {
                    case LOADED -> level.isLoaded(below) && level.isLoaded(feet) && level.isLoaded(head);
                    case IN_BOUNDS -> !level.isOutsideBuildHeight(below)
                            && !level.isOutsideBuildHeight(feet)
                            && !level.isOutsideBuildHeight(head)
                            && level.getWorldBorder().isWithinBounds(feet);
                    case FLOOR_HAZARD -> SafeCustodyDestination.isHazardous(level.getBlockState(below));
                    case BODY_HAZARD -> {
                        BlockState feetState = level.getBlockState(feet);
                        BlockState headState = level.getBlockState(head);
                        yield SafeCustodyDestination.isHazardous(feetState)
                                || SafeCustodyDestination.isHazardous(headState)
                                || !level.getFluidState(feet).isEmpty()
                                || !level.getFluidState(head).isEmpty();
                    }
                    case FLOOR_SOLID -> !level.getBlockState(below).getCollisionShape(level, below).isEmpty();
                    case BODY_CLEAR -> level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                            && level.getBlockState(head).getCollisionShape(level, head).isEmpty()
                            && level.noCollision(ignoredOccupant, SafeCustodyDestination.standingBox(feet));
                    case UNOCCUPIED -> {
                        AABB body = SafeCustodyDestination.standingBox(feet);
                        yield level.getEntitiesOfClass(LivingEntity.class, body,
                                e -> e != ignoredOccupant && e.isAlive() && !e.isSpectator()).isEmpty();
                    }
                };
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA: Crime could not probe manual exit {} for {}: {}",
                        feet, question, t.toString());
                return question == Probe.Question.FLOOR_HAZARD || question == Probe.Question.BODY_HAZARD;
            }
        };
    }

    // --- authority --------------------------------------------------------------------------------------------

    public static boolean mayInspect(CommandSourceStack source, @Nullable PermanentJail jail) {
        if (source == null || jail == null) {
            return false;
        }
        if (source.hasPermission(2)) {
            return true;
        }
        return source.getEntity() instanceof ServerPlayer player
                && PrisonAuthority.may(player, jail, PrisonAuthority.Power.VIEW);
    }

    public static boolean mayManage(CommandSourceStack source, @Nullable PermanentJail jail) {
        if (source == null || jail == null) {
            return false;
        }
        if (source.getEntity() instanceof ServerPlayer player) {
            return PrisonAuthority.may(player, jail, PrisonAuthority.Power.MANAGE);
        }
        return source.hasPermission(3);
    }

    // --- inspection & mutation --------------------------------------------------------------------------------

    /** Inspects the release exit mode, coordinates, and live override health without mutating anything. */
    public static Status inspect(@Nullable MinecraftServer server, PermanentJail jail) {
        BlockPos auto = jail.entrance();
        BlockPos manual = jail.releaseOverride();
        if (manual == null) {
            return new Status(Mode.AUTOMATIC, null, auto, auto, Reason.OK, false);
        }
        if (server == null) {
            return new Status(Mode.MANUAL, manual, auto, manual, Reason.OK, false);
        }
        PermanentJailStore store = PermanentJails.store(server);
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        Reason health = jail.active()
                ? validate(level, store, jail, manual, null)
                : Reason.NOT_ACTIVE;
        if (health == Reason.OK) {
            return new Status(Mode.MANUAL, manual, auto, manual, Reason.OK, false);
        }
        return new Status(Mode.MANUAL, manual, auto, auto, health, true);
    }

    /** Shared server-side entry point to set a manual release override (feet coordinates). */
    public static MutationResult set(MinecraftServer server, @Nullable ServerPlayer actor, boolean consoleOp,
                                     PermanentJail expected, ServerLevel targetLevel, BlockPos feet) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return MutationResult.refuse(Reason.READ_ONLY);
        }
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || expected == null) {
            return MutationResult.refuse(Reason.STALE);
        }
        PermanentJail live = store.jail(expected.id());
        if (live == null || !live.equals(expected)) {
            return MutationResult.refuse(Reason.STALE);
        }
        boolean authorized = actor != null
                ? PrisonAuthority.may(actor, live, PrisonAuthority.Power.MANAGE)
                : consoleOp;
        if (!authorized) {
            return MutationResult.refuse(Reason.DENIED);
        }
        if (!live.active()) {
            return MutationResult.refuse(Reason.NOT_ACTIVE);
        }
        Reason check = validate(targetLevel, store, live, feet, actor);
        if (check != Reason.OK) {
            return MutationResult.refuse(check);
        }
        BlockPos normalized = feet.immutable();
        boolean changed = !Objects.equals(live.releaseOverride(), normalized);
        if (!changed) {
            return MutationResult.ok(live, false);
        }
        String previous = live.releaseOverride() == null ? "auto" : live.releaseOverride().toShortString();
        if (!store.setReleaseOverride(live, normalized)) {
            return MutationResult.refuse(Reason.READ_ONLY);
        }
        PermanentJail updated = store.jail(live.id());
        logChange(server, live.id(), actor, previous + " → " + normalized.toShortString());
        PrisonEvents.onJailChanged(server, live.id());
        McaCrime.LOGGER.info("Prison release exit set actor={} jail={} exit={} auto={}",
                actor == null ? "console" : actor.getUUID(), live.id(), normalized.toShortString(),
                live.entrance().toShortString());
        return MutationResult.ok(updated != null ? updated : live.withReleaseOverride(normalized), true);
    }

    /** Shared server-side entry point to reset a prison back to automatic release behavior. */
    public static MutationResult reset(MinecraftServer server, @Nullable ServerPlayer actor, boolean consoleOp,
                                       PermanentJail expected) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return MutationResult.refuse(Reason.READ_ONLY);
        }
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || expected == null) {
            return MutationResult.refuse(Reason.STALE);
        }
        PermanentJail live = store.jail(expected.id());
        if (live == null || !live.equals(expected)) {
            return MutationResult.refuse(Reason.STALE);
        }
        boolean authorized = actor != null
                ? PrisonAuthority.may(actor, live, PrisonAuthority.Power.MANAGE)
                : consoleOp;
        if (!authorized) {
            return MutationResult.refuse(Reason.DENIED);
        }
        if (!live.active()) {
            return MutationResult.refuse(Reason.NOT_ACTIVE);
        }
        if (!live.hasReleaseOverride()) {
            return MutationResult.ok(live, false);
        }
        String previous = live.releaseOverride().toShortString();
        if (!store.setReleaseOverride(live, null)) {
            return MutationResult.refuse(Reason.READ_ONLY);
        }
        PermanentJail updated = store.jail(live.id());
        logChange(server, live.id(), actor, previous + " → auto");
        PrisonEvents.onJailChanged(server, live.id());
        McaCrime.LOGGER.info("Prison release exit reset to automatic actor={} jail={} auto={}",
                actor == null ? "console" : actor.getUUID(), live.id(), live.entrance().toShortString());
        return MutationResult.ok(updated != null ? updated : live.withReleaseOverride(null), true);
    }

    private static void logChange(MinecraftServer server, UUID jailId, @Nullable ServerPlayer actor, String detail) {
        if (actor != null) {
            PrisonRecords.log(server, jailId, actor, "release_exit", detail);
        } else {
            PrisonRecords.of(server).log(jailId, new PrisonRecords.Entry(
                    server.overworld().getGameTime(), null, "console", "release_exit", detail));
        }
    }

    // --- release-time resolution ------------------------------------------------------------------------------

    /**
     * Evaluates a prison's current manual release override at actual release time.
     *
     * <p>If no override is configured, returns {@code usedOverride=false, fellBack=false}. If an override is
     * configured and passes all safety checks for {@code prisoner}, returns it. If it fails any check, retains the
     * override, records the fallback reason in logs/history, informs a released player, and signals the caller to
     * use the established safe automatic release.
     */
    public static ReleaseResolution resolveForRelease(ServerLevel level, PermanentJailStore store,
                                                      PermanentJail jail, Entity prisoner) {
        BlockPos override = jail.releaseOverride();
        if (override == null) {
            return new ReleaseResolution(null, false, false, Reason.OK);
        }
        Reason verdict = validate(level, store, jail, override, prisoner);
        if (verdict == Reason.OK) {
            return new ReleaseResolution(override, true, false, Reason.OK);
        }
        MinecraftServer server = level.getServer();
        McaCrime.LOGGER.warn("Prison {} ({}) manual release exit at {} failed ({}); retaining override and falling back to automatic exit {}",
                jail.name(), jail.id(), override.toShortString(), verdict.code(), jail.entrance().toShortString());
        PrisonRecords.of(server).log(jail.id(), new PrisonRecords.Entry(
                server.overworld().getGameTime(), null, "", "exit_fallback",
                verdict.code() + " · " + override.toShortString()));
        if (prisoner instanceof ServerPlayer player) {
            player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.fallback_notice",
                    verdict.shortLabel()));
        }
        return new ReleaseResolution(null, false, true, verdict);
    }
}
