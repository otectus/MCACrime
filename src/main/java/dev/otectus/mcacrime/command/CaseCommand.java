package dev.otectus.mcacrime.command;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.detect.CrimeCommunityResolver;
import dev.otectus.mcacrime.enforcement.Jurisdictions;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.ledger.CaseAttributionService;
import dev.otectus.mcacrime.ledger.CaseAuditEntry;
import dev.otectus.mcacrime.ledger.CaseLifecycleService;
import dev.otectus.mcacrime.ledger.CaseManagementStore;
import dev.otectus.mcacrime.ledger.CaseMetadata;
import dev.otectus.mcacrime.ledger.CaseRepairService;
import dev.otectus.mcacrime.ledger.CaseTransitions;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.ledger.SentenceShare;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.util.PlayerIdentity;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Administrative case-management commands under {@code /crime cases} (0.9.7).
 */
public final class CaseCommand {

    private static final int PAGE_SIZE = 10;

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_CASES = (ctx, builder) -> {
        MinecraftServer server = ctx.getSource().getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        List<String> suggestions = new ArrayList<>();
        List<CrimeRecord> all = data.allRecords();
        for (int i = all.size() - 1; i >= 0 && suggestions.size() < 40; i--) {
            CrimeRecord r = all.get(i);
            CaseMetadata m = cases.metadata(r.id());
            if (m != null) {
                suggestions.add(m.shortRef());
            }
            suggestions.add(r.id().toString().substring(0, 8));
        }
        return SharedSuggestionProvider.suggest(suggestions, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_SCOPES = (ctx, builder) -> {
        MinecraftServer server = ctx.getSource().getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        Set<String> choices = new LinkedHashSet<>();
        choices.add(CaseMetadata.WILDERNESS_SCOPE);
        for (CrimeRecord r : data.allRecords()) {
            CaseMetadata m = cases.metadata(r.id());
            choices.add(m != null ? m.scopeKey() : CaseManagementStore.scopeKeyOf(r.community()));
            r.communityKey().ifPresent(k -> {
                McaCompat.getVillageName(server.getLevel(net.minecraft.resources.ResourceKey.create(
                        net.minecraft.core.registries.Registries.DIMENSION, k.dimension())), k.villageId())
                        .ifPresent(name -> choices.add(quoteIfNeeded(name)));
            });
        }
        return SharedSuggestionProvider.suggest(choices, builder);
    };

    public static final SuggestionProvider<CommandSourceStack> SUGGEST_SUSPECTS = (ctx, builder) -> {
        MinecraftServer server = ctx.getSource().getServer();
        Set<String> choices = new LinkedHashSet<>(server.getPlayerList().getPlayerNamesArray().length);
        for (String name : server.getPlayerList().getPlayerNamesArray()) {
            choices.add(name);
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        for (CrimeRecord r : data.allRecords()) {
            CaseMetadata m = cases.metadata(r.id());
            if (m != null && !m.offenderNameSnapshot().isBlank() && choices.size() < 60) {
                choices.add(quoteIfNeeded(m.offenderNameSnapshot()));
            }
        }
        return SharedSuggestionProvider.suggest(choices, builder);
    };

    private CaseCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = Commands.literal("cases").requires(src -> src.hasPermission(2));

        // list / list page <n> / list all [page] / list village <v> [all] [page] / list <village>
        root.then(Commands.literal("list")
                .executes(ctx -> list(ctx, null, false, 1))
                .then(Commands.literal("page")
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> list(ctx, null, false, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("all")
                        .executes(ctx -> list(ctx, null, true, 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> list(ctx, null, true, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("village")
                        .then(Commands.argument("village", StringArgumentType.string())
                                .suggests(SUGGEST_SCOPES)
                                .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"), false, 1))
                                .then(Commands.literal("all")
                                        .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"), true, 1))
                                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                                .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"),
                                                        true, IntegerArgumentType.getInteger(ctx, "page")))))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"),
                                                false, IntegerArgumentType.getInteger(ctx, "page"))))))
                .then(Commands.argument("village", StringArgumentType.string())
                        .suggests(SUGGEST_SCOPES)
                        .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"), false, 1))
                        .then(Commands.literal("all")
                                .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"), true, 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "village"),
                                                true, IntegerArgumentType.getInteger(ctx, "page")))))));

        // inspect <case>
        root.then(Commands.literal("inspect")
                .then(Commands.argument("case", StringArgumentType.word())
                        .suggests(SUGGEST_CASES)
                        .executes(CaseCommand::inspect)));

        // dismiss <case> [options] OR dismiss suspect <entity> [options]
        root.then(Commands.literal("dismiss")
                .then(Commands.literal("suspect")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("entity", StringArgumentType.string())
                                .suggests(SUGGEST_SUSPECTS)
                                .executes(ctx -> dismissSuspect(ctx, ""))
                                .then(Commands.argument("options", StringArgumentType.greedyString())
                                        .executes(ctx -> dismissSuspect(ctx,
                                                StringArgumentType.getString(ctx, "options"))))))
                .then(Commands.argument("case", StringArgumentType.word())
                        .suggests(SUGGEST_CASES)
                        .executes(ctx -> dismissOne(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> dismissOne(ctx, StringArgumentType.getString(ctx, "options"))))));

        // clear <village> [options] | clear all [options]
        root.then(Commands.literal("clear")
                .requires(src -> src.hasPermission(3))
                .then(Commands.literal("all")
                        .executes(ctx -> clearGlobal(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> clearGlobal(ctx, StringArgumentType.getString(ctx, "options")))))
                .then(Commands.argument("village", StringArgumentType.string())
                        .suggests(SUGGEST_SCOPES)
                        .executes(ctx -> clearVillage(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> clearVillage(ctx, StringArgumentType.getString(ctx, "options"))))));

        // resolve <case> <resolution> [reason]
        var resolveCase = Commands.argument("case", StringArgumentType.word()).suggests(SUGGEST_CASES);
        for (Resolution target : Resolution.values()) {
            resolveCase.then(Commands.literal(target.name().toLowerCase(Locale.ROOT))
                    .executes(ctx -> resolve(ctx, target, ""))
                    .then(Commands.argument("reason", StringArgumentType.greedyString())
                            .executes(ctx -> resolve(ctx, target, StringArgumentType.getString(ctx, "reason")))));
        }
        root.then(Commands.literal("resolve").then(resolveCase));

        // reopen <case> [options]
        root.then(Commands.literal("reopen")
                .then(Commands.argument("case", StringArgumentType.word())
                        .suggests(SUGGEST_CASES)
                        .executes(ctx -> reopen(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> reopen(ctx, StringArgumentType.getString(ctx, "options"))))));

        // stats [village]
        root.then(Commands.literal("stats")
                .executes(ctx -> stats(ctx, null))
                .then(Commands.argument("village", StringArgumentType.string())
                        .suggests(SUGGEST_SCOPES)
                        .executes(ctx -> stats(ctx, StringArgumentType.getString(ctx, "village")))));

        // repair [diagnose [village] | apply [options]]
        root.then(Commands.literal("repair")
                .executes(ctx -> repairDiagnose(ctx, null))
                .then(Commands.literal("diagnose")
                        .executes(ctx -> repairDiagnose(ctx, null))
                        .then(Commands.argument("village", StringArgumentType.string())
                                .suggests(SUGGEST_SCOPES)
                                .executes(ctx -> repairDiagnose(ctx, StringArgumentType.getString(ctx, "village")))))
                .then(Commands.literal("apply")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> repairApply(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> repairApply(ctx, StringArgumentType.getString(ctx, "options"))))));

        // purge <case> [options] (explicit protected permanent delete for terminal cases only)
        root.then(Commands.literal("purge")
                .requires(src -> src.hasPermission(3))
                .then(Commands.argument("case", StringArgumentType.word())
                        .suggests(SUGGEST_CASES)
                        .executes(ctx -> purge(ctx, ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> purge(ctx, StringArgumentType.getString(ctx, "options"))))));

        return root;
    }

    // --- command handlers ----------------------------------------------------------------------------------------

    private static int list(CommandContext<CommandSourceStack> ctx, @Nullable String villageArg,
                            boolean includeHistory, int page) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);

        String scopeFilter = null;
        if (villageArg != null && !villageArg.isBlank()) {
            ScopeLookup lookup = resolveScope(src, data, villageArg);
            if (!lookup.ok()) {
                fail(src, lookup.error());
                return 0;
            }
            scopeFilter = lookup.scopeKey();
        }

        List<CrimeRecord> source = includeHistory ? data.allRecords()
                : (scopeFilter != null ? data.activeRecordsInScope(scopeFilter) : data.allActiveRecords());
        List<CrimeRecord> filtered = new ArrayList<>();
        for (int i = source.size() - 1; i >= 0; i--) {
            CrimeRecord r = source.get(i);
            CaseMetadata m = cases.metadata(r.id());
            String s = m != null ? m.scopeKey() : CaseManagementStore.scopeKeyOf(r.community());
            if (scopeFilter != null && !scopeFilter.equals(s)) {
                continue;
            }
            if (!includeHistory && !r.actionable()) {
                continue;
            }
            filtered.add(r);
        }

        int total = filtered.size();
        int pageCount = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int clampedPage = Math.max(1, Math.min(page, pageCount));
        String scopeLabel = scopeFilter == null ? "all" : scopeFilter;
        say(src, String.format(Locale.ROOT, "Cases (%s, scope=%s): %d match(es) - page %d/%d",
                includeHistory ? "all" : "active", scopeLabel, total, clampedPage, pageCount), ChatFormatting.GOLD);
        if (filtered.isEmpty()) {
            say(src, "No matching cases.", ChatFormatting.GRAY);
            return 0;
        }
        int start = (clampedPage - 1) * PAGE_SIZE;
        int end = Math.min(total, start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            CrimeRecord r = filtered.get(i);
            CaseMetadata m = cases.metadata(r.id());
            String ref = m != null ? m.shortRef() : r.id().toString().substring(0, 8);
            String attr = m == null ? "?" : m.attribution().id();
            String off = resolveSuspectLabel(server, r.offender(), m);
            say(src, String.format(Locale.ROOT, " [%s] %s | %s (%s) | suspect=%s | id=%s",
                    ref, r.type().getPath(), r.resolution().name(), attr, off, r.id().toString().substring(0, 8)),
                    r.actionable() ? ChatFormatting.YELLOW : ChatFormatting.GRAY);
        }
        return end - start;
    }

    private static int inspect(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        String arg = StringArgumentType.getString(ctx, "case");
        CaseLookup lookup = resolveCase(src, data, cases, arg);
        if (!lookup.ok()) {
            fail(src, lookup.error());
            return 0;
        }
        CrimeRecord r = lookup.record();
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, r, null, null, null, null);
        Component place = r.communityKey().map(k -> Jurisdictions.label(server, k))
                .orElse(Component.translatable("gui.mcacrime.jurisdiction.wilderness"));
        say(src, "=== Case " + meta.shortRef() + " (" + r.id() + ") ===", ChatFormatting.GOLD);
        say(src, "Jurisdiction: " + place.getString() + " [" + meta.scopeKey() + "]", ChatFormatting.WHITE);
        say(src, "Offense: " + r.type() + " | Resolution: " + r.resolution()
                + " (rev " + r.resolutionRevision() + ")" + " | Committed tick: " + r.timeCommitted(), ChatFormatting.WHITE);
        say(src, "Attribution: " + meta.attribution().id()
                + (meta.investigationClosed() ? " | INVESTIGATION_CLOSED" : "")
                + (meta.archived() ? " | ARCHIVED" : "")
                + (meta.postClosureEvidenceFlag() ? " | POST_CLOSURE_EVIDENCE" : ""), ChatFormatting.AQUA);
        say(src, "Suspect: " + resolveSuspectLabel(server, r.offender(), meta)
                + " [" + r.offender() + "] (" + r.context().getOrDefault("offender_kind", "unknown") + ")",
                ChatFormatting.WHITE);
        if (r.victim() != null || !meta.victimNameSnapshot().isBlank()) {
            say(src, "Victim: " + (!meta.victimNameSnapshot().isBlank() ? meta.victimNameSnapshot() : r.victim()),
                    ChatFormatting.WHITE);
        }
        if (!meta.landmarkHint().isBlank()) {
            say(src, "Landmark: " + meta.landmarkHint(), ChatFormatting.GRAY);
        }
        say(src, "Metrics: heat=" + r.heatGenerated() + ", fine=" + r.fineAmount()
                + ", priorServedCredit=" + meta.priorServedTicksCredit()
                + ", priorFineCredit=" + meta.priorFinePaidCredit(), ChatFormatting.WHITE);

        // Enforcement links
        CustodyRecord custody = data.getCustody(r.offender());
        Warrant warrant = data.warrant(r.offender());
        int evCount = data.store(EvidenceStore.class).forCase(r.id()).size();
        int repCount = data.reportsForIncident(r.id()).size();
        UUID sentence = r.sentenceId() != null ? r.sentenceId() : r.settledSentence().orElse(null);
        SentenceShare share = sentence == null ? null : cases.sentenceShare(sentence);
        say(src, String.format(Locale.ROOT, "Links: sentence=%s%s | custody=%s | permJail=%s | warrantOpen=%s | reports=%d | evidence=%d",
                sentence == null ? "none" : sentence.toString().substring(0, 8)
                        + (r.sentenceId() == null ? " (ended)" : ""),
                share == null ? "" : " (share=" + share.shareFor(r.id()) + "t)",
                custody == null ? "none" : (custody.isLawful() ? "lawful" : "unlawful"),
                PermanentJails.holds(server, r.offender()),
                warrant != null && warrant.open(),
                repCount, evCount), ChatFormatting.GRAY);

        if (custody != null && custody.isLawful()) {
            var online = server.getPlayerList().getPlayer(r.offender());
            long left = online == null ? custody.getRemainingJailTicks()
                    : dev.otectus.mcacrime.jail.JailService.remainingTicks(online);
            say(src, String.format(Locale.ROOT, "Custody: held by=%s | sentence=%s | remaining=%dt%s",
                    custody.getOwner().type(), custody.getSentenceId() == null ? "none"
                            : custody.getSentenceId().toString().substring(0, 8), left,
                    custody.isInRecovery() ? " | PAUSED: " + custody.getRecoveryReason() : ""),
                    custody.isInRecovery() ? ChatFormatting.YELLOW : ChatFormatting.GRAY);
        }

        if (!r.resolutionHistory().isEmpty()) {
            say(src, "History:", ChatFormatting.YELLOW);
            for (var step : r.resolutionHistory()) {
                say(src, "  r" + step.revision() + " -> " + step.resolution()
                        + " via " + step.source() + " @" + step.gameTime(), ChatFormatting.GRAY);
            }
        }
        List<CaseAuditEntry> audits = cases.auditForCase(r.id(), 5);
        if (!audits.isEmpty()) {
            say(src, "Recent Admin Audits:", ChatFormatting.YELLOW);
            for (CaseAuditEntry a : audits) {
                say(src, "  #" + a.auditId() + " " + a.operation() + " by " + a.actorName()
                        + " (" + a.reason() + ")", ChatFormatting.GRAY);
            }
        }
        for (CaseRepairService.Finding f : CaseRepairService.diagnoseCase(server, r)) {
            say(src, " [!] " + f.category().id() + ": " + f.detail(), ChatFormatting.RED);
        }
        return 1;
    }

    private static int dismissOne(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseLookup lookup = resolveCase(src, data, cases, StringArgumentType.getString(ctx, "case"));
        if (!lookup.ok()) {
            fail(src, lookup.error());
            return 0;
        }
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.dismiss(
                server, lookup.record().id(), actorKey(src), src.getTextName(), opts.reason, opts.dryRun);
        reportOutcome(src, outcome);
        return outcome.ok() ? Math.max(1, outcome.affected()) : 0;
    }

    private static int dismissSuspect(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);

        SuspectLookup suspect = resolveSuspect(src, data, cases, StringArgumentType.getString(ctx, "entity"));
        if (!suspect.ok()) {
            fail(src, suspect.error());
            return 0;
        }
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        String scopeFilter = null;
        if (opts.scopeArg != null) {
            ScopeLookup sl = resolveScope(src, data, opts.scopeArg);
            if (!sl.ok()) {
                fail(src, sl.error());
                return 0;
            }
            scopeFilter = sl.scopeKey();
        }

        List<UUID> targets = new ArrayList<>();
        for (CrimeRecord r : data.actionableFor(suspect.uuid())) {
            CaseMetadata m = cases.metadata(r.id());
            String s = m != null ? m.scopeKey() : CaseManagementStore.scopeKeyOf(r.community());
            if (scopeFilter == null || scopeFilter.equals(s)) {
                targets.add(r.id());
            }
        }
        String opScope = (scopeFilter == null ? "global" : scopeFilter) + ":" + suspect.uuid();
        if (targets.isEmpty()) {
            say(src, "No active cases match suspect " + suspect.label() + " in scope "
                    + (scopeFilter == null ? "global" : scopeFilter) + ".", ChatFormatting.GRAY);
            return 0;
        }
        if (opts.confirmToken == null) {
            CaseLifecycleService.Outcome preview = CaseLifecycleService.dismissMany(
                    server, targets, opScope, "dismiss_suspect", actorKey(src), src.getTextName(), opts.reason, true);
            AdminConfirmationService.PendingToken tok = AdminConfirmationService.issue(
                    actorKey(src), "dismiss_suspect", opScope, targets, confirmTtl());
            printPreview(src, "dismiss suspect " + suspect.label()
                            + (scopeFilter == null ? "" : " " + scopeFilter),
                    preview, tok,
                    "/crime cases dismiss suspect " + quoteIfNeeded(suspect.uuid().toString())
                            + (scopeFilter == null ? "" : " scope=" + scopeFilter)
                            + " --confirm " + tok.token());
            return 1;
        }
        AdminConfirmationService.CheckResult check = AdminConfirmationService.consume(
                actorKey(src), opts.confirmToken, "dismiss_suspect", opScope, targets);
        if (!check.ok()) {
            fail(src, explainConfirmationFailure(check));
            return 0;
        }
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.dismissMany(
                server, targets, opScope, "dismiss_suspect", actorKey(src), src.getTextName(), opts.reason, false);
        reportOutcome(src, outcome);
        return outcome.affected();
    }

    private static int clearVillage(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        ScopeLookup sl = resolveScope(src, data, StringArgumentType.getString(ctx, "village"));
        if (!sl.ok()) {
            fail(src, sl.error());
            return 0;
        }
        String scope = sl.scopeKey();
        List<UUID> targets = data.activeRecordsInScope(scope).stream().map(CrimeRecord::id).toList();
        return executeBulkClear(src, server, targets, scope, "clear_village", rawOptions,
                "/crime cases clear " + quoteIfNeeded(scope));
    }

    private static int clearGlobal(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        List<UUID> targets = data.allActiveRecords().stream().map(CrimeRecord::id).toList();
        return executeBulkClear(src, server, targets, "global", "clear_all", rawOptions,
                "/crime cases clear all");
    }

    private static int executeBulkClear(CommandSourceStack src, MinecraftServer server,
                                        List<UUID> targets, String scope, String operation,
                                        String rawOptions, String cmdPrefix) {
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        if (targets.isEmpty()) {
            say(src, "No active cases to clear in scope '" + scope + "'.", ChatFormatting.GRAY);
            return 0;
        }
        if (opts.confirmToken == null) {
            CaseLifecycleService.Outcome preview = CaseLifecycleService.dismissMany(
                    server, targets, scope, operation, actorKey(src), src.getTextName(), opts.reason, true);
            AdminConfirmationService.PendingToken tok = AdminConfirmationService.issue(
                    actorKey(src), operation, scope, targets, confirmTtl());
            printPreview(src, operation + " (" + scope + ")", preview, tok,
                    cmdPrefix + " --confirm " + tok.token());
            return 1;
        }
        AdminConfirmationService.CheckResult check = AdminConfirmationService.consume(
                actorKey(src), opts.confirmToken, operation, scope, targets);
        if (!check.ok()) {
            fail(src, explainConfirmationFailure(check));
            return 0;
        }
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.dismissMany(
                server, targets, scope, operation, actorKey(src), src.getTextName(), opts.reason, false);
        reportOutcome(src, outcome);
        return outcome.affected();
    }

    private static int resolve(CommandContext<CommandSourceStack> ctx, Resolution target, String reason) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseLookup lookup = resolveCase(src, data, cases, StringArgumentType.getString(ctx, "case"));
        if (!lookup.ok()) {
            fail(src, lookup.error());
            return 0;
        }
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.resolve(
                server, lookup.record().id(), target, actorKey(src), src.getTextName(), reason);
        reportOutcome(src, outcome);
        return outcome.ok() ? 1 : 0;
    }

    private static int reopen(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseLookup lookup = resolveCase(src, data, cases, StringArgumentType.getString(ctx, "case"));
        if (!lookup.ok()) {
            fail(src, lookup.error());
            return 0;
        }
        CrimeRecord r = lookup.record();
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        boolean requiresForce = r.resolution() == Resolution.SERVED
                || r.resolution() == Resolution.FINED
                || r.resolution() == Resolution.DECEASED;
        if (requiresForce && (!opts.force || !src.hasPermission(3))) {
            fail(src, "Reopening a " + r.resolution()
                    + " case requires perm level 3, --force, and confirmation. Prior served/paid credit will be preserved.");
            return 0;
        }
        if (requiresForce) {
            List<UUID> targets = List.of(r.id());
            if (opts.confirmToken == null) {
                AdminConfirmationService.PendingToken tok = AdminConfirmationService.issue(
                        actorKey(src), "reopen_force", r.id().toString(), targets, confirmTtl());
                say(src, "[Preview] Force-reopening " + r.id().toString().substring(0, 8)
                        + " credits prior served=" + r.jailTicks() + "t / fine=" + r.fineAmount()
                        + ". Confirm with: /crime cases reopen " + r.id().toString().substring(0, 8)
                        + " --force --confirm " + tok.token(), ChatFormatting.YELLOW);
                return 1;
            }
            AdminConfirmationService.CheckResult check = AdminConfirmationService.consume(
                    actorKey(src), opts.confirmToken, "reopen_force", r.id().toString(), targets);
            if (!check.ok()) {
                fail(src, explainConfirmationFailure(check));
                return 0;
            }
        }
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.reopen(
                server, r.id(), actorKey(src), src.getTextName(), opts.reason, opts.force);
        reportOutcome(src, outcome);
        return outcome.ok() ? 1 : 0;
    }

    private static int stats(CommandContext<CommandSourceStack> ctx, @Nullable String villageArg) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        String scopeFilter = null;
        if (villageArg != null && !villageArg.isBlank()) {
            ScopeLookup sl = resolveScope(src, data, villageArg);
            if (!sl.ok()) {
                fail(src, sl.error());
                return 0;
            }
            scopeFilter = sl.scopeKey();
        }
        int active = 0, unidentified = 0, identified = 0, escaped = 0, jailed = 0;
        int terminal = 0, dismissed = 0, archived = 0, closedLeads = 0;
        for (CrimeRecord r : data.allRecords()) {
            CaseMetadata m = cases.metadata(r.id());
            String s = m != null ? m.scopeKey() : CaseManagementStore.scopeKeyOf(r.community());
            if (scopeFilter != null && !scopeFilter.equals(s)) {
                continue;
            }
            if (r.actionable()) {
                active++;
                if (m == null || !m.publiclyIdentified()) {
                    unidentified++;
                } else {
                    identified++;
                }
                if (m != null && m.investigationClosed()) {
                    closedLeads++;
                }
                if (r.resolution() == Resolution.ESCAPED) {
                    escaped++;
                }
                CustodyRecord c = data.getCustody(r.offender());
                if (c != null && c.isLawful() && r.sentenceId() != null && r.sentenceId().equals(c.getSentenceId())) {
                    jailed++;
                }
            } else {
                terminal++;
                if (r.resolution() == Resolution.DISMISSED) {
                    dismissed++;
                }
                if (m != null && m.archived()) {
                    archived++;
                }
            }
        }
        say(src, "Case Stats (scope=" + (scopeFilter == null ? "global" : scopeFilter)
                + ", worldRev=" + cases.worldCaseRevision() + "):", ChatFormatting.GOLD);
        say(src, String.format(Locale.ROOT,
                " Active=%d (identified=%d, unidentified=%d, closedLeads=%d, escaped=%d, jailed=%d)",
                active, identified, unidentified, closedLeads, escaped, jailed), ChatFormatting.YELLOW);
        say(src, String.format(Locale.ROOT,
                " Historical=%d (dismissed=%d, archived=%d) | PendingReconciles=%d | Audits=%d",
                terminal, dismissed, archived, cases.pendingReconcileCount(), cases.recentAudit(512).size()),
                ChatFormatting.GRAY);
        return 1;
    }

    private static int repairDiagnose(CommandContext<CommandSourceStack> ctx, @Nullable String villageArg) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        String scopeFilter = null;
        if (villageArg != null && !villageArg.isBlank()) {
            ScopeLookup sl = resolveScope(src, data, villageArg);
            if (!sl.ok()) {
                fail(src, sl.error());
                return 0;
            }
            scopeFilter = sl.scopeKey();
        }
        CaseRepairService.DiagnosticReport report = CaseRepairService.diagnose(server, scopeFilter);
        say(src, String.format(Locale.ROOT,
                "Repair Diagnose (scope=%s): %d finding(s) (%d safe, %d manual), %d unloaded entity skip(s)",
                scopeFilter == null ? "global" : scopeFilter, report.totalCount(), report.safeCount(),
                report.totalCount() - report.safeCount(), report.unloadedEntitiesSkipped()), ChatFormatting.GOLD);
        // Totals first: a list that stops at fifteen says nothing about what the rest are.
        for (CaseRepairService.Category c : CaseRepairService.Category.values()) {
            int count = report.counts().getOrDefault(c, 0);
            if (count > 0) {
                say(src, String.format(Locale.ROOT, " %s: %d (%s)", c.id(), count, c.safe() ? "safe" : "manual"),
                        c.safe() ? ChatFormatting.YELLOW : ChatFormatting.RED);
            }
        }
        if (scopeFilter != null) {
            say(src, " " + unscopedNote(CaseRepairService.globalOnly()), ChatFormatting.GRAY);
        }
        // The ones somebody has to decide about come first, so the backlog cannot push them off the end.
        List<CaseRepairService.Finding> ordered = new ArrayList<>(report.findings());
        ordered.sort(java.util.Comparator.comparing(CaseRepairService.Finding::autoFixable));
        for (CaseRepairService.Finding f : ordered.subList(0, Math.min(15, ordered.size()))) {
            say(src, String.format(Locale.ROOT, " [%s] %s (%s): %s",
                    f.autoFixable() ? "SAFE" : "MANUAL", f.category().id(), f.scopeKey(), f.detail()),
                    f.autoFixable() ? ChatFormatting.YELLOW : ChatFormatting.RED);
        }
        if (ordered.size() > 15) {
            say(src, " ... (" + (ordered.size() - 15) + " more)", ChatFormatting.GRAY);
        }
        return report.totalCount();
    }

    private static String unscopedNote(Set<CaseRepairService.Category> categories) {
        return "Not examined under a village scope: " + String.join(", ",
                categories.stream().map(CaseRepairService.Category::id).toList()) + ". Leave the scope out to include them.";
    }

    private static int repairApply(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        Set<CaseRepairService.Category> selected = EnumSet.noneOf(CaseRepairService.Category.class);
        for (String token : opts.categories) {
            CaseRepairService.Category c = CaseRepairService.Category.parse(token);
            if (c == null || !c.safe()) {
                fail(src, "'" + token + "' is reported for manual review and cannot be repaired automatically. Repairable: "
                        + repairable() + ".");
                return 0;
            }
            selected.add(c);
        }
        // A word nobody recognised used to be ignored, which left no category named and repaired all of them.
        if (!opts.reason.isBlank()) {
            fail(src, "Unknown repair option '" + opts.reason + "'. Usage: /crime cases repair apply [" + repairable()
                    + "] [scope=<village>] [--confirm <token>]");
            return 0;
        }
        if (selected.isEmpty()) {
            selected.addAll(CaseRepairService.Category.allSafe());
        }
        String scopeFilter = null;
        if (opts.scopeArg != null) {
            ScopeLookup sl = resolveScope(src, CrimeWorldData.get(server), opts.scopeArg);
            if (!sl.ok()) {
                fail(src, sl.error());
                return 0;
            }
            scopeFilter = sl.scopeKey();
            Set<CaseRepairService.Category> unseen = CaseRepairService.globalOnly();
            unseen.retainAll(selected);
            if (!unseen.isEmpty() && !opts.categories.isEmpty()) {
                fail(src, unscopedNote(unseen));
                return 0;
            }
        }
        String scopeLabel = scopeFilter == null ? "global" : scopeFilter;
        String categories = String.join(" ", selected.stream().map(CaseRepairService.Category::id).toList());
        CaseRepairService.DiagnosticReport diag = CaseRepairService.diagnose(server, scopeFilter);
        List<UUID> targets = diag.findings().stream()
                .filter(f -> f.autoFixable() && selected.contains(f.category()) && f.targetId() != null)
                .map(CaseRepairService.Finding::targetId)
                .toList();
        if (targets.isEmpty()) {
            say(src, "No matching safe repairs needed (scope=" + scopeLabel + ", " + categories + ").",
                    ChatFormatting.GRAY);
            return 0;
        }
        String operation = "repair_apply:" + categories;
        if (opts.confirmToken == null) {
            AdminConfirmationService.PendingToken tok = AdminConfirmationService.issue(
                    actorKey(src), operation, scopeLabel, targets, confirmTtl());
            StringBuilder split = new StringBuilder();
            for (CaseRepairService.Category c : selected) {
                int count = diag.counts().getOrDefault(c, 0);
                if (count > 0) {
                    split.append(split.isEmpty() ? "" : ", ").append(c.id()).append('=').append(count);
                }
            }
            say(src, String.format(Locale.ROOT, "[Preview] %d safe repair(s) ready (scope=%s): %s. Nothing has changed yet.",
                    targets.size(), scopeLabel, split), ChatFormatting.YELLOW);
            // The whole command, so what is confirmed is what was previewed.
            say(src, "Confirm within " + confirmTtl() + "s with: /crime cases repair apply "
                    + (opts.categories.isEmpty() ? "" : categories + " ")
                    + (scopeFilter == null ? "" : "scope=" + quoteIfNeeded(scopeFilter) + " ")
                    + "--confirm " + tok.token(), ChatFormatting.GOLD);
            return 1;
        }
        AdminConfirmationService.CheckResult check = AdminConfirmationService.consume(
                actorKey(src), opts.confirmToken, operation, scopeLabel, targets);
        if (!check.ok()) {
            fail(src, explainConfirmationFailure(check));
            return 0;
        }
        CaseRepairService.ApplyOutcome outcome = CaseRepairService.applySafe(
                server, diag, selected, scopeFilter, actorKey(src), src.getTextName());
        say(src, outcome.message(), outcome.ok() ? ChatFormatting.GREEN : ChatFormatting.RED);
        return outcome.fixed();
    }

    private static String repairable() {
        return String.join(" ", CaseRepairService.Category.allSafe().stream().map(CaseRepairService.Category::id).toList());
    }

    private static int purge(CommandContext<CommandSourceStack> ctx, String rawOptions) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseLookup lookup = resolveCase(src, data, cases, StringArgumentType.getString(ctx, "case"));
        if (!lookup.ok()) {
            fail(src, lookup.error());
            return 0;
        }
        CrimeRecord r = lookup.record();
        if (r.actionable()) {
            fail(src, "Cannot permanently purge an active case; dismiss or resolve it first.");
            return 0;
        }
        ParsedOptions opts = ParsedOptions.parse(rawOptions);
        List<UUID> targets = List.of(r.id());
        if (opts.confirmToken == null) {
            AdminConfirmationService.PendingToken tok = AdminConfirmationService.issue(
                    actorKey(src), "purge", r.id().toString(), targets, confirmTtl());
            say(src, "[Preview] Permanent purge of closed case " + r.id()
                    + ". History will be deleted permanently. Confirm with: /crime cases purge "
                    + r.id() + " --confirm " + tok.token(), ChatFormatting.RED);
            return 1;
        }
        AdminConfirmationService.CheckResult check = AdminConfirmationService.consume(
                actorKey(src), opts.confirmToken, "purge", r.id().toString(), targets);
        if (!check.ok()) {
            fail(src, explainConfirmationFailure(check));
            return 0;
        }
        CaseLifecycleService.Outcome outcome = CaseLifecycleService.purge(
                server, r.id(), actorKey(src), src.getTextName(), opts.reason);
        reportOutcome(src, outcome);
        return outcome.ok() ? 1 : 0;
    }

    // --- public helpers shared with /crime ledger ----------------------------------------------------------------

    public record SuspectLookup(boolean ok, @Nullable UUID uuid, String label, @Nullable String error) {
    }

    public static SuspectLookup resolveSuspect(CommandSourceStack src, CrimeWorldData data,
                                               CaseManagementStore cases, String token) {
        MinecraftServer server = src.getServer();
        String trimmed = stripQuotes(token);
        if (trimmed.isBlank()) {
            return new SuspectLookup(false, null, "", "Empty suspect identifier.");
        }
        // 1. UUID directly
        try {
            UUID uuid = UUID.fromString(trimmed);
            String snap = resolveSuspectLabel(server, uuid, null);
            return new SuspectLookup(true, uuid, snap.isBlank() ? uuid.toString() : snap, null);
        } catch (IllegalArgumentException ignored) {
        }
        // 2. Online player exact name
        ServerPlayer online = server.getPlayerList().getPlayerByName(trimmed);
        if (online != null) {
            return new SuspectLookup(true, online.getUUID(), online.getGameProfile().getName(), null);
        }
        // 3. Selector (@p, @e[limit=1], etc.)
        if (trimmed.startsWith("@")) {
            try {
                List<? extends Entity> entities = new EntitySelectorParser(new StringReader(trimmed),
                        src.hasPermission(2)).parse().findEntities(src);
                if (entities.isEmpty()) {
                    return new SuspectLookup(false, null, "", "Selector matched no loaded entity: " + trimmed);
                }
                if (entities.size() > 1) {
                    return new SuspectLookup(false, null, "", "Selector matched multiple entities; specify one UUID.");
                }
                Entity e = entities.get(0);
                return new SuspectLookup(true, e.getUUID(), e.getDisplayName().getString(), null);
            } catch (CommandSyntaxException ex) {
                return new SuspectLookup(false, null, "", "Invalid entity selector: " + ex.getMessage());
            }
        }
        // 4. Offline player GameProfileCache exact lookup
        if (server.getProfileCache() != null) {
            Optional<GameProfile> cached = server.getProfileCache().get(trimmed);
            if (cached.isPresent() && cached.get().getId() != null) {
                UUID id = cached.get().getId();
                if (PlayerIdentity.isKnownPlayer(server, id) || !data.recordsForOffender(id).isEmpty()) {
                    return new SuspectLookup(true, id, cached.get().getName(), null);
                }
            }
        }
        // 5. CaseMetadata offenderNameSnapshot / loaded entity name match
        Set<UUID> matches = new LinkedHashSet<>();
        for (CaseMetadata m : cases.allMetadata()) {
            if (!m.offenderNameSnapshot().isBlank() && m.offenderNameSnapshot().equalsIgnoreCase(trimmed)) {
                data.recordById(m.caseId()).ifPresent(rec -> matches.add(rec.offender()));
            }
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            for (Entity e : lvl.getAllEntities()) {
                if (e.getDisplayName().getString().equalsIgnoreCase(trimmed)) {
                    matches.add(e.getUUID());
                }
            }
        }
        if (matches.isEmpty()) {
            return new SuspectLookup(false, null, "", "No suspect matched '" + trimmed + "'. Use a UUID if offline/unloaded.");
        }
        if (matches.size() > 1) {
            return new SuspectLookup(false, null, "", "Ambiguous name '" + trimmed + "' matches UUIDs " + matches + ". Use exact UUID.");
        }
        UUID id = matches.iterator().next();
        return new SuspectLookup(true, id, resolveSuspectLabel(server, id, null), null);
    }

    // --- resolution & parsing helpers ----------------------------------------------------------------------------

    public record CaseLookup(boolean ok, @Nullable CrimeRecord record, @Nullable String error) {
    }

    private static CaseLookup resolveCase(CommandSourceStack src, CrimeWorldData data,
                                          CaseManagementStore cases, String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return new CaseLookup(false, null, "Empty case reference.");
        }
        try {
            UUID full = UUID.fromString(s);
            return data.recordById(full)
                    .map(r -> new CaseLookup(true, r, null))
                    .orElse(new CaseLookup(false, null, "No case found with id " + full));
        } catch (IllegalArgumentException ignored) {
        }
        int hash = s.lastIndexOf('#');
        if (hash >= 0) {
            String left = s.substring(0, hash);
            String numPart = s.substring(hash + 1);
            try {
                int num = Integer.parseInt(numPart);
                if (!left.isEmpty()) {
                    ScopeLookup sl = resolveScope(src, data, left);
                    if (!sl.ok()) {
                        return new CaseLookup(false, null, sl.error());
                    }
                    Optional<UUID> id = cases.findByScopeNumber(sl.scopeKey(), num);
                    return id.flatMap(data::recordById)
                            .map(r -> new CaseLookup(true, r, null))
                            .orElse(new CaseLookup(false, null, "No case #" + num + " in " + sl.scopeKey()));
                }
                return resolveNumberOnly(src, data, cases, num);
            } catch (NumberFormatException ignored) {
            }
        }
        try {
            int num = Integer.parseInt(s);
            if (num > 0) {
                return resolveNumberOnly(src, data, cases, num);
            }
        } catch (NumberFormatException ignored) {
        }
        List<UUID> hex = cases.resolveHexPrefix(s, 6);
        if (hex.isEmpty()) {
            return new CaseLookup(false, null, "No case matched '" + s + "'. Use case #num, scope#num, UUID, or 4+ hex chars.");
        }
        if (hex.size() > 1) {
            return new CaseLookup(false, null, "Ambiguous prefix '" + s + "' matched " + hex.size() + " cases.");
        }
        return data.recordById(hex.get(0))
                .map(r -> new CaseLookup(true, r, null))
                .orElse(new CaseLookup(false, null, "Case index stale for " + hex.get(0)));
    }

    private static CaseLookup resolveNumberOnly(CommandSourceStack src, CrimeWorldData data,
                                                CaseManagementStore cases, int num) {
        if (src.getEntity() != null && src.getLevel() != null) {
            Optional<CrimeCommunityKey> standing = CrimeCommunityResolver.resolve(
                    src.getLevel().dimension().location(),
                    McaCompat.findNearestVillageId(src.getLevel(), src.getEntity().blockPosition(), 96));
            if (standing.isPresent()) {
                Optional<UUID> inLocal = cases.findByScopeNumber(standing.get().asString(), num);
                if (inLocal.isPresent()) {
                    return data.recordById(inLocal.get())
                            .map(r -> new CaseLookup(true, r, null))
                            .orElse(new CaseLookup(false, null, "Case missing for #" + num));
                }
            }
        }
        List<UUID> allMatches = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (CaseMetadata m : cases.allMetadata()) {
            if (m.caseNumber() == num) {
                allMatches.add(m.caseId());
                labels.add(m.shortRef());
            }
        }
        if (allMatches.isEmpty()) {
            return new CaseLookup(false, null, "No case numbered #" + num + ".");
        }
        if (allMatches.size() > 1) {
            return new CaseLookup(false, null, "Ambiguous number #" + num + ": specify " + String.join(", ", labels));
        }
        return data.recordById(allMatches.get(0))
                .map(r -> new CaseLookup(true, r, null))
                .orElse(new CaseLookup(false, null, "Case missing for #" + num));
    }

    private record ScopeLookup(boolean ok, @Nullable String scopeKey, @Nullable String error) {
    }

    private static ScopeLookup resolveScope(CommandSourceStack src, CrimeWorldData data, String raw) {
        String s = stripQuotes(raw);
        if (s.isBlank()) {
            return new ScopeLookup(false, null, "Empty village scope.");
        }
        if (CaseMetadata.WILDERNESS_SCOPE.equalsIgnoreCase(s)) {
            return new ScopeLookup(true, CaseMetadata.WILDERNESS_SCOPE, null);
        }
        Optional<CrimeCommunityKey> parsed = CrimeCommunityKey.tryParse(s);
        if (parsed.isPresent()) {
            return new ScopeLookup(true, parsed.get().asString(), null);
        }
        // Numeric village id
        try {
            int vid = Integer.parseInt(s);
            if (src.getLevel() != null) {
                String local = src.getLevel().dimension().location() + "/" + vid;
                if (!data.activeRecordsInScope(local).isEmpty()
                        || data.store(CaseManagementStore.class).findByScopeNumber(local, 1).isPresent()
                        || McaCompat.getVillageName(src.getLevel(), vid).isPresent()) {
                    return new ScopeLookup(true, local, null);
                }
            }
            Set<String> byVid = new LinkedHashSet<>();
            for (CrimeRecord r : data.allRecords()) {
                r.communityKey().ifPresent(k -> {
                    if (k.villageId() == vid) {
                        byVid.add(k.asString());
                    }
                });
            }
            if (byVid.size() == 1) {
                return new ScopeLookup(true, byVid.iterator().next(), null);
            }
            if (byVid.size() > 1) {
                return new ScopeLookup(false, null, "Village id " + vid + " exists in multiple dimensions: " + byVid);
            }
            return new ScopeLookup(false, null, "No known village id " + vid + ".");
        } catch (NumberFormatException ignored) {
        }
        // Match by village display name
        Map<String, String> matched = new LinkedHashMap<>();
        MinecraftServer server = src.getServer();
        for (CrimeRecord r : data.allRecords()) {
            CrimeCommunityKey k = r.community();
            if (k == null) {
                continue;
            }
            ServerLevel lvl = server.getLevel(net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION, k.dimension()));
            String name = McaCompat.getVillageName(lvl, k.villageId()).orElse("");
            if (!name.isBlank() && name.equalsIgnoreCase(s)) {
                matched.put(k.asString(), name);
            }
        }
        if (matched.isEmpty()) {
            return new ScopeLookup(false, null, "Unknown village or jurisdiction '" + s + "'.");
        }
        if (matched.size() > 1) {
            return new ScopeLookup(false, null, "Ambiguous village name '" + s + "': " + matched.keySet());
        }
        return new ScopeLookup(true, matched.keySet().iterator().next(), null);
    }

    private static final class ParsedOptions {
        boolean dryRun;
        boolean force;
        @Nullable String confirmToken;
        @Nullable String scopeArg;
        final List<String> categories = new ArrayList<>();
        String reason = "";

        static ParsedOptions parse(String raw) {
            ParsedOptions out = new ParsedOptions();
            if (raw == null || raw.isBlank()) {
                return out;
            }
            List<String> tokens = splitShellTokens(raw);
            StringBuilder reasonBuf = new StringBuilder();
            for (int i = 0; i < tokens.size(); i++) {
                String tok = tokens.get(i);
                if ("--dry-run".equalsIgnoreCase(tok) || "dryrun".equalsIgnoreCase(tok)) {
                    out.dryRun = true;
                } else if ("--force".equalsIgnoreCase(tok) || "force".equalsIgnoreCase(tok)) {
                    out.force = true;
                } else if ("--confirm".equalsIgnoreCase(tok) && i + 1 < tokens.size()) {
                    out.confirmToken = tokens.get(++i);
                } else if (tok.toLowerCase(Locale.ROOT).startsWith("scope=")) {
                    out.scopeArg = tok.substring("scope=".length());
                } else if (CaseRepairService.Category.parse(tok) != null) {
                    out.categories.add(tok);
                } else if ("safe".equalsIgnoreCase(tok)) {
                    // Explicit default
                } else {
                    if (reasonBuf.length() > 0) {
                        reasonBuf.append(' ');
                    }
                    reasonBuf.append(tok);
                }
            }
            out.reason = reasonBuf.toString();
            return out;
        }
    }

    private static List<String> splitShellTokens(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (!inQuotes && Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private static void printPreview(CommandSourceStack src, String label, CaseLifecycleService.Outcome preview,
                                     AdminConfirmationService.PendingToken tok, String confirmCmd) {
        say(src, String.format(Locale.ROOT,
                "[Dry Run] %s -> eligible=%d, skipped=%d, wouldRelease=%d, wouldRetainHolds=%d, deferred=%d",
                label, preview.affected(), preview.skipped(), preview.released(),
                preview.retainedHolds(), preview.deferred()), ChatFormatting.YELLOW);
        say(src, String.format(Locale.ROOT,
                "Confirmation token=%s (scope=%s, fingerprint=%s, expiresIn=%ds): run `%s`",
                tok.token(), tok.scope(), tok.selectionFingerprint(), confirmTtl(), confirmCmd),
                ChatFormatting.GOLD);
    }

    private static String explainConfirmationFailure(AdminConfirmationService.CheckResult res) {
        return switch (res.status()) {
            case MISSING_TOKEN -> "Missing confirmation token. Run the command without --confirm first to preview.";
            case EXPIRED -> "Confirmation token expired. Re-run preview to generate a fresh token.";
            case SELECTION_CHANGED -> "Case selection changed since preview. Re-run preview and confirm again.";
            case MISMATCH_OPERATION -> "Token does not match this operation.";
            case MISMATCH_SCOPE -> "Token does not match this jurisdiction scope.";
            case WRONG_TOKEN -> "Incorrect confirmation token.";
            case VALID -> "";
        };
    }

    private static void reportOutcome(CommandSourceStack src, CaseLifecycleService.Outcome outcome) {
        if (!outcome.ok()) {
            src.sendFailure(Component.translatable(outcome.messageKey()));
            return;
        }
        say(src, String.format(Locale.ROOT,
                "Done (%s): affected=%d, skipped=%d, released=%d, retainedHolds=%d, deferred=%d",
                outcome.messageKey(), outcome.affected(), outcome.skipped(), outcome.released(),
                outcome.retainedHolds(), outcome.deferred()), ChatFormatting.GREEN);
    }

    private static String resolveSuspectLabel(MinecraftServer server, UUID offender, @Nullable CaseMetadata meta) {
        String live = CaseAttributionService.resolveDisplayName(server, null, offender);
        if (!live.isBlank()) {
            return live;
        }
        if (meta != null && !meta.offenderNameSnapshot().isBlank()) {
            return meta.offenderNameSnapshot();
        }
        return offender.toString().substring(0, 8);
    }

    private static int confirmTtl() {
        try {
            return McaCrimeConfig.COMMON.casesAdminConfirmationSeconds.get();
        } catch (IllegalStateException ignored) {
            return 60;
        }
    }

    private static String actorKey(CommandSourceStack src) {
        Entity e = src.getEntity();
        return e == null ? "console" : e.getUUID().toString();
    }

    private static String stripQuotes(String s) {
        String t = s == null ? "" : s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static String quoteIfNeeded(String s) {
        return s.indexOf(' ') >= 0 ? "\"" + s + "\"" : s;
    }

    private static void say(CommandSourceStack src, String msg, ChatFormatting color) {
        src.sendSuccess(() -> Component.literal(msg).withStyle(color), false);
    }

    private static void fail(CommandSourceStack src, @Nullable String msg) {
        src.sendFailure(Component.literal(msg == null ? "Operation failed." : msg));
    }
}
