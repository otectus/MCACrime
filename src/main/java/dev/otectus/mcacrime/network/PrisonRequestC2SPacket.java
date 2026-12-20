package dev.otectus.mcacrime.network;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

public record PrisonRequestC2SPacket(UUID context, int action) {

    public static void encode(PrisonRequestC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.context);
        buf.writeVarInt(msg.action);
    }

    public static PrisonRequestC2SPacket decode(FriendlyByteBuf buf) {
        return new PrisonRequestC2SPacket(buf.readUUID(), buf.readVarInt());
    }

    public static void handle(PrisonRequestC2SPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.CASE_REGISTRY, sender ->
                dev.otectus.mcacrime.facility.PrisonManagement.handle(sender, msg));
    }
}
