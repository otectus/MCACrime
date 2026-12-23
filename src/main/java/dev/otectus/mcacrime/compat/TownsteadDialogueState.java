package dev.otectus.mcacrime.compat;

import java.lang.ref.WeakReference;

/**
 * The one bit of state that says "MCA: Crime took this screen away; do not put it back".
 *
 * <h2>Why an explicit reason is needed at all</h2>
 *
 * <p>Townstead's dialogue screen does not treat being removed as being finished. Its {@code removed()}
 * queues the screen to reopen when a line is still typing out or a late response is still expected, and
 * only the branch it reaches after an explicit user close restores the HUD, snaps the camera back and
 * tells its own server side that the conversation ended. That is right for a player pressing escape and
 * wrong for every way MCA: Crime replaces the screen: a guard challenge opening over a conversation, or
 * the player asking for the law menu from inside it. Without a reason, Townstead would queue the
 * conversation back on top of a timed legal demand, and the camera and HUD would be restored twice or
 * not at all.
 *
 * <p>So the screen is marked before it is replaced, and the marker is <em>consumed</em> by the mixin
 * that sees it: exactly one cleanup, no queued reopen, and a second removal of the same screen is an
 * ordinary removal again.
 *
 * <h2>Why it lives here, typed as {@code Object}</h2>
 *
 * <p>Two callers with nothing else in common need it: {@code CrimeClientHandlers}, which is ordinary
 * client code and must not name anything under {@code compat/townstead/}, and the Townstead client
 * mixin, which may name neither client screens nor Townstead types in its own signatures. A weak
 * reference to an {@code Object} is the only shape both can hold. Weak because the whole point is that
 * the screen is being thrown away, and a marker that outlived its screen would be a leak with a
 * user-visible tail: the next dialogue would inherit somebody else's close reason.
 */
public final class TownsteadDialogueState {

    /** The screen MCA: Crime is replacing, or a reference to nothing. */
    private static volatile WeakReference<Object> externalClose = new WeakReference<>(null);

    /** When the mark was set, from {@link System#nanoTime()}. */
    private static volatile long markedAt;

    /**
     * How long a mark is honoured. A Crime screen that replaces the dialogue re-marks it at that moment,
     * so this only bounds the early mark the Law button sets before asking the server: a request the
     * server refuses sends nothing back, and an unexpiring mark would turn the player's next ordinary
     * close into a second cleanup.
     */
    public static final long MARK_TTL_NANOS = 5_000_000_000L;

    /**
     * The HUD state each dialogue screen found when it first opened. Townstead hides the HUD on every
     * frame and shows it again on close, whatever it was before; MCA: Crime restores what the player had.
     */
    private static final java.util.Map<Object, Boolean> ORIGINAL_HUD =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Active dialogue screens participating in the current HUD-hiding session, plus the original
     * pre-dialogue HUD baseline shared across nested/replacement dialogue screens (XM-015).
     */
    private static final java.util.Set<Object> ACTIVE_DIALOGUES =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static Boolean sessionBaselineHud;

    private TownsteadDialogueState() {
    }

    /**
     * Records that MCA: Crime is about to replace {@code screen}.
     *
     * <p>Called unconditionally, whatever screen is up and whether or not Townstead is installed: the
     * cheap, always-true version of the question. Nothing reads the marker except a mixin that only
     * exists when Townstead is there, and it only matches when the screen it is merged into is the very
     * object recorded here, so marking a vanilla inventory screen costs one field write and is never
     * looked at again.
     */
    public static void markExternalClose(Object screen) {
        externalClose = new WeakReference<>(screen);
        markedAt = System.nanoTime();
    }

    /**
     * Records the HUD state a dialogue screen found when it first opened. Later calls for the same screen
     * (a resize re-runs {@code init}) are ignored, and nested/replacement dialogue screens inherit the
     * active session's pre-dialogue baseline so {@code hideGui = true} is never captured as baseline (XM-015).
     */
    public static void rememberHud(Object screen, boolean hidden) {
        if (screen == null) {
            return;
        }
        synchronized (ORIGINAL_HUD) {
            ACTIVE_DIALOGUES.add(screen);
            if (!ORIGINAL_HUD.containsKey(screen)) {
                boolean baseline = sessionBaselineHud != null ? sessionBaselineHud : hidden;
                if (sessionBaselineHud == null) {
                    sessionBaselineHud = baseline;
                }
                ORIGINAL_HUD.put(screen, baseline);
            }
        }
    }

    /** The HUD state to restore for a screen, consumed; empty when it was never recorded. */
    public static java.util.Optional<Boolean> takeOriginalHud(Object screen) {
        if (screen == null) {
            return java.util.Optional.empty();
        }
        synchronized (ORIGINAL_HUD) {
            ACTIVE_DIALOGUES.remove(screen);
            Boolean baseline = ORIGINAL_HUD.remove(screen);
            if (ACTIVE_DIALOGUES.isEmpty()) {
                sessionBaselineHud = null;
            }
            return java.util.Optional.ofNullable(baseline);
        }
    }

    /** Clears tracking for a dialogue screen on an ordinary close so session baseline never leaks (XM-015). */
    public static void forgetHud(Object screen) {
        if (screen == null) {
            return;
        }
        synchronized (ORIGINAL_HUD) {
            ACTIVE_DIALOGUES.remove(screen);
            ORIGINAL_HUD.remove(screen);
            if (ACTIVE_DIALOGUES.isEmpty()) {
                sessionBaselineHud = null;
            }
        }
    }

    /** Whether another Townstead dialogue screen is still active beside {@code closingScreen} (XM-015). */
    public static boolean hasOtherActiveDialogue(Object closingScreen) {
        synchronized (ORIGINAL_HUD) {
            for (Object active : ACTIVE_DIALOGUES) {
                if (active != closingScreen) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Whether {@code screen} is the one MCA: Crime is replacing, clearing the mark if so.
     *
     * <p>Consuming rather than peeking, because the cleanup it authorises — camera, HUD, the server-side
     * dialogue token — must happen exactly once. Identity, not equality: two dialogue screens for the
     * same villager are two conversations, and only the one that was actually taken away was closed by
     * this mod.
     */
    public static boolean consumeExternalClose(Object screen) {
        if (screen == null) {
            return false;
        }
        WeakReference<Object> current = externalClose;
        if (current.get() != screen) {
            return false;
        }
        externalClose = new WeakReference<>(null);
        // A lapsed mark is a request the server refused or never answered: this close is the player's own.
        return System.nanoTime() - markedAt <= MARK_TTL_NANOS;
    }

    /** Drops the mark. Called on disconnect, beside the other client caches, and by tests. */
    public static void clear() {
        externalClose = new WeakReference<>(null);
        synchronized (ORIGINAL_HUD) {
            ORIGINAL_HUD.clear();
            ACTIVE_DIALOGUES.clear();
            sessionBaselineHud = null;
        }
    }

    /** Whether anything is marked at all. Diagnostics and tests only. */
    public static boolean marked() {
        return externalClose.get() != null;
    }
}
