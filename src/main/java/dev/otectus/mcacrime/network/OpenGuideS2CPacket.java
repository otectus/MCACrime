package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server to client: open the field guide at a chapter (0.8.0 review B1). Sent by the field guide item and by
 * {@code /crime guide}; always preceded by a fresh {@link ServerRulesS2CPacket}, so the guide's live values are the
 * server's at the moment it opened. Carries a chapter id and nothing else. Routed on the client through
 * {@link CrimeClientPayloadRouter}, so this common class names no client type.
 */
public record OpenGuideS2CPacket(String chapter) implements CustomPacketPayload {

    public static final Type<OpenGuideS2CPacket> TYPE = new Type<>(McaCrime.id("open_guide"));

    public static final StreamCodec<FriendlyByteBuf, OpenGuideS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, msg) -> buf.writeUtf(msg.chapter, PacketBounds.MAX_ID_LENGTH),
            buf -> new OpenGuideS2CPacket(buf.readUtf(PacketBounds.MAX_ID_LENGTH)));

    public OpenGuideS2CPacket {
        chapter = chapter == null ? "" : chapter;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
