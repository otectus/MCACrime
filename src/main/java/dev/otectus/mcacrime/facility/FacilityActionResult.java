package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

/**
 * Server-authoritative, structured outcome for permanent-prison lifecycle and management actions.
 *
 * <p>Shared by both the Warden's Desk ({@link PrisonManagement}) and {@code /crime facility} commands
 * ({@link dev.otectus.mcacrime.command.JailFacilityCommand}) so refusals always name the actual blocker
 * (cell index, coordinates, conflicting prison, hold type, or protection source) and localize cleanly on
 * each client without server-side English interpolation.
 */
public record FacilityActionResult(
        boolean ok,
        Code code,
        List<String> args,
        List<String> hintArgs,
        @Nullable PermanentJail jail,
        @Nullable BlockPos at,
        int cellIndex) {

    public enum Code {
        OK,
        READ_ONLY,
        DENIED,
        STALE,
        WRONG_DIMENSION,
        CHECKING_OFFLINE,
        NOT_RETIRED,
        ALREADY_RETIRED,
        NOT_ACTIVE,
        DELETED,
        BUILDING_IN_PROGRESS,
        NO_SLOTS,
        OCCUPIED_HOLD,
        ACTIVE_RESERVATION,
        INCOMING_TRANSFER,
        ORPHANED_HOLD,
        OPEN_BAIL,
        ONLINE_CUSTODY,
        OFFLINE_CUSTODY,
        OVERLAPS_JAIL,
        SHARED_CELL_FIXTURE,
        PRIMARY_CONFLICT,
        DRAINING_ACTIVE,
        ALREADY_DRAINING,
        NOT_DRAINING,
        TOO_BIG,
        NOT_LOADED,
        PROTECTED_SPAWN,
        PROTECTED_FTB_CHUNKS,
        PROTECTED_OPEN_PAC,
        PROTECTED_MOD,
        MCA_IDENTITY_MISSING,
        EXIT_UNLOADED,
        EXIT_BLOCKED,
        CELL_MISSING_DOOR,
        CELL_BROKEN_DOOR,
        CELL_LOCKED_DOOR,
        CELL_DOOR_BLOCKED,
        CELL_BROKEN_BED,
        CELL_OBSTRUCTED_STAND,
        CELL_DUPLICATE_STAND,
        CELL_OPEN_ROOM,
        CELL_TOO_LARGE,
        CELL_LOW_CEILING,
        CELL_OTHER_ROOM,
        CELL_LAYOUT_MISMATCH,
        CELL_WALL_BREACHED,
        CELL_NO_ROUTE,
        CONFLICTING_ASSIGNMENT,
        CONFLICTING_ANCHOR,
        RESCAN_NO_CELLS,
        RESCAN_CONFLICT,
        CELL_OCCUPIED,
        REPLACEMENT_UNAVAILABLE,
        DELETE_QUARANTINE,
        DELETE_KEYED_LOCK,
        DELETE_PENDING_DOOR,
        DELETE_EXCLUSION_ERROR,
        RESTORED,
        RETIRED;

        public String slug() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String messageKey() {
            return "mcacrime.facility.reason." + slug();
        }

        public String hintKey() {
            return "mcacrime.facility.hint." + slug();
        }
    }

    public FacilityActionResult {
        code = code == null ? Code.STALE : code;
        args = args == null ? List.of() : List.copyOf(args);
        hintArgs = hintArgs == null ? List.of() : List.copyOf(hintArgs);
        at = at == null ? null : at.immutable();
    }

    public static FacilityActionResult ok(@Nullable PermanentJail jail) {
        return new FacilityActionResult(true, Code.OK, List.of(), List.of(), jail, null, -1);
    }

    public static FacilityActionResult ok(Code code, @Nullable PermanentJail jail, String... args) {
        return new FacilityActionResult(true, code, List.of(args), List.of(), jail, null, -1);
    }

    public static FacilityActionResult refuse(Code code, String... args) {
        return new FacilityActionResult(false, code, List.of(args), List.of(), null, null, -1);
    }

    public static FacilityActionResult refuseAt(Code code, @Nullable BlockPos at, int cellIndex, String... args) {
        return new FacilityActionResult(false, code, List.of(args), List.of(), null, at, cellIndex);
    }

    public static FacilityActionResult refuseWithHint(Code code, @Nullable BlockPos at, int cellIndex,
                                                      List<String> args, List<String> hintArgs) {
        return new FacilityActionResult(false, code, args, hintArgs, null, at, cellIndex);
    }

    public static String jailLabel(PermanentJail jail) {
        String shortId = jail.id().toString().substring(0, 8);
        return jail.name().isBlank() ? shortId : jail.name() + " (" + shortId + ")";
    }

    public static String posText(@Nullable BlockPos pos) {
        return pos == null ? "?" : pos.toShortString();
    }

    public static FacilityActionResult fromProtection(JailConstructionPolicy.CheckResult check) {
        String where = posText(check.pos());
        Code code = switch (check.source()) {
            case SPAWN_PROTECTION -> Code.PROTECTED_SPAWN;
            case FTB_CHUNKS -> Code.PROTECTED_FTB_CHUNKS;
            case OPEN_PAC -> Code.PROTECTED_OPEN_PAC;
            default -> Code.PROTECTED_MOD;
        };
        return refuseAt(code, check.pos(), -1, where);
    }

    public static Code fromSurveyProblem(CellSurvey.Problem problem) {
        return switch (problem) {
            case OPEN_ROOM -> Code.CELL_OPEN_ROOM;
            case ROOM_TOO_LARGE -> Code.CELL_TOO_LARGE;
            case LOW_CEILING -> Code.CELL_LOW_CEILING;
            case OTHER_ROOM -> Code.CELL_OTHER_ROOM;
            case DOOR_BLOCKED -> Code.CELL_DOOR_BLOCKED;
            case DOOR_INCOMPLETE, DOOR_UNSUITABLE, NO_DOOR, ROOM_HAS_NO_DOOR -> Code.CELL_BROKEN_DOOR;
            case BED_INCOMPLETE, NO_BED -> Code.CELL_BROKEN_BED;
            case NO_STAND -> Code.CELL_OBSTRUCTED_STAND;
            case NO_EXIT -> Code.CELL_NO_ROUTE;
            case NOT_LOADED -> Code.NOT_LOADED;
            case PROTECTED -> Code.PROTECTED_MOD;
            case IDENTITY -> Code.MCA_IDENTITY_MISSING;
            case TOO_BIG -> Code.TOO_BIG;
            default -> Code.CELL_LAYOUT_MISMATCH;
        };
    }

    /** Primary localized summary line. */
    public MutableComponent summary() {
        return Component.translatable(code.messageKey(), args.toArray());
    }

    /** Localized actionable guidance line. */
    public MutableComponent hint() {
        return Component.translatable(code.hintKey(), hintArgs.toArray());
    }

    /** Combined localized message for command chat/console output. */
    public MutableComponent commandMessage() {
        MutableComponent main = summary();
        if (ok) {
            return main;
        }
        return main.append(" ").append(hint());
    }

    /** Client-localizable packet feedback for the Warden's Desk UI. */
    public PrisonPageS2CPacket.Feedback toPacketFeedback() {
        String kind = ok ? "success" : (code == Code.CHECKING_OFFLINE ? "info" : "error");
        return new PrisonPageS2CPacket.Feedback(kind, code.messageKey(), args, ok ? "" : code.hintKey(), ok ? List.of() : hintArgs);
    }

    /** Legacy key suffix for backward-compatible {@link PermanentJails#restore(net.minecraft.server.level.ServerLevel, PermanentJail)}. */
    public String legacyRestoreKey() {
        if (ok) {
            return "";
        }
        return switch (code) {
            case READ_ONLY -> "read_only";
            case OVERLAPS_JAIL, SHARED_CELL_FIXTURE -> "register.overlaps";
            case PRIMARY_CONFLICT -> "priority.conflict";
            case TOO_BIG -> "register.too_big";
            case NOT_LOADED, EXIT_UNLOADED -> "register.not_loaded";
            case PROTECTED_SPAWN, PROTECTED_FTB_CHUNKS, PROTECTED_OPEN_PAC, PROTECTED_MOD -> "restore.protected";
            case MCA_IDENTITY_MISSING -> "restore.identity";
            case EXIT_BLOCKED, CELL_NO_ROUTE -> "register.no_exit";
            case CONFLICTING_ASSIGNMENT, CONFLICTING_ANCHOR -> "restore.anchor";
            default -> "restore.invalid";
        };
    }
}
