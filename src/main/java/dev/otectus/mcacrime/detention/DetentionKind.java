package dev.otectus.mcacrime.detention;

import java.util.Locale;

/** Which device is holding a subject. */
public enum DetentionKind {

    /** Fixed occupancy and pose; separate from any head-slot gear the subject is wearing. */
    PILLORY,
    /** Occupied while an execution is authorised; the device never takes a life on its own. */
    GUILLOTINE,
    /** A prison bunk: occupancy and a respawn point that must not overwrite a newer one. */
    BUNK,
    /**
     * A gallows (0.8.0 review H2): one occupant on the trap, executed only by a deliberate, authorised (or,
     * where the server allows it, explicitly unlawful) activation. Appended so stored names of the others
     * are unchanged.
     */
    GALLOWS;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Unknown names fall back to {@link #PILLORY}: the least dangerous device to be wrong about. */
    public static DetentionKind parse(String raw) {
        if (raw == null) {
            return PILLORY;
        }
        String name = raw.trim().toUpperCase(Locale.ROOT);
        for (DetentionKind kind : values()) {
            if (kind.name().equals(name)) {
                return kind;
            }
        }
        return PILLORY;
    }
}
