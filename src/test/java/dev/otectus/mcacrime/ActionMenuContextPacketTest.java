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
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies wire serialization and length/enum bounds for {@link ActionMenuS2CPacket} + {@link ActionMenuContext}.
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
                "Blacksmith \u2022 Oakridge",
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

        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        ActionMenuS2CPacket.STREAM_CODEC.encode(buf, sent);
        ActionMenuS2CPacket decoded = ActionMenuS2CPacket.STREAM_CODEC.decode(buf);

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

    @Test
    void invalidContextEnumOrdinalIsRejectedWithDecoderException() {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        buf.writeUUID(UUID.randomUUID());
        buf.writeVarInt(1);
        buf.writeUUID(UUID.randomUUID());
        buf.writeVarInt(0);
        ComponentSerialization.STREAM_CODEC.encode(buf, Component.empty());
        buf.writeVarInt(0); // 0 actions
        buf.writeUtf("", 256);
        buf.writeUtf("", 128);
        buf.writeUtf("gui.mcacrime.context.status.neutral", 128);
        buf.writeUtf("", 128);
        buf.writeVarInt(99); // invalid RiskLevel ordinal
        assertThrows(DecoderException.class, () -> ActionMenuS2CPacket.STREAM_CODEC.decode(buf));
    }
}
