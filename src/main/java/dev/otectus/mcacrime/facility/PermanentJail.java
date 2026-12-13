package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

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
                            String templateId, boolean abandoned, boolean intakeDeferred) {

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
     */
    public record Slot(int index, BlockPos stand, @Nullable BlockPos door, boolean valid) {

        public Slot {
            stand = stand.immutable();
            door = door == null ? null : door.immutable();
        }

        public Slot invalid() {
            return new Slot(index, stand, door, false);
        }

        public Slot repaired() {
            return new Slot(index, stand, door, true);
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("index", index);
            tag.put("stand", dev.otectus.mcacrime.util.BlockPosNbt.write(stand));
            if (door != null) {
                tag.put("door", dev.otectus.mcacrime.util.BlockPosNbt.write(door));
            }
            tag.putBoolean("valid", valid);
            return tag;
        }

        static Slot load(CompoundTag tag) {
            return new Slot(tag.getInt("index"), dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "stand"),
                    tag.contains("door") ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "door") : null,
                    !tag.contains("valid") || tag.getBoolean("valid"));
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
    }

    /** Compatibility constructor preserving pre-0.9.7 13-argument callers. */
    public PermanentJail(UUID id, ResourceLocation dimension, int villageId, Origin origin, BlockPos min,
                         BlockPos max, BlockPos entrance, List<Slot> slots, int revision, State state, String name,
                         long createdAt, List<Placement> journal) {
        this(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name, createdAt, journal,
                "", "", "", false, false);
    }

    public boolean active() {
        return state == State.ACTIVE;
    }

    public boolean contains(ResourceLocation dim, BlockPos pos) {
        return dimension.equals(dim) && pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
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
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred);
    }

    public PermanentJail withState(State next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision + 1, next, name,
                createdAt, next == State.BUILDING ? journal : List.of(), settlementId, styleId, templateId,
                abandoned, intakeDeferred);
    }

    public PermanentJail withJournal(List<Placement> next) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, next, settlementId, styleId, templateId, abandoned, intakeDeferred);
    }

    public PermanentJail withVillageId(int nextVillageId) {
        return new PermanentJail(id, dimension, nextVillageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, journal, settlementId, styleId, templateId, abandoned, intakeDeferred);
    }

    public PermanentJail withSettlementMetadata(String nextSettlementId, String nextStyleId, String nextTemplateId,
                                                boolean nextAbandoned, boolean nextIntakeDeferred) {
        return new PermanentJail(id, dimension, villageId, origin, min, max, entrance, slots, revision, state, name,
                createdAt, journal, nextSettlementId, nextStyleId, nextTemplateId, nextAbandoned, nextIntakeDeferred);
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
        for (int i = 0; i < slotList.size() && slots.size() < MAX_SLOTS; i++) {
            Slot loaded = Slot.load(slotList.getCompound(i));
            if (loaded != null) {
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
        return new PermanentJail(tag.getUUID("id"), dimension, tag.contains("village") ? tag.getInt("village") : -1,
                Origin.parse(tag.getString("origin")), min, dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "max"),
                tag.contains("entrance") ? dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "entrance") : min, slots,
                tag.getInt("revision"), State.parse(tag.getString("state")), tag.getString("name"),
                tag.getLong("created"), journal,
                tag.getString("settlementId"), tag.getString("styleId"), tag.getString("templateId"),
                tag.getBoolean("abandoned"), tag.getBoolean("intakeDeferred"));
    }
}
