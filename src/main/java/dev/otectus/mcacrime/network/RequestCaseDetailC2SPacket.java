package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/** Requests authorized detail projection for a single case UUID. */
public record RequestCaseDetailC2SPacket(UUID caseId) {

    public static void encode(RequestCaseDetailC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.caseId);
    }

    public static RequestCaseDetailC2SPacket decode(FriendlyByteBuf buf) {
        return new RequestCaseDetailC2SPacket(buf.readUUID());
    }

    public static void handle(RequestCaseDetailC2SPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.CASE_REGISTRY, sender -> {
            CaseAccessPolicy.DetailResult res = CaseAccessPolicy.queryDetail(sender, msg.caseId);
            CrimeNetwork.sendCaseDetail(sender, new CaseDetailS2CPacket(
                    res.caseId(), res.available(), res.detail(), res.worldCaseRevision()));
        });
    }
}
