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

import java.util.Arrays;
import java.util.Locale;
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
                .then(Commands.literal("inspect").executes(JailFacilityCommand::inspect))
                .then(Commands.literal("retire")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(JailFacilityCommand::retire)))
                .then(Commands.literal("settlements")
                        .executes(ctx -> listSettlements(ctx, "all"))
                        .then(Commands.argument("filter", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                        java.util.List.of("all", "pending", "failed", "deferred", "ready"), b))
                                .executes(ctx -> listSettlements(ctx, StringArgumentType.getString(ctx, "filter")))))
                .then(Commands.literal("retry")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> retrySettlement(ctx, "here"))
                        .then(Commands.argument("target", StringArgumentType.greedyString())
                                .executes(ctx -> retrySettlement(ctx, StringArgumentType.getString(ctx, "target")))))
                .then(Commands.literal("backfill")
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
        int villageId = village.orElse(-1);
        BlockPos center = villageId >= 0 ? JailCommissioning.centerOf(level, villageId, at) : at;
        if (villageId < 0) {
            SettlementRecord nearest = SettlementIdentityResolver.resolveForPosition(level, store(ctx), at).orElse(null);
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
        for (Component warning : PermanentJails.mcaBlueprintWarnings(ctx.getSource().getLevel(), jail.min(), jail.max())) {
            ctx.getSource().sendSuccess(() -> warning.copy().withStyle(net.minecraft.ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    private static int inspect(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        ServerLevel level = ctx.getSource().getLevel();
        int count = 0;
        long now = level.getGameTime();
        for (PermanentJail jail : store.jails()) {
            if (!jail.active() || !jail.dimension().equals(level.dimension().location())) {
                continue;
            }
            count++;
            int free = PermanentJails.freeCells(ctx.getSource().getServer(), jail);
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.facility.jails.row",
                    jail.id().toString().substring(0, 8), jail.name(), jail.origin().name().toLowerCase(Locale.ROOT),
                    jail.state().name().toLowerCase(Locale.ROOT), jail.dimension().toString(),
                    jail.entrance().toShortString(), jail.villageId(), free, jail.slots().size()), false);
            ctx.getSource().sendSuccess(() -> Component.literal("  style=" + jail.styleId()
                    + " template=" + (jail.templateId().isEmpty() ? "builtin" : jail.templateId())
                    + " settlement=" + (jail.settlementId().isEmpty() ? "manual/legacy" : jail.settlementId())
                    + (jail.abandoned() ? " [abandoned]" : "")
                    + (jail.intakeDeferred() ? " [intake_deferred]" : "")), false);
            for (PermanentJail.Slot slot : jail.slots()) {
                var occ = store.at(jail.id(), slot.index(), now);
                boolean loaded = level.isLoaded(slot.stand()) && (slot.door() == null || level.isLoaded(slot.door()));
                String health = !slot.valid() ? "INVALID"
                        : !loaded ? "UNLOADED"
                        : !PermanentJails.isSlotDoorHealthy(level, slot) ? "BROKEN_DOOR"
                        : SafeCustodyDestination.validate(level, slot.stand(), 1).isEmpty() ? "OBSTRUCTED_STAND"
                        : "OK";
                String occText = occ == null ? "free"
                        : (occ.occupied() ? "occupied by " : "reserved for ") + occ.prisoner().toString().substring(0, 8);
                ctx.getSource().sendSuccess(() -> Component.literal("  slot #" + slot.index()
                        + " stand=" + slot.stand().toShortString()
                        + " [" + health + ", " + occText + "]")
                        .withStyle("OK".equals(health) || "UNLOADED".equals(health)
                                ? ChatFormatting.GRAY : ChatFormatting.RED), false);
            }
            for (Component warning : PermanentJails.mcaBlueprintWarnings(level, jail.min(), jail.max())) {
                ctx.getSource().sendSuccess(() -> warning.copy().withStyle(ChatFormatting.YELLOW), false);
            }
        }
        return count;
    }

    private static int retire(CommandContext<CommandSourceStack> ctx) {
        String raw = StringArgumentType.getString(ctx, "id");
        String rawLower = raw.toLowerCase(Locale.ROOT);
        PermanentJailStore store = store(ctx);
        PermanentJail exact = null;
        java.util.List<PermanentJail> matches = new java.util.ArrayList<>();
        for (PermanentJail jail : store.jails()) {
            String full = jail.id().toString();
            if (full.equalsIgnoreCase(raw)) {
                exact = jail;
                break;
            }
            if (full.toLowerCase(Locale.ROOT).startsWith(rawLower)) {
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
                case "ready" -> rec.status() == SettlementRecord.Status.COMMISSIONED
                        || rec.status() == SettlementRecord.Status.ADOPTED;
                default -> true;
            };
            if (!match) continue;
            shown++;
            long wait = Math.max(0L, rec.nextRetryTick() - now);
            ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                    " - %s | %s/%s (%s) @ %s | %s%s%s",
                    rec.id(), rec.providerId(), rec.styleId(), rec.elevationMode().name().toLowerCase(Locale.ROOT),
                    rec.center().toShortString(), rec.status().name().toLowerCase(Locale.ROOT),
                    rec.pendingReason().isEmpty() ? "" : " [" + rec.pendingReason() + "]",
                    wait > 0 ? " retry=" + wait + "t" : "")), false);
        }
        int finalShown = shown;
        ctx.getSource().sendSuccess(() -> Component.literal("Settlements shown in " + level.dimension().location()
                + " (filter=" + mode + "): " + finalShown + "/" + store.settlementsIn(level.dimension().location()).size()), false);
        return shown;
    }

    private static int retrySettlement(CommandContext<CommandSourceStack> ctx, String target) {
        ServerLevel level = ctx.getSource().getLevel();
        BlockPos near = BlockPos.containing(ctx.getSource().getPosition());
        JailCommissioning.RetryResult res = JailCommissioning.retrySettlement(level, target, near);
        if (!res.found() || !res.attempted()) {
            ctx.getSource().sendFailure(Component.literal(res.message()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Retry outcome: " + res.message()), true);
        return 1;
    }

    private static int backfillPreview(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        int eligible = 0;
        int deferred = 0;
        int demolished = 0;
        int excluded = 0;
        int ready = 0;
        for (SettlementRecord rec : store.settlements()) {
            switch (rec.status()) {
                case PENDING, FAILED_NO_SITE -> eligible++;
                case DEFERRED_ABANDONED -> deferred++;
                case DEMOLISHED -> demolished++;
                case EXCLUDED -> excluded++;
                case COMMISSIONED, ADOPTED -> ready++;
            }
        }
        int finalEligible = eligible;
        int finalReady = ready;
        int finalDeferred = deferred;
        int finalDemolished = demolished;
        int finalExcluded = excluded;
        ctx.getSource().sendSuccess(() -> Component.literal("Backfill preview: policy=" + store.policy()
                + ", active=" + store.backfillActive()
                + ", eligible=" + finalEligible
                + ", alreadyReady=" + finalReady
                + ", deferredAbandoned=" + finalDeferred
                + ", demolishedSkipped=" + finalDemolished
                + ", excludedSkipped=" + finalExcluded
                + " (will not regenerate chunks)."), false);
        return eligible;
    }

    private static int backfillStart(CommandContext<CommandSourceStack> ctx) {
        PermanentJailStore store = store(ctx);
        if (store.policy() == JailProvisioning.LEGACY_TEMPORARY) {
            ctx.getSource().sendFailure(Component.literal(
                    "Backfill refused while policy is LEGACY_TEMPORARY. Run '/crime facility policy prefer_permanent' first."));
            return 0;
        }
        if (!store.setBackfillActive(true)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        // Reset cooldown timers on non-terminal settlements so loaded settlements advance smoothly.
        long now = ctx.getSource().getLevel().getGameTime();
        int queued = 0;
        for (SettlementRecord rec : store.settlements()) {
            if (rec.status() == SettlementRecord.Status.PENDING || rec.status() == SettlementRecord.Status.FAILED_NO_SITE) {
                store.putSettlement(rec.withSearchProgress(0, 0L, "backfill_queued", SettlementRecord.Status.PENDING, now));
                queued++;
            }
        }
        int finalQueued = queued;
        ctx.getSource().sendSuccess(() -> Component.literal("Started opt-in backfill across " + finalQueued
                + " discovered settlement(s). No chunks will be force-loaded or regenerated."), true);
        return 1;
    }

    private static int backfillStop(CommandContext<CommandSourceStack> ctx) {
        if (!store(ctx).setBackfillActive(false)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.facility.read_only"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("Stopped opt-in jail backfill."), true);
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
        ctx.getSource().sendSuccess(() -> Component.literal("Backfill status: active=" + store.backfillActive()
                + ", policy=" + store.policy()
                + ", ready=" + fR + ", pending=" + fP + ", failed=" + fF), false);
        return store.backfillActive() ? 1 : 0;
    }
}
