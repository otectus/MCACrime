package dev.otectus.mcacrime.guard;

import net.minecraft.nbt.CompoundTag;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * The durable receipt for one task's reward (0.8.0 review G4): written once when the outcome is verified, and paid
 * once. Keyed by the task's own id, so the same task can never be paid twice; whatever could not be delivered (a
 * full inventory, a currency that refused) stays owed here until the officer collects it.
 *
 * @param taskId   the task, and the receipt's identity
 * @param officer  who is owed
 * @param amount   the reward, in the active currency's units
 * @param paid     how much has been delivered so far
 * @param kind     the task kind, for the message
 * @param note     why the reward is what it is (a combined bounty, a refusal of a farmed arrest), or empty
 * @param at       game time it was written
 */
public record GuardReward(UUID taskId, UUID officer, long amount, long paid, String kind, String note, long at,
                          String currency) {

    public GuardReward(UUID taskId, UUID officer, long amount, long paid, String kind, String note, long at) {
        this(taskId, officer, amount, paid, kind, note, at, "");
    }

    public GuardReward {
        amount = Math.max(0L, amount);
        paid = Math.max(0L, Math.min(amount, paid));
        kind = kind == null ? "" : kind;
        note = note == null ? "" : note;
        currency = currency == null ? "" : currency;
    }

    public long owed() {
        return amount - paid;
    }

    public boolean settled() {
        return owed() <= 0L;
    }

    public GuardReward delivered(long more) {
        return new GuardReward(taskId, officer, amount, paid + Math.max(0L, more), kind, note, at, currency);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("task", taskId);
        tag.putUUID("officer", officer);
        tag.putLong("amount", amount);
        tag.putLong("paid", paid);
        tag.putString("kind", kind);
        tag.putString("note", note);
        tag.putLong("at", at);
        if (!currency.isEmpty()) {
            tag.putString("currency", currency);
        }
        return tag;
    }

    @Nullable
    public static GuardReward load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("task") || !tag.hasUUID("officer")) {
            return null;
        }
        return new GuardReward(tag.getUUID("task"), tag.getUUID("officer"), tag.getLong("amount"), tag.getLong("paid"),
                tag.getString("kind"), tag.getString("note"), tag.getLong("at"), tag.getString("currency"));
    }
}
