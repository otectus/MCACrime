package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.guard.GuardCommission;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * {@code /crime guard} (0.8.0 review G1/G2): the player guard service.
 *
 * <pre>
 * /crime guard status | join | duty [on|off] | leave | board | accept &lt;task&gt; | abandon | handover | collect
 * /crime guard appoint &lt;player&gt; [village]   (level 3)
 * /crime guard revoke &lt;player&gt;              (level 3)
 * /crime guard list                          (level 2)
 * </pre>
 *
 * Every player subcommand runs the same server checks the crime menu's actions do; a command is never a shortcut
 * past them.
 */
public final class GuardCommand {

    private GuardCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("guard")
                .executes(ctx -> status(ctx))
                .then(Commands.literal("status").executes(GuardCommand::status))
                .then(Commands.literal("join").executes(ctx -> say(ctx, GuardService.join(player(ctx), null))))
                .then(Commands.literal("duty")
                        .executes(ctx -> say(ctx, GuardService.duty(player(ctx), null)))
                        .then(Commands.literal("on").executes(ctx -> say(ctx, GuardService.duty(player(ctx), true))))
                        .then(Commands.literal("off").executes(ctx -> say(ctx, GuardService.duty(player(ctx), false)))))
                .then(Commands.literal("leave").executes(ctx -> say(ctx, GuardService.leave(player(ctx)))))
                .then(Commands.literal("board").executes(GuardCommand::board))
                .then(Commands.literal("accept")
                        .then(Commands.argument("task", StringArgumentType.word())
                                .executes(ctx -> say(ctx, GuardService.accept(player(ctx),
                                        StringArgumentType.getString(ctx, "task"))))))
                .then(Commands.literal("abandon").executes(ctx -> say(ctx, GuardService.abandon(player(ctx)))))
                .then(Commands.literal("ping").executes(ctx -> say(ctx, GuardService.ping(player(ctx)))))
                .then(Commands.literal("reroll").executes(ctx -> say(ctx, GuardService.rerollPatrol(player(ctx)))))
                .then(Commands.literal("handover").executes(ctx -> say(ctx, GuardService.handover(player(ctx), null))))
                .then(Commands.literal("collect").executes(GuardCommand::collect))
                .then(Commands.literal("appoint")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> appoint(ctx, null))
                                .then(Commands.argument("village", IntegerArgumentType.integer(0))
                                        .executes(ctx -> appoint(ctx, IntegerArgumentType.getInteger(ctx, "village"))))))
                .then(Commands.literal("reinstate")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> say(ctx, GuardService.reinstate(EntityArgument.getPlayer(ctx, "player"))))))
                .then(Commands.literal("revoke")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(GuardCommand::revoke)))
                .then(Commands.literal("list")
                        .requires(src -> src.hasPermission(2))
                        .executes(GuardCommand::list));
    }

    private static ServerPlayer player(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return ctx.getSource().getPlayerOrException();
    }

    private static int say(CommandContext<CommandSourceStack> ctx, GuardService.Result result) {
        if (result.ok()) {
            ctx.getSource().sendSuccess(result::message, false);
            return 1;
        }
        ctx.getSource().sendFailure(result.message());
        return 0;
    }

    private static int status(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        List<Component> lines = GuardService.statusLines(player(ctx));
        lines.forEach(line -> ctx.getSource().sendSuccess(() -> line, false));
        return lines.size();
    }

    private static int board(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        List<Component> lines = GuardService.boardLines(player(ctx));
        lines.forEach(line -> ctx.getSource().sendSuccess(() -> line, false));
        return lines.size();
    }

    private static int collect(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        long paid = GuardService.collect(player(ctx));
        if (paid <= 0L) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.guard.collect.nothing"));
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, paid);
    }

    private static int appoint(CommandContext<CommandSourceStack> ctx, Integer village) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        int id = village != null ? village
                : dev.otectus.mcacrime.facility.JailCommissioning.villageAt(target.serverLevel(), target.blockPosition())
                        .orElse(-1);
        if (id < 0) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.guard.join.no_village"));
            return 0;
        }
        GuardService.Result result = GuardService.appoint(target, target.level().dimension().location(), id);
        if (result.ok() && ctx.getSource().getEntity() != target) {
            target.sendSystemMessage(result.message());
        }
        return say(ctx, result);
    }

    private static int revoke(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        GuardCommission commission = CrimeWorldData.get(ctx.getSource().getServer()).store(dev.otectus.mcacrime.guard.GuardStore.class)
                .commission(target.getUUID());
        if (commission == null || !commission.active() && commission.status() != GuardCommission.Status.SUSPENDED) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.guard.not_officer"));
            return 0;
        }
        GuardService.end(ctx.getSource().getServer(), commission, GuardCommission.Status.REVOKED,
                "mcacrime.guard.reason.revoked_by_operator");
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.guard.revoked", target.getDisplayName()), true);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        var commissions = CrimeWorldData.get(ctx.getSource().getServer()).store(dev.otectus.mcacrime.guard.GuardStore.class).commissions();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.guard.list.header", commissions.size()), false);
        for (GuardCommission commission : commissions) {
            var profile = ctx.getSource().getServer().getProfileCache() == null ? null
                    : ctx.getSource().getServer().getProfileCache().get(commission.officer()).orElse(null);
            String name = profile == null ? commission.officer().toString().substring(0, 8) : profile.getName();
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.guard.list.row", name,
                    commission.villageName(), commission.status().name().toLowerCase(java.util.Locale.ROOT),
                    commission.onDuty()), false);
        }
        return commissions.size();
    }
}
