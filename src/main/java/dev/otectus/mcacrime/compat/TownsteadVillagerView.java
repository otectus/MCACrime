package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;

import java.util.Optional;
import java.util.UUID;

/**
 * Townstead's snapshot of one villager, reduced to what MCA: Crime has any business knowing.
 *
 * <p>Immutable, vanilla and primitive fields only — the whole point of the seam is that nothing which
 * crosses it carries a Townstead type. Genetics, heritage and carried variants are deliberately not
 * copied: crime has no use for them, and every field copied is a field that has to keep binding.
 *
 * <p>{@code professionId} is Townstead's view of the trade, which is not necessarily MCA: Crime's:
 * a villager MCA: Crime has made a thief still has whatever profession Townstead progresses. Read it
 * as information, never as authority over Crime's own job records.
 *
 * <h2>Tier and path, deliberately</h2>
 *
 * <p>{@code professionTier} is the tier of Townstead's <em>career</em> progression track for that
 * profession — what both the legacy facade's {@code professionLevel} and v1's {@code professionTier}
 * carry — and is <b>not</b> the vanilla trade level MCA shows on its merchant screen. {@code
 * professionPathId} is the career path inside that profession (empty when none, and always empty on a
 * Townstead older than paths). Neither is ever inferred from a translated title or a display name.
 *
 * @param player      whether Townstead read this snapshot off a player (v1 only; players carry
 *                    identity and career, and their needs read untracked)
 * @param homeVillage the villager's home settlement as Townstead resolves it, with its nearest-village
 *                    fallback; context, never a jurisdiction decision on its own
 */
public record TownsteadVillagerView(
        UUID uuid,
        String name,
        String entityType,
        String rootId,
        String lifeStageId,
        long biologicalAgeDays,
        int apparentAgeYears,
        boolean immortal,
        boolean ageless,
        boolean senior,
        String personalityId,
        String professionId,
        int professionTier,
        int professionXp,
        float fertility,
        TownsteadScheduleView schedule,
        TownsteadNeedsView needs,
        String professionPathId,
        boolean player,
        Optional<CrimeCommunityKey> homeVillage) {

    public TownsteadVillagerView {
        name = name == null ? "" : name;
        entityType = entityType == null ? "" : entityType;
        rootId = rootId == null ? "" : rootId;
        lifeStageId = lifeStageId == null ? "" : lifeStageId;
        personalityId = personalityId == null ? "" : personalityId;
        professionId = professionId == null ? "" : professionId;
        schedule = schedule == null ? TownsteadScheduleView.unknown() : schedule;
        needs = needs == null ? TownsteadNeedsView.untracked() : needs;
        professionPathId = professionPathId == null ? "" : professionPathId;
        homeVillage = homeVillage == null ? Optional.empty() : homeVillage;
    }

    /** The legacy shape: no path, no player flag, no home village. */
    public TownsteadVillagerView(UUID uuid, String name, String entityType, String rootId, String lifeStageId,
                                 long biologicalAgeDays, int apparentAgeYears, boolean immortal, boolean ageless,
                                 boolean senior, String personalityId, String professionId, int professionTier,
                                 int professionXp, float fertility, TownsteadScheduleView schedule,
                                 TownsteadNeedsView needs) {
        this(uuid, name, entityType, rootId, lifeStageId, biologicalAgeDays, apparentAgeYears, immortal, ageless,
                senior, personalityId, professionId, professionTier, professionXp, fertility, schedule, needs,
                "", false, Optional.empty());
    }

    /** The same villager with a different needs reading, e.g. one merged from a second source. */
    public TownsteadVillagerView withNeeds(TownsteadNeedsView replacement) {
        return new TownsteadVillagerView(uuid, name, entityType, rootId, lifeStageId, biologicalAgeDays,
                apparentAgeYears, immortal, ageless, senior, personalityId, professionId, professionTier,
                professionXp, fertility, schedule, replacement, professionPathId, player, homeVillage);
    }

    public String describe() {
        return "villager: " + (name.isEmpty() ? uuid.toString() : name)
                + (player ? " (player)" : "")
                + " root " + (rootId.isEmpty() ? "?" : rootId)
                + ", stage " + (lifeStageId.isEmpty() ? "?" : lifeStageId)
                + ", age " + apparentAgeYears + "y (" + biologicalAgeDays + " life days)"
                + (senior ? ", senior" : "")
                + (immortal ? ", immortal" : "")
                + (ageless ? ", ageless" : "")
                + ", profession " + (professionId.isEmpty() ? "?" : professionId)
                + (professionPathId.isEmpty() ? "" : " path " + professionPathId)
                + " career tier " + professionTier + " xp " + professionXp
                + homeVillage.map(home -> ", home " + home.asString()).orElse("");
    }
}
