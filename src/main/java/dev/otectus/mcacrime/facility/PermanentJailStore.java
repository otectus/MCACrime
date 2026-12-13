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
        return backfillActive;
    }

    public boolean setBackfillActive(boolean on) {
        if (!write()) {
            return false;
        }
        backfillActive = on;
        return true;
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
        if (jail == null || (!jails.containsKey(jail.id()) && jails.size() >= MAX_JAILS) || !write()) {
            return false;
        }
        jails.put(jail.id(), jail);
        rebuildJailIndexes();
        return true;
    }

    public boolean remove(UUID id) {
        if (id == null || !jails.containsKey(id) || !write()) {
            return false;
        }
        jails.remove(id);
        occupancy.values().removeIf(row -> row.jailId().equals(id));
        rebuildJailIndexes();
        rebuildOccupancyIndex();
        return true;
    }

    // --- occupancy ------------------------------------------------------------------------------------------------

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
        if (row == null || at(row.jailId(), row.slot(), now) != null || forPrisoner(row.prisoner(), now).isPresent()) {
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
        if (row == null || !occupancy.containsKey(row.key()) || !write()) {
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

    private void rebuildJailIndexes() {
        jailsByDimension.clear();
        jailBySettlement.clear();
        for (PermanentJail jail : jails.values()) {
            jailsByDimension.computeIfAbsent(jail.dimension(), k -> new ArrayList<>()).add(jail);
            if (!jail.settlementId().isEmpty() && jail.state() != PermanentJail.State.RETIRED) {
                jailBySettlement.put(jail.settlementId(), jail);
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
        ListTag jailList = new ListTag();
        jails.values().forEach(jail -> jailList.add(jail.save()));
        root.put(TAG_JAILS, jailList);
        ListTag occupancyList = new ListTag();
        occupancy.values().forEach(row -> occupancyList.add(row.save()));
        root.put(TAG_OCCUPANCY, occupancyList);
        root.putString(TAG_POLICY, policy.name());
        root.putBoolean(TAG_AUTO, autoCommission);
        root.putBoolean(TAG_INITIALISED, initialised);
        root.putBoolean(TAG_BACKFILL_ACTIVE, backfillActive);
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
        jails.clear();
        occupancy.clear();
        provisioned.clear();
        settlements.clear();
        pendingDoorOpens.clear();

        ListTag jailList = root.getList(TAG_JAILS, Tag.TAG_COMPOUND);
        for (int i = 0; i < jailList.size(); i++) {
            PermanentJail jail = PermanentJail.load(jailList.getCompound(i));
            if (jail == null || jails.size() >= MAX_JAILS) {
                quarantine.accept("permanent jail", jailList.getCompound(i));
            } else {
                jails.put(jail.id(), jail);
            }
        }
        ListTag occupancyList = root.getList(TAG_OCCUPANCY, Tag.TAG_COMPOUND);
        for (int i = 0; i < occupancyList.size(); i++) {
            CellOccupancy row = CellOccupancy.load(occupancyList.getCompound(i));
            if (row == null || occupancy.size() >= MAX_OCCUPANCY) {
                quarantine.accept("cell occupancy", occupancyList.getCompound(i));
            } else {
                occupancy.put(row.key(), row);
            }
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
        rebuildJailIndexes();
        rebuildAllSettlementIndexes();
        rebuildOccupancyIndex();
    }
}
