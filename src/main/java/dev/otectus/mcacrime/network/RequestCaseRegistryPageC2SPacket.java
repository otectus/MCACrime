package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Requests a server-filtered, server-redacted page from {@link CaseAccessPolicy}. */
public record RequestCaseRegistryPageC2SPacket(
        CaseAccessPolicy.Tab tab,
        CaseAccessPolicy.Filter filter,
        String scopeKey,
        String searchQuery,
        int page) implements CustomPacketPayload {

    public static final Type<RequestCaseRegistryPageC2SPacket> TYPE =
            new Type<>(McaCrime.id("request_case_registry_page"));

    private static final StreamCodec<RegistryFriendlyByteBuf, CaseAccessPolicy.Tab> TAB_CODEC =
            CrimeStreamCodecs.enumCodec(CaseAccessPolicy.Tab.class, "registry tab");
    private static final StreamCodec<RegistryFriendlyByteBuf, CaseAccessPolicy.Filter> FILTER_CODEC =
            CrimeStreamCodecs.enumCodec(CaseAccessPolicy.Filter.class, "registry filter");

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestCaseRegistryPageC2SPacket> STREAM_CODEC =
            StreamCodec.of(RequestCaseRegistryPageC2SPacket::write, RequestCaseRegistryPageC2SPacket::read);

    public RequestCaseRegistryPageC2SPacket {
        tab = tab == null ? CaseAccessPolicy.Tab.VILLAGE_DOCKET : tab;
        filter = filter == null ? CaseAccessPolicy.Filter.ALL_ACTIVE : filter;
        scopeKey = scopeKey == null ? "" : (scopeKey.length() <= 128 ? scopeKey : scopeKey.substring(0, 128));
        searchQuery = searchQuery == null ? "" : (searchQuery.length() <= 48 ? searchQuery : searchQuery.substring(0, 48));
        page = Math.max(0, Math.min(page, 10_000));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void write(RegistryFriendlyByteBuf buf, RequestCaseRegistryPageC2SPacket msg) {
        TAB_CODEC.encode(buf, msg.tab);
        FILTER_CODEC.encode(buf, msg.filter);
        buf.writeUtf(msg.scopeKey, 128);
        buf.writeUtf(msg.searchQuery, 48);
        buf.writeVarInt(msg.page);
    }

    private static RequestCaseRegistryPageC2SPacket read(RegistryFriendlyByteBuf buf) {
        CaseAccessPolicy.Tab tab = TAB_CODEC.decode(buf);
        CaseAccessPolicy.Filter filter = FILTER_CODEC.decode(buf);
        String scope = buf.readUtf(128);
        String query = buf.readUtf(48);
        int page = buf.readVarInt();
        if (page < 0 || page > 10_000) {
            throw new DecoderException("mcacrime: registry page out of bounds: " + page);
        }
        return new RequestCaseRegistryPageC2SPacket(tab, filter, scope, query, page);
    }

    static void handle(RequestCaseRegistryPageC2SPacket msg, IPayloadContext context) {
        ServerPacketGuard.accept(context, RequestBudget.Category.CASE_REGISTRY, sender -> {
            CaseAccessPolicy.RegistryPage result = CaseAccessPolicy.queryPage(
                    sender, msg.tab, msg.filter, msg.scopeKey, msg.searchQuery, msg.page);
            CrimeNetwork.sendCaseRegistryPage(sender, CaseRegistryPageS2CPacket.from(result, false));
        });
    }
}
