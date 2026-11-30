package dev.otectus.mcacrime.evidence;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Case attachments (0.8.0 review I1, world schema 19), hosted by {@code CrimeWorldData} and read-only whenever the
 * world data is.
 *
 * <p>Bounded twice: per case and in total. A full store refuses a new attachment rather than evicting one that may
 * belong to an open case; only {@link #prune} removes anything, under the retention policy, and removing an
 * attachment never touches the case it was attached to. Large material (a photograph's pixels, a sample's render) is
 * never stored here, only the provider's bounded reference.
 */
public final class EvidenceStore {

    /** What an attempt to add an attachment came to. */
    public enum Added {
        ADDED, DUPLICATE, CASE_FULL, STORE_FULL, READ_ONLY;

        public boolean ok() {
            return this == ADDED;
        }
    }

    /** A hard ceiling independent of the config, so a hand-edited config cannot make the save unbounded. */
    public static final int HARD_MAX = 65_536;

    private final BooleanSupplier writable;
    private final Runnable dirty;
    /** Insertion order is age order. */
    private final Map<UUID, EvidenceAttachment> attachments = new LinkedHashMap<>();
    private final Map<UUID, List<UUID>> byCase = new LinkedHashMap<>();

    public EvidenceStore(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    public Added add(EvidenceAttachment attachment, int perCase, int total) {
        if (attachment == null) {
            return Added.READ_ONLY;
        }
        List<UUID> existing = byCase.getOrDefault(attachment.caseId(), List.of());
        String fingerprint = attachment.fingerprint();
        for (UUID id : existing) {
            EvidenceAttachment other = attachments.get(id);
            if (other != null && other.fingerprint().equals(fingerprint)) {
                return Added.DUPLICATE;
            }
        }
        if (existing.size() >= Math.max(1, perCase)) {
            return Added.CASE_FULL;
        }
        if (attachments.size() >= Math.min(HARD_MAX, Math.max(1, total))) {
            return Added.STORE_FULL;
        }
        if (!writable.getAsBoolean()) {
            return Added.READ_ONLY;
        }
        attachments.put(attachment.id(), attachment);
        byCase.computeIfAbsent(attachment.caseId(), id -> new ArrayList<>()).add(attachment.id());
        dirty.run();
        return Added.ADDED;
    }

    /** One case's attachments, oldest first. */
    public List<EvidenceAttachment> forCase(UUID caseId) {
        List<EvidenceAttachment> out = new ArrayList<>();
        for (UUID id : byCase.getOrDefault(caseId, List.of())) {
            EvidenceAttachment attachment = attachments.get(id);
            if (attachment != null) {
                out.add(attachment);
            }
        }
        return out;
    }

    /** Whether this exact material is already on any case: a copy of a photograph, a split sample. */
    public boolean anywhere(String fingerprint) {
        for (EvidenceAttachment attachment : attachments.values()) {
            if (attachment.fingerprint().equals(fingerprint)) {
                return true;
            }
        }
        return false;
    }

    public int size() {
        return attachments.size();
    }

    public int cases() {
        return byCase.size();
    }

    /** Removes every attachment the policy says may go. Returns how many went. Never touches a case. */
    public int prune(Predicate<EvidenceAttachment> expired) {
        List<UUID> gone = new ArrayList<>();
        for (EvidenceAttachment attachment : attachments.values()) {
            if (expired.test(attachment)) {
                gone.add(attachment.id());
            }
        }
        if (gone.isEmpty() || !writable.getAsBoolean()) {
            return 0;
        }
        for (UUID id : gone) {
            EvidenceAttachment attachment = attachments.remove(id);
            if (attachment != null) {
                List<UUID> list = byCase.get(attachment.caseId());
                if (list != null) {
                    list.remove(id);
                    if (list.isEmpty()) {
                        byCase.remove(attachment.caseId());
                    }
                }
            }
        }
        dirty.run();
        return gone.size();
    }

    public void save(CompoundTag root) {
        ListTag list = new ListTag();
        attachments.values().forEach(attachment -> list.add(attachment.save()));
        root.put("evidenceAttachments", list);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        attachments.clear();
        byCase.clear();
        ListTag list = root.getList("evidenceAttachments", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            EvidenceAttachment attachment = EvidenceAttachment.load(list.getCompound(i));
            if (attachment == null || attachments.size() >= HARD_MAX || attachments.containsKey(attachment.id())) {
                quarantine.accept("evidence attachment", list.getCompound(i));
            } else {
                attachments.put(attachment.id(), attachment);
                byCase.computeIfAbsent(attachment.caseId(), id -> new ArrayList<>()).add(attachment.id());
            }
        }
    }
}
