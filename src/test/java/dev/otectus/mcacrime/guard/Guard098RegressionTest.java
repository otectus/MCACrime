package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.TestPaths;
import dev.otectus.mcacrime.enforcement.NpcArrestService;
import dev.otectus.mcacrime.frisk.FriskSession;
import dev.otectus.mcacrime.frisk.SeizureKind;
import dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider;
import dev.otectus.mcacrime.memory.ReportService;
import dev.otectus.mcacrime.network.RequestBudget;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression guards for the 0.9.8 guard/recovery/interview/custody/registry fixes.
 */
class Guard098RegressionTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");

    @Test
    void caseRegistryBucketHasBurstFourAndLeavesDossierUntouched() {
        assertEquals(4, RequestBudget.Category.CASE_REGISTRY.burst());
        assertEquals(0.25D, RequestBudget.Category.CASE_REGISTRY.tokensPerTick());
        assertEquals(1, RequestBudget.Category.DOSSIER.burst());
        assertEquals(0.1D, RequestBudget.Category.DOSSIER.tokensPerTick());

        AtomicLong tick = new AtomicLong(0L);
        RequestBudget.reset();
        RequestBudget.setClock(tick::get);
        try {
            UUID player = UUID.randomUUID();
            for (int i = 0; i < 4; i++) {
                assertTrue(RequestBudget.allow(player, RequestBudget.Category.CASE_REGISTRY), "burst " + i);
            }
            assertFalse(RequestBudget.allow(player, RequestBudget.Category.CASE_REGISTRY));
            tick.addAndGet(4L);
            assertTrue(RequestBudget.allow(player, RequestBudget.Category.CASE_REGISTRY));
        } finally {
            RequestBudget.reset();
        }
    }

    @Test
    void friskSessionTracksOfficerCustodyReleaseFlag() {
        FriskSession session = new FriskSession(1L, UUID.randomUUID(), UUID.randomUUID(), 42, 0L, OVERWORLD,
                UUID.randomUUID(), 1L, List.of(), SeizureKind.LAWFUL_SEARCH, 100L);
        assertFalse(session.releaseOfficerCustodyOnClose());
        session.markReleaseOfficerCustodyOnClose();
        assertTrue(session.releaseOfficerCustodyOnClose());
    }

    @Test
    void nullGuardsOnNewHelperEntryPointsAreSafe() {
        assertDoesNotThrow(() -> GuardService.onFriskMenuClosed(null, null));
        assertFalse(ReportService.canInterviewWitness(null, null));
        assertFalse(NpcArrestService.canArrestFor(null, null, null, null, false));
        assertEquals(0, StolenGoodsInventoryProvider.countRecoverableDisplayable(null));
    }

    @Test
    void structuralInvariantsFor098FixesArePreserved() throws Exception {
        String friskService = readMain("frisk", "FriskingService.java");
        assertTrue(friskService.contains("GuardService.onLawfulSearchOpened"));
        assertTrue(friskService.contains("GuardService.onStolenGoodsSeized"));
        assertTrue(friskService.contains("GuardService.onFriskMenuClosed"));
        assertFalse(friskService.contains("GuardService.onLawfulSearch("));

        String guardService = readMain("guard", "GuardService.java");
        assertTrue(guardService.contains("ReportService.fileFromInterview"));
        assertFalse(guardService.contains("ReportService.fileDirect("));
        assertTrue(guardService.contains("goods.recoverable()"));
        assertTrue(guardService.contains("countRecoverableDisplayable"));
        assertTrue(guardService.contains("abandonTask(player.getServer(), player.getUUID(), true)"));
        assertTrue(guardService.contains("existing.completedTasks()"));
        assertTrue(guardService.contains("validateAcceptedTasks(server, store, now)"));
        assertTrue(guardService.contains("sweepOrphanedOfficerCustody(server, store, now)"));

        String interact = readMain("restraint", "RestraintInteractHandler.java");
        assertTrue(interact.contains("ApplicationContext.LAWFUL"));
        assertTrue(interact.contains("GuardAuthority.mayDetain(actor, subject)"));

        String custodyTransition = readMain("restraint", "CustodyTransitionService.java");
        assertTrue(custodyTransition.contains("GuardService.onRescued"));
        assertTrue(custodyTransition.contains("CustodyOwnerType.OFFICER"));

        String pagePacket = readMain("network", "RequestCaseRegistryPageC2SPacket.java");
        String detailPacket = readMain("network", "RequestCaseDetailC2SPacket.java");
        assertTrue(pagePacket.contains("RequestBudget.Category.CASE_REGISTRY"));
        assertTrue(detailPacket.contains("RequestBudget.Category.CASE_REGISTRY"));

        String guardCommand = readMain("command", "GuardCommand.java");
        assertTrue(guardCommand.contains("ctx.getSource().getEntity() != target"));

        String npcCrimeDirector = readMain("npccrime", "NpcCrimeDirector.java");
        assertFalse(npcCrimeDirector.contains("insert(into, taken.copy())"));
    }

    private static String readMain(String... parts) throws Exception {
        Path path = TestPaths.sources("dev", "otectus", "mcacrime", parts[0], parts[1]);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
