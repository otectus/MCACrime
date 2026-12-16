package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.action.ActionCategory;
import dev.otectus.mcacrime.action.ActionDuration;
import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.action.ActionMenuContext;
import dev.otectus.mcacrime.action.ActionMenuContext.RiskLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.ScrutinyLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.WitnessVisibility;
import dev.otectus.mcacrime.action.ActionMenuKind;
import dev.otectus.mcacrime.client.CrimeClientHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A server-issued action menu: which rows to draw, how to draw them, who they are about, and
 * non-leaking contextual legal metadata (protocol 27+).
 */
public record ActionMenuS2CPacket(UUID menuId, int revision, UUID targetId, ActionMenuKind kind,
                                  Component targetName, List<ActionMenuEntry> actions,
                                  ActionMenuContext context) {

    /** Row cap. The grouped action menu is comfortably inside this. */
    public static final int MAX_ACTIONS = PacketBounds.MAX_MENU_ENTRIES;

    private static final ActionMenuKind[] KINDS = ActionMenuKind.values();
    private static final ActionCategory[] CATEGORIES = ActionCategory.values();
    private static final ActionLegality[] LEGALITIES = ActionLegality.values();
    private static final ActionDuration[] DURATIONS = ActionDuration.values();
    private static final RiskLevel[] RISKS = RiskLevel.values();
    private static final ScrutinyLevel[] SCRUTINIES = ScrutinyLevel.values();
    private static final WitnessVisibility[] WITNESSES = WitnessVisibility.values();

    public ActionMenuS2CPacket(UUID menuId, int revision, UUID targetId, ActionMenuKind kind,
                               Component targetName, List<ActionMenuEntry> actions) {
        this(menuId, revision, targetId, kind, targetName, actions, ActionMenuContext.EMPTY);
    }

    public ActionMenuS2CPacket {
        actions = actions == null ? List.of() : List.copyOf(actions);
        kind = kind == null ? ActionMenuKind.VILLAGER : kind;
        targetName = targetName == null ? Component.empty() : targetName;
        context = context == null ? ActionMenuContext.EMPTY : context;
    }

    public static void encode(ActionMenuS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.menuId);
        buf.writeVarInt(msg.revision);
        buf.writeUUID(msg.targetId);
        buf.writeEnum(msg.kind);
        buf.writeComponent(msg.targetName);
        List<ActionMenuEntry> rows = msg.actions.stream().limit(MAX_ACTIONS).toList();
        buf.writeVarInt(rows.size());
        for (ActionMenuEntry action : rows) {
            buf.writeResourceLocation(action.actionId());
            buf.writeUtf(action.labelKey(), PacketBounds.MAX_ID_LENGTH);
            buf.writeUtf(action.descriptionKey(), PacketBounds.MAX_ID_LENGTH);
            buf.writeEnum(action.category());
            buf.writeEnum(action.legality());
            buf.writeEnum(action.duration());
            List<String> requirements = action.requirementKeys().stream()
                    .limit(ActionMenuEntry.MAX_REQUIREMENTS).toList();
            buf.writeVarInt(requirements.size());
            for (String requirement : requirements) buf.writeUtf(requirement, PacketBounds.MAX_ID_LENGTH);
            buf.writeBoolean(action.hostile());
            buf.writeBoolean(action.available());
            buf.writeUtf(action.reasonKey(), PacketBounds.MAX_DISPLAY_LENGTH);
        }
        ActionMenuContext ctx = msg.context;
        buf.writeUtf(ctx.subtitle(), PacketBounds.MAX_DISPLAY_LENGTH);
        buf.writeUtf(ctx.jurisdictionLabel(), PacketBounds.MAX_ID_LENGTH);
        buf.writeUtf(ctx.legalStatusKey(), PacketBounds.MAX_ID_LENGTH);
        buf.writeUtf(ctx.relationSummary(), PacketBounds.MAX_ID_LENGTH);
        buf.writeEnum(ctx.baseRisk());
        buf.writeEnum(ctx.scrutiny());
        buf.writeEnum(ctx.witnesses());
        buf.writeBoolean(ctx.masked());
        buf.writeBoolean(ctx.requireWitnessForHeat());
    }

    public static ActionMenuS2CPacket decode(FriendlyByteBuf buf) {
        UUID menu = buf.readUUID();
        int revision = buf.readVarInt();
        UUID target = buf.readUUID();
        ActionMenuKind kind = readEnum(buf, KINDS, ActionMenuKind.VILLAGER);
        Component targetName = buf.readComponent();
        int count = PacketBounds.readCount(buf, MAX_ACTIONS);
        List<ActionMenuEntry> actions = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            var actionId = PacketBounds.readResourceLocation(buf);
            String label = PacketBounds.readId(buf);
            String description = PacketBounds.readId(buf);
            ActionCategory category = readEnum(buf, CATEGORIES, ActionCategory.SPECIAL);
            ActionLegality legality = readEnum(buf, LEGALITIES, ActionLegality.CONTEXTUAL);
            ActionDuration duration = readEnum(buf, DURATIONS, ActionDuration.INSTANT);
            int requirementCount = PacketBounds.readCount(buf, ActionMenuEntry.MAX_REQUIREMENTS);
            List<String> requirements = new ArrayList<>(requirementCount);
            for (int r = 0; r < requirementCount; r++) requirements.add(PacketBounds.readId(buf));
            boolean hostile = buf.readBoolean();
            boolean available = buf.readBoolean();
            String reason = PacketBounds.readDisplay(buf);
            actions.add(new ActionMenuEntry(actionId, label, description, category, legality, duration,
                    requirements, hostile, available, reason));
        }
        String subtitle = PacketBounds.readDisplay(buf);
        String jurisdiction = PacketBounds.readId(buf);
        String legalStatusKey = PacketBounds.readId(buf);
        String relationSummary = PacketBounds.readId(buf);
        RiskLevel baseRisk = readEnum(buf, RISKS, RiskLevel.LOW);
        ScrutinyLevel scrutiny = readEnum(buf, SCRUTINIES, ScrutinyLevel.CLEAR);
        WitnessVisibility witnesses = readEnum(buf, WITNESSES, WitnessVisibility.CLEAR);
        boolean masked = buf.readBoolean();
        boolean requireWitnessForHeat = buf.readBoolean();
        return new ActionMenuS2CPacket(menu, revision, target, kind, targetName, actions,
                new ActionMenuContext(subtitle, jurisdiction, legalStatusKey, relationSummary,
                        baseRisk, scrutiny, witnesses, masked, requireWitnessForHeat));
    }

    private static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, E[] values, E fallback) {
        int ordinal = buf.readVarInt();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : fallback;
    }

    public static void handle(ActionMenuS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (!context.getDirection().getReceptionSide().isClient()) {
            return;
        }
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> CrimeClientHandlers.onActionMenu(msg)));
    }
}
