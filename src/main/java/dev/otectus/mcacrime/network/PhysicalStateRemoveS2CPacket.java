package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.UUID;

/**
 * Server to client: forget this subject's physical state entirely.
 *
 * <p>An explicit message rather than an empty delta, because "free" and "no longer tracked" are
 * different facts and a client that conflates them leaves cuffs drawn on somebody who was released
 * out of view. It carries the revision it was issued at so a removal that overtakes a later
 * application is discarded rather than obeyed.
 */
public record PhysicalStateRemoveS2CPacket(UUID subject, long generation, long revision) implements CustomPacketPayload {

    public static final Type<PhysicalStateRemoveS2CPacket> TYPE =
            new Type<>(McaCrime.id("physical_state_remove"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PhysicalStateRemoveS2CPacket> STREAM_CODEC =
            StreamCodec.composite(
                    UUIDUtil.STREAM_CODEC, PhysicalStateRemoveS2CPacket::subject,
                    CrimeStreamCodecs.LONG, PhysicalStateRemoveS2CPacket::generation,
                    CrimeStreamCodecs.LONG, PhysicalStateRemoveS2CPacket::revision,
                    PhysicalStateRemoveS2CPacket::new);

    /**
     * A removal naming only a revision. Generation 0 with revision 0 is the unconditional form the server
     * sends when it has no state left to quote; a removal that names a generation can never erase a newer
     * hold (0.8.0 review A3).
     */
    public PhysicalStateRemoveS2CPacket(UUID subject, long revision) {
        this(subject, 0L, revision);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
