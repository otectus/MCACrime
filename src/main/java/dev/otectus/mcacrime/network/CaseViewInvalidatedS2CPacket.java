package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Notifies clients that case or guard-access state changed so an open Case Registry refreshes cleanly.
 *
 * @param quiet true when an open registry should refresh but nobody needs telling: a cell filled, emptied or paused
 */
public record CaseViewInvalidatedS2CPacket(long worldCaseRevision, boolean quiet) {

    public static void encode(CaseViewInvalidatedS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeVarLong(Math.max(0L, msg.worldCaseRevision));
        buf.writeBoolean(msg.quiet);
    }

    public static CaseViewInvalidatedS2CPacket decode(FriendlyByteBuf buf) {
        return new CaseViewInvalidatedS2CPacket(Math.max(0L, buf.readVarLong()), buf.readBoolean());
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
