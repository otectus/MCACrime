package dev.otectus.mcacrime.bounty.pursuit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Pure server-authoritative threat prioritization and emergency failure-recovery rules for
 * bounty-guard escort defense.
 *
 * <p>Keeps Forge 1.20.1 and NeoForge 1.21.1 identical for:
 * <ul>
 *   <li>Scanning and scoring hostile threats to both the restrained prisoner and escort guards
 *       (including ranged attackers like Pillagers beyond 9 blocks and blocked-sight recent attackers),</li>
 *   <li>Filtering out non-credible occluded cave mobs so escorts never stall permanently,</li>
 *   <li>Bounded emergency breakout when a helpless cuffed captive would otherwise take a fatal
 *       non-player hostile blow (never granting blanket invulnerability).</li>
 * </ul>
 */
public final class BountyEscortDefense {

    /** Scan radius around prisoner and escort guards (covers ranged Pillagers/Skeletons at 16–24 blocks). */
    public static final double THREAT_SCAN_RADIUS = 28.0D;
    /** Maximum engagement distance before a fleeing/stale threat is dropped so escort resumes cleanly. */
    public static final double THREAT_LEASH_RADIUS = 32.0D;
    /** Proximity threshold around the restrained prisoner for proactive interception. */
    public static final double PRISONER_PROXIMITY_RADIUS = 12.0D;
    /** Proximity threshold around an escort guard for proactive interception. */
    public static final double GUARD_PROXIMITY_RADIUS = 10.0D;
    /** Very close radius where an occluded hostile (around a corner/tree) is still an imminent threat. */
    public static final double CLOSE_OCCLUDED_RADIUS = 6.0D;
    /** Distance inside which the lead escort guard personally engages threats instead of holding position. */
    public static final double LEAD_CLOSE_DEFENSE_RADIUS = 12.0D;
    /** Duration (8s) a recent hostile attacker remains remembered across reloads, knockback, or brief cover. */
    public static final long RECENT_ATTACKER_MEMORY_TICKS = 160L;
    /** Survival HP preserved on the single fatal hostile blow that triggers an emergency breakout. */
    public static final float EMERGENCY_BREAKOUT_SURVIVAL_HP = 1.0F;

    private static final double THREAT_LEASH_SQR = THREAT_LEASH_RADIUS * THREAT_LEASH_RADIUS;
    private static final double PRISONER_PROX_SQR = PRISONER_PROXIMITY_RADIUS * PRISONER_PROXIMITY_RADIUS;
    private static final double GUARD_PROX_SQR = GUARD_PROXIMITY_RADIUS * GUARD_PROXIMITY_RADIUS;
    private static final double CLOSE_OCCLUDED_SQR = CLOSE_OCCLUDED_RADIUS * CLOSE_OCCLUDED_RADIUS;

    private BountyEscortDefense() {
    }

    /** Immutable snapshot of one potential hostile threat around an escort party. */
    public record ThreatCandidate(
            UUID id,
            boolean hostileEnemy,
            boolean recentlyHurtPrisoner,
            boolean targetingPrisoner,
            boolean recentlyHurtGuard,
            boolean targetingGuard,
            double distToPrisonerSqr,
            double distToNearestGuardSqr,
            boolean visibleToAnyGuard,
            boolean visibleToPrisoner) {
    }

    /** Whether a candidate represents a real, active threat worth interrupting escort travel for. */
    public static boolean isCredibleThreat(ThreatCandidate c) {
        if (c == null || c.id() == null) {
            return false;
        }
        if (c.distToPrisonerSqr() > THREAT_LEASH_SQR && c.distToNearestGuardSqr() > THREAT_LEASH_SQR) {
            return false;
        }
        if (c.recentlyHurtPrisoner() || c.targetingPrisoner() || c.recentlyHurtGuard() || c.targetingGuard()) {
            return true;
        }
        if (!c.hostileEnemy()) {
            return false;
        }
        boolean withinProximateBand = c.distToPrisonerSqr() <= PRISONER_PROX_SQR
                || c.distToNearestGuardSqr() <= GUARD_PROX_SQR;
        if (!withinProximateBand) {
            return false;
        }
        return c.visibleToAnyGuard()
                || c.visibleToPrisoner()
                || c.distToPrisonerSqr() <= CLOSE_OCCLUDED_SQR
                || c.distToNearestGuardSqr() <= CLOSE_OCCLUDED_SQR;
    }

    /**
     * Computes deterministic threat priority:
     * actively hurting prisoner > targeting prisoner > hurting guard > targeting guard >
     * imminent proximate enemy near prisoner > imminent proximate enemy near guard.
     */
    public static int score(ThreatCandidate c) {
        if (!isCredibleThreat(c)) {
            return Integer.MIN_VALUE;
        }
        int s = 0;
        if (c.recentlyHurtPrisoner()) s += 30_000;
        if (c.targetingPrisoner()) s += 14_000;
        if (c.recentlyHurtGuard()) s += 6_000;
        if (c.targetingGuard()) s += 2_800;
        if (c.hostileEnemy() && c.distToPrisonerSqr() <= PRISONER_PROX_SQR) s += 1_200;
        if (c.hostileEnemy() && c.distToNearestGuardSqr() <= GUARD_PROX_SQR) s += 800;
        if (c.visibleToAnyGuard()) s += 400;
        double closest = Math.sqrt(Math.max(0.0D, Math.min(c.distToPrisonerSqr(), c.distToNearestGuardSqr())));
        s -= Math.min(350, (int) Math.round(closest * 10.0D));
        return s;
    }

    /** Filters to credible threats and returns them ordered highest-priority first. */
    public static List<ThreatCandidate> prioritize(List<ThreatCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<ThreatCandidate> credible = new ArrayList<>();
        for (ThreatCandidate c : candidates) {
            if (isCredibleThreat(c)) {
                credible.add(c);
            }
        }
        credible.sort(Comparator
                .comparingInt(BountyEscortDefense::score).reversed()
                .thenComparingDouble(ThreatCandidate::distToPrisonerSqr)
                .thenComparingDouble(ThreatCandidate::distToNearestGuardSqr)
                .thenComparing(ThreatCandidate::id));
        return List.copyOf(credible);
    }

    /** Result of evaluating a hostile non-player hit against a restrained bounty-escort captive. */
    public record EmergencyBreakoutDecision(boolean breakout, float adjustedDamage) {
        public static EmergencyBreakoutDecision passThrough(float damage) {
            return new EmergencyBreakoutDecision(false, damage);
        }
    }

    /**
     * Bounded failure-recovery rule for restrained captives under hostile mob attack.
     *
     * <p>Does <b>not</b> grant invulnerability: nonlethal hostile hits pass through untouched.
     * Only when a hostile non-player blow would kill a cuffed captive (who enters escort at
     * {@code <= 25%} HP and cannot fight back) does this clamp that single fatal hit at
     * {@value #EMERGENCY_BREAKOUT_SURVIVAL_HP} HP and signal an immediate emergency breakout
     * (releasing cuffs and escort while keeping the open warrant intact).
     */
    public static EmergencyBreakoutDecision evaluateEmergencyBreakout(
            float currentHealth,
            float absorption,
            float incomingDamage,
            boolean absorptionAlreadyConsumed,
            boolean eventCanceled,
            boolean targetAlive,
            boolean inBountyEscort,
            boolean hostileNonPlayerSource) {
        if (!inBountyEscort
                || !hostileNonPlayerSource
                || eventCanceled
                || !targetAlive
                || !(incomingDamage > 0.0F)
                || !(currentHealth > 0.0F)) {
            return EmergencyBreakoutDecision.passThrough(incomingDamage);
        }

        float safeFloor = Math.min(currentHealth, EMERGENCY_BREAKOUT_SURVIVAL_HP);
        if (absorptionAlreadyConsumed) {
            float postHealth = currentHealth - incomingDamage;
            if (postHealth > EMERGENCY_BREAKOUT_SURVIVAL_HP + 1.0E-4F) {
                return EmergencyBreakoutDecision.passThrough(incomingDamage);
            }
            float allowedLoss = Math.max(0.0F, currentHealth - safeFloor);
            return new EmergencyBreakoutDecision(true, Math.min(incomingDamage, allowedLoss));
        }

        float safeAbsorption = Math.max(0.0F, absorption);
        float absorbed = Math.min(safeAbsorption, incomingDamage);
        float realLoss = Math.max(0.0F, incomingDamage - absorbed);
        float postHealth = currentHealth - realLoss;
        if (postHealth > EMERGENCY_BREAKOUT_SURVIVAL_HP + 1.0E-4F) {
            return EmergencyBreakoutDecision.passThrough(incomingDamage);
        }
        float allowedLoss = Math.max(0.0F, currentHealth - safeFloor);
        return new EmergencyBreakoutDecision(true, Math.min(incomingDamage, absorbed + allowedLoss));
    }
}
