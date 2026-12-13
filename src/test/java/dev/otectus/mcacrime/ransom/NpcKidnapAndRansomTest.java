package dev.otectus.mcacrime.ransom;

import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.economy.account.PurseAccess;
import dev.otectus.mcacrime.economy.account.TransactionReceipt;
import dev.otectus.mcacrime.economy.account.VillagerPurse;
import dev.otectus.mcacrime.memory.VillagerCrimeProfile;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.relationship.FamilyLoyalty;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import dev.otectus.mcacrime.restraint.EscapeService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NpcKidnapAndRansomTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.parse("minecraft:overworld");
    private static final FamilyLoyalty.Settings DEFAULT_LOYALTY = new FamilyLoyalty.Settings(
            1.0, 50, 25, 10, 0, Set.of(), Set.of("LAWFUL"), 20, 20, 60L);

    @Test
    void npcCrimeEpisodeDeadlineAndAdditiveNbtRoundTripCleanly() {
        UUID demandId = UUID.randomUUID();
        NpcCrimeEpisode ep = new NpcCrimeEpisode(
                UUID.randomUUID(), NpcCrimeEpisode.Kind.KIDNAP,
                UUID.randomUUID(), UUID.randomUUID(), true, OVERWORLD, 1,
                NpcCrimeEpisode.Stage.ESCORTING, 200L, 200L, new BlockPos(10, 64, 10), false, 0, "held")
                .withCaptivityDeadline(3800L)
                .withEscortRetry()
                .withRansomDemand(demandId)
                .withHoldReactionTicks(1);

        NpcCrimeEpisode held = ep.to(NpcCrimeEpisode.Stage.HOLDING, 450L);
        assertEquals(3800L, held.captivityDeadline());
        assertEquals(200L, held.startedAt());
        assertEquals(450L, held.stageAt());
        assertEquals(1, held.escortRetries());
        assertEquals(demandId, held.ransomDemandId());
        assertEquals(1L, held.holdReactionTicks());

        NpcCrimeEpisode loaded = NpcCrimeEpisode.load(held.save());
        assertEquals(3800L, loaded.captivityDeadline());
        assertEquals(1, loaded.escortRetries());
        assertEquals(demandId, loaded.ransomDemandId());
    }

    @Test
    void ransomWillingnessEvaluatesLoyaltyTiersAndHardExclusions() {
        // Married spouse even at 0 hearts gets +25 tier bonus >= threshold 20
        RansomWillingness.Decision spouse = RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SPOUSE, 0, "OPTIMISTIC", true, false, false, false, false),
                DEFAULT_LOYALTY, 20);
        assertTrue(spouse.willing());
        assertEquals(25, spouse.score());

        // Neutral sibling at 0 hearts is only 10 < 20 (refused)
        RansomWillingness.Decision coldSibling = RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SIBLING, 0, "OPTIMISTIC", true, false, false, false, false),
                DEFAULT_LOYALTY, 20);
        assertFalse(coldSibling.willing());
        assertEquals(RansomWillingness.REASON_BELOW_THRESHOLD, coldSibling.reasonKey());

        // Sibling with 15 hearts crosses threshold (10 + 15 = 25)
        RansomWillingness.Decision closeSibling = RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SIBLING, 15, "OPTIMISTIC", true, false, false, false, false),
                DEFAULT_LOYALTY, 20);
        assertTrue(closeSibling.willing());

        // Hard exclusions override high hearts
        assertEquals(RansomWillingness.REASON_NOT_ADULT, RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SPOUSE, 100, null, false, false, false, false, false),
                DEFAULT_LOYALTY, 20).reasonKey());
        assertEquals(RansomWillingness.REASON_DECEASED, RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SPOUSE, 100, null, true, true, false, false, false),
                DEFAULT_LOYALTY, 20).reasonKey());
        assertEquals(RansomWillingness.REASON_HOSTILE, RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SPOUSE, 100, null, true, false, true, false, false),
                DEFAULT_LOYALTY, 20).reasonKey());
        assertEquals(RansomWillingness.REASON_SAME_AS_CAPTOR, RansomWillingness.evaluate(
                new RansomWillingness.Input(PayerTier.SPOUSE, 100, null, true, false, false, true, false),
                DEFAULT_LOYALTY, 20).reasonKey());
    }

    @Test
    void payerResolverOrderedCandidatesDeduplicatesAndRespectsPriorityAndFallback() {
        UUID spouse = UUID.randomUUID();
        UUID sibling = UUID.randomUUID();
        UUID minorChild = UUID.randomUUID();
        List<PayerResolver.Candidate> raw = List.of(
                new PayerResolver.Candidate(sibling, PayerTier.SIBLING, true, true),
                new PayerResolver.Candidate(spouse, PayerTier.SPOUSE, true, true),
                new PayerResolver.Candidate(spouse, PayerTier.CLOSE_RELATIVE, true, true),
                new PayerResolver.Candidate(minorChild, PayerTier.ADULT_CHILD, false, true)
        );
        List<PayerResolver.Candidate> withFallback = PayerResolver.orderedCandidates(raw, true);
        assertEquals(3, withFallback.size());
        assertEquals(spouse, withFallback.get(0).uuid());
        assertEquals(sibling, withFallback.get(1).uuid());
        assertEquals(PayerTier.VILLAGE_AUTHORITY, withFallback.get(2).tier());

        List<PayerResolver.Candidate> noFallback = PayerResolver.orderedCandidates(raw, false);
        assertEquals(2, noFallback.size());
    }

    @Test
    void ransomStateQueueAdvancementAndNbtRoundTripPreserveMetadata() {
        UUID demandId = UUID.randomUUID();
        UUID victim = UUID.randomUUID();
        UUID captor = UUID.randomUUID();
        UUID episode = UUID.randomUUID();
        UUID custody = UUID.randomUUID();
        UUID spouse = UUID.randomUUID();
        UUID parent = UUID.randomUUID();

        RansomState state = new RansomState(demandId, victim, captor, spouse, PayerTier.SPOUSE, 32L, 100L, 4000L)
                .configureNpcEncounter(episode, custody, true, "Elena", 300L, 4000L, List.of(
                        new RansomState.CandidateEntry(parent, PayerTier.PARENT, false, "PlayerParent"),
                        new RansomState.CandidateEntry(null, PayerTier.VILLAGE_AUTHORITY, true, "Village")
                ));
        RansomState loaded = RansomState.load(state.save());
        assertTrue(loaded.isNpcCaptor());
        assertTrue(loaded.isPayerNpc());
        assertEquals("Elena", loaded.getPayerName());
        assertEquals(2, loaded.getRemainingQueue().size());

        assertTrue(loaded.advanceToNextCandidate(24L, 0L, 2000L));
        assertEquals(parent, loaded.getPayer());
        assertEquals(PayerTier.PARENT, loaded.getTier());
        assertFalse(loaded.isPayerNpc());
        assertEquals("PlayerParent", loaded.getPayerName());
        assertEquals(24L, loaded.getAmount());

        assertTrue(loaded.advanceToNextCandidate(12L, 600L, 4000L));
        assertEquals(PayerTier.VILLAGE_AUTHORITY, loaded.getTier());
        assertTrue(loaded.isPayerNpc());
        assertFalse(loaded.advanceToNextCandidate(1L, 0L, 0L));
    }

    @Test
    void fundedHouseholdSavingsTransfersOnceAndBlocksMintingOrOverdraft() {
        CrimeWorldData world = new CrimeWorldData();
        UUID spouse = UUID.randomUUID();
        UUID captor = UUID.randomUUID();
        VillagerCrimeProfile profile = world.villagerProfile(spouse,
                () -> new VillagerCrimeProfile(spouse, new VillagerPurse(3, 5, 1, 0L)));
        VillagerPurse savings = profile.householdSavings(() -> new VillagerPurse(48, 160, 8, 0L));

        // All-or-nothing rejection when asking more than savings (100 > 48)
        UUID overAskId = UUID.randomUUID();
        TransactionReceipt overAsk = EconomicTransactionService.transferVillagerSavingsToNpcEscrow(
                world, overAskId, TransactionReason.RANSOM, spouse, savings, captor, 100L, 50L);
        assertEquals(TransactionReceipt.State.REJECTED, overAsk.state());
        assertEquals(48, savings.balance());
        assertEquals(0L, world.npcRansomEscrowBalance(captor));

        // Funded spouse pays 32 -> savings drops 48 -> 16, escrow gains 32
        UUID payId = UUID.randomUUID();
        TransactionReceipt paid = EconomicTransactionService.transferVillagerSavingsToNpcEscrow(
                world, payId, TransactionReason.RANSOM, spouse, savings, captor, 32L, 100L);
        assertEquals(TransactionReceipt.State.DELIVERED, paid.state());
        assertEquals(16, savings.balance());
        assertEquals(32L, world.npcRansomEscrowBalance(captor));

        // Idempotent replay with same id must NOT debit savings or credit escrow a second time
        TransactionReceipt replay = EconomicTransactionService.transferVillagerSavingsToNpcEscrow(
                world, payId, TransactionReason.RANSOM, spouse, savings, captor, 32L, 120L);
        assertEquals(TransactionReceipt.State.DELIVERED, replay.state());
        assertEquals(16, savings.balance());
        assertEquals(32L, world.npcRansomEscrowBalance(captor));

        // Second separate 32-unit demand cannot be afforded (poor spouse: 16 < 32)
        TransactionReceipt poor = EconomicTransactionService.transferVillagerSavingsToNpcEscrow(
                world, UUID.randomUUID(), TransactionReason.RANSOM, spouse, savings, captor, 32L, 150L);
        assertEquals(TransactionReceipt.State.REJECTED, poor.state());
        assertEquals(16, savings.balance());

        // Reload world preserves escrow & household savings
        CrimeWorldData reloaded = CrimeWorldData.load(world.save(new CompoundTag()));
        assertEquals(32L, reloaded.npcRansomEscrowBalance(captor));
        assertEquals(16, reloaded.villagerProfile(spouse).orElseThrow().householdSavings().orElseThrow().balance());
    }

    @Test
    void needsReconciliationHaltsRetryAndCheckNpcPaymentRejectsRacesAndUnsupportedCurrency() {
        CrimeWorldData world = new CrimeWorldData();
        UUID txId = UUID.randomUUID();
        AtomicLong creditCalls = new AtomicLong();
        PurseAccess ambiguous = new PurseAccess() {
            @Override
            public long available() {
                return 50L;
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return amount;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                creditCalls.incrementAndGet();
                throw new IllegalStateException("provider down");
            }
        };
        TransactionReceipt first = EconomicTransactionService.transfer(
                world, txId, TransactionReason.RANSOM, "test:currency", ambiguous, 32L, false,
                UUID.randomUUID(), UUID.randomUUID(), 100L);
        assertEquals(TransactionReceipt.State.NEEDS_RECONCILIATION, first.state());
        // Retrying the same receipt never runs credit again
        TransactionReceipt second = EconomicTransactionService.transfer(
                world, txId, TransactionReason.RANSOM, "test:currency", ambiguous, 32L, false,
                first.from(), first.to(), 120L);
        assertEquals(TransactionReceipt.State.NEEDS_RECONCILIATION, second.state());
        assertEquals(1L, creditCalls.get());

        // Check NPC ransom race & unsupported currency checks
        UUID victim = UUID.randomUUID();
        UUID captor = UUID.randomUUID();
        CustodyRecord npcCustody = new CustodyRecord(victim, true, false,
                CustodyOwner.npcCaptor(captor), 0L, new BlockPos(0, 64, 0), OVERWORLD);
        RansomState demand = new RansomState(UUID.randomUUID(), victim, captor, UUID.randomUUID(),
                PayerTier.SPOUSE, 32L, 0L, 4000L)
                .configureNpcEncounter(UUID.randomUUID(), npcCustody.getCustodyId(), true, "Spouse", 200L, 4000L, List.of());

        assertEquals(RansomService.NpcPaymentCheck.PAYABLE,
                RansomService.checkNpcPayment(demand, npcCustody, true, true, 32L, true));
        assertEquals(RansomService.NpcPaymentCheck.UNSUPPORTED_CURRENCY,
                RansomService.checkNpcPayment(demand, npcCustody, true, true, 32L, false));
        assertEquals(RansomService.NpcPaymentCheck.RESCUED,
                RansomService.checkNpcPayment(demand, null, true, true, 32L, true));
        CustodyRecord jailed = new CustodyRecord(victim, true, true,
                CustodyOwner.guard(UUID.randomUUID()), 0L, new BlockPos(0, 64, 0), OVERWORLD);
        assertEquals(RansomService.NpcPaymentCheck.JAILED,
                RansomService.checkNpcPayment(demand, jailed, true, true, 32L, true));

        // Settlement always frees once even if audit throws
        AtomicInteger released = new AtomicInteger();
        RansomService.settleInOrder(released::incrementAndGet, () -> {
            throw new IllegalStateException("audit failure");
        }, demand.getDemandId());
        assertEquals(1, released.get());

        // Attempt 6-arg & slot ordering sanity
        var attempt = new EscapeService.Attempt(EscapeService.Outcome.PROGRESS, 2, false,
                RestraintSlot.HEAD, ResourceLocation.parse("mcacrime:duck_tape_head"), 15);
        assertEquals(RestraintSlot.HEAD, attempt.targetSlot());
        assertEquals(15, attempt.remainingCooldownTicks());
        assertTrue(CustodyTransitionService.anyClaimRemains(false, false, true, false));
    }

    private enum SampleMcaEnum {
        FRIENDLY
    }

    @Test
    @SuppressWarnings("deprecation")
    void personalityNameExtractsEnumResourceLocationAndRegistryObjectsSafely() {
        assertEquals("friendly", McaHandles.personalityNameFromValue(SampleMcaEnum.FRIENDLY));
        assertEquals("crabby", McaHandles.personalityNameFromValue(new ResourceLocation("mca", "crabby")));
        Object mca78Obj = new Object() {
            @Override
            public String toString() {
                return "mca:greedy";
            }
        };
        assertEquals("greedy", McaHandles.personalityNameFromValue(mca78Obj));
        assertNull(McaHandles.personalityNameFromValue(null));
        assertNull(McaHandles.personalityNameFromValue(new Object()));
    }
}
