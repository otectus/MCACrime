package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** Arrest-time assignment shared by players and NPCs. Run only on the server thread. */
public final class SentenceAssignmentService {
    private SentenceAssignmentService() { }

    // Only the original custody instance can finish this intake. Never serialized or rebuilt on recovery.
    private static final java.util.Map<CustodyRecord, UUID> pending =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    static boolean consume(CustodyRecord held, UUID sentence) {
        return sentence.equals(pending.remove(held));
    }

    /** Result of a binding attempt; replay is successful but is never a fresh sentencing decision. */
    public record Assignment(boolean successful, boolean fresh) { }

    /** Intake adopts durable custody identity, including recovery with no surviving arrest state. */
    public static Optional<UUID> intakeId(UUID requested, UUID assigned) {
        if (assigned != null && requested != null && !assigned.equals(requested)) return Optional.empty();
        return Optional.of(assigned != null ? assigned : requested != null ? requested : UUID.randomUUID());
    }

    /**
     * Freezes the assessed case membership after custody commits. The stored identity distinguishes
     * an intentionally empty assessment from legacy data. Replaying arrival cannot expand it.
     */
    public static boolean assign(CrimeWorldData data, UUID captive, UUID sentence,
                                 Collection<UUID> assessedCases, long now) {
        // Legacy callers pass a candidate set that can include another offender's rows.
        // The intake API below accepts only a completed, offender-specific assessment.
        if (data == null || captive == null || assessedCases == null || !ServerMutationGate.allows(data)) return false;
        var own = assessedCases.stream().filter(id -> data.recordById(id)
                .filter(record -> captive.equals(record.offender())).isPresent()).toList();
        return assignResult(data, captive, sentence, own, now).successful();
    }

    public static Assignment assignResult(CrimeWorldData data, UUID captive, UUID sentence,
                                          Collection<UUID> assessedCases, long now) {
        if (data == null || captive == null || sentence == null || assessedCases == null
                || !ServerMutationGate.allows(data)) return new Assignment(false, false);
        CustodyRecord held = data.getCustody(captive);
        if (held == null || !held.isLawful()) return new Assignment(false, false);
        if (held.getSentenceId() != null) return new Assignment(sentence.equals(held.getSentenceId()), false);
        var prior = data.recordsForSentence(sentence);
        if (prior.stream().anyMatch(r -> !captive.equals(r.offender()))) return new Assignment(false, false);
        boolean fresh = prior.isEmpty() && data.sentenceDecision(sentence) == null
                && !data.sentenceKind(sentence).capital();
        var requested = new java.util.LinkedHashSet<>(assessedCases);
        if (fresh) {
            for (UUID id : requested) {
                var record = data.recordById(id).orElse(null);
                if (record == null || !record.actionable() || !captive.equals(record.offender())
                        || record.sentenceId() != null) return new Assignment(false, false);
            }
        }
        java.util.List<UUID> bound = fresh ? data.bindSentence(captive, sentence, now, requested) : java.util.List.of();
        if (fresh && bound.size() != requested.size()) {
            for (UUID id : bound) unbindCase(data, id);
            return new Assignment(false, false);
        }
        if (fresh) pending.put(held, sentence);
        held.setSentenceId(sentence);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        if (cases.sentenceShare(sentence) == null && !bound.isEmpty()) {
            java.util.Map<UUID, Integer> defaultShares = new java.util.LinkedHashMap<>();
            for (UUID id : bound) {
                int weight = data.recordById(id)
                        .map(r -> (int) Math.min(Integer.MAX_VALUE, Math.max(100L, r.jailTicks())))
                        .orElse(100);
                defaultShares.put(id, weight);
            }
            cases.putSentenceShare(new SentenceShare(sentence, defaultShares, now));
        }
        data.setDirty();
        return new Assignment(true, fresh);
    }

    /** Records explicit per-case tick weights for a shared custodial sentence. */
    public static void recordShares(CrimeWorldData data, UUID sentence, java.util.Map<UUID, Integer> shares, long now) {
        if (data == null || sentence == null || shares == null || shares.isEmpty() || !ServerMutationGate.allows(data)) {
            return;
        }
        data.store(CaseManagementStore.class).putSentenceShare(new SentenceShare(sentence, shares, now));
    }

    /** Computes remaining sentence ticks after crediting any prior served ticks from force-reopened cases. */
    public static long applyPriorServedCredit(CrimeWorldData data, Collection<UUID> caseIds, long proposedTicks) {
        if (data == null || caseIds == null || caseIds.isEmpty() || proposedTicks <= 0L) {
            return Math.max(0L, proposedTicks);
        }
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        long credit = 0L;
        for (UUID id : caseIds) {
            CaseMetadata meta = cases.metadata(id);
            if (meta != null && meta.priorServedTicksCredit() > 0L) {
                credit += meta.priorServedTicksCredit();
            }
        }
        return credit <= 0L ? proposedTicks : Math.max(1L, proposedTicks - credit);
    }

    /** Unbinds one specific case from its assigned sentence (for example after individual dismissal). */
    public static boolean unbindCase(CrimeWorldData data, UUID caseId) {
        if (data == null || caseId == null || !ServerMutationGate.allows(data)) {
            return false;
        }
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null || record.sentenceId() == null) {
            return false;
        }
        return data.replaceRecord(record.withSentence(null));
    }

    /**
     * A failed intake or administrative release does not serve its cases. Remove only outstanding
     * membership so a later, valid arrest can assess them again; terminal case history is retained.
     */
    public static void cancel(CrimeWorldData data, UUID captive, UUID sentence) {
        if (data == null || sentence == null || !ServerMutationGate.allows(data)) return;
        for (CrimeRecord record : data.casesForSentence(captive, sentence)) {
            data.replaceRecord(record.withSentence(null));
        }
    }
}
