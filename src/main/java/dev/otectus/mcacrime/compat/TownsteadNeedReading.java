package dev.otectus.mcacrime.compat;

import java.util.Locale;

/**
 * One Townstead need with its own scale, as MCA: Crime holds it.
 *
 * <p>The copy of Townstead's v1 {@code NeedLevel}, field for field, so a v1 record never leaves the
 * adapter. Every need carries its own floor, ceiling and neutral point here; nothing outside this
 * record compares a raw value against a constant range.
 *
 * <h2>Direction</h2>
 *
 * <p>Higher is better for hunger, thirst and energy. <b>Energy is published as energy</b> — Townstead
 * stores its inverse as fatigue internally and converts at its own boundary — so it is never inverted
 * again here. Temperature is the exception and has no "better" end at all: both a reading far below
 * neutral and one far above it can be dangerous, so {@link #fraction()} is meaningless as wellbeing
 * for it, and the thermal judgements use {@link #crisis()}, {@link #band()} and the side of neutral.
 *
 * @param id      Townstead's need id, e.g. {@code townstead:hunger}
 * @param value   the current reading
 * @param min     the scale floor
 * @param max     the scale ceiling
 * @param neutral the reading Townstead considers fine
 * @param band    Townstead's own word for where the reading sits, lowercased
 * @param crisis  whether that band is the one Townstead treats as an emergency
 * @param enabled false when the need is switched off or not simulated for this villager
 */
public record TownsteadNeedReading(String id, int value, int min, int max, int neutral, String band,
                                   boolean crisis, boolean enabled) {

    public static final String HUNGER = "townstead:hunger";
    public static final String THIRST = "townstead:thirst";
    public static final String ENERGY = "townstead:energy";
    public static final String TEMPERATURE = "townstead:temperature";

    public TownsteadNeedReading {
        id = id == null ? "" : id;
        band = band == null ? "" : band.toLowerCase(Locale.ROOT);
    }

    /**
     * Whether this reading may inform anything at all.
     *
     * <p>A disabled need, or one whose scale is degenerate, contributes to nothing: not to aggregate
     * wellbeing, not to a crisis, not to custody. That is the rule that keeps a world with thirst
     * switched off from reading as a world of parched prisoners.
     */
    public boolean applicable() {
        return enabled && max > min;
    }

    /** The reading as a fraction of its scale, 0 at the floor and 1 at the ceiling; 1 when not applicable. */
    public double fraction() {
        if (!applicable()) {
            return 1D;
        }
        return Math.max(0D, Math.min(1D, (value - min) / (double) (max - min)));
    }

    /** Whether Townstead itself calls this reading an emergency, and only when it is applicable. */
    public boolean critical() {
        return applicable() && crisis;
    }

    /** Whether the reading sits below the fraction {@code threshold} of its scale (not for temperature). */
    public boolean below(double threshold) {
        return applicable() && fraction() <= threshold;
    }

    /** Temperature only: whether the reading is on the cold side of neutral. */
    public boolean coldSide() {
        return applicable() && value < neutral;
    }

    /** Temperature only: whether the reading is on the hot side of neutral. */
    public boolean hotSide() {
        return applicable() && value > neutral;
    }

    public String describe() {
        String shortId = id.startsWith("townstead:") ? id.substring("townstead:".length()) : id;
        if (!enabled) {
            return shortId + " off";
        }
        return shortId + " " + value + " [" + min + ".." + max + ", fine at " + neutral + "]"
                + (band.isEmpty() ? "" : " " + band) + (crisis ? " CRISIS" : "");
    }
}
