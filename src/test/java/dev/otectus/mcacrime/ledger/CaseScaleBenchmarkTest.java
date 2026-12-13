package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.state.world.CrimeDataMigrations;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseScaleBenchmarkTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation THEFT = ResourceLocation.fromNamespaceAndPath("mcacrime", "theft");

    @Test
    void migrationIndexedLookupAndSaveScaleAcross4096CasesAnd64Villages() {
        final int totalCases = 4096;
        final int villages = 64;

        CompoundTag v19 = new CompoundTag();
        v19.putInt(CrimeDataMigrations.TAG_SCHEMA, 19);
        ListTag ledger = new ListTag();
        for (int i = 0; i < totalCases; i++) {
            int villageId = (i % villages) + 1;
            CompoundTag row = new CompoundTag();
            row.putUUID("id", new UUID(i + 1L, 0xCAFE_0000L + i));
            row.putUUID("offender", new UUID((i % 256) + 1L, 0xBEEF_0000L));
            row.putString("type", THEFT.toString());
            row.putInt("villageId", villageId);
            row.put("community", new CrimeCommunityKey(OVERWORLD, villageId).save());
            row.putBoolean("witnessed", (i & 1) == 0);
            row.putLong("timeCommitted", 1000L + i);
            row.putLong("heatGenerated", 10L);
            row.putLong("karmaDelta", -5L);
            row.putLong("fineAmount", 25L);
            row.putLong("jailTicks", 600L);
            row.putString("resolution", ((i / villages) % 4 == 0) ? Resolution.UNRESOLVED.name() : Resolution.SERVED.name());
            row.putLong("resolutionRevision", 0L);
            ledger.add(row);
        }
        v19.put("ledger", ledger);

        long t0 = System.nanoTime();
        CompoundTag migrated = CrimeDataMigrations.migrate(v19);
        CrimeWorldData world = CrimeWorldData.load(migrated, RegistryAccess.EMPTY);
        long tLoad = System.nanoTime();

        CaseManagementStore store = world.store(CaseManagementStore.class);
        assertEquals(totalCases, world.allRecords().size());
        assertEquals(totalCases, store.metadataCount());
        assertEquals(65, store.nextCaseNumber("minecraft:overworld/1"));

        long tQueryStart = System.nanoTime();
        int totalActiveCounted = 0;
        for (int v = 1; v <= villages; v++) {
            List<CrimeRecord> scoped = world.activeRecordsInScope("minecraft:overworld/" + v);
            assertEquals(totalCases / (villages * 4), scoped.size());
            totalActiveCounted += scoped.size();
        }
        long tQueryEnd = System.nanoTime();
        assertEquals(totalCases / 4, totalActiveCounted);

        CompoundTag saved = world.save(new CompoundTag(), RegistryAccess.EMPTY);
        long tEnd = System.nanoTime();

        long migrateAndLoadMs = (tLoad - t0) / 1_000_000L;
        long scopedQueryMs = (tQueryEnd - tQueryStart) / 1_000_000L;
        long saveMs = (tEnd - tQueryEnd) / 1_000_000L;
        System.out.printf("CaseScaleBenchmark (4096 cases, 64 villages): migrate+load=%d ms, 64x scopedQuery=%d ms, save=%d ms%n",
                migrateAndLoadMs, scopedQueryMs, saveMs);

        assertTrue(saved.contains("caseMeta", net.minecraft.nbt.Tag.TAG_LIST));
        assertTrue(migrateAndLoadMs + scopedQueryMs + saveMs < 15_000L, "scale benchmark exceeded 15s budget");
    }
}
