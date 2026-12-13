package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deterministic, resumable, bounded site finder covering the full settlement search radius, both even and odd
 * coordinates, all four cardinal rotations, and standard-then-compact footprints without force-loading chunks (0.9.7).
 */
public final class JailSiteFinder {

    public static final int MIN_RING = 6;
    public static final int DEFAULT_BUDGET_PER_TICK = 96;

    private static final Map<Long, List<BlockPos>> OFFSET_CACHE = new ConcurrentHashMap<>();

    public enum StepKind { FOUND, CONTINUE, WAITING_FOR_CHUNKS, EXHAUSTED }

    public record SearchStep(
            StepKind kind,
            int nextCursor,
            @Nullable JailTemplate template,
            @Nullable BlockPos resolvedOrigin,
            @Nullable Direction outwardFacing,
            String summary) {
    }

    private JailSiteFinder() {
    }

    public static void clearRuntimeCaches() {
        OFFSET_CACHE.clear();
    }

    /**
     * Returns deterministic candidate XZ offsets from {@code minRing} through {@code maxRadius} covering 100% of
     * coordinates: Pass A (even & cardinal grid slots for fast street matching) followed by Pass B (every
     * remaining odd/mixed coordinate so asymmetric or odd-offset plots are never missed).
     */
    public static List<BlockPos> candidateOffsets(int minRing, int maxRadius) {
        int clampedMin = Math.max(2, minRing);
        int clampedMax = Math.max(clampedMin, Math.min(128, maxRadius));
        long key = (((long) clampedMin) << 16) | clampedMax;
        return OFFSET_CACHE.computeIfAbsent(key, ignored -> buildOffsets(clampedMin, clampedMax));
    }

    private static List<BlockPos> buildOffsets(int minRing, int maxRadius) {
        List<BlockPos> pass1 = new ArrayList<>();
        List<BlockPos> pass2 = new ArrayList<>();
        List<BlockPos> pass3 = new ArrayList<>();
        for (int ring = minRing; ring <= maxRadius; ring++) {
            for (int i = -ring; i <= ring; i++) {
                classifyOffset(i, -ring, ring, pass1, pass2, pass3);
                if (ring > 0) {
                    classifyOffset(i, ring, ring, pass1, pass2, pass3);
                }
            }
            for (int i = -ring + 1; i <= ring - 1; i++) {
                classifyOffset(-ring, i, ring, pass1, pass2, pass3);
                classifyOffset(ring, i, ring, pass1, pass2, pass3);
            }
        }
        // Pass 1 reaches outer-ring street plots quickly on giant towns, Pass 2 sweeps remaining even coords,
        // Pass 3 sweeps every remaining odd/mixed coordinate across 100% of minRing..maxRadius with zero duplicates.
        List<BlockPos> all = new ArrayList<>(pass1.size() + pass2.size() + pass3.size());
        all.addAll(pass1);
        all.addAll(pass2);
        all.addAll(pass3);
        return List.copyOf(all);
    }

    private static void classifyOffset(int dx, int dz, int ring,
                                       List<BlockPos> pass1, List<BlockPos> pass2, List<BlockPos> pass3) {
        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) return;
        BlockPos offset = new BlockPos(dx, 0, dz);
        int adx = Math.abs(dx);
        int adz = Math.abs(dz);
        if ((adx % 4 == 0 && adz % 4 == 0) || ((dx == 0 || dz == 0) && ring % 2 == 0)) {
            pass1.add(offset);
        } else if (adx % 2 == 0 && adz % 2 == 0) {
            pass2.add(offset);
        } else {
            pass3.add(offset);
        }
    }

    public static SearchStep stepSearch(
            ServerLevel level,
            PermanentJailStore store,
            SettlementRecord settlement,
            List<JailTemplate> orderedTemplates,
            List<McaHandles.BuildingView> mcaBuildings,
            int effectiveRadius,
            boolean singleGiantPieceBox,
            int budgetPerTick,
            boolean allowMultiChunkUnloadedPause) {

        List<BlockPos> offsets = candidateOffsets(MIN_RING, effectiveRadius);
        int cursor = Math.max(0, settlement.searchCursor());
        if (cursor >= offsets.size()) {
            cursor = 0;
        }
        int total = offsets.size();
        int visited = 0;
        int unloadedHits = 0;
        Map<JailSiteValidator.RejectReason, Integer> counts = new EnumMap<>(JailSiteValidator.RejectReason.class);

        JailTemplate standardTpl = firstBySize(orderedTemplates, JailTemplate.Size.STANDARD);
        JailTemplate compactTpl = firstBySize(orderedTemplates, JailTemplate.Size.COMPACT);
        if (standardTpl == null && !orderedTemplates.isEmpty()) standardTpl = orderedTemplates.get(0);

        BlockPos center = settlement.center();
        while (cursor < total && visited < budgetPerTick) {
            BlockPos off = offsets.get(cursor);
            BlockPos candXZ = center.offset(off.getX(), 0, off.getZ());
            visited++;

            if (!level.hasChunk(candXZ.getX() >> 4, candXZ.getZ() >> 4)) {
                unloadedHits++;
                counts.merge(JailSiteValidator.RejectReason.UNLOADED_CHUNKS, 1, Integer::sum);
                cursor++;
                continue;
            }

            List<Direction> facings = orderedFacingsToward(center, candXZ);
            boolean hitUnloadedHere = false;

            if (standardTpl != null) {
                for (Direction dir : facings) {
                    JailSiteValidator.ValidationResult res = JailSiteValidator.validate(
                            level, store, settlement, standardTpl, candXZ, dir, mcaBuildings, singleGiantPieceBox);
                    if (res.ok()) {
                        return new SearchStep(StepKind.FOUND, cursor, standardTpl, res.resolvedOrigin(), dir, "ok");
                    }
                    if (res.reason() == JailSiteValidator.RejectReason.UNLOADED_CHUNKS) {
                        hitUnloadedHere = true;
                    }
                    counts.merge(res.reason(), 1, Integer::sum);
                }
            }
            if (compactTpl != null && compactTpl != standardTpl) {
                for (Direction dir : facings) {
                    JailSiteValidator.ValidationResult res = JailSiteValidator.validate(
                            level, store, settlement, compactTpl, candXZ, dir, mcaBuildings, singleGiantPieceBox);
                    if (res.ok()) {
                        return new SearchStep(StepKind.FOUND, cursor, compactTpl, res.resolvedOrigin(), dir, "ok");
                    }
                    if (res.reason() == JailSiteValidator.RejectReason.UNLOADED_CHUNKS) {
                        hitUnloadedHere = true;
                    }
                    counts.merge(res.reason(), 1, Integer::sum);
                }
            }

            if (hitUnloadedHere) {
                unloadedHits++;
            }
            cursor++;
        }

        if (cursor >= total) {
            if (allowMultiChunkUnloadedPause && unloadedHits > 0) {
                return new SearchStep(StepKind.WAITING_FOR_CHUNKS, 0, null, null, null,
                        "waiting_for_chunks");
            }
            if (unloadedHits > visited / 2) {
                return new SearchStep(StepKind.WAITING_FOR_CHUNKS, 0, null, null, null,
                        "waiting_for_chunks");
            }
            return new SearchStep(StepKind.EXHAUSTED, 0, null, null, null, formatSummary(counts));
        }
        return new SearchStep(StepKind.CONTINUE, cursor, null, null, null, formatSummary(counts));
    }

    @Nullable
    private static JailTemplate firstBySize(List<JailTemplate> templates, JailTemplate.Size size) {
        for (JailTemplate t : templates) {
            if (t.size() == size) return t;
        }
        return null;
    }

    public static List<Direction> orderedFacingsToward(BlockPos center, BlockPos site) {
        int dx = center.getX() - site.getX();
        int dz = center.getZ() - site.getZ();
        Direction primary = Math.abs(dx) >= Math.abs(dz)
                ? (dx >= 0 ? Direction.EAST : Direction.WEST)
                : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
        return List.of(primary, primary.getClockWise(), primary.getCounterClockWise(), primary.getOpposite());
    }

    private static String formatSummary(Map<JailSiteValidator.RejectReason, Integer> counts) {
        if (counts.isEmpty()) return "no_site";
        StringBuilder sb = new StringBuilder();
        counts.forEach((reason, n) -> {
            if (sb.length() > 0) sb.append(", ");
            sb.append(reason.name().toLowerCase()).append("=").append(n);
        });
        return sb.toString();
    }
}
