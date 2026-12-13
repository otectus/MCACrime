package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Notifies clients that case or guard-access state changed so an open Case Registry refreshes cleanly. */
public record CaseViewInvalidatedS2CPacket(long worldCaseRevision) implements CustomPacketPayload {

    public static final Type<CaseViewInvalidatedS2CPacket> TYPE =
            new Type<>(McaCrime.id("case_view_invalidated"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CaseViewInvalidatedS2CPacket> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> buf.writeVarLong(Math.max(0L, msg.worldCaseRevision)),
                    buf -> {
                        long v = buf.readVarLong();
                        if (v < 0L) {
                            throw new DecoderException("mcacrime: negative worldCaseRevision");
                        }
                        return new CaseViewInvalidatedS2CPacket(v);
                    });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
