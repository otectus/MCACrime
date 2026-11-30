package dev.otectus.mcacrime.compat;

/**
 * Where one {@link TownsteadCapability} is provided from, as {@code /crime debug townstead} prints it.
 *
 * <p>Exactly one source is selected per capability. That rule is what keeps two adapters from both
 * mutating the same thing or both subscribing to the same event: a capability Townstead's versioned
 * API provides is never also read through the legacy facade, and an internal adapter is used only for
 * what the versioned API cannot express.
 */
public enum TownsteadCapabilitySource {

    /** Townstead's supported, versioned surface ({@code api.v1}). The preferred source. */
    V1_API("v1 api"),

    /** The pre-v1 static facade and its snapshots, kept for installations without the v1 API. */
    LEGACY_API("legacy api"),

    /**
     * A Townstead internal class that is public but is not a stable promise. Used only where the
     * versioned API has no equivalent, and listed with its exact tested range in the support matrix.
     */
    INTERNAL("internal adapter"),

    /** One of MCA: Crime's own mixins into a Townstead class. */
    MIXIN("mixin"),

    /** MCA: Crime provides it for itself, with no Townstead surface behind it. */
    CRIME("MCA: Crime"),

    /** Nothing provides it. */
    NONE("none");

    private final String label;

    TownsteadCapabilitySource(String label) {
        this.label = label;
    }

    /** The word an operator reads. */
    public String label() {
        return label;
    }
}
