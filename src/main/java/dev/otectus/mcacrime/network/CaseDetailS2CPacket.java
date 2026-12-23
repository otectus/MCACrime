package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/** Access-checked single case detail (returns identical unavailable answer on restricted or nonexistent UUIDs). */
public record CaseDetailS2CPacket(
        UUID caseId,
        boolean available,
        @Nullable CaseAccessPolicy.DetailView detail,
        long worldCaseRevision) implements CustomPacketPayload {

    public static final Type<CaseDetailS2CPacket> TYPE =
            new Type<>(McaCrime.id("case_detail"));

    private static final StreamCodec<RegistryFriendlyByteBuf, Resolution> RESOLUTION_CODEC =
            CrimeStreamCodecs.enumCodec(Resolution.class, "case resolution");

    public static final StreamCodec<RegistryFriendlyByteBuf, CaseDetailS2CPacket> STREAM_CODEC =
            StreamCodec.of(CaseDetailS2CPacket::write, CaseDetailS2CPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void write(RegistryFriendlyByteBuf buf, CaseDetailS2CPacket msg) {
        buf.writeUUID(msg.caseId);
        boolean present = msg.available && msg.detail != null;
        buf.writeBoolean(present);
        buf.writeVarLong(Math.max(0L, msg.worldCaseRevision));
        if (present) {
            writeDetail(buf, msg.detail);
        }
    }

    private static CaseDetailS2CPacket read(RegistryFriendlyByteBuf buf) {
        UUID caseId = buf.readUUID();
        boolean present = buf.readBoolean();
        long rev = buf.readVarLong();
        if (rev < 0L) {
            throw new DecoderException("mcacrime: negative case detail revision");
        }
        CaseAccessPolicy.DetailView detail = present ? readDetail(buf) : null;
        return new CaseDetailS2CPacket(caseId, present, detail, rev);
    }

    private static void writeDetail(RegistryFriendlyByteBuf buf, CaseAccessPolicy.DetailView d) {
        buf.writeUUID(d.caseId());
        buf.writeVarInt(d.caseNumber());
        buf.writeUtf(d.jurisdictionLabel(), 128);
        buf.writeResourceLocation(d.crimeType());
        RESOLUTION_CODEC.encode(buf, d.resolution());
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

    private static CaseAccessPolicy.DetailView readDetail(RegistryFriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        int num = buf.readVarInt();
        String label = buf.readUtf(128);
        ResourceLocation type = PacketBounds.readResourceLocation(buf);
        Resolution res = RESOLUTION_CODEC.decode(buf);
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
}
