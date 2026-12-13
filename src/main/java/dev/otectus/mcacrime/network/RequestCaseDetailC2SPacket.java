package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/** Requests authorized detail projection for a single case UUID. */
public record RequestCaseDetailC2SPacket(UUID caseId) implements CustomPacketPayload {

    public static final Type<RequestCaseDetailC2SPacket> TYPE =
            new Type<>(McaCrime.id("request_case_detail"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestCaseDetailC2SPacket> STREAM_CODEC =
            StreamCodec.composite(UUIDUtil.STREAM_CODEC, RequestCaseDetailC2SPacket::caseId,
                    RequestCaseDetailC2SPacket::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(RequestCaseDetailC2SPacket msg, IPayloadContext context) {
        ServerPacketGuard.accept(context, RequestBudget.Category.CASE_REGISTRY, sender -> {
            CaseAccessPolicy.DetailResult res = CaseAccessPolicy.queryDetail(sender, msg.caseId);
            CrimeNetwork.sendCaseDetail(sender, new CaseDetailS2CPacket(
                    res.caseId(), res.available(), res.detail(), res.worldCaseRevision()));
        });
    }
}
