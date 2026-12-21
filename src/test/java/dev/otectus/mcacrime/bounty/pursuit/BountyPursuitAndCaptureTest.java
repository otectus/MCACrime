package dev.otectus.mcacrime.bounty.pursuit;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.crime.type.BuiltinCrimeTypes;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.crime.type.CrimeType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BountyPursuitAndCaptureTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    @Test
    void captureBoundariesMatchIdenticallyAcrossForgeAndNeoForgeAbsorptionStages() {
        // 1. Hit leaving player just ABOVE 25% threshold (20 max -> 5.0 threshold; 12.0 - 6.9 = 5.1) -> no capture
        BountyCaptureRules.CaptureDecision aboveForge = BountyCaptureRules.evaluateHit(
                12.0F, 20.0F, 0.0F, 6.9F, true, 0.25D,
                false, true, true, true, true, true, false, false);
        assertFalse(aboveForge.capture());
        assertEquals(6.9F, aboveForge.adjustedDamage(), 1.0E-4F);

        BountyCaptureRules.CaptureDecision aboveNeo = BountyCaptureRules.evaluateHit(
                12.0F, 20.0F, 0.0F, 6.9F, false, 0.25D,
                false, true, true, true, true, true, false, false);
        assertFalse(aboveNeo.capture());
        assertEquals(6.9F, aboveNeo.adjustedDamage(), 1.0E-4F);

        // 2. Hit landing EXACTLY at 25% threshold (12.0 - 7.0 = 5.0) -> capture, damage kept at 7.0
        BountyCaptureRules.CaptureDecision exact = BountyCaptureRules.evaluateHit(
                12.0F, 20.0F, 0.0F, 7.0F, true, 0.25D,
                false, true, true, true, true, true, false, false);
        assertTrue(exact.capture());
        assertEquals(7.0F, exact.adjustedDamage(), 1.0E-4F);

        // 3. Massive lethal overshoot blow (35.0 damage from 12.0 HP) -> clamped to 7.0 so player survives at 5.0 HP!
        BountyCaptureRules.CaptureDecision lethalForge = BountyCaptureRules.evaluateHit(
                12.0F, 20.0F, 0.0F, 35.0F, true, 0.25D,
                false, true, true, true, true, true, false, false);
        assertTrue(lethalForge.capture());
        assertEquals(7.0F, lethalForge.adjustedDamage(), 1.0E-4F);
        assertEquals(5.0F, 12.0F - lethalForge.adjustedDamage(), 1.0E-4F);

        // 4. Golden Apple absorption shield (10.0 HP + 8.0 absorption):
        //    - 6.0 pre-absorption hit leaves 10.0 HP (> 5.0): no capture on either loader!
        BountyCaptureRules.CaptureDecision absorbedSafeNeo = BountyCaptureRules.evaluateHit(
                10.0F, 20.0F, 8.0F, 6.0F, false, 0.25D,
                false, true, true, true, true, true, false, false);
        assertFalse(absorbedSafeNeo.capture());

        //    - 16.0 pre-absorption hit consumes 8.0 absorption + 8.0 real health (would drop 10 -> 2 <= 5):
        //      Forge sees post-absorption amount = 8.0 (clamped to 5.0);
        //      NeoForge sees pre-absorption amount = 16.0 (clamped to 8.0 absorbed + 5.0 health = 13.0).
        //      BOTH leave the player alive at exactly 5.0 HP with 0 absorption!
        BountyCaptureRules.CaptureDecision absorbedCapForge = BountyCaptureRules.evaluateHit(
                10.0F, 20.0F, 0.0F, 8.0F, true, 0.25D,
                false, true, true, true, true, true, false, false);
        BountyCaptureRules.CaptureDecision absorbedCapNeo = BountyCaptureRules.evaluateHit(
                10.0F, 20.0F, 8.0F, 16.0F, false, 0.25D,
                false, true, true, true, true, true, false, false);
        assertTrue(absorbedCapForge.capture());
        assertTrue(absorbedCapNeo.capture());
        assertEquals(5.0F, 10.0F - absorbedCapForge.adjustedDamage(), 1.0E-4F);
        assertEquals(5.0F, 10.0F - (absorbedCapNeo.adjustedDamage() - 8.0F), 1.0E-4F);

        // 5. Target already below threshold (3.0 HP) hit for 18.0 -> captured at 3.0 HP (clamped to 0.0, no healing/death)
        BountyCaptureRules.CaptureDecision alreadyLow = BountyCaptureRules.evaluateHit(
                3.0F, 20.0F, 0.0F, 18.0F, true, 0.25D,
                false, true, true, true, true, true, false, false);
        assertTrue(alreadyLow.capture());
        assertEquals(0.0F, alreadyLow.adjustedDamage(), 1.0E-4F);

        // 6. Canceled damage, simultaneous second hit (encounterInPursuit=false), closed warrant, exempt mode, existing hold
        assertFalse(BountyCaptureRules.evaluateHit(4.0F, 20.0F, 0.0F, 10.0F, true, 0.25D,
                true, true, true, true, true, true, false, false).capture());
        assertFalse(BountyCaptureRules.evaluateHit(4.0F, 20.0F, 0.0F, 10.0F, true, 0.25D,
                false, true, true, true, false, true, false, false).capture());
        assertFalse(BountyCaptureRules.evaluateHit(4.0F, 20.0F, 0.0F, 10.0F, true, 0.25D,
                false, true, false, true, true, true, false, false).capture());
        assertFalse(BountyCaptureRules.evaluateHit(4.0F, 20.0F, 0.0F, 10.0F, true, 0.25D,
                false, true, true, true, true, true, true, false).capture());
        assertFalse(BountyCaptureRules.evaluateHit(4.0F, 20.0F, 0.0F, 10.0F, true, 0.25D,
                false, true, true, true, true, true, false, true).capture());
    }

    @Test
    void escortEnforcesSixThousandOnlineTicksMinimumAndPersistsAcrossReload() {
        CrimeCommunityKey community = new CrimeCommunityKey(OVERWORLD, 3);
        UUID encId = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID warrant = UUID.randomUUID();
        UUID g1 = UUID.randomUUID();
        UUID g2 = UUID.randomUUID();

        BountyEncounter pursuit = new BountyEncounter(
                encId, target, warrant, 2L, community, "Oakvale", new BlockPos(100, 64, -40),
                BountyEncounter.State.PURSUIT, List.of(g1, g2), g1, false,
                1000L, 1000L, new BlockPos(80, 64, -20), 0, 0, 0, 76, 0, false);

        // Passing < 6000 to beginEscort still clamps to >= 6000 online ticks (5 minutes at 20 TPS)
        BountyEncounter escort = pursuit.beginEscort(g1, 500, 76, 1200L);
        assertEquals(BountyEncounter.State.ESCORT, escort.state());
        assertEquals(6_000, escort.remainingEscortTicks());
        assertEquals(6_000, escort.totalEscortTicks());

        // 5,999 active ticks elapsed -> 1 tick remaining, still in ESCORT; 6,000th tick -> 0 -> DELIVERY!
        BountyEncounter at5999 = escort.tickEscort(escort.remainingEscortTicks() - 5_999, 0, false);
        assertEquals(1, at5999.remainingEscortTicks());
        assertTrue(at5999.isEscort());
        BountyEncounter at6000 = at5999.tickEscort(at5999.remainingEscortTicks() - 1, 0, false).enterDelivery();
        assertEquals(0, at6000.remainingEscortTicks());
        assertEquals(BountyEncounter.State.DELIVERY, at6000.state());

        // Longer configured windows (e.g. 9,000 ticks) are preserved
        BountyEncounter longer = pursuit.beginEscort(g1, 9_000, 90, 1200L);
        assertEquals(9_000, longer.remainingEscortTicks());

        // Single holder transfer tracking + store save/load round-trip + cooldowns
        BountyEncounter afterG1Death = longer.withoutGuard(g1).withTransferredLead(g2).withStruggleProgress(28, 90);
        assertTrue(afterG1Death.holderTransferred());
        assertEquals(List.of(g2), afterG1Death.guardIds());
        assertEquals(g2, afterG1Death.leadGuardId());

        BountyPursuitStore store = new BountyPursuitStore(() -> true, () -> {});
        assertTrue(store.put(afterG1Death));
        UUID cooldownPlayer = UUID.randomUUID();
        store.stampCooldown(cooldownPlayer, 8_000L, 2_000L);
        assertTrue(store.onCooldown(cooldownPlayer, 7_999L));
        assertFalse(store.onCooldown(cooldownPlayer, 8_000L));

        CompoundTag saved = new CompoundTag();
        store.save(saved);

        List<String> quarantined = new ArrayList<>();
        BountyPursuitStore reloaded = new BountyPursuitStore(() -> true, () -> {});
        reloaded.load(saved, (kind, row) -> quarantined.add(kind));
        assertTrue(quarantined.isEmpty());
        BountyEncounter loaded = reloaded.activeForTarget(target);
        assertNotNull(loaded);
        assertEquals(9_000, loaded.remainingEscortTicks());
        assertEquals(28, loaded.struggleProgress());
        assertTrue(loaded.holderTransferred());
        assertEquals(loaded, reloaded.activeForGuard(g2));
        assertNull(reloaded.activeForGuard(g1));
        assertTrue(reloaded.onCooldown(cooldownPlayer, 5_000L));
    }

    @Test
    void rescueStageRecognitionPreventsLateMaskingFromErasingEvidence() {
        // 1. Masked across every stage -> remains concealed
        BountyCaptureRules.RescueVisibilityStage maskedAll = BountyCaptureRules.RescueVisibilityStage
                .initial(100L, true, true)
                .sample(110L, true, true)
                .sample(120L, true, true);
        assertTrue(maskedAll.effectivelyConcealed());
        assertFalse(maskedAll.everSeenUnmasked());

        // 2. Seen unmasked at start, then puts on a mask mid-rescue -> CANNOT erase recognition!
        BountyCaptureRules.RescueVisibilityStage lateMask = BountyCaptureRules.RescueVisibilityStage
                .initial(100L, false, true)
                .sample(110L, true, true)
                .sample(120L, true, true);
        assertTrue(lateMask.everSeenUnmasked());
        assertFalse(lateMask.effectivelyConcealed());

        // 3. Unmasked while NO witness can see (t=100), dons mask BEFORE witness arrives (t=110) -> concealed!
        BountyCaptureRules.RescueVisibilityStage maskedBeforeWitness = BountyCaptureRules.RescueVisibilityStage
                .initial(100L, false, false)
                .sample(110L, true, true)
                .sample(120L, true, true);
        assertFalse(maskedBeforeWitness.everSeenUnmasked());
        assertTrue(maskedBeforeWitness.effectivelyConcealed());
    }

    @Test
    void killBountyGuardCrimeAppliesHeatAndAdverseKarmaWithoutDefaultCapitalWhitelist() {
        assertNotEquals(CrimeIds.KILL_GUARD, CrimeIds.KILL_BOUNTY_GUARD);
        CrimeType type = BuiltinCrimeTypes.get(CrimeIds.KILL_BOUNTY_GUARD).orElseThrow();
        assertTrue(type.karmaDelta() < 0L, "Killing a bounty guard must worsen Karma");
        assertTrue(type.heatDelta() > 0L, "Killing a bounty guard must increase Heat");
        assertEquals("guard", type.victimTag());
    }

    @Test
    void spawningReentrancyAndNullEntityPredicatesFailSafe() {
        assertFalse(BountyGuardSpawner.isSpawningNow(null));
        assertFalse(BountyGuardSpawner.isBountyGuard(null));
        assertFalse(BountyGuardSpawner.isLegacyBountyRaider(null));
        assertEquals(24_000, BountyGuardSpawner.TEMPORARY_DESPAWN_DELAY);
        assertNull(dev.otectus.mcacrime.compat.mca.NativeCombatContext.enterBrainRefresh(null));
        dev.otectus.mcacrime.compat.mca.NativeCombatContext.exitBrainRefresh(null);
        assertFalse(dev.otectus.mcacrime.compat.mca.NativeCombatContext.suppressesMcaPardon(null));
    }

    @Test
    void escortDefensePrioritizesPrisonerThreatsIncludingRangedAndBlockedSightAttackers() {
        UUID pillagerHurtingPrisoner = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID pillagerAimingPrisoner = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID vindicatorHurtingGuard = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID zombieTargetingGuard = UUID.fromString("00000000-0000-0000-0000-000000000004");
        UUID proximateNearPrisoner = UUID.fromString("00000000-0000-0000-0000-000000000005");
        UUID walledCaveZombie = UUID.fromString("00000000-0000-0000-0000-000000000006");
        UUID farIdleSkeleton = UUID.fromString("00000000-0000-0000-0000-000000000007");
        UUID beyondLeashAttacker = UUID.fromString("00000000-0000-0000-0000-000000000008");

        List<BountyEscortDefense.ThreatCandidate> ordered = BountyEscortDefense.prioritize(List.of(
                // Walled-off cave mob 8 blocks away (not visible, not targeting/hurting anyone) -> ignored!
                new BountyEscortDefense.ThreatCandidate(walledCaveZombie, true, false, false, false, false,
                        64.0D, 64.0D, false, false),
                // Idle skeleton 20 blocks away -> ignored!
                new BountyEscortDefense.ThreatCandidate(farIdleSkeleton, true, false, false, false, false,
                        400.0D, 400.0D, true, true),
                // Attacker beyond 32-block leash -> dropped so escort resumes cleanly!
                new BountyEscortDefense.ThreatCandidate(beyondLeashAttacker, true, true, true, false, false,
                        35.0D * 35.0D, 34.0D * 34.0D, true, true),
                // Proximate visible enemy 10 blocks from prisoner -> credible!
                new BountyEscortDefense.ThreatCandidate(proximateNearPrisoner, true, false, false, false, false,
                        100.0D, 144.0D, true, true),
                // Zombie targeting guard at 8 blocks -> higher than passive proximity!
                new BountyEscortDefense.ThreatCandidate(zombieTargetingGuard, true, false, false, false, true,
                        144.0D, 64.0D, true, true),
                // Vindicator actively hurting guard at 5 blocks -> higher than mere targeting!
                new BountyEscortDefense.ThreatCandidate(vindicatorHurtingGuard, true, false, false, true, true,
                        81.0D, 25.0D, true, true),
                // Ranged Pillager 20 blocks away (> old 9-block radius!) targeting prisoner -> higher than guard threat!
                new BountyEscortDefense.ThreatCandidate(pillagerAimingPrisoner, true, false, true, false, false,
                        400.0D, 400.0D, true, true),
                // Blocked-sight Pillager 22 blocks away that just shot the prisoner -> #1 priority!
                new BountyEscortDefense.ThreatCandidate(pillagerHurtingPrisoner, true, true, false, false, false,
                        484.0D, 484.0D, false, false)
        ));

        assertEquals(List.of(
                pillagerHurtingPrisoner,
                pillagerAimingPrisoner,
                vindicatorHurtingGuard,
                zombieTargetingGuard,
                proximateNearPrisoner),
                ordered.stream().map(BountyEscortDefense.ThreatCandidate::id).toList());
    }

    @Test
    void emergencyBreakoutSavesHelplessCaptiveFromFatalMobBlowWithoutGrantingInvulnerability() {
        // 1. Nonlethal mob hit on cuffed captive (5.0 HP - 3.0 = 2.0 > 1.0) -> passes through untouched!
        BountyEscortDefense.EmergencyBreakoutDecision nonLethalForge = BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 3.0F, true, false, true, true, true);
        assertFalse(nonLethalForge.breakout());
        assertEquals(3.0F, nonLethalForge.adjustedDamage(), 1.0E-4F);

        BountyEscortDefense.EmergencyBreakoutDecision nonLethalNeo = BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 3.0F, false, false, true, true, true);
        assertFalse(nonLethalNeo.breakout());
        assertEquals(3.0F, nonLethalNeo.adjustedDamage(), 1.0E-4F);

        // 2. Fatal Vindicator hit on cuffed captive (5.0 HP hit for 12.0) -> clamps to 4.0 (survives at 1.0 HP) + breakout!
        BountyEscortDefense.EmergencyBreakoutDecision fatalForge = BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 12.0F, true, false, true, true, true);
        assertTrue(fatalForge.breakout());
        assertEquals(4.0F, fatalForge.adjustedDamage(), 1.0E-4F);
        assertEquals(1.0F, 5.0F - fatalForge.adjustedDamage(), 1.0E-4F);

        // 3. Absorption parity across Forge (post-absorption) & NeoForge (pre-absorption): 5 HP + 4 absorption hit for 14
        BountyEscortDefense.EmergencyBreakoutDecision absForge = BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 10.0F, true, false, true, true, true);
        BountyEscortDefense.EmergencyBreakoutDecision absNeo = BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 4.0F, 14.0F, false, false, true, true, true);
        assertTrue(absForge.breakout());
        assertTrue(absNeo.breakout());
        assertEquals(1.0F, 5.0F - absForge.adjustedDamage(), 1.0E-4F);
        assertEquals(1.0F, 5.0F - (absNeo.adjustedDamage() - 4.0F), 1.0E-4F);

        // 4. Player-sourced hit or non-escort player NEVER triggers breakout!
        assertFalse(BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 12.0F, true, false, true, true, false).breakout());
        assertFalse(BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 12.0F, true, false, true, false, true).breakout());
        assertFalse(BountyEscortDefense.evaluateEmergencyBreakout(
                5.0F, 0.0F, 12.0F, true, true, true, true, true).breakout());
    }
}
