package dev.otectus.mcacrime.facility;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A returnable deposit for release until a hearing. It says nothing about guilt: the charges stay open, the Heat stays,
 * and the rest of the term is served after the hearing unless the charges have been settled by then.
 *
 * @param sentence  the term that was paused, and the key of this row
 * @param cases     the charges that term answered for. Guards leave these alone until the hearing
 * @param heat      the prisoner's Heat when they were let out. More than that and the protection ends
 * @param remaining online ticks still to serve
 * @param deposit   what was or will be paid
 * @param payer     who paid and who is paid back, or null until somebody has
 * @param currency  the currency it was paid in
 * @param due       when the current stage ends: an unused offer lapses, a missed hearing forfeits
 */
public record PrisonBail(UUID sentence, UUID prisoner, String name, UUID jail, List<UUID> cases, long heat,
                         long remaining, long deposit, @Nullable UUID payer, String currency, Stage stage,
                         long created, long due) {
    static final int LIMIT = 1024;

    public enum Stage {
        /** The prisoner asked. Somebody with authority has to answer. */
        REQUESTED,
        /** Agreed, and waiting for the deposit. */
        OFFERED,
        /** Out, with a hearing to attend. */
        RELEASED,
        /** Ended well. The payer has not been online to receive the deposit yet. */
        REFUND_DUE,
        REFUNDED,
        FORFEITED,
        DENIED,
        /** Never paid for. */
        LAPSED
    }

    public PrisonBail {
        cases = List.copyOf(cases);
        name = PrisonRecords.clean(name, 64);
        currency = currency == null ? "" : currency;
    }

    public boolean closed() {
        return stage.ordinal() >= Stage.REFUNDED.ordinal();
    }

    /** Whether guards must leave this charge alone for now. */
    public boolean covers(UUID caseId) {
        return stage == Stage.RELEASED && cases.contains(caseId);
    }

    PrisonBail to(Stage next, long nextDue) {
        return new PrisonBail(sentence, prisoner, name, jail, cases, heat, remaining, deposit, payer, currency, next, created, nextDue);
    }

    PrisonBail paid(UUID by, String in, long hearing, long heatNow, long left, List<UUID> charges) {
        return new PrisonBail(sentence, prisoner, name, jail, charges, heatNow, left, deposit, by, in, Stage.RELEASED, created, hearing);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putUUID("sentence", sentence);
        tag.putUUID("prisoner", prisoner);
        tag.putString("name", name);
        tag.putUUID("jail", jail);
        var list = new ListTag();
        cases.forEach(id -> list.add(NbtUtils.createUUID(id)));
        tag.put("cases", list);
        tag.putLong("heat", heat);
        tag.putLong("remaining", remaining);
        tag.putLong("deposit", deposit);
        if (payer != null) tag.putUUID("payer", payer);
        tag.putString("currency", currency);
        tag.putString("stage", stage.name());
        tag.putLong("created", created);
        tag.putLong("due", due);
        return tag;
    }

    @Nullable
    static PrisonBail load(CompoundTag tag) {
        if (!tag.hasUUID("sentence") || !tag.hasUUID("prisoner") || !tag.hasUUID("jail")
                || !tag.contains("deposit", Tag.TAG_LONG) || tag.getLong("deposit") < 0
                || !tag.contains("remaining", Tag.TAG_LONG) || tag.getLong("remaining") <= 0
                || !tag.contains("heat", Tag.TAG_LONG) || tag.getLong("heat") < 0
                || !tag.contains("created", Tag.TAG_LONG) || tag.getLong("created") < 0
                || !tag.contains("due", Tag.TAG_LONG) || tag.getLong("due") < tag.getLong("created")
                || !tag.contains("cases", Tag.TAG_LIST) || tag.getString("currency").isBlank()
                || net.minecraft.resources.ResourceLocation.tryParse(tag.getString("currency")) == null) return null;
        Stage stage;
        try {
            stage = Stage.valueOf(tag.getString("stage"));
        } catch (IllegalArgumentException unknown) {
            return null;
        }
        boolean funded = stage == Stage.RELEASED || stage == Stage.REFUND_DUE
                || stage == Stage.REFUNDED || stage == Stage.FORFEITED;
        if (funded != tag.hasUUID("payer") || !funded && tag.contains("payer")) return null;
        var cases = new ArrayList<UUID>();
        for (var id : tag.getList("cases", Tag.TAG_INT_ARRAY)) {
            if (((net.minecraft.nbt.IntArrayTag) id).getAsIntArray().length != 4) return null;
            cases.add(NbtUtils.loadUUID(id));
        }
        if (funded && cases.isEmpty() || cases.size() != new java.util.HashSet<>(cases).size()) return null;
        return new PrisonBail(tag.getUUID("sentence"), tag.getUUID("prisoner"), tag.getString("name"), tag.getUUID("jail"),
                cases, tag.getLong("heat"), tag.getLong("remaining"), tag.getLong("deposit"),
                tag.hasUUID("payer") ? tag.getUUID("payer") : null, tag.getString("currency"), stage,
                tag.getLong("created"), tag.getLong("due"));
    }
}
