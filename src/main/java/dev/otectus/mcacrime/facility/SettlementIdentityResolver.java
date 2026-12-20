package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Reconciles worldgen structure starts with MCA village jurisdictions without conflating distinct towns (0.9.7).
 *
 * <p>Two distinct structure starts never collapse into one settlement even when close together. Meanwhile a pure
 * player-founded MCA village (with no structure start covering its center) receives its own {@code mca:}
 * settlement record, and existing settlements link cleanly when MCA assigns or updates village IDs.
 */
public final class SettlementIdentityResolver {

    /** Margin in XZ blocks when matching an MCA village center to an existing structure bounding box. */
    private static final int STRUCTURE_MCA_MATCH_MARGIN = 24;
    /** Minimum radius if matching two non-overlapping MCA-only records or updating legacy village keys. */
    private static final double MCA_REUSE_RADIUS_SQ = 36.0D * 36.0D;

    private SettlementIdentityResolver() {
    }

    public static SettlementRecord registerOrUpdateStructure(
            PermanentJailStore store,
            ResourceLocation dim,
            ResourceLocation structureId,
            @Nullable ResourceLocation structureTypeId,
            String providerId,
            String styleId,
            SettlementRecord.ElevationMode elevationMode,
            boolean abandoned,
            boolean excluded,
            ChunkPos startChunk,
            BlockPos min,
            BlockPos max,
            BlockPos center,
            long now) {
        return registerOrUpdateStructure(store, dim, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, excluded, null, startChunk, min, max, center, now);
    }

    public static SettlementRecord registerOrUpdateStructure(
            PermanentJailStore store,
            ResourceLocation dim,
            ResourceLocation structureId,
            @Nullable ResourceLocation structureTypeId,
            String providerId,
            String styleId,
            SettlementRecord.ElevationMode elevationMode,
            boolean abandoned,
            boolean excluded,
            @Nullable String exclusionReason,
            ChunkPos startChunk,
            BlockPos min,
            BlockPos max,
            BlockPos center,
            long now) {
        String key = SettlementRecord.structureKey(dim, structureId, startChunk);
        SettlementRecord existing = store.settlement(key);
        String resolvedExcludeReason = exclusionReason != null && !exclusionReason.isEmpty()
                ? exclusionReason : "excluded_by_rule";
        if (existing != null) {
            BlockPos unionMin = new BlockPos(
                    Math.min(existing.boundsMin().getX(), min.getX()),
                    Math.min(existing.boundsMin().getY(), min.getY()),
                    Math.min(existing.boundsMin().getZ(), min.getZ()));
            BlockPos unionMax = new BlockPos(
                    Math.max(existing.boundsMax().getX(), max.getX()),
                    Math.max(existing.boundsMax().getY(), max.getY()),
                    Math.max(existing.boundsMax().getZ(), max.getZ()));
            boolean dirty = false;
            if (!unionMin.equals(existing.boundsMin()) || !unionMax.equals(existing.boundsMax())) {
                existing = existing.withBoundsAndCenter(unionMin, unionMax, existing.center(), now);
                dirty = true;
            }
            // Update exclusion state for non-built settlements when rules or lists change, preserving existing jails.
            if (excluded && existing.jailId() == null
                    && existing.status() != SettlementRecord.Status.COMMISSIONED
                    && existing.status() != SettlementRecord.Status.ADOPTED
                    && existing.status() != SettlementRecord.Status.DEMOLISHED
                    && (existing.status() != SettlementRecord.Status.EXCLUDED
                        || !resolvedExcludeReason.equals(existing.pendingReason()))) {
                existing = existing.withStatus(SettlementRecord.Status.EXCLUDED, resolvedExcludeReason, 0L, now);
                dirty = true;
            } else if (!excluded && existing.status() == SettlementRecord.Status.EXCLUDED && existing.jailId() == null) {
                SettlementRecord.Status reopened = existing.intakeDeferred()
                        ? SettlementRecord.Status.DEFERRED_ABANDONED
                        : SettlementRecord.Status.PENDING;
                existing = existing.withStatus(reopened, reopened == SettlementRecord.Status.DEFERRED_ABANDONED
                        ? "abandoned_deferred" : "reopened", now, now);
                dirty = true;
            }
            if (dirty) {
                store.putSettlement(existing);
            }
            return existing;
        }
        SettlementRecord.Status initialStatus = excluded
                ? SettlementRecord.Status.EXCLUDED
                : (abandoned ? SettlementRecord.Status.DEFERRED_ABANDONED : SettlementRecord.Status.PENDING);
        String reason = excluded
                ? resolvedExcludeReason
                : (abandoned ? "abandoned_deferred" : "discovered");
        SettlementRecord record = new SettlementRecord(
                key, dim, structureId, structureTypeId, providerId, styleId, elevationMode,
                abandoned, abandoned, startChunk, min, max, center, -1, "", initialStatus, reason,
                0L, 0, 0, null, now, now);
        // Adopt any already-registered legacy jail at the exact same location if present.
        PermanentJail existingJail = findMatchingLegacyJail(store, dim, min, max, center);
        if (existingJail != null) {
            record = record.withJail(existingJail.id(),
                    existingJail.origin() == PermanentJail.Origin.MCA_PRISON
                            ? SettlementRecord.Status.ADOPTED
                            : SettlementRecord.Status.COMMISSIONED,
                    now);
            if (!existingJail.settlementId().equals(record.id())) {
                store.put(existingJail.withSettlementMetadata(record.id(), record.styleId(),
                        existingJail.templateId(), abandoned, abandoned));
            }
        }
        store.putSettlement(record);
        return record;
    }

    /**
     * Reconciles all loaded MCA villages in {@code level} against known settlement records:
     * links existing structure settlements that contain the MCA center, and registers established MCA-only
     * player settlements (requiring real village with >= 1 buildings and >= 3 residents).
     */
    public static void reconcileMcaVillages(ServerLevel level, PermanentJailStore store, long now) {
        if (!McaHandles.villageGeometryAvailable()) {
            return;
        }
        ResourceLocation dim = level.dimension().location();
        List<SettlementRecord> existingInDim = store.settlementsIn(dim);
        for (Object village : McaHandles.villagesIn(level)) {
            if (!McaHandles.isRealVillage(village)) {
                continue;
            }
            int mcaId = McaHandles.villageIdOf(village);
            if (mcaId < 0) {
                continue;
            }
            BlockPos mcaCenter = McaHandles.villageCenter(village).orElse(null);
            if (mcaCenter == null) {
                continue;
            }
            int pop = McaHandles.villagePopulation(village);
            List<McaHandles.BuildingView> buildings = McaHandles.villageBuildings(village);
            boolean established = pop >= 3 || (!buildings.isEmpty() && pop >= 2);
            String mcaName = McaHandles.villageName(level, mcaId).orElse("");

            // First see if an existing settlement already links to this MCA ID or contains the MCA center.
            SettlementRecord matched = findBestMatch(existingInDim, mcaId, mcaCenter);
            if (matched != null) {
                // A shifted centre cannot silently transfer a linked prison to another mayor.
                if (matched.linkedMcaVillageId() != mcaId && store.jailsIn(dim).stream().anyMatch(j ->
                        (matched.id().equals(j.settlementId()) || j.id().equals(matched.jailId()))
                        && j.villageId() >= 0 && j.villageId() != mcaId)) continue;
                boolean nowLive = pop >= 1;
                boolean changed = matched.linkedMcaVillageId() != mcaId
                        || (matched.intakeDeferred() && nowLive)
                        || (!mcaName.isEmpty() && !mcaName.equals(matched.mcaVillageName()));
                if (changed) {
                    SettlementRecord updated = matched.withMcaLink(mcaId, mcaName, nowLive, now);
                    store.putSettlement(updated);
                    if (updated.jailId() != null) {
                        PermanentJail jail = store.jail(updated.jailId());
                        if (jail != null && (jail.villageId() != mcaId || jail.intakeDeferred() != updated.intakeDeferred())) {
                            store.put(jail.withVillageId(mcaId).withSettlementMetadata(
                                    updated.id(), updated.styleId(), jail.templateId(),
                                    updated.abandoned(), updated.intakeDeferred()));
                        }
                    }
                }
                continue;
            }

            // Never create an MCA-only settlement for a bare bell/bed without real residents & buildings.
            if (!established) {
                continue;
            }

            // Before treating this MCA village as structureless, probe loaded chunks around its center for
            // worldgen structure starts that may already be loaded (e.g. upgraded worlds or reloaded rules).
            if (probeLoadedStructureStartsNear(level, store, mcaCenter, now)) {
                existingInDim = store.settlementsIn(dim);
                SettlementRecord lateMatch = findBestMatch(existingInDim, mcaId, mcaCenter);
                if (lateMatch != null) {
                    SettlementRecord updated = lateMatch.withMcaLink(mcaId, mcaName, pop >= 1, now);
                    store.putSettlement(updated);
                    continue;
                }
            }
            // If surrounding chunks are not yet loaded, defer minting a structureless record until provenance is clear.
            if (!areNeighborhoodChunksLoaded(level, mcaCenter, 2)) {
                continue;
            }

            // Player-founded or legacy MCA settlement without a discovered worldgen structure start.
            String mcaKey = SettlementRecord.mcaKey(dim, mcaId);
            SettlementRecord created = store.settlement(mcaKey);
            if (created == null) {
                BlockPos min = mcaCenter.offset(-32, -8, -32);
                BlockPos max = mcaCenter.offset(32, 16, 32);
                String style = inferBiomeStyle(level, mcaCenter);
                SettlementRecord.ElevationMode elev = style.equals("end")
                        ? SettlementRecord.ElevationMode.END
                        : SettlementRecord.ElevationMode.SURFACE;
                PermanentJail legacyJail = findMatchingLegacyJailByVillageId(store, dim, mcaId);
                VillageSelectionFilter.Decision selection = VillageSelectionFilter.active().evaluate(null, null);
                SettlementRecord.Status status = legacyJail != null
                        ? (legacyJail.origin() == PermanentJail.Origin.MCA_PRISON
                            ? SettlementRecord.Status.ADOPTED
                            : SettlementRecord.Status.COMMISSIONED)
                        : (!selection.allowed() ? SettlementRecord.Status.EXCLUDED : SettlementRecord.Status.PENDING);
                String initialReason = legacyJail != null ? "none"
                        : (!selection.allowed() ? selection.reason() : "discovered");
                created = new SettlementRecord(
                        mcaKey, dim, null, null, "mca_native", style, elev,
                        false, false, null, min, max, mcaCenter, mcaId, mcaName,
                        status, initialReason, 0L, 0, 0,
                        legacyJail != null ? legacyJail.id() : null, now, now);
                store.putSettlement(created);
                existingInDim.add(created);
            }
        }
    }

    private static boolean areNeighborhoodChunksLoaded(ServerLevel level, BlockPos center, int chunkRadius) {
        int cx = center.getX() >> 4;
        int cz = center.getZ() >> 4;
        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                if (!level.hasChunk(cx + dx, cz + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Inspects already-loaded chunks near {@code center} for structure starts without force-loading chunks. */
    public static boolean probeLoadedStructureStartsNear(ServerLevel level, PermanentJailStore store,
                                                         BlockPos center, long now) {
        if (!store.hasSettlementCapacity()) {
            return false;
        }
        Registry<Structure> structReg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        int cx = center.getX() >> 4;
        int cz = center.getZ() >> 4;
        int before = store.settlementsIn(level.dimension().location()).size();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                if (!level.hasChunk(cx + dx, cz + dz)) {
                    continue;
                }
                ChunkAccess chunk = level.getChunk(cx + dx, cz + dz);
                for (Map.Entry<Structure, StructureStart> entry : chunk.getAllStarts().entrySet()) {
                    StructureStart start = entry.getValue();
                    if (start != null && start.isValid() && !start.getPieces().isEmpty()) {
                        VillageDiscoveryHandler.inspectStart(level, store, structReg, entry.getKey(), start, now);
                    }
                }
                for (Map.Entry<Structure, it.unimi.dsi.fastutil.longs.LongSet> refEntry : chunk.getAllReferences().entrySet()) {
                    for (long packed : refEntry.getValue()) {
                        ChunkPos startPos = new ChunkPos(packed);
                        if (!level.hasChunk(startPos.x, startPos.z)) {
                            continue;
                        }
                        StructureStart start = level.getChunk(startPos.x, startPos.z).getStartForStructure(refEntry.getKey());
                        if (start != null && start.isValid() && !start.getPieces().isEmpty()) {
                            VillageDiscoveryHandler.inspectStart(level, store, structReg, refEntry.getKey(), start, now);
                        }
                    }
                }
            }
        }
        return store.settlementsIn(level.dimension().location()).size() > before;
    }

    public static Optional<SettlementRecord> resolveForPosition(ServerLevel level, PermanentJailStore store, BlockPos pos) {
        return resolveForPosition(level, store, pos, false);
    }

    public static Optional<SettlementRecord> resolveForPosition(ServerLevel level, PermanentJailStore store,
                                                                BlockPos pos, boolean includeExcluded) {
        ResourceLocation dim = level.dimension().location();
        SettlementRecord best = null;
        double bestDist = Double.MAX_VALUE;
        for (SettlementRecord rec : store.settlementsIn(dim)) {
            if (!includeExcluded && rec.status() == SettlementRecord.Status.EXCLUDED && rec.jailId() == null) {
                continue;
            }
            if (rec.containsXZ(pos, 16)) {
                double d = rec.center().distSqr(pos);
                if (d < bestDist) {
                    bestDist = d;
                    best = rec;
                }
            }
        }
        if (best != null) {
            return Optional.of(best);
        }
        OptionalInt mca = McaHandles.villageAt(level, pos);
        if (mca.isEmpty()) {
            mca = McaHandles.nearestVillageId(level, pos, 64);
        }
        if (mca.isPresent()) {
            int id = mca.getAsInt();
            for (SettlementRecord rec : store.settlementsIn(dim)) {
                if (rec.linkedMcaVillageId() == id
                        && (includeExcluded || rec.status() != SettlementRecord.Status.EXCLUDED || rec.jailId() != null)) {
                    return Optional.of(rec);
                }
            }
        }
        return Optional.empty();
    }

    @Nullable
    private static SettlementRecord findBestMatch(List<SettlementRecord> candidates, int mcaId, BlockPos center) {
        for (SettlementRecord rec : candidates) {
            if (rec.linkedMcaVillageId() == mcaId && rec.id().startsWith("struct:")) {
                return rec;
            }
        }
        SettlementRecord bestStruct = null;
        double bestDist = Double.MAX_VALUE;
        for (SettlementRecord rec : candidates) {
            if (rec.isStructureBacked() && rec.containsXZ(center, STRUCTURE_MCA_MATCH_MARGIN)) {
                double d = rec.center().distSqr(center);
                if (d < bestDist) {
                    bestDist = d;
                    bestStruct = rec;
                }
            }
        }
        if (bestStruct != null) {
            return bestStruct;
        }
        for (SettlementRecord rec : candidates) {
            if (rec.linkedMcaVillageId() == mcaId || (!rec.isStructureBacked() && rec.center().distSqr(center) <= MCA_REUSE_RADIUS_SQ)) {
                return rec;
            }
        }
        return null;
    }

    @Nullable
    private static PermanentJail findMatchingLegacyJail(PermanentJailStore store, ResourceLocation dim,
                                                      BlockPos min, BlockPos max, BlockPos center) {
        for (PermanentJail jail : store.jailsIn(dim)) {
            if (jail.state() == PermanentJail.State.RETIRED) {
                continue;
            }
            if (jail.entrance().getX() >= min.getX() - 32 && jail.entrance().getX() <= max.getX() + 32
                    && jail.entrance().getZ() >= min.getZ() - 32 && jail.entrance().getZ() <= max.getZ() + 32) {
                return jail;
            }
        }
        return null;
    }

    @Nullable
    private static PermanentJail findMatchingLegacyJailByVillageId(PermanentJailStore store, ResourceLocation dim, int mcaId) {
        for (PermanentJail jail : store.jailsIn(dim)) {
            if (jail.state() != PermanentJail.State.RETIRED && jail.villageId() == mcaId) {
                return jail;
            }
        }
        return null;
    }

    public static String inferBiomeStyle(ServerLevel level, BlockPos pos) {
        ResourceLocation dim = level.dimension().location();
        if (dim.getPath().contains("the_end")) {
            return "end";
        }
        if (!level.isLoaded(pos)) {
            return "plains";
        }
        String biomePath = level.getBiome(pos).unwrapKey()
                .map(k -> k.location().getPath())
                .orElse("plains");
        if (biomePath.contains("desert") || biomePath.contains("badlands")) {
            return "desert";
        }
        if (biomePath.contains("savanna")) {
            return "savanna";
        }
        if (biomePath.contains("snow") || biomePath.contains("frozen") || biomePath.contains("ice")
                || biomePath.contains("grove") || biomePath.contains("peaks")) {
            return "snowy";
        }
        if (biomePath.contains("taiga") || biomePath.contains("spruce")) {
            return "taiga";
        }
        if (biomePath.contains("jungle") || biomePath.contains("bamboo")) {
            return "jungle";
        }
        if (biomePath.contains("swamp") || biomePath.contains("mangrove")) {
            return "swamp";
        }
        if (biomePath.contains("cherry")) {
            return "cherry";
        }
        return "plains";
    }
}
