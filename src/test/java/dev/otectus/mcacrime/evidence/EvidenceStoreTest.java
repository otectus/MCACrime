package dev.otectus.mcacrime.evidence;

import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.StolenGoodsRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Case attachments (0.8.0 review I1): bounds, duplicates, retention and persistence. */
class EvidenceStoreTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static EvidenceAttachment attachment(UUID caseId, EvidenceAttachment.Kind kind, String reference,
                                                 boolean admissible, long at) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("zeta", "last written first");
        facts.put("alpha", "second");
        return new EvidenceAttachment(UUID.randomUUID(), caseId, kind, "native", reference, null, at, OVERWORLD,
                new BlockPos(1, 2, 3), admissible, null, facts);
    }

    @Test
    void theSameMaterialIsOnACaseOnce() {
        EvidenceStore store = new EvidenceStore(() -> true, () -> { });
        UUID caseId = UUID.randomUUID();
        assertEquals(EvidenceStore.Added.ADDED,
                store.add(attachment(caseId, EvidenceAttachment.Kind.WITNESS_ACCOUNT, "obs-1", true, 0L), 8, 100));
        assertEquals(EvidenceStore.Added.DUPLICATE,
                store.add(attachment(caseId, EvidenceAttachment.Kind.WITNESS_ACCOUNT, "obs-1", true, 5L), 8, 100),
                "a second report of one observation is not a second witness");
        assertEquals(EvidenceStore.Added.ADDED,
                store.add(attachment(UUID.randomUUID(), EvidenceAttachment.Kind.WITNESS_ACCOUNT, "obs-1", true, 5L), 8,
                        100), "the same material may support a different case");
        assertTrue(store.anywhere(EvidenceAttachment.Kind.WITNESS_ACCOUNT.id() + ":native:obs-1"));
    }

    @Test
    void aFullCaseOrStoreRefusesRatherThanEvicts() {
        EvidenceStore store = new EvidenceStore(() -> true, () -> { });
        UUID caseId = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            assertTrue(store.add(attachment(caseId, EvidenceAttachment.Kind.NOTE, "n" + i, false, i), 2, 3).ok());
        }
        assertEquals(EvidenceStore.Added.CASE_FULL,
                store.add(attachment(caseId, EvidenceAttachment.Kind.NOTE, "n9", false, 9L), 2, 3));
        assertTrue(store.add(attachment(UUID.randomUUID(), EvidenceAttachment.Kind.NOTE, "x", false, 1L), 2, 3).ok());
        assertEquals(EvidenceStore.Added.STORE_FULL,
                store.add(attachment(UUID.randomUUID(), EvidenceAttachment.Kind.NOTE, "y", false, 1L), 2, 3));
        assertEquals(3, store.size(), "nothing already attached was evicted to make room");
    }

    @Test
    void aReadOnlyWorldAttachesNothing() {
        AtomicInteger dirty = new AtomicInteger();
        EvidenceStore store = new EvidenceStore(() -> false, dirty::incrementAndGet);
        assertEquals(EvidenceStore.Added.READ_ONLY,
                store.add(attachment(UUID.randomUUID(), EvidenceAttachment.Kind.NOTE, "n", false, 0L), 8, 100));
        assertEquals(0, store.size());
        assertEquals(0, dirty.get());
    }

    @Test
    void pruningRemovesOnlyWhatThePolicyNames() {
        AtomicBoolean writable = new AtomicBoolean(true);
        EvidenceStore store = new EvidenceStore(writable::get, () -> { });
        UUID settled = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        store.add(attachment(settled, EvidenceAttachment.Kind.NOTE, "a", false, 0L), 8, 100);
        store.add(attachment(open, EvidenceAttachment.Kind.NOTE, "b", false, 0L), 8, 100);
        writable.set(false);
        assertEquals(0, store.prune(a -> a.caseId().equals(settled)), "a read-only world prunes nothing");
        writable.set(true);
        assertEquals(1, store.prune(a -> a.caseId().equals(settled)));
        assertTrue(store.forCase(settled).isEmpty());
        assertEquals(1, store.forCase(open).size());
        assertEquals(1, store.cases());
    }

    @Test
    void attachmentsRoundTripInOrderAndMalformedOnesAreQuarantined() {
        EvidenceStore store = new EvidenceStore(() -> true, () -> { });
        UUID caseId = UUID.randomUUID();
        EvidenceAttachment first = attachment(caseId, EvidenceAttachment.Kind.SCENE, "s1", true, 10L);
        EvidenceAttachment second = attachment(caseId, EvidenceAttachment.Kind.PHOTOGRAPH, "frame:x/y", false, 20L);
        store.add(first, 8, 100);
        store.add(second, 8, 100);
        CompoundTag root = new CompoundTag();
        store.save(root);
        root.getList("evidenceAttachments", 10).add(new CompoundTag()); // not an attachment at all
        CompoundTag unknownKind = first.save();
        unknownKind.putUUID("id", UUID.randomUUID());
        unknownKind.putString("kind", "fingerprint_dust");
        root.getList("evidenceAttachments", 10).add(unknownKind);

        List<String> quarantined = new ArrayList<>();
        EvidenceStore loaded = new EvidenceStore(() -> true, () -> { });
        loaded.load(root, (what, tag) -> quarantined.add(what));
        assertEquals(List.of(first, second), loaded.forCase(caseId));
        assertEquals(List.of("zeta", "alpha"), List.copyOf(loaded.forCase(caseId).get(0).facts().keySet()),
                "facts keep the order they were written in");
        assertEquals(2, quarantined.size());
    }

    @Test
    void factsAndReferencesAreBounded() {
        Map<String, String> facts = new LinkedHashMap<>();
        for (int i = 0; i < 20; i++) {
            facts.put("k" + i, "v".repeat(500) + "\u0007");
        }
        EvidenceAttachment attachment = new EvidenceAttachment(UUID.randomUUID(), UUID.randomUUID(),
                EvidenceAttachment.Kind.NOTE, "native", "r".repeat(400), null, 0L, OVERWORLD, BlockPos.ZERO, false,
                null, facts);
        assertEquals(EvidenceAttachment.MAX_FACTS, attachment.facts().size());
        attachment.facts().values().forEach(value -> {
            assertTrue(value.length() <= EvidenceAttachment.MAX_FACT_VALUE);
            assertFalse(value.contains("\u0007"), "control characters never reach a chat line");
        });
        assertEquals(EvidenceAttachment.MAX_REFERENCE, attachment.reference().length());
    }

    // --- the native links ---------------------------------------------------------------------------------------

    @Test
    void aPhotographIsKnownByItsFrameNotItsCopy() {
        UUID photographer = UUID.randomUUID();
        CompoundTag original = new CompoundTag();
        original.putString("Id", "steve_1700000000");
        original.putUUID("PhotographerId", photographer);
        CompoundTag copy = original.copy();
        copy.putInt("generation", 2);
        assertNotNull(EvidenceService.frameReference(original));
        assertEquals(EvidenceService.frameReference(original), EvidenceService.frameReference(copy),
                "a copied print is the same photograph");
        CompoundTag anonymous = new CompoundTag();
        anonymous.putString("Id", "x");
        assertNull(EvidenceService.frameReference(anonymous), "no photographer stamped, no capture reference");
    }

    @Test
    void recoveredGoodsLinkToTheirOwnTheftCase() {
        CrimeWorldData data = new CrimeWorldData();
        UUID thief = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        ResourceLocation theft = ResourceLocation.fromNamespaceAndPath("mcacrime", "theft");
        CrimeRecord early = new CrimeRecord(UUID.randomUUID(), thief, owner, theft, OptionalInt.empty(), true, 1_000L,
                0, 0, 0, 0, Resolution.UNRESOLVED);
        CrimeRecord match = new CrimeRecord(UUID.randomUUID(), thief, owner, theft, OptionalInt.empty(), true, 5_010L,
                0, 0, 0, 0, Resolution.UNRESOLVED);
        CrimeRecord otherVictim = new CrimeRecord(UUID.randomUUID(), thief, UUID.randomUUID(), theft,
                OptionalInt.empty(), true, 5_000L, 0, 0, 0, 0, Resolution.UNRESOLVED);
        data.addRecord(early);
        data.addRecord(match);
        data.addRecord(otherVictim);
        StolenGoodsRecord goods = new StolenGoodsRecord(UUID.randomUUID(), thief, owner, null, 5L, 5_000L);
        assertSame(match, EvidenceService.theftCaseFor(data, goods));
        StolenGoodsRecord unrelated = new StolenGoodsRecord(UUID.randomUUID(), thief, owner, null, 5L, 50_000L);
        assertNull(EvidenceService.theftCaseFor(data, unrelated), "goods taken long after any case belong to none");
    }

    @Test
    void anIncidentPositionIsReadBackOrNotAtAll() {
        CrimeRecord base = new CrimeRecord(UUID.randomUUID(), UUID.randomUUID(), null,
                ResourceLocation.fromNamespaceAndPath("mcacrime", "theft"), OptionalInt.empty(), false, 0L, 0, 0, 0, 0,
                Resolution.UNRESOLVED);
        assertNull(EvidenceService.incidentPosition(base));
        CrimeRecord placed = base.withContext(CrimeContext.INCIDENT_POSITION, "4,-60,12");
        assertEquals(new BlockPos(4, -60, 12), EvidenceService.incidentPosition(placed));
        CrimeRecord garbled = base.withContext(CrimeContext.INCIDENT_POSITION, "4;x");
        assertNull(EvidenceService.incidentPosition(garbled));
    }
}
