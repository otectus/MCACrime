package dev.otectus.mcacrime.bounty.pursuit;

/**
 * Pure server-authoritative subdual math and rescue-stage recognition rules (1.0.1 §4, §6).
 *
 * <p>Keeps Forge 1.20.1 ({@code LivingDamageEvent}, where absorption is already consumed) and
 * NeoForge 1.21.1 ({@code LivingDamageEvent.Pre}, where absorption is applied after the hook)
 * mathematically identical across mitigated hits, Golden Apple absorption shields, large lethal
 * overshoots, canceled blows, simultaneous guard swings, and already-low health.
 */
public final class BountyCaptureRules {

    /** Minimum health preserved on a nonlethal capturing blow so the target never dies from it. */
    public static final float MIN_SURVIVAL_HEALTH = 1.0F;

    private BountyCaptureRules() {
    }

    public record CaptureDecision(boolean capture, float adjustedDamage) {
        public static CaptureDecision passThrough(float originalDamage) {
            return new CaptureDecision(false, originalDamage);
        }
    }

    /**
     * Evaluates whether a dispatched bounty guard's strike subdues {@code target} into the pre-intake
     * rescue escort window, and computes the exact clamped damage so the blow can never kill.
     *
     * @param currentHealth             target's live health before this event's health subtraction
     * @param maxHealth                 target's actual maximum health
     * @param absorption                target's live absorption hearts (used when {@code !absorptionAlreadyConsumed})
     * @param incomingDamage            event damage at this stage (post-armor & post-resistance)
     * @param absorptionAlreadyConsumed {@code true} on Forge 1.20.1 {@code LivingDamageEvent};
     *                                  {@code false} on NeoForge 1.21.1 {@code LivingDamageEvent.Pre}
     * @param captureFraction           configured {@code bountyCaptureHealthFraction} (e.g. {@code 0.25D})
     * @param eventCanceled             whether an earlier listener canceled the hit
     * @param targetAlive               whether target is alive ({@code isAlive() && currentHealth > 0})
     * @param warrantOpen               whether target still has an open warrant
     * @param bountyEligible            whether target is currently bounty-eligible
     * @param encounterInPursuit        whether the guard's encounter is still in {@code PURSUIT}
     * @param guardValidInSightAndRange whether guard is alive in same level with sight & combat reach
     * @param exemptGameMode            whether target is creative/spectator/fake
     * @param alreadyInCustodyOrArrest  whether target is already held in custody or surrendering
     */
    public static CaptureDecision evaluateHit(
            float currentHealth,
            float maxHealth,
            float absorption,
            float incomingDamage,
            boolean absorptionAlreadyConsumed,
            double captureFraction,
            boolean eventCanceled,
            boolean targetAlive,
            boolean warrantOpen,
            boolean bountyEligible,
            boolean encounterInPursuit,
            boolean guardValidInSightAndRange,
            boolean exemptGameMode,
            boolean alreadyInCustodyOrArrest) {
        if (eventCanceled
                || !(incomingDamage > 0.0F)
                || !targetAlive
                || !(currentHealth > 0.0F)
                || !(maxHealth > 0.0F)
                || !(captureFraction > 0.0D)
                || !warrantOpen
                || !bountyEligible
                || !encounterInPursuit
                || !guardValidInSightAndRange
                || exemptGameMode
                || alreadyInCustodyOrArrest) {
            return CaptureDecision.passThrough(incomingDamage);
        }

        float threshold = (float) (maxHealth * Math.min(0.95D, captureFraction));
        float safeFloor = Math.max(MIN_SURVIVAL_HEALTH, Math.min(currentHealth, threshold));

        if (absorptionAlreadyConsumed) {
            float postHealth = currentHealth - incomingDamage;
            if (postHealth > threshold + 1.0E-4F) {
                return CaptureDecision.passThrough(incomingDamage);
            }
            float allowedHealthLoss = Math.max(0.0F, currentHealth - safeFloor);
            float clamped = Math.min(incomingDamage, allowedHealthLoss);
            return new CaptureDecision(true, clamped);
        }

        float safeAbsorption = Math.max(0.0F, absorption);
        float absorbed = Math.min(safeAbsorption, incomingDamage);
        float realHealthLoss = Math.max(0.0F, incomingDamage - absorbed);
        float postHealth = currentHealth - realHealthLoss;
        // If absorption absorbed the entire hit while health sits above threshold, no subdual occurs.
        if (postHealth > threshold + 1.0E-4F) {
            return CaptureDecision.passThrough(incomingDamage);
        }
        float allowedHealthLoss = Math.max(0.0F, currentHealth - safeFloor);
        float clamped = Math.min(incomingDamage, absorbed + allowedHealthLoss);
        return new CaptureDecision(true, clamped);
    }

    /**
     * Pure stage-sampled rescue concealment accumulator: if a rescuer is observed unmasked at ANY
     * stage (start, channel tick, or completion), equipping a mask later cannot erase recognition.
     */
    public record RescueVisibilityStage(
            long firstObservedTick,
            boolean everSeenUnmasked,
            boolean currentlyMasked,
            boolean everWitnessed) {

        public static RescueVisibilityStage initial(long tick, boolean masked, boolean witnessed) {
            return new RescueVisibilityStage(tick, witnessed && !masked, masked, witnessed);
        }

        public RescueVisibilityStage sample(long tick, boolean maskedNow, boolean witnessedNow) {
            boolean seenUnmasked = this.everSeenUnmasked || (witnessedNow && !maskedNow);
            boolean anyWitness = this.everWitnessed || witnessedNow;
            long firstTick = this.everWitnessed ? this.firstObservedTick : tick;
            return new RescueVisibilityStage(firstTick, seenUnmasked, maskedNow, anyWitness);
        }

        /** Effective mask concealment passed into {@code ObservationSnapshot}: false once recognized at any stage. */
        public boolean effectivelyConcealed() {
            return !everSeenUnmasked && currentlyMasked;
        }
    }
}
