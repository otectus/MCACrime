package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server→client: the receiving player's own captivity status (spec §10.3; 0.9.7 adds real captor display name,
 * fixed NPC captivity countdown, and open family ransom summary). Sent on transitions and display-only.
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
        String ransomStatus) {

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

    public static void encode(CaptiveStatusS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.captive);
        buf.writeBoolean(msg.lawful);
        buf.writeUtf(msg.captor, 128);
        buf.writeLong(msg.capRemainingTicks);
        buf.writeLong(msg.ransomAmount);
        buf.writeUtf(msg.ransomCurrencyText, 128);
        buf.writeUtf(msg.ransomContact, 128);
        buf.writeLong(msg.ransomExpiresRemainingTicks);
        buf.writeUtf(msg.ransomStatus, 64);
    }

    public static CaptiveStatusS2CPacket decode(FriendlyByteBuf buf) {
        return new CaptiveStatusS2CPacket(
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(128),
                buf.readLong(),
                buf.readLong(),
                buf.readUtf(128),
                buf.readUtf(128),
                buf.readLong(),
                buf.readUtf(64));
    }

    public static void handle(CaptiveStatusS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CrimeClientHandlers.onCaptiveStatus(msg)));
    }
}
