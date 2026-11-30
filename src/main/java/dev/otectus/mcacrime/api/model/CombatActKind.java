package dev.otectus.mcacrime.api.model;

/**
 * What kind of act a combat-exemption decision is being asked about.
 *
 * <p>Separate kinds because they are separate permissions: a provider that exempts capture combat has to
 * say so for damage, for a killing blow, and for a non-damaging attack (a thrown sand bottle) each, and
 * MCA: Crime never infers one from another.
 */
public enum CombatActKind {
    /** A damaging blow that does not kill. */
    DAMAGE,
    /** The blow that kills. */
    LETHAL,
    /** A hostile act that deals no damage, such as blinding with sand. */
    NON_DAMAGE
}
