package dev.otectus.mcacrime.api.model;

import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * One act MCA: Crime is about to charge, as a combat-exemption provider sees it. Read-only, and naming
 * only what the decision needs: who, against whom, where, when and what kind of act.
 *
 * @param victimIsPlayer whether the victim is a player; player victims are never exempted by a provider
 */
public record CombatActView(UUID actorId, UUID victimId, ResourceLocation dimension, int x, int y, int z,
                            long gameTime, CombatActKind kind, boolean victimIsPlayer) {
}
