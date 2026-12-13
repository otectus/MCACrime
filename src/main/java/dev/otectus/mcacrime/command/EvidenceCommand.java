package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.evidence.EvidenceAdapters;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * {@code /crime evidence} (0.8.0 review I1): case attachments.
 *
 * <pre>
 * /crime evidence status                 what each evidence source can do here
 * /crime evidence cases                  the cases you may see (operator, on-duty officer of their village, victim)
 * /crime evidence view &lt;case&gt;            a case's attachments
 * /crime evidence note &lt;case&gt; &lt;text&gt;     add a note: an unverified claim
 * /crime evidence attach &lt;case&gt;          describe the held item on the case (a photograph by its frame)
 * </pre>
 *
 * A case is named by the first characters of its id, at least six, as {@code cases} lists them.
 */
public final class EvidenceCommand {

    private static final int LIST_LIMIT = 12;

    private EvidenceCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("evidence")
                .then(Commands.literal("status")
                        .requires(src -> src.hasPermission(2))
                        .executes(EvidenceCommand::status))
                .then(Commands.literal("cases").executes(EvidenceCommand::cases))
                .then(Commands.literal("view")
                        .then(Commands.argument("case", StringArgumentType.word()).executes(EvidenceCommand::view)))
                .then(Commands.literal("note")
                        .then(Commands.argument("case", StringArgumentType.word())
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(ctx -> attach(ctx, (player, record) -> EvidenceService.attachNote(
                                                player, record, StringArgumentType.getString(ctx, "text")))))))
                .then(Commands.literal("attach")
                        .then(Commands.argument("case", StringArgumentType.word())
                                .executes(ctx -> attach(ctx, EvidenceService::attachHeldItem))));
    }

    private static int status(CommandContext<CommandSourceStack> ctx) {
        EvidenceStore store = EvidenceService.store(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.evidence.status.header",
                EvidenceService.enabled(), store.size(), store.cases()), false);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.evidence.status.provider", "exposure",
                EvidenceAdapters.status("exposure")), false);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.evidence.status.provider", "evidence",
                EvidenceAdapters.status("evidence")), false);
        return 1;
    }

    private static int cases(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        List<CrimeRecord> cases = EvidenceService.casesFor(player, LIST_LIMIT);
        if (cases.isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.evidence.cases.none"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.evidence.cases.header", cases.size()), false);
        for (CrimeRecord record : cases) {
            String id = EvidenceService.shortId(record.id());
            Component line = Component.translatable("mcacrime.evidence.cases.row", id, record.type().getPath(),
                            Component.translatable("mcacrime.evidence.access."
                                    + EvidenceService.access(player, record).name().toLowerCase(java.util.Locale.ROOT)),
                            EvidenceService.store(player.getServer()).forCase(record.id()).size())
                    .withStyle(Style.EMPTY.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                    "/crime evidence view " + id))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("mcacrime.evidence.cases.hover"))));
            ctx.getSource().sendSuccess(() -> line, false);
        }
        return cases.size();
    }

    private static int view(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<CrimeRecord> record = EvidenceService.resolve(player, StringArgumentType.getString(ctx, "case"));
        if (record.isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.evidence.outcome.no_case"));
            return 0;
        }
        List<Component> lines = EvidenceService.caseLines(player, record.get());
        lines.forEach(line -> ctx.getSource().sendSuccess(() -> line, false));
        return lines.size();
    }

    private static int attach(CommandContext<CommandSourceStack> ctx,
                              BiFunction<ServerPlayer, CrimeRecord, EvidenceService.Outcome> action)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(player)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.action.invalid_target"));
            return 0;
        }
        Optional<CrimeRecord> record = EvidenceService.resolve(player, StringArgumentType.getString(ctx, "case"));
        if (record.isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.evidence.outcome.no_case"));
            return 0;
        }
        EvidenceService.Outcome outcome = action.apply(player, record.get());
        Component message = Component.translatable(outcome.key(), EvidenceService.shortId(record.get().id()));
        if (outcome.ok()) {
            ctx.getSource().sendSuccess(() -> message.copy().withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        ctx.getSource().sendFailure(message);
        return 0;
    }
}
