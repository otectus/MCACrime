package dev.otectus.mcacrime.api.model;

import net.minecraft.resources.ResourceLocation;

import java.util.Set;
import java.util.UUID;

/**
 * A provider's structured claim that one act belongs to a legitimate fight it is running, such as a
 * settlement capture. A proposed contract (MCA: Crime 0.8.x): no companion negotiates it yet.
 *
 * <p>Nothing here is taken on trust beyond its own terms. MCA: Crime honours a decision only when the act
 * is in its dimension and window, its kind is one the decision names, both the actor and the victim are
 * listed participants, and the victim is not a player. Theft, kidnapping, an unrelated assault and
 * player-versus-player force stay governed by MCA: Crime whatever a provider answers, and Heat, warrants,
 * property obligations and custody that already exist are never touched.
 *
 * @param provider     who decided
 * @param scopeId      the capture or fight this belongs to, stable for its whole lifetime
 * @param dimension    where it applies
 * @param kinds        which kinds of act it covers; a non-damaging act is covered only if listed
 * @param participants every entity taking part on either side
 * @param expiresAt    the last game time it applies at
 * @param reason       one line an operator reads
 */
public record CombatExemptionDecision(ResourceLocation provider, String scopeId, ResourceLocation dimension,
                                      Set<CombatActKind> kinds, Set<UUID> participants, long expiresAt,
                                      String reason) {

    public CombatExemptionDecision {
        scopeId = scopeId == null ? "" : scopeId;
        kinds = kinds == null ? Set.of() : Set.copyOf(kinds);
        participants = participants == null ? Set.of() : Set.copyOf(participants);
        reason = reason == null ? "" : reason;
    }
}
