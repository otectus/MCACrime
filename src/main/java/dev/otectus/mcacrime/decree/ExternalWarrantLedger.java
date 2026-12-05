package dev.otectus.mcacrime.decree;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The durable side of external fiscal warrants (0.8.2): a receipt outbox per consumer with monotonic sequence numbers and
 * acknowledged-through cursors, an operation index that makes every request, cancellation and release idempotent, and
 * sentences waiting to be released when their prisoner next logs in. Saved with {@code CrimeWorldData}. Pure apart from
 * NBT, so it is unit-tested without a server.
 */
public final class ExternalWarrantLedger {
    public static final int MAX_RECEIPTS = 4096;
    public static final int MAX_OPERATIONS = 4096;

    /** One committed change a consumer reads once, in order. */
    public record Receipt(long sequence, String consumer, String kind, UUID warrant, UUID operation, @Nullable UUID decree,
                          UUID subject, String community, long gameTime, String detail) {
        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putLong("seq", sequence);
            tag.putString("consumer", consumer);
            tag.putString("kind", kind);
            tag.putUUID("warrant", warrant);
            tag.putUUID("operation", operation);
            if (decree != null) tag.putUUID("decree", decree);
            tag.putUUID("subject", subject);
            tag.putString("community", community);
            tag.putLong("time", gameTime);
            tag.putString("detail", detail);
            return tag;
        }

        @Nullable
        static Receipt load(CompoundTag tag) {
            if (!tag.hasUUID("warrant") || !tag.hasUUID("operation") || !tag.hasUUID("subject")) return null;
            return new Receipt(tag.getLong("seq"), tag.getString("consumer"), tag.getString("kind"), tag.getUUID("warrant"),
                    tag.getUUID("operation"), tag.hasUUID("decree") ? tag.getUUID("decree") : null, tag.getUUID("subject"),
                    tag.getString("community"), tag.getLong("time"), tag.getString("detail"));
        }
    }

    private final Runnable dirty;
    private final java.util.function.BooleanSupplier writable;
    private long nextSequence = 1L;
    private final List<Receipt> receipts = new ArrayList<>();
    private final Map<String, Long> acknowledged = new LinkedHashMap<>();
    /** Consumers whose unacknowledged receipts had to be dropped at capacity: the first sequence they can no longer read. */
    private final Map<String, Long> gaps = new LinkedHashMap<>();
    private final Map<UUID, String> operations = new LinkedHashMap<>();
    private final Set<UUID> pendingReleases = new LinkedHashSet<>();

    public ExternalWarrantLedger(Runnable dirty) {
        this(dirty, () -> true);
    }

    public ExternalWarrantLedger(Runnable dirty, java.util.function.BooleanSupplier writable) {
        this.dirty = dirty == null ? () -> { } : dirty;
        this.writable = writable == null ? () -> true : writable;
    }

    /** Appends one receipt; at capacity the oldest acknowledged receipt goes first, then the oldest of all (a reported gap). */
    @Nullable
    public synchronized Receipt append(String consumer, String kind, UUID warrant, UUID operation, @Nullable UUID decree, UUID subject,
                                       String community, long gameTime, String detail) {
        if (!writable.getAsBoolean()) return null;
        Receipt receipt = new Receipt(nextSequence++, consumer, kind, warrant, operation, decree, subject, community == null ? "" : community,
                gameTime, detail == null ? "" : detail.length() > 128 ? detail.substring(0, 128) : detail);
        receipts.add(receipt);
        while (receipts.size() > MAX_RECEIPTS) {
            int drop = -1;
            for (int i = 0; i < receipts.size(); i++) {
                Receipt r = receipts.get(i);
                if (r.sequence() <= acknowledged.getOrDefault(r.consumer(), 0L)) { drop = i; break; }
            }
            if (drop < 0) {
                Receipt oldest = receipts.get(0);
                gaps.merge(oldest.consumer(), oldest.sequence(), Math::max);
                drop = 0;
            }
            receipts.remove(drop);
        }
        dirty.run();
        return receipt;
    }

    /** Up to {@code limit} receipts for {@code consumer} with a sequence above {@code after}, oldest first. */
    public synchronized List<Receipt> read(String consumer, long after, int limit) {
        List<Receipt> out = new ArrayList<>();
        for (Receipt r : receipts) {
            if (out.size() >= limit) break;
            if (r.consumer().equals(consumer) && r.sequence() > after) out.add(r);
        }
        return out;
    }

    /**
     * Records that {@code consumer} durably accepted every receipt through {@code through}. Monotonic: an older value is a
     * successful no-op; a value past the last issued sequence is refused.
     */
    public synchronized boolean acknowledge(String consumer, long through) {
        if (!writable.getAsBoolean()) return false;
        if (through >= nextSequence) return false;
        long current = acknowledged.getOrDefault(consumer, 0L);
        if (through <= current) return true;
        acknowledged.put(consumer, through);
        receipts.removeIf(r -> r.consumer().equals(consumer) && r.sequence() <= through);
        dirty.run();
        return true;
    }

    public synchronized long acknowledgedThrough(String consumer) {
        return acknowledged.getOrDefault(consumer, 0L);
    }

    /** The first sequence a consumer can no longer read because the outbox overflowed (0 when none). */
    public synchronized long gap(String consumer) {
        return gaps.getOrDefault(consumer, 0L);
    }

    public synchronized long lastSequence() {
        return nextSequence - 1L;
    }

    /** The recorded result of an operation already applied. */
    public synchronized Optional<String> operation(UUID operation) {
        return Optional.ofNullable(operations.get(operation));
    }

    public synchronized void recordOperation(UUID operation, String result) {
        if (!writable.getAsBoolean()) return;
        operations.put(operation, result);
        while (operations.size() > MAX_OPERATIONS) operations.remove(operations.keySet().iterator().next());
        dirty.run();
    }

    public synchronized void addPendingRelease(UUID sentence) {
        if (!writable.getAsBoolean()) return;
        if (pendingReleases.add(sentence)) dirty.run();
    }

    public synchronized boolean takePendingRelease(UUID sentence) {
        if (!writable.getAsBoolean()) return false;
        boolean had = pendingReleases.remove(sentence);
        if (had) dirty.run();
        return had;
    }

    public synchronized Set<UUID> pendingReleases() {
        return Set.copyOf(pendingReleases);
    }

    public synchronized CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("next", nextSequence);
        ListTag list = new ListTag();
        receipts.forEach(r -> list.add(r.save()));
        tag.put("receipts", list);
        CompoundTag acks = new CompoundTag();
        acknowledged.forEach(acks::putLong);
        tag.put("acknowledged", acks);
        CompoundTag gapTag = new CompoundTag();
        gaps.forEach(gapTag::putLong);
        tag.put("gaps", gapTag);
        CompoundTag ops = new CompoundTag();
        operations.forEach((k, v) -> ops.putString(k.toString(), v));
        tag.put("operations", ops);
        ListTag releases = new ListTag();
        pendingReleases.forEach(id -> { CompoundTag t = new CompoundTag(); t.putUUID("id", id); releases.add(t); });
        tag.put("pendingReleases", releases);
        return tag;
    }

    public synchronized void load(@Nullable CompoundTag tag) {
        receipts.clear();
        acknowledged.clear();
        gaps.clear();
        operations.clear();
        pendingReleases.clear();
        nextSequence = 1L;
        if (tag == null || tag.isEmpty()) return;
        nextSequence = Math.max(1L, tag.getLong("next"));
        ListTag list = tag.getList("receipts", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            Receipt r = Receipt.load(list.getCompound(i));
            if (r != null) { receipts.add(r); nextSequence = Math.max(nextSequence, r.sequence() + 1L); }
        }
        CompoundTag acks = tag.getCompound("acknowledged");
        for (String key : acks.getAllKeys()) acknowledged.put(key, acks.getLong(key));
        CompoundTag gapTag = tag.getCompound("gaps");
        for (String key : gapTag.getAllKeys()) gaps.put(key, gapTag.getLong(key));
        CompoundTag ops = tag.getCompound("operations");
        for (String key : ops.getAllKeys()) {
            try { operations.put(UUID.fromString(key), ops.getString(key)); } catch (IllegalArgumentException ignored) { }
        }
        ListTag releases = tag.getList("pendingReleases", Tag.TAG_COMPOUND);
        for (int i = 0; i < releases.size(); i++) if (releases.getCompound(i).hasUUID("id")) pendingReleases.add(releases.getCompound(i).getUUID("id"));
    }
}
