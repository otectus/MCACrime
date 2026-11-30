package dev.otectus.mcacrime.facility;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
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
 * The persisted half of permanent jails (0.8.0 review E, world schema 19): the jails, their slot occupancy, and
 * the world's provisioning policy.
 *
 * <p>Hosted by {@code CrimeWorldData}, which saves and loads it under the root keys below and supplies the two
 * things it cannot know: whether the store may be written (a future-schema or failed load is read-only, and so is
 * this), and how to mark the world data dirty. Every table is bounded; a full table refuses a new row rather than
 * evicting one, because silently forgetting a reservation is how two prisoners end up in one cell.
 */
public final class PermanentJailStore {

    public static final int MAX_JAILS = 512;
    public static final int MAX_OCCUPANCY = 4096;
    public static final int MAX_PROVISIONED = 4096;

    static final String TAG_JAILS = "permanentJails";
    static final String TAG_OCCUPANCY = "cellOccupancy";
    static final String TAG_POLICY = "jailProvisioning";
    static final String TAG_AUTO = "autoCommissionJails";
    static final String TAG_INITIALISED = "jailPolicyInitialized";
    static final String TAG_PROVISIONED = "provisionedVillages";

    private final BooleanSupplier writable;
    private final Runnable dirty;
    private final Map<UUID, PermanentJail> jails = new LinkedHashMap<>();
    private final Map<String, CellOccupancy> occupancy = new LinkedHashMap<>();
    private final Set<String> provisioned = new LinkedHashSet<>();
    /** A fresh store is a new world's: permanent jails preferred, settlements commissioned. */
    private JailProvisioning policy = JailProvisioning.PREFER_PERMANENT;
    private boolean autoCommission = true;
    private boolean initialised;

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

    // --- policy ------------------------------------------------------------------------------------------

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

    /**
     * Decides a brand-new store's policy once (0.8.0 review E2). A world younger than {@code newWorldTicks} when
     * MCA: Crime first saw it is new: permanent jails, commissioned. An older world had villages before this mod
     * did, so it keeps the legacy behaviour and is never filled with jails on its own.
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

    /** Remembers that a village has had its one commissioning, whatever became of it. */
    public boolean markProvisioned(String villageKey) {
        if (villageKey == null || provisioned.contains(villageKey) || provisioned.size() >= MAX_PROVISIONED
                || !write()) {
            return false;
        }
        provisioned.add(villageKey);
        return true;
    }

    // --- jails --------------------------------------------------------------------------------------------------

    public List<PermanentJail> jails() {
        return new ArrayList<>(jails.values());
    }

    @Nullable
    public PermanentJail jail(@Nullable UUID id) {
        return id == null ? null : jails.get(id);
    }

    /** Stores a jail, replacing the row with its id. A new id is refused once the table is full. */
    public boolean put(PermanentJail jail) {
        if (jail == null || !jails.containsKey(jail.id()) && jails.size() >= MAX_JAILS || !write()) {
            return false;
        }
        jails.put(jail.id(), jail);
        return true;
    }

    public boolean remove(UUID id) {
        if (id == null || !jails.containsKey(id) || !write()) {
            return false;
        }
        jails.remove(id);
        occupancy.values().removeIf(row -> row.jailId().equals(id));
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
        for (CellOccupancy row : occupancy.values()) {
            if (row.prisoner().equals(prisoner) && row.live(now)) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }

    /**
     * Claims one slot for one prisoner, atomically: refused when the slot holds anybody live, when the prisoner
     * already holds a slot, or when the table is full. A lapsed reservation in the slot is replaced.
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
        return true;
    }

    /** Replaces an existing row (reserved to occupied). */
    public boolean update(CellOccupancy row) {
        if (row == null || !occupancy.containsKey(row.key()) || !write()) {
            return false;
        }
        occupancy.put(row.key(), row);
        return true;
    }

    /** Releases whatever this prisoner holds, exactly once. Returns the released row. */
    public Optional<CellOccupancy> release(@Nullable UUID prisoner) {
        if (prisoner == null) {
            return Optional.empty();
        }
        for (Map.Entry<String, CellOccupancy> entry : occupancy.entrySet()) {
            if (entry.getValue().prisoner().equals(prisoner)) {
                if (!write()) {
                    return Optional.empty();
                }
                occupancy.remove(entry.getKey());
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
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
        return lapsed.size();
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
        ListTag provisionedList = new ListTag();
        provisioned.forEach(key -> provisionedList.add(StringTag.valueOf(key)));
        root.put(TAG_PROVISIONED, provisionedList);
    }

    /** Reads the tables; a malformed row is handed to {@code quarantine} rather than dropped. */
    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        jails.clear();
        occupancy.clear();
        provisioned.clear();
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
        ListTag provisionedList = root.getList(TAG_PROVISIONED, Tag.TAG_STRING);
        for (int i = 0; i < provisionedList.size() && provisioned.size() < MAX_PROVISIONED; i++) {
            provisioned.add(provisionedList.getString(i));
        }
    }
}
