package dev.otectus.mcacrime.compat;

/**
 * The Townstead/MCA building registered at a position: what it is, who owns it, and where it ends.
 *
 * <p>Bounds are inclusive and already normalised to min/max by Townstead's own facade, so
 * {@link #contains} is a plain comparison. {@code villageId} is the same MCA village id MCA: Crime
 * already keys communities by, which is what lets a building answer "whose jurisdiction is this?"
 * without a second lookup.
 *
 * <p>Two lookups produce this record and they do not know the same things.
 * {@link TownsteadBridge#buildingAt} is Townstead's own facade: one building, the first one containing
 * the block in the nearest village, with a {@code size} and no revision.
 * {@link TownsteadBridge#buildingsAt} is the enumeration behind
 * {@link TownsteadCapability#BUILDING_ENUMERATION}: every overlapping building in every village of the
 * level, each carrying the {@link #kind} Townstead filed it under and the {@link #revision} of the
 * village record it came from, which is what lets a stored reference be revalidated later instead of
 * polled. An enumerated building has no {@code size} of its own and reports zero.
 *
 * <p>{@link #revision} is {@link #UNKNOWN_REVISION} for the facade lookup, and that is a fact rather
 * than a default: a building read without a revision cannot be compared against a stored one, so the
 * two must not look the same to a caller.
 */
public record TownsteadBuildingView(
        int id,
        int villageId,
        String type,
        int size,
        int centerX,
        int centerY,
        int centerZ,
        int minX,
        int minY,
        int minZ,
        int maxX,
        int maxY,
        int maxZ,
        String kind,
        int revision,
        String family,
        int tier,
        boolean complete,
        String source) {

    /** The revision of a building read through a lookup that does not carry one. */
    public static final int UNKNOWN_REVISION = -1;

    /** Read through Townstead's v1 API: an MCA building id, completion and tier, and no revision. */
    public static final String SOURCE_V1 = "v1";

    /** Read through the legacy single-position facade: an MCA building id, no revision. */
    public static final String SOURCE_FACADE = "facade";

    /** Read through the legacy overlay record (Townstead before 0.8.0): an overlay id and a revision. */
    public static final String SOURCE_OVERLAY = "overlay";

    public TownsteadBuildingView {
        type = type == null ? "" : type;
        kind = kind == null ? "" : kind;
        revision = revision < 0 ? UNKNOWN_REVISION : revision;
        family = family == null || family.isEmpty() ? type : family;
        tier = Math.max(1, tier);
        source = source == null ? "" : source;
    }

    /** The legacy shape, as the facade and the overlay record produce it: complete, tier 1. */
    public TownsteadBuildingView(int id, int villageId, String type, int size, int centerX, int centerY,
                                 int centerZ, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                                 String kind, int revision) {
        this(id, villageId, type, size, centerX, centerY, centerZ, minX, minY, minZ, maxX, maxY, maxZ, kind,
                revision, type, 1, true, revision >= 0 ? SOURCE_OVERLAY : SOURCE_FACADE);
    }

    /**
     * A geometry-and-type signature of this reading, for the limited revalidation Townstead 0.8.0 allows.
     *
     * <p>Townstead 0.8.0 publishes no building revision or generation, so a stored reference can only be
     * compared against what the building looks like now. This is that comparison's key: family, tier and
     * bounds. It is <b>not</b> a revision and is never presented as one -- two different buildings that
     * happen to share all four would compare equal -- so a match is reported with its basis named, and a
     * reference that predates signatures is reported unverified until it is stamped.
     */
    public String signature() {
        return family + "|" + tier + "|" + minX + "," + minY + "," + minZ + ":" + maxX + "," + maxY + "," + maxZ;
    }

    /** Whether this reading carries a village revision a stored reference can be compared against. */
    public boolean revisionKnown() {
        return revision != UNKNOWN_REVISION;
    }

    /** Whether a block position falls inside this building's bounds, inclusive on every axis. */
    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** Horizontal-only containment, for a cell site probe that does not care about roof height. */
    public boolean containsColumn(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    /** Whether any part of the inclusive box {@code min..max} overlaps this building. */
    public boolean intersects(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        return Math.min(fromX, toX) <= maxX && Math.max(fromX, toX) >= minX
                && Math.min(fromY, toY) <= maxY && Math.max(fromY, toY) >= minY
                && Math.min(fromZ, toZ) <= maxZ && Math.max(fromZ, toZ) >= minZ;
    }

    public String describe() {
        return "building: " + (type.isEmpty() ? "?" : type) + " #" + id + " in village " + villageId
                + (kind.isEmpty() ? "" : ", kind " + kind)
                + ", size " + size + ", centre " + centerX + "," + centerY + "," + centerZ
                + ", bounds " + minX + "," + minY + "," + minZ + " to " + maxX + "," + maxY + "," + maxZ
                + (revisionKnown() ? ", revision " + revision : ", revision unknown")
                + (tier > 1 ? ", tier " + tier : "")
                + (complete ? "" : ", incomplete")
                + (source.isEmpty() ? "" : " [" + source + "]");
    }
}
