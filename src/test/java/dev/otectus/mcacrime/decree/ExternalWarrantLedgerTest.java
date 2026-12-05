package dev.otectus.mcacrime.decree;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** The fiscal-enforcement receipt outbox and operation index (FiscalEnforcementApi contract 1). */
class ExternalWarrantLedgerTest {
    static final UUID W = UUID.randomUUID(), OP = UUID.randomUUID(), SUBJECT = UUID.randomUUID();

    @Test
    void receiptsAreOrderedPerConsumerAndAcknowledgedOnce() {
        AtomicInteger dirty = new AtomicInteger();
        ExternalWarrantLedger ledger = new ExternalWarrantLedger(dirty::incrementAndGet);
        var a = ledger.append("mcakingdoms", "ISSUED", W, OP, null, SUBJECT, "minecraft:overworld/3", 10, "");
        ledger.append("other", "ISSUED", W, OP, null, SUBJECT, "minecraft:overworld/3", 11, "");
        var c = ledger.append("mcakingdoms", "CUSTODY_STARTED", W, OP, null, SUBJECT, "minecraft:overworld/3", 12, "sentence=x;seizure=true");
        assertEquals(1, a.sequence());
        assertEquals(3, c.sequence());
        var read = ledger.read("mcakingdoms", 0, 10);
        assertEquals(2, read.size());
        assertEquals("CUSTODY_STARTED", read.get(1).kind());
        assertTrue(ledger.acknowledge("mcakingdoms", 1));
        assertEquals(1, ledger.read("mcakingdoms", 0, 10).size(), "an acknowledged receipt is never delivered again");
        assertTrue(ledger.acknowledge("mcakingdoms", 1), "repeating an acknowledgement is a successful no-op");
        assertFalse(ledger.acknowledge("mcakingdoms", 99), "a sequence never issued is refused");
        assertEquals(1, ledger.read("other", 0, 10).size(), "consumers are independent");
        assertTrue(dirty.get() > 0);
    }

    @Test
    void operationsAndPendingReleasesSurviveSaveAndLoad() {
        ExternalWarrantLedger ledger = new ExternalWarrantLedger(null);
        ledger.append("mcakingdoms", "ISSUED", W, OP, UUID.randomUUID(), SUBJECT, "minecraft:overworld/3", 10, "");
        ledger.recordOperation(OP, "APPLIED;" + UUID.randomUUID());
        UUID sentence = UUID.randomUUID();
        ledger.addPendingRelease(sentence);
        ledger.acknowledge("mcakingdoms", 1);
        CompoundTag saved = ledger.save();
        ExternalWarrantLedger copy = new ExternalWarrantLedger(null);
        copy.load(saved);
        assertTrue(copy.operation(OP).orElseThrow().startsWith("APPLIED"));
        assertTrue(copy.pendingReleases().contains(sentence));
        assertEquals(1, copy.acknowledgedThrough("mcakingdoms"));
        assertEquals(2, copy.append("mcakingdoms", "SERVED", W, OP, null, SUBJECT, "", 20, "").sequence(), "sequences continue after a load");
        assertTrue(copy.takePendingRelease(sentence));
        assertFalse(copy.takePendingRelease(sentence));
    }

    @Test
    void overflowDropsAcknowledgedFirstThenReportsAGap() {
        ExternalWarrantLedger ledger = new ExternalWarrantLedger(null);
        for (int i = 0; i < ExternalWarrantLedger.MAX_RECEIPTS; i++) ledger.append("k", "ISSUED", W, OP, null, SUBJECT, "", i, "");
        ledger.acknowledge("k", 10);
        ledger.append("k", "ISSUED", W, OP, null, SUBJECT, "", 0, "");
        assertEquals(0, ledger.gap("k"), "acknowledged receipts made room");
        for (int i = 0; i < 20; i++) ledger.append("k", "ISSUED", W, OP, null, SUBJECT, "", 0, "");
        assertTrue(ledger.gap("k") > 10, "unacknowledged loss is reported");
    }

    @Test
    void replayedOperationsAreDuplicates() {
        UUID decree = UUID.randomUUID();
        var outcome = ExternalWarrants.replay(ExternalWarrants.result(dev.otectus.mcacrime.api.result.CrimeMutationStatus.APPLIED, java.util.List.of(decree)));
        assertEquals(dev.otectus.mcacrime.api.result.CrimeMutationStatus.DUPLICATE, outcome.status());
        assertEquals(java.util.List.of(decree), outcome.decrees());
        assertTrue(outcome.status().successful());
    }
}
