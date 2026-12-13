package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server→client: the receiving player's own captivity status (spec §10.3; 0.9.7 adds real captor display name,
 * fixed NPC captivity countdown, and open family ransom summary). Sent on transitions and login; display-only.
 */
public record CaptiveStatusS2CPacket(
        boolean captive,
        boolean lawful,
        String captor,
        long capRemainingTicks,
        long ransomAmount,
        String ransomCurrencyText,
        String ransomContact,
        long ransomExpiresRemainingTicks,
        String ransomStatus) implements CustomPacketPayload {

    /** A captor name bound, validated in {@link dev.otectus.mcacrime.network.PacketBounds}. */
    public static final int MAX_CAPTOR_LENGTH = 64;
    public static final int MAX_TEXT_LENGTH = 128;
    public static final int MAX_STATUS_LENGTH = 64;

    public static final Type<CaptiveStatusS2CPacket> TYPE = new Type<>(McaCrime.id("captive_status"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CaptiveStatusS2CPacket> STREAM_CODEC =
            StreamCodec.of(CaptiveStatusS2CPacket::encode, CaptiveStatusS2CPacket::decode);

    public CaptiveStatusS2CPacket(boolean captive, boolean lawful, String captor, long capRemainingTicks) {
        this(captive, lawful, captor, capRemainingTicks, 0L, "", "", 0L, "");
    }

    public CaptiveStatusS2CPacket {
        captor = captor == null ? "" : captor;
        capRemainingTicks = Math.max(0L, capRemainingTicks);
        ransomAmount = Math.max(0L, ransomAmount);
        ransomCurrencyText = ransomCurrencyText == null ? "" : ransomCurrencyText;
        ransomContact = ransomContact == null ? "" : ransomContact;
        ransomExpiresRemainingTicks = Math.max(0L, ransomExpiresRemainingTicks);
        ransomStatus = ransomStatus == null ? "" : ransomStatus;
    }

    private static void encode(RegistryFriendlyByteBuf buf, CaptiveStatusS2CPacket msg) {
        buf.writeBoolean(msg.captive);
        buf.writeBoolean(msg.lawful);
        buf.writeUtf(msg.captor, MAX_CAPTOR_LENGTH);
        buf.writeLong(msg.capRemainingTicks);
        buf.writeLong(msg.ransomAmount);
        buf.writeUtf(msg.ransomCurrencyText, MAX_TEXT_LENGTH);
        buf.writeUtf(msg.ransomContact, MAX_TEXT_LENGTH);
        buf.writeLong(msg.ransomExpiresRemainingTicks);
        buf.writeUtf(msg.ransomStatus, MAX_STATUS_LENGTH);
    }

    private static CaptiveStatusS2CPacket decode(RegistryFriendlyByteBuf buf) {
        return new CaptiveStatusS2CPacket(
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(MAX_CAPTOR_LENGTH),
                buf.readLong(),
                buf.readLong(),
                buf.readUtf(MAX_TEXT_LENGTH),
                buf.readUtf(MAX_TEXT_LENGTH),
                buf.readLong(),
                buf.readUtf(MAX_STATUS_LENGTH));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
