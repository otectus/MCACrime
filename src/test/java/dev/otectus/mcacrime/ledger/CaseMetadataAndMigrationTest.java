package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import dev.otectus.mcacrime.evidence.EvidenceAttachment;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.memory.CrimeObservation;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.memory.ObserverRole;
import dev.otectus.mcacrime.memory.ReportState;
import dev.otectus.mcacrime.state.world.CrimeDataMigrations;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseMetadataAndMigrationTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation THEFT = ResourceLocation.fromNamespaceAndPath("mcacrime", "theft");

    private static CompoundTag schema19Row(UUID id, UUID offender, int villageId, boolean witnessed,
                                           boolean masked, Resolution res, long at) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("offender", offender);
        tag.putString("type", THEFT.toString());
        tag.putInt("villageId", villageId);
        tag.put("community", new CrimeCommunityKey(OVERWORLD, villageId).save());
        tag.putBoolean("witnessed", witnessed);
        tag.putLong("timeCommitted", at);
        tag.putLong("heatGenerated", 20L);
        tag.putLong("karmaDelta", -15L);
        tag.putLong("fineAmount", 50L);
        tag.putLong("jailTicks", 1200L);
        tag.putString("resolution", res.name());
        tag.putLong("resolutionRevision", 0L);
        if (masked) {
            CompoundTag ctx = new CompoundTag();
            ctx.putString(CrimeContext.MASKED, "true");
            tag.put("context", ctx);
        }
        return tag;
    }

    @Test
    void schema19MigratesTo20IdempotentlyAndAssignsTruthfulAttribution() {
        UUID pubId = UUID.randomUUID();
        UUID leadId = UUID.randomUUID();
        UUID maskedId = UUID.randomUUID();
        UUID unwitnessedWild = UUID.randomUUID();
        UUID offender = UUID.randomUUID();

        CompoundTag v19 = new CompoundTag();
        v19.putInt(CrimeDataMigrations.TAG_SCHEMA, 19);
        ListTag ledger = new ListTag();
        ledger.add(schema19Row(pubId, offender, 1, true, false, Resolution.UNRESOLVED, 100L));
        ledger.add(schema19Row(leadId, offender, 1, true, false, Resolution.UNRESOLVED, 150L));
        ledger.add(schema19Row(maskedId, offender, 1, true, true, Resolution.UNRESOLVED, 200L));
        CompoundTag wildRow = schema19Row(unwitnessedWild, offender, 1, false, false, Resolution.UNRESOLVED, 300L);
        wildRow.remove("community");
        wildRow.remove("villageId");
        ledger.add(wildRow);
        v19.put("ledger", ledger);

        ListTag reports = new ListTag();
        CompoundTag strongRep = new CompoundTag();
        strongRep.putUUID("incident", pubId);
        strongRep.putUUID("suspect", offender);
        strongRep.putFloat("confidence", 0.85F);
        reports.add(strongRep);
        CompoundTag weakRep = new CompoundTag();
        weakRep.putUUID("incident", leadId);
        weakRep.putUUID("suspect", UUID.randomUUID());
        weakRep.putFloat("confidence", 0.3F);
        reports.add(weakRep);
        v19.put("reports", reports);

        CompoundTag migrated = CrimeDataMigrations.migrate(v19);
        assertEquals(CrimeDataMigrations.CURRENT_SCHEMA, CrimeDataMigrations.schemaOf(migrated));
        assertTrue(migrated.contains("caseMeta", Tag.TAG_LIST));
        assertTrue(migrated.contains("caseNumbers", Tag.TAG_COMPOUND));
        assertEquals(migrated, CrimeDataMigrations.migrate(migrated), "v19to20 migration must be strictly idempotent");

        CrimeWorldData data = CrimeWorldData.load(migrated, RegistryAccess.EMPTY);
        CaseManagementStore store = data.store(CaseManagementStore.class);
        CaseMetadata pubMeta = store.metadata(pubId);
        CaseMetadata leadMeta = store.metadata(leadId);
        CaseMetadata maskedMeta = store.metadata(maskedId);
        CaseMetadata wildMeta = store.metadata(unwitnessedWild);
        assertNotNull(pubMeta);
        assertNotNull(leadMeta);
        assertNotNull(maskedMeta);
        assertNotNull(wildMeta);

        assertEquals(CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, pubMeta.attribution());
        assertEquals(1, pubMeta.caseNumber());
        assertEquals(CaseMetadata.Attribution.LEAD_ONLY, leadMeta.attribution());
        assertEquals(2, leadMeta.caseNumber());
        assertEquals(CaseMetadata.Attribution.UNIDENTIFIED, maskedMeta.attribution());
        assertEquals(3, maskedMeta.caseNumber());
        assertEquals(CaseMetadata.WILDERNESS_SCOPE, wildMeta.scopeKey());
        assertEquals(1, wildMeta.caseNumber());
    }

    @Test
    void futureSchemaLoadsFrozenWithoutMutatingUnknownTags() {
        CompoundTag future = new CompoundTag();
        future.putInt(CrimeDataMigrations.TAG_SCHEMA, CrimeDataMigrations.CURRENT_SCHEMA + 1);
        future.putString("futureMarker", "keep_me");
        CrimeWorldData data = CrimeWorldData.load(future, RegistryAccess.EMPTY);
        assertTrue(data.isReadOnlyFutureData());
        CompoundTag saved = data.save(new CompoundTag(), RegistryAccess.EMPTY);
        assertEquals("keep_me", saved.getString("futureMarker"));
    }

    @Test
    void evidencePruningPreservesEscapedAndActiveCasesButPrunesOldTerminalCasesDef07() {
        CrimeWorldData data = new CrimeWorldData();
        UUID openId = UUID.randomUUID();
        UUID escapedId = UUID.randomUUID();
        UUID dismissedId = UUID.randomUUID();
        UUID offender = UUID.randomUUID();
        CrimeCommunityKey comm = new CrimeCommunityKey(OVERWORLD, 1);

        data.addRecord(new CrimeRecord(openId, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 100L, 10L, -10L, 0L, 0L, Resolution.UNRESOLVED, 0L, List.of(), null, null, Map.of(), false));
        data.addRecord(new CrimeRecord(escapedId, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 100L, 10L, -10L, 0L, 0L, Resolution.ESCAPED, 0L, List.of(), null, null, Map.of(), false));
        data.addRecord(new CrimeRecord(dismissedId, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 100L, 10L, -10L, 0L, 0L, Resolution.DISMISSED, 0L, List.of(), null, null, Map.of(), false));

        EvidenceStore ev = data.store(EvidenceStore.class);
        UUID collector = UUID.randomUUID();
        ev.add(new EvidenceAttachment(UUID.randomUUID(), openId, EvidenceAttachment.Kind.NOTE, "native", "note-open",
                collector, 100L, OVERWORLD, BlockPos.ZERO, false, null, Map.of()), 16, 1024);
        ev.add(new EvidenceAttachment(UUID.randomUUID(), escapedId, EvidenceAttachment.Kind.NOTE, "native", "note-esc",
                collector, 100L, OVERWORLD, BlockPos.ZERO, false, null, Map.of()), 16, 1024);
        ev.add(new EvidenceAttachment(UUID.randomUUID(), dismissedId, EvidenceAttachment.Kind.NOTE, "native", "note-dis",
                collector, 100L, OVERWORLD, BlockPos.ZERO, false, null, Map.of()), 16, 1024);

        long later = 100L + 61L * 24_000L;
        int pruned = EvidenceService.pruneData(data, later, 60L * 24_000L);
        assertEquals(1, pruned, "only old terminal dismissed case attachment should be pruned");
        assertEquals(1, ev.forCase(openId).size());
        assertEquals(1, ev.forCase(escapedId).size(), "ESCAPED cases must retain evidence (DEF-07)");
        assertTrue(ev.forCase(dismissedId).isEmpty());
    }

    @Test
    void observationsExpireAt24hWhileActionableCaseReportsSurviveUpTo30DaysDef09() {
        CrimeWorldData data = new CrimeWorldData();
        UUID caseId = UUID.randomUUID();
        UUID obsId = UUID.randomUUID();
        UUID repId = UUID.randomUUID();
        UUID offender = UUID.randomUUID();
        UUID observer = UUID.randomUUID();
        CrimeCommunityKey comm = new CrimeCommunityKey(OVERWORLD, 3);

        data.addRecord(new CrimeRecord(caseId, offender, null, THEFT, OptionalInt.of(3), comm,
                true, Set.of(), 1000L, 15L, -10L, 0L, 0L, Resolution.UNRESOLVED, 0L, List.of(), null, null, Map.of(), false));
        data.addObservation(new CrimeObservation(obsId, caseId, observer, ObserverRole.EYEWITNESS,
                offender, null, THEFT, OVERWORLD, BlockPos.ZERO, 1000L, 0.9F,
                true, true, false, ReportState.PENDING, 1000L + 24_000L));
        data.addReport(new CrimeReport(repId, caseId, obsId, observer, offender, THEFT, comm,
                1100L, 1100L + 24_000L, 0.9F, false));

        // After 3 days: pending observation is marked EXPIRED, while report for actionable case MUST be retained up to 30 days.
        long day3 = 1000L + 3L * 24_000L;
        data.pruneObservations(day3, 30L * 24_000L);
        assertEquals(ReportState.EXPIRED, data.observation(obsId).orElseThrow().reportState(),
                "expired observation should be marked EXPIRED");
        assertEquals(1, data.reportsForIncident(caseId).size(), "actionable report must survive past 24h (DEF-09)");

        long day31 = 1100L + 31L * 24_000L;
        data.pruneObservations(day31, 30L * 24_000L);
        assertTrue(data.reportsForIncident(caseId).isEmpty());
    }

    @Test
    void terminalFirstEvictionPreservesActiveCasesAndConfigReloadInvalidatesSettingsDef10() throws IOException {
        CrimeWorldData data = new CrimeWorldData();
        UUID offender = UUID.randomUUID();
        CrimeCommunityKey comm = new CrimeCommunityKey(OVERWORLD, 1);

        UUID oldestClosed = UUID.randomUUID();
        data.addRecord(new CrimeRecord(oldestClosed, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 10L, 10L, -10L, 0L, 0L, Resolution.SERVED, 0L, List.of(), null, null, Map.of(), false));
        UUID activeEarly = UUID.randomUUID();
        UUID sentenceId = UUID.randomUUID();
        data.addRecord(new CrimeRecord(activeEarly, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 20L, 10L, -10L, 0L, 0L, Resolution.UNRESOLVED, 0L, List.of(), null, sentenceId, Map.of(), false));

        for (int i = 0; i < 4096; i++) {
            Resolution res = i % 2 == 0 ? Resolution.SERVED : Resolution.FINED;
            data.addRecord(new CrimeRecord(UUID.randomUUID(), offender, null, THEFT, OptionalInt.of(1), comm,
                    true, Set.of(), 100L + i, 5L, -5L, 0L, 0L, res, 0L, List.of(), null, null, Map.of(), false));
        }

        assertFalse(data.recordById(oldestClosed).isPresent(), "oldest terminal record should evict first");
        assertTrue(data.recordById(activeEarly).isPresent(), "active case must be preserved during terminal-first eviction");
        assertEquals(1, data.recordsForSentence(sentenceId).size());
        assertEquals(1, data.activeRecordsInScope(comm.asString()).size());

        // DEF-10: NeoForge onConfigReload invalidates CrimeWorldSettings cache
        String projectRoot = System.getProperty("mcacrime.projectRoot", ".");
        Path mcaCrimePath = Path.of(projectRoot, "src", "main", "java", "dev", "otectus", "mcacrime", "McaCrime.java");
        String mcaCrimeSrc = Files.readString(mcaCrimePath);
        assertTrue(mcaCrimeSrc.contains("CrimeWorldSettings.invalidate()"),
                "NeoForge onConfigReload must invalidate CrimeWorldSettings cache (DEF-10)");
        CrimeWorldSettings.invalidate();
    }
}
