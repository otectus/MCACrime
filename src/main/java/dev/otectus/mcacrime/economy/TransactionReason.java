package dev.otectus.mcacrime.economy;

/**
 * Why currency moved (0.5.1). Every {@link Currency} debit and credit names one.
 *
 * <p>An economy mod implementing {@code Currency} needs this: a bank has to be able to write "fine"
 * in a ledger line rather than "MCA: Crime removed 40 of something". It also makes the emerald
 * default's logging useful without any of the callers having to pass a string.
 */
public enum TransactionReason {
    FINE,
    BAIL,
    RANSOM,
    MUG,
    THEFT,
    FENCE_TRADE,
    BOUNTY,
    RECOVERY,
    RESTITUTION,
    COMMAND,
    /** A guard task's reward (0.8.0 review G4). */
    GUARD_REWARD,
    /** A ransom paid out of a village's own treasury for a kidnapped villager (0.8.0 review F4). */
    VILLAGE_RANSOM,
    OTHER
}
