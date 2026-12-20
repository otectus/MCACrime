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
 * Deterministic, resumable, tick-budgeted site finder covering the full settlement search radius, both even and odd
 * coordinates, all four cardinal rotations, and neighborhood-ranked standard-before-compact footprints without
 * crossing elevation modes or force-loading chunks (0.9.7; neighborhood ranking & dense-eval budgeting in 1.0.1).
 */
public final class JailSiteFinder {

    public static final int MIN_RING = 6;
    public static final int DEFAULT_BUDGET_PER_TICK = 96;
    /** Number of loaded candidate plots evaluated for a STANDARD fit before settling for a remembered COMPACT site. */
    private static final int STANDARD_NEIGHBORHOOD_WINDOW = 28;
    /** Local cluster size evaluated once a first STANDARD plot is found to pick the flattest, best-aligned street site. */
    private static final int STANDARD_REFINE_WINDOW = 6;

    private static final Map<Long, List<BlockPos>> OFFSET_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, BestCompact> REMEMBERED_COMPACT = new ConcurrentHashMap<>();
    private static volatile long cachedTemplateGeneration = -1L;

    private record BestCompact(long generation, int cursorFound, int score, JailTemplate template,
                               BlockPos origin, Direction facing) {
    }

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
        REMEMBERED_COMPACT.clear();
    }

    public static void forgetSettlement(String settlementId) {
        if (settlementId != null) {
            REMEMBERED_COMPACT.remove(settlementId);
        }
    }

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

        long gen = JailTemplateLoader.generation();
        if (gen != cachedTemplateGeneration) {
            REMEMBERED_COMPACT.clear();
            cachedTemplateGeneration = gen;
        }

        List<BlockPos> offsets = candidateOffsets(MIN_RING, effectiveRadius);
        int cursor = Math.max(0, settlement.searchCursor());
        if (cursor == 0) {
            REMEMBERED_COMPACT.remove(settlement.id());
        }
        if (cursor >= offsets.size()) {
            cursor = 0;
            REMEMBERED_COMPACT.remove(settlement.id());
        }

        List<JailTemplate> standardTpls = allBySize(orderedTemplates, JailTemplate.Size.STANDARD,
                settlement.elevationMode());
        List<JailTemplate> compactTpls = allBySize(orderedTemplates, JailTemplate.Size.COMPACT,
                settlement.elevationMode());

        int total = offsets.size();
        int visitedOffsets = 0;
        int denseEvaluations = 0;
        int maxDenseBudget = budgetPerTick >= total ? Integer.MAX_VALUE : Math.max(24, budgetPerTick * 3);
        int unloadedHits = 0;
        Map<JailSiteValidator.RejectReason, Integer> counts = new EnumMap<>(JailSiteValidator.RejectReason.class);

        BestCompact bestCompact = REMEMBERED_COMPACT.get(settlement.id());
        if (bestCompact != null && bestCompact.generation() != gen) {
            REMEMBERED_COMPACT.remove(settlement.id());
            bestCompact = null;
        }

        JailTemplate bestStandardTpl = null;
        BlockPos bestStandardOrigin = null;
        Direction bestStandardDir = null;
        int bestStandardScore = Integer.MIN_VALUE;
        int bestStandardCursor = cursor;
        int standardRefineRemaining = STANDARD_REFINE_WINDOW;

        BlockPos center = settlement.center();
        while (cursor < total && visitedOffsets < budgetPerTick && denseEvaluations < maxDenseBudget) {
            BlockPos off = offsets.get(cursor);
            BlockPos candXZ = center.offset(off.getX(), 0, off.getZ());
            visitedOffsets++;

            if (!level.hasChunk(candXZ.getX() >> 4, candXZ.getZ() >> 4)) {
                unloadedHits++;
                counts.merge(JailSiteValidator.RejectReason.UNLOADED_CHUNKS, 1, Integer::sum);
                cursor++;
                continue;
            }

            List<Direction> facings = orderedFacingsToward(center, candXZ);
            boolean hitUnloadedHere = false;

            for (JailTemplate standardTpl : standardTpls) {
                for (Direction dir : facings) {
                    denseEvaluations++;
                    JailSiteValidator.ValidationResult res = JailSiteValidator.validate(
                            level, store, settlement, standardTpl, candXZ, dir, mcaBuildings, singleGiantPieceBox);
                    if (res.ok() && res.resolvedOrigin() != null) {
                        if (res.score() > bestStandardScore) {
                            bestStandardScore = res.score();
                            bestStandardTpl = standardTpl;
                            bestStandardOrigin = res.resolvedOrigin();
                            bestStandardDir = dir;
                            bestStandardCursor = cursor;
                        }
                        break; // Best orientation at this plot found
                    }
                    if (res.reason() == JailSiteValidator.RejectReason.UNLOADED_CHUNKS) {
                        hitUnloadedHere = true;
                    }
                    counts.merge(res.reason(), 1, Integer::sum);
                }
            }

            if (bestStandardTpl != null) {
                if (--standardRefineRemaining <= 0) {
                    REMEMBERED_COMPACT.remove(settlement.id());
                    return new SearchStep(StepKind.FOUND, bestStandardCursor, bestStandardTpl,
                            bestStandardOrigin, bestStandardDir, "ok");
                }
            } else if (!compactTpls.isEmpty()) {
                for (JailTemplate compactTpl : compactTpls) {
                    for (Direction dir : facings) {
                        denseEvaluations++;
                        JailSiteValidator.ValidationResult res = JailSiteValidator.validate(
                                level, store, settlement, compactTpl, candXZ, dir, mcaBuildings, singleGiantPieceBox);
                        if (res.ok() && res.resolvedOrigin() != null) {
                            if (bestCompact == null || res.score() > bestCompact.score()) {
                                bestCompact = new BestCompact(gen, cursor, res.score(), compactTpl,
                                        res.resolvedOrigin(), dir);
                                REMEMBERED_COMPACT.put(settlement.id(), bestCompact);
                            }
                            break;
                        }
                        if (res.reason() == JailSiteValidator.RejectReason.UNLOADED_CHUNKS) {
                            hitUnloadedHere = true;
                        }
                        counts.merge(res.reason(), 1, Integer::sum);
                    }
                }
                // Once we have explored a full neighborhood window past a valid compact option with no standard fit,
                // commit the highest-scoring compact plot rather than starving dense towns.
                if (bestCompact != null && (standardTpls.isEmpty()
                        || cursor - bestCompact.cursorFound() >= STANDARD_NEIGHBORHOOD_WINDOW)) {
                    REMEMBERED_COMPACT.remove(settlement.id());
                    return new SearchStep(StepKind.FOUND, bestCompact.cursorFound(), bestCompact.template(),
                            bestCompact.origin(), bestCompact.facing(), "ok_compact");
                }
            }

            if (hitUnloadedHere) {
                unloadedHits++;
            }
            cursor++;
        }

        if (bestStandardTpl != null) {
            REMEMBERED_COMPACT.remove(settlement.id());
            return new SearchStep(StepKind.FOUND, bestStandardCursor, bestStandardTpl,
                    bestStandardOrigin, bestStandardDir, "ok");
        }

        if (cursor >= total) {
            if (bestCompact != null) {
                REMEMBERED_COMPACT.remove(settlement.id());
                return new SearchStep(StepKind.FOUND, bestCompact.cursorFound(), bestCompact.template(),
                        bestCompact.origin(), bestCompact.facing(), "ok_compact");
            }
            if (allowMultiChunkUnloadedPause && unloadedHits > 0) {
                return new SearchStep(StepKind.WAITING_FOR_CHUNKS, 0, null, null, null,
                        "waiting_for_chunks");
            }
            if (unloadedHits > visitedOffsets / 2) {
                return new SearchStep(StepKind.WAITING_FOR_CHUNKS, 0, null, null, null,
                        "waiting_for_chunks");
            }
            return new SearchStep(StepKind.EXHAUSTED, 0, null, null, null, formatSummary(counts));
        }
        return new SearchStep(StepKind.CONTINUE, cursor, null, null, null, formatSummary(counts));
    }

    private static List<JailTemplate> allBySize(List<JailTemplate> templates, JailTemplate.Size size,
                                                SettlementRecord.ElevationMode mode) {
        List<JailTemplate> list = new ArrayList<>();
        for (JailTemplate t : templates) {
            if (t.size() == size && (t.elevationMode() == mode
                    || mode == SettlementRecord.ElevationMode.SURFACE
                        && t.elevationMode() == SettlementRecord.ElevationMode.SURFACE)) {
                list.add(t);
            }
        }
        return list;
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
