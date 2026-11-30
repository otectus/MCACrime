package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * One settlement as Townstead's v1 API describes it, with the dimension always part of its identity.
 *
 * <p>{@code match} records which question produced it, because the three are not interchangeable:
 * {@link #MATCH_WITHIN} is town-range containment with no fallback, {@link #MATCH_NEAREST} may be the
 * nearest village inside MCA's merge margin, and {@link #MATCH_HOME} is a villager's home, which itself
 * falls back to the nearest. None of them decides legal jurisdiction on its own: MCA: Crime's own
 * resolver does, and this view is an input it may map, never a replacement for it.
 *
 * @param residentCount       MCA's roll, unload-safe
 * @param loadedResidentCount how many of them are in the world right now
 * @param buildingCount       how many buildings MCA lists for the village, used to tell an empty
 *                            building enumeration that is true from one that failed
 * @param rangeMargin         how far the town range extends past the building bounds
 */
public record TownsteadVillageView(
        ResourceLocation dimension,
        int villageId,
        String name,
        int centerX, int centerY, int centerZ,
        int minX, int minY, int minZ,
        int maxX, int maxY, int maxZ,
        int residentCount,
        int loadedResidentCount,
        int buildingCount,
        int rangeMargin,
        String match) {

    public static final String MATCH_WITHIN = "within";
    public static final String MATCH_NEAREST = "nearest";
    public static final String MATCH_HOME = "home";
    public static final String MATCH_ID = "id";

    public TownsteadVillageView {
        if (dimension == null) {
            throw new IllegalArgumentException("a village view must name its dimension");
        }
        name = name == null ? "" : name;
        match = match == null ? "" : match;
    }

    /** The community key MCA: Crime files cases under for this settlement. */
    public Optional<CrimeCommunityKey> community() {
        return CrimeCommunityKey.of(dimension, villageId);
    }

    /** Whether a position falls inside the town range: the building bounds grown by the margin. */
    public boolean inTownRange(int x, int y, int z) {
        int margin = Math.max(0, rangeMargin);
        return x >= minX - margin && x <= maxX + margin && z >= minZ - margin && z <= maxZ + margin
                && y >= minY - margin && y <= maxY + margin;
    }

    public String describe() {
        return "village: " + (name.isEmpty() ? "#" + villageId : name + " (#" + villageId + ")")
                + " in " + dimension + " [" + match + "]"
                + ", residents " + loadedResidentCount + "/" + residentCount + " loaded"
                + ", buildings " + buildingCount
                + ", centre " + centerX + "," + centerY + "," + centerZ
                + ", range margin " + rangeMargin;
    }
}
