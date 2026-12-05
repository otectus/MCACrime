package dev.otectus.mcacrime.guard;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.UUID;

/**
 * One player's commission as a village guard (0.8.0 review G1): the server's record, and the only source of an
 * officer's powers. One per player, for one village (dimension plus MCA village id), never inferred from a badge,
 * a band or a nameplate.
 *
 * @param officer        the player
 * @param dimension      the village's dimension
 * @param villageId      the MCA village id
 * @param status         active, suspended, revoked or resigned
 * @param revision       bumped on every change, so a screen or a task that captured an older one is stale
 * @param issuedAt       game time of the commission
 * @param endedAt        game time it was suspended, revoked or resigned; 0 while active
 * @param onDuty         whether the officer is on duty now
 * @param reason         why it was suspended or revoked, a translation key or empty
 * @param villageName    the village's name when the commission was issued, for presentation
 * @param completedTasks total guard tasks completed under this commission (0.8.1)
 */
public record GuardCommission(UUID officer, ResourceLocation dimension, int villageId, Status status, int revision,
                              long issuedAt, long endedAt, boolean onDuty, String reason, String villageName,
                              int completedTasks) {

    public enum Status {
        ACTIVE, SUSPENDED, REVOKED, RESIGNED;

        static Status parse(String raw) {
            for (Status status : values()) {
                if (status.name().equalsIgnoreCase(raw)) {
                    return status;
                }
            }
            return SUSPENDED; // an unreadable status grants nothing
        }
    }

    public GuardCommission(UUID officer, ResourceLocation dimension, int villageId, Status status, int revision,
                           long issuedAt, long endedAt, boolean onDuty, String reason, String villageName) {
        this(officer, dimension, villageId, status, revision, issuedAt, endedAt, onDuty, reason, villageName, 0);
    }

    public GuardCommission {
        reason = reason == null ? "" : reason;
        villageName = villageName == null ? "" : villageName.length() > 48 ? villageName.substring(0, 48) : villageName;
        revision = Math.max(0, revision);
        completedTasks = Math.max(0, completedTasks);
    }

    public boolean active() {
        return status == Status.ACTIVE;
    }

    public boolean serving(ResourceLocation dim, int village) {
        return active() && dimension.equals(dim) && villageId == village;
    }

    public GuardRank rank() {
        return GuardRank.forCompleted(completedTasks);
    }

    public GuardCommission duty(boolean on) {
        return new GuardCommission(officer, dimension, villageId, status, revision + 1, issuedAt, endedAt, on && active(),
                reason, villageName, completedTasks);
    }

    public GuardCommission end(Status next, long now, String why) {
        return new GuardCommission(officer, dimension, villageId, next, revision + 1, issuedAt, now, false, why,
                villageName, completedTasks);
    }

    public GuardCommission withCompletedTask() {
        return new GuardCommission(officer, dimension, villageId, status, revision + 1, issuedAt, endedAt, onDuty,
                reason, villageName, completedTasks + 1);
    }

    public GuardCommission reinstate() {
        return new GuardCommission(officer, dimension, villageId, Status.ACTIVE, revision + 1, issuedAt, 0L, false,
                "", villageName, completedTasks);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("officer", officer);
        tag.putString("dimension", dimension.toString());
        tag.putInt("village", villageId);
        tag.putString("status", status.name().toLowerCase(Locale.ROOT));
        tag.putInt("revision", revision);
        tag.putLong("issued", issuedAt);
        tag.putLong("ended", endedAt);
        tag.putBoolean("duty", onDuty);
        tag.putString("reason", reason);
        tag.putString("villageName", villageName);
        if (completedTasks > 0) {
            tag.putInt("completedTasks", completedTasks);
        }
        return tag;
    }

    @Nullable
    public static GuardCommission load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("officer") || !tag.contains("dimension")) {
            return null;
        }
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        if (dimension == null) {
            return null;
        }
        Status status = Status.parse(tag.getString("status"));
        return new GuardCommission(tag.getUUID("officer"), dimension, tag.getInt("village"), status,
                tag.getInt("revision"), tag.getLong("issued"), tag.getLong("ended"),
                tag.getBoolean("duty") && status == Status.ACTIVE, tag.getString("reason"),
                tag.getString("villageName"), Math.max(0, tag.getInt("completedTasks")));
    }
}
