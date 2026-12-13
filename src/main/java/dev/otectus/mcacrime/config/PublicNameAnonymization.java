package dev.otectus.mcacrime.config;

/**
 * Controls whether publicly disclosed suspect/offender names in news and public registries are
 * redacted for privacy. Default is {@link #NONE} (show identified names normally).
 */
public enum PublicNameAnonymization {
    NONE,
    PLAYERS,
    ALL
}
