package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server-to-client HUD sync for an active pre-intake bounty-guard escort (1.0.1 §4).
 * Display-only; contains zero client-side references so dedicated servers load it cleanly.
 */
public record BountyEscortStatusS2CPacket(
        boolean active,
        String destinationName,
        int remainingTicks,
        int totalTicks,
        int struggleProgress,
        int struggleRequired,
        boolean distracted) implements CustomPacketPayload {

    public static final int MAX_NAME_LEN = 96;

    public static final Type<BountyEscortStatusS2CPacket> TYPE =
            new Type<>(McaCrime.id("bounty_escort_status"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BountyEscortStatusS2CPacket> STREAM_CODEC =
            StreamCodec.of(BountyEscortStatusS2CPacket::encode, BountyEscortStatusS2CPacket::decode);

    public BountyEscortStatusS2CPacket {
        destinationName = destinationName == null ? ""
                : (destinationName.length() > MAX_NAME_LEN ? destinationName.substring(0, MAX_NAME_LEN) : destinationName);
        remainingTicks = Math.max(0, remainingTicks);
        totalTicks = Math.max(0, totalTicks);
        struggleProgress = Math.max(0, struggleProgress);
        struggleRequired = Math.max(1, struggleRequired);
    }

    public static BountyEscortStatusS2CPacket inactive() {
        return new BountyEscortStatusS2CPacket(false, "", 0, 0, 0, 76, false);
    }

    private static void encode(RegistryFriendlyByteBuf buf, BountyEscortStatusS2CPacket msg) {
        buf.writeBoolean(msg.active);
        buf.writeUtf(msg.destinationName, MAX_NAME_LEN);
        buf.writeVarInt(msg.remainingTicks);
        buf.writeVarInt(msg.totalTicks);
        buf.writeVarInt(msg.struggleProgress);
        buf.writeVarInt(msg.struggleRequired);
        buf.writeBoolean(msg.distracted);
    }

    private static BountyEscortStatusS2CPacket decode(RegistryFriendlyByteBuf buf) {
        boolean active = buf.readBoolean();
        String name = buf.readUtf(MAX_NAME_LEN);
        int rem = Math.max(0, buf.readVarInt());
        int tot = Math.max(0, buf.readVarInt());
        int prog = Math.max(0, buf.readVarInt());
        int req = Math.max(1, buf.readVarInt());
        boolean distracted = buf.readBoolean();
        return new BountyEscortStatusS2CPacket(active, name, rem, tot, prog, req, distracted);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
