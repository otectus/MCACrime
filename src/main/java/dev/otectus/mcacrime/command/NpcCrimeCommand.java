package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.npccrime.NpcCrimeDirector;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.npccrime.NpcCrimeStore;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

import java.util.Arrays;
import java.util.Locale;

/**
 * {@code /crime npccrime} (0.8.0 review F): operator diagnostics and control for serious NPC crime. Level 2 to read,
 * level 3 to change. Profiles are hidden from players; this is the only place they are shown.
 *
 * <pre>
 * /crime npccrime status                              the switch, live episodes and profiles
 * /crime npccrime profile &lt;villager&gt; &lt;archetype|none&gt; set or clear a villager's hidden propensity
 * /crime npccrime stop &lt;episode&gt;                       end one live episode cleanly
 * </pre>
 */
public final class NpcCrimeCommand {

    private NpcCrimeCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("npccrime")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(NpcCrimeCommand::status))
                .then(Commands.literal("profile")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("villager", EntityArgument.entity())
                                .then(Commands.argument("archetype", StringArgumentType.word())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                java.util.stream.Stream.concat(Arrays.stream(NpcCrimeStore.Archetype.values())
                                                        .map(a -> a.name().toLowerCase(Locale.ROOT)),
                                                        java.util.stream.Stream.of("none")), b))
                                        .executes(NpcCrimeCommand::profile))))
                .then(Commands.literal("stop")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("episode", StringArgumentType.word())
                                .executes(NpcCrimeCommand::stop)));
    }

    private static int status(CommandContext<CommandSourceStack> ctx) {
        var server = ctx.getSource().getServer();
        NpcCrimeStore store = CrimeWorldData.get(server).store(NpcCrimeStore.class);
        boolean on = dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(server).seriousNpcCrime();
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.npccrime.status", on,
                store.live().size(), store.profiles().size(),
                dev.otectus.mcacrime.compat.mca.McaHandles.villageGeometryAvailable()), false);
        for (NpcCrimeEpisode episode : store.live()) {
            ctx.getSource().sendSuccess(() -> Component.literal(" " + episode.id().toString().substring(0, 8) + " "
                    + episode.kind().id() + " " + episode.stage().name().toLowerCase(Locale.ROOT) + " actor "
                    + episode.actor().toString().substring(0, 8) + " victim " + episode.victim().toString().substring(0, 8)
                    + (episode.lethal() ? " lethal" : "")), false);
        }
        return store.live().size();
    }

    private static int profile(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Entity villager = EntityArgument.getEntity(ctx, "villager");
        String raw = StringArgumentType.getString(ctx, "archetype");
        NpcCrimeStore.Archetype archetype = NpcCrimeStore.Archetype.parse(raw);
        if (archetype == null && !"none".equalsIgnoreCase(raw)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.npccrime.profile.unknown", raw));
            return 0;
        }
        if (!dev.otectus.mcacrime.compat.McaCompat.isMcaVillager(villager)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.npccrime.profile.not_villager"));
            return 0;
        }
        if (!NpcCrimeDirector.setProfile(ctx.getSource().getServer(), villager.getUUID(), archetype)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.npccrime.profile.set",
                villager.getDisplayName(), archetype == null ? "none" : archetype.name().toLowerCase(Locale.ROOT)), true);
        return 1;
    }

    private static int stop(CommandContext<CommandSourceStack> ctx) {
        String id = StringArgumentType.getString(ctx, "episode");
        if (NpcCrimeDirector.stop(ctx.getSource().getServer(), id)) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.npccrime.stopped", id), true);
            return 1;
        }
        ctx.getSource().sendFailure(Component.translatable("mcacrime.npccrime.unknown", id));
        return 0;
    }
}
