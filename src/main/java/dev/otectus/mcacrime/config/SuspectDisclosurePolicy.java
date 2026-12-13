package dev.otectus.mcacrime.config;

/**
 * Controls when publicly identified suspect names may appear in public village news letters.
 * Never permits naming an unidentified, lead-only, or internal-only suspect.
 */
public enum SuspectDisclosurePolicy {
    PUBLICLY_IDENTIFIED,
    WARRANT_ONLY,
    SENTENCED_ONLY
}
