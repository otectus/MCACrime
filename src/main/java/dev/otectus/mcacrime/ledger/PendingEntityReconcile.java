package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;

import javax.annotation.Nullable;
import java.util.Objects;
import java.util.UUID;

/**
 * Deferred entity-state reconciliation queued when an administrative case lifecycle change runs
 * while a player is offline or an NPC's chunk is unloaded (0.9.7).
 *
 * <p>Avoids mutating offline {@code playerdata/*.dat} behind loader capabilities/attachments and avoids
 * force-loading chunks. Applied once on login / chunk join before enforcement scans act.
 */
public record PendingEntityReconcile(
        UUID entityId,
        boolean playerEntity,
        long maxHeatDeduction,
        long heatFloor,
        boolean clearWantedIfNoActiveCases,
        @Nullable UUID releaseSentenceId,
        int maxRemainingSentenceTicks,
        boolean walkOutIfInJail,
        long createdAt,
        int revision) {

    public static final int NO_SENTENCE_CAP = -1;

    public PendingEntityReconcile {
        Objects.requireNonNull(entityId, "entityId");
        maxHeatDeduction = Math.max(0L, maxHeatDeduction);
        heatFloor = Math.max(0L, heatFloor);
        maxRemainingSentenceTicks = maxRemainingSentenceTicks < 0 ? NO_SENTENCE_CAP : maxRemainingSentenceTicks;
        createdAt = Math.max(0L, createdAt);
        revision = Math.max(0, revision);
    }

    /** Combines two sequential offline updates into one coherent pending reconcile. */
    public static PendingEntityReconcile merge(@Nullable PendingEntityReconcile existing,
                                               PendingEntityReconcile incoming) {
        if (existing == null) {
            return incoming;
        }
        long sumDeduction = existing.maxHeatDeduction + incoming.maxHeatDeduction;
        if (sumDeduction < 0L) {
            sumDeduction = Long.MAX_VALUE;
        }
        long minFloor = Math.min(existing.heatFloor, incoming.heatFloor);
        int mergedCap;
        if (existing.maxRemainingSentenceTicks == NO_SENTENCE_CAP) {
            mergedCap = incoming.maxRemainingSentenceTicks;
        } else if (incoming.maxRemainingSentenceTicks == NO_SENTENCE_CAP) {
            mergedCap = existing.maxRemainingSentenceTicks;
        } else {
            mergedCap = Math.min(existing.maxRemainingSentenceTicks, incoming.maxRemainingSentenceTicks);
        }
        UUID sentenceToRelease = incoming.releaseSentenceId != null
                ? incoming.releaseSentenceId : existing.releaseSentenceId;
        return new PendingEntityReconcile(
                incoming.entityId,
                existing.playerEntity || incoming.playerEntity,
                sumDeduction,
                minFloor,
                existing.clearWantedIfNoActiveCases || incoming.clearWantedIfNoActiveCases,
                sentenceToRelease,
                mergedCap,
                existing.walkOutIfInJail || incoming.walkOutIfInJail,
                incoming.createdAt,
                Math.max(existing.revision, incoming.revision) + 1);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("entityId", entityId);
        tag.putBoolean("playerEntity", playerEntity);
        if (maxHeatDeduction > 0L) tag.putLong("maxHeatDeduction", maxHeatDeduction);
        if (heatFloor > 0L) tag.putLong("heatFloor", heatFloor);
        if (clearWantedIfNoActiveCases) tag.putBoolean("clearWanted", true);
        if (releaseSentenceId != null) tag.putUUID("releaseSentenceId", releaseSentenceId);
        if (maxRemainingSentenceTicks >= 0) tag.putInt("maxRemainingTicks", maxRemainingSentenceTicks);
        if (walkOutIfInJail) tag.putBoolean("walkOut", true);
        tag.putLong("createdAt", createdAt);
        tag.putInt("revision", revision);
        return tag;
    }

    @Nullable
    public static PendingEntityReconcile load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("entityId")) {
            return null;
        }
        return new PendingEntityReconcile(
                tag.getUUID("entityId"),
                tag.getBoolean("playerEntity"),
                tag.getLong("maxHeatDeduction"),
                tag.getLong("heatFloor"),
                tag.getBoolean("clearWanted"),
                tag.hasUUID("releaseSentenceId") ? tag.getUUID("releaseSentenceId") : null,
                tag.contains("maxRemainingTicks") ? tag.getInt("maxRemainingTicks") : NO_SENTENCE_CAP,
                tag.getBoolean("walkOut"),
                tag.getLong("createdAt"),
                tag.getInt("revision"));
    }
}
