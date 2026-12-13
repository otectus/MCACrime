package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Bounded administrative lifecycle audit entry stored in {@link CaseManagementStore} (0.9.7).
 * Restricted to permission 2+ inspection and server logs — never exposed to ordinary players.
 */
public record CaseAuditEntry(
        long auditId,
        long gameTime,
        long wallEpochSec,
        String actorKey,
        String actorName,
        String operation,
        String scope,
        List<UUID> caseIds,
        int affectedCount,
        int skippedCount,
        int releasedCount,
        int retainedHoldCount,
        int deferredCount,
        String reason) {

    public static final int MAX_LISTED_CASE_IDS = 64;

    public CaseAuditEntry {
        auditId = Math.max(1L, auditId);
        gameTime = Math.max(0L, gameTime);
        wallEpochSec = Math.max(0L, wallEpochSec);
        actorKey = clip(actorKey, 64);
        actorName = clip(actorName, 64);
        operation = Objects.requireNonNullElse(clip(operation, 48), "UNKNOWN");
        scope = clip(scope, 128);
        if (caseIds == null || caseIds.isEmpty()) {
            caseIds = List.of();
        } else {
            caseIds = List.copyOf(caseIds.size() > MAX_LISTED_CASE_IDS
                    ? caseIds.subList(0, MAX_LISTED_CASE_IDS) : caseIds);
        }
        affectedCount = Math.max(0, affectedCount);
        skippedCount = Math.max(0, skippedCount);
        releasedCount = Math.max(0, releasedCount);
        retainedHoldCount = Math.max(0, retainedHoldCount);
        deferredCount = Math.max(0, deferredCount);
        reason = clip(reason, 160);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("auditId", auditId);
        tag.putLong("gameTime", gameTime);
        tag.putLong("wallEpochSec", wallEpochSec);
        tag.putString("actorKey", actorKey);
        tag.putString("actorName", actorName);
        tag.putString("operation", operation);
        tag.putString("scope", scope);
        if (!caseIds.isEmpty()) {
            ListTag ids = new ListTag();
            caseIds.forEach(id -> ids.add(NbtUtils.createUUID(id)));
            tag.put("caseIds", ids);
        }
        tag.putInt("affected", affectedCount);
        tag.putInt("skipped", skippedCount);
        tag.putInt("released", releasedCount);
        tag.putInt("retainedHolds", retainedHoldCount);
        tag.putInt("deferred", deferredCount);
        if (!reason.isEmpty()) tag.putString("reason", reason);
        return tag;
    }

    @Nullable
    public static CaseAuditEntry load(@Nullable CompoundTag tag) {
        if (tag == null || tag.getLong("auditId") <= 0L || tag.getString("operation").isBlank()) {
            return null;
        }
        List<UUID> ids = new ArrayList<>();
        if (tag.contains("caseIds", Tag.TAG_LIST)) {
            ListTag list = tag.getList("caseIds", Tag.TAG_INT_ARRAY);
            for (int i = 0; i < list.size() && ids.size() < MAX_LISTED_CASE_IDS; i++) {
                try {
                    ids.add(NbtUtils.loadUUID(list.get(i)));
                } catch (RuntimeException ignored) {
                    // skip malformed entry in audit id list
                }
            }
        }
        return new CaseAuditEntry(
                tag.getLong("auditId"),
                tag.getLong("gameTime"),
                tag.getLong("wallEpochSec"),
                tag.getString("actorKey"),
                tag.getString("actorName"),
                tag.getString("operation"),
                tag.getString("scope"),
                ids,
                tag.getInt("affected"),
                tag.getInt("skipped"),
                tag.getInt("released"),
                tag.getInt("retainedHolds"),
                tag.getInt("deferred"),
                tag.getString("reason"));
    }

    private static String clip(@Nullable String raw, int max) {
        if (raw == null) {
            return "";
        }
        String clean = raw.replaceAll("\\p{Cntrl}", " ").strip();
        return clean.length() <= max ? clean : clean.substring(0, max);
    }
}
