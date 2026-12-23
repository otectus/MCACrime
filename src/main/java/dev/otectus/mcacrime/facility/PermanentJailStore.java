package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The persisted half of permanent jails and settlement discovery (schema 19 + additive 0.9.7 settlement &
 * queue records).
 *
 * <p>Hosted by {@code CrimeWorldData}, which supplies write gating and dirty tracking. Uses secondary indexes
 * so worlds with thousands of explored settlements stay O(1) per tick without degrading lookup or silently
 * evicting live reservations.
 */
public final class PermanentJailStore {

    public static final int MAX_JAILS = 4096;
    public static final int MAX_OCCUPANCY = 8192;
    public static final int MAX_PROVISIONED = 16384;
    public static final int MAX_SETTLEMENTS = 8192;
    public static final int MAX_PENDING_DOORS = 4096;

    static final String TAG_JAILS = "permanentJails";
    static final String TAG_OCCUPANCY = "cellOccupancy";
    static final String TAG_POLICY = "jailProvisioning";
    static final String TAG_AUTO = "autoCommissionJails";
    static final String TAG_INITIALISED = "jailPolicyInitialized";
    static final String TAG_PROVISIONED = "provisionedVillages";
    static final String TAG_SETTLEMENTS = "settlementRecords";
    static final String TAG_PENDING_DOORS = "pendingJailDoorOpens";
    static final String TAG_BACKFILL_ACTIVE = "jailBackfillActive";

    /** A cell door that must be unlocked and opened as soon as its chunk loads again. */
    public record PendingDoorOpen(ResourceLocation dimension, BlockPos door) {
        public PendingDoorOpen {
            door = door.immutable();
        }

        public String key() {
            return dimension + "|" + door.getX() + "," + door.getY() + "," + door.getZ();
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putString("dim", dimension.toString());
            tag.put("pos", NbtUtils.writeBlockPos(door));
            return tag;
        }

        @Nullable
        static PendingDoorOpen load(@Nullable CompoundTag tag) {
            if (tag == null || !tag.contains("dim") || !tag.contains("pos")) {
                return null;
            }
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dim"));
            if (dim == null) {
                return null;
            }
            return new PendingDoorOpen(dim, NbtUtils.readBlockPos(tag.getCompound("pos")));
        }
    }

    private final BooleanSupplier writable;
    private final Runnable dirty;
    private final Map<UUID, PermanentJail> jails = new LinkedHashMap<>();
    private final Map<ResourceLocation, List<PermanentJail>> jailsByDimension = new HashMap<>();
    private final Map<String, PermanentJail> jailBySettlement = new HashMap<>();
    private final Map<String, CellOccupancy> occupancy = new LinkedHashMap<>();
    private final Map<UUID, List<String>> occupancyKeysByPrisoner = new HashMap<>();
    private final Set<String> provisioned = new LinkedHashSet<>();
    private final Map<String, SettlementRecord> settlements = new LinkedHashMap<>();
    private final Map<ResourceLocation, List<SettlementRecord>> settlementsByDimension = new HashMap<>();
    private final Map<String, PendingDoorOpen> pendingDoorOpens = new LinkedHashMap<>();

    /** A fresh store is a new world's: permanent jails preferred, settlements commissioned. */
    private JailProvisioning policy = JailProvisioning.PREFER_PERMANENT;
    private boolean autoCommission = true;
    private boolean initialised;
    /** Explicit opt-in flag for backfilling pre-existing established worlds. Never auto-enabled. */
    private boolean backfillActive;
    /** Whether {@link #backfillTargets} was explicitly pinned by {@link #startBackfillBatch}. */
    private boolean backfillBatchScoped;
    /** Snapshot of settlement IDs authorized for the active backfill batch; prevents silent expansion. */
    private final Set<String> backfillTargets = new LinkedHashSet<>();

    public PermanentJailStore(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    private boolean write() {
        if (!writable.getAsBoolean()) {
            return false;
        }
        dirty.run();
        return true;
    }

    // --- policy & backfill ---------------------------------------------------------------------------------------

    public JailProvisioning policy() {
        return policy;
    }

    public boolean setPolicy(JailProvisioning next) {
        if (next == null || !write()) {
            return false;
        }
        policy = next;
        return true;
    }

    public boolean autoCommission() {
        return autoCommission;
    }

    public boolean setAutoCommission(boolean on) {
        if (!write()) {
            return false;
        }
        autoCommission = on;
        return true;
    }

    public boolean initialised() {
        return initialised;
    }

    public boolean backfillActive() {
        return backfillActive && (!backfillBatchScoped || !backfillTargets.isEmpty());
    }

    public boolean setBackfillActive(boolean on) {
        if (!write()) {
            return false;
        }
        backfillActive = on;
        if (!on) {
            backfillTargets.clear();
            backfillBatchScoped = false;
        } else if (backfillTargets.isEmpty()) {
            for (SettlementRecord rec : settlements.values()) {
                if (rec.status() == SettlementRecord.Status.PENDING
                        || rec.status() == SettlementRecord.Status.FAILED_NO_SITE) {
                    backfillTargets.add(rec.id());
                }
            }
            backfillBatchScoped = !backfillTargets.isEmpty();
        }
        return true;
    }

    /** Starts an explicit operator backfill batch scoped strictly to {@code targetIds}. */
    public boolean startBackfillBatch(java.util.Collection<String> targetIds) {
        if (!write()) {
            return false;
        }
        backfillTargets.clear();
        if (targetIds != null) {
            for (String id : targetIds) {
                if (id != null && !id.isEmpty() && settlements.containsKey(id)
                        && backfillTargets.size() < MAX_SETTLEMENTS) {
                    backfillTargets.add(id);
                }
            }
        }
        backfillBatchScoped = true;
        backfillActive = !backfillTargets.isEmpty();
        return true;
    }

    public boolean isBackfillTarget(@Nullable String settlementId) {
        if (!backfillActive || settlementId == null) {
            return false;
        }
        return !backfillBatchScoped || backfillTargets.contains(settlementId);
    }

    public void completeBackfillTarget(@Nullable String settlementId) {
        if (settlementId == null || !backfillTargets.contains(settlementId) || !write()) {
            return;
        }
        backfillTargets.remove(settlementId);
        if (backfillBatchScoped && backfillTargets.isEmpty()) {
            backfillActive = false;
            backfillBatchScoped = false;
        }
    }

    public int backfillTargetCount() {
        return backfillActive ? backfillTargets.size() : 0;
    }

    /**
     * Decides a brand-new store's policy once (0.8.0 review E2). A world younger than {@code newWorldTicks} when
     * MCA: Crime first saw it is new: permanent jails, commissioned. An older world keeps legacy behaviour.
     */
    public void initialiseFor(long worldAgeTicks, long newWorldTicks) {
        if (initialised || !write()) {
            return;
        }
        initialised = true;
        if (worldAgeTicks > newWorldTicks) {
            policy = JailProvisioning.LEGACY_TEMPORARY;
            autoCommission = false;
        }
    }

    public boolean provisioned(String villageKey) {
        return provisioned.contains(villageKey);
    }

    public boolean hasProvisionedCapacity() {
        return provisioned.size() < MAX_PROVISIONED;
    }

    /** Remembers that a village/settlement has had its one commissioning or permanent demolition. */
    public boolean markProvisioned(String villageKey) {
        if (villageKey == null || provisioned.contains(villageKey) || provisioned.size() >= MAX_PROVISIONED
                || !write()) {
            return false;
        }
        provisioned.add(villageKey);
        return true;
    }

    public boolean clearProvisioned(String villageKey) {
        if (villageKey == null || !provisioned.contains(villageKey) || !write()) {
            return false;
        }
        provisioned.remove(villageKey);
        return true;
    }

    // --- settlements ---------------------------------------------------------------------------------------------

    public List<SettlementRecord> settlements() {
        return new ArrayList<>(settlements.values());
    }

    public List<SettlementRecord> settlementsIn(ResourceLocation dim) {
        List<SettlementRecord> list = settlementsByDimension.get(dim);
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    @Nullable
    public SettlementRecord settlement(@Nullable String id) {
        return id == null ? null : settlements.get(id);
    }

    public boolean hasSettlementCapacity() {
        return settlements.size() < MAX_SETTLEMENTS;
    }

    public boolean putSettlement(SettlementRecord record) {
        if (record == null) {
            return false;
        }
        if (!settlements.containsKey(record.id()) && settlements.size() >= MAX_SETTLEMENTS) {
            return false;
        }
        if (!write()) {
            return false;
        }
        settlements.put(record.id(), record);
        rebuildSettlementDimIndex(record.dimension());
        return true;
    }

    // --- jails --------------------------------------------------------------------------------------------------

    public boolean hasCapacityForNewJail() {
        return jails.size() < MAX_JAILS;
    }

    public List<PermanentJail> jails() {
        return new ArrayList<>(jails.values());
    }

    public List<PermanentJail> jailsIn(ResourceLocation dimension) {
        List<PermanentJail> list = jailsByDimension.get(dimension);
        return list == null ? Collections.emptyList() : new ArrayList<>(list);
    }

    @Nullable
    public PermanentJail jail(@Nullable UUID id) {
        return id == null ? null : jails.get(id);
    }

    @Nullable
    public PermanentJail jailBySettlement(@Nullable String settlementId) {
        return settlementId == null || settlementId.isEmpty() ? null : jailBySettlement.get(settlementId);
    }

    /** Stores a jail, replacing the row with its id. A new id is refused once the table is full. */
    public boolean put(PermanentJail jail) {
        if (jail == null || removed.containsKey(jail.id()) || (!jails.containsKey(jail.id()) && jails.size() >= MAX_JAILS) || !write()) {
            return false;
        }
        var previous = jails.get(jail.id());
        if (previous != null && buildingLinks.containsKey(jail.id())
                && (!previous.dimension().equals(jail.dimension()) || previous.villageId() != jail.villageId()
                || !previous.min().equals(jail.min()) || !previous.max().equals(jail.max())
                || previous.origin() != jail.origin())) return false;
        jails.put(jail.id(), jail);
        if (!jail.active()) draining.remove(jail.id());
        // Restoration (or any other return to service) ends the retirement it described.
        if (jail.state() != PermanentJail.State.RETIRED) retirements.remove(jail.id());
        rebuildJailIndexes();
        return true;
    }

    public enum Priority { PRIMARY, SECONDARY, OVERFLOW, INACTIVE }

    // One optional versioned policy per registration. Absence preserves the legacy equal ranking.
    private final Map<UUID, Priority> priorities = new HashMap<>();
    private final Set<UUID> draining = new LinkedHashSet<>();

    public Priority priority(UUID id) {
        return priorities.getOrDefault(id, Priority.SECONDARY);
    }

    public boolean draining(UUID id) {
        return draining.contains(id);
    }

    public boolean admitting(PermanentJail jail) {
        var review = reviews.get(jail.id());
        return jail.active() && !jail.intakeDeferred() && priority(jail.id()) != Priority.INACTIVE
                && !draining(jail.id()) && (review == null || !review.blocks);
    }

    public boolean setPriority(PermanentJail jail, Priority next) {
        if (jail == null || jail.state() == PermanentJail.State.BUILDING
                || !jail.equals(jails.get(jail.id())) || draining(jail.id()) || next == null) return false;
        if (next == Priority.PRIMARY && primaryConflict(jail)) return false;
        if (!write()) return false;
        priorities.put(jail.id(), next);
        rebuildJailIndexes();
        return true;
    }

    /** The active primary prison conflicting with {@code jail} in the same village/settlement, or null. */
    @Nullable
    public PermanentJail conflictingPrimary(PermanentJail jail) {
        for (var other : jailsIn(jail.dimension())) {
            if (!other.active() || other.id().equals(jail.id()) || priority(other.id()) != Priority.PRIMARY) continue;
            if (jail.villageId() >= 0 && other.villageId() == jail.villageId()
                    || !jail.settlementId().isEmpty() && jail.settlementId().equals(other.settlementId())) return other;
        }
        return null;
    }

    public boolean primaryConflict(PermanentJail jail) {
        return conflictingPrimary(jail) != null;
    }

    /** Explains why {@link #setPriority(PermanentJail, Priority)} would refuse, or OK after committing. */
    public FacilityActionResult setPriorityDetailed(PermanentJail jail, Priority next) {
        if (jail == null) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        PermanentJail live = jails.get(jail.id());
        if (live == null || !live.equals(jail)) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        if (live.state() == PermanentJail.State.BUILDING) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.BUILDING_IN_PROGRESS,
                    FacilityActionResult.jailLabel(live));
        }
        if (next == null) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        if (draining(live.id())) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DRAINING_ACTIVE,
                    FacilityActionResult.jailLabel(live));
        }
        if (next == Priority.PRIMARY) {
            PermanentJail conflict = conflictingPrimary(live);
            if (conflict != null) {
                return FacilityActionResult.refuse(FacilityActionResult.Code.PRIMARY_CONFLICT,
                        FacilityActionResult.jailLabel(conflict));
            }
        }
        if (!setPriority(live, next)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        return FacilityActionResult.ok(live);
    }

    /** Explains why {@link #setDraining(PermanentJail, boolean)} would refuse, or OK after committing. */
    public FacilityActionResult setDrainingDetailed(PermanentJail jail, boolean enabled) {
        if (jail == null) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        PermanentJail live = jails.get(jail.id());
        if (live == null || !live.equals(jail)) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        if (!live.active()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.NOT_ACTIVE,
                    FacilityActionResult.jailLabel(live));
        }
        if (draining(live.id()) == enabled) {
            return FacilityActionResult.refuse(
                    enabled ? FacilityActionResult.Code.ALREADY_DRAINING : FacilityActionResult.Code.NOT_DRAINING,
                    FacilityActionResult.jailLabel(live));
        }
        if (!setDraining(live, enabled)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        return FacilityActionResult.ok(live);
    }

    public boolean setDraining(PermanentJail jail, boolean enabled) {
        if (!jail.active() || !jail.equals(jails.get(jail.id())) || draining(jail.id()) == enabled || !write()) return false;
        if (enabled) draining.add(jail.id());
        else draining.remove(jail.id());
        rebuildJailIndexes();
        return true;
    }

    /**
     * Updates or clears the optional manual release override on an active permanent jail without touching
     * occupancy, detected cell exits, bounds, or intake state.
     */
    public boolean setReleaseOverride(PermanentJail expected, @Nullable BlockPos next) {
        if (expected == null || !expected.active() || !expected.equals(jails.get(expected.id()))) {
            return false;
        }
        return put(expected.withReleaseOverride(next));
    }

    enum Replacement { DRAIN, KEEP, OVERFLOW }

    record Proposal(PermanentJail incoming, PermanentJail incumbent, Priority previous,
                    List<CellOccupancy> dependencies, int available) {}

    // Automatic replacement is never inferred when several incumbent sites could be meant.
    Proposal propose(PermanentJail incoming, int available) {
        if (!incoming.equals(jails.get(incoming.id())) || incoming.villageId() < 0 || !incoming.active()
                || draining(incoming.id()) || incoming.intakeDeferred() || available <= 0
                || priority(incoming.id()) != Priority.INACTIVE) return null;
        var candidates = jailsIn(incoming.dimension()).stream()
                .filter(j -> j.villageId() == incoming.villageId() && admitting(j)).toList();
        if (candidates.size() != 1) return null;
        var old = candidates.get(0);
        if (!incoming.settlementId().isEmpty() && !old.settlementId().isEmpty()
                && !incoming.settlementId().equals(old.settlementId())) return null;
        for (var other : jailsIn(incoming.dimension())) {
            if (!other.id().equals(old.id()) && other.active() && priority(other.id()) == Priority.PRIMARY
                    && (other.villageId() == incoming.villageId() || !incoming.settlementId().isEmpty()
                    && incoming.settlementId().equals(other.settlementId()))) return null;
        }
        return new Proposal(incoming, old, priority(old.id()), occupancy.values().stream()
                .filter(h -> h.jailId().equals(old.id()) || h.jailId().equals(incoming.id())).toList(), available);
    }

    boolean replace(Proposal preview, Replacement choice, int available) {
        if (preview == null || choice == null || !preview.equals(propose(preview.incoming(), available))
                || !write()) return false;
        UUID old = preview.incumbent().id();
        priorities.put(preview.incoming().id(), choice == Replacement.KEEP ? Priority.SECONDARY : Priority.PRIMARY);
        if (choice == Replacement.DRAIN) {
            priorities.put(old, Priority.SECONDARY);
            draining.add(old);
        } else if (choice == Replacement.OVERFLOW) priorities.put(old, Priority.OVERFLOW);
        rebuildJailIndexes();
        return true;
    }

    /** Read-only inventory of upgrade work. Never infer new identity or turn on an intake policy here. */
    public record MigrationReport(int current, int retired, int legacyCells, int unverifiedLinks,
                                  int orphanedHolds, int exclusions, boolean exclusionError) {}

    public MigrationReport migrationReport() {
        int retired = 0, legacy = 0, links = 0, orphans = 0;
        for (var jail : jails.values()) {
            if (jail.state() == PermanentJail.State.RETIRED) retired++;
            if (jail.origin() == PermanentJail.Origin.MCA_PRISON && !buildingLinks.containsKey(jail.id())) links++;
            for (var slot : jail.slots()) if (slot.bed() == null || !slot.hasBounds()) legacy++;
        }
        for (var hold : occupancy.values()) {
            var jail = jails.get(hold.jailId());
            if (jail == null || jail.slot(hold.slot()) == null) orphans++;
        }
        return new MigrationReport(jails.size() - retired, retired, legacy, links, orphans,
                (int) removed.values().stream().filter(RemovedSite::excluded).count(), exclusionError);
    }

    /** One line of upgrade work, for the paged dry-run report. Read-only, safe on a read-only save. */
    public enum MigrationIssue {
        /** A cell with no bed binding or no measured room: its occupancy identity rests on the slot index. */
        LEGACY_SLOT,
        /** An MCA prison whose building link was never recorded. */
        MISSING_LINK,
        /** A hold naming a jail or cell that does not exist. */
        ORPHAN_HOLD,
        /** An unresolved Blueprint change. */
        REVIEW
    }

    public record MigrationRow(MigrationIssue issue, @Nullable UUID jail, String name, int slot, String detail) {}

    /** Every record behind {@link #migrationReport()}'s counts, in registry order. Bounded by the tables. */
    public List<MigrationRow> migrationDetail() {
        var rows = new ArrayList<MigrationRow>();
        for (var jail : jails.values()) {
            if (jail.origin() == PermanentJail.Origin.MCA_PRISON && !buildingLinks.containsKey(jail.id()))
                rows.add(new MigrationRow(MigrationIssue.MISSING_LINK, jail.id(), jail.name(), -1,
                        "village " + jail.villageId()));
            var review = reviews.get(jail.id());
            if (review != null) rows.add(new MigrationRow(MigrationIssue.REVIEW, jail.id(), jail.name(), -1,
                    review.name().toLowerCase(java.util.Locale.ROOT)));
            for (var slot : jail.slots()) {
                if (slot.bed() == null || !slot.hasBounds()) rows.add(new MigrationRow(MigrationIssue.LEGACY_SLOT,
                        jail.id(), jail.name(), slot.index(), (slot.bed() == null ? "no bed binding" : "")
                        + (slot.bed() == null && !slot.hasBounds() ? ", " : "")
                        + (slot.hasBounds() ? "" : "no measured room") + " · stand " + slot.stand().toShortString()));
            }
        }
        for (var hold : occupancy.values()) {
            var jail = jails.get(hold.jailId());
            if (jail == null || jail.slot(hold.slot()) == null) rows.add(new MigrationRow(MigrationIssue.ORPHAN_HOLD,
                    hold.jailId(), jail == null ? "" : jail.name(), hold.slot(),
                    (hold.occupied() ? "occupied by " : "reserved for ") + hold.prisoner()));
        }
        return rows;
    }

    public enum View { CURRENT, RETIRED, ALL }

    public List<PermanentJail> visible(View view) {
        return PrisonDirectory.permanent(this, null, view, jail -> true);
    }

    public List<PermanentJail> matching(String prefix) {
        if (prefix.isBlank()) return List.of();
        return jails.values().stream().filter(jail -> jail.id().toString()
                .regionMatches(true, 0, prefix, 0, prefix.length())).toList();
    }

    /** Includes orphaned slots and expired holds until normal reconciliation removes them. */
    public boolean referenced(UUID id) {
        return occupancy.values().stream().anyMatch(row -> row.jailId().equals(id))
                || transfers.values().stream().anyMatch(job -> job.destination().equals(id));
    }

    /**
     * Inspects any remaining occupancy rows or incoming transfers referencing {@code jail} and returns a
     * structured refusal describing the first blocker, or null when unreferenced.
     */
    @Nullable
    public FacilityActionResult diagnoseReferences(PermanentJail jail, long now) {
        List<CellOccupancy> rows = occupancy.values().stream()
                .filter(row -> row.jailId().equals(jail.id()))
                .toList();
        List<CellOccupancy> orphaned = rows.stream()
                .filter(row -> jail.slot(row.slot()) == null)
                .toList();
        if (!orphaned.isEmpty()) {
            CellOccupancy first = orphaned.get(0);
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.ORPHANED_HOLD,
                    jail.entrance(), first.slot(),
                    Integer.toString(orphaned.size()), Integer.toString(first.slot()));
        }
        List<CellOccupancy> occupied = rows.stream()
                .filter(CellOccupancy::occupied)
                .toList();
        if (!occupied.isEmpty()) {
            CellOccupancy first = occupied.get(0);
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.OCCUPIED_HOLD,
                    jail.slot(first.slot()) != null ? jail.slot(first.slot()).stand() : jail.entrance(),
                    first.slot(),
                    Integer.toString(occupied.size()), Integer.toString(first.slot()),
                    first.prisoner().toString().substring(0, 8));
        }
        List<CellOccupancy> reserved = rows.stream()
                .filter(row -> !row.occupied() && row.live(now))
                .toList();
        if (!reserved.isEmpty()) {
            CellOccupancy first = reserved.get(0);
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.ACTIVE_RESERVATION,
                    jail.slot(first.slot()) != null ? jail.slot(first.slot()).stand() : jail.entrance(),
                    first.slot(),
                    Integer.toString(reserved.size()), Integer.toString(first.slot()));
        }
        if (!rows.isEmpty()) {
            CellOccupancy first = rows.get(0);
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.ACTIVE_RESERVATION,
                    jail.entrance(), first.slot(),
                    Integer.toString(rows.size()), Integer.toString(first.slot()));
        }
        List<PrisonTransfer> incoming = transfers.values().stream()
                .filter(job -> job.destination().equals(jail.id()))
                .toList();
        if (!incoming.isEmpty()) {
            PrisonTransfer first = incoming.get(0);
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.INCOMING_TRANSFER,
                    jail.slot(first.slot()) != null ? jail.slot(first.slot()).stand() : jail.entrance(),
                    first.slot(),
                    Integer.toString(incoming.size()), Integer.toString(first.slot()));
        }
        return null;
    }

    /** First queued unloaded-door open inside {@code jail}, if any. */
    @Nullable
    BlockPos firstPendingDoorOpen(PermanentJail jail) {
        for (PendingDoorOpen pending : pendingDoorOpens.values()) {
            if (jail.contains(pending.dimension(), pending.door())) {
                return pending.door();
            }
        }
        return null;
    }

    /**
     * Why and by whom a jail was retired. {@code actor} is null when the server did it on its own (a completed
     * drain). Absent for retirements recorded before 1.0.1, which show as unknown.
     */
    public record Retirement(long tick, @Nullable UUID actor, String actorName, String reason) {
        public static final int VERSION = 1;

        public Retirement {
            actorName = PrisonRecords.clean(actorName, 64);
            reason = PrisonRecords.clean(reason, 120);
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putInt("version", VERSION);
            tag.putLong("tick", tick);
            if (actor != null) tag.putUUID("actor", actor);
            tag.putString("actorName", actorName);
            tag.putString("reason", reason);
            return tag;
        }

        @Nullable
        static Retirement load(CompoundTag tag) {
            if (tag.getInt("version") != VERSION || !tag.contains("tick", Tag.TAG_LONG) || tag.getLong("tick") < 0
                    || tag.contains("actor") && !tag.hasUUID("actor") || !tag.contains("reason", Tag.TAG_STRING))
                return null;
            return new Retirement(tag.getLong("tick"), tag.hasUUID("actor") ? tag.getUUID("actor") : null,
                    tag.getString("actorName"), tag.getString("reason"));
        }
    }

    private final Map<UUID, Retirement> retirements = new HashMap<>();

    /** The recorded retirement of a retired jail, or null (not retired, or retired before this was recorded). */
    @Nullable
    public Retirement retirement(@Nullable UUID id) {
        return id == null ? null : retirements.get(id);
    }

    public boolean retire(PermanentJail expected) {
        return retire(expected, null);
    }

    /** Retires a safely empty jail and records who did it and why, in the same save transition. */
    public boolean retire(PermanentJail expected, @Nullable Retirement why) {
        if (!(expected.active() && expected.journal().isEmpty() && expected.equals(jails.get(expected.id()))
                && !referenced(expected.id()) && put(expected.withState(PermanentJail.State.RETIRED)))) return false;
        if (why != null) retirements.put(expected.id(), why);
        // A visit cannot outlive the jail it was booked at (a transfer may have left one behind).
        visits.values().removeIf(visit -> visit.jail().equals(expected.id()));
        return true;
    }

    /** Deletion audit and spatial exclusion share a save transition with the registry. */
    public record RemovedSite(UUID id, ResourceLocation dim, BlockPos min, BlockPos max, String name,
                       String actor, long tick, boolean excluded) {
        /** {@code removed jail Cell2 (de606039)}, for historical references to a deleted registration. */
        public String label() {
            return (name.isBlank() ? "jail" : name) + " (" + id.toString().substring(0, 8) + ")";
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putInt("version", 1);
            tag.putUUID("id", id);
            tag.putString("dimension", dim.toString());
            tag.putLong("min", min.asLong());
            tag.putLong("max", max.asLong());
            tag.putString("name", name);
            tag.putString("actor", actor);
            tag.putLong("tick", tick);
            tag.putBoolean("excluded", excluded);
            return tag;
        }

        static RemovedSite load(CompoundTag tag) {
            var dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null || tag.getInt("version") != 1 || !tag.hasUUID("id")
                    || !tag.contains("min", Tag.TAG_LONG) || !tag.contains("max", Tag.TAG_LONG)
                    || !tag.contains("excluded", Tag.TAG_BYTE)) return null;
            var min = BlockPos.of(tag.getLong("min"));
            var max = BlockPos.of(tag.getLong("max"));
            if (!JailBounds.bounded(min, max, 32768)) return null;
            return new RemovedSite(tag.getUUID("id"), dim, min, max, tag.getString("name"),
                    tag.getString("actor"), tag.getLong("tick"), tag.getBoolean("excluded"));
        }
    }

    private final Map<UUID, RemovedSite> removed = new LinkedHashMap<>();
    private boolean exclusionError;

    /** The deletion record of a registration that no longer exists, for "removed jail" history labels. */
    public Optional<RemovedSite> removedSite(@Nullable UUID id) {
        return id == null ? Optional.empty() : Optional.ofNullable(removed.get(id));
    }

    /** Every deletion record still excluding its site from discovery, oldest first. */
    public List<RemovedSite> exclusions() {
        return removed.values().stream().filter(RemovedSite::excluded).toList();
    }

    public boolean exclusionError() {
        return exclusionError;
    }

    /** Active exclusions whose recorded bounds share space with {@code min..max} in {@code dim}. */
    public List<RemovedSite> overlappingExclusions(ResourceLocation dim, BlockPos min, BlockPos max) {
        return removed.values().stream().filter(site -> site.excluded() && site.dim().equals(dim)
                && JailBounds.conflicts(site.min(), site.max(), min, max)).toList();
    }

    /**
     * Whether discovery must leave this volume alone. An explicit (operator- or owner-made, player-built)
     * registration may cover exactly one deleted site: its stored bounds were widened to the cells and doors, so
     * the raw corners a player selects never equal them, and matching by overlap is what lets a deliberate
     * re-registration work. Several overlapping deletions are ambiguous and always refused for review.
     */
    boolean excluded(ResourceLocation dim, BlockPos min, BlockPos max, boolean explicit) {
        if (exclusionError) return true;
        int matches = overlappingExclusions(dim, min, max).size();
        return matches > (explicit ? 1 : 0);
    }

    /** Several deleted sites overlap one explicit registration: an operator must review them first. */
    boolean exclusionAmbiguous(ResourceLocation dim, BlockPos min, BlockPos max) {
        return !exclusionError && overlappingExclusions(dim, min, max).size() > 1;
    }

    /** Lifts one exclusion; the deletion record itself (name, actor, tick) is kept for history. */
    public boolean clearExclusion(UUID id) {
        var site = removed.get(id);
        if (site == null || !site.excluded() || exclusionError || !write()) return false;
        removed.put(id, new RemovedSite(id, site.dim(), site.min(), site.max(), site.name(), site.actor(),
                site.tick(), false));
        return true;
    }

    /**
     * The MCA rooms behind a jail. Dimension and village sit on the same immutable jail row. A link saved before
     * rooms were recorded has none, and then the jail's own bounds are what MCA measured.
     */
    public record BuildingLink(int building, long verifiedTick, List<PrisonRooms.Room> rooms) {
        public BuildingLink {
            rooms = List.copyOf(rooms);
        }

        public BuildingLink(int building, long verifiedTick) {
            this(building, verifiedTick, List.of());
        }
    }

    /** What MCA now says about a linked building, when that no longer matches the jail. */
    public enum Review {
        /** The rooms changed shape and the new layout has not been accepted yet. Intake continues. */
        CHANGED(false),
        /** MCA no longer lists the building. Intake waits for a decision. */
        REMOVED(true),
        /** MCA calls the rooms something else now. Intake waits for a decision. */
        REPURPOSED(true),
        /** The rooms were joined to another jail's, or divided. Intake continues in the cells already known. */
        CONFLICT(false);

        private final boolean blocks;

        Review(boolean blocks) {
            this.blocks = blocks;
        }
    }

    private final Map<UUID, Review> reviews = new HashMap<>();

    @Nullable
    public Review review(UUID id) {
        return reviews.get(id);
    }

    /** Records or clears an unresolved Blueprint change. Never touches a cell or the person in it. */
    boolean setReview(UUID id, @Nullable Review next) {
        if (!jails.containsKey(id) || reviews.get(id) == next || !write()) return false;
        if (next == null) reviews.remove(id);
        else reviews.put(id, next);
        rebuildJailIndexes();
        return true;
    }

    /** The volumes to measure: MCA's rooms when recorded, otherwise the registered bounds. */
    List<PrisonRooms.Room> rooms(PermanentJail jail) {
        var link = buildingLinks.get(jail.id());
        return link != null && !link.rooms().isEmpty() ? link.rooms()
                : List.of(new PrisonRooms.Room(link == null ? 0 : link.building(), jail.min(), jail.max()));
    }

    /** Every recorded room is still there, still a prison and still the same shape. */
    boolean linkIntact(PermanentJail jail, List<dev.otectus.mcacrime.compat.mca.McaHandles.BuildingView> buildings) {
        var link = buildingLinks.get(jail.id());
        if (link == null || link.rooms().isEmpty()) return buildings.stream().filter(b -> PrisonRooms.prison(b)
                && matchesBuilding(jail, jail.villageId(), b.id(), b.min(), b.max())).count() == 1;
        return link.rooms().stream().allMatch(room -> buildings.stream().filter(b -> PrisonRooms.prison(b)
                && room.matches(b)).count() == 1);
    }

    boolean registerRooms(PermanentJail jail, List<PrisonRooms.Room> rooms, long tick) {
        if (rooms.isEmpty() || rooms.size() > PrisonRooms.MAX_ROOMS || tick < 0 || jail.villageId() < 0
                || jail.origin() != PermanentJail.Origin.MCA_PRISON || jails.containsKey(jail.id())
                || rooms.stream().anyMatch(room -> room.id() < 0) || !registerSite(jail)) return false;
        buildingLinks.put(jail.id(), new BuildingLink(rooms.get(0).id(), tick, rooms));
        return true;
    }

    /**
     * Accepts a new layout for one jail: cells, bounds, exit and the MCA rooms behind it, in one step. A slot with a
     * prisoner, a booking or an incoming transfer must survive with its index.
     */
    boolean redraw(PermanentJail expected, PermanentJail next, List<PrisonRooms.Room> rooms, long tick) {
        if (!expected.equals(jails.get(expected.id())) || !expected.id().equals(next.id()) || !expected.active()
                || !expected.dimension().equals(next.dimension()) || expected.villageId() != next.villageId()
                || expected.origin() != next.origin()) return false;
        boolean linked = expected.origin() == PermanentJail.Origin.MCA_PRISON;
        if (linked && rooms.isEmpty() || rooms.size() > PrisonRooms.MAX_ROOMS) return false;
        for (var row : occupancy.values())
            if (row.jailId().equals(next.id()) && next.slot(row.slot()) == null) return false;
        for (var job : transfers.values())
            if (job.destination().equals(next.id()) && next.slot(job.slot()) == null) return false;
        if (!write()) return false;
        jails.put(next.id(), next);
        if (linked) buildingLinks.put(next.id(), new BuildingLink(rooms.get(0).id(), tick, rooms));
        reviews.remove(next.id());
        rebuildJailIndexes();
        return true;
    }

    /** Same rooms, new MCA numbers. */
    boolean relink(PermanentJail jail, List<PrisonRooms.Room> rooms, long tick) {
        if (!jail.equals(jails.get(jail.id())) || jail.origin() != PermanentJail.Origin.MCA_PRISON
                || rooms.isEmpty() || rooms.size() > PrisonRooms.MAX_ROOMS || !write()) return false;
        buildingLinks.put(jail.id(), new BuildingLink(rooms.get(0).id(), tick, rooms));
        return true;
    }
    private final Map<UUID, BuildingLink> buildingLinks = new HashMap<>();

    public Optional<BuildingLink> buildingLink(UUID id) {
        return Optional.ofNullable(buildingLinks.get(id));
    }

    boolean matchesBuilding(PermanentJail jail, int village, int building, BlockPos min, BlockPos max) {
        var link = buildingLinks.get(jail.id());
        if (link != null && !link.rooms().isEmpty()) return village >= 0 && village == jail.villageId()
                && link.rooms().contains(new PrisonRooms.Room(building, min, max));
        return village >= 0 && village == jail.villageId() && jail.min().equals(min) && jail.max().equals(max)
                && (link == null || link.building() == building);
    }

    boolean registerBuilding(PermanentJail jail, int building, long tick) {
        if (building < 0 || tick < 0 || jail.villageId() < 0 || jail.origin() != PermanentJail.Origin.MCA_PRISON
                || jails.containsKey(jail.id()) || !registerSite(jail)) return false;
        buildingLinks.put(jail.id(), new BuildingLink(building, tick));
        return true;
    }

    boolean registerSite(PermanentJail jail) {
        boolean explicit = jail.origin() == PermanentJail.Origin.PLAYER_BUILT;
        // Checked against the final, widened bounds: the same volume a later scan would compare.
        var cleared = explicit ? overlappingExclusions(jail.dimension(), jail.min(), jail.max()) : List.<RemovedSite>of();
        if (excluded(jail.dimension(), jail.min(), jail.max(), explicit) || removed.containsKey(jail.id())
                || !put(jail)) return false;
        // A deliberate re-registration lifts the one exclusion it matched. The new jail has a fresh UUID, so old
        // keys, stale previews and historical custody can never attach to it.
        for (var site : cleared) removed.put(site.id(), new RemovedSite(site.id(), site.dim(), site.min(), site.max(),
                site.name(), site.actor(), site.tick(), false));
        return true;
    }

    boolean deletable(PermanentJail jail) {
        return !exclusionError && removed.size() < MAX_JAILS && !removed.containsKey(jail.id())
                && jail.state() == PermanentJail.State.RETIRED && jail.equals(jails.get(jail.id()))
                && jail.journal().isEmpty() && !referenced(jail.id())
                && JailBounds.bounded(jail.min(), jail.max(), 32768)
                && pendingDoorOpens.values().stream().noneMatch(d -> jail.contains(d.dimension(), d.door()))
                && jailsIn(jail.dimension()).stream().noneMatch(other -> !other.id().equals(jail.id())
                && JailBounds.conflicts(jail.min(), jail.max(), other.min(), other.max()));
    }

    boolean deleteEmpty(PermanentJail jail, String actor, long tick) {
        if (!deletable(jail) || actor.isBlank() || actor.length() > 128 || !write()) return false;
        removed.put(jail.id(), new RemovedSite(jail.id(), jail.dimension(), jail.min(), jail.max(),
                jail.name(), actor, tick, true));
        buildingLinks.remove(jail.id());
        jails.remove(jail.id());
        priorities.remove(jail.id());
        draining.remove(jail.id());
        reviews.remove(jail.id());
        retirements.remove(jail.id());
        visits.values().removeIf(visit -> visit.jail().equals(jail.id()));
        rebuildJailIndexes();
        settlements.replaceAll((id, record) -> {
            if (!jail.id().equals(record.jailId())) return record;
            var replacement = jailBySettlement(id);
            return record.withJail(replacement == null ? null : replacement.id(), replacement == null
                    ? SettlementRecord.Status.DEMOLISHED : replacement.origin() == PermanentJail.Origin.MCA_PRISON
                    ? SettlementRecord.Status.ADOPTED : SettlementRecord.Status.COMMISSIONED, tick);
        });
        rebuildAllSettlementIndexes();
        return true;
    }

    public boolean remove(UUID id) {
        if (id == null || !jails.containsKey(id) || referenced(id) || !write()) {
            return false;
        }
        buildingLinks.remove(id);
        jails.remove(id);
        priorities.remove(id);
        draining.remove(id);
        reviews.remove(id);
        retirements.remove(id);
        rebuildJailIndexes();
        rebuildOccupancyIndex();
        return true;
    }

    // --- occupancy ------------------------------------------------------------------------------------------------

    private final Map<UUID, PrisonVisit> visits = new LinkedHashMap<>();

    List<PrisonVisit> visits() { return List.copyOf(visits.values()); }
    PrisonVisit visit(UUID id) { return visits.get(id); }

    private boolean acceptsVisit(PrisonVisit next) {
        if (next == null || visits.values().stream().anyMatch(old ->
                !old.id().equals(next.id()) && old.overlaps(next))) return false;
        return occupancy.values().stream().anyMatch(row -> row.occupied() && row.jailId().equals(next.jail())
                && row.prisoner().equals(next.inmate()) && next.sentence().equals(row.sentenceId()));
    }

    boolean changeVisit(PrisonVisit previous, PrisonVisit next) {
        if (!acceptsVisit(next) || transfer(next.inmate()) != null) return false;
        if (previous == null) {
            if (visits.size() >= PrisonVisit.LIMIT || visits.containsKey(next.id())
                    || next.stage() != (next.kind() == PrisonVisit.Kind.PLAYER ? PrisonVisit.Stage.CONSENT : PrisonVisit.Stage.REVIEW)) return false;
        } else if (!previous.equals(visits.get(next.id())) || next.stage().ordinal() != previous.stage().ordinal() + 1
                || !previous.jail().equals(next.jail()) || !previous.sentence().equals(next.sentence())
                || !previous.requester().equals(next.requester()) || previous.kind() != next.kind()
                || previous.created() != next.created()
                || (previous.approved() ? !previous.reviewer().equals(next.reviewer()) : previous.expires() != next.expires())
                || !previous.inmate().equals(next.inmate()) || !previous.guest().equals(next.guest())) return false;
        if (!write()) return false;
        visits.put(next.id(), next);
        return true;
    }

    boolean endVisit(PrisonVisit visit) {
        return visit.equals(visits.get(visit.id())) && write() && visits.remove(visit.id(), visit);
    }

    private final Map<UUID, PrisonTransfer> transfers = new LinkedHashMap<>();
    private final Set<String> destinations = new LinkedHashSet<>();

    List<PrisonTransfer> transfers() { return List.copyOf(transfers.values()); }
    PrisonTransfer transfer(UUID prisoner) { return transfers.get(prisoner); }
    public boolean incoming(UUID jail, int slot) { return destinations.contains(CellOccupancy.key(jail, slot)); }

    private boolean consistent(PrisonTransfer job) {
        var from = jail(job.origin().jailId());
        var to = jail(job.destination());
        return from != null && to != null && !from.id().equals(to.id()) && from.dimension().equals(to.dimension())
                && from.slot(job.origin().slot()) != null && to.slot(job.slot()) != null
                && (from.villageId() >= 0 && from.villageId() == to.villageId()
                || !from.settlementId().isEmpty() && from.settlementId().equals(to.settlementId())
                && (from.villageId() < 0 || to.villageId() < 0))
                && job.origin().equals(occupancy.get(job.origin().key())) && job.origin().occupied()
                && job.origin().sentenceId() != null && !occupancy.containsKey(job.target());
    }

    private boolean insertTransfer(PrisonTransfer job, boolean loading) {
        if (job == null || transfers.size() >= PrisonTransfer.LIMIT || transfers.containsKey(job.prisoner())
                || destinations.contains(job.target()) || !consistent(job)
                || transfers.values().stream().anyMatch(other -> other.operation().equals(job.operation()))
                || !loading && !write()) return false;
        transfers.put(job.prisoner(), job);
        destinations.add(job.target());
        return true;
    }

    PrisonTransfer schedule(UUID escort, UUID custody, long generation, CellOccupancy row,
                            PermanentJail target, int index, long now) {
        var slot = target.slot(index);
        if (!target.equals(jail(target.id())) || !admitting(target) || slot == null || !slot.valid() || slot.disabled()
                || policy == JailProvisioning.LEGACY_TEMPORARY || row == null || !row.occupied()
                || escort.equals(row.prisoner()) || !row.equals(forPrisoner(row.prisoner(), now).orElse(null))) return null;
        var job = new PrisonTransfer(UUID.randomUUID(), escort, custody, generation, row, target.id(),
                index, now, now + PrisonTransfer.QUEUE, null);
        return insertTransfer(job, false) ? job : null;
    }

    boolean start(PrisonTransfer job, UUID tether, long now) {
        if (job.tether() != null || tether == null || now >= job.expires() || !job.equals(transfer(job.prisoner()))
                || !consistent(job) || transfers.values().stream().anyMatch(other ->
                other.tether() != null && other.escort().equals(job.escort())) || !write()) return false;
        // The queue window is over: the walk gets its own lease from this tick (batch jobs wait their turn).
        transfers.put(job.prisoner(), job.walking(tether, now));
        return true;
    }

    boolean cancel(PrisonTransfer job) {
        if (!job.equals(transfer(job.prisoner())) || !write()) return false;
        transfers.remove(job.prisoner());
        destinations.remove(job.target());
        return true;
    }

    boolean arrive(PrisonTransfer job, long now, BooleanSupplier moveCustody) {
        if (job.tether() == null || now >= job.expires() || now < job.started()
                || !job.equals(transfer(job.prisoner())) || !consistent(job)
                || policy == JailProvisioning.LEGACY_TEMPORARY || !admitting(jail(job.destination()))) return false;
        var slot = jail(job.destination()).slot(job.slot());
        if (!slot.valid() || slot.disabled() || !write() || !moveCustody.getAsBoolean()) return false;
        occupancy.remove(job.origin().key());
        occupancy.put(job.target(), new CellOccupancy(job.destination(), job.slot(), job.prisoner(),
                job.origin().sentenceId(), true, now, now));
        transfers.remove(job.prisoner());
        destinations.remove(job.target());
        rebuildOccupancyIndex();
        return true;
    }

    public List<CellOccupancy> occupancy() {
        return new ArrayList<>(occupancy.values());
    }

    @Nullable
    public CellOccupancy at(UUID jail, int slot, long now) {
        CellOccupancy row = occupancy.get(CellOccupancy.key(jail, slot));
        return row != null && row.live(now) ? row : null;
    }

    public Optional<CellOccupancy> forPrisoner(@Nullable UUID prisoner, long now) {
        if (prisoner == null) {
            return Optional.empty();
        }
        List<String> keys = occupancyKeysByPrisoner.get(prisoner);
        if (keys == null || keys.isEmpty()) {
            return Optional.empty();
        }
        for (String key : keys) {
            CellOccupancy row = occupancy.get(key);
            if (row != null && row.prisoner().equals(prisoner) && row.live(now)) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }

    /**
     * Claims one slot for one prisoner, atomically: refused when the slot holds anybody live, when the prisoner
     * already holds a live slot, or when the table is full. A lapsed reservation in the slot is replaced.
     */
    public boolean claim(CellOccupancy row, long now) {
        if (row == null || destinations.contains(row.key()) || at(row.jailId(), row.slot(), now) != null || forPrisoner(row.prisoner(), now).isPresent()) {
            return false;
        }
        if (!occupancy.containsKey(row.key()) && occupancy.size() >= MAX_OCCUPANCY) {
            prune(now);
            if (occupancy.size() >= MAX_OCCUPANCY) {
                return false;
            }
        }
        if (!write()) {
            return false;
        }
        occupancy.put(row.key(), row);
        rebuildOccupancyIndex();
        return true;
    }

    /** Replaces an existing row (reserved to occupied). */
    public boolean update(CellOccupancy row) {
        if (row == null || !row.occupied()) return false;
        CellOccupancy current = occupancy.get(row.key());
        if (current == null || !current.occupy(row.sentenceId()).equals(row)
                || current.sentenceId() != null && !current.sentenceId().equals(row.sentenceId())
                || !write()) {
            return false;
        }
        occupancy.put(row.key(), row);
        rebuildOccupancyIndex();
        return true;
    }

    /**
     * Releases every row belonging to {@code prisoner} (preventing expired rows earlier in insertion order
     * from masking a live occupancy). Prefers returning the live released row if present.
     */
    public Optional<CellOccupancy> release(@Nullable UUID prisoner) {
        if (prisoner == null) {
            return Optional.empty();
        }
        List<CellOccupancy> matches = new ArrayList<>();
        for (CellOccupancy row : occupancy.values()) {
            if (row.prisoner().equals(prisoner)) {
                matches.add(row);
            }
        }
        if (matches.isEmpty() || !write()) {
            return Optional.empty();
        }
        visits.values().removeIf(visit -> visit.inmate().equals(prisoner));
        var job = transfers.remove(prisoner);
        if (job != null) destinations.remove(job.target());
        CellOccupancy preferred = matches.get(0);
        for (CellOccupancy row : matches) {
            occupancy.remove(row.key());
            if (row.occupied()) {
                preferred = row;
            }
        }
        rebuildOccupancyIndex();
        return Optional.of(preferred);
    }

    /** Drops lapsed reservations. Occupied rows are never pruned by time. */
    public int prune(long now) {
        List<String> lapsed = new ArrayList<>();
        occupancy.forEach((key, row) -> {
            if (!row.live(now)) {
                lapsed.add(key);
            }
        });
        if (lapsed.isEmpty() || !write()) {
            return 0;
        }
        lapsed.forEach(occupancy::remove);
        rebuildOccupancyIndex();
        return lapsed.size();
    }

    // --- pending unloaded door opens -----------------------------------------------------------------------------

    void cancelDoorOpen(ResourceLocation dimension, BlockPos door) {
        if (pendingDoorOpens.isEmpty()) return;
        var key = new PendingDoorOpen(dimension, door).key();
        if (pendingDoorOpens.containsKey(key) && write()) pendingDoorOpens.remove(key);
    }

    /** Old saves only identify a position. Do not open a repurposed site or a newly claimed cell. */
    boolean releaseDoorStillFree(PendingDoorOpen pending, long now) {
        boolean found = false;
        for (var jail : jailsByDimension.getOrDefault(pending.dimension(), List.of())) {
            if (!jail.contains(pending.dimension(), pending.door())) continue;
            for (var slot : jail.slots()) {
                if (!pending.door().equals(slot.door())) continue;
                if (found || !jail.active() || incoming(jail.id(), slot.index())
                        || at(jail.id(), slot.index(), now) != null) return false;
                found = true;
            }
        }
        return found;
    }

    public boolean queueDoorOpen(ResourceLocation dim, BlockPos doorPos) {
        if (dim == null || doorPos == null || pendingDoorOpens.size() >= MAX_PENDING_DOORS || !write()) {
            return false;
        }
        PendingDoorOpen entry = new PendingDoorOpen(dim, doorPos);
        pendingDoorOpens.put(entry.key(), entry);
        return true;
    }

    public List<PendingDoorOpen> drainDoorOpensInChunk(ResourceLocation dim, ChunkPos chunkPos) {
        if (pendingDoorOpens.isEmpty()) {
            return List.of();
        }
        List<PendingDoorOpen> matched = new ArrayList<>();
        for (PendingDoorOpen entry : pendingDoorOpens.values()) {
            if (entry.dimension().equals(dim) && (entry.door().getX() >> 4) == chunkPos.x
                    && (entry.door().getZ() >> 4) == chunkPos.z) {
                matched.add(entry);
            }
        }
        if (!matched.isEmpty() && write()) {
            for (PendingDoorOpen m : matched) {
                pendingDoorOpens.remove(m.key());
            }
        }
        return matched;
    }

    // --- index maintenance ----------------------------------------------------------------------------------------

    // Preserve registration order for overlapping legacy anchors, including inactive rows for diagnostics.
    private record Stand(ResourceLocation dimension, BlockPos position) {}
    private final Map<Stand, List<PermanentJails.SlotMatch>> byStand = new HashMap<>();

    List<PermanentJails.SlotMatch> atStand(ResourceLocation dim, BlockPos position) {
        return byStand.getOrDefault(new Stand(dim, position), List.of());
    }

    // Snapshots are replaced together with the stand and dimension indexes. Recovery can change the live store.
    private List<PermanentJail> validationOrder = List.of();
    private List<PermanentJail> interrupted = List.of();

    List<PermanentJail> interruptedBuilds() { return interrupted; }
    List<PermanentJail> validationOrder() { return validationOrder; }

    private void rebuildJailIndexes() {
        validationOrder = List.copyOf(jails.values());
        interrupted = validationOrder.stream().filter(j -> j.state() == PermanentJail.State.BUILDING).toList();
        byStand.clear();
        jailsByDimension.clear();
        jailBySettlement.clear();
        for (PermanentJail jail : jails.values()) {
            jailsByDimension.computeIfAbsent(jail.dimension(), k -> new ArrayList<>()).add(jail);
            for (var slot : jail.slots()) {
                var key = new Stand(jail.dimension(), slot.stand());
                byStand.computeIfAbsent(key, unused -> new ArrayList<>(1)).add(new PermanentJails.SlotMatch(jail, slot));
            }
            if (!jail.settlementId().isEmpty() && jail.state() != PermanentJail.State.RETIRED) {
                jailBySettlement.merge(jail.settlementId(), jail, (first, next) ->
                        (admitting(next) && !admitting(first)) || (admitting(first) == admitting(next)
                        && priority(next.id()).ordinal() < priority(first.id()).ordinal()) ? next : first);
            }
        }
    }

    private void rebuildSettlementDimIndex(ResourceLocation dim) {
        List<SettlementRecord> list = new ArrayList<>();
        for (SettlementRecord rec : settlements.values()) {
            if (rec.dimension().equals(dim)) {
                list.add(rec);
            }
        }
        if (list.isEmpty()) {
            settlementsByDimension.remove(dim);
        } else {
            settlementsByDimension.put(dim, list);
        }
    }

    private void rebuildAllSettlementIndexes() {
        settlementsByDimension.clear();
        for (SettlementRecord rec : settlements.values()) {
            settlementsByDimension.computeIfAbsent(rec.dimension(), k -> new ArrayList<>()).add(rec);
        }
    }

    private void rebuildOccupancyIndex() {
        occupancyKeysByPrisoner.clear();
        for (Map.Entry<String, CellOccupancy> entry : occupancy.entrySet()) {
            occupancyKeysByPrisoner
                    .computeIfAbsent(entry.getValue().prisoner(), k -> new ArrayList<>(1))
                    .add(entry.getKey());
        }
    }

    // --- persistence ----------------------------------------------------------------------------------------------

    public void save(CompoundTag root) {
        ListTag sites = new ListTag();
        removed.values().forEach(site -> sites.add(site.save()));
        root.put("removedJailSites", sites);
        root.putBoolean("jailExclusionError", exclusionError);
        ListTag jailList = new ListTag();
        for (var jail : jails.values()) {
            var row = jail.save();
            if (priorities.containsKey(jail.id()) || draining(jail.id())) {
                row.putInt("intakeVersion", 1);
                row.putString("priority", priority(jail.id()).name());
                row.putBoolean("draining", draining(jail.id()));
            }
            var link = buildingLinks.get(jail.id());
            if (link != null) {
                row.putInt("buildingVersion", 1);
                row.putInt("mcaBuilding", link.building());
                row.putLong("verifiedTick", link.verifiedTick());
                if (!link.rooms().isEmpty()) {
                    var rooms = new ListTag();
                    link.rooms().forEach(room -> rooms.add(room.save()));
                    row.put("mcaRooms", rooms);
                }
            }
            var review = reviews.get(jail.id());
            if (review != null) row.putString("blueprintReview", review.name());
            var retired = retirements.get(jail.id());
            if (retired != null && jail.state() == PermanentJail.State.RETIRED) row.put("retirement", retired.save());
            jailList.add(row);
        }
        root.put(TAG_JAILS, jailList);
        ListTag occupancyList = new ListTag();
        occupancy.values().forEach(row -> occupancyList.add(row.save()));
        root.put(TAG_OCCUPANCY, occupancyList);
        var queue = new ListTag();
        transfers.values().forEach(job -> queue.add(job.save()));
        root.put("prisonTransfers", queue);
        var guests = new ListTag();
        visits.values().forEach(visit -> guests.add(visit.save()));
        root.put("prisonVisits", guests);
        root.putString(TAG_POLICY, policy.name());
        root.putBoolean(TAG_AUTO, autoCommission);
        root.putBoolean(TAG_INITIALISED, initialised);
        root.putBoolean(TAG_BACKFILL_ACTIVE, backfillActive());
        root.putBoolean("backfillBatchScoped", backfillBatchScoped);
        if (!backfillTargets.isEmpty()) {
            ListTag targetList = new ListTag();
            backfillTargets.forEach(id -> targetList.add(StringTag.valueOf(id)));
            root.put("backfillTargets", targetList);
        }
        ListTag provisionedList = new ListTag();
        provisioned.forEach(key -> provisionedList.add(StringTag.valueOf(key)));
        root.put(TAG_PROVISIONED, provisionedList);
        if (!settlements.isEmpty()) {
            ListTag settlementList = new ListTag();
            settlements.values().forEach(rec -> settlementList.add(rec.save()));
            root.put(TAG_SETTLEMENTS, settlementList);
        }
        if (!pendingDoorOpens.isEmpty()) {
            ListTag doorList = new ListTag();
            pendingDoorOpens.values().forEach(d -> doorList.add(d.save()));
            root.put(TAG_PENDING_DOORS, doorList);
        }
    }

    /** Reads the tables; a malformed row is handed to {@code quarantine} rather than dropped. */
    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        removed.clear();
        exclusionError = root.getBoolean("jailExclusionError");
        if (root.contains("removedJailSites") && !(root.get("removedJailSites") instanceof ListTag raw
                && (raw.isEmpty() || raw.getElementType() == Tag.TAG_COMPOUND))) exclusionError = true;
        ListTag sites = root.getList("removedJailSites", Tag.TAG_COMPOUND);
        for (int i = 0; i < sites.size(); i++) {
            var site = RemovedSite.load(sites.getCompound(i));
            if (site == null || removed.size() >= MAX_JAILS || removed.putIfAbsent(site.id(), site) != null) {
                exclusionError = true;
                quarantine.accept("deleted jail site", sites.getCompound(i));
            }
        }
        buildingLinks.clear();
        reviews.clear();
        retirements.clear();
        jails.clear();
        priorities.clear();
        draining.clear();
        occupancy.clear();
        transfers.clear();
        visits.clear();
        destinations.clear();
        provisioned.clear();
        settlements.clear();
        pendingDoorOpens.clear();
        backfillTargets.clear();
        backfillBatchScoped = false;

        ListTag jailList = root.getList(TAG_JAILS, Tag.TAG_COMPOUND);
        for (int i = 0; i < jailList.size(); i++) {
            PermanentJail jail = PermanentJail.load(jailList.getCompound(i));
            if (jail == null || removed.containsKey(jail.id()) || jails.containsKey(jail.id()) || jails.size() >= MAX_JAILS) {
                quarantine.accept("permanent jail", jailList.getCompound(i));
            } else {
                jails.put(jail.id(), jail);
                CompoundTag row = jailList.getCompound(i);
                if (row.contains("intakeVersion") || row.contains("priority") || row.contains("draining")) {
                    try {
                        if (!row.contains("intakeVersion", Tag.TAG_INT) || row.getInt("intakeVersion") != 1
                                || !row.contains("draining", Tag.TAG_BYTE) || (row.getByte("draining") & ~1) != 0) throw new IllegalArgumentException();
                        priorities.put(jail.id(), Priority.valueOf(row.getString("priority")));
                        if (jail.active() && row.getBoolean("draining")) draining.add(jail.id());
                    } catch (IllegalArgumentException invalid) {
                        priorities.put(jail.id(), Priority.INACTIVE);
                        quarantine.accept("jail intake policy", row);
                    }
                }
                if (row.contains("retirement")) {
                    // Optional and additive: an old save has none, a damaged one keeps the jail retired.
                    var why = row.contains("retirement", Tag.TAG_COMPOUND)
                            ? Retirement.load(row.getCompound("retirement")) : null;
                    if (why != null && jail.state() == PermanentJail.State.RETIRED) retirements.put(jail.id(), why);
                    else if (why == null) quarantine.accept("jail retirement", row);
                }
                if (row.contains("blueprintReview")) {
                    Review review = Review.CONFLICT;
                    for (var value : Review.values()) if (value.name().equals(row.getString("blueprintReview"))) review = value;
                    reviews.put(jail.id(), review);
                }
                if (row.contains("buildingVersion") || row.contains("mcaBuilding") || row.contains("verifiedTick")) {
                    if (jail.origin() == PermanentJail.Origin.MCA_PRISON && jail.villageId() >= 0
                            && row.contains("buildingVersion", Tag.TAG_INT) && row.getInt("buildingVersion") == 1
                            && row.contains("mcaBuilding", Tag.TAG_INT) && row.getInt("mcaBuilding") >= 0
                            && row.contains("verifiedTick", Tag.TAG_LONG) && row.getLong("verifiedTick") >= 0) {
                        var rooms = new ArrayList<PrisonRooms.Room>();
                        var saved = row.getList("mcaRooms", Tag.TAG_COMPOUND);
                        for (int j = 0; j < saved.size(); j++) {
                            var room = PrisonRooms.Room.load(saved.getCompound(j));
                            if (room != null && rooms.size() < PrisonRooms.MAX_ROOMS) rooms.add(room);
                        }
                        buildingLinks.put(jail.id(), new BuildingLink(row.getInt("mcaBuilding"), row.getLong("verifiedTick"), rooms));
                        // A room that cannot be read leaves the layout unproven, not the cells unusable.
                        if (rooms.size() != saved.size()) {
                            reviews.put(jail.id(), Review.CHANGED);
                            quarantine.accept("MCA prison room", row);
                        }
                    } else {
                        priorities.put(jail.id(), Priority.INACTIVE);
                        draining.remove(jail.id());
                        quarantine.accept("MCA prison link", row);
                    }
                }
            }
        }
        ListTag occupancyList = root.getList(TAG_OCCUPANCY, Tag.TAG_COMPOUND);
        for (int i = 0; i < occupancyList.size(); i++) {
            CellOccupancy row = CellOccupancy.load(occupancyList.getCompound(i));
            if (row == null || occupancy.size() >= MAX_OCCUPANCY) {
                quarantine.accept("cell occupancy", occupancyList.getCompound(i));
            } else {
                if (occupancy.putIfAbsent(row.key(), row) != null) quarantine.accept("duplicate cell occupancy", occupancyList.getCompound(i));
            }
        }
        var queue = root.getList("prisonTransfers", Tag.TAG_COMPOUND);
        for (int i = 0; i < queue.size(); i++) {
            var tag = queue.getCompound(i);
            if (!insertTransfer(PrisonTransfer.load(tag), true)) quarantine.accept("prison transfer", tag);
        }
        var guests = root.getList("prisonVisits", Tag.TAG_COMPOUND);
        for (int i = 0; i < guests.size(); i++) {
            var tag = guests.getCompound(i);
            var visit = PrisonVisit.load(tag);
            if (visit == null || visits.size() >= PrisonVisit.LIMIT || !acceptsVisit(visit)
                    || visits.putIfAbsent(visit.id(), visit) != null) quarantine.accept("prison visit", tag);
        }
        // A schema-19 file always has these. A row-level absence reads as the conservative legacy behaviour.
        policy = root.contains(TAG_POLICY) ? JailProvisioning.parse(root.getString(TAG_POLICY))
                : JailProvisioning.LEGACY_TEMPORARY;
        autoCommission = root.contains(TAG_AUTO) && root.getBoolean(TAG_AUTO);
        initialised = !root.contains(TAG_INITIALISED) || root.getBoolean(TAG_INITIALISED);
        backfillActive = root.contains(TAG_BACKFILL_ACTIVE) && root.getBoolean(TAG_BACKFILL_ACTIVE);
        ListTag provisionedList = root.getList(TAG_PROVISIONED, Tag.TAG_STRING);
        for (int i = 0; i < provisionedList.size() && provisioned.size() < MAX_PROVISIONED; i++) {
            provisioned.add(provisionedList.getString(i));
        }
        ListTag settlementList = root.getList(TAG_SETTLEMENTS, Tag.TAG_COMPOUND);
        for (int i = 0; i < settlementList.size(); i++) {
            SettlementRecord rec = SettlementRecord.load(settlementList.getCompound(i));
            if (rec == null || settlements.size() >= MAX_SETTLEMENTS) {
                quarantine.accept("settlement record", settlementList.getCompound(i));
            } else {
                settlements.put(rec.id(), rec);
            }
        }
        ListTag doorList = root.getList(TAG_PENDING_DOORS, Tag.TAG_COMPOUND);
        for (int i = 0; i < doorList.size() && pendingDoorOpens.size() < MAX_PENDING_DOORS; i++) {
            PendingDoorOpen entry = PendingDoorOpen.load(doorList.getCompound(i));
            if (entry != null) {
                pendingDoorOpens.put(entry.key(), entry);
            }
        }
        if (backfillActive) {
            backfillBatchScoped = root.getBoolean("backfillBatchScoped") || root.contains("backfillTargets", Tag.TAG_LIST);
            if (root.contains("backfillTargets", Tag.TAG_LIST)) {
                ListTag targetList = root.getList("backfillTargets", Tag.TAG_STRING);
                for (int i = 0; i < targetList.size() && backfillTargets.size() < MAX_SETTLEMENTS; i++) {
                    String id = targetList.getString(i);
                    if (settlements.containsKey(id)) {
                        backfillTargets.add(id);
                    }
                }
            } else {
                for (SettlementRecord rec : settlements.values()) {
                    if (rec.status() == SettlementRecord.Status.PENDING
                            || rec.status() == SettlementRecord.Status.FAILED_NO_SITE) {
                        backfillTargets.add(rec.id());
                    }
                }
            }
            if (backfillBatchScoped && backfillTargets.isEmpty()) {
                backfillActive = false;
                backfillBatchScoped = false;
            }
        }
        rebuildJailIndexes();
        rebuildAllSettlementIndexes();
        rebuildOccupancyIndex();
    }
}
