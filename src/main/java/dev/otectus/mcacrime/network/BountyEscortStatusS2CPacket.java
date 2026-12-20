package dev.otectus.mcacrime.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server-to-client HUD sync for an active pre-intake bounty-guard escort (1.0.1 §4).
 * Appended at the tail of {@code CrimeNetwork} so earlier message indices stay untouched.
 */
public record BountyEscortStatusS2CPacket(
        boolean active,
        String destinationName,
        int remainingTicks,
        int totalTicks,
        int struggleProgress,
        int struggleRequired,
        boolean distracted) {

    private static final int MAX_NAME_LEN = 96;

    public static BountyEscortStatusS2CPacket inactive() {
        return new BountyEscortStatusS2CPacket(false, "", 0, 0, 0, 76, false);
    }

    public static void encode(BountyEscortStatusS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.active);
        String safeName = msg.destinationName == null ? "" : msg.destinationName;
        if (safeName.length() > MAX_NAME_LEN) {
            safeName = safeName.substring(0, MAX_NAME_LEN);
        }
        buf.writeUtf(safeName, MAX_NAME_LEN);
        buf.writeVarInt(Math.max(0, msg.remainingTicks));
        buf.writeVarInt(Math.max(0, msg.totalTicks));
        buf.writeVarInt(Math.max(0, msg.struggleProgress));
        buf.writeVarInt(Math.max(1, msg.struggleRequired));
        buf.writeBoolean(msg.distracted);
    }

    public static BountyEscortStatusS2CPacket decode(FriendlyByteBuf buf) {
        boolean active = buf.readBoolean();
        String name = buf.readUtf(MAX_NAME_LEN);
        int rem = Math.max(0, buf.readVarInt());
        int tot = Math.max(0, buf.readVarInt());
        int prog = Math.max(0, buf.readVarInt());
        int req = Math.max(1, buf.readVarInt());
        boolean distracted = buf.readBoolean();
        return new BountyEscortStatusS2CPacket(active, name, rem, tot, prog, req, distracted);
    }

    public static void handle(BountyEscortStatusS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> dev.otectus.mcacrime.client.ClientBountyEscortData.update(
                        msg.active, msg.destinationName, msg.remainingTicks, msg.totalTicks,
                        msg.struggleProgress, msg.struggleRequired, msg.distracted)));
        context.setPacketHandled(true);
    }
}
