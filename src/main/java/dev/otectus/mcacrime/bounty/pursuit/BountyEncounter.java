package dev.otectus.mcacrime.bounty.pursuit;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * One durable bounty-guard pursuit and pre-intake escort encounter (1.0.1 §§3-4).
 *
 * <p>Persists the authoritative issuing settlement, active warrant revision, dispatched guard roster,
 * escort holder, remaining online rescue-window ticks, struggle progress, and single-transfer state
 * across chunk unloads, disconnects, and server restarts.
 */
public record BountyEncounter(
        UUID encounterId,
        UUID targetPlayerId,
        UUID warrantId,
        long warrantRevision,
        CrimeCommunityKey issuingCommunity,
        String issuingSettlementName,
        BlockPos targetWaypoint,
        State state,
        List<UUID> guardIds,
        @Nullable UUID leadGuardId,
        boolean holderTransferred,
        long createdTick,
        long lastSightTick,
        @Nullable BlockPos lastKnownTargetPos,
        int remainingEscortTicks,
        int totalEscortTicks,
        int struggleProgress,
        int struggleRequired,
        int unloadedGraceTicks,
        boolean distracted) {

    public static final int MIN_ESCORT_DURATION_TICKS = 6_000;
    public static final int MAX_GUARDS_PER_ENCOUNTER = 8;

    public enum State {
        PURSUIT,
        ESCORT,
        DELIVERY,
        CLOSED;

        public boolean active() {
            return this != CLOSED;
        }

        public static State parse(@Nullable String raw) {
            if (raw == null || raw.isBlank()) {
                return CLOSED;
            }
            try {
                return valueOf(raw.trim());
            } catch (IllegalArgumentException ex) {
                return CLOSED;
            }
        }
    }

    public BountyEncounter {
        guardIds = List.copyOf(guardIds);
        issuingSettlementName = issuingSettlementName == null ? "" : issuingSettlementName;
        remainingEscortTicks = Math.max(0, remainingEscortTicks);
        totalEscortTicks = Math.max(0, totalEscortTicks);
        struggleProgress = Math.max(0, struggleProgress);
        struggleRequired = Math.max(1, struggleRequired);
        unloadedGraceTicks = Math.max(0, unloadedGraceTicks);
    }

    public boolean isPursuit() {
        return state == State.PURSUIT;
    }

    public boolean isEscort() {
        return state == State.ESCORT;
    }

    public BountyEncounter withSight(long now, BlockPos pos) {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, state, guardIds,
                leadGuardId, holderTransferred, createdTick, now, pos.immutable(),
                remainingEscortTicks, totalEscortTicks, struggleProgress, struggleRequired, 0, distracted);
    }

    public BountyEncounter withoutGuard(UUID deadGuardId) {
        List<UUID> remaining = new ArrayList<>(guardIds.size());
        for (UUID id : guardIds) {
            if (!id.equals(deadGuardId)) {
                remaining.add(id);
            }
        }
        UUID nextLead = deadGuardId.equals(leadGuardId) ? null : leadGuardId;
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, state, remaining,
                nextLead, holderTransferred, createdTick, lastSightTick, lastKnownTargetPos,
                remainingEscortTicks, totalEscortTicks, struggleProgress, struggleRequired,
                unloadedGraceTicks, distracted);
    }

    public BountyEncounter beginEscort(UUID holderId, int escortTicks, int requiredInputs, long now) {
        int enforcedTicks = Math.max(MIN_ESCORT_DURATION_TICKS, escortTicks);
        int enforcedInputs = Math.max(16, requiredInputs);
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, State.ESCORT, guardIds,
                holderId, false, createdTick, now, lastKnownTargetPos,
                enforcedTicks, enforcedTicks, 0, enforcedInputs, 0, false);
    }

    public BountyEncounter withTransferredLead(UUID newLeadId) {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, state, guardIds,
                newLeadId, true, createdTick, lastSightTick, lastKnownTargetPos,
                remainingEscortTicks, totalEscortTicks, struggleProgress, struggleRequired,
                0, distracted);
    }

    public BountyEncounter tickEscort(int nextRemainingTicks, int nextUnloadedGrace, boolean nextDistracted) {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, state, guardIds,
                leadGuardId, holderTransferred, createdTick, lastSightTick, lastKnownTargetPos,
                Math.max(0, nextRemainingTicks), totalEscortTicks, struggleProgress, struggleRequired,
                Math.max(0, nextUnloadedGrace), nextDistracted);
    }

    public BountyEncounter withStruggleProgress(int nextProgress, int nextRequired) {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, state, guardIds,
                leadGuardId, holderTransferred, createdTick, lastSightTick, lastKnownTargetPos,
                remainingEscortTicks, totalEscortTicks, Math.max(0, nextProgress),
                Math.max(16, nextRequired), unloadedGraceTicks, distracted);
    }

    public BountyEncounter enterDelivery() {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, State.DELIVERY, guardIds,
                leadGuardId, holderTransferred, createdTick, lastSightTick, lastKnownTargetPos,
                0, totalEscortTicks, struggleProgress, struggleRequired, 0, false);
    }

    public BountyEncounter closed() {
        return new BountyEncounter(encounterId, targetPlayerId, warrantId, warrantRevision,
                issuingCommunity, issuingSettlementName, targetWaypoint, State.CLOSED, List.of(),
                null, holderTransferred, createdTick, lastSightTick, lastKnownTargetPos,
                0, totalEscortTicks, struggleProgress, struggleRequired, 0, false);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", encounterId);
        tag.putUUID("target", targetPlayerId);
        tag.putUUID("warrant", warrantId);
        tag.putLong("warrantRev", warrantRevision);
        tag.putString("community", issuingCommunity.asString());
        tag.putString("settlementName", issuingSettlementName);
        tag.putInt("wx", targetWaypoint.getX());
        tag.putInt("wy", targetWaypoint.getY());
        tag.putInt("wz", targetWaypoint.getZ());
        tag.putString("state", state.name());
        ListTag guards = new ListTag();
        for (UUID g : guardIds) {
            guards.add(StringTag.valueOf(g.toString()));
        }
        tag.put("guards", guards);
        if (leadGuardId != null) {
            tag.putUUID("lead", leadGuardId);
        }
        tag.putBoolean("transferred", holderTransferred);
        tag.putLong("created", createdTick);
        tag.putLong("lastSight", lastSightTick);
        if (lastKnownTargetPos != null) {
            tag.putInt("lkx", lastKnownTargetPos.getX());
            tag.putInt("lky", lastKnownTargetPos.getY());
            tag.putInt("lkz", lastKnownTargetPos.getZ());
        }
        tag.putInt("remEscort", remainingEscortTicks);
        tag.putInt("totEscort", totalEscortTicks);
        tag.putInt("struggle", struggleProgress);
        tag.putInt("struggleReq", struggleRequired);
        tag.putInt("unloadedGrace", unloadedGraceTicks);
        tag.putBoolean("distracted", distracted);
        return tag;
    }

    public static Optional<BountyEncounter> load(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("target") || !tag.hasUUID("warrant")) {
            return Optional.empty();
        }
        Optional<CrimeCommunityKey> community = CrimeCommunityKey.tryParse(tag.getString("community"));
        if (community.isEmpty()) {
            return Optional.empty();
        }
        UUID id = tag.getUUID("id");
        UUID target = tag.getUUID("target");
        UUID warrant = tag.getUUID("warrant");
        long rev = tag.getLong("warrantRev");
        String settlementName = tag.getString("settlementName");
        BlockPos waypoint = new BlockPos(tag.getInt("wx"), tag.getInt("wy"), tag.getInt("wz"));
        State state = State.parse(tag.getString("state"));
        List<UUID> guards = new ArrayList<>();
        ListTag guardList = tag.getList("guards", Tag.TAG_STRING);
        for (int i = 0; i < guardList.size() && guards.size() < MAX_GUARDS_PER_ENCOUNTER; i++) {
            try {
                guards.add(UUID.fromString(guardList.getString(i)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        UUID lead = tag.hasUUID("lead") ? tag.getUUID("lead") : null;
        boolean transferred = tag.getBoolean("transferred");
        long created = tag.getLong("created");
        long lastSight = tag.getLong("lastSight");
        BlockPos lastKnown = tag.contains("lkx")
                ? new BlockPos(tag.getInt("lkx"), tag.getInt("lky"), tag.getInt("lkz"))
                : null;
        int remEscort = tag.getInt("remEscort");
        int totEscort = tag.getInt("totEscort");
        int struggle = tag.getInt("struggle");
        int struggleReq = Math.max(16, tag.contains("struggleReq") ? tag.getInt("struggleReq") : 76);
        int unloadedGrace = tag.getInt("unloadedGrace");
        boolean distracted = tag.getBoolean("distracted");
        return Optional.of(new BountyEncounter(
                id, target, warrant, rev, community.get(), settlementName, waypoint, state, guards,
                lead, transferred, created, lastSight, lastKnown, remEscort, totEscort,
                struggle, struggleReq, unloadedGrace, distracted));
    }
}
