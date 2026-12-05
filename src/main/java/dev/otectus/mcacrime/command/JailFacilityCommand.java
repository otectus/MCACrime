package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.OptionalInt;

/**
 * The permanent-jail half of {@code /crime facility} (0.8.0 review E2/E3). Reading needs level 2, changing level 3,
 * like the rest of {@code /crime facility}.
 *
 * <pre>
 * /crime facility jails                       every permanent jail, its cells and how many are free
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
                .then(Commands.literal("jails").executes(JailFacilityCommand::list))
                .then(Commands.literal("policy")
                        .executes(JailFacilityCommand::showPolicy)
                        .then(Commands.argument("policy", StringArgumentType.word())
                                .requires(src -> src.hasPermission(3))
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(Arrays.stream(
                                        JailProvisioning.values()).map(p -> p.name().toLowerCase(java.util.Locale.ROOT)), b))
                                .executes(JailFacilityCommand::setPolicy)))
                .then(Commands.literal("autocommission")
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
                .then(Commands.literal("retire")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(JailFacilityCommand::retire)));
    }

    private static PermanentJailStore store(CommandContext<CommandSourceStack> ctx) {
        return CrimeWorldData.get(ctx.getSource().getServer()).store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        var server = ctx.getSource().getServer();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.jails.header",
                store.jails().size(), store.policy().name().toLowerCase(java.util.Locale.ROOT)), false);
        for (PermanentJail jail : store.jails()) {
            int free = PermanentJails.freeCells(server, jail);
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.jails.row",
                    jail.id().toString().substring(0, 8), jail.name(), jail.origin().name().toLowerCase(java.util.Locale.ROOT),
                    jail.state().name().toLowerCase(java.util.Locale.ROOT), jail.dimension().toString(),
                    jail.entrance().toShortString(), jail.villageId(), free, jail.slots().size()), false);
        }
        return store.jails().size();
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
        boolean on = store(ctx).autoCommission();
        ctx.getSource().sendSuccess(() -> Component.translatable(on ? "mcacrime.facility.auto.on"
                : "mcacrime.facility.auto.off"), false);
        return on ? 1 : 0;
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
        if (village.isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.commission.no_village"));
            return 0;
        }
        BlockPos center = JailCommissioning.centerOf(level, village.getAsInt(), at);
        JailCommissioning.Outcome outcome = JailCommissioning.commission(level, village.getAsInt(), center, name);
        if (outcome.jail() == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.commission.refused."
                    + outcome.refusal().name().toLowerCase(java.util.Locale.ROOT)));
            return 0;
        }
        PermanentJail jail = outcome.jail();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.commission.done",
                jail.origin().name().toLowerCase(java.util.Locale.ROOT), jail.entrance().toShortString(),
                jail.slots().size()), true);
        return 1;
    }

    private static int register(CommandContext<CommandSourceStack> ctx, String name) throws CommandSyntaxException {
        BlockPos from = BlockPosArgument.getLoadedBlockPos(ctx, "from");
        BlockPos to = BlockPosArgument.getLoadedBlockPos(ctx, "to");
        PermanentJails.Registration result = PermanentJails.register(ctx.getSource().getLevel(), from, to, name,
                PermanentJail.Origin.PLAYER_BUILT);
        if (result.jail() == null) {
            ctx.getSource().sendFailure(Component.translatable(result.refusalKey()));
            return 0;
        }
        PermanentJail jail = result.jail();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.register.done",
                jail.slots().size(), jail.entrance().toShortString()), true);
        return 1;
    }

    private static int retire(CommandContext<CommandSourceStack> ctx) {
        String raw = StringArgumentType.getString(ctx, "id");
        PermanentJailStore store = store(ctx);
        PermanentJail exact = null;
        java.util.List<PermanentJail> matches = new java.util.ArrayList<>();
        for (PermanentJail jail : store.jails()) {
            String full = jail.id().toString();
            if (full.equalsIgnoreCase(raw)) {
                exact = jail;
                break;
            }
            if (full.startsWith(raw)) {
                matches.add(jail);
            }
        }
        PermanentJail chosen = exact;
        if (chosen == null) {
            if (matches.size() > 1) {
                ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.retire.ambiguous", raw));
                return 0;
            }
            if (matches.size() == 1) {
                chosen = matches.get(0);
            }
        }
        if (chosen == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.retire.unknown", raw));
            return 0;
        }
        long now = ctx.getSource().getServer().overworld().getGameTime();
        for (PermanentJail.Slot slot : chosen.slots()) {
            if (store.at(chosen.id(), slot.index(), now) != null) {
                ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.retire.occupied"));
                return 0;
            }
        }
        if (!store.put(chosen.withState(PermanentJail.State.RETIRED))) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.retire.done", raw), true);
        return 1;
    }

}
