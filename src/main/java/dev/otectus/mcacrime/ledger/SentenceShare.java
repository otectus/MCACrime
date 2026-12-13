package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-case tick contribution breakdown for a multi-case custodial sentence (0.9.7).
 * Allows dismissing one case bound to a shared {@code sentenceId} without guessing how much
 * remaining sentence belongs to surviving cases.
 */
public record SentenceShare(UUID sentenceId, Map<UUID, Integer> caseTickShares, long createdAt) {

    public SentenceShare {
        Objects.requireNonNull(sentenceId, "sentenceId");
        Map<UUID, Integer> clean = new LinkedHashMap<>();
        if (caseTickShares != null) {
            caseTickShares.forEach((k, v) -> {
                if (k != null && v != null && v > 0) {
                    clean.put(k, v);
                }
            });
        }
        caseTickShares = Map.copyOf(clean);
        createdAt = Math.max(0L, createdAt);
    }

    public int shareFor(@Nullable UUID caseId) {
        if (caseId == null) {
            return 0;
        }
        return caseTickShares.getOrDefault(caseId, 0);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("sentenceId", sentenceId);
        tag.putLong("createdAt", createdAt);
        ListTag entries = new ListTag();
        caseTickShares.forEach((caseId, ticks) -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("caseId", caseId);
            row.putInt("ticks", ticks);
            entries.add(row);
        });
        tag.put("shares", entries);
        return tag;
    }

    @Nullable
    public static SentenceShare load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("sentenceId")) {
            return null;
        }
        Map<UUID, Integer> map = new LinkedHashMap<>();
        ListTag entries = tag.getList("shares", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag row = entries.getCompound(i);
            if (row.hasUUID("caseId") && row.getInt("ticks") > 0) {
                map.put(row.getUUID("caseId"), row.getInt("ticks"));
            }
        }
        return new SentenceShare(tag.getUUID("sentenceId"), map, tag.getLong("createdAt"));
    }
}
