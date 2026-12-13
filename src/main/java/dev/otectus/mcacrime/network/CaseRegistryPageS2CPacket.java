package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.news.CrimeNewsData;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.UUID;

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
        List<CaseAccessPolicy.PublicJailView> jails) implements CustomPacketPayload {

    public static final Type<CaseRegistryPageS2CPacket> TYPE =
            new Type<>(McaCrime.id("case_registry_page"));

    private static final StreamCodec<RegistryFriendlyByteBuf, CaseAccessPolicy.Tab> TAB_CODEC =
            CrimeStreamCodecs.enumCodec(CaseAccessPolicy.Tab.class, "registry tab");
    private static final StreamCodec<RegistryFriendlyByteBuf, CaseAccessPolicy.Filter> FILTER_CODEC =
            CrimeStreamCodecs.enumCodec(CaseAccessPolicy.Filter.class, "registry filter");
    private static final StreamCodec<RegistryFriendlyByteBuf, Resolution> RESOLUTION_CODEC =
            CrimeStreamCodecs.enumCodec(Resolution.class, "case resolution");

    public static final StreamCodec<RegistryFriendlyByteBuf, CaseRegistryPageS2CPacket> STREAM_CODEC =
            StreamCodec.of(CaseRegistryPageS2CPacket::write, CaseRegistryPageS2CPacket::read);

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

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void write(RegistryFriendlyByteBuf buf, CaseRegistryPageS2CPacket msg) {
        TAB_CODEC.encode(buf, msg.tab);
        FILTER_CODEC.encode(buf, msg.filter);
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
            writeRow(buf, row);
        }
        List<CaseAccessPolicy.PublicJailView> j = msg.jails.stream().limit(CaseAccessPolicy.MAX_JAILS).toList();
        buf.writeVarInt(j.size());
        for (CaseAccessPolicy.PublicJailView jail : j) {
            writeJail(buf, jail);
        }
    }

    private static CaseRegistryPageS2CPacket read(RegistryFriendlyByteBuf buf) {
        CaseAccessPolicy.Tab tab = TAB_CODEC.decode(buf);
        CaseAccessPolicy.Filter filter = FILTER_CODEC.decode(buf);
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
            throw new DecoderException("mcacrime: invalid registry page metadata");
        }
        List<CaseAccessPolicy.SummaryRow> rows = PacketBounds.readBoundedList(buf, CaseAccessPolicy.PAGE_SIZE,
                b -> readRow((RegistryFriendlyByteBuf) b));
        List<CaseAccessPolicy.PublicJailView> jails = PacketBounds.readBoundedList(buf, CaseAccessPolicy.MAX_JAILS,
                b -> readJail((RegistryFriendlyByteBuf) b));
        return new CaseRegistryPageS2CPacket(tab, filter, scope, label, page, totalPages, totalVisible,
                rev, newsEnabled, mask, open, rows, jails);
    }

    private static void writeRow(RegistryFriendlyByteBuf buf, CaseAccessPolicy.SummaryRow row) {
        buf.writeUUID(row.caseId());
        buf.writeVarInt(row.caseNumber());
        buf.writeUtf(row.scopeKey(), 128);
        buf.writeUtf(row.jurisdictionLabel(), 128);
        buf.writeResourceLocation(row.crimeType());
        RESOLUTION_CODEC.encode(buf, row.resolution());
        buf.writeUtf(row.attributionKey(), 32);
        buf.writeUtf(row.suspectDisplay(), 64);
        buf.writeUtf(row.custodyStatusKey(), 32);
        buf.writeUtf(row.facilityName(), 64);
        buf.writeVarLong(row.committedAt());
        buf.writeBoolean(row.personallyInvolved());
        buf.writeBoolean(row.hasWarrant());
    }

    private static CaseAccessPolicy.SummaryRow readRow(RegistryFriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        int num = buf.readVarInt();
        String scope = buf.readUtf(128);
        String label = buf.readUtf(128);
        ResourceLocation type = PacketBounds.readResourceLocation(buf);
        Resolution res = RESOLUTION_CODEC.decode(buf);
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

    private static void writeJail(RegistryFriendlyByteBuf buf, CaseAccessPolicy.PublicJailView jail) {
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

    private static CaseAccessPolicy.PublicJailView readJail(RegistryFriendlyByteBuf buf) {
        return new CaseAccessPolicy.PublicJailView(buf.readUUID(), buf.readUtf(64), buf.readUtf(128),
                buf.readInt(), buf.readInt(), buf.readInt(), buf.readUtf(16),
                buf.readInt(), buf.readVarInt(), buf.readVarInt());
    }
}
