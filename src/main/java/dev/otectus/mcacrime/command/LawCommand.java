package dev.otectus.mcacrime.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.crime.type.CrimeTypeRegistry;
import dev.otectus.mcacrime.economy.SurrenderService;
import dev.otectus.mcacrime.ledger.CapitalPolicy;
import dev.otectus.mcacrime.network.CrimeNetwork;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.*;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.*;

final class LawCommand {
    private LawCommand() {}

    private static Stream<String> ids() {
        return CrimeTypeRegistry.all().stream().map(type -> type.id().toString()).sorted();
    }

    private static Stream<String> selectors() {
        return Stream.concat(Stream.concat(ids(), CrimeTypeRegistry.groups().keySet().stream().map(id -> "#" + id)),
                Stream.of("*"));
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var capital = literal("capital").then(literal("show").executes(ctx -> {
            var p = CapitalPolicy.current();
            report(ctx, p.settings() + " · valid=" + p.valid() + " · revision=" + p.revision());
            p.warnings().forEach(line -> report(ctx, line));
            return 1;
        }));
        for (boolean surrender : List.of(false, true)) {
            capital.then(literal(surrender ? "surrender" : "test").requires(src -> src.hasPermission(2))
                    .then(argument("crimes", StringArgumentType.greedyString())
                            .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(), b))
                            .executes(ctx -> preview(ctx, surrender))));
        }
        for (boolean deny : List.of(false, true)) {
            var list = literal(deny ? "blacklist" : "whitelist").requires(src -> src.hasPermission(3));
            for (String action : List.of("add", "remove")) {
                list.then(literal(action).then(argument("selector", StringArgumentType.greedyString())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(selectors(), b))
                        .executes(ctx -> change(ctx, deny, action, StringArgumentType.getString(ctx, "selector")))));
            }
            for (String action : List.of("clear", "reset"))
                list.then(literal(action).executes(ctx -> change(ctx, deny, action, "")));
            capital.then(list);
        }
        dispatcher.register(literal("crime").then(capital)
                .then(literal("types").then(literal("list").executes(ctx -> page(ctx, 1))
                        .then(argument("page", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                                .executes(ctx -> page(ctx, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "page")))))
                        .then(literal("show").then(argument("crime", ResourceLocationArgument.id())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(ids(), b))
                        .executes(ctx -> {
                            var id = ResourceLocationArgument.getId(ctx, "crime");
                            var type = CrimeTypeRegistry.getOrBuiltin(id);
                            if (type.isEmpty()) return error(ctx, "Unknown crime " + id);
                            return report(ctx, CrimeTypeRegistry.display(id) + " · " + type.get()
                                    + " · enabled=" + CrimeTypeRegistry.enabled(id)
                                    + " fine=" + CrimeTypeRegistry.fineMultiplier(id)
                                    + " jail=" + CrimeTypeRegistry.jailMultiplier(id)
                                    + " mandatoryCustody=" + CrimeTypeRegistry.mandatoryCustody(id)
                                    + " settleable=" + CrimeTypeRegistry.settleable(id));
                        }))))
                .then(literal("rules").then(literal("explain").requires(src -> src.hasPermission(2))
                        .then(argument("rule", ResourceLocationArgument.id())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(CrimeTypeRegistry.rules(), b))
                                .executes(ctx -> {
                                    String id = ResourceLocationArgument.getId(ctx, "rule").toString();
                                    if (!CrimeTypeRegistry.rules().contains(id)) return error(ctx, "Unknown rule " + id);
                                    return report(ctx, CrimeTypeRegistry.explain(id));
                                }))))
                .then(literal("submit").requires(src -> src.hasPermission(2))
                        .then(argument("event", ResourceLocationArgument.id())
                                .executes(ctx -> submit(ctx, UUID.randomUUID()))
                                .then(argument("operation", net.minecraft.commands.arguments.UuidArgument.uuid())
                                        .executes(ctx -> submit(ctx, net.minecraft.commands.arguments.UuidArgument
                                                .getUuid(ctx, "operation")))))));
    }

    private static int page(CommandContext<CommandSourceStack> ctx, int page) {
        int pages = Math.max(1, (CrimeTypeRegistry.size() + 19) / 20);
        if (page > pages) return error(ctx, "Last page is " + pages);
        report(ctx, "Crimes " + page + "/" + pages);
        ids().skip((page - 1L) * 20).limit(20).forEach(id -> report(ctx, id));
        return CrimeTypeRegistry.size();
    }

    private static int submit(CommandContext<CommandSourceStack> ctx, UUID operation)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var player = ctx.getSource().getPlayerOrException();
        String event = ResourceLocationArgument.getId(ctx, "event").toString();
        boolean filed = CrimeTypeRegistry.submit(player, event, operation);
        McaCrime.LOGGER.info("Law submission by {} for {} event {} operation {} committed={}",
                ctx.getSource().getTextName(), player.getUUID(), event, operation, filed);
        return filed ? report(ctx, "Recorded " + operation) : error(ctx, "No charge for " + event);
    }

    private static int preview(CommandContext<CommandSourceStack> ctx, boolean surrender) {
        String[] args = StringArgumentType.getString(ctx, "crimes").trim().split("\\s+");
        if (args.length != 2) return error(ctx, "Expected namespace:id[,namespace:id...] heat");
        int heat;
        try {
            heat = Integer.parseInt(args[1]);
        } catch (NumberFormatException invalid) {
            return error(ctx, "Expected integer Heat");
        }
        var policy = CapitalPolicy.current();
        if (heat < 0 || heat > policy.settings().max()) return error(ctx, "Heat outside configured range");
        List<CapitalPolicy.Charge> charges = new ArrayList<>();
        for (String raw : args[0].split(",", -1)) {
            var id = ResourceLocation.tryParse(raw);
            if (!raw.contains(":") || id == null || !CrimeTypeRegistry.enabled(id)) return error(ctx, "Unknown or disabled " + raw);
            charges.add(new CapitalPolicy.Charge(new UUID(0L, charges.size()), id.toString()));
        }
        var c = McaCrimeConfig.COMMON;
        long adjusted = surrender ? SurrenderService.decide(new SurrenderService.SurrenderState(
                heat, false, false, false, 0L), true, c.surrenderHeatReduction.get(),
                c.jailableHeatThreshold.get()).sentencingHeat() : heat;
        var decision = policy.evaluate(charges, false, adjusted, (long) heat);
        return report(ctx, decision.summary() + " · original=" + heat + " sentencing=" + adjusted
                + " · " + policy.settings() + " · matches=" + charges.stream().map(charge -> charge.type()
                + (policy.deny().contains("*") || policy.deny().contains(charge.type()) ? " denied"
                : policy.allow().contains("*") || policy.allow().contains(charge.type()) ? " listed" : " unlisted")).toList());
    }

    private static int change(CommandContext<CommandSourceStack> ctx, boolean deny, String action, String selector) {
        var c = McaCrimeConfig.COMMON;
        var key = deny ? c.capitalBlacklist : c.capitalWhitelist;
        var entries = new LinkedHashSet<>(key.get());
        switch (action) {
            case "add" -> {
                if (selectors().noneMatch(selector::equals)) return error(ctx, "Unknown selector " + selector);
                entries.add(selector);
            }
            case "remove" -> entries.remove(selector);
            case "clear" -> entries.clear();
            case "reset" -> {
                entries.clear();
                if (!deny) entries.addAll(new TreeSet<>(CapitalPolicy.MURDERS));
            }
            default -> throw new IllegalArgumentException(action);
        }
        var old = key.get();
        try {
            key.set(List.copyOf(entries));
            if (!CapitalPolicy.current().valid()) {
                key.set(old);
                return error(ctx, "Invalid policy. Check /crime validate");
            }
            McaCrimeConfig.COMMON_SPEC.save();
        } catch (RuntimeException failure) {
            key.set(old);
            return error(ctx, "Could not save COMMON settings: " + failure.getMessage());
        }
        CrimeNetwork.broadcastServerRules(ctx.getSource().getServer());
        McaCrime.LOGGER.info("{} changed capital {} to {}", ctx.getSource().getTextName(),
                deny ? "blacklist" : "whitelist", entries);
        return report(ctx, "COMMON " + (deny ? "blacklist" : "whitelist") + " = " + entries);
    }

    private static int report(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> Component.literal(text.length() > 4096 ? text.substring(0, 4096) : text), false);
        return 1;
    }

    private static int error(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
