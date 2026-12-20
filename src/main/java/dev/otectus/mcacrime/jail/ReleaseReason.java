package dev.otectus.mcacrime.jail;

/** Why a jail sentence ended (spec §7). Carried by {@code PlayerReleasedFromJailEvent} and used to pick feedback. */
public enum ReleaseReason {
    /** The online-tick sentence reached zero. */
    SENTENCE_SERVED,
    /** The real-online-time captivity cap (§7.2) forced release. */
    CAPTIVITY_CAP,
    /** An operator ran {@code /crime release} (or an admin API). */
    ADMIN,
    /** A pardon resolved the record (Phase 5 hook). */
    PARDON,
    /** The remainder of the sentence was bought out under {@code enableBail}. */
    BAILED,
    /** The jail anchor/dimension became unusable and no fallback existed — released to avoid a softlock. */
    INVALID_JAIL,
    /**
     * A capital sentence was carried out at a device (0.7.5 §3.19).
     *
     * <p>The only release reason that is not a release: the prisoner is dead, the custody ends under
     * {@code CustodyReleaseReason.CAPTIVE_DIED} beside it, and the sentence closes once through
     * {@code ledger/CapitalDeathOutcome}. Nothing reaches this reason without a confirmed death.
     */
    EXECUTED,
    /**
     * The temporary cell this sentence was being served in is gone and no new destination could be found
     * (0.8.0 review R07). An administrative release, not an escape: nothing is served and nothing is
     * forgiven, so the cases leave the sentence with their Heat and a later valid arrest assesses them again.
     */
    CELL_RECLAIMED,
    /**
     * Let out on a returnable deposit until a hearing (1.0.1). Nothing is served and nothing is forgiven: the
     * charges leave the sentence with their Heat, and {@code facility/PrisonBail} keeps the time still to serve.
     */
    BAIL_HEARING
}
