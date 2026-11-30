package dev.otectus.mcacrime.facility;

import net.minecraft.nbt.CompoundTag;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * One permanent cell slot held for one sentence or custody episode (0.8.0 review E1/E4).
 *
 * <p>At most one row per slot and one per prisoner, written once and released once. A reservation becomes an
 * occupancy when the prisoner arrives; an unconsumed reservation lapses at {@code expiresAt}, so an escort that
 * never arrives cannot hold a village's cell for ever.
 *
 * @param jailId     the jail
 * @param slot       the slot's index in it
 * @param prisoner   who it is held for
 * @param sentenceId the sentence (or NPC custody sentence) it is held for, or null when none was assigned yet
 * @param occupied   false while reserved, true once the prisoner is inside
 * @param since      game time of the reservation
 * @param expiresAt  when an unconsumed reservation lapses; ignored once occupied
 */
public record CellOccupancy(UUID jailId, int slot, UUID prisoner, @Nullable UUID sentenceId, boolean occupied,
                            long since, long expiresAt) {

    /** The table key: one row per slot. */
    public String key() {
        return key(jailId, slot);
    }

    public static String key(UUID jail, int slot) {
        return jail + "#" + slot;
    }

    public boolean live(long now) {
        return occupied || now < expiresAt;
    }

    public CellOccupancy occupy(@Nullable UUID sentence) {
        return new CellOccupancy(jailId, slot, prisoner, sentence == null ? sentenceId : sentence, true, since,
                expiresAt);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("jail", jailId);
        tag.putInt("slot", slot);
        tag.putUUID("prisoner", prisoner);
        if (sentenceId != null) {
            tag.putUUID("sentence", sentenceId);
        }
        tag.putBoolean("occupied", occupied);
        tag.putLong("since", since);
        tag.putLong("expires", expiresAt);
        return tag;
    }

    @Nullable
    public static CellOccupancy load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("jail") || !tag.hasUUID("prisoner")) {
            return null;
        }
        return new CellOccupancy(tag.getUUID("jail"), tag.getInt("slot"), tag.getUUID("prisoner"),
                tag.hasUUID("sentence") ? tag.getUUID("sentence") : null, tag.getBoolean("occupied"),
                tag.getLong("since"), tag.getLong("expires"));
    }
}
