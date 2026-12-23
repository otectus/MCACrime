package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailRescan;
import dev.otectus.mcacrime.facility.JailDeletion;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.SettlementIdentityResolver;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import dev.otectus.mcacrime.facility.PermanentJailStore.View;
import dev.otectus.mcacrime.facility.CrimeFacilityService;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.facility.PrisonDirectory;
import dev.otectus.mcacrime.facility.CellSurvey;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.network.chat.ClickEvent;
import java.util.Arrays;
import java.util.Locale;
import java.util.OptionalInt;

/**
 * The permanent-jail half of {@code /crime facility} (0.8.0 review E2/E3). Reading needs level 2, changing level 3,
 * like the rest of {@code /crime facility}.
 *
 * <pre>
 * /crime facility jails                       each current permanent jail, its cells and how many are free
 * /crime facility policy [policy]             show or set the world's jail provisioning policy
 * /crime facility autocommission [on|off]     show or set whether new villages get a jail on their own
 * /crime facility commission [name]           build (or adopt an MCA prison as) the jail of the village you stand in
 * /crime facility register &lt;from&gt; &lt;to&gt; [name]  register a player-built jail
 * /crime facility retire &lt;id&gt;                stop using a jail; the building is left exactly as it is
 * </pre>
 */
public final class JailFacilityCommand {

    private JailFacilityCommand() {
    }

    /** Adds the subcommands to the existing {@code facility} literal. */
    public static LiteralArgumentBuilder<CommandSourceStack> attach(LiteralArgumentBuilder<CommandSourceStack> facility) {
        return facility
                .then(Commands.literal("transfer").requires(src -> src.hasPermission(3))
                        .then(Commands.literal("cancel").then(Commands.argument("operation", net.minecraft.commands.arguments.UuidArgument.uuid())
                                .executes(ctx -> transfer(ctx, -2))))
                        .then(Commands.argument("origin", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                                .then(Commands.argument("destination", StringArgumentType.word())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                                        .then(Commands.literal("batch").executes(ctx -> transfer(ctx, -1)))
                                        .then(Commands.argument("slot", IntegerArgumentType.integer(0, PermanentJail.MAX_SLOTS - 1))
                                                .executes(ctx -> transfer(ctx, IntegerArgumentType.getInteger(ctx, "slot")))))))
                .then(Commands.literal("migration").requires(src -> src.hasPermission(3))
                        .executes(ctx -> migration(ctx, 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> migration(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("route").requires(src -> src.hasPermission(2)).executes(JailFacilityCommand::route))
                .then(Commands.literal("jails").requires(src -> src.hasPermission(2)).executes(ctx -> list(ctx, View.CURRENT, 1))
                        .then(page("current", View.CURRENT))
                        .then(page("retired", View.RETIRED))
                        .then(page("all", View.ALL)))
                .then(Commands.literal("policy")
                        .requires(src -> src.hasPermission(2))
                        .executes(JailFacilityCommand::showPolicy)
                        .then(Commands.argument("policy", StringArgumentType.word())
                                .requires(src -> src.hasPermission(3))
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(Arrays.stream(
                                        JailProvisioning.values()).map(p -> p.name().toLowerCase(java.util.Locale.ROOT)), b))
                                .executes(JailFacilityCommand::setPolicy)))
                .then(Commands.literal("autocommission")
                        .requires(src -> src.hasPermission(2))
                        .executes(JailFacilityCommand::showAuto)
                        .then(Commands.literal("on").requires(src -> src.hasPermission(3))
                                .executes(ctx -> setAuto(ctx, true)))
                        .then(Commands.literal("off").requires(src -> src.hasPermission(3))
                                .executes(ctx -> setAuto(ctx, false))))
                .then(Commands.literal("commission")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> commission(ctx, ""))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> commission(ctx, StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("register")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> register(ctx, ""))
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(ctx -> register(ctx,
                                                        StringArgumentType.getString(ctx, "name")))))))
                .then(Commands.literal("inspect").requires(src -> src.hasPermission(2)).executes(ctx -> inspect(ctx, null))
                        .then(Commands.literal("here").executes(ctx -> inspect(ctx, "here")))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.ALL), b))
                                .executes(ctx -> inspect(ctx, StringArgumentType.getString(ctx, "id")))))
                .then(Commands.literal("locate").requires(src -> src.hasPermission(2)).then(Commands.argument("id", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                        .executes(JailFacilityCommand::locate)))
                .then(Commands.literal("scan").requires(src -> src.hasPermission(2)).then(Commands.argument("id", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                        .executes(ctx -> rescan(ctx, false, null))))
                .then(Commands.literal("exit")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(exitIds(ctx), b))
                                .then(Commands.literal("show").executes(JailFacilityCommand::exitShow))
                                .then(Commands.literal("set")
                                        .then(Commands.literal("here").executes(JailFacilityCommand::exitSetHere))
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(JailFacilityCommand::exitSetPos)))
                                .then(Commands.literal("reset").executes(JailFacilityCommand::exitReset))))
                .then(Commands.literal("repair").requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                                .executes(ctx -> rescan(ctx, true, null))
                                .then(Commands.literal("confirm").then(Commands.argument("token", StringArgumentType.word())
                                        .executes(ctx -> rescan(ctx, true, StringArgumentType.getString(ctx, "token")))))))
                .then(Commands.literal("priority").requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.ALL), b))
                                .then(Commands.argument("choice", StringArgumentType.word())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(java.util.List.of(
                                                "primary", "secondary", "overflow", "inactive"), b))
                                        .executes(ctx -> intake(ctx, StringArgumentType.getString(ctx, "choice"))))))
                .then(Commands.literal("drain").requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                                .then(Commands.literal("start").executes(ctx -> intake(ctx, "+")))
                                .then(Commands.literal("cancel").executes(ctx -> intake(ctx, "-")))))
                .then(Commands.literal("delete").requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.RETIRED), b))
                                .executes(ctx -> delete(ctx, null))
                                .then(Commands.literal("cancel").executes(ctx -> {
                                    JailDeletion.cancel(ctx.getSource());
                                    return 1;
                                }))
                                .then(Commands.literal("confirm").then(Commands.argument("token", StringArgumentType.word())
                                        .executes(ctx -> delete(ctx, StringArgumentType.getString(ctx, "token")))))))
                .then(Commands.literal("restore").requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.RETIRED), b))
                                .executes(JailFacilityCommand::restore)))
                .then(Commands.literal("retire")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(ctx, View.CURRENT), b))
                                .executes(JailFacilityCommand::retire)))
                .then(Commands.literal("settlements")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> listSettlements(ctx, "all"))
                        .then(Commands.argument("filter", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                        java.util.List.of("all", "pending", "failed", "deferred",
                                                "ready", "excluded", "demolished"), b))
                                .executes(ctx -> listSettlements(ctx, StringArgumentType.getString(ctx, "filter")))))
                .then(Commands.literal("retry")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> retrySettlement(ctx, "here"))
                        .then(Commands.argument("target", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                        java.util.List.of("here", "reevaluate"), b))
                                .executes(ctx -> retrySettlement(ctx, StringArgumentType.getString(ctx, "target")))))
                .then(Commands.literal("backfill")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("preview").executes(JailFacilityCommand::backfillPreview))
                        .then(Commands.literal("status").executes(JailFacilityCommand::backfillStatus))
                        .then(Commands.literal("start").requires(src -> src.hasPermission(3))
                                .executes(JailFacilityCommand::backfillStart))
                        .then(Commands.literal("stop").requires(src -> src.hasPermission(3))
                                .executes(JailFacilityCommand::backfillStop)));
    }

    private static PermanentJailStore store(CommandContext<CommandSourceStack> ctx) {
        return CrimeWorldData.get(ctx.getSource().getServer()).store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
    }

    private static java.util.stream.Stream<String> ids(CommandContext<CommandSourceStack> ctx, View view) {
        return store(ctx).visible(view).stream().map(j -> j.id().toString());
    }

    private static java.util.stream.Stream<String> exitIds(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return store(ctx).visible(View.ALL).stream()
                .filter(jail -> dev.otectus.mcacrime.facility.PrisonReleaseExit.mayInspect(source, jail))
                .map(j -> j.id().toString());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> page(String name, View view) {
        return Commands.literal(name).executes(ctx -> list(ctx, view, 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                        .executes(ctx -> list(ctx, view, IntegerArgumentType.getInteger(ctx, "page"))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> scope(String name, boolean all) {
        return Commands.literal(name).executes(ctx -> combined(ctx, all, 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                        .executes(ctx -> combined(ctx, all, IntegerArgumentType.getInteger(ctx, "page"))));
    }

    static int combined(CommandContext<CommandSourceStack> ctx, boolean all, int requested) {
        var source = ctx.getSource();
        var level = source.getLevel();
        var dim = level.dimension().location();
        var origin = BlockPos.containing(source.getPosition());
        var store = store(ctx);
        var settlement = all ? null : SettlementIdentityResolver.resolveForPosition(level, store, origin).orElse(null);
        int village = all ? -1 : JailCommissioning.villageAt(level, origin)
                .orElse(settlement == null ? -1 : settlement.linkedMcaVillageId());
        if (!all && village < 0 && settlement == null) {
            source.sendFailure(Component.translatable("mcacrime.facility.commission.refused.no_village")
                    .append(" /crime facility list all"));
            return 0;
        }
        var directory = PrisonDirectory.current(CrimeWorldData.get(source.getServer()),
                jail -> all || dim.equals(jail.dimension()) && (village >= 0 && jail.villageId() == village
                        || settlement != null && settlement.id().equals(jail.settlementId())),
                (dimension, pos) -> all || dim.equals(dimension) && local(level, pos, village, settlement));
        var rows = directory.sites();
        int pages = Math.max(1, (rows.size() + 9) / 10);
        int page = Math.min(requested, pages);
        int start = (page - 1) * 10;
        String header = "/crime facility list " + (all ? "all" : "here") + " [" + page + "/" + pages
                + "] (" + rows.size() + ") · /crime facility jails retired (" + directory.retired() + ")";
        source.sendSuccess(() -> Component.literal(header), false);
        for (var site : rows.subList(start, Math.min(start + 10, rows.size()))) {
            int index = 0;
            for (var entry : site.entries()) {
                String prefix = index++ == 0 ? "" : "  ↳ ";
                if (entry instanceof PrisonDirectory.Registered registered) row(ctx, registered.jail());
                else if (entry instanceof PrisonDirectory.Assigned assigned) {
                    var assignment = assigned.assignment();
                    var owner = JailService.resolveLevel(source.getServer(), assignment.ref().dimension());
                    var validation = CrimeFacilityService.validate(owner, assignment);
                    int reserved = CrimeWorldData.get(source.getServer()).cellReservationsFor(assignment.id(),
                            level.getGameTime()).size();
                    source.sendSuccess(() -> Component.literal(prefix + assignment.describe() + " — " + validation.status()
                            + " " + validation.reason() + (assignment.holdsPrisoners()
                            ? " [" + reserved + "/" + assignment.capacity() + "]" : "")), false);
                } else if (entry instanceof PrisonDirectory.Manual manual) {
                    var anchor = manual.anchor();
                    source.sendSuccess(() -> Component.literal(prefix + "/crime jail · " + anchor.dim() + " "
                            + anchor.pos().toShortString()), false);
                } else if (entry instanceof PrisonDirectory.Temporary cell) {
                    source.sendSuccess(() -> Component.literal(prefix).append(Component.translatable(
                            "mcacrime.facility.temporary_entry", cell.dimension().toString(), cell.anchor().toShortString())), false);
                }
            }
        }
        return rows.size();
    }

    private static boolean local(ServerLevel level, BlockPos pos, int village, SettlementRecord settlement) {
        var owner = McaHandles.villageAt(level, pos);
        if (owner.isPresent()) return owner.getAsInt() == village;
        if (settlement != null && settlement.containsXZ(pos, 0)) return true;
        return village >= 0 && McaHandles.nearestVillageId(level, pos, 64).orElse(-1) == village;
    }

    private static int route(CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var route = dev.otectus.mcacrime.facility.PrisonRoute.preview(source.getLevel(),
                BlockPos.containing(source.getPosition()), 5);
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.route.title", route.policy().name()), false);
        int rank = 0;
        for (var step : route.steps()) {
            var label = Component.translatable("mcacrime.facility.route." + step.kind().name().toLowerCase(Locale.ROOT));
            var line = Component.literal(++rank + ". ").append(label);
            if (!step.name().isBlank()) line.append(" · " + step.name());
            if (step.pos() != null) line.append(" · " + step.dimension() + " " + step.pos().toShortString());
            if (step.slot() >= 0) line.append(" #" + step.slot());
            if (!step.loaded()) line.append(Component.translatable("mcacrime.facility.route.unloaded"));
            source.sendSuccess(() -> line, false);
        }
        return route.chosen().pos() == null ? 0 : 1;
    }

    private static int migration(CommandContext<CommandSourceStack> ctx, int requested) {
        var source = ctx.getSource();
        var data = CrimeWorldData.get(source.getServer());
        var store = store(ctx);
        var report = store.migrationReport();
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.migration", report.current(),
                report.retired(), report.legacyCells(), report.unverifiedLinks(), report.orphanedHolds(),
                report.exclusions(), data.quarantineCount(), store.policy().name()), false);
        if (report.exclusionError()) source.sendFailure(Component.translatable("mcacrime.facility.exclusion_error"));
        var rows = store.migrationDetail();
        int pages = Math.max(1, (rows.size() + 9) / 10);
        int page = Math.min(requested, pages);
        if (!rows.isEmpty()) source.sendSuccess(() -> Component.literal(
                "/crime facility migration " + page + " [" + page + "/" + pages + "]"), false);
        for (var row : rows.subList((page - 1) * 10, Math.min(rows.size(), page * 10))) {
            source.sendSuccess(() -> Component.translatable("mcacrime.facility.migration."
                    + row.issue().name().toLowerCase(Locale.ROOT)).append(" · " + row.name() + " " + row.jail()
                    + (row.slot() < 0 ? "" : " #" + row.slot()) + " · " + row.detail()), false);
        }
        return report.current() + report.retired();
    }

    private static int list(CommandContext<CommandSourceStack> ctx, View view, int requested) {
        var store = store(ctx);
        var rows = store.visible(view);
        int pages = Math.max(1, (rows.size() + 9) / 10);
        int page = Math.min(requested, pages);
        int start = (page - 1) * 10;
        int retired = store.visible(View.RETIRED).size();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.jails.header",
                rows.size(), store.policy().name().toLowerCase(Locale.ROOT))
                .append(" [" + page + "/" + pages + "]")
                .append(Component.literal(" · /crime facility jails retired (" + retired + ")")
                        .withStyle(style -> style.withUnderlined(true).withClickEvent(new ClickEvent(
                                ClickEvent.Action.SUGGEST_COMMAND, "/crime facility jails retired")))), false);
        for (var jail : rows.subList(start, Math.min(rows.size(), start + 10))) row(ctx, jail);
        return rows.size();
    }

    private static String village(CommandSourceStack source, PermanentJail jail) {
        var level = JailService.resolveLevel(source.getServer(), jail.dimension());
        if (level == null || jail.villageId() < 0) return Integer.toString(jail.villageId());
        return McaHandles.villageName(level, jail.villageId()).map(name -> name + " (#" + jail.villageId() + ")")
                .orElse(Integer.toString(jail.villageId()));
    }

    private static void row(CommandContext<CommandSourceStack> ctx, PermanentJail jail) {
        var source = ctx.getSource();
        var store = store(ctx);
        var capacity = PermanentJails.capacity(source.getServer(), jail, store);
        int free = store.admitting(jail) ? capacity.available() : 0;
        var id = Component.literal(jail.id().toString().substring(0, 8)).withStyle(style ->
                style.withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD,
                        jail.id().toString())));
        var status = Component.translatable("gui.mcacrime.prison." + capacity.condition(store, jail).toLowerCase(Locale.ROOT))
                .append(" · ").append(Component.translatable("gui.mcacrime.prison."
                        + store.priority(jail.id()).name().toLowerCase(Locale.ROOT)));
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.jails.row", id, jail.name(),
                Component.translatable("gui.mcacrime.prison." + jail.origin().name().toLowerCase(Locale.ROOT)), status,
                jail.dimension().toString(), jail.entrance().toShortString(), village(source, jail),
                free, jail.slots().size()), false);
        var retirement = store(ctx).retirement(jail.id());
        if (retirement != null) source.sendSuccess(() -> Component.translatable("mcacrime.facility.retirement",
                retirement.actorName(), retirement.tick(), retirement.reason()), false);
    }

    private static int transfer(CommandContext<CommandSourceStack> ctx, int selected) throws CommandSyntaxException {
        var actor = ctx.getSource().getPlayerOrException();
        if (selected == -2) {
            var id = net.minecraft.commands.arguments.UuidArgument.getUuid(ctx, "operation");
            if (dev.otectus.mcacrime.facility.PrisonTransfers.cancel(actor, id)) return 1;
        } else {
            var from = resolve(ctx, StringArgumentType.getString(ctx, "origin"));
            var to = resolve(ctx, StringArgumentType.getString(ctx, "destination"));
            if (from == null || to == null) return 0;
            int queued = dev.otectus.mcacrime.facility.PrisonTransfers.queue(actor, from, to, selected);
            if (queued > 0) return queued;
        }
        ctx.getSource().sendFailure(Component.translatable("mcacrime.transfer.refused"));
        return 0;
    }

    private static PermanentJail resolve(CommandContext<CommandSourceStack> ctx, String raw) {
        var matches = store(ctx).matching(raw);
        if (matches.size() != 1) {
            ctx.getSource().sendFailure(Component.translatable(matches.isEmpty()
                    ? "mcacrime.facility.retire.unknown" : "mcacrime.facility.retire.ambiguous", raw));
            return null;
        }
        return matches.get(0);
    }

    static boolean permanentRemovalConflict(CommandContext<CommandSourceStack> ctx, String raw) {
        var source = ctx.getSource();
        if (store(ctx).matching(raw).isEmpty()) return false;
        if (CrimeFacilityService.list(source.getServer(), null).stream().anyMatch(a ->
                a.id().toString().regionMatches(true, 0, raw, 0, raw.length()))) {
            source.sendFailure(Component.translatable("mcacrime.facility.id_collision", raw));
            return true;
        }
        var jail = resolve(ctx, raw);
        if (jail != null && jail.state() == PermanentJail.State.RETIRED && source.hasPermission(3)) {
            source.sendFailure(Component.translatable("mcacrime.facility.remove_retired", jail.name(), raw));
            return true;
        }
        if (jail != null) source.sendFailure(Component.translatable(jail.state() == PermanentJail.State.RETIRED
                ? "mcacrime.facility.already_retired" : "mcacrime.facility.wrong_remove",
                jail.name(), raw, village(source, jail)));
        return true;
    }

    private static int locate(CommandContext<CommandSourceStack> ctx) {
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        row(ctx, jail);
        return 1;
    }

    private static int exitShow(CommandContext<CommandSourceStack> ctx) {
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        var source = ctx.getSource();
        if (!dev.otectus.mcacrime.facility.PrisonReleaseExit.mayInspect(source, jail)) {
            source.sendFailure(Component.translatable("mcacrime.facility.exit.reason.denied"));
            return 0;
        }
        reportExitStatus(source, jail);
        return 1;
    }

    private static int exitSetHere(CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        return exitSet(ctx, BlockPos.containing(source.getPosition()));
    }

    private static int exitSetPos(CommandContext<CommandSourceStack> ctx) {
        return exitSet(ctx, BlockPosArgument.getBlockPos(ctx, "pos"));
    }

    private static int exitSet(CommandContext<CommandSourceStack> ctx, BlockPos feet) {
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        var source = ctx.getSource();
        net.minecraft.server.level.ServerPlayer actor =
                source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player ? player : null;
        var result = dev.otectus.mcacrime.facility.PrisonReleaseExit.set(
                source.getServer(), actor, source.hasPermission(3),
                jail, source.getLevel(), feet);
        if (!result.ok()) {
            source.sendFailure(result.reason().message());
            return 0;
        }
        String label = jail.name().isBlank() ? jail.id().toString().substring(0, 8) : jail.name();
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.exit.set.done",
                label, feet.toShortString()), true);
        return 1;
    }

    private static int exitReset(CommandContext<CommandSourceStack> ctx) {
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        var source = ctx.getSource();
        net.minecraft.server.level.ServerPlayer actor =
                source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player ? player : null;
        var result = dev.otectus.mcacrime.facility.PrisonReleaseExit.reset(
                source.getServer(), actor, source.hasPermission(3), jail);
        if (!result.ok()) {
            source.sendFailure(result.reason().message());
            return 0;
        }
        String label = jail.name().isBlank() ? jail.id().toString().substring(0, 8) : jail.name();
        source.sendSuccess(() -> Component.translatable(
                result.changed() ? "mcacrime.facility.exit.reset.done" : "mcacrime.facility.exit.reset.already",
                label, jail.entrance().toShortString()), result.changed());
        return 1;
    }

    private static void reportExitStatus(CommandSourceStack source, PermanentJail jail) {
        var status = dev.otectus.mcacrime.facility.PrisonReleaseExit.inspect(source.getServer(), jail);
        String label = jail.name().isBlank() ? jail.id().toString().substring(0, 8) : jail.name();
        if (status.mode() == dev.otectus.mcacrime.facility.PrisonReleaseExit.Mode.AUTOMATIC) {
            source.sendSuccess(() -> Component.translatable("mcacrime.facility.exit.show.automatic",
                    label, jail.dimension().toString(), status.automaticExit().toShortString()), false);
            return;
        }
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.exit.show.manual",
                label, jail.dimension().toString(), status.manualExit().toShortString(),
                status.automaticExit().toShortString()), false);
        if (status.usingFallback()) {
            source.sendSuccess(() -> Component.translatable("mcacrime.facility.exit.show.fallback",
                    status.overrideHealth().message(), status.automaticExit().toShortString())
                    .withStyle(ChatFormatting.YELLOW), false);
        }
    }

    private static int showPolicy(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.policy.show",
                store.policy().name().toLowerCase(java.util.Locale.ROOT),
                Component.translatable("mcacrime.facility.policy." + store.policy().name().toLowerCase(java.util.Locale.ROOT))),
                false);
        return 1;
    }

    private static int setPolicy(CommandContext<CommandSourceStack> ctx) {
        String raw = StringArgumentType.getString(ctx, "policy");
        JailProvisioning policy = null;
        for (JailProvisioning each : JailProvisioning.values()) {
            if (each.name().equalsIgnoreCase(raw)) {
                policy = each;
            }
        }
        if (policy == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.policy.unknown", raw));
            return 0;
        }
        if (!store(ctx).setPolicy(policy)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        dev.otectus.mcacrime.network.CrimeNetwork.broadcastServerRules(ctx.getSource().getServer());
        return showPolicy(ctx);
    }

    private static int showAuto(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        JailCommissioning.AutoCommissionStatus status =
                JailCommissioning.evaluateAutoCommission(ctx.getSource().getServer(), store);
        boolean worldOn = store.autoCommission();
        ctx.getSource().sendSuccess(() -> Component.translatable(
                worldOn ? "mcacrime.facility.auto.on" : "mcacrime.facility.auto.off"), false);
        if (!status.active()) {
            ctx.getSource().sendSuccess(() -> Component.translatable(
                    "mcacrime.facility.auto.blocked." + status.blockingReasonKey())
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return status.active() ? 1 : 0;
    }

    private static int setAuto(CommandContext<CommandSourceStack> ctx, boolean on) {
        if (!store(ctx).setAutoCommission(on)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        return showAuto(ctx);
    }

    private static int commission(CommandContext<CommandSourceStack> ctx, String name) throws CommandSyntaxException {
        ServerLevel level = ctx.getSource().getLevel();
        BlockPos at = BlockPos.containing(ctx.getSource().getPosition());
        OptionalInt village = JailCommissioning.villageAt(level, at);
        int villageId = village.orElse(-1);
        BlockPos center = villageId >= 0 ? JailCommissioning.centerOf(level, villageId, at) : at;
        if (villageId < 0) {
            SettlementIdentityResolver.probeLoadedStructureStartsNear(level, store(ctx), at, level.getGameTime());
            SettlementRecord nearest = SettlementIdentityResolver.resolveForPosition(level, store(ctx), at, true).orElse(null);
            if (nearest == null) {
                ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.commission.no_village"));
                return 0;
            }
            center = nearest.center();
            villageId = nearest.linkedMcaVillageId();
        }
        JailCommissioning.Outcome outcome = JailCommissioning.commission(level, villageId, center, name);
        if (outcome.jail() == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.commission.refused."
                    + outcome.refusal().name().toLowerCase(java.util.Locale.ROOT)));
            return 0;
        }
        PermanentJail jail = outcome.jail();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.commission.done",
                jail.origin().name().toLowerCase(java.util.Locale.ROOT), jail.entrance().toShortString(),
                jail.slots().size()), true);
        if (store(ctx).policy() == JailProvisioning.LEGACY_TEMPORARY) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.commission.warn_legacy_policy")
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    private static int register(CommandContext<CommandSourceStack> ctx, String name) throws CommandSyntaxException {
        BlockPos from = BlockPosArgument.getLoadedBlockPos(ctx, "from");
        BlockPos to = BlockPosArgument.getLoadedBlockPos(ctx, "to");
        PermanentJails.Registration result = PermanentJails.register(ctx.getSource().getLevel(), from, to, name,
                PermanentJail.Origin.PLAYER_BUILT);
        CellSurvey.report(ctx.getSource(), result.findings());
        if (result.jail() == null) {
            ctx.getSource().sendFailure(Component.translatable(result.refusalKey()));
            return 0;
        }
        PermanentJail jail = result.jail();
        if (ctx.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer player)
            dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_build");
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.register.done",
                jail.slots().size(), jail.entrance().toShortString()), true);
        for (Component warning : PermanentJails.mcaBlueprintWarnings(ctx.getSource().getLevel(), jail.min(), jail.max())) {
            ctx.getSource().sendSuccess(() -> warning.copy().withStyle(net.minecraft.ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    private static int inspect(CommandContext<CommandSourceStack> ctx, String target) {
        PermanentJailStore store = store(ctx);
        ServerLevel level = ctx.getSource().getLevel();
        int count = 0;
        long now = level.getGameTime();
        boolean here = "here".equals(target);
        var selected = target == null || here ? null : resolve(ctx, target);
        if (target != null && !here && selected == null) return 0;
        if (selected != null && !selected.dimension().equals(level.dimension().location())) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.other_dimension", selected.dimension().toString()));
            return 0;
        }
        BlockPos pos = BlockPos.containing(ctx.getSource().getPosition());
        for (PermanentJail jail : selected == null ? store.jailsIn(level.dimension().location()) : java.util.List.of(selected)) {
            if (selected == null && (here ? jail.state() == PermanentJail.State.RETIRED
                    || !(jail.contains(jail.dimension(), pos) || jail.entrance().equals(pos)) : !jail.active())) continue;
            count++;
            row(ctx, jail);
            store.buildingLink(jail.id()).ifPresent(link -> ctx.getSource().sendSuccess(() ->
                    Component.literal("  MCA #" + jail.villageId() + " / " + link.building()
                            + " verifiedTick=" + link.verifiedTick()), false));
            ctx.getSource().sendSuccess(() -> Component.literal("  style=" + jail.styleId()
                    + " template=" + (jail.templateId().isEmpty() ? "builtin" : jail.templateId())
                    + " settlement=" + (jail.settlementId().isEmpty() ? "manual/legacy" : jail.settlementId())
                    + " operational=[" + jail.min().toShortString() + ".." + jail.max().toShortString() + "]"
                    + " protection=[" + jail.protectionMin().toShortString() + ".." + jail.protectionMax().toShortString() + "]"
                    + " landing=" + jail.entrance().toShortString()
                    + (jail.abandoned() ? " [abandoned]" : "")
                    + (jail.intakeDeferred() ? " [intake_deferred]" : "")), false);
            reportExitStatus(ctx.getSource(), jail);
            var cap = PermanentJails.capacity(ctx.getSource().getServer(), jail, store);
            if (!store.admitting(jail) || cap.damaged() > 0 || cap.unknown() > 0 || cap.disabled() > 0) {
                ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.inspect.breakdown",
                        cap.available(), cap.occupied(), cap.reserved(), cap.damaged(), cap.unknown(), cap.disabled())
                        .withStyle(cap.damaged() > 0 ? ChatFormatting.YELLOW : ChatFormatting.GRAY), false);
            }
            for (PermanentJail.Slot slot : jail.slots()) {
                var occ = store.at(jail.id(), slot.index(), now);
                int floorLevel = Math.max(1, (slot.stand().getY() - jail.min().getY()) / 4 + 1);
                var slotHealth = PermanentJails.diagnoseSlotHealth(level, jail, slot);
                String health = slotHealth.inspectTag();
                Component occComp = store.incoming(jail.id(), slot.index())
                        ? Component.translatable("mcacrime.facility.inspect.occ.transfer")
                        : occ == null
                        ? Component.translatable("mcacrime.facility.inspect.occ.free")
                        : Component.translatable(
                                occ.occupied()
                                        ? "mcacrime.facility.inspect.occ.occupied"
                                        : "mcacrime.facility.inspect.occ.reserved",
                                occ.prisoner().toString().substring(0, 8));
                String statusTag = health
                        + (slot.disabled() ? ", DISABLED" : "")
                        + (jail.state() == PermanentJail.State.RETIRED ? ", RETIRED" : "");
                ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.inspect.slot",
                        slot.index(), floorLevel, slot.stand().toShortString(),
                        statusTag, occComp)
                        .withStyle(slotHealth == PermanentJails.SlotHealth.READY
                                || slotHealth == PermanentJails.SlotHealth.UNLOADED
                                ? ChatFormatting.GRAY : ChatFormatting.RED), false);
            }
            for (Component warning : PermanentJails.mcaBlueprintWarnings(level, jail.min(), jail.max())) {
                ctx.getSource().sendSuccess(() -> warning.copy().withStyle(ChatFormatting.YELLOW), false);
            }
        }
        return count;
    }

    private record Request(String actor, String token, long expires, JailRescan.Preview preview) {}

    // Server-thread only. A restart replaces the world store, invalidating all outstanding previews.
    private static final java.util.Map<PermanentJailStore, java.util.Map<String, Request>> previews =
            new java.util.WeakHashMap<>();

    private static int rescan(CommandContext<CommandSourceStack> ctx, boolean repair, String token) {
        var source = ctx.getSource();
        var level = source.getLevel();
        var raw = StringArgumentType.getString(ctx, "id");
        var jail = resolve(ctx, raw);
        if (jail == null) return 0;
        String actor = source.getEntity() == null ? "console/" + source.getTextName()
                : source.getEntity().getUUID().toString();
        long now = source.getServer().overworld().getGameTime();
        var requests = previews.computeIfAbsent(store(ctx), unused -> new java.util.LinkedHashMap<>());
        requests.values().removeIf(r -> r.expires() <= now);
        if (token != null) {
            var request = requests.remove(actor);
            if (request == null || !request.token().equals(token) || !source.hasPermission(3)
                    || !jail.id().toString().equalsIgnoreCase(raw) || !jail.equals(request.preview().original())
                    || !JailRescan.apply(level, request.preview())) {
                source.sendFailure(Component.translatable("mcacrime.facility.scan.stale"));
                return 0;
            }
            var after = store(ctx).jail(jail.id());
            if (after != null) {
                dev.otectus.mcacrime.facility.PrisonRecords.of(source.getServer()).log(jail.id(),
                        new dev.otectus.mcacrime.facility.PrisonRecords.Entry(now,
                                source.getEntity() == null ? null : source.getEntity().getUUID(),
                                source.getTextName(), "rescan",
                                jail.slots().size() + " → " + after.slots().size()));
                dev.otectus.mcacrime.facility.PrisonEvents.onJailChanged(source.getServer(), jail.id());
            }
            if (request.preview().repaired() > 0 && source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)
                dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_repair");
            row(ctx, after != null ? after : jail);
            return 1;
        }
        var outcome = JailRescan.previewDetailed(level, jail, findings -> CellSurvey.report(source, findings));
        if (!outcome.ok()) {
            source.sendFailure(outcome.status().commandMessage());
            return 0;
        }
        var preview = outcome.preview();
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.scan.result", jail.name(),
                preview.added(), preview.repaired(), preview.holds().size()), false);
        if (repair && !preview.slots().equals(jail.slots())) {
            if (requests.size() >= 64) requests.remove(requests.keySet().iterator().next());
            String nonce = java.util.UUID.randomUUID().toString();
            requests.put(actor, new Request(actor, nonce, now + 1200, preview));
            String command = "/crime facility repair " + jail.id() + " confirm " + nonce;
            source.sendSuccess(() -> Component.literal(command).withStyle(style -> style.withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))), false);
        }
        return 1;
    }

    private static int intake(CommandContext<CommandSourceStack> ctx, String choice) {
        var source = ctx.getSource();
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        var store = store(ctx);
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(source.getServer())) {
            source.sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        boolean isDrain = ctx.getNodes().stream().anyMatch(node -> node.getNode().getName().equals("drain"));
        var oldPriority = store.priority(jail.id());
        boolean oldDraining = store.draining(jail.id());
        dev.otectus.mcacrime.facility.FacilityActionResult result;
        if (isDrain) {
            result = store.setDrainingDetailed(jail, choice.equals("+"));
        } else {
            var next = Arrays.stream(PermanentJailStore.Priority.values())
                    .filter(value -> value.name().equalsIgnoreCase(choice)).findFirst().orElse(null);
            result = store.setPriorityDetailed(jail, next);
        }
        if (!result.ok()) {
            source.sendFailure(result.commandMessage());
            return 0;
        }
        long now = source.getServer().overworld().getGameTime();
        String kind = isDrain ? "drain" : "priority";
        String change = isDrain
                ? oldDraining + " → " + store.draining(jail.id())
                : oldPriority + " → " + store.priority(jail.id());
        dev.otectus.mcacrime.facility.PrisonRecords.of(source.getServer()).log(jail.id(),
                new dev.otectus.mcacrime.facility.PrisonRecords.Entry(now,
                        source.getEntity() == null ? null : source.getEntity().getUUID(),
                        source.getTextName(), kind, change));
        dev.otectus.mcacrime.facility.PrisonEvents.onJailChanged(source.getServer(), jail.id());
        row(ctx, store.jail(jail.id()));
        return 1;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx, String token) {
        var source = ctx.getSource();
        String raw = StringArgumentType.getString(ctx, "id");
        var jail = resolve(ctx, raw);
        if (jail == null) return 0;
        if (token != null) {
            var confirmed = JailDeletion.confirmDetailed(source, raw, token);
            if (!confirmed.ok()) {
                source.sendFailure(confirmed.commandMessage());
                return 0;
            }
            source.sendSuccess(() -> Component.translatable("mcacrime.facility.delete.done", jail.name(),
                    jail.id().toString().substring(0, 8)), true);
            return 1;
        }
        row(ctx, jail);
        var outcome = JailDeletion.previewDetailed(source, jail);
        if (!outcome.ok()) {
            source.sendFailure(outcome.status().commandMessage());
            return 0;
        }
        var preview = outcome.preview();
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.delete.preview", jail.id().toString(),
                preview.links(), preview.free(), preview.policy().name()), false);
        String command = "/crime facility delete " + jail.id() + " confirm " + preview.token();
        source.sendSuccess(() -> Component.literal(command).withStyle(style -> style.withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))), false);
        return 1;
    }

    private static int restore(CommandContext<CommandSourceStack> ctx) {
        var jail = resolve(ctx, StringArgumentType.getString(ctx, "id"));
        if (jail == null) return 0;
        var source = ctx.getSource();
        var actorId = source.getEntity() == null ? null : source.getEntity().getUUID();
        var result = PermanentJails.restoreDetailed(source.getLevel(), jail, actorId, source.getTextName());
        if (!result.ok()) {
            source.sendFailure(result.commandMessage());
            return 0;
        }
        PermanentJail restored = result.jail() != null ? result.jail() : jail;
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.restore.done", restored.name(),
                restored.id().toString()), true);
        return 1;
    }

    private static int retire(CommandContext<CommandSourceStack> ctx) {
        String raw = StringArgumentType.getString(ctx, "id");
        var chosen = resolve(ctx, raw);
        if (chosen == null) return 0;
        var source = ctx.getSource();
        if (chosen.state() == PermanentJail.State.RETIRED) {
            source.sendFailure(Component.translatable("mcacrime.facility.already_retired", chosen.name(), raw));
            return 0;
        }
        var actorId = source.getEntity() == null ? null : source.getEntity().getUUID();
        var result = PermanentJails.retireDetailed(source.getServer(), chosen, actorId, source.getTextName(), "command");
        if (!result.ok()) {
            source.sendFailure(result.commandMessage());
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("mcacrime.facility.retire.done",
                chosen.name(), chosen.id().toString().substring(0, 8)), true);
        return 1;
    }

    private static int listSettlements(CommandContext<CommandSourceStack> ctx, String filter) {
        PermanentJailStore store = store(ctx);
        ServerLevel level = ctx.getSource().getLevel();
        String mode = filter.toLowerCase(Locale.ROOT);
        long now = level.getGameTime();
        int shown = 0;
        for (SettlementRecord rec : store.settlementsIn(level.dimension().location())) {
            boolean match = switch (mode) {
                case "pending" -> rec.status() == SettlementRecord.Status.PENDING;
                case "failed" -> rec.status() == SettlementRecord.Status.FAILED_NO_SITE;
                case "deferred" -> rec.status() == SettlementRecord.Status.DEFERRED_ABANDONED;
                case "excluded" -> rec.status() == SettlementRecord.Status.EXCLUDED;
                case "demolished" -> rec.status() == SettlementRecord.Status.DEMOLISHED;
                case "ready" -> rec.status() == SettlementRecord.Status.COMMISSIONED
                        || rec.status() == SettlementRecord.Status.ADOPTED;
                default -> true;
            };
            if (!match) continue;
            shown++;
            JailCommissioning.SettlementInspection insp = JailCommissioning.inspectSettlement(level, store, rec);
            String struct = rec.structureId() != null ? rec.structureId().toString() : "mca:structureless";
            String ruleStr = insp.rule().ruleId() != null ? insp.rule().ruleId().toString() : "none";
            String tplStr = insp.candidateTemplates().isEmpty() ? "none"
                    : insp.candidateTemplates().get(0).id().toString();
            long wait = Math.max(0L, rec.nextRetryTick() - now);
            String detail = rec.pendingReason() + (wait > 0 ? " retry=" + wait + "t" : "");
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.settlements.row",
                    rec.id(), struct, rec.providerId() + "/" + rec.styleId(),
                    rec.elevationMode().name().toLowerCase(Locale.ROOT),
                    rec.center().toShortString(), rec.status().name().toLowerCase(Locale.ROOT),
                    ruleStr, tplStr, insp.nextAction(), detail), false);
        }
        int finalShown = shown;
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.settlements.summary",
                level.dimension().location().toString(), mode, finalShown,
                store.settlementsIn(level.dimension().location()).size()), false);
        return shown;
    }

    private static int retrySettlement(CommandContext<CommandSourceStack> ctx, String target) {
        ServerLevel level = ctx.getSource().getLevel();
        BlockPos near = BlockPos.containing(ctx.getSource().getPosition());
        JailCommissioning.RetryResult res = JailCommissioning.retrySettlement(level, target, near);
        if (!res.found() || !res.attempted()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.retry.refused", res.message()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.retry.done", res.message()), true);
        return 1;
    }

    private static int backfillPreview(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        ServerLevel curLevel = ctx.getSource().getLevel();
        int eligible = 0;
        int deferred = 0;
        int demolished = 0;
        int excluded = 0;
        int ready = 0;
        for (SettlementRecord rec : store.settlements()) {
            ServerLevel lvl = JailService.resolveLevel(ctx.getSource().getServer(), rec.dimension());
            JailCommissioning.SettlementInspection insp = lvl != null
                    ? JailCommissioning.inspectSettlement(lvl, store, rec) : null;
            if (rec.status() == SettlementRecord.Status.COMMISSIONED
                    || rec.status() == SettlementRecord.Status.ADOPTED) {
                ready++;
            } else if (rec.status() == SettlementRecord.Status.DEMOLISHED) {
                demolished++;
            } else if (rec.status() == SettlementRecord.Status.EXCLUDED
                    || (insp != null && !insp.selection().allowed())) {
                excluded++;
            } else if (rec.status() == SettlementRecord.Status.DEFERRED_ABANDONED || rec.intakeDeferred()) {
                deferred++;
            } else {
                eligible++;
                if (lvl == curLevel && eligible <= 12 && insp != null) {
                    String tpl = insp.candidateTemplates().isEmpty() ? "none"
                            : insp.candidateTemplates().get(0).id().toString();
                    ctx.getSource().sendSuccess(() -> Component.translatable(
                            "mcacrime.facility.backfill.preview_item",
                            rec.id(), tpl, rec.center().toShortString(), insp.nextAction()), false);
                }
            }
        }
        int finalEligible = eligible;
        int finalReady = ready;
        int finalDeferred = deferred;
        int finalDemolished = demolished;
        int finalExcluded = excluded;
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.backfill.preview",
                store.policy().name(), store.backfillActive(), finalEligible, finalReady,
                finalDeferred, finalDemolished, finalExcluded), false);
        if (!JailCommissioning.globalBuildAllowed()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.auto.blocked.global_build_disabled")
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return eligible;
    }

    private static int backfillStart(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        if (!JailCommissioning.globalBuildAllowed()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.auto.blocked.global_build_disabled"));
            return 0;
        }
        if (store.policy() == JailProvisioning.LEGACY_TEMPORARY) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.backfill.refused_legacy"));
            return 0;
        }
        long now = ctx.getSource().getLevel().getGameTime();
        java.util.List<String> batchIds = new java.util.ArrayList<>();
        for (SettlementRecord rec : store.settlements()) {
            if (rec.status() != SettlementRecord.Status.PENDING
                    && rec.status() != SettlementRecord.Status.FAILED_NO_SITE) {
                continue;
            }
            if (rec.intakeDeferred()) {
                continue;
            }
            ServerLevel lvl = JailService.resolveLevel(ctx.getSource().getServer(), rec.dimension());
            if (lvl != null) {
                JailCommissioning.SettlementInspection insp = JailCommissioning.inspectSettlement(lvl, store, rec);
                if (!insp.selection().allowed()) {
                    store.putSettlement(rec.withStatus(SettlementRecord.Status.EXCLUDED,
                            insp.selection().reason(), 0L, now));
                    continue;
                }
            }
            store.putSettlement(rec.withSearchProgress(0, 0L, "backfill_queued", SettlementRecord.Status.PENDING, now));
            batchIds.add(rec.id());
        }
        if (!store.startBackfillBatch(batchIds)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        int finalQueued = batchIds.size();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.backfill.started", finalQueued), true);
        return 1;
    }

    private static int backfillStop(CommandContext<CommandSourceStack> ctx) {
        if (!store(ctx).setBackfillActive(false)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.backfill.stopped"), true);
        return 1;
    }

    private static int backfillStatus(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        int pending = 0;
        int failed = 0;
        int ready = 0;
        for (SettlementRecord rec : store.settlements()) {
            switch (rec.status()) {
                case PENDING -> pending++;
                case FAILED_NO_SITE -> failed++;
                case COMMISSIONED, ADOPTED -> ready++;
                default -> { }
            }
        }
        int fP = pending;
        int fF = failed;
        int fR = ready;
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.backfill.status",
                store.backfillActive(), store.backfillTargetCount(), store.policy().name(), fR, fP, fF), false);
        return store.backfillActive() ? 1 : 0;
    }
}
