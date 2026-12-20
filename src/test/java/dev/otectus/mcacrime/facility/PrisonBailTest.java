package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.economy.account.TransactionReceipt;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static dev.otectus.mcacrime.facility.PrisonBail.Stage.*;
import static org.junit.jupiter.api.Assertions.*;

class PrisonBailTest {
    private final PrisonBail request = new PrisonBail(UUID.randomUUID(), UUID.randomUUID(), "Pat", UUID.randomUUID(),
            List.of(UUID.randomUUID()), 0, 1200, 16, null, "minecraft:emerald", REQUESTED, 100, 200);
    private final PrisonBail offer = request.to(OFFERED, 250);
    private final PrisonBail paid = offer.paid(UUID.randomUUID(), offer.currency(), 500, 10, 1100, offer.cases());

    @Test void stateSurvivesReloadAndRefusesReplays() {
        var store = new PrisonRecords(() -> true, () -> {});
        assertFalse(store.changeBail(null, paid));
        assertTrue(store.changeBail(null, request));
        assertFalse(store.changeBail(request, paid));
        assertTrue(store.changeBail(request, offer));
        assertTrue(store.changeBail(offer, paid));
        assertFalse(store.changeBail(offer, paid));
        var tag = new CompoundTag();
        store.save(tag);
        var invalid = new PrisonRecords(() -> true, () -> {});
        var quarantined = new java.util.ArrayList<CompoundTag>();
        invalid.load(tag, (key, value) -> quarantined.add(value), bail -> false);
        assertNull(invalid.released(request.prisoner()));
        assertEquals(List.of(paid.save()), quarantined);
        var copy = new PrisonRecords(() -> true, () -> {});
        copy.load(tag, (key, value) -> fail(key));
        assertEquals(paid, copy.released(request.prisoner()));
        var due = paid.to(REFUND_DUE, 400);
        assertTrue(copy.changeBail(paid, due));
        assertNull(copy.released(request.prisoner()));
        var done = due.to(REFUNDED, 400);
        assertTrue(copy.changeBail(due, done));
        assertFalse(copy.changeBail(done, due));
        assertFalse(copy.changeBail(done, request));
    }

    @Test void rejectIncompleteDeposits() {
        for (var field : List.of("payer", "deposit", "currency", "cases", "remaining", "due")) {
            var tag = paid.save();
            tag.remove(field);
            assertNull(PrisonBail.load(tag), field);
        }
        var tag = paid.save();
        tag.putLong("deposit", -1);
        assertNull(PrisonBail.load(tag));
        assertEquals(4096, PrisonBailService.deposit(Long.MAX_VALUE, 2, 4, 16, 4096));
    }

    @Test void requireOriginalPayment() {
        var id = PrisonBailService.depositId(paid);
        assertTrue(PrisonBailService.funded(paid, receipt(id, paid.payer(), 16)));
        assertFalse(PrisonBailService.funded(paid, receipt(UUID.randomUUID(), paid.payer(), 16)));
        assertFalse(PrisonBailService.funded(paid, receipt(id, UUID.randomUUID(), 16)));
        assertFalse(PrisonBailService.funded(paid, receipt(id, paid.payer(), 15)));
    }

    @Test void offlineRefundSurvivesReloadAndLapsedReviewsAllowReRequest() {
        var store = new PrisonRecords(() -> true, () -> {});
        assertTrue(store.changeBail(null, request));
        var lapsed = request.to(LAPSED, 200);
        assertTrue(store.changeBail(request, lapsed));
        assertFalse(store.changeBail(lapsed, offer));
        var reRequested = new PrisonBail(request.sentence(), request.prisoner(), request.name(), request.jail(),
                request.cases(), 0, request.remaining(), request.deposit(), null, request.currency(),
                REQUESTED, 250, 350);
        assertTrue(store.changeBail(lapsed, reRequested));
        var offered = reRequested.to(OFFERED, 400);
        assertTrue(store.changeBail(reRequested, offered));
        var released = offered.paid(UUID.randomUUID(), offered.currency(), 800, 10, 1100, offered.cases());
        assertTrue(store.changeBail(offered, released));
        // Offline hearing extension must never move due backwards.
        assertFalse(store.changeBail(released, released.to(RELEASED, 799)));
        var extended = released.to(RELEASED, 1600);
        assertTrue(store.changeBail(released, extended));
        var refundDue = extended.to(REFUND_DUE, 1700);
        assertTrue(store.changeBail(extended, refundDue));
        // Persist across server restart while payer is offline.
        var saved = new CompoundTag();
        store.save(saved);
        var restored = new PrisonRecords(() -> true, () -> {});
        var depositReceipt = receipt(PrisonBailService.depositId(refundDue), refundDue.payer(), refundDue.deposit());
        restored.load(saved, (key, value) -> fail(key), bail -> PrisonBailService.funded(bail, depositReceipt));
        assertEquals(refundDue, restored.bail(refundDue.sentence()));
        assertNull(restored.released(refundDue.prisoner()));
        // Repeated delivery attempt via EconomicTransactionService pays payer exactly once.
        var world = new dev.otectus.mcacrime.state.world.CrimeWorldData();
        var credits = new java.util.concurrent.atomic.AtomicInteger();
        var refundId = UUID.nameUUIDFromBytes(("mcacrime:bail_refund/" + refundDue.sentence() + "/" + refundDue.created())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        dev.otectus.mcacrime.economy.account.PurseAccess purse = new dev.otectus.mcacrime.economy.account.PurseAccess() {
            public long available() { return refundDue.deposit(); }
            public long debit(long amount, TransactionReason reason) { return amount; }
            public boolean credit(long amount, TransactionReason reason) {
                credits.incrementAndGet();
                return true;
            }
        };
        assertTrue(dev.otectus.mcacrime.economy.account.EconomicTransactionService.transfer(world, refundId,
                TransactionReason.BAIL, refundDue.currency(), purse, refundDue.deposit(), false,
                null, refundDue.payer(), refundDue.due()).delivered());
        assertTrue(dev.otectus.mcacrime.economy.account.EconomicTransactionService.transfer(world, refundId,
                TransactionReason.BAIL, refundDue.currency(), purse, refundDue.deposit(), false,
                null, refundDue.payer(), refundDue.due()).delivered());
        assertEquals(1, credits.get());
        var refunded = refundDue.to(REFUNDED, refundDue.due());
        assertTrue(restored.changeBail(refundDue, refunded));
        assertFalse(restored.changeBail(refundDue, refunded));
    }

    private TransactionReceipt receipt(UUID id, UUID payer, long amount) {
        return new TransactionReceipt(id, TransactionReceipt.State.DELIVERED, paid.currency(), amount,
                TransactionReason.BAIL, payer, null, 0, 100);
    }
}
