package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraftforge.fml.ModList;

/**
 * The optional-classloading seam for Locks Reforged, built to the same discipline as
 * {@link ReputationBridge}.
 *
 * <p>Two things cross it, both through {@code compat/locksreforged}, reached by name only after a mod-presence
 * check: fence stock (Locks Reforged's locks, picks and keys, looked up by registry id) and the foreign-lock
 * ownership question (0.8.0 review R11). Restraints are always picked with MCA: Crime's own lockpicking, never with
 * Locks Reforged's menu. Picking a Locks Reforged lock is observed separately, by the optional pick hook
 * ({@code mixin/locks}, reported by {@link LocksPickHookStatus}), which never loads this adapter.
 */
public final class LocksReforgedBridge {

    /** The Locks Reforged mod id, as declared in its own mods.toml. */
    private static final String MOD_ID = "locks";

    private static volatile boolean initialised;
    private static volatile String status = "not initialised";

    private LocksReforgedBridge() {
    }

    /** Whether Locks Reforged is present at all, for the fence-stock decision below. */
    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
    }

    /** Chooses whether the integration runs. Called once from common setup, after every mod has loaded. */
    public static synchronized void init() {
        if (initialised) {
            return;
        }
        initialised = true;

        if (!ModList.get().isLoaded(MOD_ID)) {
            status = "not installed";
            return;
        }
        try {
            Class<?> compat = Class.forName("dev.otectus.mcacrime.compat.locksreforged.LocksReforgedCompat");
            compat.getMethod("registerLockpickStats").invoke(null);
            if (!McaCrimeConfig.COMMON.locksReforgedFenceTrades.get()) {
                status = "pick compat ready; fence trades disabled by config";
                return;
            }
            compat.getMethod("register").invoke(null);
            status = "ready";
            McaCrime.LOGGER.info("MCA: Crime - Locks Reforged detected; lockpick compat active and fences "
                    + "will stock its locks, picks and keys.");
        } catch (NoClassDefFoundError | NoSuchMethodError e) {
            status = "adapter unavailable";
            McaCrime.LOGGER.error("MCA: Crime - the Locks Reforged fence integration could not load; fences "
                    + "will stock vanilla contraband only. Everything else works normally. ({})", e.toString());
        } catch (Throwable t) {
            status = "failed: " + t.getClass().getSimpleName();
            McaCrime.LOGGER.error("MCA: Crime - Locks Reforged is installed but the fence integration could "
                    + "not start; fences will stock vanilla contraband only.", t);
        }
    }

    /**
     * Whether a foreign lock mod owns a target (0.8.0 review R11), in three answers rather than two.
     *
     * <p>Answered through the isolated adapter, by name, and only when the mod is actually installed — so a
     * server without it never resolves a Locks class and never pays for the question. An absent mod owns
     * nothing, which is what makes {@code locks.foreignLockPolicy = REFUSE} a no-op on the ordinary single-mod
     * install. An adapter that cannot answer is {@link #UNAVAILABLE}, never read as "not owned".
     */
    public enum ForeignOwnership {
        OWNED,
        NOT_OWNED,
        /** The installed adapter could not answer; never read as "not owned". */
        UNAVAILABLE
    }

    /**
     * One ownership answer and its reason.
     *
     * @param reason why it is UNAVAILABLE, or why it is NOT_OWNED without asking (e.g. "not installed")
     */
    public record ForeignLockAnswer(ForeignOwnership state, String reason) {
        public static ForeignLockAnswer notOwned(String reason) {
            return new ForeignLockAnswer(ForeignOwnership.NOT_OWNED, reason);
        }

        public static ForeignLockAnswer unavailable(String reason) {
            return new ForeignLockAnswer(ForeignOwnership.UNAVAILABLE, reason);
        }
    }

    private static volatile String lastUnavailable = "";

    /**
     * Whether Locks Reforged owns {@code target}, in three answers (0.8.0 review R11). The mod's absence is the
     * ordinary NOT_OWNED; an installed adapter that cannot answer is UNAVAILABLE with its reason.
     */
    public static ForeignLockAnswer ownership(@javax.annotation.Nullable net.minecraft.world.level.Level level,
                                              @javax.annotation.Nullable dev.otectus.mcacrime.locks.LockTarget target) {
        if (level == null || target == null || target.kind() != dev.otectus.mcacrime.locks.LockTarget.Kind.BLOCK
                || target.pos() == null) {
            return ForeignLockAnswer.notOwned("not a block target");
        }
        if (!installed()) {
            return ForeignLockAnswer.notOwned("Locks Reforged not installed");
        }
        ForeignLockAnswer primary = probePosition(level, target.pos());
        if (primary.state() == ForeignOwnership.OWNED) {
            return primary;
        }
        net.minecraft.core.BlockPos partner = dev.otectus.mcacrime.locks.LockTargetNormalizer.partner(
                level, target.pos());
        if (partner != null) {
            ForeignLockAnswer secondary = probePosition(level, partner);
            if (secondary.state() == ForeignOwnership.OWNED) {
                return secondary;
            }
            if (primary.state() == ForeignOwnership.UNAVAILABLE) {
                return primary;
            }
            if (secondary.state() == ForeignOwnership.UNAVAILABLE) {
                return secondary;
            }
        }
        return primary;
    }

    private static ForeignLockAnswer probePosition(net.minecraft.world.level.Level level,
                                                   net.minecraft.core.BlockPos pos) {
        try {
            java.lang.reflect.Method probe = ownershipMethod();
            if (probe == null) {
                return unavailable("adapter has no ownership lookup");
            }
            String answer = String.valueOf(probe.invoke(null, level, pos));
            if ("OWNED".equals(answer)) {
                return new ForeignLockAnswer(ForeignOwnership.OWNED, "");
            }
            if ("NOT_OWNED".equals(answer)) {
                return ForeignLockAnswer.notOwned("");
            }
            return unavailable(answer.startsWith("UNAVAILABLE:") ? answer.substring("UNAVAILABLE:".length()) : answer);
        } catch (Throwable t) {
            return unavailable(t.toString());
        }
    }

    /** True when configured foreign-lock policy actively refuses co-locking. */
    public static boolean refusalForNewLockPolicyActive() {
        return installed()
                && dev.otectus.mcacrime.locks.ForeignLockPolicy.configured()
                        == dev.otectus.mcacrime.locks.ForeignLockPolicy.REFUSE;
    }

    private static ForeignLockAnswer unavailable(String reason) {
        lastUnavailable = reason == null ? "" : reason;
        return ForeignLockAnswer.unavailable(lastUnavailable);
    }

    /** The last reason an ownership query came back UNAVAILABLE, for diagnostics. Empty if never. */
    public static String lastUnavailableReason() {
        return lastUnavailable;
    }

    /** The pre-review boolean: true only for a positive OWNED answer. */
    public static boolean ownsLock(@javax.annotation.Nullable net.minecraft.world.level.Level level,
                                   @javax.annotation.Nullable dev.otectus.mcacrime.locks.LockTarget target) {
        return ownership(level, target).state() == ForeignOwnership.OWNED;
    }

    /**
     * Whether a new native lock may be attached to {@code target} under {@code locks.foreignLockPolicy}, and if
     * not, the translation key that says why. Null when it may. Never disables access to existing locks.
     */
    @javax.annotation.Nullable
    public static String refusalForNewLock(@javax.annotation.Nullable net.minecraft.world.level.Level level,
                                           @javax.annotation.Nullable dev.otectus.mcacrime.locks.LockTarget target) {
        if (dev.otectus.mcacrime.locks.ForeignLockPolicy.configured() != dev.otectus.mcacrime.locks.ForeignLockPolicy.REFUSE) {
            return null;
        }
        return switch (ownership(level, target).state()) {
            case OWNED -> "mcacrime.lock.foreign_owner";
            case UNAVAILABLE -> "mcacrime.lock.foreign_unknown";
            case NOT_OWNED -> null;
        };
    }

    private static volatile java.lang.reflect.Method ownershipMethod;

    @javax.annotation.Nullable
    private static java.lang.reflect.Method ownershipMethod() throws Exception {
        java.lang.reflect.Method cached = ownershipMethod;
        if (cached == null) {
            cached = Class.forName("dev.otectus.mcacrime.compat.locksreforged.LocksReforgedCompat")
                    .getMethod("ownership", Object.class, Object.class);
            ownershipMethod = cached;
        }
        return cached;
    }

    /** A short human-readable state for the debug commands. */
    public static String status() {
        return status;
    }

    /** Test and shutdown hook. */
    public static synchronized void reset() {
        initialised = false;
        status = "not initialised";
    }
}
