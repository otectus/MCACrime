package dev.otectus.mcacrime.news;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrimeNewsV2Test {

    @Test
    void continuousSixStageCaseLettersRespectAttributionAndCustodyWording() {
        UUID caseId = UUID.randomUUID();
        UUID suspect = UUID.randomUUID();
        String comm = "minecraft:overworld/1";

        // 1. Reported with unknown suspect (suspect = null)
        CrimeNewsData.Fact reported = new CrimeNewsData.Fact(caseId, null, null, comm, "reported",
                24000L, 1L, 42, "mcacrime:theft", "", "Mill", 24000L, 0L, "", false);
        // 2. Suspect publicly identified
        CrimeNewsData.Fact identified = new CrimeNewsData.Fact(caseId, suspect, null, comm, "identified",
                48000L, 2L, 42, "mcacrime:theft", "", "Mill", 24000L, 0L, "", false);
        // 3. Apprehended in field before jail arrival
        CrimeNewsData.Fact apprehended = new CrimeNewsData.Fact(caseId, suspect, null, comm, "apprehended",
                50000L, 3L, 42, "mcacrime:theft", "", "Mill", 24000L, 0L, "", false);
        // 4. Confirmed imprisonment at named facility
        CrimeNewsData.Fact imprisoned = new CrimeNewsData.Fact(caseId, suspect, null, comm, "imprisoned",
                52000L, 4L, 42, "mcacrime:theft", "Oakbridge Gaol", "Mill", 24000L, 1200L, "", false);
        // 5. Escape from facility
        CrimeNewsData.Fact escaped = new CrimeNewsData.Fact(caseId, suspect, null, comm, "escaped",
                53000L, 5L, 42, "mcacrime:theft", "Oakbridge Gaol", "Mill", 24000L, 0L, "", true);
        // 6. Dismissal / Release
        CrimeNewsData.Fact dismissed = new CrimeNewsData.Fact(caseId, suspect, null, comm, "dismissed",
                72000L, 6L, 42, "mcacrime:theft", "", "Mill", 24000L, 0L, "", false);

        CompoundTag rLetter = CrimeNewsService.compose(null, List.of(reported), 24000L);
        CompoundTag idLetter = CrimeNewsService.compose(null, List.of(identified), 48000L);
        CompoundTag appLetter = CrimeNewsService.compose(null, List.of(apprehended), 50000L);
        CompoundTag impLetter = CrimeNewsService.compose(null, List.of(imprisoned), 52000L);
        CompoundTag escLetter = CrimeNewsService.compose(null, List.of(escaped), 53000L);
        CompoundTag disLetter = CrimeNewsService.compose(null, List.of(dismissed), 72000L);

        for (CompoundTag tag : List.of(rLetter, idLetter, appLetter, impLetter, escLetter, disLetter)) {
            assertTrue(CrimeNewsData.validLetter(tag), "every v2 letter must pass validLetter bounds");
        }
        String rPage = rLetter.getList("pages", Tag.TAG_STRING).getString(0);
        assertTrue(rPage.contains("news.mcacrime.v2.reported.unnamed"));
        assertFalse(rPage.contains(suspect.toString().substring(0, 8)), "unknown suspect stage must not leak suspect");

        assertTrue(idLetter.getList("pages", Tag.TAG_STRING).getString(0).contains("news.mcacrime.v2.identified.named"));
        String appPage = appLetter.getList("pages", Tag.TAG_STRING).getString(0);
        String impPage = impLetter.getList("pages", Tag.TAG_STRING).getString(0);
        assertTrue(appPage.contains("news.mcacrime.v2.apprehended.named"));
        assertTrue(impPage.contains("news.mcacrime.v2.imprisoned.named"));
        assertTrue(impPage.contains("Oakbridge Gaol"));
        assertNotEquals(appPage, impPage, "field apprehension must read differently from confirmed imprisonment");

        String escPage = escLetter.getList("pages", Tag.TAG_STRING).getString(0);
        assertTrue(escPage.contains("news.mcacrime.v2.escaped.facility") || escPage.contains("news.mcacrime.v2.escaped.custody"));
        assertTrue(disLetter.getList("pages", Tag.TAG_STRING).getString(0).contains("news.mcacrime.v2.dismissed.named"));
    }

    @Test
    void escapeSupersedesQueuedCustodyWithoutMutatingDeliveredLettersAndDef02PreservesCommunity() {
        CrimeNewsData news = new CrimeNewsData();
        UUID player = UUID.randomUUID();
        UUID suspect = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        String comm = "minecraft:overworld/4";

        // DEF-02: personal notice keeps community across save/load
        news.publishDetailed(caseId, suspect, player, comm, "reported", 100L,
                4, "mcacrime:theft", "", "Mill", 100L, 0L, "", false);
        CrimeNewsData reloaded = CrimeNewsData.load(news.save());
        assertEquals(comm, reloaded.facts.values().iterator().next().community(),
                "personal notices must retain community context (DEF-02)");

        // DEF-04: queued custody envelope overtaken by escape is superseded while delivered letter stays immutable
        CompoundTag queuedCustody = CrimeNewsService.compose(null, List.of(
                new CrimeNewsData.Fact(caseId, suspect, null, comm, "imprisoned",
                        200L, 2L, 4, "mcacrime:theft", "Oakbridge Gaol", "", 100L, 1200L, "", false)), 200L);
        CompoundTag deliveredSnapshot = queuedCustody.copy();
        UUID queuedId = UUID.randomUUID();
        UUID otherEnvId = UUID.randomUUID();
        news.envelopes.put(queuedId, new CrimeNewsData.Envelope(
                queuedId, player, queuedCustody, 200L, 24200L, List.of(caseId), "imprisoned", false));
        news.envelopes.put(otherEnvId, new CrimeNewsData.Envelope(
                otherEnvId, player, queuedCustody.copy(), 200L, 24200L, List.of(UUID.randomUUID()), "reported", false));

        int superseded = news.supersedeCaseCustodyEnvelopes(caseId);
        assertEquals(1, superseded);
        assertFalse(news.envelopes.containsKey(queuedId), "queued custody notice for escaped case must be dropped");
        assertTrue(news.envelopes.containsKey(otherEnvId), "unrelated envelopes must stay queued");
        assertEquals(deliveredSnapshot, queuedCustody, "delivered letter snapshot remains untouched");

        // Publish escaped then replay initial report; report() does not overwrite escaped fact.
        news.publishDetailed(caseId, suspect, null, comm, "escaped", 300L,
                4, "mcacrime:theft", "Oakbridge Gaol", "", 100L, 0L, "", true);
        long revAfterEscape = news.sequence;
        news.report(caseId, suspect, null, comm, 100L);
        assertEquals(revAfterEscape, news.sequence, "replaying report must not overwrite escaped story");
    }

    @Test
    void categorySubscriptionBitmasksFilterSelectionsAndPersistAcrossSaveLoad() {
        CrimeNewsData news = new CrimeNewsData();
        UUID player = UUID.randomUUID();
        var sub = news.subscribe(player, 0L);
        news.connect(sub, "minecraft:overworld/1", 0L);
        news.setCategory(player, CrimeNewsData.CAT_REPORTS, false, 10L);
        news.setCategory(player, CrimeNewsData.CAT_OUTCOMES, false, 10L);

        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID c3 = UUID.randomUUID();
        news.publishDetailed(c1, null, null, "minecraft:overworld/1", "reported", 20L,
                1, "mcacrime:theft", "", "", 20L, 0L, "", false);
        news.publishDetailed(c2, UUID.randomUUID(), null, "minecraft:overworld/1", "apprehended", 30L,
                2, "mcacrime:theft", "", "", 20L, 0L, "", false);
        news.publishDetailed(c3, UUID.randomUUID(), null, "minecraft:overworld/1", "dismissed", 40L,
                3, "mcacrime:theft", "", "", 20L, 0L, "", false);

        List<CrimeNewsData.Fact> selected = CrimeNewsService.select(news, player, sub, 50L, 8);
        assertEquals(1, selected.size());
        assertEquals("apprehended", selected.get(0).kind());

        // Escapes stay urgent even when reports/outcomes muted, and category flags survive NBT round-trip.
        news.publishDetailed(UUID.randomUUID(), UUID.randomUUID(), null, "minecraft:overworld/1", "escaped", 60L,
                4, "mcacrime:theft", "Gaol", "", 20L, 0L, "", true);
        CrimeNewsData loaded = CrimeNewsData.load(news.save());
        var loadedSub = loaded.subscriptions.get(player);
        assertEquals(CrimeNewsData.CAT_ARRESTS | CrimeNewsData.CAT_ESCAPES, loadedSub.categories);
        List<CrimeNewsData.Fact> afterLoad = CrimeNewsService.select(loaded, player, loadedSub, 70L, 8);
        assertTrue(afterLoad.stream().anyMatch(f -> "escaped".equals(f.kind()) && f.urgent()));
    }
}
