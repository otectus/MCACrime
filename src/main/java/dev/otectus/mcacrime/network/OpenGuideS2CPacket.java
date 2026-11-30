package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Server to client: open the field guide at a chapter (0.8.0 review B1). Sent by the field guide item and by
 * {@code /crime guide}; always preceded on the same channel by a fresh {@link ServerRulesS2CPacket}, so the
 * guide's live values are the server's at the moment it opened. Carries a chapter id and nothing else.
 */
public record OpenGuideS2CPacket(String chapter) {

    public OpenGuideS2CPacket {
        chapter = chapter == null ? "" : chapter;
    }

    public static void encode(OpenGuideS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.chapter, PacketBounds.MAX_ID_LENGTH);
    }

    public static OpenGuideS2CPacket decode(FriendlyByteBuf buf) {
        return new OpenGuideS2CPacket(buf.readUtf(PacketBounds.MAX_ID_LENGTH));
    }

    public static void handle(OpenGuideS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CrimeClientHandlers.onOpenGuide(msg)));
    }
}
