package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * Server to client: the full physical-restraint snapshot for a set of subjects (0.7.5 §1.6).
 *
 * <p>Sent on tracking start, reconnect and respawn — the three moments a client's picture of who is
 * restrained may be wrong and no delta will ever tell it so. {@link PhysicalStateDeltaS2CPacket}
 * carries every change after that, and {@link PhysicalStateRemoveS2CPacket} is the explicit
 * "forget this subject" the absence of a delta cannot express.
 *
 * <p>Render data only: slot, definition id, durability fraction, who holds the lead, whether a
 * device has them. No applier, no custody id, no item snapshot, no lock.
 *
 * <p>The list is written truncated at {@link PacketBounds#MAX_PHYSICAL_SUBJECTS} rather than refused
 * on the write side, so an oversized prison roster still produces a decodable packet; the read side
 * rejects a count above the ceiling outright.
 */
public record PhysicalStateS2CPacket(int snapshotId, int batchIndex, boolean last,
                                     List<PhysicalRestraintView> subjects) implements CustomPacketPayload {

    public static final Type<PhysicalStateS2CPacket> TYPE = new Type<>(McaCrime.id("physical_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PhysicalStateS2CPacket> STREAM_CODEC =
            StreamCodec.of((buf, packet) -> {
                buf.writeVarInt(packet.snapshotId);
                buf.writeVarInt(packet.batchIndex);
                buf.writeBoolean(packet.last);
                buf.writeVarInt(packet.subjects.size());
                for (PhysicalRestraintView view : packet.subjects) {
                    PhysicalStateCodec.write(buf, view);
                }
            }, buf -> {
                int snapshotId = buf.readVarInt();
                int batchIndex = buf.readVarInt();
                boolean last = buf.readBoolean();
                return new PhysicalStateS2CPacket(snapshotId, batchIndex, last, PacketBounds.readBoundedList(buf,
                        PacketBounds.MAX_PHYSICAL_SUBJECTS, PhysicalStateCodec::read));
            });

    /**
     * One batch of a scoped snapshot (0.8.0 review A3).
     *
     * <p>A snapshot is the viewer's own scope only: the subjects the server knows this client is tracking in
     * its dimension. It is never the world's roster, and it is never truncated: a scope larger than
     * {@link PacketBounds#MAX_PHYSICAL_SUBJECTS} travels as several batches sharing one {@code snapshotId}.
     * Batch 0 resets the client's picture; every batch merges; {@code last} closes the snapshot. A batch
     * whose id is not the snapshot in progress is stale and is dropped.
     */
    public PhysicalStateS2CPacket {
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
        if (subjects.size() > PacketBounds.MAX_PHYSICAL_SUBJECTS) {
            throw new IllegalArgumentException("A physical-state batch carries at most "
                    + PacketBounds.MAX_PHYSICAL_SUBJECTS + " subjects; split the snapshot into batches");
        }
        batchIndex = Math.max(0, batchIndex);
    }

    /** A complete one-batch snapshot, for callers and tests that have a small set. */
    public PhysicalStateS2CPacket(List<PhysicalRestraintView> subjects) {
        this(0, 0, true, subjects);
    }

    /** Whether this batch starts a snapshot and so resets the client's picture. */
    public boolean reset() {
        return batchIndex == 0;
    }

    /** Splits {@code views} into batches no larger than the wire bound; an empty scope is one empty batch. */
    public static List<PhysicalStateS2CPacket> batches(int snapshotId, List<PhysicalRestraintView> views) {
        List<PhysicalRestraintView> all = views == null ? List.of() : views;
        int size = PacketBounds.MAX_PHYSICAL_SUBJECTS;
        int count = Math.max(1, (all.size() + size - 1) / size);
        java.util.ArrayList<PhysicalStateS2CPacket> out = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            List<PhysicalRestraintView> part = all.subList(Math.min(all.size(), i * size),
                    Math.min(all.size(), (i + 1) * size));
            out.add(new PhysicalStateS2CPacket(snapshotId, i, i == count - 1, part));
        }
        return out;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
