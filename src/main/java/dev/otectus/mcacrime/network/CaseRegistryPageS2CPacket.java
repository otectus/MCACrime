package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.news.CrimeNewsData;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Server-authored, access-filtered registry page response (0.9.7). */
public record CaseRegistryPageS2CPacket(
        CaseAccessPolicy.Tab tab,
        CaseAccessPolicy.Filter filter,
        String scopeKey,
        String jurisdictionLabel,
        int page,
        int totalPages,
        int totalVisible,
        long worldCaseRevision,
        boolean newsEnabled,
        int newsCategoryMask,
        boolean openScreen,
        List<CaseAccessPolicy.SummaryRow> rows,
        List<CaseAccessPolicy.PublicJailView> jails) {

    public CaseRegistryPageS2CPacket {
        tab = tab == null ? CaseAccessPolicy.Tab.VILLAGE_DOCKET : tab;
        filter = filter == null ? CaseAccessPolicy.Filter.ALL_ACTIVE : filter;
        scopeKey = scopeKey == null ? "" : scopeKey;
        jurisdictionLabel = jurisdictionLabel == null ? "" : jurisdictionLabel;
        page = Math.max(0, page);
        totalPages = Math.max(1, totalPages);
        totalVisible = Math.max(0, totalVisible);
        worldCaseRevision = Math.max(0L, worldCaseRevision);
        newsCategoryMask = newsCategoryMask & CrimeNewsData.CAT_ALL;
        rows = rows == null ? List.of() : rows.stream().limit(CaseAccessPolicy.PAGE_SIZE).toList();
        jails = jails == null ? List.of() : jails.stream().limit(CaseAccessPolicy.MAX_JAILS).toList();
    }

    public static CaseRegistryPageS2CPacket from(CaseAccessPolicy.RegistryPage p, boolean openScreen) {
        return new CaseRegistryPageS2CPacket(p.tab(), p.filter(), p.scopeKey(), p.jurisdictionLabel(),
                p.page(), p.totalPages(), p.totalVisible(), p.worldCaseRevision(), p.newsEnabled(),
                p.newsCategoryMask(), openScreen, p.rows(), p.jails());
    }

    public static void encode(CaseRegistryPageS2CPacket msg, FriendlyByteBuf buf) {
        PacketBounds.writeEnum(buf, msg.tab);
        PacketBounds.writeEnum(buf, msg.filter);
        buf.writeUtf(msg.scopeKey, 128);
        buf.writeUtf(msg.jurisdictionLabel, 128);
        buf.writeVarInt(msg.page);
        buf.writeVarInt(msg.totalPages);
        buf.writeVarInt(msg.totalVisible);
        buf.writeVarLong(msg.worldCaseRevision);
        buf.writeBoolean(msg.newsEnabled);
        buf.writeVarInt(msg.newsCategoryMask);
        buf.writeBoolean(msg.openScreen);
        List<CaseAccessPolicy.SummaryRow> r = msg.rows.stream().limit(CaseAccessPolicy.PAGE_SIZE).toList();
        buf.writeVarInt(r.size());
        for (CaseAccessPolicy.SummaryRow row : r) {
            encodeRow(buf, row);
        }
        List<CaseAccessPolicy.PublicJailView> j = msg.jails.stream().limit(CaseAccessPolicy.MAX_JAILS).toList();
        buf.writeVarInt(j.size());
        for (CaseAccessPolicy.PublicJailView jail : j) {
            encodeJail(buf, jail);
        }
    }

    public static CaseRegistryPageS2CPacket decode(FriendlyByteBuf buf) {
        CaseAccessPolicy.Tab tab = PacketBounds.readEnum(buf, CaseAccessPolicy.Tab.class)
                .orElseThrow(() -> new DecoderException("Invalid registry tab"));
        CaseAccessPolicy.Filter filter = PacketBounds.readEnum(buf, CaseAccessPolicy.Filter.class)
                .orElseThrow(() -> new DecoderException("Invalid registry filter"));
        String scope = buf.readUtf(128);
        String label = buf.readUtf(128);
        int page = buf.readVarInt();
        int totalPages = buf.readVarInt();
        int totalVisible = buf.readVarInt();
        long rev = buf.readVarLong();
        boolean newsEnabled = buf.readBoolean();
        int mask = buf.readVarInt();
        boolean open = buf.readBoolean();
        if (page < 0 || totalPages < 1 || totalVisible < 0 || rev < 0L) {
            throw new DecoderException("Invalid page metadata");
        }
        List<CaseAccessPolicy.SummaryRow> rows = PacketBounds.readBoundedList(buf, CaseAccessPolicy.PAGE_SIZE,
                CaseRegistryPageS2CPacket::decodeRow);
        List<CaseAccessPolicy.PublicJailView> jails = PacketBounds.readBoundedList(buf, CaseAccessPolicy.MAX_JAILS,
                CaseRegistryPageS2CPacket::decodeJail);
        return new CaseRegistryPageS2CPacket(tab, filter, scope, label, page, totalPages, totalVisible,
                rev, newsEnabled, mask, open, rows, jails);
    }

    private static void encodeRow(FriendlyByteBuf buf, CaseAccessPolicy.SummaryRow row) {
        buf.writeUUID(row.caseId());
        buf.writeVarInt(row.caseNumber());
        buf.writeUtf(row.scopeKey(), 128);
        buf.writeUtf(row.jurisdictionLabel(), 128);
        buf.writeResourceLocation(row.crimeType());
        PacketBounds.writeEnum(buf, row.resolution());
        buf.writeUtf(row.attributionKey(), 32);
        buf.writeUtf(row.suspectDisplay(), 64);
        buf.writeUtf(row.custodyStatusKey(), 32);
        buf.writeUtf(row.facilityName(), 64);
        buf.writeVarLong(row.committedAt());
        buf.writeBoolean(row.personallyInvolved());
        buf.writeBoolean(row.hasWarrant());
    }

    private static CaseAccessPolicy.SummaryRow decodeRow(FriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        int num = buf.readVarInt();
        String scope = buf.readUtf(128);
        String label = buf.readUtf(128);
        ResourceLocation type = PacketBounds.readResourceLocation(buf);
        Resolution res = PacketBounds.readEnum(buf, Resolution.class)
                .orElseThrow(() -> new DecoderException("Invalid resolution"));
        String attr = buf.readUtf(32);
        String suspect = buf.readUtf(64);
        String custody = buf.readUtf(32);
        String facility = buf.readUtf(64);
        long at = buf.readVarLong();
        boolean involved = buf.readBoolean();
        boolean warrant = buf.readBoolean();
        return new CaseAccessPolicy.SummaryRow(id, num, scope, label, type, res, attr, suspect,
                custody, facility, at, involved, warrant);
    }

    private static void encodeJail(FriendlyByteBuf buf, CaseAccessPolicy.PublicJailView jail) {
        buf.writeUUID(jail.jailId());
        buf.writeUtf(jail.name(), 64);
        buf.writeUtf(jail.jurisdictionLabel(), 128);
        buf.writeInt(jail.entranceX());
        buf.writeInt(jail.entranceY());
        buf.writeInt(jail.entranceZ());
        buf.writeUtf(jail.directionKey(), 16);
        buf.writeInt(jail.distanceBlocks());
        buf.writeVarInt(jail.occupiedCells());
        buf.writeVarInt(jail.totalCells());
    }

    private static CaseAccessPolicy.PublicJailView decodeJail(FriendlyByteBuf buf) {
        return new CaseAccessPolicy.PublicJailView(buf.readUUID(), buf.readUtf(64), buf.readUtf(128),
                buf.readInt(), buf.readInt(), buf.readInt(), buf.readUtf(16),
                buf.readInt(), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(CaseRegistryPageS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> CrimeClientHandlers.onCaseRegistryPage(msg)));
    }
}
