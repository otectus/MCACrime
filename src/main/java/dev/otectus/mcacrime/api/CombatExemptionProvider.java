package dev.otectus.mcacrime.api;

import dev.otectus.mcacrime.api.model.CombatActView;
import dev.otectus.mcacrime.api.model.CombatExemptionDecision;

import java.util.Optional;

/**
 * A companion's answer to "does this act belong to a legitimate fight you are running".
 *
 * <p>The proposed replacement for intercepting MCA: Crime's offender resolution: a provider submits a
 * structured decision for one act, and MCA: Crime decides whether that decision covers it (see
 * {@link CombatExemptionDecision}). Called on the server thread, inside damage handling, so it must be
 * cheap and must not throw; a provider that throws is skipped for that act.
 */
@FunctionalInterface
public interface CombatExemptionProvider {

    /** A decision for this act, or empty when this provider has nothing to say about it. */
    Optional<CombatExemptionDecision> decide(CombatActView act);
}
