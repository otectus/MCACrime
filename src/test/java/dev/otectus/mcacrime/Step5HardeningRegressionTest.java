package dev.otectus.mcacrime;

import dev.otectus.mcacrime.decree.DecreeMenuService;
import dev.otectus.mcacrime.frisk.SeizureLedger;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeMaintenanceSweep;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Step5HardeningRegressionTest {

    @Test
    void copyFromClearsMaskedPursuitWhileNonDeathSetterRestoresIt() {
        PlayerCrimeData original = new PlayerCrimeData();
        original.setMaskedPursuitUntilTick(5000L);

        PlayerCrimeData cloned = new PlayerCrimeData();
        cloned.copyFrom(original);
        assertEquals(0L, cloned.getMaskedPursuitUntilTick());

        cloned.setMaskedPursuitUntilTick(original.getMaskedPursuitUntilTick());
        assertEquals(5000L, cloned.getMaskedPursuitUntilTick());
    }

    @Test
    void restraintRefusedMessageAlwaysSuppliesFormatArgument() throws Exception {
        String cmd = Files.readString(
                Path.of("src", "main", "java", "dev", "otectus", "mcacrime", "command", "CrimeCommand.java"),
                StandardCharsets.UTF_8);
        assertFalse(cmd.contains("Component.translatable(\"mcacrime.command.restraint.refused\")"),
                "restraint.refused requires one %s format argument");
    }

    @Test
    void seizureLedgerSeparatesPersistedRecordIdFromSessionTransferId() throws Exception {
        UUID a = SeizureLedger.transferId(3L, 1, 17, 1);
        assertEquals(a, SeizureLedger.transferId(3L, 1, 17, 1));
        String ledger = Files.readString(
                Path.of("src", "main", "java", "dev", "otectus", "mcacrime", "frisk", "SeizureLedger.java"),
                StandardCharsets.UTF_8);
        assertTrue(ledger.contains("UUID lotId = UUID.randomUUID();"));
        assertTrue(ledger.contains("UUID recordId = UUID.randomUUID();"));
    }

    @Test
    void lifecycleCleanupHelpersAcceptEdgeInputsSafely() {
        DecreeMenuService.forget(null);
        DecreeMenuService.forget(UUID.randomUUID());
        CrimeMaintenanceSweep.reset();
    }
}
