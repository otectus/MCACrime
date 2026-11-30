package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import dev.otectus.mcacrime.restraint.RestraintSlot;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side cache of who is physically restrained, with what, per slot.
 *
 * <p>The multi-slot successor to {@code client/ClientRestraintData}, which 0.7.5 M2.11 deleted; fed
 * entirely by the server and never classloaded on a dedicated server. Nothing here decides anything:
 * writing to this map cannot make anybody restrained, and the renderers that read it can only draw
 * what the server said.
 *
 * <p>Revision-ordered. A message that is older than what is already stored is dropped rather than
 * applied, because packets about one subject can overtake each other and the visible result of
 * obeying the older one is gear that reappears after it was removed.
 */
public final class ClientPhysicalRestraintData {

    private static final Map<UUID, PhysicalRestraintView> SUBJECTS = new ConcurrentHashMap<>();

    /** The scoped snapshot being received, or -1 when none is open (0.8.0 review A3). */
    private static volatile int openSnapshot = -1;
    /** The last snapshot whose final batch arrived, for diagnostics. */
    private static volatile int completedSnapshot = -1;

    private ClientPhysicalRestraintData() {
    }

    /** Replaces the whole picture. The login/respawn message; a delta can never do this. */
    public static void replaceAll(Collection<PhysicalRestraintView> views) {
        SUBJECTS.clear();
        if (views == null) {
            return;
        }
        for (PhysicalRestraintView view : views) {
            if (view != null && view.subject() != null && !view.vacant()) {
                SUBJECTS.put(view.subject(), view);
            }
        }
    }

    /**
     * Applies one batch of a scoped snapshot.
     *
     * <p>Batch 0 resets the picture and opens the snapshot; every batch of the open snapshot merges through
     * {@link #accept}; the last batch closes it. A batch from a snapshot that is not the open one is stale
     * and is dropped, so a partial batch can never act as a replacement.
     */
    public static void acceptSnapshotBatch(int snapshotId, int batchIndex, boolean last,
                                           Collection<PhysicalRestraintView> views) {
        if (batchIndex == 0) {
            SUBJECTS.clear();
            ClientRestraintRig.clearPushed();
            openSnapshot = snapshotId;
        } else if (openSnapshot != snapshotId) {
            return;
        }
        if (views != null) {
            for (PhysicalRestraintView view : views) {
                accept(view);
            }
        }
        if (last) {
            completedSnapshot = snapshotId;
            openSnapshot = -1;
        }
    }

    /** The id of the last snapshot fully received, or -1. */
    public static int completedSnapshot() {
        return completedSnapshot;
    }

    /** Applies one subject's update, unless something newer is already stored. */
    public static void accept(PhysicalRestraintView view) {
        if (view == null || view.subject() == null) {
            return;
        }
        PhysicalRestraintView existing = SUBJECTS.get(view.subject());
        if (existing != null && newerThan(existing, view)) {
            return;
        }
        if (view.vacant()) {
            SUBJECTS.remove(view.subject());
            ClientRestraintRig.forget(view.subject());
        } else {
            SUBJECTS.put(view.subject(), view);
            // The rig rides with the gear (0.8.0 review A3): the server resolved it beside the state.
            ClientRestraintRig.accept(view.subject(), view.rigHumanoid(), view.rigId());
        }
    }

    /**
     * Forgets one subject, unless something newer is already stored.
     *
     * <p>A removal issued at revision 0 is unconditional: it is what the server sends when it has no
     * state left to quote a revision from, and refusing it would leave gear drawn forever.
     */
    public static void remove(UUID subject, long revision) {
        remove(subject, 0L, revision);
    }

    /**
     * Forgets one subject unless the stored state is newer than the removal (0.8.0 review A3).
     *
     * <p>A removal naming a generation never erases a later hold: a stored generation above it wins, and
     * within one generation the revision decides. Generation and revision 0 together are unconditional.
     */
    public static void remove(UUID subject, long generation, long revision) {
        if (subject == null) {
            return;
        }
        PhysicalRestraintView existing = SUBJECTS.get(subject);
        if (existing != null && staleRemoval(existing, generation, revision)) {
            return;
        }
        SUBJECTS.remove(subject);
        ClientRestraintRig.forget(subject);
    }

    /** Whether a removal at {@code generation}/{@code revision} is older than {@code existing}. Pure. */
    public static boolean staleRemoval(PhysicalRestraintView existing, long generation, long revision) {
        if (generation > 0L && existing.generation() != generation) {
            return existing.generation() > generation;
        }
        return revision > 0L && existing.revision() > revision;
    }

    public static Optional<PhysicalRestraintView> get(UUID subject) {
        return subject == null ? Optional.empty() : Optional.ofNullable(SUBJECTS.get(subject));
    }

    /** What is on one slot of one subject, for the layer that draws it. */
    public static Optional<PhysicalRestraintView.SlotView> slot(UUID subject, RestraintSlot slot) {
        return get(subject).flatMap(view -> view.slot(slot));
    }

    public static boolean restrained(UUID subject) {
        return get(subject).map(view -> !view.slots().isEmpty()).orElse(false);
    }

    /** Every known subject. The renderers walk this. */
    public static Map<UUID, PhysicalRestraintView> all() {
        return SUBJECTS;
    }

    public static void clear() {
        SUBJECTS.clear();
        openSnapshot = -1;
        completedSnapshot = -1;
    }

    /**
     * Whether {@code existing} describes a later state than {@code incoming}.
     *
     * <p>Generation first: a new hold always wins, however low its revision starts. Only within one
     * generation does the revision decide.
     */
    private static boolean newerThan(PhysicalRestraintView existing, PhysicalRestraintView incoming) {
        if (existing.generation() != incoming.generation()) {
            return existing.generation() > incoming.generation();
        }
        return existing.revision() > incoming.revision();
    }
}
