package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Requests a server-filtered, server-redacted page from {@link CaseAccessPolicy}. */
public record RequestCaseRegistryPageC2SPacket(
        CaseAccessPolicy.Tab tab,
        CaseAccessPolicy.Filter filter,
        String scopeKey,
        String searchQuery,
        int page) {

    public RequestCaseRegistryPageC2SPacket {
        tab = tab == null ? CaseAccessPolicy.Tab.VILLAGE_DOCKET : tab;
        filter = filter == null ? CaseAccessPolicy.Filter.ALL_ACTIVE : filter;
        scopeKey = scopeKey == null ? "" : (scopeKey.length() <= 128 ? scopeKey : scopeKey.substring(0, 128));
        searchQuery = searchQuery == null ? "" : (searchQuery.length() <= 48 ? searchQuery : searchQuery.substring(0, 48));
        page = Math.max(0, Math.min(page, 10_000));
    }

    public static void encode(RequestCaseRegistryPageC2SPacket msg, FriendlyByteBuf buf) {
        PacketBounds.writeEnum(buf, msg.tab);
        PacketBounds.writeEnum(buf, msg.filter);
        buf.writeUtf(msg.scopeKey, 128);
        buf.writeUtf(msg.searchQuery, 48);
        buf.writeVarInt(msg.page);
    }

    public static RequestCaseRegistryPageC2SPacket decode(FriendlyByteBuf buf) {
        CaseAccessPolicy.Tab tab = PacketBounds.readEnum(buf, CaseAccessPolicy.Tab.class)
                .orElseThrow(() -> new DecoderException("Invalid registry tab"));
        CaseAccessPolicy.Filter filter = PacketBounds.readEnum(buf, CaseAccessPolicy.Filter.class)
                .orElseThrow(() -> new DecoderException("Invalid registry filter"));
        String scope = buf.readUtf(128);
        String query = buf.readUtf(48);
        int page = buf.readVarInt();
        if (page < 0 || page > 10_000) {
            throw new DecoderException("Registry page out of bounds: " + page);
        }
        return new RequestCaseRegistryPageC2SPacket(tab, filter, scope, query, page);
    }

    public static void handle(RequestCaseRegistryPageC2SPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.CASE_REGISTRY, sender -> {
            CaseAccessPolicy.RegistryPage result = CaseAccessPolicy.queryPage(
                    sender, msg.tab, msg.filter, msg.scopeKey, msg.searchQuery, msg.page);
            CrimeNetwork.sendCaseRegistryPage(sender, CaseRegistryPageS2CPacket.from(result, false));
        });
    }
}
