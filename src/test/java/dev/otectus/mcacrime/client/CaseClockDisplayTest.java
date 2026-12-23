package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.network.CaseDetailS2CPacket;
import dev.otectus.mcacrime.network.CaseViewInvalidatedS2CPacket;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The registry's sentence clock between the server's readings of it. */
class CaseClockDisplayTest {
    private final UUID id = UUID.randomUUID();

    private CaseDetailS2CPacket detail(String custody, long ticks, String pause) {
        return new CaseDetailS2CPacket(id, true, new CaseAccessPolicy.DetailView(id, 1612, "Helios",
                ResourceLocation.tryParse("mcacrime:kidnap"), Resolution.UNRESOLVED, "publicly_identified", "Predag", "",
                "", custody, "jail", 0L, 0L, 0L, "", ticks, pause, false, false, false, "", List.of(), List.of()), 9L);
    }

    private static void ticks(int count) {
        for (int i = 0; i < count; i++) ClientCaseRegistryData.tick();
    }

    @AfterEach
    void clear() {
        ClientCaseRegistryData.clear();
    }

    @Test
    void theClockRunsBetweenReadingsAndTheServerCorrectsIt() {
        ClientCaseRegistryData.selectCase(id);
        ClientCaseRegistryData.acceptDetail(detail("imprisoned", 2300L, ""));
        ticks(60);
        assertEquals(2240L, ClientCaseRegistryData.sentenceTicksLeft());
        assertFalse(ClientCaseRegistryData.detailDue(60));
        assertTrue(ClientCaseRegistryData.detailDue(100));
        ClientCaseRegistryData.acceptDetail(detail("imprisoned", 2195L, ""));
        assertEquals(2195L, ClientCaseRegistryData.sentenceTicksLeft());
        assertFalse(ClientCaseRegistryData.takeListStale());
        ticks(2300);
        assertEquals(0L, ClientCaseRegistryData.sentenceTicksLeft(), "the clock ran below nothing");
        assertTrue(ClientCaseRegistryData.detailDue(20), "only the server knows what happens at the end");
    }

    @Test
    void aPausedClockStandsStillAndASettledCaseIsLeftAlone() {
        ClientCaseRegistryData.selectCase(id);
        ClientCaseRegistryData.acceptDetail(detail("imprisoned", 2300L, "supplies"));
        ticks(500);
        assertEquals(2300L, ClientCaseRegistryData.sentenceTicksLeft());
        ClientCaseRegistryData.acceptDetail(detail("settled", 0L, ""));
        assertTrue(ClientCaseRegistryData.takeListStale());
        assertFalse(ClientCaseRegistryData.takeListStale());
        assertFalse(ClientCaseRegistryData.detailDue(10_000));
        ClientCaseRegistryData.clear();
        assertEquals(0L, ClientCaseRegistryData.sentenceTicksLeft(), "a new connection shows the last one's clock");
    }

    @Test
    void theReasonAndTheQuietFlagCrossTheWire() {
        var buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        CaseDetailS2CPacket sent = detail("imprisoned", 2300L, "supplies");
        CaseDetailS2CPacket.encode(sent, buf);
        assertEquals(sent, CaseDetailS2CPacket.decode(buf));
        CaseViewInvalidatedS2CPacket.encode(new CaseViewInvalidatedS2CPacket(42L, true), buf);
        assertEquals(new CaseViewInvalidatedS2CPacket(42L, true), CaseViewInvalidatedS2CPacket.decode(buf));
        assertEquals(0, buf.readableBytes());
    }
}
