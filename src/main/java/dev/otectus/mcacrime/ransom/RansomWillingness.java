package dev.otectus.mcacrime.ransom;

import dev.otectus.mcacrime.relationship.FamilyLoyalty;
import dev.otectus.mcacrime.relationship.FamilyTier;

import javax.annotation.Nullable;

/**
 * Pure, deterministic evaluation of whether an MCA relative (specifically an NPC payer for an NPC
 * kidnapping encounter) is willing to pay a ransom demand.
 *
 * <p>Reuses {@link FamilyLoyalty#score(FamilyLoyalty.Input, FamilyLoyalty.Settings)} without altering
 * witness-silence behavior in {@link FamilyLoyalty}.
 */
public final class RansomWillingness {

    public static final String REASON_NOT_ADULT = "not_adult";
    public static final String REASON_DECEASED = "deceased";
    public static final String REASON_HOSTILE = "hostile";
    public static final String REASON_SAME_AS_CAPTOR = "same_as_captor";
    public static final String REASON_SAME_AS_VICTIM = "same_as_victim";
    public static final String REASON_BELOW_THRESHOLD = "below_threshold";
    public static final String REASON_WILLING = "willing";

    public record Input(
            PayerTier tier,
            int hearts,
            @Nullable String personality,
            boolean adult,
            boolean deceased,
            boolean hostile,
            boolean sameAsCaptor,
            boolean sameAsVictim) {
    }

    public record Decision(boolean willing, int score, String reasonKey) {
    }

    private RansomWillingness() {
    }

    public static Decision evaluate(Input input, FamilyLoyalty.Settings loyaltySettings, int willingnessThreshold) {
        if (input == null || input.tier() == null) {
            return new Decision(false, 0, REASON_BELOW_THRESHOLD);
        }
        if (!input.adult()) {
            return new Decision(false, 0, REASON_NOT_ADULT);
        }
        if (input.deceased()) {
            return new Decision(false, 0, REASON_DECEASED);
        }
        if (input.hostile()) {
            return new Decision(false, 0, REASON_HOSTILE);
        }
        if (input.sameAsCaptor()) {
            return new Decision(false, 0, REASON_SAME_AS_CAPTOR);
        }
        if (input.sameAsVictim()) {
            return new Decision(false, 0, REASON_SAME_AS_VICTIM);
        }
        if (input.tier() == PayerTier.VILLAGE_AUTHORITY) {
            return new Decision(true, willingnessThreshold, REASON_WILLING);
        }

        FamilyTier mapped = toFamilyTier(input.tier());
        if (mapped == null) {
            // Non-family close friend depends purely on positive hearts + threshold
            int score = (int) Math.round((loyaltySettings == null ? 1.0 : loyaltySettings.heartsWeight()) * input.hearts());
            return score >= willingnessThreshold
                    ? new Decision(true, score, REASON_WILLING)
                    : new Decision(false, score, REASON_BELOW_THRESHOLD);
        }
        FamilyLoyalty.Settings effectiveSettings = loyaltySettings == null
                ? new FamilyLoyalty.Settings(1.0, 50, 25, 10, 0, java.util.Set.of(), java.util.Set.of(), 20, 20, 60L)
                : loyaltySettings;
        int score = FamilyLoyalty.score(
                new FamilyLoyalty.Input(mapped, input.hearts(), input.personality(), 0L,
                        false, false, false, true, true),
                effectiveSettings);
        return score >= willingnessThreshold
                ? new Decision(true, score, REASON_WILLING)
                : new Decision(false, score, REASON_BELOW_THRESHOLD);
    }

    @Nullable
    public static FamilyTier toFamilyTier(PayerTier tier) {
        return switch (tier) {
            case SPOUSE -> FamilyTier.SPOUSE;
            case PARENT -> FamilyTier.PARENT;
            case ADULT_CHILD -> FamilyTier.CHILD;
            case SIBLING -> FamilyTier.SIBLING;
            case CLOSE_RELATIVE -> FamilyTier.EXTENDED;
            case CLOSE_FRIEND, VILLAGE_AUTHORITY -> null;
        };
    }
}
