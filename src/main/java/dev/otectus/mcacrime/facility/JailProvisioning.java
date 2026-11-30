package dev.otectus.mcacrime.facility;

import net.minecraft.server.MinecraftServer;

/**
 * Where an arrest takes a prisoner (0.8.0 review E2): the per-world jail provisioning policy.
 *
 * <ul>
 *   <li>{@link #LEGACY_TEMPORARY}: the pre-review behaviour. An assigned facility, an anchor or the configured
 *       fallback, and otherwise a temporary holding cell when {@code buildHoldingCell} allows one.</li>
 *   <li>{@link #PREFER_PERMANENT}: a free cell in the jurisdiction's permanent jail first; a temporary holding cell
 *       only when {@code emergencyTemporaryFallback} and {@code buildHoldingCell} both allow it.</li>
 *   <li>{@link #PERMANENT_ONLY}: never an arrest-time cage. With no usable cell the arrest is refused with the
 *       existing recoverable "no destination" outcome, and no gear is spent.</li>
 * </ul>
 *
 * <p>The policy is world state, not config: a world created by this build starts at {@link #PREFER_PERMANENT}
 * and a world migrated from an older schema keeps {@link #LEGACY_TEMPORARY} until its owner changes it, which a
 * COMMON default could not distinguish.
 */
public enum JailProvisioning {
    LEGACY_TEMPORARY,
    PREFER_PERMANENT,
    PERMANENT_ONLY;

    /** The policy in force on {@code server}. */
    public static JailProvisioning effective(MinecraftServer server) {
        return PermanentJails.policy(server);
    }

    /** Parses a stored or typed name; unknown names are the legacy behaviour. */
    public static JailProvisioning parse(String raw) {
        if (raw != null) {
            for (JailProvisioning value : values()) {
                if (value.name().equalsIgnoreCase(raw.trim())) {
                    return value;
                }
            }
        }
        return LEGACY_TEMPORARY;
    }
}
