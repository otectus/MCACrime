package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Notifies clients that case or guard-access state changed so an open Case Registry refreshes cleanly. */
public record CaseViewInvalidatedS2CPacket(long worldCaseRevision) {

    public static void encode(CaseViewInvalidatedS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeVarLong(Math.max(0L, msg.worldCaseRevision));
    }

    public static CaseViewInvalidatedS2CPacket decode(FriendlyByteBuf buf) {
        return new CaseViewInvalidatedS2CPacket(Math.max(0L, buf.readVarLong()));
    }

    public static void handle(CaseViewInvalidatedS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> CrimeClientHandlers.onCaseViewInvalidated(msg)));
    }
}
