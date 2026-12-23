package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A settlement-owned jail (0.8.0 review E1): a building that outlives every sentence served in it.
 *
 * <p>Deliberately not a {@code HoldingCell}, which is a prisoner-owned temporary structure with a restoration
 * journal. Nothing here ever restores the ground: no release, death, escape, logout, retention sweep or disabled
 * setting takes a permanent jail down. Occupancy is not stored on this row either; each cell slot is occupied by
 * a separate {@link CellOccupancy}, so a building's lifetime and one sentence's stay are never the same record.
 *
 * <p>A {@link Origin#COMMISSIONED} jail carries a construction journal only while it is being built
 * ({@link State#BUILDING}); an interrupted build is rolled back on the next load, where the world still matches
 * what was placed, and the row then discarded.
 *
 * @param id         stable identity
 * @param dimension  where it stands
 * @param villageId  the MCA village whose jurisdiction it serves, or -1
 * @param origin     how it came to exist
 * @param min        the inclusive bounds' low corner
 * @param max        the inclusive bounds' high corner
 * @param entrance   where a released prisoner is let out: outside, on the ground, by the door
 * @param slots      the cells
 * @param revision   bumped on every change to the building's validity
 * @param state      building, active or retired
 * @param name       a display name
 * @param createdAt  game time it was registered
 * @param journal    the construction journal, empty unless {@code state} is {@code BUILDING}
 */
public record PermanentJail(UUID id, ResourceLocation dimension, int villageId, Origin origin, BlockPos min,
                            BlockPos max, BlockPos entrance, List<Slot> slots, int revision, State state, String name,
                            long createdAt, List<Placement> journal, String settlementId, String styleId,
                            String templateId, boolean abandoned, boolean intakeDeferred,
                            @Nullable BlockPos protectionMin, @Nullable BlockPos protectionMax,
                            @Nullable BlockPos releaseOverride) {

    /** How a jail came to exist. Decides nothing about demolition: none is ever demolished. */
    public enum Origin {
        /** Built by players and registered with {@code /crime facility register}. */
        PLAYER_BUILT,
        /** An MCA prison building the village already had, adopted as it stands. */
        MCA_PRISON,
        /** Built by MCA: Crime's commissioning, explicitly or by the bounded settlement pass. */
        COMMISSIONED;

        public static Origin parse(String raw) {
            for (Origin origin : values()) {
                if (origin.name().equalsIgnoreCase(raw)) {
                    return origin;
                }
            }
            return PLAYER_BUILT; // the conservative reading: never treated as ours to touch
        }
    }

    /** Where the jail is in its life. */
    public enum State {
        BUILDING, ACTIVE, RETIRED;

        public static State parse(String raw) {
            for (State state : values()) {
                if (state.name().equalsIgnoreCase(raw)) {
                    return state;
                }
            }
            return ACTIVE;
        }
    }

    /**
     * One cell.
     *
     * @param index  stable within the jail
     * @param stand  where the prisoner stands inside it
     * @param door   the lower half of its cell door, or null when the cell has none of ours
     * @param valid  false once a validation pass found it broken; a broken cell takes nobody new
     * @param min    inclusive low corner of the cell's interior volume, or null for legacy records
     * @param max    inclusive high corner of the cell's interior volume, or null for legacy records
     */
    public record Slot(int index, BlockPos stand, @Nullable BlockPos door, boolean valid,
                       @Nullable BlockPos min, @Nullable BlockPos max, @Nullable BlockPos bed, boolean disabled) {

        public Slot(int index, BlockPos stand, @Nullable BlockPos door, boolean valid,
                    @Nullable BlockPos min, @Nullable BlockPos max, @Nullable BlockPos bed) {
            this(index, stand, door, valid, min, max, bed, false);
        }

        public Slot withDisabled(boolean next) {
            return new Slot(index, stand, door, valid, min, max, bed, next);
        }

        public Slot(int index, BlockPos stand, @Nullable BlockPos door, boolean valid,
                    @Nullable BlockPos min, @Nullable BlockPos max) {
            this(index, stand, door, valid, min, max, null);
        }

        public Slot {
            bed = bed == null ? null : bed.immutable();
            stand = stand.immutable();
            door = door == null ? null : door.immutable();
            if (min != null && max != null) {
                BlockPos normMin = new BlockPos(
                        Math.min(min.getX(), max.getX()),
                        Math.min(min.getY(), max.getY()),
                        Math.min(min.getZ(), max.getZ()));
                BlockPos normMax = new BlockPos(
                        Math.max(min.getX(), max.getX()),
                        Math.max(min.getY(), max.getY()),
                        Math.max(min.getZ(), max.getZ()));
                min = normMin;
                max = normMax;
            } else {
                min = null;
                max = null;
            }
        }

        /** Compatibility constructor for slots without explicit interior bounds. */
        public Slot(int index, BlockPos stand, @Nullable BlockPos door, boolean valid) {
            this(index, stand, door, valid, null, null);
        }

        public Slot invalid() {
            return new Slot(index, stand, door, false, min, max, bed, disabled);
        }

        public Slot repaired() {
            return new Slot(index, stand, door, true, min, max, bed, disabled);
        }

        public Slot withBounds(@Nullable BlockPos nextMin, @Nullable BlockPos nextMax) {
            return new Slot(index, stand, door, valid, nextMin, nextMax, bed, disabled);
        }

        public Slot withBoundsAndBed(@Nullable BlockPos nextMin, @Nullable BlockPos nextMax, @Nullable BlockPos nextBed) {
            return new Slot(index, stand, door, valid, nextMin, nextMax, nextBed != null ? nextBed : bed, disabled);
        }

        public boolean hasBounds() {
            return min != null && max != null;
        }

        /** Whether {@code pos} lies strictly within the cell's usable interior block volume. */
        public boolean containsInterior(@Nullable BlockPos pos) {
            if (pos == null) {
                return false;
            }
            if (hasBounds()) {
                return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                        && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                        && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
            }
            return Math.abs(pos.getX() - stand.getX()) <= 1
                    && pos.getY() >= stand.getY() && pos.getY() <= stand.getY() + 2
                    && Math.abs(pos.getZ() - stand.getZ()) <= 1;
        }

        /**
         * Continuous position check for entity containment. Allows pressing up against thin centred
         * bars/doors ({@code ±0.45} blocks horizontally beyond the interior edge) while rejecting
         * positions across the doorway midline ({@code ±0.50}) or in adjacent cells/corridors.
         */
        public boolean containsPosition(@Nullable Vec3 pos) {
            if (pos == null) {
                return false;
            }
            if (hasBounds()) {
                return pos.x >= min.getX() - 0.45D && pos.x <= max.getX() + 1.45D
                        && pos.y >= min.getY() - 0.1D && pos.y <= max.getY() + 1.0D
                        && pos.z >= min.getZ() - 0.45D && pos.z <= max.getZ() + 1.45D;
            }
            return pos.x >= stand.getX() - 1.45D && pos.x <= stand.getX() + 2.45D
                    && pos.y >= stand.getY() - 0.1D && pos.y <= stand.getY() + 3.0D
                    && pos.z >= stand.getZ() - 1.45D && pos.z <= stand.getZ() + 2.45D;
        }

        /** Whether {@code pos} is inside the cell's interior or enclosing walls/floor/ceiling/door shell. */
        public boolean containsShell(@Nullable BlockPos pos) {
            if (pos == null) {
                return false;
            }
            if (hasBounds()) {
                return pos.getX() >= min.getX() - 1 && pos.getX() <= max.getX() + 1
                        && pos.getY() >= min.getY() - 1 && pos.getY() <= max.getY() + 1
                        && pos.getZ() >= min.getZ() - 1 && pos.getZ() <= max.getZ() + 1;
            }
            return Math.abs(pos.getX() - stand.getX()) <= 2
                    && pos.getY() >= stand.getY() - 1 && pos.getY() <= stand.getY() + 3
                    && Math.abs(pos.getZ() - stand.getZ()) <= 2;
        }

        /** Bounding Chebyshev radius around {@link #stand} enclosing the full cell interior. */
        public int anchorRadius() {
            if (!hasBounds()) {
                return 2;
            }
            int dx = Math.max(Math.abs(stand.getX() - min.getX()), Math.abs(max.getX() - stand.getX()));
            int dy = Math.max(Math.abs(stand.getY() - min.getY()), Math.abs(max.getY() - stand.getY()));
            int dz = Math.max(Math.abs(stand.getZ() - min.getZ()), Math.abs(max.getZ() - stand.getZ()));
            return Math.max(1, Math.max(dx, Math.max(dy, dz)));
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("index", index);
            tag.put("stand", dev.otectus.mcacrime.util.BlockPosNbt.write(stand));
            if (door != null) {
                tag.put("door", dev.otectus.mcacrime.util.BlockPosNbt.write(door));
            }
            if (disabled) tag.putBoolean("disabled", true);
            if (bed != null) tag.putLong("bedFoot", bed.asLong());
            tag.putBoolean("valid", valid);
            if (min != null && max != null) {
                tag.put("min", dev.otectus.mcacrime.util.BlockPosNbt.write(min));
                tag.put("max", dev.otectus.mcacrime.util.BlockPosNbt.write(max));
            }
            return tag;
        }

        static Slot load(CompoundTag tag) {
            BlockPos min = tag.contains("min")
                    ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "min") : null;
            BlockPos max = tag.contains("max")
                    ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "max") : null;
            return new Slot(tag.getInt("index"), dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "stand"),
                    tag.contains("door") ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "door") : null,
                    !tag.contains("valid") || tag.getBoolean("valid"),
                    min, max, tag.contains("bedFoot") ? BlockPos.of(tag.getLong("bedFoot")) : null,
                    tag.contains("disabled") && (!tag.contains("disabled", Tag.TAG_BYTE) || tag.getBoolean("disabled")));
        }
    }

    /** One block of a construction in progress: what was there, and what was put there. */
    public record Placement(BlockPos pos, CompoundTag original, CompoundTag placed) {

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.put("pos", dev.otectus.mcacrime.util.BlockPosNbt.write(pos));
            tag.put("original", original);
            tag.put("placed", placed);
            return tag;
        }

        static Placement load(CompoundTag tag) {
            return new Placement(dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "pos"), tag.getCompound("original"),
                    tag.getCompound("placed"));
        }
    }

    /** A ceiling on cells per jail, enforced on load and on registration. */
    public static final int MAX_SLOTS = 16;
    /** A ceiling on a construction journal; validated before commit so entries are never truncated silently. */
    public static final int MAX_JOURNAL = 4096;

    public PermanentJail {
        min = min.immutable();
        max = max.immutable();
        entrance = entrance.immutable();
        slots = List.copyOf(slots.size() > MAX_SLOTS ? slots.subList(0, MAX_SLOTS) : slots);
        if (journal.size() > MAX_JOURNAL) {
            throw new IllegalArgumentException("PermanentJail construction journal exceeds MAX_JOURNAL ("
                    + journal.size() + " > " + MAX_JOURNAL + ")");
        }
        journal = List.copyOf(journal);
        name = name == null ? "" : name.length() > 48 ? name.substring(0, 48) : name;
        revision = Math.max(0, revision);
        settlementId = settlementId == null ? "" : settlementId;
        styleId = styleId == null ? "" : styleId;
        templateId = templateId == null ? "" : templateId;
        if (protectionMin != null && protectionMax != null) {
            BlockPos pMin = new BlockPos(
                    Math.min(min.getX(), Math.min(protectionMin.getX(), protectionMax.getX())),
                    Math.min(min.getY(), Math.min(protectionMin.getY(), protectionMax.getY())),
                    Math.min(min.getZ(), Math.min(protectionMin.getZ(), protectionMax.getZ())));
            BlockPos pMax = new BlockPos(
                    Math.max(max.getX(), Math.max(protectionMin.getX(), protectionMax.getX())),
                    Math.max(max.getY(), Math.max(protectionMin.getY(), protectionMax.getY())),
                    Math.max(max.getZ(), Math.max(protectionMin.getZ(), protectionMax.getZ())));
            protectionMin = pMin;
            protectionMax = pMax;
        } else {
            protectionMin = min;
            protectionMax = max;
        }
        releaseOverride = releaseOverride == null ? null : releaseOverride.immutable();
    }

    /** Compatibility constructor preserving 1.0.1-1.0.2 20-argument callers. */
    public PermanentJail(UUID id, ResourceLocation dimension, int villageId, Origin origin, BlockPos min,
                         BlockPos max, BlockPos entrance, List<Slot> slots, int revision, State state, String name,
                         long createdAt, List<Placement> journal, String settlementId, String styleId,
                         String templateId, boolean abandoned, boolean intakeDeferred,
                         @Nullable BlockPos protectionMin, @Nullable BlockPos protectionMax) {
        this(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name, createdAt, journal,
                settlementId, styleId, templateId, abandoned, intakeDeferred, protectionMin, protectionMax, null);
    }

    /** Compatibility constructor preserving 0.9.7-1.0.0 18-argument callers. */
    public PermanentJail(UUID id, ResourceLocation dimension, int villageId, Origin origin, BlockPos min,
                         BlockPos max, BlockPos entrance, List<Slot> slots, int revision, State state, String name,
                         long createdAt, List<Placement> journal, String settlementId, String styleId,
                         String templateId, boolean abandoned, boolean intakeDeferred) {
        this(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name, createdAt, journal,
                settlementId, styleId, templateId, abandoned, intakeDeferred, null, null, null);
    }

    /** Compatibility constructor preserving pre-0.9.7 13-argument callers. */
    public PermanentJail(UUID id, ResourceLocation dimension, int villageId, Origin origin, BlockPos min,
                         BlockPos max, BlockPos entrance, List<Slot> slots, int revision, State state, String name,
                         long createdAt, List<Placement> journal) {
        this(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name, createdAt, journal,
                "", "", "", false, false, null, null, null);
    }

    public boolean hasReleaseOverride() {
        return releaseOverride != null;
    }

    public boolean active() {
        return state == State.ACTIVE;
    }

    public boolean contains(ResourceLocation dim, BlockPos pos) {
        return dimension.equals(dim) && pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    /**
     * Pure geometric check for whether {@code pos} lies inside this prison's operational interior,
     * keeping legacy commissioned exterior landings accounted for.
     */
    public boolean isInsideOperationalPrison(BlockPos pos) {
        if (pos == null || !contains(dimension, pos)) {
            return false;
        }
        if (origin == Origin.COMMISSIONED && contains(dimension, entrance)) {
            for (Slot slot : slots) {
                if (slot.containsShell(pos)) {
                    return true;
                }
            }
            boolean entOnWest = entrance.getX() == min.getX();
            boolean entOnEast = entrance.getX() == max.getX();
            boolean entOnNorth = entrance.getZ() == min.getZ();
            boolean entOnSouth = entrance.getZ() == max.getZ();
            if ((entOnWest && pos.getX() == min.getX() && Math.abs(pos.getZ() - entrance.getZ()) <= 1)
                    || (entOnEast && pos.getX() == max.getX() && Math.abs(pos.getZ() - entrance.getZ()) <= 1)
                    || (entOnNorth && pos.getZ() == min.getZ() && Math.abs(pos.getX() - entrance.getX()) <= 1)
                    || (entOnSouth && pos.getZ() == max.getZ() && Math.abs(pos.getX() - entrance.getX()) <= 1)) {
                return Math.abs(pos.getY() - entrance.getY()) <= 2;
            }
        }
        return true;
    }

    public boolean containsProtection(ResourceLocation dim, BlockPos pos) {
        return dimension.equals(dim)
                && pos.getX() >= protectionMin.getX() && pos.getX() <= protectionMax.getX()
                && pos.getY() >= protectionMin.getY() && pos.getY() <= protectionMax.getY()
                && pos.getZ() >= protectionMin.getZ() && pos.getZ() <= protectionMax.getZ();
    }

    @Nullable
    public Slot slot(int index) {
        for (Slot slot : slots) {
            if (slot.index() == index) {
                return slot;
            }
        }
        return null;
    }

    public PermanentJail withSlots(List<Slot> next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, next, revision + 1, state, name,
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred,
                protectionMin, protectionMax, releaseOverride);
    }

    /** A new layout on the same registration. Preserves any manual release override. */
    public PermanentJail withLayout(BlockPos nextMin, BlockPos nextMax, BlockPos nextEntrance, List<Slot> next) {
        BlockPos nextProtMin = new BlockPos(
                Math.min(nextMin.getX(), protectionMin.getX()),
                Math.min(nextMin.getY(), protectionMin.getY()),
                Math.min(nextMin.getZ(), protectionMin.getZ()));
        BlockPos nextProtMax = new BlockPos(
                Math.max(nextMax.getX(), protectionMax.getX()),
                Math.max(nextMax.getY(), protectionMax.getY()),
                Math.max(nextMax.getZ(), protectionMax.getZ()));
        return new PermanentJail(id, dimension, villageId, origin, nextMin, nextMax, nextEntrance, next, revision + 1,
                state, name, createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred,
                nextProtMin, nextProtMax, releaseOverride);
    }

    public PermanentJail withName(String next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision + 1, state, next,
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred,
                protectionMin, protectionMax, releaseOverride);
    }

    public PermanentJail withState(State next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision + 1, next, name,
                createdAt, next == State.BUILDING ? journal : List.of(), settlementId, styleId, templateId,
                abandoned, intakeDeferred, protectionMin, protectionMax, releaseOverride);
    }

    /** Atomically updates lifecycle state and reconciled cell slots in one revision, preserving all metadata. */
    public PermanentJail withStateAndSlots(State next, List<Slot> nextSlots) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, nextSlots, revision + 1, next,
                name, createdAt, next == State.BUILDING ? journal : List.of(), settlementId, styleId, templateId,
                abandoned, intakeDeferred, protectionMin, protectionMax, releaseOverride);
    }

    public PermanentJail withJournal(List<Placement> next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, next, settlementId, styleId, templateId, abandoned, intakeDeferred,
                protectionMin, protectionMax, releaseOverride);
    }

    public PermanentJail withVillageId(int nextVillageId) {
        return new PermanentJail(id, dimension, nextVillageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred,
                protectionMin, protectionMax, releaseOverride);
    }

    public PermanentJail withSettlementMetadata(String nextSettlementId, String nextStyleId, String nextTemplateId,
                                                boolean nextAbandoned, boolean nextIntakeDeferred) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, journal, nextSettlementId, nextStyleId, nextTemplateId, nextAbandoned, nextIntakeDeferred,
                protectionMin, protectionMax, releaseOverride);
    }

    /** Sets or clears the optional manual release point on this registration without touching detected exits. */
    public PermanentJail withReleaseOverride(@Nullable BlockPos next) {
        BlockPos normalized = next == null ? null : next.immutable();
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision + 1, state, name,
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred,
                protectionMin, protectionMax, normalized);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("dimension", dimension.toString());
        tag.putInt("village", villageId);
        tag.putString("origin", origin.name().toLowerCase(Locale.ROOT));
        tag.put("min", dev.otectus.mcacrime.util.BlockPosNbt.write(min));
        tag.put("max", dev.otectus.mcacrime.util.BlockPosNbt.write(max));
        tag.put("entrance", dev.otectus.mcacrime.util.BlockPosNbt.write(entrance));
        ListTag slotList = new ListTag();
        slots.forEach(slot -> slotList.add(slot.save()));
        tag.put("slots", slotList);
        tag.putInt("revision", revision);
        tag.putString("state", state.name().toLowerCase(Locale.ROOT));
        tag.putString("name", name);
        tag.putLong("created", createdAt);
        if (!journal.isEmpty()) {
            ListTag journalList = new ListTag();
            journal.forEach(placement -> journalList.add(placement.save()));
            tag.put("journal", journalList);
        }
        if (!settlementId.isEmpty()) {
            tag.putString("settlementId", settlementId);
        }
        if (!styleId.isEmpty()) {
            tag.putString("styleId", styleId);
        }
        if (!templateId.isEmpty()) {
            tag.putString("templateId", templateId);
        }
        if (abandoned) {
            tag.putBoolean("abandoned", true);
        }
        if (intakeDeferred) {
            tag.putBoolean("intakeDeferred", true);
        }
        if (!protectionMin.equals(min) || !protectionMax.equals(max)) {
            tag.put("protectionMin", dev.otectus.mcacrime.util.BlockPosNbt.write(protectionMin));
            tag.put("protectionMax", dev.otectus.mcacrime.util.BlockPosNbt.write(protectionMax));
        }
        if (releaseOverride != null) {
            tag.put("releaseOverride", dev.otectus.mcacrime.util.BlockPosNbt.write(releaseOverride));
        }
        return tag;
    }

    /** A row from NBT, or null when it is malformed or exceeds storage ceilings (the caller quarantines it). */
    @Nullable
    public static PermanentJail load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.contains("dimension") || !tag.contains("min")
                || !tag.contains("max")) {
            return null;
        }
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        if (dimension == null) {
            return null;
        }
        List<Slot> slots = new ArrayList<>();
        ListTag slotList = tag.getList("slots", Tag.TAG_COMPOUND);
        if (slotList.size() > MAX_SLOTS) return null;
        var beds = new java.util.HashSet<BlockPos>();
        for (int i = 0; i < slotList.size(); i++) {
            if (slotList.getCompound(i).contains("bedFoot")
                    && !slotList.getCompound(i).contains("bedFoot", Tag.TAG_LONG)) return null;
            Slot loaded = Slot.load(slotList.getCompound(i));
            if (loaded != null) {
                if (loaded.bed() != null && !beds.add(loaded.bed())) return null;
                slots.add(loaded);
            }
        }
        List<Placement> journal = new ArrayList<>();
        ListTag journalList = tag.getList("journal", Tag.TAG_COMPOUND);
        if (journalList.size() > MAX_JOURNAL) {
            return null;
        }
        for (int i = 0; i < journalList.size(); i++) {
            journal.add(Placement.load(journalList.getCompound(i)));
        }
        BlockPos min = dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "min");
        BlockPos max = dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "max");
        BlockPos protMin = tag.contains("protectionMin")
                ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "protectionMin") : null;
        BlockPos protMax = tag.contains("protectionMax")
                ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "protectionMax") : null;
        BlockPos releaseOverride = null;
        if (tag.contains("releaseOverride")) {
            if (!tag.contains("releaseOverride", Tag.TAG_COMPOUND) && !tag.contains("releaseOverride", Tag.TAG_INT_ARRAY)) {
                return null;
            }
            releaseOverride = dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "releaseOverride");
        }
        return new PermanentJail(tag.getUUID("id"), dimension, tag.contains("village") ? tag.getInt("village") : -1,
                Origin.parse(tag.getString("origin")), min, max,
                tag.contains("entrance") ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "entrance") : min, slots,
                tag.getInt("revision"), State.parse(tag.getString("state")), tag.getString("name"),
                tag.getLong("created"), journal,
                tag.getString("settlementId"), tag.getString("styleId"), tag.getString("templateId"),
                tag.getBoolean("abandoned"), tag.getBoolean("intakeDeferred"), protMin, protMax, releaseOverride);
    }
}
