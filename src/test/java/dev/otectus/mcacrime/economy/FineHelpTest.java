package dev.otectus.mcacrime.economy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FineHelpTest {
    private final UUID owner = UUID.randomUUID(), id = UUID.randomUUID();

    private SettlementQuote quote(UUID debtor, long revision, long price, long heat, long expiry) {
        return new SettlementQuote(debtor, List.of(new SettlementQuote.CaseRef(id, revision)), price, heat,
                10L, expiry, Optional.empty());
    }

    @Test void consentCoversOnlyTheDisplayedOffer() {
        var original = quote(owner, 2, 5, 10, 600);
        var current = quote(owner, 2, 5, 10, 720);
        assertTrue(FineHelp.matches(original, current, 120));
        assertFalse(FineHelp.matches(original, current, 601));
        assertFalse(FineHelp.matches(original, null, 120));
        assertFalse(FineHelp.matches(original, quote(owner, 3, 5, 10, 720), 120));
        assertFalse(FineHelp.matches(original, quote(owner, 2, 6, 10, 720), 120));
        assertFalse(FineHelp.matches(original, quote(owner, 2, 5, 11, 720), 120));
        assertFalse(FineHelp.matches(original, quote(UUID.randomUUID(), 2, 5, 10, 720), 120));
    }
}
