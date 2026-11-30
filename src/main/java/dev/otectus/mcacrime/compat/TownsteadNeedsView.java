package dev.otectus.mcacrime.compat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * One villager's Townstead needs, as plain numbers MCA: Crime owns.
 *
 * <h2>Why {@code tracked} is the first field</h2>
 *
 * <p>Every number here is zero when Townstead is absent, when {@code READ_NEEDS} did not bind, or
 * when the villager's life stage has needs switched off (Townstead pins hunger and thirst for a
 * stage whose {@code needs} flag is false — an egg, for instance). Zero hunger also happens to be
 * <em>starving</em>. So a caller comparing {@code hunger() <= EMERGENCY} would treat a village with
 * no Townstead at all as a village on the edge of death, and would do it silently.
 *
 * <p>{@code tracked} is the fix, and the reason the interpretation lives here rather than at the call
 * sites: {@link #starving()}, {@link #parched()} and {@link #exhausted()} all answer {@code false}
 * unless the reading is real. Nothing outside this record should compare a raw need against a
 * threshold.
 *
 * <h2>Two shapes of reading</h2>
 *
 * <p>Townstead's v1 API (0.8.0+) hands every need over with its own scale, neutral point, band, crisis
 * flag and an {@code enabled} flag — {@link #levels()}. When those are present they are the only thing
 * any judgement here reads: a disabled need is not applicable and decides nothing, Townstead's own
 * crisis band decides "critical", and energy is read as energy (higher is better). The legacy facade
 * carries none of that, so a reading without {@code levels} keeps the fixed 0.7.x ranges and
 * thresholds below, exactly as before.
 *
 * <p>{@code gated} is <b>not</b> "needs disabled" — it is Townstead's fatigue recovery gate: once a
 * villager collapses they stay gated until fatigue falls back under the recovery threshold, so they
 * cannot be shaken awake and put straight back to work. The v1 needs record does not carry it, so it is
 * read through the legacy facade as its own capability, and {@code gatedKnown} says whether it was.
 *
 * @param tracked whether these values are a real reading rather than the absent-Townstead default
 * @param hunger 0..{@link #HUNGER_MAX} on the legacy path; Townstead's own scale with levels
 * @param thirst 0..{@link #THIRST_MAX} on the legacy path; Townstead's own scale with levels
 * @param fatigue 0..{@link #FATIGUE_MAX}, higher is more tired; derived once from energy on the v1 path
 * @param collapsed whether Townstead has floored this villager
 * @param gated whether the fatigue recovery gate is still holding after a collapse
 * @param levels every need Townstead published with its own scale; empty on the legacy path
 * @param thirstSimulated whether a thirst system is simulating thirst at all (v1); true on legacy
 * @param bodyTemperatureTenths body temperature in tenths of a degree, {@link Integer#MIN_VALUE} if none
 * @param ambientTemperatureTenths ambient temperature in tenths of a degree, 0 when unknown
 * @param gatedKnown whether {@code gated} was actually read
 */
public record TownsteadNeedsView(
        boolean tracked,
        int hunger,
        float saturation,
        float hungerExhaustion,
        int thirst,
        int quenched,
        float thirstExhaustion,
        int fatigue,
        boolean collapsed,
        boolean gated,
        Map<String, TownsteadNeedReading> levels,
        boolean thirstSimulated,
        int bodyTemperatureTenths,
        int ambientTemperatureTenths,
        boolean gatedKnown) {

    /** Townstead's own legacy ranges ({@code HungerData}, {@code ThirstData}, {@code FatigueData}). */
    public static final int HUNGER_MAX = 100;
    public static final int THIRST_MAX = 20;
    public static final int QUENCHED_MAX = 20;
    public static final int FATIGUE_MAX = 20;

    /** Townstead's own legacy thresholds, verified against the probe jar by {@code TownsteadBindingProbeTest}. */
    public static final int HUNGER_EMERGENCY = 25;
    public static final int THIRST_EMERGENCY = 4;
    public static final int FATIGUE_EXHAUSTED = 16;
    public static final int COLLAPSE_THRESHOLD = 20;

    /** No body temperature at all, as Townstead marks it. */
    public static final int NO_TEMPERATURE = Integer.MIN_VALUE;

    private static final TownsteadNeedsView UNTRACKED = new TownsteadNeedsView(false, 0, 0f, 0f, 0, 0, 0f, 0,
            false, false, Map.of(), true, NO_TEMPERATURE, 0, false);

    public TownsteadNeedsView {
        levels = levels == null ? Map.of() : Map.copyOf(levels);
    }

    /** The legacy shape: fixed ranges, no levels, the recovery gate read alongside. */
    public TownsteadNeedsView(boolean tracked, int hunger, float saturation, float hungerExhaustion, int thirst,
                              int quenched, float thirstExhaustion, int fatigue, boolean collapsed,
                              boolean gated) {
        this(tracked, hunger, saturation, hungerExhaustion, thirst, quenched, thirstExhaustion, fatigue,
                collapsed, gated, Map.of(), true, NO_TEMPERATURE, 0, tracked);
    }

    /**
     * The only correct value for "no reading": every number zero, and every derived judgement false.
     * Used when Townstead is absent, when the capability is unbound, and when the life stage has no
     * needs at all.
     */
    public static TownsteadNeedsView untracked() {
        return UNTRACKED;
    }

    /** Whether this reading carries Townstead's per-need scales (the v1 shape). */
    public boolean scaled() {
        return tracked && !levels.isEmpty();
    }

    /** One need's scaled reading, when the v1 shape carried it. */
    public Optional<TownsteadNeedReading> level(String needId) {
        return Optional.ofNullable(levels.get(needId));
    }

    /** The same reading with the recovery gate filled in from a separate source. */
    public TownsteadNeedsView withRecoveryGate(boolean gated, boolean known) {
        return new TownsteadNeedsView(tracked, hunger, saturation, hungerExhaustion, thirst, quenched,
                thirstExhaustion, fatigue, collapsed, gated, levels, thirstSimulated, bodyTemperatureTenths,
                ambientTemperatureTenths, known);
    }

    // --- applicability ------------------------------------------------------------------------------

    /** Whether hunger is simulated for this villager. Legacy readings always count it. */
    public boolean hungerApplicable() {
        return applicable(TownsteadNeedReading.HUNGER, true);
    }

    /** Whether thirst is simulated for this villager: switched on and backed by a thirst system. */
    public boolean thirstApplicable() {
        return applicable(TownsteadNeedReading.THIRST, thirstSimulated);
    }

    /** Whether energy (fatigue) is simulated for this villager. */
    public boolean energyApplicable() {
        return applicable(TownsteadNeedReading.ENERGY, true);
    }

    /** Whether body temperature is simulated. Only a v1 reading can say yes. */
    public boolean thermalApplicable() {
        return scaled() && level(TownsteadNeedReading.TEMPERATURE).map(TownsteadNeedReading::applicable)
                .orElse(false);
    }

    private boolean applicable(String needId, boolean legacyDefault) {
        if (!tracked) {
            return false;
        }
        if (!scaled()) {
            return legacyDefault;
        }
        TownsteadNeedReading reading = levels.get(needId);
        return reading != null && reading.applicable();
    }

    // --- judgements ------------------------------------------------------------------------------------

    /** Townstead's own emergency hunger state, and only when the reading is real and hunger is on. */
    public boolean starving() {
        if (scaled()) {
            return level(TownsteadNeedReading.HUNGER).map(TownsteadNeedReading::critical).orElse(false);
        }
        return tracked && hunger <= HUNGER_EMERGENCY;
    }

    /** Townstead's own emergency thirst state, and only when the reading is real and thirst is on. */
    public boolean parched() {
        if (scaled()) {
            return level(TownsteadNeedReading.THIRST).map(TownsteadNeedReading::critical).orElse(false);
        }
        return tracked && thirstSimulated && thirst <= THIRST_EMERGENCY;
    }

    /** Townstead's exhausted state, and only when the reading is real and energy is on. */
    public boolean exhausted() {
        if (scaled()) {
            return level(TownsteadNeedReading.ENERGY).map(TownsteadNeedReading::critical).orElse(false);
        }
        return tracked && fatigue >= FATIGUE_EXHAUSTED;
    }

    /**
     * Whether Townstead reports a thermal emergency. Never true without a v1 reading and a running
     * temperature system; Townstead's own {@code inCrisis()} does not filter disabled needs, so this
     * reads the one need and its enabled flag rather than that aggregate.
     */
    public boolean thermalCrisis() {
        return thermalApplicable()
                && level(TownsteadNeedReading.TEMPERATURE).map(TownsteadNeedReading::critical).orElse(false);
    }

    /** A thermal emergency on the cold side: the prisoner needs warmth, not food. */
    public boolean dangerouslyCold() {
        return thermalCrisis()
                && level(TownsteadNeedReading.TEMPERATURE).map(TownsteadNeedReading::coldSide).orElse(false);
    }

    /** A thermal emergency on the hot side: the prisoner needs to cool down, not food. */
    public boolean dangerouslyHot() {
        return thermalCrisis()
                && level(TownsteadNeedReading.TEMPERATURE).map(TownsteadNeedReading::hotSide).orElse(false);
    }

    /** Townstead's word for the thermal band, or empty when temperature is not simulated. */
    public String thermalBand() {
        return thermalApplicable()
                ? level(TownsteadNeedReading.TEMPERATURE).map(TownsteadNeedReading::band).orElse("") : "";
    }

    /**
     * Whether Townstead currently has this villager off their feet. True only for a real reading —
     * an unbound capability must never freeze a villager MCA: Crime is escorting.
     */
    public boolean incapacitated() {
        return tracked && collapsed;
    }

    /** Whether the fatigue recovery gate is known to be holding, so rest must not be interrupted yet. */
    public boolean restRequired() {
        return tracked && gatedKnown && gated;
    }

    /** Builds the per-need map for a v1 reading, in Townstead's own order. */
    public static Map<String, TownsteadNeedReading> levelsOf(Iterable<TownsteadNeedReading> readings) {
        Map<String, TownsteadNeedReading> out = new LinkedHashMap<>();
        for (TownsteadNeedReading reading : readings) {
            if (reading != null && !reading.id().isEmpty()) {
                out.put(reading.id(), reading);
            }
        }
        return out;
    }

    /** A short operator line; says "not tracked" rather than printing misleading zeroes. */
    public String describe() {
        if (!tracked) {
            return "needs: not tracked";
        }
        if (scaled()) {
            StringBuilder out = new StringBuilder("needs:");
            for (TownsteadNeedReading reading : levels.values()) {
                out.append(' ').append(reading.describe()).append(';');
            }
            if (collapsed) {
                out.append(" collapsed;");
            }
            out.append(gatedKnown ? (gated ? " recovery-gated" : " not gated") : " recovery gate unknown");
            return out.toString();
        }
        return "needs: hunger " + hunger + "/" + HUNGER_MAX
                + ", thirst " + thirst + "/" + THIRST_MAX
                + ", fatigue " + fatigue + "/" + FATIGUE_MAX
                + (collapsed ? ", collapsed" : "")
                + (gated ? ", recovery-gated" : "");
    }
}
