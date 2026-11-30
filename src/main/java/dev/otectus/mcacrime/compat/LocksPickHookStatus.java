package dev.otectus.mcacrime.compat;

import java.util.concurrent.atomic.AtomicLong;

/**
 * What the optional Locks Reforged pick hook did at load and has seen since (0.8.0 review D4).
 *
 * <p>Written by {@code mixin/locks/LocksPickMixinPlugin} while mixin configs are processed, and by
 * {@code locks/ForeignPickHook} from inside Locks Reforged's own transformed menu. So it is deliberately trivial:
 * a few volatile fields and counters, no logging, no Minecraft or Locks Reforged type, nothing that can throw.
 *
 * <p>Four states, reported by {@code /crime debug}:
 * <ul>
 *   <li><b>not installed</b>: Locks Reforged is absent, the ordinary case. Nothing was attempted.</li>
 *   <li><b>refused</b>: Locks Reforged is present, but its lock-picking menu does not have a layout this
 *       version was verified against. The hook was not installed, picking a Locks Reforged lock is never
 *       charged, and the reason names what was missing.</li>
 *   <li><b>applied</b>: the menu matched a verified layout and was instrumented. Picks are observed at
 *       Locks Reforged's own server-side unlock, never inferred from a screen or a packet.</li>
 *   <li><b>applied and observed</b>: the hook has run in this game.</li>
 * </ul>
 */
public final class LocksPickHookStatus {

    private static volatile String layout = "";
    private static volatile String refusal = "";
    private static final AtomicLong PINS = new AtomicLong();
    private static final AtomicLong COMMITS = new AtomicLong();
    private static final AtomicLong ATTEMPTS = new AtomicLong();
    private static final AtomicLong UNATTRIBUTED = new AtomicLong();
    private static final AtomicLong CHARGED = new AtomicLong();
    private static volatile String lastAnswer = "";

    private LocksPickHookStatus() {
    }

    /** The plugin instrumented the menu under one verified layout. */
    public static void applied(String layoutName) {
        layout = layoutName == null ? "" : layoutName;
        refusal = "";
    }

    /** The plugin found the menu but not a layout it was verified against. */
    public static void refused(String reason) {
        if (layout.isEmpty()) {
            refusal = reason == null ? "" : reason;
        }
    }

    public static void pin() {
        PINS.incrementAndGet();
    }

    public static void commit() {
        COMMITS.incrementAndGet();
    }

    public static void attempt() {
        ATTEMPTS.incrementAndGet();
    }

    /** One judged act and the answer it received. */
    public static void judged(String answer, boolean charged, boolean unattributed) {
        lastAnswer = answer == null ? "" : answer;
        if (charged) {
            CHARGED.incrementAndGet();
        }
        if (unattributed) {
            UNATTRIBUTED.incrementAndGet();
        }
    }

    public static boolean applied() {
        return !layout.isEmpty();
    }

    public static String layout() {
        return layout;
    }

    public static String refusal() {
        return refusal;
    }

    /** One line for {@code /crime debug}. */
    public static String describe(boolean installed) {
        if (!installed) {
            return "pick hook: not installed (Locks Reforged absent)";
        }
        if (layout.isEmpty()) {
            return "pick hook: unavailable - " + (refusal.isEmpty()
                    ? "the lock-picking menu was never offered for instrumentation" : refusal)
                    + "; Locks Reforged picks are not observed and never charged";
        }
        return "pick hook: applied (" + layout + ") pins=" + PINS.get() + " opened=" + COMMITS.get()
                + " abandoned=" + ATTEMPTS.get() + " charged=" + CHARGED.get() + " unattributed="
                + UNATTRIBUTED.get() + (lastAnswer.isEmpty() ? "" : " last=" + lastAnswer);
    }

    /** Tests only: a running game never clears this, mixins apply once per JVM. */
    public static void resetForTests() {
        layout = "";
        refusal = "";
        lastAnswer = "";
        PINS.set(0);
        COMMITS.set(0);
        ATTEMPTS.set(0);
        UNATTRIBUTED.set(0);
        CHARGED.set(0);
    }
}
