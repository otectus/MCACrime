package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.client.CrimeClientHandlers;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Access-checked single case detail (returns identical unavailable answer on restricted or nonexistent UUIDs). */
public record CaseDetailS2CPacket(
        UUID caseId,
        boolean available,
        @Nullable CaseAccessPolicy.DetailView detail,
        long worldCaseRevision) {

    public static void encode(CaseDetailS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.caseId);
        boolean present = msg.available && msg.detail != null;
        buf.writeBoolean(present);
        buf.writeVarLong(Math.max(0L, msg.worldCaseRevision));
        if (present) {
            encodeDetail(buf, msg.detail);
        }
    }

    public static CaseDetailS2CPacket decode(FriendlyByteBuf buf) {
        UUID caseId = buf.readUUID();
        boolean present = buf.readBoolean();
        long rev = buf.readVarLong();
        if (rev < 0L) {
            throw new DecoderException("Negative revision");
        }
        CaseAccessPolicy.DetailView detail = present ? decodeDetail(buf) : null;
        return new CaseDetailS2CPacket(caseId, present, detail, rev);
    }

    private static void encodeDetail(FriendlyByteBuf buf, CaseAccessPolicy.DetailView d) {
        buf.writeUUID(d.caseId());
        buf.writeVarInt(d.caseNumber());
        buf.writeUtf(d.jurisdictionLabel(), 128);
        buf.writeResourceLocation(d.crimeType());
        PacketBounds.writeEnum(buf, d.resolution());
        buf.writeUtf(d.attributionKey(), 32);
        buf.writeUtf(d.suspectDisplay(), 64);
        buf.writeUtf(d.victimDisplay(), 64);
        buf.writeUtf(d.landmarkHint(), 64);
        buf.writeUtf(d.custodyStatusKey(), 32);
        buf.writeUtf(d.facilityName(), 64);
        buf.writeVarLong(d.committedAt());
        buf.writeVarLong(d.identifiedAt());
        buf.writeVarLong(d.fineAmount());
        buf.writeUtf(d.fineText(), 64);
        buf.writeVarLong(d.remainingJailTicks());
        buf.writeUtf(d.pauseKey(), CaseAccessPolicy.MAX_PAUSE_KEY);
        buf.writeBoolean(d.hasWarrant());
        buf.writeBoolean(d.investigationClosed());
        buf.writeBoolean(d.archived());
        buf.writeUtf(d.ownStatement(), 256);
        List<String> ev = d.ownEvidenceLines().stream().limit(CaseAccessPolicy.MAX_EVIDENCE_LINES).toList();
        buf.writeVarInt(ev.size());
        for (String line : ev) {
            buf.writeUtf(line, 160);
        }
        List<String> tl = d.timelineKeys().stream().limit(CaseAccessPolicy.MAX_TIMELINE_KEYS).toList();
        buf.writeVarInt(tl.size());
        for (String key : tl) {
            buf.writeUtf(key, 64);
        }
    }

    private static CaseAccessPolicy.DetailView decodeDetail(FriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        int num = buf.readVarInt();
        String label = buf.readUtf(128);
        ResourceLocation type = PacketBounds.readResourceLocation(buf);
        Resolution res = PacketBounds.readEnum(buf, Resolution.class)
                .orElseThrow(() -> new DecoderException("Invalid resolution"));
        String attr = buf.readUtf(32);
        String suspect = buf.readUtf(64);
        String victim = buf.readUtf(64);
        String landmark = buf.readUtf(64);
        String custody = buf.readUtf(32);
        String facility = buf.readUtf(64);
        long committedAt = buf.readVarLong();
        long identifiedAt = buf.readVarLong();
        long fineAmount = buf.readVarLong();
        String fineText = buf.readUtf(64);
        long jailTicks = buf.readVarLong();
        String pause = buf.readUtf(CaseAccessPolicy.MAX_PAUSE_KEY);
        boolean warrant = buf.readBoolean();
        boolean closed = buf.readBoolean();
        boolean archived = buf.readBoolean();
        String ownStmt = buf.readUtf(256);
        List<String> ev = PacketBounds.readBoundedList(buf, CaseAccessPolicy.MAX_EVIDENCE_LINES,
                b -> b.readUtf(160));
        List<String> tl = PacketBounds.readBoundedList(buf, CaseAccessPolicy.MAX_TIMELINE_KEYS,
                b -> b.readUtf(64));
        return new CaseAccessPolicy.DetailView(id, num, label, type, res, attr, suspect, victim, landmark,
                custody, facility, committedAt, identifiedAt, fineAmount, fineText, jailTicks, pause,
                warrant, closed, archived, ownStmt, ev, tl);
    }

    public static void handle(CaseDetailS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> CrimeClientHandlers.onCaseDetail(msg)));
    }
}
