package dev.otectus.mcacrime.evidence;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One piece of material attached to a case (0.8.0 review I1).
 *
 * <p>An attachment supports an investigation; it never authorises an arrest, and nothing in the legal pipeline reads
 * one. {@link #admissible()} separates the two kinds there are: facts the server itself recorded (what a witness
 * observed, goods it returned, a scene it saw, a capture it verified), and claims somebody made (a note, an item handed
 * in, a photograph whose content the server never saw). A claim is kept and shown as a claim and never becomes an
 * identity or a crime.
 *
 * @param id         stable identity
 * @param caseId     the case (crime record) it belongs to
 * @param kind       what it is
 * @param provider   {@code native}, or the optional mod that produced it
 * @param reference  the provider's own bounded reference: an observation id, a goods transaction, a frame id; together
 *                   with kind and provider it is what makes a copy a duplicate rather than a second witness
 * @param collector  who attached it, when a player did
 * @param createdAt  game time
 * @param dimension  where the material comes from
 * @param position   the same, as a block
 * @param admissible whether its facts are server-recorded rather than claimed
 * @param subject    the identity its facts concern, only when the server itself established it
 * @param facts      bounded presentation facts, already redacted
 */
public record EvidenceAttachment(UUID id, UUID caseId, Kind kind, String provider, String reference,
                                 @Nullable UUID collector, long createdAt, ResourceLocation dimension, BlockPos position,
                                 boolean admissible, @Nullable UUID subject, Map<String, String> facts) {

    public static final int MAX_FACTS = 8;
    public static final int MAX_FACT_KEY = 32;
    public static final int MAX_FACT_VALUE = 160;
    public static final int MAX_REFERENCE = 96;

    public enum Kind {
        /** A witness's server-recorded observation of the act. */
        WITNESS_ACCOUNT,
        /** Stolen goods the server returned to their owner. */
        RECOVERED_GOODS,
        /** A rescue, capture or handover the server saw happen. */
        SCENE,
        /** Free text: an unverified claim. */
        NOTE,
        /** An item handed in: a descriptive attachment, its content unverified. */
        ITEM,
        /** A photograph; admissible only when the server verified the capture. */
        PHOTOGRAPH;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        @Nullable
        public static Kind parse(@Nullable String raw) {
            if (raw != null) {
                for (Kind kind : values()) {
                    if (kind.name().equalsIgnoreCase(raw)) {
                        return kind;
                    }
                }
            }
            return null;
        }
    }

    public EvidenceAttachment {
        provider = provider == null || provider.isBlank() ? "native" : clip(provider, 32);
        reference = reference == null ? "" : clip(reference, MAX_REFERENCE);
        position = position == null ? BlockPos.ZERO : position.immutable();
        facts = boundFacts(facts);
    }

    /** What makes a second submission of the same material a duplicate, within one case. */
    public String fingerprint() {
        return kind.id() + ":" + provider + ":" + reference;
    }

    static Map<String, String> boundFacts(@Nullable Map<String, String> raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw != null) {
            for (Map.Entry<String, String> entry : raw.entrySet()) {
                if (out.size() >= MAX_FACTS) {
                    break;
                }
                if (entry.getKey() != null && entry.getValue() != null && !entry.getKey().isBlank()) {
                    out.put(clip(entry.getKey(), MAX_FACT_KEY), clip(entry.getValue(), MAX_FACT_VALUE));
                }
            }
        }
        return out.isEmpty() ? Map.of() : java.util.Collections.unmodifiableMap(out);
    }

    static String clip(String raw, int max) {
        String text = raw.replaceAll("\\p{Cntrl}", " ").strip();
        return text.length() <= max ? text : text.substring(0, max);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("case", caseId);
        tag.putString("kind", kind.id());
        tag.putString("provider", provider);
        tag.putString("ref", reference);
        if (collector != null) {
            tag.putUUID("collector", collector);
        }
        tag.putLong("at", createdAt);
        tag.putString("dim", dimension.toString());
        tag.put("pos", dev.otectus.mcacrime.util.BlockPosNbt.write(position));
        tag.putBoolean("admissible", admissible);
        if (subject != null) {
            tag.putUUID("subject", subject);
        }
        // A list of pairs rather than a compound: a compound does not keep its keys in order, and the facts are
        // presented in the order they were written.
        net.minecraft.nbt.ListTag factList = new net.minecraft.nbt.ListTag();
        facts.forEach((key, value) -> {
            CompoundTag pair = new CompoundTag();
            pair.putString("k", key);
            pair.putString("v", value);
            factList.add(pair);
        });
        tag.put("facts", factList);
        return tag;
    }

    /** Null for a tag that is not a whole attachment; an unknown kind is not one either. */
    @Nullable
    public static EvidenceAttachment load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("case")) {
            return null;
        }
        Kind kind = Kind.parse(tag.getString("kind"));
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dim"));
        if (kind == null || dimension == null) {
            return null;
        }
        net.minecraft.nbt.ListTag factList = tag.getList("facts", net.minecraft.nbt.Tag.TAG_COMPOUND);
        Map<String, String> facts = new LinkedHashMap<>();
        for (int i = 0; i < factList.size(); i++) {
            CompoundTag pair = factList.getCompound(i);
            facts.put(pair.getString("k"), pair.getString("v"));
        }
        return new EvidenceAttachment(tag.getUUID("id"), tag.getUUID("case"), kind, tag.getString("provider"),
                tag.getString("ref"), tag.hasUUID("collector") ? tag.getUUID("collector") : null, tag.getLong("at"),
                dimension, dev.otectus.mcacrime.util.BlockPosNbt.read(tag, "pos"), tag.getBoolean("admissible"),
                tag.hasUUID("subject") ? tag.getUUID("subject") : null, facts);
    }
}
