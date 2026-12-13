package dev.otectus.mcacrime.ransom;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One ransom demand (spec §8.5): who is held, by whom, who pays (null for the village fallback), the tier,
 * the amount, and the lifecycle status. Pure data + NBT so it round-trips in unit tests; {@link #load} of a
 * partial tag never throws.
 */
public final class RansomState {

    /** Next prioritized candidate waiting behind the active payer. */
    public record CandidateEntry(@Nullable UUID uuid, PayerTier tier, boolean npc, String name) {
        public CandidateEntry {
            tier = tier == null ? PayerTier.VILLAGE_AUTHORITY : tier;
            name = name == null ? "" : name;
        }

        public CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            if (uuid != null) {
                tag.putUUID("uuid", uuid);
            }
            tag.putString("tier", tier.name());
            tag.putBoolean("npc", npc);
            if (!name.isEmpty()) {
                tag.putString("name", name);
            }
            return tag;
        }

        public static CandidateEntry load(CompoundTag tag) {
            UUID id = tag.hasUUID("uuid") ? tag.getUUID("uuid") : null;
            PayerTier parsedTier = PayerTier.parse(tag.getString("tier"));
            boolean isNpc = tag.getBoolean("npc");
            String candidateName = tag.getString("name");
            return new CandidateEntry(id, parsedTier, isNpc, candidateName);
        }
    }

    private UUID demandId;
    private UUID victim;
    private UUID captor;
    @Nullable
    private UUID payer;
    private PayerTier tier = PayerTier.VILLAGE_AUTHORITY;
    private long amount;
    private long openedAtGameTime;
    private long expiresAtGameTime;
    private RansomStatus status = RansomStatus.OPEN;

    // 0.9.7 additive fields for NPC-captor encounters & candidate fallback queues
    private boolean npcCaptor;
    private boolean payerIsNpc;
    @Nullable
    private UUID episodeId;
    @Nullable
    private UUID custodyId;
    private String payerName = "";
    private long respondAtGameTime;
    private long candidateDeadlineGameTime;
    private final List<CandidateEntry> remainingQueue = new ArrayList<>();

    public RansomState() {
    }

    public RansomState(UUID demandId, UUID victim, UUID captor, @Nullable UUID payer, PayerTier tier,
                       long amount, long openedAtGameTime, long expiresAtGameTime) {
        this.demandId = demandId;
        this.victim = victim;
        this.captor = captor;
        this.payer = payer;
        this.tier = tier;
        this.amount = amount;
        this.openedAtGameTime = openedAtGameTime;
        this.expiresAtGameTime = expiresAtGameTime;
    }

    public RansomState configureNpcEncounter(@Nullable UUID episodeId, @Nullable UUID custodyId,
                                             boolean payerIsNpc, @Nullable String payerName,
                                             long respondAtGameTime, long candidateDeadlineGameTime,
                                             @Nullable List<CandidateEntry> queue) {
        this.npcCaptor = true;
        this.episodeId = episodeId;
        this.custodyId = custodyId;
        this.payerIsNpc = payerIsNpc;
        this.payerName = payerName == null ? "" : payerName;
        this.respondAtGameTime = Math.max(0L, respondAtGameTime);
        this.candidateDeadlineGameTime = Math.max(0L, candidateDeadlineGameTime);
        this.remainingQueue.clear();
        if (queue != null && !queue.isEmpty()) {
            this.remainingQueue.addAll(queue);
        }
        return this;
    }

    /** Advances to the next queued candidate, updating active payer metadata. */
    public boolean advanceToNextCandidate(long nextAmount, long respondAt, long candidateDeadline) {
        if (remainingQueue.isEmpty()) {
            return false;
        }
        CandidateEntry next = remainingQueue.remove(0);
        this.payer = next.uuid();
        this.tier = next.tier();
        this.payerIsNpc = next.npc();
        this.payerName = next.name();
        this.amount = Math.max(0L, nextAmount);
        this.respondAtGameTime = Math.max(0L, respondAt);
        this.candidateDeadlineGameTime = Math.max(0L, candidateDeadline);
        this.status = RansomStatus.OPEN;
        return true;
    }

    public UUID getDemandId() {
        return demandId;
    }

    public UUID getVictim() {
        return victim;
    }

    public UUID getCaptor() {
        return captor;
    }

    @Nullable
    public UUID getPayer() {
        return payer;
    }

    public PayerTier getTier() {
        return tier;
    }

    public long getAmount() {
        return amount;
    }

    public long getOpenedAtGameTime() {
        return openedAtGameTime;
    }

    public long getExpiresAtGameTime() {
        return expiresAtGameTime;
    }

    public RansomStatus getStatus() {
        return status;
    }

    public void setStatus(RansomStatus status) {
        this.status = status;
    }

    public boolean isNpcCaptor() {
        return npcCaptor;
    }

    public boolean isPayerNpc() {
        return payerIsNpc;
    }

    @Nullable
    public UUID getEpisodeId() {
        return episodeId;
    }

    @Nullable
    public UUID getCustodyId() {
        return custodyId;
    }

    public String getPayerName() {
        return payerName;
    }

    public long getRespondAtGameTime() {
        return respondAtGameTime;
    }

    public long getCandidateDeadlineGameTime() {
        return candidateDeadlineGameTime;
    }

    public List<CandidateEntry> getRemainingQueue() {
        return List.copyOf(remainingQueue);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        if (demandId != null) {
            tag.putUUID("id", demandId);
        }
        if (victim != null) {
            tag.putUUID("victim", victim);
        }
        if (captor != null) {
            tag.putUUID("captor", captor);
        }
        if (payer != null) {
            tag.putUUID("payer", payer);
        }
        tag.putString("tier", tier.name());
        tag.putLong("amount", amount);
        tag.putLong("opened", openedAtGameTime);
        tag.putLong("expires", expiresAtGameTime);
        tag.putString("status", status.name());
        if (npcCaptor) {
            tag.putBoolean("npcCaptor", true);
        }
        if (payerIsNpc) {
            tag.putBoolean("payerIsNpc", true);
        }
        if (episodeId != null) {
            tag.putUUID("episodeId", episodeId);
        }
        if (custodyId != null) {
            tag.putUUID("custodyId", custodyId);
        }
        if (!payerName.isEmpty()) {
            tag.putString("payerName", payerName);
        }
        if (respondAtGameTime > 0L) {
            tag.putLong("respondAt", respondAtGameTime);
        }
        if (candidateDeadlineGameTime > 0L) {
            tag.putLong("candidateDeadline", candidateDeadlineGameTime);
        }
        if (!remainingQueue.isEmpty()) {
            ListTag queueTag = new ListTag();
            for (CandidateEntry entry : remainingQueue) {
                queueTag.add(entry.save());
            }
            tag.put("remainingQueue", queueTag);
        }
        return tag;
    }

    public static RansomState load(CompoundTag tag) {
        RansomState s = new RansomState();
        s.demandId = tag.hasUUID("id") ? tag.getUUID("id") : null;
        s.victim = tag.hasUUID("victim") ? tag.getUUID("victim") : null;
        s.captor = tag.hasUUID("captor") ? tag.getUUID("captor") : null;
        s.payer = tag.hasUUID("payer") ? tag.getUUID("payer") : null;
        s.tier = PayerTier.parse(tag.getString("tier"));
        s.amount = tag.getLong("amount");
        s.openedAtGameTime = tag.getLong("opened");
        s.expiresAtGameTime = tag.getLong("expires");
        s.status = RansomStatus.parse(tag.getString("status"));
        s.npcCaptor = tag.getBoolean("npcCaptor");
        s.payerIsNpc = tag.getBoolean("payerIsNpc");
        s.episodeId = tag.hasUUID("episodeId") ? tag.getUUID("episodeId") : null;
        s.custodyId = tag.hasUUID("custodyId") ? tag.getUUID("custodyId") : null;
        s.payerName = tag.getString("payerName");
        s.respondAtGameTime = Math.max(0L, tag.getLong("respondAt"));
        s.candidateDeadlineGameTime = Math.max(0L, tag.getLong("candidateDeadline"));
        if (tag.contains("remainingQueue", Tag.TAG_LIST)) {
            ListTag queueTag = tag.getList("remainingQueue", Tag.TAG_COMPOUND);
            for (int i = 0; i < queueTag.size(); i++) {
                s.remainingQueue.add(CandidateEntry.load(queueTag.getCompound(i)));
            }
        }
        return s;
    }
}
