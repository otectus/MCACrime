package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.UUID;

/**
 * Durable dimension-scoped record for a discovered settlement (0.9.7).
 *
 * <p>Decouples village discovery from immediate MCA registration and transient commissioning retries. A
 * settlement identified from a verified worldgen structure start keeps its stable {@link #id} across reloads,
 * chunk boundaries and MCA ID renumbering, and reconciles with MCA jurisdictions without merging distinct
 * neighboring towns.
 */
public record SettlementRecord(
        String id,
        ResourceLocation dimension,
        @Nullable ResourceLocation structureId,
        @Nullable ResourceLocation structureTypeId,
        String providerId,
        String styleId,
        ElevationMode elevationMode,
        boolean abandoned,
        boolean intakeDeferred,
        @Nullable ChunkPos startChunk,
        BlockPos boundsMin,
        BlockPos boundsMax,
        BlockPos center,
        int linkedMcaVillageId,
        String mcaVillageName,
        Status status,
        String pendingReason,
        long nextRetryTick,
        int attemptCount,
        int searchCursor,
        @Nullable UUID jailId,
        long firstSeenTick,
        long lastSeenTick) {

    /** Vertical placement model selected from the structure provider and terrain context. */
    public enum ElevationMode {
        SURFACE, WATERFRONT, SKY, CAVE, END;

        public static ElevationMode parse(String raw) {
            for (ElevationMode mode : values()) {
                if (mode.name().equalsIgnoreCase(raw)) {
                    return mode;
                }
            }
            return SURFACE;
        }
    }

    /** Lifecycle state of jail provisioning for one settlement. */
    public enum Status {
        PENDING,
        COMMISSIONED,
        ADOPTED,
        DEFERRED_ABANDONED,
        FAILED_NO_SITE,
        DEMOLISHED,
        EXCLUDED;

        public static Status parse(String raw) {
            for (Status s : values()) {
                if (s.name().equalsIgnoreCase(raw)) {
                    return s;
                }
            }
            return PENDING;
        }

        public boolean terminal() {
            return this == COMMISSIONED || this == ADOPTED || this == DEMOLISHED || this == EXCLUDED;
        }
    }

    public SettlementRecord {
        providerId = providerId == null ? "unknown" : providerId;
        styleId = styleId == null ? "plains" : styleId;
        elevationMode = elevationMode == null ? ElevationMode.SURFACE : elevationMode;
        boundsMin = boundsMin == null ? BlockPos.ZERO : boundsMin.immutable();
        boundsMax = boundsMax == null ? BlockPos.ZERO : boundsMax.immutable();
        center = center == null ? BlockPos.ZERO : center.immutable();
        mcaVillageName = mcaVillageName == null ? "" : mcaVillageName;
        status = status == null ? Status.PENDING : status;
        pendingReason = pendingReason == null ? "" : pendingReason;
        attemptCount = Math.max(0, attemptCount);
        searchCursor = Math.max(0, searchCursor);
    }

    public static String structureKey(ResourceLocation dimension, ResourceLocation structureId, ChunkPos start) {
        return "struct:" + dimension + "|" + structureId + "|" + start.x + "," + start.z;
    }

    public static String mcaKey(ResourceLocation dimension, int villageId) {
        return "mca:" + dimension + "|" + villageId;
    }

    public boolean isStructureBacked() {
        return startChunk != null && structureId != null;
    }

    public boolean containsXZ(BlockPos pos, int margin) {
        return pos.getX() >= boundsMin.getX() - margin && pos.getX() <= boundsMax.getX() + margin
                && pos.getZ() >= boundsMin.getZ() - margin && pos.getZ() <= boundsMax.getZ() + margin;
    }

    public SettlementRecord withMcaLink(int mcaVillageId, String villageName, boolean nowLive, long now) {
        boolean nextDeferred = abandoned && !nowLive;
        Status nextStatus = status;
        String nextReason = pendingReason;
        if (nextDeferred && status == Status.PENDING) {
            nextStatus = Status.DEFERRED_ABANDONED;
            nextReason = "abandoned_deferred";
        } else if (!nextDeferred && status == Status.DEFERRED_ABANDONED) {
            nextStatus = jailId != null ? Status.COMMISSIONED : Status.PENDING;
            nextReason = jailId != null ? "none" : "ready";
        }
        return new SettlementRecord(id, dimension, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, nextDeferred, startChunk, boundsMin, boundsMax, center,
                mcaVillageId >= 0 ? mcaVillageId : linkedMcaVillageId,
                villageName != null && !villageName.isEmpty() ? villageName : mcaVillageName,
                nextStatus, nextReason, nextRetryTick, attemptCount, searchCursor, jailId, firstSeenTick, now);
    }

    public SettlementRecord withSearchProgress(int nextCursor, long retryAt, String reason,
                                               Status nextStatus, long now) {
        return new SettlementRecord(id, dimension, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, intakeDeferred, startChunk, boundsMin, boundsMax, center,
                linkedMcaVillageId, mcaVillageName, nextStatus, reason, retryAt,
                attemptCount + 1, nextCursor, jailId, firstSeenTick, now);
    }

    public SettlementRecord withJail(UUID assignedJailId, Status nextStatus, long now) {
        return new SettlementRecord(id, dimension, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, intakeDeferred, startChunk, boundsMin, boundsMax, center,
                linkedMcaVillageId, mcaVillageName, nextStatus, "none", 0L, attemptCount, searchCursor,
                assignedJailId, firstSeenTick, now);
    }

    public SettlementRecord withStatus(Status nextStatus, String reason, long retryAt, long now) {
        return new SettlementRecord(id, dimension, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, intakeDeferred, startChunk, boundsMin, boundsMax, center,
                linkedMcaVillageId, mcaVillageName, nextStatus, reason, retryAt, attemptCount, searchCursor,
                jailId, firstSeenTick, now);
    }

    public SettlementRecord withBoundsAndCenter(BlockPos nextMin, BlockPos nextMax, BlockPos nextCenter, long now) {
        return new SettlementRecord(id, dimension, structureId, structureTypeId, providerId, styleId,
                elevationMode, abandoned, intakeDeferred, startChunk, nextMin, nextMax, nextCenter,
                linkedMcaVillageId, mcaVillageName, status, pendingReason, nextRetryTick, attemptCount,
                searchCursor, jailId, firstSeenTick, now);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putString("dimension", dimension.toString());
        if (structureId != null) {
            tag.putString("structure", structureId.toString());
        }
        if (structureTypeId != null) {
            tag.putString("structureType", structureTypeId.toString());
        }
        tag.putString("provider", providerId);
        tag.putString("style", styleId);
        tag.putString("elevation", elevationMode.name().toLowerCase(Locale.ROOT));
        tag.putBoolean("abandoned", abandoned);
        tag.putBoolean("intakeDeferred", intakeDeferred);
        if (startChunk != null) {
            tag.putInt("chunkX", startChunk.x);
            tag.putInt("chunkZ", startChunk.z);
        }
        tag.put("min", dev.otectus.mcacrime.util.BlockPosNbt.write(boundsMin));
        tag.put("max", dev.otectus.mcacrime.util.BlockPosNbt.write(boundsMax));
        tag.put("center", dev.otectus.mcacrime.util.BlockPosNbt.write(center));
        tag.putInt("mcaVillage", linkedMcaVillageId);
        tag.putString("mcaName", mcaVillageName);
        tag.putString("status", status.name().toLowerCase(Locale.ROOT));
        tag.putString("reason", pendingReason);
        tag.putLong("nextRetry", nextRetryTick);
        tag.putInt("attempts", attemptCount);
        tag.putInt("cursor", searchCursor);
        if (jailId != null) {
            tag.putUUID("jail", jailId);
        }
        tag.putLong("firstSeen", firstSeenTick);
        tag.putLong("lastSeen", lastSeenTick);
        return tag;
    }

    @Nullable
    public static SettlementRecord load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.contains("id") || !tag.contains("dimension")) {
            return null;
        }
        String id = tag.getString("id");
        ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
        if (id.isEmpty() || dim == null) {
            return null;
        }
        ResourceLocation struct = tag.contains("structure") ? ResourceLocation.tryParse(tag.getString("structure")) : null;
        ResourceLocation stype = tag.contains("structureType")
                ? ResourceLocation.tryParse(tag.getString("structureType"))
                : null;
        ChunkPos start = tag.contains("chunkX") && tag.contains("chunkZ")
                ? new ChunkPos(tag.getInt("chunkX"), tag.getInt("chunkZ"))
                : null;
        return new SettlementRecord(
                id,
                dim,
                struct,
                stype,
                tag.getString("provider"),
                tag.getString("style"),
                ElevationMode.parse(tag.getString("elevation")),
                tag.getBoolean("abandoned"),
                tag.getBoolean("intakeDeferred"),
                start,
                dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "min"),
                dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "max"),
                dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "center"),
                tag.contains("mcaVillage") ? tag.getInt("mcaVillage") : -1,
                tag.getString("mcaName"),
                Status.parse(tag.getString("status")),
                tag.getString("reason"),
                Math.max(0L, tag.getLong("nextRetry")),
                tag.getInt("attempts"),
                tag.getInt("cursor"),
                tag.hasUUID("jail") ? tag.getUUID("jail") : null,
                tag.getLong("firstSeen"),
                tag.getLong("lastSeen"));
    }
}
