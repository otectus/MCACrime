package dev.otectus.mcacrime.network;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import dev.otectus.mcacrime.McaCrime;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record PrisonRequestC2SPacket(UUID context, int action) implements CustomPacketPayload {

    public static final Type<PrisonRequestC2SPacket> TYPE = new Type<>(McaCrime.id("prison_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrisonRequestC2SPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), PrisonRequestC2SPacket::decode);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void encode(PrisonRequestC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.context);
        buf.writeVarInt(msg.action);
    }

    public static PrisonRequestC2SPacket decode(FriendlyByteBuf buf) {
        return new PrisonRequestC2SPacket(buf.readUUID(), buf.readVarInt());
    }

    public static void handle(PrisonRequestC2SPacket msg, IPayloadContext ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.CASE_REGISTRY, sender ->
                dev.otectus.mcacrime.facility.PrisonManagement.handle(sender, msg));
    }
}
