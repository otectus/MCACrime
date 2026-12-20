package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Bounded sub-store hosted by {@code CrimeWorldData} (0.9.7, world schema 20) holding per-case
 * metadata ({@link CaseMetadata}), sequential per-jurisdiction case numbers, administrative audit
 * entries ({@link CaseAuditEntry}), deferred offline/unloaded reconciliations
 * ({@link PendingEntityReconcile}), and per-case sentence tick shares ({@link SentenceShare}).
 */
public final class CaseManagementStore {

    public static final int MAX_AUDIT_ENTRIES = 512;
    public static final int MAX_PENDING_RECONCILES = 1024;
    public static final int MAX_SENTENCE_SHARES = 1024;

    static final String TAG_META = "caseMeta";
    static final String TAG_NUMBERS = "caseNumbers";
    static final String TAG_AUDIT = "caseAudit";
    static final String TAG_AUDIT_SEQ = "caseAuditNextId";
    static final String TAG_PENDING_RECONCILE = "pendingReconcile";
    static final String TAG_SENTENCE_SHARES = "sentenceShares";
    static final String TAG_WORLD_REV = "caseWorldRevision";

    private final BooleanSupplier writable;
    private final Runnable dirty;

    private final Map<UUID, CaseMetadata> metaByCase = new LinkedHashMap<>();
    private final Map<String, Integer> nextNumberByScope = new LinkedHashMap<>();
    private final Map<String, Map<Integer, UUID>> caseByScopeNumber = new HashMap<>();
    private final Deque<CaseAuditEntry> auditLog = new ArrayDeque<>();
    private long nextAuditId = 1L;
    private final Map<UUID, PendingEntityReconcile> pendingReconciles = new LinkedHashMap<>();
    private final Map<UUID, SentenceShare> sentenceShares = new LinkedHashMap<>();
    private long worldCaseRevision = 1L;

    public CaseManagementStore(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    private final Map<UUID, CasePetition> petitions = new LinkedHashMap<>();
    private final Map<UUID, CaseAuditEntry> decisions = new LinkedHashMap<>();

    List<CasePetition> petitions() { return List.copyOf(petitions.values()); }
    CaseAuditEntry decision(UUID id) { return decisions.get(id); }

    boolean file(CasePetition request, long now) {
        if (request == null || request.filed() != now || petitions.containsKey(request.id())
                || petitions.values().stream().anyMatch(old -> old.caseId().equals(request.caseId())
                && old.revision() == request.revision() && old.sentence().equals(request.sentence()))) return false;
        var expired = petitions.values().stream().filter(old -> now >= old.filed()
                && now - old.filed() >= CasePetition.WINDOW).findFirst().orElse(null);
        if (petitions.size() >= CasePetition.LIMIT && expired == null || !write()) return false;
        if (petitions.size() >= CasePetition.LIMIT) {
            petitions.remove(expired.id());
            decisions.remove(expired.id());
        }
        petitions.put(request.id(), request);
        return true;
    }

    boolean decide(CasePetition petition, CaseAuditEntry entry) {
        if (entry == null || !petition.equals(petitions.get(petition.id())) || decisions.containsKey(petition.id())
                || !entry.caseIds().equals(List.of(petition.caseId())) || !write()) return false;
        decisions.put(petition.id(), entry);
        return true;
    }

    private boolean write() {
        if (!writable.getAsBoolean()) {
            return false;
        }
        worldCaseRevision++;
        dirty.run();
        return true;
    }

    public static String scopeKeyOf(@Nullable CrimeCommunityKey community) {
        return community == null ? CaseMetadata.WILDERNESS_SCOPE : community.asString();
    }

    public long worldCaseRevision() {
        return worldCaseRevision;
    }

    public void bumpWorldRevision() {
        write();
    }

    // --- metadata & numbering ------------------------------------------------------------------------------------

    @Nullable
    public CaseMetadata metadata(@Nullable UUID caseId) {
        return caseId == null ? null : metaByCase.get(caseId);
    }

    public Collection<CaseMetadata> allMetadata() {
        return List.copyOf(metaByCase.values());
    }

    public int metadataCount() {
        return metaByCase.size();
    }

    public CaseMetadata ensureMetadata(CrimeRecord record,
                                       @Nullable String offenderName,
                                       @Nullable String victimName,
                                       @Nullable String landmarkHint,
                                       CaseMetadata.Attribution initialAttribution,
                                       long now) {
        CaseMetadata existing = metaByCase.get(record.id());
        if (existing != null) {
            return existing;
        }
        String scope = scopeKeyOf(record.community());
        int nextNum = Math.max(1, nextNumberByScope.getOrDefault(scope, 1));
        CaseMetadata created = new CaseMetadata(
                record.id(),
                nextNum,
                scope,
                initialAttribution,
                initialAttribution.ordinal() >= CaseMetadata.Attribution.IDENTIFIED_INTERNAL.ordinal() ? now : 0L,
                offenderName == null ? "" : offenderName,
                victimName == null ? "" : victimName,
                landmarkHint == null ? "" : landmarkHint,
                false, false, 0L, 0L, 0L, false, 0);
        if (writable.getAsBoolean()) {
            metaByCase.put(record.id(), created);
            nextNumberByScope.put(scope, nextNum + 1);
            caseByScopeNumber.computeIfAbsent(scope, k -> new HashMap<>()).put(nextNum, record.id());
            worldCaseRevision++;
            dirty.run();
        }
        return created;
    }

    /** Quietly inserts derived metadata while loading a pre-schema-20 ledger without flipping dirty. */
    public void backfillMetadataOnLoad(CaseMetadata meta) {
        if (meta == null || metaByCase.containsKey(meta.caseId())) {
            return;
        }
        metaByCase.put(meta.caseId(), meta);
        caseByScopeNumber.computeIfAbsent(meta.scopeKey(), k -> new HashMap<>()).put(meta.caseNumber(), meta.caseId());
        nextNumberByScope.merge(meta.scopeKey(), meta.caseNumber() + 1, Math::max);
    }

    public boolean putMetadata(CaseMetadata meta) {
        if (meta == null || !write()) {
            return false;
        }
        metaByCase.put(meta.caseId(), meta);
        caseByScopeNumber.computeIfAbsent(meta.scopeKey(), k -> new HashMap<>()).put(meta.caseNumber(), meta.caseId());
        nextNumberByScope.merge(meta.scopeKey(), meta.caseNumber() + 1, Math::max);
        return true;
    }

    public void removeMetadata(@Nullable UUID caseId) {
        if (caseId == null || !metaByCase.containsKey(caseId) || !write()) {
            return;
        }
        CaseMetadata removed = metaByCase.remove(caseId);
        if (removed != null) {
            Map<Integer, UUID> scoped = caseByScopeNumber.get(removed.scopeKey());
            if (scoped != null) {
                scoped.remove(removed.caseNumber(), caseId);
            }
        }
    }

    public Optional<UUID> findByScopeNumber(@Nullable String scopeKey, int number) {
        if (scopeKey == null || number <= 0) {
            return Optional.empty();
        }
        Map<Integer, UUID> map = caseByScopeNumber.get(scopeKey);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(number));
    }

    public List<UUID> resolveHexPrefix(@Nullable String prefix, int maxMatches) {
        if (prefix == null) {
            return List.of();
        }
        String norm = prefix.trim().toLowerCase(Locale.ROOT);
        if (norm.length() < 4) {
            return List.of();
        }
        List<UUID> out = new ArrayList<>();
        for (UUID id : metaByCase.keySet()) {
            if (id.toString().startsWith(norm)) {
                out.add(id);
                if (out.size() >= maxMatches) {
                    break;
                }
            }
        }
        return out;
    }

    public int nextCaseNumber(String scopeKey) {
        return nextNumberByScope.getOrDefault(scopeKey, 1);
    }

    // --- audit log -----------------------------------------------------------------------------------------------

    @Nullable
    public CaseAuditEntry recordAudit(long gameTime, long wallEpochSec, String actorKey, String actorName,
                                      String operation, String scope, List<UUID> caseIds,
                                      int affected, int skipped, int released, int retainedHolds,
                                      int deferred, String reason) {
        if (!write()) {
            return null;
        }
        CaseAuditEntry entry = new CaseAuditEntry(nextAuditId++, gameTime, wallEpochSec, actorKey, actorName,
                operation, scope, caseIds, affected, skipped, released, retainedHolds, deferred, reason);
        auditLog.addLast(entry);
        while (auditLog.size() > MAX_AUDIT_ENTRIES) {
            auditLog.removeFirst();
        }
        return entry;
    }

    public List<CaseAuditEntry> recentAudit(int limit) {
        if (limit <= 0 || auditLog.isEmpty()) {
            return List.of();
        }
        List<CaseAuditEntry> all = new ArrayList<>(auditLog);
        List<CaseAuditEntry> out = new ArrayList<>(Math.min(limit, all.size()));
        for (int i = all.size() - 1; i >= 0 && out.size() < limit; i--) {
            out.add(all.get(i));
        }
        return out;
    }

    public List<CaseAuditEntry> auditForCase(UUID caseId, int limit) {
        if (caseId == null || limit <= 0) {
            return List.of();
        }
        List<CaseAuditEntry> all = new ArrayList<>(auditLog);
        List<CaseAuditEntry> out = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0 && out.size() < limit; i--) {
            CaseAuditEntry entry = all.get(i);
            if (entry.caseIds().contains(caseId)) {
                out.add(entry);
            }
        }
        return out;
    }

    // --- pending offline/unloaded reconcile ----------------------------------------------------------------------

    public boolean putPendingReconcile(PendingEntityReconcile entry) {
        if (entry == null || (!pendingReconciles.containsKey(entry.entityId())
                && pendingReconciles.size() >= MAX_PENDING_RECONCILES) || !write()) {
            return false;
        }
        PendingEntityReconcile merged = PendingEntityReconcile.merge(pendingReconciles.get(entry.entityId()), entry);
        pendingReconciles.put(entry.entityId(), merged);
        return true;
    }

    @Nullable
    public PendingEntityReconcile pendingReconcile(@Nullable UUID entityId) {
        return entityId == null ? null : pendingReconciles.get(entityId);
    }

    public Optional<PendingEntityReconcile> consumePendingReconcile(@Nullable UUID entityId) {
        if (entityId == null || !pendingReconciles.containsKey(entityId) || !write()) {
            return Optional.empty();
        }
        return Optional.ofNullable(pendingReconciles.remove(entityId));
    }

    public int pendingReconcileCount() {
        return pendingReconciles.size();
    }

    public Collection<PendingEntityReconcile> pendingReconciles() {
        return List.copyOf(pendingReconciles.values());
    }

    // --- sentence shares -----------------------------------------------------------------------------------------

    public boolean putSentenceShare(SentenceShare share) {
        if (share == null || !write()) {
            return false;
        }
        if (!sentenceShares.containsKey(share.sentenceId()) && sentenceShares.size() >= MAX_SENTENCE_SHARES) {
            UUID oldest = sentenceShares.keySet().iterator().next();
            sentenceShares.remove(oldest);
        }
        sentenceShares.put(share.sentenceId(), share);
        return true;
    }

    @Nullable
    public SentenceShare sentenceShare(@Nullable UUID sentenceId) {
        return sentenceId == null ? null : sentenceShares.get(sentenceId);
    }

    public boolean removeSentenceShare(@Nullable UUID sentenceId) {
        if (sentenceId == null || !sentenceShares.containsKey(sentenceId) || !write()) {
            return false;
        }
        return sentenceShares.remove(sentenceId) != null;
    }

    // --- persistence ---------------------------------------------------------------------------------------------

    public void save(CompoundTag root) {
        var requests = new ListTag();
        for (var request : petitions.values()) {
            var tag = request.save();
            var decision = decisions.get(request.id());
            if (decision != null) tag.put("decision", decision.save());
            requests.add(tag);
        }
        root.put("casePetitions", requests);
        ListTag metaList = new ListTag();
        metaByCase.values().forEach(m -> metaList.add(m.save()));
        root.put(TAG_META, metaList);

        CompoundTag numbers = new CompoundTag();
        nextNumberByScope.forEach(numbers::putInt);
        root.put(TAG_NUMBERS, numbers);

        ListTag audits = new ListTag();
        auditLog.forEach(a -> audits.add(a.save()));
        root.put(TAG_AUDIT, audits);
        root.putLong(TAG_AUDIT_SEQ, nextAuditId);

        ListTag pending = new ListTag();
        pendingReconciles.values().forEach(p -> pending.add(p.save()));
        root.put(TAG_PENDING_RECONCILE, pending);

        ListTag shares = new ListTag();
        sentenceShares.values().forEach(s -> shares.add(s.save()));
        root.put(TAG_SENTENCE_SHARES, shares);

        root.putLong(TAG_WORLD_REV, worldCaseRevision);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        petitions.clear();
        decisions.clear();
        var requests = root.getList("casePetitions", Tag.TAG_COMPOUND);
        for (int i = 0; i < requests.size(); i++) {
            var tag = requests.getCompound(i);
            var request = CasePetition.load(tag);
            var decision = CaseAuditEntry.load(tag.getCompound("decision"));
            if (request == null || petitions.size() >= CasePetition.LIMIT || petitions.containsKey(request.id())
                    || tag.contains("decision") && (decision == null || !decision.caseIds().equals(List.of(request.caseId()))
                    || !List.of("petition_grant", "petition_deny", "petition_withdraw").contains(decision.operation()))) {
                quarantine.accept("case petition", tag);
                continue;
            }
            petitions.put(request.id(), request);
            if (decision != null) decisions.put(request.id(), decision);
        }
        metaByCase.clear();
        nextNumberByScope.clear();
        caseByScopeNumber.clear();
        auditLog.clear();
        pendingReconciles.clear();
        sentenceShares.clear();

        worldCaseRevision = Math.max(1L, root.getLong(TAG_WORLD_REV));
        nextAuditId = Math.max(1L, root.getLong(TAG_AUDIT_SEQ));

        CompoundTag numbers = root.getCompound(TAG_NUMBERS);
        for (String scope : numbers.getAllKeys()) {
            int val = numbers.getInt(scope);
            if (val > 0) {
                nextNumberByScope.put(scope, val);
            }
        }

        ListTag metaList = root.getList(TAG_META, Tag.TAG_COMPOUND);
        for (int i = 0; i < metaList.size(); i++) {
            CompoundTag row = metaList.getCompound(i);
            CaseMetadata meta = CaseMetadata.load(row);
            if (meta != null) {
                metaByCase.put(meta.caseId(), meta);
                caseByScopeNumber.computeIfAbsent(meta.scopeKey(), k -> new HashMap<>())
                        .put(meta.caseNumber(), meta.caseId());
                nextNumberByScope.merge(meta.scopeKey(), meta.caseNumber() + 1, Math::max);
            } else {
                quarantine.accept("caseMeta", row);
            }
        }

        ListTag audits = root.getList(TAG_AUDIT, Tag.TAG_COMPOUND);
        for (int i = 0; i < audits.size(); i++) {
            CompoundTag row = audits.getCompound(i);
            CaseAuditEntry entry = CaseAuditEntry.load(row);
            if (entry != null) {
                auditLog.addLast(entry);
                nextAuditId = Math.max(nextAuditId, entry.auditId() + 1L);
            } else {
                quarantine.accept("caseAudit", row);
            }
        }
        while (auditLog.size() > MAX_AUDIT_ENTRIES) {
            auditLog.removeFirst();
        }

        ListTag pending = root.getList(TAG_PENDING_RECONCILE, Tag.TAG_COMPOUND);
        for (int i = 0; i < pending.size(); i++) {
            CompoundTag row = pending.getCompound(i);
            PendingEntityReconcile rec = PendingEntityReconcile.load(row);
            if (rec != null) {
                pendingReconciles.put(rec.entityId(), rec);
            } else {
                quarantine.accept("pendingReconcile", row);
            }
        }

        ListTag shares = root.getList(TAG_SENTENCE_SHARES, Tag.TAG_COMPOUND);
        for (int i = 0; i < shares.size(); i++) {
            CompoundTag row = shares.getCompound(i);
            SentenceShare share = SentenceShare.load(row);
            if (share != null) {
                sentenceShares.put(share.sentenceId(), share);
            } else {
                quarantine.accept("sentenceShare", row);
            }
        }
    }
}
