package dev.otectus.mcacrime.restraint;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The render-and-interaction projection of one subject's physical state (§1.6).
 *
 * <p>Deliberately much smaller than {@link PhysicalRestraintState}. A client is told what to draw and
 * what to grey out: which slot holds which definition, how worn it looks, whether somebody is holding
 * the lead and whether a device has them. It is never told who applied the gear, what the item
 * snapshot was, which custody it belongs to, or anything about a lock.
 *
 * <p>{@code generation} and {@code revision} travel with it so the client can discard an out-of-order
 * message, and so a later action packet can be pinned to the state it was shown.
 */
public record PhysicalRestraintView(UUID subject, long generation, long revision,
                                    Map<RestraintSlot, SlotView> slots, int tetherHolderEntityId,
                                    boolean detained, @Nullable DeviceView device, boolean rigHumanoid,
                                    String rigId) {

    /** The longest rig id the wire carries; a Townstead rig id is a short resource path. */
    public static final int MAX_RIG_LENGTH = 64;

    /**
     * What a device holding this subject needs a client to know to pose them, and nothing else
     * (0.8.0 review A2): which device, which way it faces, the occupancy's pose variant and the
     * occupancy generation. No case, no order, no captor, no lock. Read from the {@code DetentionRecord}
     * on the server, never inferred from a generic restraint effect.
     *
     * @param kind                 the device kind
     * @param facing               the device's horizontal facing as a 2D data value (0..3), or -1 when the
     *                             device is not loaded and its facing could not be read
     * @param pose                 the occupancy's pose variant, bounded by {@code DetentionRecord.MAX_POSE_LENGTH}
     * @param occupancyGeneration  the physical generation the occupancy was claimed against
     */
    public record DeviceView(dev.otectus.mcacrime.detention.DetentionKind kind, int facing, String pose,
                             long occupancyGeneration) {

        public DeviceView {
            kind = kind == null ? dev.otectus.mcacrime.detention.DetentionKind.PILLORY : kind;
            facing = facing < 0 || facing > 3 ? -1 : facing;
            pose = pose == null ? "" : pose.length() > dev.otectus.mcacrime.detention.DetentionRecord.MAX_POSE_LENGTH
                    ? pose.substring(0, dev.otectus.mcacrime.detention.DetentionRecord.MAX_POSE_LENGTH) : pose;
            occupancyGeneration = Math.max(0L, occupancyGeneration);
        }

        /** Whether this device holds the body in a pose rather than merely occupying them (a bunk does not). */
        public boolean poses() {
            return kind != dev.otectus.mcacrime.detention.DetentionKind.BUNK;
        }
    }

    /**
     * The pre-0.8.0-review shape: no device descriptor, and a humanoid rig. Kept so a caller that only
     * knows about gear and leads does not have to invent the new fields.
     */
    public PhysicalRestraintView(UUID subject, long generation, long revision,
                                 Map<RestraintSlot, SlotView> slots, int tetherHolderEntityId,
                                 boolean detained) {
        this(subject, generation, revision, slots, tetherHolderEntityId, detained, null, true, "");
    }

    /** Nobody is holding this subject. Entity ids are per level, so -1 cannot collide with one. */
    public static final int NO_HOLDER = -1;

    /**
     * One occupied slot, as the client sees it.
     *
     * @param definitionId        which definition, for the model and the name
     * @param durabilityFraction  0..1 of the definition's configured maximum; never the raw value
     * @param broken              whether it has been used up and is about to come off
     */
    public record SlotView(ResourceLocation definitionId, float durabilityFraction, boolean broken) {

        public SlotView {
            durabilityFraction = Float.isFinite(durabilityFraction)
                    ? Math.max(0.0F, Math.min(1.0F, durabilityFraction))
                    : 1.0F;
        }
    }

    public PhysicalRestraintView {
        Map<RestraintSlot, SlotView> copy = new EnumMap<>(RestraintSlot.class);
        if (slots != null) {
            slots.forEach((slot, view) -> {
                if (slot != null && view != null) {
                    copy.put(slot, view);
                }
            });
        }
        slots = Map.copyOf(copy);
        generation = Math.max(1L, generation);
        revision = Math.max(0L, revision);
        tetherHolderEntityId = tetherHolderEntityId < 0 ? NO_HOLDER : tetherHolderEntityId;
        detained = detained || device != null;
        rigId = rigId == null ? "" : rigId.length() > MAX_RIG_LENGTH ? rigId.substring(0, MAX_RIG_LENGTH) : rigId;
    }

    /** The projection of a server state. The one place the two shapes are related. */
    public static PhysicalRestraintView of(PhysicalRestraintState state, int tetherHolderEntityId,
                                           boolean detained) {
        return of(state, tetherHolderEntityId, detained, null, true, "");
    }

    /**
     * The projection with the device descriptor and the subject's rig (0.8.0 review A2/A3). The rig rides
     * with the gear so a client can never hold cuffs for a body whose rig it was never told about.
     */
    public static PhysicalRestraintView of(PhysicalRestraintState state, int tetherHolderEntityId,
                                           boolean detained, @Nullable DeviceView device, boolean rigHumanoid,
                                           @Nullable String rigId) {
        Map<RestraintSlot, SlotView> slots = new EnumMap<>(RestraintSlot.class);
        for (RestraintSlot slot : RestraintSlot.values()) {
            state.slot(slot).ifPresent(restraint -> slots.put(slot,
                    new SlotView(restraint.definitionId(), restraint.durabilityFraction(),
                            restraint.broken())));
        }
        return new PhysicalRestraintView(state.subject(), state.generation(), state.revision(), slots,
                tetherHolderEntityId, detained, device, rigHumanoid, rigId);
    }

    /** An explicitly empty view: this subject wears nothing and is held by nothing. */
    public static PhysicalRestraintView empty(UUID subject, long generation, long revision) {
        return new PhysicalRestraintView(subject, generation, revision, Map.of(), NO_HOLDER, false, null, true, "");
    }

    public Optional<SlotView> slot(@Nullable RestraintSlot slot) {
        return slot == null ? Optional.empty() : Optional.ofNullable(slots.get(slot));
    }

    /** True when there is nothing to draw for this subject. */
    public boolean vacant() {
        return slots.isEmpty() && tetherHolderEntityId == NO_HOLDER && !detained;
    }
}
