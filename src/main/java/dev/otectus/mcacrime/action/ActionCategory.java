package dev.otectus.mcacrime.action;

import java.util.List;

/**
 * How the action screen groups one action (spec §8.4). The category is presentation only — it never
 * affects validation, and the server re-evaluates availability on click regardless of which group a
 * row was drawn in.
 */
public enum ActionCategory {
    /** Threaten, pickpocket, mug, extort, intimidate. */
    COERCE("coerce"),
    /** Restrain, search a captive, move/secure/release a captive. */
    RESTRAIN("restrain"),
    /** Apologize, offer restitution, rescue, pay bail, surrender, settle a case. */
    RESOLVE("resolve"),
    /** Ask a relative to act as a lookout, to make a distraction, or to help you get away. */
    CONSPIRE("conspire"),
    /** Relationship-, profession-, case- or pack-defined actions. */
    SPECIAL("special"),
    /** Reporting crimes or observations to authorities. */
    REPORT("report"),
    /** Inspecting cases, gathering witness accounts, investigative actions. */
    INVESTIGATE("investigate"),
    /** Enlisting, handing over suspects/evidence, and issuing decrees. */
    ENFORCE("enforce");

    private static final List<ActionCategory> DISPLAY_ORDER = List.of(
            COERCE, RESTRAIN, REPORT, INVESTIGATE, ENFORCE, RESOLVE, CONSPIRE, SPECIAL);

    private final String lower;

    ActionCategory(String lower) {
        this.lower = lower;
    }

    /** Stable lowercase id used to build the {@code gui.mcacrime.category.*} translation key. */
    public String lower() {
        return lower;
    }

    public String labelKey() {
        return "gui.mcacrime.category." + lower;
    }

    /** Preferred visual order for presenting categories in the crime menu. */
    public static List<ActionCategory> displayOrder() {
        return DISPLAY_ORDER;
    }
}
