package dev.otectus.mcacrime;

import dev.otectus.mcacrime.action.ActionCategory;
import dev.otectus.mcacrime.action.ActionDuration;
import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.action.ActionMenuContext;
import dev.otectus.mcacrime.action.ActionMenuContext.RiskLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.ScrutinyLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.WitnessVisibility;
import dev.otectus.mcacrime.action.ActionMenuKind;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies wire serialization and length bounds for {@link ActionMenuS2CPacket} + {@link ActionMenuContext}.
 */
class ActionMenuContextPacketTest {

    @Test
    void actionMenuPacketRoundTripsContextAndEntries() {
        UUID menuId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        UUID targetId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        ActionMenuEntry row = new ActionMenuEntry(
                McaCrime.id("mug"),
                "gui.mcacrime.action.mug",
                "gui.mcacrime.action.mug.desc",
                ActionCategory.COERCE,
                ActionLegality.CRIMINAL,
                ActionDuration.SHORT,
                List.of("gui.mcacrime.req.armed"),
                true,
                false,
                "mcacrime.msg.need_weapon");
        ActionMenuContext ctx = new ActionMenuContext(
                "Blacksmith • Oakridge",
                "Oakridge",
                "gui.mcacrime.context.status.civilian",
                "Spouse | Standing +12",
                RiskLevel.MEDIUM,
                ScrutinyLevel.ELEVATED,
                WitnessVisibility.BYSTANDERS_VISIBLE,
                true,
                false);
        ActionMenuS2CPacket sent = new ActionMenuS2CPacket(
                menuId, 7, targetId, ActionMenuKind.VILLAGER, Component.literal("Gela"), List.of(row), ctx);

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ActionMenuS2CPacket.encode(sent, buf);
        ActionMenuS2CPacket decoded = ActionMenuS2CPacket.decode(buf);

        assertEquals(0, buf.readableBytes(), "decoder must consume every written byte");
        assertEquals(menuId, decoded.menuId());
        assertEquals(7, decoded.revision());
        assertEquals(targetId, decoded.targetId());
        assertEquals(ActionMenuKind.VILLAGER, decoded.kind());
        assertEquals("Gela", decoded.targetName().getString());
        assertEquals(List.of(row), decoded.actions());
        assertEquals(ctx, decoded.context());
    }

    @Test
    void sixArgConstructorDefaultsToEmptyContextAndClampsOversizedStrings() {
        ActionMenuS2CPacket legacy = new ActionMenuS2CPacket(
                UUID.randomUUID(), 1, UUID.randomUUID(), ActionMenuKind.SELF,
                Component.literal("Self"), List.of());
        assertEquals(ActionMenuContext.EMPTY, legacy.context());

        String giant = "x".repeat(500);
        ActionMenuContext clamped = new ActionMenuContext(giant, giant, null, giant, null, null, null, false, true);
        assertEquals(256, clamped.subtitle().length());
        assertEquals(128, clamped.jurisdictionLabel().length());
        assertEquals("gui.mcacrime.context.status.neutral", clamped.legalStatusKey());
        assertEquals(128, clamped.relationSummary().length());
        assertEquals(RiskLevel.LOW, clamped.baseRisk());
        assertEquals(ScrutinyLevel.CLEAR, clamped.scrutiny());
        assertEquals(WitnessVisibility.CLEAR, clamped.witnesses());
    }
}
