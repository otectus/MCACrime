package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.config.PublicNameAnonymization;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.network.CaseDetailS2CPacket;
import dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseAttributionAndAccessTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation THEFT = ResourceLocation.fromNamespaceAndPath("mcacrime", "theft");

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private static boolean containsSubarray(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    @Test
    void attributionProgressesMonotonicallyAndRoundTrips() {
        UUID caseId = UUID.randomUUID();
        CaseMetadata meta = new CaseMetadata(caseId, 7, "minecraft:overworld/1",
                CaseMetadata.Attribution.UNIDENTIFIED, 0L, "Rowan Vale", "Alder", "Mill",
                false, false, 0L, 0L, 0L, false, 0);
        assertFalse(meta.internalLeadKnown());
        assertFalse(meta.publiclyIdentified());

        CaseMetadata internal = meta.withAttribution(CaseMetadata.Attribution.IDENTIFIED_INTERNAL, 2400L, "Rowan Vale");
        assertTrue(internal.internalLeadKnown());
        assertFalse(internal.publiclyIdentified());
        assertEquals(2400L, internal.identifiedAtTick());

        CaseMetadata pub = internal.withAttribution(CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 4800L, "Rowan Vale");
        assertTrue(pub.publiclyIdentified());
        assertEquals(pub, CaseMetadata.load(pub.save()));
    }

    @Test
    void unidentifiedCaseNeverLeaksCulpritNameOrUuidInSerializedWirePayloads() {
        CrimeWorldData data = new CrimeWorldData();
        UUID caseId = UUID.randomUUID();
        UUID secretCulprit = UUID.fromString("11223344-5566-7788-99aa-bbccddeeff00");
        CrimeCommunityKey comm = new CrimeCommunityKey(OVERWORLD, 4);
        CrimeRecord record = new CrimeRecord(caseId, secretCulprit, null, THEFT, OptionalInt.of(4), comm,
                false, Set.of(), 48_000L, 20L, -15L, 30L, 1200L,
                Resolution.UNRESOLVED, 0L, List.of(), null, null, java.util.Map.of(), false);
        data.addRecord(record);

        CaseMetadata hiddenMeta = new CaseMetadata(caseId, 42, comm.asString(),
                CaseMetadata.Attribution.UNIDENTIFIED, 0L, "Rowan Vale", "Alder", "Mill",
                false, false, 0L, 0L, 0L, false, 0);
        CaseMetadata internalMeta = new CaseMetadata(caseId, 42, comm.asString(),
                CaseMetadata.Attribution.IDENTIFIED_INTERNAL, 49_000L, "Rowan Vale", "Alder", "Mill",
                false, false, 0L, 0L, 0L, false, 1);

        EnumSet<CaseAccessPolicy.ViewerRole> reporterRoles = EnumSet.of(
                CaseAccessPolicy.ViewerRole.REPORTER, CaseAccessPolicy.ViewerRole.RESIDENT);

        for (CaseMetadata meta : List.of(hiddenMeta, internalMeta)) {
            CaseAccessPolicy.SummaryRow row = CaseAccessPolicy.projectSummary(null, data, null, reporterRoles, record, meta);
            CaseAccessPolicy.DetailView detail = CaseAccessPolicy.projectDetail(null, data, null, reporterRoles, record, meta);
            assertEquals("", row.suspectDisplay());
            assertEquals("", detail.suspectDisplay());
            assertEquals(0L, detail.identifiedAt());
            assertFalse(CaseAccessPolicy.matchesProjectedSearch("rowan", row),
                    "search must not match hidden offender name");

            RegistryFriendlyByteBuf pageBuf = buffer();
            CaseRegistryPageS2CPacket.STREAM_CODEC.encode(pageBuf, new CaseRegistryPageS2CPacket(
                    CaseAccessPolicy.Tab.MY_REPORTS, CaseAccessPolicy.Filter.ALL_ACTIVE,
                    comm.asString(), "Oakbridge", 0, 1, 1, 5L, true, 0b1111, false,
                    List.of(row), List.of()));
            byte[] pageBytes = new byte[pageBuf.readableBytes()];
            pageBuf.getBytes(pageBuf.readerIndex(), pageBytes);
            String pageStr = new String(pageBytes, StandardCharsets.UTF_8);

            RegistryFriendlyByteBuf detailBuf = buffer();
            CaseDetailS2CPacket.STREAM_CODEC.encode(detailBuf, new CaseDetailS2CPacket(caseId, true, detail, 5L));
            byte[] detailBytes = new byte[detailBuf.readableBytes()];
            detailBuf.getBytes(detailBuf.readerIndex(), detailBytes);
            String detailStr = new String(detailBytes, StandardCharsets.UTF_8);

            byte[] culpritUuidBytes = ByteBuffer.allocate(16)
                    .putLong(secretCulprit.getMostSignificantBits())
                    .putLong(secretCulprit.getLeastSignificantBits())
                    .array();
            assertFalse(pageStr.contains("Rowan") || pageStr.contains("Vale")
                    || containsSubarray(pageBytes, culpritUuidBytes),
                    "Registry page buffer leaked culprit identity for " + meta.attribution());
            assertFalse(detailStr.contains("Rowan") || detailStr.contains("Vale")
                    || containsSubarray(detailBytes, culpritUuidBytes),
                    "Detail packet buffer leaked culprit identity for " + meta.attribution());
        }

        CaseMetadata published = internalMeta.withAttribution(
                CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 50_000L, "Rowan Vale");
        CaseAccessPolicy.SummaryRow pubRow = CaseAccessPolicy.projectSummary(null, data, null, reporterRoles, record, published);
        assertEquals("Rowan Vale", pubRow.suspectDisplay());
        assertTrue(CaseAccessPolicy.matchesProjectedSearch("rowan", pubRow));
    }

    @Test
    void restrictedAndMissingCaseProbesReturnUniformUnavailableEnvelope() {
        UUID restrictedId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        RegistryFriendlyByteBuf bufA = buffer();
        RegistryFriendlyByteBuf bufB = buffer();
        CaseDetailS2CPacket.STREAM_CODEC.encode(bufA, new CaseDetailS2CPacket(restrictedId, false, null, 7L));
        CaseDetailS2CPacket.STREAM_CODEC.encode(bufB, new CaseDetailS2CPacket(missingId, false, null, 7L));

        CaseDetailS2CPacket decA = CaseDetailS2CPacket.STREAM_CODEC.decode(bufA);
        CaseDetailS2CPacket decB = CaseDetailS2CPacket.STREAM_CODEC.decode(bufB);
        assertFalse(decA.available());
        assertFalse(decB.available());
        assertNull(decA.detail());
        assertNull(decB.detail());
        assertEquals(bufA.writerIndex(), bufB.writerIndex(), "unavailable response shape must be identical");
    }

    @Test
    void publicNameAnonymizationPoliciesAndReporterEvidenceAccessDef08() {
        EnumSet<CaseAccessPolicy.ViewerRole> resident = EnumSet.of(CaseAccessPolicy.ViewerRole.RESIDENT);
        EnumSet<CaseAccessPolicy.ViewerRole> admin = EnumSet.of(CaseAccessPolicy.ViewerRole.ADMIN);

        assertEquals("Steve", CaseAccessPolicy.applyAnonymization(true, "Steve", resident, PublicNameAnonymization.NONE));
        assertEquals("Villager", CaseAccessPolicy.applyAnonymization(false, "Villager", resident, PublicNameAnonymization.NONE));

        assertEquals("", CaseAccessPolicy.applyAnonymization(true, "Steve", resident, PublicNameAnonymization.PLAYERS));
        assertEquals("Villager", CaseAccessPolicy.applyAnonymization(false, "Villager", resident, PublicNameAnonymization.PLAYERS));

        assertEquals("", CaseAccessPolicy.applyAnonymization(true, "Steve", resident, PublicNameAnonymization.ALL));
        assertEquals("", CaseAccessPolicy.applyAnonymization(false, "Villager", resident, PublicNameAnonymization.ALL));
        assertEquals("Steve", CaseAccessPolicy.applyAnonymization(true, "Steve", admin, PublicNameAnonymization.ALL));

        assertFalse(EvidenceService.Access.REPORTER.viewsAll(), "REPORTER must not read other witnesses' evidence (DEF-08)");
        assertTrue(EvidenceService.Access.REPORTER.attaches());
        assertTrue(EvidenceService.Access.OFFICER.viewsAll());
        assertTrue(EvidenceService.Access.OPERATOR.viewsAll());
    }
}
