package dev.otectus.mcacrime.ledger;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.facility.PrisonAuthority;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PetitionCommand {
    private PetitionCommand() {}

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = Commands.literal("petition").executes(ctx -> menu(ctx.getSource().getPlayerOrException(), 1));
        root.then(Commands.literal("page").then(Commands.argument("number", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 10000))
                .executes(ctx -> menu(ctx.getSource().getPlayerOrException(),
                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "number")))));
        for (String verb : List.of("appeal", "pardon", "grant", "deny", "withdraw")) {
            root.then(Commands.literal(verb).then(Commands.argument("id", UuidArgument.uuid())
                    .then(Commands.argument("reason", StringArgumentType.greedyString())
                            .executes(ctx -> act(ctx.getSource().getPlayerOrException(), verb,
                                    UuidArgument.getUuid(ctx, "id"), StringArgumentType.getString(ctx, "reason").strip())))));
        }
        return root;
    }

    private static Component text(String key, Object... values) {
        return Component.translatable("mcacrime.petition." + key, values);
    }

    private static Component button(String verb, UUID id) {
        return Component.translatable("mcacrime.petition." + verb).withStyle(style -> style.withUnderlined(true)
                .withColor(net.minecraft.ChatFormatting.GOLD).withClickEvent(new ClickEvent(
                        ClickEvent.Action.SUGGEST_COMMAND, "/crime petition " + verb + " " + id + " ")));
    }

    private static boolean eligible(CrimeWorldData data, CrimeRecord row) {
        return row != null && row.resolution() == Resolution.UNRESOLVED && row.sentenceId() != null
                && CapitalSentenceService.kindOf(data, row.sentenceId()) == SentenceKind.CUSTODIAL;
    }

    /** An operator, or whoever governs the village the case belongs to. Parties and witnesses are excluded afterwards. */
    private static boolean reviewer(ServerPlayer actor, CrimeRecord row) {
        return actor.hasPermissions(3) || row != null && row.community() != null && PrisonAuthority.may(actor,
                row.community().dimension(), row.community().villageId(), PrisonAuthority.Power.PETITIONS);
    }

    private static int refuse(ServerPlayer player) {
        player.sendSystemMessage(text("refused"));
        return 0;
    }

    public static int menu(ServerPlayer actor, int page) {
        if (!McaCrimeConfig.COMMON.casePetitions.get()) return refuse(actor);
        var server = actor.serverLevel().getServer();
        long now = server.overworld().getGameTime();
        var data = CrimeWorldData.get(server);
        var cases = data.store(CaseManagementStore.class);
        var lines = new java.util.ArrayList<Component>();
        var who = actor.getUUID();
        var alreadyFiled = new java.util.HashSet<UUID>();
        for (var petition : cases.petitions()) {
            boolean own = who.equals(petition.petitioner());
            var row = data.recordById(petition.caseId()).orElse(null);
            if (!own && !reviewer(actor, row)) continue;
            if (own && row != null && petition.sentence().equals(row.sentenceId())
                    && petition.revision() == row.resolutionRevision()) alreadyFiled.add(row.id());
            var result = cases.decision(petition.id());
            if (result != null) {
                if (own) lines.add(text("result", petition.caseId().toString(), text(result.operation().substring("petition_".length())), result.reason()));
                continue;
            }
            if (!eligible(data, row) || !petition.current(row, now)) {
                if (own) lines.add(text("closed", petition.caseId().toString()));
                continue;
            }
            if (!own && !petition.canReview(row, now, who)) continue;
            var line = text("entry", row.id().toString(), row.type().toString(), row.witnessIds().size(),
                    CaseManagementStore.scopeKeyOf(row.community()),
                    text(petition.relief() == Resolution.PARDONED ? "pardon" : "appeal"), petition.grounds()).copy();
            if (own) line.append(" ").append(button("withdraw", petition.id()));
            else line.append(" ").append(button("grant", petition.id())).append(" ").append(button("deny", petition.id()));
            lines.add(line);
        }
        for (var row : data.recordsForOffender(who)) {
            if (!eligible(data, row) || alreadyFiled.contains(row.id())) continue;
            lines.add(text("case", row.id().toString(), row.type().toString()).copy().append(" ").append(button("appeal", row.id()))
                    .append(" ").append(button("pardon", row.id())));
        }
        actor.sendSystemMessage(text("help", page, Math.max(1, (lines.size() + 7) / 8)));
        lines.stream().skip((page - 1L) * 8).limit(8).forEach(actor::sendSystemMessage);
        return 1;
    }

    private static int act(ServerPlayer actor, String verb, UUID id, String reason) {
        var server = actor.serverLevel().getServer();
        if (!McaCrimeConfig.COMMON.casePetitions.get() || !ServerMutationGate.allows(server)
                || !CasePetition.validText(reason) || actor.isSpectator()) return refuse(actor);
        long now = server.overworld().getGameTime();
        var data = CrimeWorldData.get(server);
        var cases = data.store(CaseManagementStore.class);
        var who = actor.getUUID();
        boolean filing = verb.equals("appeal") || verb.equals("pardon");
        var request = filing ? null : cases.petitions().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        if (!filing && (request == null || cases.decision(id) != null)) return refuse(actor);
        var row = data.recordById(filing ? id : request.caseId()).orElse(null);
        if (!eligible(data, row) || CapitalSentenceService.condemned(server, row.offender())) return refuse(actor);
        var name = actor.getGameProfile().getName();
        if (filing) {
            if (!who.equals(row.offender())) return refuse(actor);
            request = new CasePetition(UUID.randomUUID(), id, who, row.sentenceId(), row.resolutionRevision(), now,
                    verb.equals("appeal") ? Resolution.DISMISSED : Resolution.PARDONED, reason);
            if (!cases.file(request, now)) return refuse(actor);
        } else {
            if (!request.current(row, now) || (verb.equals("withdraw") ? !who.equals(request.petitioner())
                    : !reviewer(actor, row) || !request.canReview(row, now, who))) return refuse(actor);
            if (verb.equals("grant")) {
                var outcome = request.relief() == Resolution.DISMISSED
                        ? CaseLifecycleService.grantAppeal(server, row.id(), who, name, reason)
                        : CaseLifecycleService.resolve(server, row.id(), request.relief(), who.toString(), name, reason);
                if (outcome.affected() != 1) return refuse(actor);
            }
        }
        var entry = cases.recordAudit(now, Instant.now().getEpochSecond(), who.toString(), name,
                "petition_" + verb, CaseManagementStore.scopeKeyOf(row.community()), List.of(row.id()), 1, 0, 0, 0, 0, reason);
        if (!filing && !cases.decide(request, entry)) return refuse(actor);
        var notice = text("result", row.id().toString(), text(verb), reason);
        actor.sendSystemMessage(notice);
        if (!filing && !who.equals(row.offender()))
            dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, row.offender(), request.id(),
                    verb, now + 7L * 24000, false);
        var owner = server.getPlayerList().getPlayer(row.offender());
        if (owner != null && owner != actor) owner.sendSystemMessage(notice);
        return 1;
    }
}
