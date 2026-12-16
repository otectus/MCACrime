package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.action.ActionMenuContext;
import dev.otectus.mcacrime.action.ActionMenuContext.RiskLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.ScrutinyLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.WitnessVisibility;
import dev.otectus.mcacrime.action.ActionMenuKind;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A server-issued action menu: which rows to draw, how to draw them, who they are about, and
 * non-leaking contextual legal metadata (protocol 27+).
 *
 * <p>Every bound here is deliberate: an out-of-range enum ordinal or over-limit row count throws
 * {@link DecoderException} rather than silently guessing.
 */
public record ActionMenuS2CPacket(UUID menuId, int revision, UUID targetId, ActionMenuKind kind,
                                  Component targetName,
                                  List<ActionMenuEntry> actions,
                                  ActionMenuContext context) implements CustomPacketPayload {

    /** Row cap. The grouped menu is comfortably inside this. */
    public static final int MAX_ACTIONS = 32;

    private static final int MAX_SUBTITLE_LENGTH = 256;
    private static final int MAX_META_LENGTH = 128;

    public static final Type<ActionMenuS2CPacket> TYPE = new Type<>(McaCrime.id("action_menu"));

    private static final StreamCodec<RegistryFriendlyByteBuf, ActionMenuKind> KIND_CODEC =
            CrimeStreamCodecs.enumCodec(ActionMenuKind.class, "action menu kind");
    private static final StreamCodec<RegistryFriendlyByteBuf, RiskLevel> RISK_CODEC =
            CrimeStreamCodecs.enumCodec(RiskLevel.class, "risk level");
    private static final StreamCodec<RegistryFriendlyByteBuf, ScrutinyLevel> SCRUTINY_CODEC =
            CrimeStreamCodecs.enumCodec(ScrutinyLevel.class, "scrutiny level");
    private static final StreamCodec<RegistryFriendlyByteBuf, WitnessVisibility> WITNESS_CODEC =
            CrimeStreamCodecs.enumCodec(WitnessVisibility.class, "witness visibility");

    public static final StreamCodec<RegistryFriendlyByteBuf, ActionMenuS2CPacket> STREAM_CODEC =
            StreamCodec.of(ActionMenuS2CPacket::write, ActionMenuS2CPacket::read);

    public ActionMenuS2CPacket(UUID menuId, int revision, UUID targetId, ActionMenuKind kind,
                               Component targetName, List<ActionMenuEntry> actions) {
        this(menuId, revision, targetId, kind, targetName, actions, ActionMenuContext.EMPTY);
    }

    public ActionMenuS2CPacket {
        actions = actions == null ? List.of() : List.copyOf(actions).stream().limit(MAX_ACTIONS).toList();
        kind = kind == null ? ActionMenuKind.VILLAGER : kind;
        targetName = targetName == null ? Component.empty() : targetName;
        context = context == null ? ActionMenuContext.EMPTY : context;
    }

    private static void write(RegistryFriendlyByteBuf buf, ActionMenuS2CPacket msg) {
        UUIDUtil.STREAM_CODEC.encode(buf, msg.menuId);
        buf.writeVarInt(msg.revision);
        UUIDUtil.STREAM_CODEC.encode(buf, msg.targetId);
        KIND_CODEC.encode(buf, msg.kind);
        ComponentSerialization.STREAM_CODEC.encode(buf, msg.targetName);
        List<ActionMenuEntry> rows = msg.actions.stream().limit(MAX_ACTIONS).toList();
        buf.writeVarInt(rows.size());
        for (ActionMenuEntry action : rows) {
            ActionMenuEntry.STREAM_CODEC.encode(buf, action);
        }
        ActionMenuContext ctx = msg.context;
        buf.writeUtf(ctx.subtitle(), MAX_SUBTITLE_LENGTH);
        buf.writeUtf(ctx.jurisdictionLabel(), MAX_META_LENGTH);
        buf.writeUtf(ctx.legalStatusKey(), MAX_META_LENGTH);
        buf.writeUtf(ctx.relationSummary(), MAX_META_LENGTH);
        RISK_CODEC.encode(buf, ctx.baseRisk());
        SCRUTINY_CODEC.encode(buf, ctx.scrutiny());
        WITNESS_CODEC.encode(buf, ctx.witnesses());
        buf.writeBoolean(ctx.masked());
        buf.writeBoolean(ctx.requireWitnessForHeat());
    }

    private static ActionMenuS2CPacket read(RegistryFriendlyByteBuf buf) {
        UUID menuId = UUIDUtil.STREAM_CODEC.decode(buf);
        int revision = buf.readVarInt();
        UUID targetId = UUIDUtil.STREAM_CODEC.decode(buf);
        ActionMenuKind kind = KIND_CODEC.decode(buf);
        Component targetName = ComponentSerialization.STREAM_CODEC.decode(buf);
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ACTIONS) {
            throw new DecoderException("mcacrime: " + count + " action entries, at most "
                    + MAX_ACTIONS + " allowed");
        }
        List<ActionMenuEntry> actions = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            actions.add(ActionMenuEntry.STREAM_CODEC.decode(buf));
        }
        String subtitle = buf.readUtf(MAX_SUBTITLE_LENGTH);
        String jurisdiction = buf.readUtf(MAX_META_LENGTH);
        String legalStatusKey = buf.readUtf(MAX_META_LENGTH);
        String relationSummary = buf.readUtf(MAX_META_LENGTH);
        RiskLevel baseRisk = RISK_CODEC.decode(buf);
        ScrutinyLevel scrutiny = SCRUTINY_CODEC.decode(buf);
        WitnessVisibility witnesses = WITNESS_CODEC.decode(buf);
        boolean masked = buf.readBoolean();
        boolean requireWitnessForHeat = buf.readBoolean();
        ActionMenuContext context = new ActionMenuContext(subtitle, jurisdiction, legalStatusKey,
                relationSummary, baseRisk, scrutiny, witnesses, masked, requireWitnessForHeat);
        return new ActionMenuS2CPacket(menuId, revision, targetId, kind, targetName, actions, context);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
