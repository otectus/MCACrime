package dev.otectus.mcacrime.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.bounty.BountyClaimLedger;
import dev.otectus.mcacrime.bounty.BountyService;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.api.McaCrimeApi;
import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.action.CrimeActionService;
import dev.otectus.mcacrime.action.CrimeTargetResolver;
import dev.otectus.mcacrime.compat.LocksReforgedBridge;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.McaQuestsBridge;
import dev.otectus.mcacrime.compat.ReputationBridge;
import dev.otectus.mcacrime.compat.TownsteadDiagnostics;
import dev.otectus.mcacrime.config.ConfigValidator;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.crime.KarmaSource;
import dev.otectus.mcacrime.crime.type.CrimeTypeRegistry;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.FineService;
import dev.otectus.mcacrime.economy.SurrenderService;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.enforcement.LegalTarget;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.ai.thief.ThiefBehaviorController;
import dev.otectus.mcacrime.ai.thief.ThiefBehaviorService;
import dev.otectus.mcacrime.job.CriminalJob;
import dev.otectus.mcacrime.job.WorldCriminalJobService;
import dev.otectus.mcacrime.jail.JailRegistry;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.integration.CrimeIntegrationOperation;
import dev.otectus.mcacrime.ledger.CrimeLedger;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.ledger.WarrantService;
import dev.otectus.mcacrime.mug.MuggingService;
import dev.otectus.mcacrime.mug.npc.NpcMugSession;
import dev.otectus.mcacrime.mug.npc.NpcMuggingService;
import dev.otectus.mcacrime.ransom.RansomService;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.BountyClaimRecord;
import dev.otectus.mcacrime.state.world.CriminalVillagerRecord;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Brigadier commands under {@code /crime} (spec §17), permission-tiered like the Quests command. The
 * 0.1.0 subset: player read commands ({@code karma}/{@code status}), op read/debug
 * ({@code query}/{@code debug villager}), and op mutators ({@code set karma|heat}/{@code clearheat}) plus
 * {@code validate}. Every mutator routes through {@link CrimeState} (the server-authoritative chokepoint);
 * commands never write capability NBT directly.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeCommand {

    /** How far {@code /crime mugtest} will look for a thief. Wider than the job radius on purpose. */
    private static final double MUGTEST_RADIUS = 32.0D;

    /** Chat is not a spreadsheet: a save with hundreds of criminals prints the first twenty. */
    private static final int JOB_LIST_LIMIT = 20;
    /** How many recent bounty claims the debug dump prints. A long-lived world has thousands. */
    private static final int BOUNTY_CLAIM_LIST_LIMIT = 10;

    /** How many loss receipts one {@code /crime property inspect} prints. */
    private static final int PROPERTY_RECEIPT_LIST_LIMIT = 10;

    private CrimeCommand() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LawCommand.register(dispatcher);
        dispatcher.register(Commands.literal("crime")
                // A bare /crime used to be an "incomplete command" error; it now opens the help overview
                // (0.8.0), which is read-only and open to everybody, the console included.
                .executes(ctx -> CrimeHelpCommand.overview(ctx.getSource()))
                .then(CrimeHelpCommand.tree())
                .then(DeviceCommand.tree())
                .then(GuideCommand.tree())
                .then(GuardCommand.tree())
                .then(dev.otectus.mcacrime.facility.JusticeDialogue.tree())
                .then(dev.otectus.mcacrime.economy.FineHelp.tree())
                .then(dev.otectus.mcacrime.ledger.PetitionCommand.tree())
                .then(dev.otectus.mcacrime.facility.PrisonVisits.tree())
                .then(dev.otectus.mcacrime.facility.PrisonBailService.tree())
                .then(NpcCrimeCommand.tree())
                .then(EvidenceCommand.tree())
                .then(RecoveryCommand.tree())
                .then(DecreeCommand.tree())
                .then(CaseCommand.tree())
                .then(dev.otectus.mcacrime.command.CrimeRulesCommand.build())
                .then(Commands.literal("report").executes(c -> dev.otectus.mcacrime.report.PlayerCrimeReportService.openTargetedFromCommand(c.getSource().getPlayerOrException())))
                .then(Commands.literal("reports").executes(c -> dev.otectus.mcacrime.report.PlayerCrimeReportService.openReports(c.getSource().getPlayerOrException())))
                .then(Commands.literal("news")
                        .then(Commands.literal("on").executes(c -> dev.otectus.mcacrime.news.CrimeNewsService.preference(c.getSource().getPlayerOrException(), true)))
                        .then(Commands.literal("off").executes(c -> dev.otectus.mcacrime.news.CrimeNewsService.preference(c.getSource().getPlayerOrException(), false)))
                        .then(Commands.literal("status").executes(c -> dev.otectus.mcacrime.news.CrimeNewsService.status(c.getSource().getPlayerOrException())))
                        .then(Commands.literal("category")
                                .then(Commands.argument("category", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                                java.util.List.of("reports", "arrests", "escapes", "outcomes"), b))
                                        .then(Commands.literal("on").executes(c -> dev.otectus.mcacrime.news.CrimeNewsService.setCategory(
                                                c.getSource().getPlayerOrException(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "category"), true)))
                                        .then(Commands.literal("off").executes(c -> dev.otectus.mcacrime.news.CrimeNewsService.setCategory(
                                                c.getSource().getPlayerOrException(),
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(c, "category"), false))))))
                .then(Commands.literal("collectbounty").executes(ctx -> BountyService.collect(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("karma")
                        .executes(CrimeCommand::karma))
                .then(Commands.literal("status")
                        .executes(CrimeCommand::status))
                .then(Commands.literal("payfine")
                        .executes(CrimeCommand::payFine))
                .then(Commands.literal("surrender")
                        .executes(CrimeCommand::surrender))
                .then(Commands.literal("ransom")
                        .executes(CrimeCommand::ransom))
                .then(Commands.literal("payransom")
                        .executes(CrimeCommand::payRansom)
                        .then(Commands.argument("target", StringArgumentType.string())
                                .executes(CrimeCommand::payRansomSelected)))
                .then(Commands.literal("declineransom")
                        .executes(CrimeCommand::declineRansom)
                        .then(Commands.argument("target", StringArgumentType.string())
                                .executes(CrimeCommand::declineRansomSelected)))
                .then(Commands.literal("mug")
                        .executes(CrimeCommand::mug))
                .then(Commands.literal("escape")
                        .executes(CrimeCommand::escape))
                .then(Commands.literal("callhelp")
                        .executes(CrimeCommand::callHelp))
                .then(Commands.literal("releasecaptive")
                        .executes(CrimeCommand::releaseCaptive))
                .then(Commands.literal("query")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(CrimeCommand::query)))
                .then(Commands.literal("validate")
                        .requires(src -> src.hasPermission(3))
                        .executes(CrimeCommand::validate))
                .then(Commands.literal("ledger")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("target", StringArgumentType.string())
                                .suggests(CaseCommand.SUGGEST_SUSPECTS)
                                .executes(CrimeCommand::ledger)))
                .then(Commands.literal("reload")
                        .requires(src -> src.hasPermission(3))
                        .executes(CrimeCommand::reload))
                .then(Commands.literal("clearheat")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(CrimeCommand::clearHeat)))
                .then(Commands.literal("clear").requires(src -> src.hasPermission(3))
                        .then(Commands.literal("memory")
                                .then(Commands.argument("villager", EntityArgument.entity())
                                        .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                                            if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(ctx.getSource().getServer())) return 0;
                                            var target = EntityArgument.getEntity(ctx, "villager");
                                            var offender = EntityArgument.getPlayer(ctx, "player");
                                            var data = CrimeWorldData.get(ctx.getSource().getServer());
                                            data.villagerProfile(target.getUUID()).ifPresent(profile -> profile.clearMemories(offender.getUUID()));
                                            data.setDirty();
                                            ctx.getSource().sendSuccess(() -> Component.literal("Cleared crime memories for this villager and player."), true);
                                            return 1;
                                        })))))
                .then(Commands.literal("set")
                        // Command blocks have level 2 and need heat for scripted crime areas.
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("karma")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("value", IntegerArgumentType.integer())
                                                .executes(CrimeCommand::setKarma))))
                        .then(Commands.literal("heat")
                                .then(Commands.argument("target", EntityArgument.player())
                                        .then(Commands.argument("value", IntegerArgumentType.integer(0))
                                                .executes(CrimeCommand::setHeat)))))
                .then(Commands.literal("jail")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("target", EntityArgument.player())
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1))
                                        .executes(CrimeCommand::jail))))
                .then(Commands.literal("release")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(CrimeCommand::release)))
                .then(Commands.literal("repair")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(ctx -> repair(ctx, false))
                                .then(Commands.literal("inspect")
                                        .executes(ctx -> repair(ctx, true)))))
                .then(Commands.literal("assignjail")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> assignJail(ctx, McaCrimeConfig.COMMON.jailRadiusDefault.get()))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                                        .executes(ctx -> assignJail(ctx, IntegerArgumentType.getInteger(ctx, "radius"))))))
                .then(Commands.literal("job")
                        .requires(src -> src.hasPermission(3))
                        // 0.8.0: an optional single-entity target. Without one the operator's aim decides
                        // (CrimeTargetResolver); with one, exactly that entity is used, and from the
                        // console a target is required.
                        .then(Commands.literal("assign")
                                .then(Commands.literal("thief")
                                        .executes(ctx -> assignJob(ctx, CriminalJob.THIEF, null))
                                        .then(Commands.argument("target", EntityArgument.entity())
                                                .executes(ctx -> assignJob(ctx, CriminalJob.THIEF,
                                                        EntityArgument.getEntity(ctx, "target")))))
                                .then(Commands.literal("fence")
                                        .executes(ctx -> assignJob(ctx, CriminalJob.FENCE, null))
                                        .then(Commands.argument("target", EntityArgument.entity())
                                                .executes(ctx -> assignJob(ctx, CriminalJob.FENCE,
                                                        EntityArgument.getEntity(ctx, "target"))))))
                        .then(Commands.literal("clear")
                                .executes(ctx -> assignJob(ctx, CriminalJob.NONE, null))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(ctx -> assignJob(ctx, CriminalJob.NONE,
                                                EntityArgument.getEntity(ctx, "target")))))
                        .then(Commands.literal("list")
                                .executes(CrimeCommand::listJobs)))
                .then(Commands.literal("warrant")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(CrimeCommand::warrant)))
                .then(Commands.literal("bounty")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(CrimeCommand::bounty)))
                .then(Commands.literal("mugtest")
                        .requires(src -> src.hasPermission(3))
                        .executes(CrimeCommand::mugTest))
                .then(Commands.literal("duty")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("inspect")
                                .executes(ctx -> dutyInspect(ctx, null))
                                .then(Commands.argument("village", StringArgumentType.word())
                                        .executes(ctx -> dutyInspect(ctx,
                                                StringArgumentType.getString(ctx, "village")))))
                        .then(Commands.literal("suggest")
                                .executes(ctx -> dutySuggest(ctx, null))
                                .then(Commands.argument("village", StringArgumentType.word())
                                        .executes(ctx -> dutySuggest(ctx,
                                                StringArgumentType.getString(ctx, "village"))))))
                .then(JailFacilityCommand.attach(Commands.literal("facility"))
                        .requires(src -> src.hasPermission(2) || src.getEntity() instanceof ServerPlayer)
                        .then(Commands.literal("list")
                                .requires(src -> src.hasPermission(2))
                                 .executes(ctx -> JailFacilityCommand.combined(ctx, ctx.getSource().getEntity() == null, 1))
                                .then(JailFacilityCommand.scope("here", false))
                                .then(JailFacilityCommand.scope("all", true))
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .executes(ctx -> facilityList(ctx,
                                                StringArgumentType.getString(ctx, "role")))))
                        .then(Commands.literal("validate")
                                .requires(src -> src.hasPermission(2))
                                .executes(CrimeCommand::facilityValidate))
                        .then(Commands.literal("assign")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .executes(ctx -> facilityAssign(ctx, null))
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(ctx -> facilityAssign(ctx,
                                                        BlockPosArgument.getSpawnablePos(ctx, "pos"))))))
                        .then(Commands.literal("recognise")
                                .requires(src -> src.hasPermission(3))
                                .executes(ctx -> facilityRecognise(ctx, null))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> facilityRecognise(ctx,
                                                BlockPosArgument.getSpawnablePos(ctx, "pos")))))
                        .then(Commands.literal("remove")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(CrimeCommand::facilityRemove))))
                .then(Commands.literal("property")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("list")
                                .executes(CrimeCommand::propertyList))
                        .then(Commands.literal("inspect")
                                .executes(ctx -> propertyInspect(ctx, null))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> propertyInspect(ctx,
                                                BlockPosArgument.getSpawnablePos(ctx, "pos")))))
                        .then(Commands.literal("protect")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("rule", StringArgumentType.word())
                                        .executes(ctx -> propertyProtect(ctx, null))
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(ctx -> propertyProtect(ctx,
                                                        BlockPosArgument.getSpawnablePos(ctx, "pos"))))))
                        .then(Commands.literal("release")
                                .requires(src -> src.hasPermission(3))
                                .executes(ctx -> propertyRelease(ctx, null))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> propertyRelease(ctx,
                                                BlockPosArgument.getSpawnablePos(ctx, "pos"))))))
                .then(Commands.literal("service")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("list")
                                .executes(ctx -> serviceList(ctx, null))
                                .then(Commands.argument("offender", EntityArgument.entity())
                                        .executes(ctx -> serviceList(ctx,
                                                EntityArgument.getEntity(ctx, "offender")))))
                        .then(Commands.literal("offer")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("offender", EntityArgument.entity())
                                        .then(Commands.argument("task", StringArgumentType.word())
                                                .executes(CrimeCommand::serviceOffer))))
                        .then(Commands.literal("cancel")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("contract", StringArgumentType.word())
                                        .executes(CrimeCommand::serviceCancel))))
                // The physical engine's operator commands (0.7.5 §3.14, M6.5). Inspection at level 2,
                // every mutating form at level 3. None of them is a release: taking a restraint off
                // with /crime restraint remove pardons nobody, and /crime release still means the
                // legal thing it always meant.
                .then(Commands.literal("restraint")
                        .then(Commands.literal("inspect")
                                .requires(src -> src.hasPermission(2))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::restraintInspect)))
                        .then(Commands.literal("apply")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .then(Commands.argument("definition", StringArgumentType.word())
                                                .executes(CrimeCommand::restraintApply))))
                        .then(Commands.literal("remove")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .then(Commands.argument("slot", StringArgumentType.word())
                                                .executes(CrimeCommand::restraintRemove)))))
                .then(Commands.literal("anchor")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.literal("set")
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .then(Commands.argument("holder", EntityArgument.entity())
                                                .executes(CrimeCommand::anchorSet))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::anchorRemove))))
                .then(Commands.literal("lock")
                        .then(Commands.literal("inspect")
                                .requires(src -> src.hasPermission(2))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(CrimeCommand::lockInspect)))
                        .then(Commands.literal("reset")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(CrimeCommand::lockReset))))
                // Capital sentencing (0.7.5 §3.19, M6.8). Inspection at level 2, every mutating form
                // at level 3: clemency and an execution order are operator acts, and the last of them
                // is the one place a sentence can be carried out without a device.
                .then(Commands.literal("capital")
                        .then(Commands.literal("inspect")
                                .requires(src -> src.hasPermission(2))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::capitalInspect)))
                        .then(Commands.literal("commute")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::capitalCommute)))
                        .then(Commands.literal("pardon")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::capitalPardon)))
                        .then(Commands.literal("execute")
                                .requires(src -> src.hasPermission(3))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(CrimeCommand::capitalExecute))))
                .then(Commands.literal("debug")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("capital")
                                .executes(CrimeCommand::debugCapital))
                        // MCA Capitals, the monarchy companion -- not "capital" above, which is punishment.
                        .then(Commands.literal("capitals")
                                .executes(DecreeCommand::debugCapitals))
                        .then(Commands.literal("restraints")
                                .executes(CrimeCommand::debugRestraints))
                        .then(Commands.literal("witness").executes(ctx -> debugAwareness(ctx, "witness", null))
                                .then(Commands.argument("villager", EntityArgument.entity()).executes(ctx -> debugAwareness(ctx, "witness", EntityArgument.getEntity(ctx, "villager")))))
                        .then(Commands.literal("threat").executes(ctx -> debugAwareness(ctx, "threat", null))
                                .then(Commands.argument("villager", EntityArgument.entity()).executes(ctx -> debugAwareness(ctx, "threat", EntityArgument.getEntity(ctx, "villager")))))
                        .then(Commands.literal("memory").executes(ctx -> debugAwareness(ctx, "memory", null))
                                .then(Commands.argument("villager", EntityArgument.entity()).executes(ctx -> debugAwareness(ctx, "memory", EntityArgument.getEntity(ctx, "villager")))))
                        .then(Commands.literal("crimeevents").executes(ctx -> {
                            var active = dev.otectus.mcacrime.ai.CrimeReactionService.snapshot();
                            for (var reaction : active) ctx.getSource().sendSuccess(() -> Component.literal(
                                    reaction.villagerId() + " " + reaction.state() + " observation=" + reaction.observationId()), false);
                            return active.size();
                        }))
                        .then(Commands.literal("thieves")
                                .executes(CrimeCommand::debugThieves))
                        .then(Commands.literal("thief")
                                .executes(ctx -> debugThief(ctx, null))
                                .then(Commands.argument("villager", EntityArgument.entity())
                                        .executes(ctx -> debugThief(ctx, EntityArgument.getEntity(ctx, "villager")))))
                        .then(Commands.literal("bounty")
                                .executes(CrimeCommand::debugBounty))
                        .then(Commands.literal("jobs")
                                .executes(CrimeCommand::debugJobs))
                        .then(Commands.literal("villager")
                                .executes(ctx -> debugVillager(ctx, null))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(ctx -> debugVillager(ctx, EntityArgument.getEntity(ctx, "target")))))
                        // 0.8.0: what a command would target, and why, without changing anything.
                        .then(Commands.literal("target")
                                .executes(ctx -> debugTarget(ctx, null))
                                .then(Commands.argument("target", EntityArgument.entity())
                                        .executes(ctx -> debugTarget(ctx, EntityArgument.getEntity(ctx, "target")))))
                        .then(Commands.literal("mca")
                                .executes(CrimeCommand::debugMca))
                        .then(Commands.literal("custody")
                                .executes(CrimeCommand::debugCustody))
                        .then(Commands.literal("actions")
                                .executes(CrimeCommand::debugActions))
                        .then(Commands.literal("integrations")
                                .executes(CrimeCommand::debugIntegrations))
                        .then(Commands.literal("guards")
                                .executes(CrimeCommand::debugGuards))
                        .then(Commands.literal("arrest")
                                .executes(CrimeCommand::debugArrest))
                        .then(Commands.literal("weapon")
                                .executes(CrimeCommand::debugWeapon))
                        .then(Commands.literal("compat")
                                .executes(CrimeCommand::debugCompat))
                        .then(Commands.literal("townstead")
                                .executes(CrimeCommand::debugTownsteadSummary)
                                .then(Commands.literal("entity")
                                        .executes(ctx -> debugTownsteadEntity(ctx, null))
                                        .then(Commands.argument("target", EntityArgument.entity())
                                                .executes(ctx -> debugTownsteadEntity(ctx,
                                                        EntityArgument.getEntity(ctx, "target")))))
                                .then(Commands.literal("village")
                                        .executes(CrimeCommand::debugTownsteadVillage)))
                        .then(Commands.literal("outbox")
                                .executes(ctx -> debugOutbox(ctx, false))
                                .then(Commands.literal("dead")
                                        .executes(ctx -> debugOutbox(ctx, true))))));
    }

    /**
     * Where an operator starts when an attack scores twice, or not at all. Reports presence, the
     * handshake, who owns detection, and what is stuck — and deliberately no UUIDs beyond operation
     * ids, so pasting the output into a bug report leaks nothing about players.
     */
    private static int debugIntegrations(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        source.sendSuccess(() -> Component.literal("mcacrime api v" + McaCrimeApi.getApiVersion()), false);
        source.sendSuccess(() -> Component.literal("reputation: installed="
                + ModList.get().isLoaded("mcareputation")
                + " enabled=" + McaCrimeConfig.COMMON.enableReputation.get()
                + " state=" + ReputationBridge.status()), false);
        source.sendSuccess(() -> Component.literal("  bridge available=" + ReputationBridge.isAvailable()
                + " holds detection authority=" + ReputationBridge.holdsAuthority()), false);
        if (ReputationBridge.isAvailable()) {
            // Asked afresh: an operator running this is usually checking what just changed.
            ReputationBridge.negotiate(source.getServer());
            source.sendSuccess(() -> Component.literal("  " + ReputationBridge.capabilities().describe()), false);
        }
        if (ReputationBridge.isAvailable() && !ReputationBridge.holdsAuthority()) {
            source.sendSuccess(() -> Component.literal(
                    "  villager assault/killing is still being recorded by MCA: Reputation itself; "
                            + "MCA: Crime is not producing those incidents.")
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        source.sendSuccess(() -> Component.literal("locks reforged: installed="
                + ModList.get().isLoaded("locks")
                + " enabled=" + McaCrimeConfig.COMMON.locksReforgedFenceTrades.get()
                + " state=" + LocksReforgedBridge.status()), false);
        source.sendSuccess(() -> Component.literal("  " + dev.otectus.mcacrime.compat.LocksPickHookStatus.describe(
                ModList.get().isLoaded("locks"))), false);
        source.sendSuccess(() -> Component.literal("mca quests: installed="
                + ModList.get().isLoaded("mcaquests")
                + " enabled=" + McaCrimeConfig.COMMON.mcaQuestsBounties.get()
                + " state=" + McaQuestsBridge.status()), false);

        CrimeWorldData data = CrimeWorldData.get(source.getServer());
        source.sendSuccess(() -> Component.literal("outbox: pending=" + data.pendingOperationCount()
                + " dead=" + data.deadLetterCount()), false);
        List<CrimeIntegrationOperation> dead = data.deadLetters();
        if (!dead.isEmpty()) {
            CrimeIntegrationOperation newest = dead.get(dead.size() - 1);
            source.sendSuccess(() -> Component.literal("  last failure: " + newest.target()
                    + " -> " + newest.lastError()).withStyle(ChatFormatting.RED), false);
        }
        return data.pendingOperationCount();
    }

    /**
     * Townstead's side of the same question: what is installed, what bound, and which of MCA: Crime's
     * Townstead-aware features are actually running.
     *
     * <p>Every line comes from {@link TownsteadDiagnostics}, which also backs the {@code [townstead]}
     * half of {@code /crime validate} — so the command and the validator cannot disagree about what a
     * setting needs or whether it is degraded.
     */
    private static int debugTownsteadSummary(CommandContext<CommandSourceStack> ctx) {
        return send(ctx.getSource(), TownsteadDiagnostics.summary());
    }

    /**
     * What Townstead knows about one villager. With no target, the villager the operator is looking at,
     * or the only one in view, under the same operator policy {@code /crime job} uses (0.8.0).
     */
    private static int debugTownsteadEntity(CommandContext<CommandSourceStack> ctx, @Nullable Entity selected)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        Entity target = selected != null ? selected : operatorTarget(source, null,
                CrimeTargetResolver.Policy.OPERATOR, "/crime debug townstead entity <target>");
        if (target == null) {
            return 0;
        }
        return send(source, TownsteadDiagnostics.entity(target));
    }

    /**
     * The entity an operator command means (0.8.0): the named one, checked for kind, or the resolver's
     * choice -- aim first, then the single visible candidate. Null after the reason has been sent.
     */
    @Nullable
    private static Entity operatorTarget(CommandSourceStack source, @Nullable Entity explicit,
                                         CrimeTargetResolver.Policy policy, String usage) {
        CrimeTargetResolver.Request request = CrimeTargetResolver.Request.of(policy,
                CrimeTargetResolver.Need.MCA_VILLAGER, usage);
        CrimeTargetResolver.Resolution resolution = explicit != null
                ? CrimeTargetResolver.explicit(explicit, source.getEntity(), request)
                : CrimeTargetResolver.implicit(source, request);
        if (!resolution.selected()) {
            source.sendFailure(resolution.explain());
            return null;
        }
        return resolution.entity();
    }

    /** The building and settlement at the caller's feet, plus Townstead's calendar for this server. */
    private static int debugTownsteadVillage(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return send(source, TownsteadDiagnostics.village(source.getLevel(),
                BlockPos.containing(source.getPosition())));
    }

    private static int send(CommandSourceStack source, List<String> lines) {
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return lines.size();
    }

    private static int debugAwareness(CommandContext<CommandSourceStack> ctx, String mode, Entity selected)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Entity target = operatorTarget(ctx.getSource(), selected, CrimeTargetResolver.Policy.OPERATOR,
                "/crime debug " + mode + " <villager>");
        if (!(target instanceof LivingEntity villager)) {
            return 0;
        }
        var server = ctx.getSource().getServer();
        if (mode.equals("threat")) {
            var context = dev.otectus.mcacrime.ai.ThreatContexts.build(villager, player,
                    dev.otectus.mcacrime.action.ActionSessionManager.activeCoerciveAgainst(villager.getUUID()).isPresent());
            var evaluation = dev.otectus.mcacrime.ai.ThreatEvaluator.evaluate(context, dev.otectus.mcacrime.ai.ThreatContexts.options());
            ctx.getSource().sendSuccess(() -> Component.literal(context + "\n" + evaluation), false);
        } else if (mode.equals("memory")) {
            for (var memory : McaCrimeApi.victimMemories(server, villager.getUUID(), player.getUUID()))
                ctx.getSource().sendSuccess(() -> Component.literal(memory.toString()), false);
        } else {
            for (var observation : CrimeWorldData.get(server).observationsBy(villager.getUUID()))
                ctx.getSource().sendSuccess(() -> Component.literal(observation.toString()), false);
        }
        return 1;
    }

    // --- criminal jobs (0.5.1) ---

    /**
     * Assigns or clears a criminal job on the villager the operator means.
     *
     * <p>0.8.0: "the one I am looking at" is now what the code does, not only what this comment used to
     * say. The resolver takes the villager under the crosshair within eight blocks; with nothing aimed,
     * the only MCA villager in clear view in that range; with several, it asks. A named target is used
     * exactly, from anywhere, including the console. The 0.7.x rule -- the nearest villager in an
     * inflated box -- changed a bystander behind the operator, a villager behind a wall, or one more than
     * ten blocks away in the box's corner.
     */
    private static int assignJob(CommandContext<CommandSourceStack> ctx, CriminalJob job,
                                 @Nullable Entity explicit) throws CommandSyntaxException {
        String usage = job == CriminalJob.NONE ? "/crime job clear <target>"
                : "/crime job assign " + job.id() + " <target>";
        Entity villager = operatorTarget(ctx.getSource(), explicit, CrimeTargetResolver.Policy.OPERATOR, usage);
        if (villager == null) {
            return 0;
        }
        MinecraftServer server = ctx.getSource().getServer();
        WorldCriminalJobService jobs = WorldCriminalJobService.of(server);
        Component name = McaCompat.getVillagerDisplayName(villager);
        if (job == CriminalJob.THIEF) {
            // 0.7.2: a Thief is a real occupation, so the operator path goes through the same
            // transition as every other route -- and says "pending validation" rather than "assigned"
            // when that is the truth (spec §9.4).
            var transition = jobs.requestThiefOccupation(dev.otectus.mcacrime.job.OccupationRequest.unbound(
                    villager.getUUID(), dev.otectus.mcacrime.job.OccupationSource.OPERATOR, false));
            if (transition.pending()) {
                ctx.getSource().sendSuccess(() -> Component.translatable(
                        "mcacrime.command.job.pending", name), true);
                return 1;
            }
            if (!transition.committed()) {
                ctx.getSource().sendFailure(Component.translatable("mcacrime.command.job.failed", name,
                        transition.reason().name().toLowerCase(java.util.Locale.ROOT)));
                return 0;
            }
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.job.assigned", name, job.id()),
                    true);
            return 1;
        }
        if (jobs.get(villager.getUUID()) == CriminalJob.THIEF) {
            var transition = jobs.retireOccupation(villager.getUUID(),
                    dev.otectus.mcacrime.job.OccupationSource.OPERATOR);
            if (transition.pending()) {
                ctx.getSource().sendSuccess(() -> Component.translatable(
                        "mcacrime.command.job.pending", name), true);
                return 1;
            }
            if (!transition.committed()) {
                ctx.getSource().sendFailure(Component.translatable("mcacrime.command.job.failed", name,
                        transition.reason().name().toLowerCase(java.util.Locale.ROOT)));
                return 0;
            }
            if (job == CriminalJob.NONE) {
                ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.job.cleared", name), true);
                return 1;
            }
        }
        // The typed result rather than the void delegate: a refusal used to be silent, so an operator
        // pointing /crime job fence at a guard was told "is now a fence" and nothing had happened.
        var outcome = jobs.tryAssign(villager.getUUID(), job, false);
        if (outcome.rejected()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.job.rejected", name,
                    Component.translatable(outcome.reason().messageKey())));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> job == CriminalJob.NONE
                ? Component.translatable("mcacrime.command.job.cleared", name)
                : Component.translatable("mcacrime.command.job.assigned", name, job.id()), true);
        return 1;
    }

    /** Every persisted criminal, loaded or not, bounded so a large save cannot flood chat. */
    private static int listJobs(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<CriminalVillagerRecord> records =
                List.copyOf(WorldCriminalJobService.of(source.getServer()).all());
        source.sendSuccess(() -> Component.translatable("mcacrime.command.job.list_header", records.size()), false);
        records.stream().limit(JOB_LIST_LIMIT).forEach(record -> source.sendSuccess(() -> Component.literal(
                        "  " + record.villager() + " " + record.job().id()
                                + " assignedDay=" + record.assignedDay()
                                + " lastSeenDay=" + record.lastSeenDay()
                                + (record.wildOrigin() ? " wild" : ""))
                .withStyle(ChatFormatting.DARK_GRAY), false));
        return records.size();
    }


    // --- warrants and bounties (0.5.1) ---

    /** What the law currently has open on somebody. The identity every bounty claim is keyed on. */
    private static int warrant(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        Warrant warrant = CrimeWorldData.get(ctx.getSource().getServer()).warrant(target.getUUID());
        if (warrant == null) {
            ctx.getSource().sendSuccess(() ->
                    Component.translatable("mcacrime.command.warrant.none", target.getName()), false);
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.warrant.status",
                target.getName(),
                warrant.open() ? "open" : "closed",
                warrant.revision(),
                warrant.topOffense() == null ? "-" : warrant.topOffense().toString()), false);
        return warrant.open() ? 1 : 0;
    }

    /**
     * What somebody is worth right now.
     *
     * <p>Reports nothing rather than zero when they are not eligible, because "no price on their
     * head" and "a price of nothing" are different answers and only one of them is a number.
     */
    private static int bounty(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        Optional<Long> quote = BountyService.quote(target);
        if (quote.isEmpty()) {
            ctx.getSource().sendSuccess(() ->
                    Component.translatable("mcacrime.command.warrant.none", target.getName()), false);
            return 0;
        }
        long amount = quote.get();
        ctx.getSource().sendSuccess(() ->
                Component.translatable("mcacrime.command.bounty.quote", target.getName(),
                        Currencies.active().format(amount)), false);
        return (int) Math.min(Integer.MAX_VALUE, amount);
    }

    /** Every open warrant and the most recent claims, for working out why a payout did or did not land. */
    private static int debugBounty(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        CrimeWorldData data = CrimeWorldData.get(source.getServer());
        source.sendSuccess(() -> Component.literal("bounty: enabled="
                + McaCrimeConfig.COMMON.bountyEnabled.get()
                + " kills=" + McaCrimeConfig.COMMON.payForKills.get()
                + " alive=" + McaCrimeConfig.COMMON.payForAliveCapture.get()
                + " claims=" + data.bountyClaims().size()), false);
        for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
            WarrantService.open(source.getServer(), player.getUUID()).ifPresent(warrant ->
                    source.sendSuccess(() -> Component.literal("  " + player.getGameProfile().getName()
                                    + " rev=" + warrant.revision()
                                    + " quote=" + BountyService.quote(player).map(String::valueOf).orElse("-"))
                            .withStyle(ChatFormatting.DARK_GRAY), false));
        }
        data.bountyClaims().values().stream()
                .sorted(Comparator.comparingLong(BountyClaimRecord::claimedAt).reversed())
                .limit(BOUNTY_CLAIM_LIST_LIMIT)
                .forEach(record -> source.sendSuccess(() -> Component.literal("  claim " + record.target()
                                + " rev=" + record.revision()
                                + " " + record.type().name().toLowerCase(Locale.ROOT)
                                + " reward=" + record.reward()
                                + " day=" + BountyClaimLedger.claimedDay(record))
                        .withStyle(ChatFormatting.DARK_GRAY), false));
        return data.bountyClaims().size();
    }

    // --- thieves (0.5.1) ---

    /**
     * Points the nearest thief at the caller.
     *
     * <p>A thief picks victims on a jittered scan and refuses anybody armed, so waiting for one to
     * choose you is a poor way to test four seconds of interaction. Everything after selection still
     * applies: guard risk, reach, the weapon check and the cancellable attempt event all run.
     */
    private static int mugTest(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MinecraftServer server = ctx.getSource().getServer();
        WorldCriminalJobService jobs = WorldCriminalJobService.of(server);
        AABB box = player.getBoundingBox().inflate(MUGTEST_RADIUS);
        Entity thief = player.level().getEntities(player, box, entity -> McaCompat.isMcaVillager(entity)
                        && jobs.get(entity.getUUID()) == CriminalJob.THIEF).stream()
                .min(Comparator.comparingDouble(entity -> entity.distanceToSqr(player)))
                .orElse(null);
        if (!(thief instanceof net.minecraft.world.entity.LivingEntity living)
                || !ThiefBehaviorService.forceTarget(living, player)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.mugtest.no_thief",
                    (int) MUGTEST_RADIUS));
            return 0;
        }
        Component name = McaCompat.getVillagerDisplayName(thief);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.mugtest.started", name), true);
        return 1;
    }

    /**
     * Every thief this server is currently driving, and every mugging in progress.
     *
     * <p>The think and scan schedules are in the output on purpose: spec §"Performance requirements"
     * asks for proof that no controller thinks every tick, and this is where an operator sees it.
     */
    private static int debugThieves(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<ThiefBehaviorController> controllers = ThiefBehaviorService.snapshot();
        List<NpcMugSession> sessions = NpcMuggingService.snapshot();
        long now = source.getServer().overworld().getGameTime();

        StringBuilder sb = new StringBuilder("Thief debug:");
        sb.append("\n  tracked=").append(controllers.size())
                .append(" muggings=").append(sessions.size())
                .append(" enableThieves=").append(dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(ctx.getSource().getServer()).thieves());
        for (ThiefBehaviorController controller : controllers) {
            sb.append("\n  ").append(controller.thiefId())
                    .append(" ").append(controller.state())
                    .append(" for ").append(controller.ticksInState(now)).append("t")
                    .append(" victim=").append(controller.victimId() == null ? "<none>" : controller.victimId())
                    .append(" risk=").append(String.format(java.util.Locale.ROOT, "%.2f",
                            controller.guardRisk().riskScore()))
                    .append(" guards=").append(controller.guardRisk().nearbyCount())
                    .append(" failures=").append(controller.failures())
                    .append(" role=").append(WorldCriminalJobService.of(source.getServer())
                            .evaluate(controller.thiefId(),
                                    dev.otectus.mcacrime.job.NpcMuggerEligibility.Context.EXECUTION)
                            .reason());
        }
        for (NpcMugSession session : sessions) {
            sb.append("\n  mug ").append(session.transactionId())
                    .append(" thief=").append(session.thiefId())
                    .append(" victim=").append(session.victimId())
                    .append(" ").append(session.progress()).append("/").append(session.requiredTicks());
        }
        String message = sb.toString();
        source.sendSuccess(() -> Component.literal(message), false);
        return controllers.size();
    }

    /**
     * One villager's whole theft eligibility (0.7.7), defaulting to the nearest MCA villager.
     *
     * <p>Reports the native profession beside the label MCA's own screen derives from it and the
     * clothing it wears, then the record, the facts and the exact condition that refuses -- so an
     * operator can tell an actual nitwit from a canonical Thief that somebody remembers as one, and a
     * stale record from a working Thief, without reading world data by hand.
     */
    private static int debugThief(CommandContext<CommandSourceStack> ctx, @Nullable Entity explicit)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        Entity villager = operatorTarget(source, explicit, CrimeTargetResolver.Policy.OPERATOR,
                "/crime debug thief <villager>");
        if (villager == null) {
            return 0;
        }
        WorldCriminalJobService jobs = WorldCriminalJobService.of(source.getServer());
        WorldCriminalJobService.ActorDiagnosis d = jobs.diagnose(villager);
        var record = d.record();
        var facts = d.facts();
        Entity shown = villager;
        source.sendSuccess(() -> Component.literal("Thief diagnostics for ").append(shown.getDisplayName())
                .append(Component.literal(" (" + shown.getUUID() + ")")), false);
        source.sendSuccess(() -> Component.literal("  native profession: "
                        + (d.nativeProfession() == null ? "<unreadable>" : d.nativeProfession()) + "  MCA shows: ")
                .append(Component.translatable(d.labelKey()))
                .append(Component.literal(" (" + d.labelKey() + ")")), false);
        source.sendSuccess(() -> Component.literal("  clothing: "
                + (d.clothing() == null ? "<unreadable>" : d.clothing())), false);
        source.sendSuccess(() -> Component.literal(record == null ? "  record: none"
                : "  record: job=" + record.job().id() + " status=" + record.status().id()
                        + " source=" + record.source().id()
                        + " worksite=" + (record.worksite() == null ? "<none>" : record.worksite().pos().toShortString())
                        + " previous=" + (record.previousProfessionId().isBlank() ? "<none>" : record.previousProfessionId())), false);
        source.sendSuccess(() -> Component.literal("  facts: adult=" + facts.adult() + " responder=" + facts.responder()
                + " classifiable=" + facts.classifiable() + " mcaVillager=" + facts.mcaVillager()
                + " established=" + WorldCriminalJobService.established(shown)), false);
        source.sendSuccess(() -> Component.literal(d.execution().eligible() ? "  may steal now: yes"
                : "  may steal now: no -- " + d.executionDetail()), false);
        source.sendSuccess(() -> Component.literal(d.assignment().eligible() ? "  may hold a criminal job: yes"
                : "  may hold a criminal job: no -- " + d.assignment().reason().name().toLowerCase(java.util.Locale.ROOT)), false);
        NpcMuggingService.sessionForThief(villager.getUUID()).ifPresent(session -> source.sendSuccess(() ->
                Component.literal("  mugging " + session.victimId() + " " + session.progress() + "/"
                        + session.requiredTicks()), false));
        return d.execution().eligible() ? 1 : 0;
    }

    /**
     * What the assignment sweep is working with here: the settings, the totals, and the nearest
     * villager's own eligibility.
     *
     * <p>Without the last part the only signal that assignment works is waiting for a thief to appear,
     * and "nothing has happened yet" and "nothing can ever happen" look identical from the outside.
     */
    private static int debugJobs(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MinecraftServer server = ctx.getSource().getServer();
        WorldCriminalJobService jobs = WorldCriminalJobService.of(server);
        int thieves = 0;
        int fences = 0;
        for (CriminalVillagerRecord record : jobs.all()) {
            if (record.job() == CriminalJob.THIEF) thieves++;
            if (record.job() == CriminalJob.FENCE) fences++;
        }
        StringBuilder sb = new StringBuilder("Criminal jobs debug:");
        sb.append("\n  thieves=").append(thieves).append(" fences=").append(fences);
        sb.append("\n  enableThieves=").append(dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(ctx.getSource().getServer()).thieves())
                .append(" enableFences=").append(McaCrimeConfig.COMMON.enableFences.get());
        sb.append("\n  presentThief=").append(McaCrimeConfig.COMMON.presentThiefAsMcaProfession.get())
                .append(" presentFence=").append(McaCrimeConfig.COMMON.presentFenceAsMcaProfession.get());
        CrimeTargetResolver.Resolution aimed = CrimeTargetResolver.resolve(player, CrimeTargetResolver.Request.of(
                CrimeTargetResolver.Policy.OPERATOR, CrimeTargetResolver.Need.MCA_VILLAGER, "/crime debug thief <villager>"));
        Entity villager = aimed.entity();
        if (!aimed.selected()) {
            sb.append("\n  target: ").append(aimed.outcome().id()).append(" (")
                    .append(aimed.request().policy().rangeText()).append(" blocks)");
        } else {
            sb.append("\n  target=").append(villager.getUUID())
                    .append(" job=").append(jobs.get(villager.getUUID()).id())
                    .append(" adult=").append(McaCompat.isAdultVillager(villager))
                    .append(" law=").append(McaCompat.isGuard(villager) || McaCompat.isArcher(villager))
                    .append(" village=").append(McaCompat.getHomeVillageId(villager).stream()
                            .mapToObj(Integer::toString).findFirst().orElse("<none>"));
        }
        String message = sb.toString();
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
        return thieves + fences;
    }

    private static int debugActions(CommandContext<CommandSourceStack> ctx) {
        int active = dev.otectus.mcacrime.action.ActionSessionManager.activeCount();
        ctx.getSource().sendSuccess(() -> Component.literal("active action sessions: " + active), false);
        return active;
    }

    /** Lists queued or given-up-on cross-mod writes, bounded so a big backlog cannot flood chat. */
    private static int debugOutbox(CommandContext<CommandSourceStack> ctx, boolean deadOnly) {
        CommandSourceStack source = ctx.getSource();
        CrimeWorldData data = CrimeWorldData.get(source.getServer());
        List<CrimeIntegrationOperation> entries = deadOnly
                ? data.deadLetters()
                : data.dueOperations(source.getServer().overworld().getGameTime(), 20);
        source.sendSuccess(() -> Component.literal((deadOnly ? "dead letters: " : "due now: ")
                + entries.size()), false);
        entries.stream().limit(20).forEach(operation -> source.sendSuccess(() -> Component.literal(
                        "  " + operation.operationId() + " " + operation.action().getPath()
                                + " attempts=" + operation.attempts()
                                + (operation.lastError().isEmpty() ? "" : " last=" + operation.lastError()))
                .withStyle(ChatFormatting.DARK_GRAY), false));
        return entries.size();
    }

    // --- player reads ---

    private static int karma(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        long karma = CrimeState.getKarma(player);
        Band band = CrimeState.getBand(player);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.karma", karma, bandComponent(band)), false);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        sendStatus(ctx.getSource(), player);
        return 1;
    }

    private static int query(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.query.header", target.getName()), false);
        sendStatus(ctx.getSource(), target);
        return 1;
    }

    private static void sendStatus(CommandSourceStack src, ServerPlayer player) {
        long karma = CrimeState.getKarma(player);
        Band band = CrimeState.getBand(player);
        long heat = CrimeState.getHeat(player);
        boolean wanted = CrimeState.isWanted(player);
        src.sendSuccess(() -> Component.translatable("mcacrime.command.status.karma", karma, bandComponent(band)), false);
        Component wantedSuffix = wanted
                ? Component.translatable("mcacrime.command.status.wanted").withStyle(ChatFormatting.RED)
                : Component.empty();
        src.sendSuccess(() -> Component.translatable("mcacrime.command.status.heat", heat, wantedSuffix), false);
        long jailTicks = JailService.remainingTicks(player);
        Component jailInfo;
        if (jailTicks > 0) {
            String s = (jailTicks / 20L) + "s" + (LegalTarget.isEscapedPrisoner(player) ? " (escaped)" : "");
            jailInfo = Component.literal(s);
        } else {
            jailInfo = Component.translatable("mcacrime.command.status.jail.none");
        }
        src.sendSuccess(() -> Component.translatable("mcacrime.command.status.jail", jailInfo), false);
        sendSentence(src, player);
        // Royal decrees (0.7.8): local wanted orders, listed apart from Heat and the global Wanted flag.
        for (Component line : dev.otectus.mcacrime.decree.DecreeService.statusLines(player)) {
            src.sendSuccess(() -> line, false);
        }
        // Guard duty & active patrol waypoints (0.8.1).
        for (Component line : dev.otectus.mcacrime.guard.GuardService.crimeStatusLines(player)) {
            src.sendSuccess(() -> line, false);
        }
    }

    /**
     * Why a prisoner is held and how they get out (0.7.7): the charges the sentence was handed down for,
     * the time left and why it is paused if it is, the Heat it answers for, and the ways out that exist.
     */
    private static void sendSentence(CommandSourceStack src, ServerPlayer player) {
        var jail = CrimeCapabilities.get(player).map(dev.otectus.mcacrime.state.PlayerCrimeData::getJail).orElse(null);
        MinecraftServer server = player.getServer();
        if (jail == null || server == null) {
            return;
        }
        src.sendSuccess(() -> Component.translatable("mcacrime.command.status.sentence",
                dev.otectus.mcacrime.util.TickFormat.compact(jail.getRemainingOnlineTicks())), false);
        if (jail.isEscaped()) {
            String pause = jail.isCuffEscape() ? "cuff_escape"
                    : jail.isTemporaryCell() && dev.otectus.mcacrime.jail.HoldingCellService.existingFor(server,
                            player.getUUID()) == null ? "cell_gone" : "escaped";
            src.sendSuccess(() -> Component.translatable("mcacrime.command.status.sentence.paused." + pause)
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        var law = CrimeWorldData.get(server).sentenceDecision(jail.getSentenceId());
        if (law != null) {
            src.sendSuccess(law::message, false);
            if (law.capital() && !CrimeWorldData.get(server).sentenceKind(jail.getSentenceId()).capital())
                src.sendSuccess(() -> Component.translatable("mcacrime.law.commuted"), false);
        }
        var cases = CrimeWorldData.get(server).casesForSentence(player.getUUID(), jail.getSentenceId());
        if (cases.isEmpty()) {
            src.sendSuccess(() -> Component.translatable("mcacrime.command.status.sentence.heat_only"), false);
        } else {
            net.minecraft.network.chat.MutableComponent list = Component.empty();
            for (int i = 0; i < cases.size(); i++) {
                var type = cases.get(i).type();
                if (i > 0) list.append(Component.literal(", "));
                list.append(Component.translatableWithFallback(CrimeTypeRegistry.translationKey(type), CrimeTypeRegistry.display(type)));
            }
            src.sendSuccess(() -> Component.translatable("mcacrime.command.status.sentence.charges", list), false);
        }
        long obligation = dev.otectus.mcacrime.jail.JailService.sentenceHeat(player);
        src.sendSuccess(() -> Component.translatable("mcacrime.command.status.sentence.heat", obligation), false);
        boolean bail = McaCrimeConfig.COMMON.enableBail.get()
                && !(dev.otectus.mcacrime.ledger.CapitalSentenceService.refusesBail()
                && CrimeWorldData.get(server).sentenceKind(jail.getSentenceId()).capital());
        src.sendSuccess(() -> bail
                ? Component.translatable("mcacrime.command.status.sentence.options_bail",
                        dev.otectus.mcacrime.economy.Currencies.active().format(
                                dev.otectus.mcacrime.action.handler.BailActionHandler.cost(jail)))
                : Component.translatable("mcacrime.command.status.sentence.options"), false);
    }

    /**
     * Inspects, and unless asked only to inspect repairs, a player stuck in or around a jail (0.7.7).
     * Every repair is idempotent and none forgives a crime; see JailRecovery.
     */
    private static int repair(CommandContext<CommandSourceStack> ctx, boolean inspectOnly) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        var findings = inspectOnly ? dev.otectus.mcacrime.jail.JailRecovery.inspect(target)
                : dev.otectus.mcacrime.jail.JailRecovery.repair(target, false);
        if (findings.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.repair.none", target.getName()), true);
        }
        for (var finding : findings) {
            String outcome = inspectOnly ? "mcacrime.repair.found"
                    : finding.repairable() ? "mcacrime.repair.repaired" : "mcacrime.repair.reported";
            ctx.getSource().sendSuccess(() -> Component.translatable(outcome,
                    Component.translatable(finding.messageKey())), true);
        }
        sendStatus(ctx.getSource(), target);
        return findings.size();
    }

    // --- op mutators (all via CrimeState) ---

    private static int setKarma(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        int value = IntegerArgumentType.getInteger(ctx, "value");
        CrimeState.setKarma(target, value, KarmaSource.ADMIN);
        Band band = CrimeState.getBand(target);
        long karma = CrimeState.getKarma(target);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.set.karma",
                target.getName(), karma, bandComponent(band)), true);
        return 1;
    }

    private static int setHeat(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        int value = IntegerArgumentType.getInteger(ctx, "value");
        CrimeState.setHeat(target, value);
        long heat = CrimeState.getHeat(target);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.set.heat",
                target.getName(), heat), true);
        return 1;
    }

    private static int clearHeat(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        CrimeState.clearHeat(target);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.clearheat", target.getName()), true);
        return 1;
    }

    private static int validate(CommandContext<CommandSourceStack> ctx) {
        var server = ctx.getSource().getServer();
        var news = dev.otectus.mcacrime.state.world.CrimeWorldData.get(server).news();
        var reports = dev.otectus.mcacrime.report.PlayerReportData.get(server);
        ctx.getSource().sendSuccess(() -> Component.literal("Village justice: settings="
                + dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(server).sourceName()
                + "; combat=" + dev.otectus.mcacrime.compat.mca.NativeJusticeCapabilities.status()
                + "; native hooks=" + dev.otectus.mcacrime.mixin.mca.McaJusticeMixinPlugin.APPLIED
                + "; native degraded=" + dev.otectus.mcacrime.mixin.mca.McaJusticeMixinPlugin.DEGRADED
                + "; mailbox=" + dev.otectus.mcacrime.compat.McaMailBridge.status()
                + "; Reputation exemption=" + dev.otectus.mcacrime.compat.ReputationExemptionBridge.status()
                + "; reports=" + reports.reportCount() + "; pending dispatch=" + reports.pendingDispatchCount()
                + "; news facts=" + news.facts.size() + "; retained envelopes=" + news.envelopes.size()
                + "; dropped optional news=" + news.dropped), false);
        ctx.getSource().sendSuccess(() -> Component.literal("MCA Capitals: " + dev.otectus.mcacrime.compat.CapitalsBridge.status()
                + "; royal decrees " + dev.otectus.mcacrime.compat.CapitalsDiagnostics.decreeState()), false);
        // 0.8.0 review: where prisoners go, and why a permanent-only world might have nowhere.
        var jailStore = dev.otectus.mcacrime.state.world.CrimeWorldData.get(server).store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
        long nowTick = server.overworld().getGameTime();
        int activeJails = 0;
        int validSlots = 0;
        int freeValidSlots = 0;
        int brokenSlots = 0;
        for (var pj : jailStore.jails()) {
            if (!pj.active()) {
                continue;
            }
            activeJails++;
            for (var slot : pj.slots()) {
                if (slot.valid()) {
                    validSlots++;
                    if (jailStore.at(pj.id(), slot.index(), nowTick) == null) {
                        freeValidSlots++;
                    }
                } else {
                    brokenSlots++;
                }
            }
        }
        int sPending = 0;
        int sFailed = 0;
        int sDeferred = 0;
        int sReady = 0;
        String firstPending = null;
        for (var rec : jailStore.settlements()) {
            switch (rec.status()) {
                case COMMISSIONED, ADOPTED -> sReady++;
                case PENDING -> {
                    sPending++;
                    if (firstPending == null) {
                        firstPending = rec.providerId() + "/" + rec.styleId() + "@"
                                + rec.center().toShortString() + " (" + rec.pendingReason() + ")";
                    }
                }
                case FAILED_NO_SITE -> {
                    sFailed++;
                    if (firstPending == null) {
                        long waitTicks = Math.max(0L, rec.nextRetryTick() - nowTick);
                        firstPending = rec.providerId() + "/" + rec.styleId() + "@"
                                + rec.center().toShortString() + " (" + rec.pendingReason()
                                + ", retry in " + waitTicks + "t)";
                    }
                }
                case DEFERRED_ABANDONED -> sDeferred++;
                default -> { }
            }
        }
        String finalFirstPending = firstPending;
        int finalActiveJails = activeJails;
        int finalValidSlots = validSlots;
        int finalFreeValidSlots = freeValidSlots;
        int finalBrokenSlots = brokenSlots;
        int finalSReady = sReady;
        int finalSPending = sPending;
        int finalSFailed = sFailed;
        int finalSDeferred = sDeferred;
        ctx.getSource().sendSuccess(() -> Component.literal("Jails: policy=" + jailStore.policy()
                + "; worldAutoCommission=" + jailStore.autoCommission()
                + "; backfillActive=" + jailStore.backfillActive()
                + " (config autoCommission=" + McaCrimeConfig.COMMON.autoCommissionVillageJails.get()
                + ", buildHoldingCell=" + McaCrimeConfig.COMMON.buildHoldingCell.get()
                + ", emergencyTemporaryFallback=" + McaCrimeConfig.COMMON.emergencyTemporaryFallback.get() + ")"
                + "; activeJails=" + finalActiveJails + "/" + jailStore.jails().size()
                + "; slots=" + finalFreeValidSlots + "/" + finalValidSlots + " free valid"
                + (finalBrokenSlots > 0 ? " (" + finalBrokenSlots + " broken)" : "")
                + "; settlements=" + jailStore.settlements().size()
                + " (ready=" + finalSReady + ", pending=" + finalSPending
                + ", failed=" + finalSFailed + ", deferred=" + finalSDeferred + ")"
                + "; MCA village geometry=" + dev.otectus.mcacrime.compat.mca.McaHandles.villageGeometryAvailable()
                + (finalFirstPending != null ? "; nextPending=" + finalFirstPending : "")
                + (jailStore.policy() == dev.otectus.mcacrime.facility.JailProvisioning.PERMANENT_ONLY
                        && finalValidSlots == 0
                        ? "; WARNING: permanent-only with 0 valid permanent slots — arrests will refuse unless a jail or manual anchor is available"
                        : "")),
                false);
        List<String> problems = ConfigValidator.validateCurrentConfig();
        if (problems.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.validate.ok"), false);
            return 1;
        }
        ctx.getSource().sendFailure(Component.translatable("mcacrime.command.validate.header", problems.size()));
        problems.forEach(p -> ctx.getSource().sendFailure(Component.literal(" - " + p)));
        return 0;
    }

    private static int ledger(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        var cases = data.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class);
        CaseCommand.SuspectLookup lookup = CaseCommand.resolveSuspect(
                src, data, cases, StringArgumentType.getString(ctx, "target"));
        if (!lookup.ok() || lookup.uuid() == null) {
            src.sendFailure(Component.literal(lookup.error() == null ? "Target not found." : lookup.error()));
            return 0;
        }
        List<CrimeRecord> records = CrimeLedger.forOffender(server, lookup.uuid());
        Component label = Component.literal(lookup.label());
        if (records.isEmpty()) {
            src.sendSuccess(() -> Component.translatable("mcacrime.command.ledger.none", label), false);
            return 0;
        }
        src.sendSuccess(() -> Component.translatable("mcacrime.command.ledger.header", label, records.size()), false);
        records.forEach(r -> {
            var meta = cases.metadata(r.id());
            String ref = meta == null ? r.id().toString().substring(0, 8) : meta.shortRef();
            src.sendSuccess(() -> Component.literal(" - [" + ref + "] " + formatRecord(r)), false);
        });
        return records.size();
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        MinecraftServer server = src.getServer();
        src.sendSuccess(() -> Component.translatable("mcacrime.command.reload.start"), true);
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenCompleteAsync((result, failure) -> {
                    if (failure != null) {
                        src.sendFailure(Component.literal("Reload failed. See the server log."));
                    } else if (!CrimeTypeRegistry.lastErrors().isEmpty()) {
                        src.sendFailure(Component.literal("Law reload rejected. Run /crime validate. "
                                + CrimeTypeRegistry.lastErrors().get(0)));
                    } else {
                        src.sendSuccess(() -> Component.translatable("mcacrime.command.reload.done",
                                CrimeTypeRegistry.size(), 0), true);
                    }
                }, server);
        return 1;
    }

    private static String formatRecord(CrimeRecord r) {
        String village = r.villageId().isPresent() ? Integer.toString(r.villageId().getAsInt()) : "-";
        return r.type().toString()
                + (r.witnessed() ? " [witnessed]" : " [unwitnessed]")
                + " karma=" + r.karmaDelta() + " heat=" + r.heatGenerated()
                + " village=" + village
                + " " + r.resolution().name().toLowerCase(java.util.Locale.ROOT)
                + " @" + r.timeCommitted();
    }

    // --- player action fallbacks ---
    //
    // Every one of these is an accessibility path into the same server action contract the UI uses
    // (spec §8.5). None of them touches a service directly any more: a command must not be able to
    // skip a target lock, a nonce, a cooldown, or a replay check that a menu click applies.

    private static int payFine(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.startSelfFromCommand(
                ctx.getSource().getPlayerOrException(), CrimeActionIds.SETTLE_CASE);
    }

    private static int surrender(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.startSelfFromCommand(
                ctx.getSource().getPlayerOrException(), CrimeActionIds.SURRENDER);
    }

    private static int ransom(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.demandRansomFromCommand(ctx.getSource().getPlayerOrException());
    }

    private static int payRansom(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (RansomService.hasPendingDemandFor(player.getServer(), player.getUUID())) {
            return RansomService.pay(player, null);
        }
        return CrimeActionService.startSelfFromCommand(player, CrimeActionIds.PAY_RANSOM);
    }

    private static int payRansomSelected(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return RansomService.pay(
                ctx.getSource().getPlayerOrException(),
                StringArgumentType.getString(ctx, "target"));
    }

    private static int declineRansom(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return RansomService.decline(ctx.getSource().getPlayerOrException(), null);
    }

    private static int declineRansomSelected(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return RansomService.decline(
                ctx.getSource().getPlayerOrException(),
                StringArgumentType.getString(ctx, "target"));
    }

    private static int mug(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.startMugFromCommand(ctx.getSource().getPlayerOrException());
    }

    /**
     * A subject's request to work their way out of what is physically on them (0.7.5 §5.4).
     *
     * <p>No longer a timed roll: one bounded struggle input through {@code restraint/EscapeService},
     * identical in rules and rate to the one a key press sends. Escaping kidnapping is still no crime
     * (§8.1); escaping a cell is still {@code JailService}'s to file.
     */
    private static int escape(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.startSelfFromCommand(
                ctx.getSource().getPlayerOrException(), CrimeActionIds.ESCAPE);
    }

    private static int callHelp(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.startSelfFromCommand(
                ctx.getSource().getPlayerOrException(), CrimeActionIds.CALL_FOR_HELP);
    }

    private static int releaseCaptive(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return CrimeActionService.releaseOwnedCaptives(ctx.getSource().getPlayerOrException());
    }

    // --- op jail control (all via JailService — server-authoritative, idempotent) ---

    private static int jail(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
        if (JailService.jail(target, ticks, null)) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.jail.ok", target.getName(), ticks), true);
            return 1;
        }
        ctx.getSource().sendFailure(Component.translatable("mcacrime.command.jail.refused", target.getName()));
        return 0;
    }

    /** The universal "free this player" backstop (§8.4): clears jail AND any kidnapping custody (as captive or captor). */
    private static int release(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
        MinecraftServer server = ctx.getSource().getServer();
        boolean did = false;
        if (JailService.isJailed(target)) {
            JailService.release(target, ReleaseReason.ADMIN);
            did = true;
        }
        if (server != null) {
            if (CustodyRegistry.isCaptive(server, target.getUUID())) {
                CustodyService.release(server, target.getUUID(), CustodyReleaseReason.ADMIN);
                did = true;
            }
            for (CustodyRecord held : CustodyRegistry.byOwner(server, target.getUUID())) {
                CustodyService.release(server, held.getCaptive(), CustodyReleaseReason.ADMIN);
                did = true;
            }
            if (!JailService.isJailed(target)) {
                var arrest = dev.otectus.mcacrime.enforcement.ArrestStates.of(target);
                if (arrest != null || dev.otectus.mcacrime.facility.PermanentJails.holds(server, target.getUUID())
                        || dev.otectus.mcacrime.jail.HoldingCellService.existingFor(server, target.getUUID()) != null) {
                    did = true;
                }
                dev.otectus.mcacrime.enforcement.EscortService.forget(target.getUUID());
                dev.otectus.mcacrime.enforcement.ArrestStates.clear(target);
                dev.otectus.mcacrime.enforcement.GuardChallengeService.standDown(target);
                dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(server, target.getUUID());
                dev.otectus.mcacrime.facility.PermanentJails.releaseFor(server, target.getUUID());
                dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, target.getUUID());
            }
        }
        if (did) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.release.ok", target.getName()), true);
            return 1;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.release.notjailed", target.getName()), false);
        return 0;
    }

    private static int assignJail(CommandContext<CommandSourceStack> ctx, int radius) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        CommandSourceStack src = ctx.getSource();
        ResourceLocation dim = src.getLevel().dimension().location();
        JailRegistry.assign(src.getServer(), new JailAnchor(pos, dim, radius));
        src.sendSuccess(() -> Component.translatable("mcacrime.command.assignjail.ok", pos.toShortString(), radius), true);
        return 1;
    }

    // --- op debug: exercises the whole McaCompat adapter end-to-end ---

    private static int debugVillager(CommandContext<CommandSourceStack> ctx, @Nullable Entity explicit) {
        CommandSourceStack source = ctx.getSource();
        Entity target = operatorTarget(source, explicit, CrimeTargetResolver.Policy.DIAGNOSTIC,
                "/crime debug villager <target>");
        if (target == null) {
            return 0;
        }
        String profession = McaCompat.getProfessionId(target).map(net.minecraft.resources.ResourceLocation::toString).orElse("<none>");
        String villageId = McaCompat.getHomeVillageId(target).stream().mapToObj(Integer::toString).findFirst().orElse("<none>");
        // Hearts are a relationship with one player, so the line needs a player to ask about; from the
        // console it says so instead of printing a zero that would read as a real value.
        String hearts = source.getEntity() instanceof ServerPlayer player
                ? Integer.toString(McaCompat.getHearts(player, target)) : "<run as a player>";
        String message = "MCA villager debug:"
                + "\n  uuid=" + McaCompat.getVillagerUuid(target)
                + "\n  name=" + McaCompat.getVillagerDisplayName(target).getString()
                + "\n  profession=" + profession
                + "\n  adult=" + McaCompat.isAdultVillager(target)
                + "\n  isGuard=" + McaCompat.isGuard(target)
                + "\n  hearts=" + hearts
                + "\n  villageId=" + villageId;
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /**
     * What a command would target from here, and why (0.8.0). Read-only: names the selection mode, the
     * entity's registry id, the distance and sight line, MCA's identity answer and binding, and the
     * outcome each policy reaches -- the facts behind a "no villager" report, without any case data.
     */
    private static int debugTarget(CommandContext<CommandSourceStack> ctx, @Nullable Entity explicit) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getEntity() instanceof ServerPlayer p ? p : null;
        var operator = CrimeTargetResolver.Request.of(CrimeTargetResolver.Policy.OPERATOR,
                CrimeTargetResolver.Need.MCA_VILLAGER, "/crime debug target <target>");
        var gameplay = CrimeTargetResolver.Request.of(CrimeTargetResolver.Policy.GAMEPLAY,
                CrimeTargetResolver.Need.MCA_VILLAGER, "/crime mug");
        var responder = CrimeTargetResolver.Request.of(CrimeTargetResolver.Policy.GAMEPLAY,
                CrimeTargetResolver.Need.RESPONDER, "/crime report");
        CrimeTargetResolver.Resolution chosen = explicit != null
                ? CrimeTargetResolver.explicit(explicit, source.getEntity(), operator)
                : CrimeTargetResolver.implicit(source, operator);
        source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.header",
                CrimeTargetResolver.Policy.GAMEPLAY.rangeText(), CrimeTargetResolver.Policy.OPERATOR.rangeText()), false);
        source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.selection",
                chosen.mode().id(), chosen.outcome().id()), false);
        Entity entity = chosen.entity();
        if (entity != null) {
            String type = String.valueOf(net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getKey(entity.getType()));
            String distance = chosen.distance() < 0 ? "-" : String.format(Locale.ROOT, "%.2f", chosen.distance());
            String sight = player == null || player.level() != entity.level() ? "-"
                    : Boolean.toString(player.hasLineOfSight(entity));
            source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.entity", type,
                    entity.getDisplayName(), distance, sight), false);
            source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.identity",
                    McaCompat.isMcaVillager(entity), McaCompat.isMcaVillagerLike(entity),
                    McaCompat.isAdultVillager(entity),
                    dev.otectus.mcacrime.detect.EntitySelectors.isResponder(entity)), false);
        }
        source.sendSuccess(() -> Component.literal("binding: " + dev.otectus.mcacrime.compat.mca.McaBinding.describe()), false);
        if (player != null) {
            var mug = CrimeTargetResolver.resolve(player, gameplay);
            var report = CrimeTargetResolver.resolve(player, responder);
            source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.gameplay",
                    mug.outcome().id(), report.outcome().id()), false);
            if (explicit == null && !chosen.selected()) {
                for (Component line : CrimeTargetResolver.describeNearby(player, operator)) {
                    source.sendSuccess(() -> line, false);
                }
            }
        }
        Component reason = chosen.explain();
        if (reason != null) {
            source.sendSuccess(() -> Component.translatable("mcacrime.target.debug.rejection", reason), false);
        }
        return chosen.selected() ? 1 : 0;
    }

    /**
     * MCA's binding in full (0.8.0): the package root, whether villager identity bound, and every
     * missing member, so "recognition unavailable" can be traced to a version without reading logs.
     */
    private static int debugMca(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        var resolution = dev.otectus.mcacrime.compat.mca.McaHandles.resolution();
        source.sendSuccess(() -> Component.literal("MCA binding: status=" + resolution.status()
                + " root=" + (resolution.root() == null ? "<none>" : resolution.root())), false);
        source.sendSuccess(() -> Component.literal("  villager recognition: "
                + (McaCompat.villagerRecognitionAvailable() ? "available" : "UNAVAILABLE")), false);
        source.sendSuccess(() -> Component.literal("  missing required: " + resolution.unresolvedRequired()), false);
        source.sendSuccess(() -> Component.literal("  missing optional: " + resolution.unresolvedOptional()), false);
        source.sendSuccess(() -> Component.literal("  thief occupation members missing: "
                + resolution.capabilityMissing(dev.otectus.mcacrime.compat.mca.McaBinding.THIEF_OCCUPATION_CAPABILITY)), false);
        source.sendSuccess(() -> Component.literal("  relationship api: " + McaCompat.isRelationshipApiAvailable()), false);
        return McaCompat.villagerRecognitionAvailable() ? 1 : 0;
    }

    /** Dumps custody + the ⚠ relationship-adapter results for the nearest villager — the in-world verification harness. */
    /**
     * What the guard-population pass sees in this dimension, per village.
     *
     * <p>Without this the only signal that the feature works is villagers slowly changing clothes, and
     * the first question anybody enabling it will ask -- "is this even doing anything?" -- has no other
     * answer. It also makes the overlap with MCA's own pass legible: a village already at target
     * because MCA got there first reports needed=0 rather than looking broken.
     */
    /**
     * Coverage as it stands, per village: guards, on duty, engaged, resting, unfit.
     *
     * <p>Read-only and derived on the spot. The distinction the output exists for is the one an
     * operator cannot see from the street: a village with four sleeping guards and a village with no
     * guards look identical until something asks.
     */
    private static int dutyInspect(CommandContext<CommandSourceStack> ctx, @Nullable String village)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        List<dev.otectus.mcacrime.enforcement.GuardDutyService.DutyView> views = village == null
                ? dev.otectus.mcacrime.enforcement.GuardDutyService.inspect(level)
                : dev.otectus.mcacrime.enforcement.GuardDutyService.inspect(level, village)
                        .map(List::of).orElse(List.of());
        if (views.isEmpty()) {
            source.sendSuccess(() -> Component.literal(village == null
                    ? "No MCA villages in this dimension, or MCA village data is unavailable."
                    : "No MCA village matching '" + village + "' in this dimension."), false);
            return 0;
        }
        for (var view : views) {
            String line = view.describe();
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return views.size();
    }

    /** Bounded, advisory coverage suggestions. Nothing is applied; applying a plan stays explicit. */
    private static int dutySuggest(CommandContext<CommandSourceStack> ctx, @Nullable String village)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        BlockPos from = BlockPos.containing(source.getPosition());
        List<String> lines = dev.otectus.mcacrime.enforcement.GuardDutyService
                .suggest(source.getLevel(), village, from);
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return lines.size();
    }

    /**
     * Every assigned facility with its current validation status.
     *
     * <p>{@code list} and {@code validate} are the same output on purpose: the status is re-read on
     * every call, so a separate "validate" that did the same work and printed the same thing would only
     * invite the belief that {@code list} was showing something cached.
     */
    private static int facilityList(CommandContext<CommandSourceStack> ctx, @Nullable String role)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        dev.otectus.mcacrime.facility.FacilityRole filter = role == null ? null
                : dev.otectus.mcacrime.facility.FacilityRole.parse(role).orElse(null);
        if (role != null && filter == null) {
            source.sendFailure(Component.literal("Unknown facility role '" + role + "'. Expected one of "
                    + roleNames()));
            return 0;
        }
        for (String line : dev.otectus.mcacrime.facility.CrimeFacilityService
                .report(source.getLevel(), filter)) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private static int facilityValidate(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        int res = facilityList(ctx, null);
        ServerLevel level = ctx.getSource().getLevel();
        var jailStore = CrimeWorldData.get(level.getServer())
                .store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
        ctx.getSource().sendSuccess(() -> Component.literal("Permanent jail policy=" + jailStore.policy()
                + ", worldAutoCommission=" + jailStore.autoCommission()
                + ", configAutoCommission=" + McaCrimeConfig.COMMON.autoCommissionVillageJails.get()
                + ", backfillActive=" + jailStore.backfillActive()), false);
        for (var jail : jailStore.jails()) {
            if (!jail.active() || !jail.dimension().equals(level.dimension().location())) {
                continue;
            }
            int validSlots = 0;
            int brokenDoor = 0;
            int lockedDoor = 0;
            int brokenBed = 0;
            int obstructedStand = 0;
            int brokenRoute = 0;
            int invalidSlots = 0;
            int unloadedSlots = 0;
            int disabledSlots = 0;
            for (var slot : jail.slots()) {
                if (slot.disabled()) {
                    disabledSlots++;
                    continue;
                }
                var health = dev.otectus.mcacrime.facility.PermanentJails.diagnoseSlotHealth(level, jail, slot);
                switch (health) {
                    case READY -> validSlots++;
                    case UNLOADED -> {
                        unloadedSlots++;
                        validSlots++;
                    }
                    case BROKEN_DOOR -> brokenDoor++;
                    case LOCKED_DOOR -> lockedDoor++;
                    case BROKEN_BED -> brokenBed++;
                    case OBSTRUCTED_STAND -> obstructedStand++;
                    case BROKEN_ROUTE -> brokenRoute++;
                    case INVALID -> invalidSlots++;
                }
            }
            int free = dev.otectus.mcacrime.facility.PermanentJails.freeCells(level.getServer(), jail);
            String slotSummary = "[" + jail.name() + "] style=" + jail.styleId()
                    + " template=" + jail.templateId()
                    + " settlement=" + jail.settlementId()
                    + " slots=" + free + "/" + validSlots + " free"
                    + (brokenDoor > 0 ? " BROKEN_DOOR=" + brokenDoor : "")
                    + (lockedDoor > 0 ? " LOCKED_DOOR=" + lockedDoor : "")
                    + (brokenBed > 0 ? " CHECK_BED=" + brokenBed : "")
                    + (obstructedStand > 0 ? " OBSTRUCTED_STAND=" + obstructedStand : "")
                    + (brokenRoute > 0 ? " BROKEN_ROUTE=" + brokenRoute : "")
                    + (invalidSlots > 0 ? " INVALID=" + invalidSlots : "")
                    + (disabledSlots > 0 ? " disabled=" + disabledSlots : "")
                    + (unloadedSlots > 0 ? " unloaded=" + unloadedSlots : "");
            boolean hasIssue = brokenDoor > 0 || lockedDoor > 0 || brokenBed > 0 || obstructedStand > 0
                    || brokenRoute > 0 || invalidSlots > 0 || validSlots == 0;
            ctx.getSource().sendSuccess(() -> Component.literal(slotSummary)
                    .withStyle(hasIssue ? ChatFormatting.RED : ChatFormatting.GREEN), false);
            for (Component warning : dev.otectus.mcacrime.facility.PermanentJails
                    .mcaBlueprintWarnings(level, jail.min(), jail.max())) {
                ctx.getSource().sendSuccess(() -> Component.literal("[" + jail.name() + "] ")
                        .append(warning).withStyle(ChatFormatting.YELLOW), false);
            }
        }
        return res;
    }

    /**
     * Assigns whatever role the datapack recognises for the building here.
     *
     * <p>The same assignment as {@code /crime facility assign}, with the role read from
     * {@code data/<ns>/townstead/building_roles/} instead of typed. Nothing is assigned when nothing is
     * recognised: this mod does not guess what a building is for, and a wrong guess here is a prisoner
     * locked in somebody's pantry.
     */
    private static int facilityRecognise(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos pos) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        BlockPos anchor = pos != null ? pos : BlockPos.containing(source.getPosition());
        var recognition = dev.otectus.mcacrime.facility.CrimeFacilityService
                .recognise(level, anchor).orElse(null);
        if (recognition == null) {
            source.sendFailure(Component.literal("No building role is declared for whatever stands there. "
                    + "Either the settlement mod does not recognise a building at that position, or no "
                    + "datapack gives its type a role. Use /crime facility assign <role> to say so "
                    + "yourself."));
            return 0;
        }
        var assignment = dev.otectus.mcacrime.facility.CrimeFacilityService
                .assignRecognised(level, anchor, source.getTextName()).orElse(null);
        if (assignment == null) {
            source.sendFailure(Component.literal("Recognised '" + recognition.buildingType() + "' as "
                    + recognition.role().label() + ", but the facility could not be stored; the table may "
                    + "be full or read-only this session."));
            return 0;
        }
        var validation = dev.otectus.mcacrime.facility.CrimeFacilityService.validate(level, assignment);
        source.sendSuccess(() -> Component.literal("Recognised '" + recognition.buildingType() + "' and "
                + "assigned " + assignment.describe() + " — "
                + validation.status().name().toLowerCase(java.util.Locale.ROOT) + ": "
                + validation.reason()), true);
        return 1;
    }

    /** Assigns a role to the building at a position, or to where the operator is standing. */
    private static int facilityAssign(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos pos)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String raw = StringArgumentType.getString(ctx, "role");
        dev.otectus.mcacrime.facility.FacilityRole role =
                dev.otectus.mcacrime.facility.FacilityRole.parse(raw).orElse(null);
        if (role == null) {
            source.sendFailure(Component.literal("Unknown facility role '" + raw + "'. Expected one of "
                    + roleNames()));
            return 0;
        }
        ServerLevel level = source.getLevel();
        BlockPos anchor = pos != null ? pos : BlockPos.containing(source.getPosition());
        var assignment = dev.otectus.mcacrime.facility.CrimeFacilityService
                .assign(level, role, anchor, source.getTextName()).orElse(null);
        if (assignment == null) {
            source.sendFailure(Component.literal("Could not assign the facility; the store may be full or "
                    + "read-only this session."));
            return 0;
        }
        var validation = dev.otectus.mcacrime.facility.CrimeFacilityService.validate(level, assignment);
        source.sendSuccess(() -> Component.literal("Assigned " + assignment.describe() + " — "
                + validation.status().name().toLowerCase(java.util.Locale.ROOT) + ": "
                + validation.reason()), true);
        // Said at assignment time rather than discovered at the first arrest: a cell whose anchor is
        // inside a wall is a destination every arrest will refuse, and the operator is standing right
        // here with the ability to move it.
        if (assignment.holdsPrisoners()
                && dev.otectus.mcacrime.jail.SafeCustodyDestination.validate(level, anchor, 4).isEmpty()) {
            source.sendSuccess(() -> Component.literal("  warning: nothing within 4 blocks of that anchor "
                    + "is a safe place to put a prisoner, so arrests will not be routed here.")
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    private static int facilityRemove(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String id = StringArgumentType.getString(ctx, "id");
        if (JailFacilityCommand.permanentRemovalConflict(ctx, id)) return 0;
        var facility = dev.otectus.mcacrime.facility.CrimeFacilityService
                .byId(source.getServer(), id).orElse(null);
        if (facility == null) {
            source.sendFailure(Component.literal("No single facility matches '" + id
                    + "'. Run /crime facility list for the ids."));
            return 0;
        }
        if (!dev.otectus.mcacrime.facility.CrimeFacilityService.remove(source.getServer(), facility.id())) {
            source.sendFailure(Component.literal("Could not remove that facility; the store is read-only "
                    + "this session."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Removed " + facility.describe()
                + "; any cell slot held against it was released."), true);
        return 1;
    }


    // --- explicit property law (0.7.4) ------------------------------------------------------------

    /**
     * Every property policy in the world, with one line first saying whether any of it is live.
     *
     * <p>The state line is not decoration. Property law ships off, and a list of policies printed on a
     * server where nothing evaluates them would read as protection that exists.
     */
    private static int propertyList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        source.sendSuccess(() -> Component.literal(propertyState()), false);
        var policies = dev.otectus.mcacrime.property.PropertyRegistry.list(source.getServer());
        if (policies.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No property is claimed in this world."), false);
            return 1;
        }
        for (var policy : policies) {
            source.sendSuccess(() -> Component.literal("  " + policy.describe()), false);
        }
        for (String gap : dev.otectus.mcacrime.property.PropertyLawHandlers.unsupportedSources()) {
            source.sendSuccess(() -> Component.literal("  unsupported source: " + gap)
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return policies.size();
    }

    /** What a policy says about this place, what it would say to the caller, and what was lost here. */
    private static int propertyInspect(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos pos) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        BlockPos where = pos != null ? pos : BlockPos.containing(source.getPosition());
        source.sendSuccess(() -> Component.literal(propertyState()), false);
        var policy = dev.otectus.mcacrime.property.PropertyRegistry.policyAt(level, where).orElse(null);
        if (policy == null) {
            source.sendSuccess(() -> Component.literal("Nothing claims " + where.getX() + ","
                    + where.getY() + "," + where.getZ() + ". Taking from it is not a crime, and MCA: "
                    + "Crime will not guess an owner for it."), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal("  " + policy.describe()), false);
        policy.jurisdiction().ifPresent(community -> source.sendSuccess(() ->
                Component.literal("  jurisdiction: " + community.asString()), false));
        var actor = source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                ? dev.otectus.mcacrime.property.PropertyRegistry.actorOf(player)
                : dev.otectus.mcacrime.property.PropertyActor.unknown();
        var decision = dev.otectus.mcacrime.property.PropertyAccess.decide(policy, actor,
                dev.otectus.mcacrime.property.PropertyAccess.Operation.TAKE);
        source.sendSuccess(() -> Component.literal("  taking, for you: "
                + decision.verdict().name().toLowerCase(java.util.Locale.ROOT) + " — " + decision.reason()),
                false);
        var receipts = dev.otectus.mcacrime.state.world.CrimeWorldData.get(source.getServer())
                .propertyReceipts().stream()
                .filter(receipt -> receipt.container().equals(where)
                        && receipt.dimension().equals(level.dimension().location()))
                .limit(PROPERTY_RECEIPT_LIST_LIMIT)
                .toList();
        for (var receipt : receipts) {
            source.sendSuccess(() -> Component.literal("  receipt " + receipt.describe()), false);
        }
        return 1;
    }

    /** Claims the container at a position under one access rule. */
    private static int propertyProtect(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos pos) {
        CommandSourceStack source = ctx.getSource();
        String raw = StringArgumentType.getString(ctx, "rule");
        var rule = dev.otectus.mcacrime.property.PropertyAccessRule.parse(raw).orElse(null);
        if (rule == null) {
            source.sendFailure(Component.literal("Unknown access rule '" + raw + "'. Expected one of "
                    + dev.otectus.mcacrime.property.PropertyAccessRule.names()));
            return 0;
        }
        ServerLevel level = source.getLevel();
        BlockPos where = pos != null ? pos : BlockPos.containing(source.getPosition());
        var ref = dev.otectus.mcacrime.facility.CrimeFacilityService.referenceAt(level, where);
        // A settlement building makes the settlement the owner; anywhere else, the operator who claimed
        // it is. Neither is inferred from what the block is -- claiming is the act that creates
        // ownership, which is the whole point of the policy existing.
        boolean settlement = ref.bound();
        var ownerKind = settlement
                ? dev.otectus.mcacrime.property.PropertyOwnerKind.VILLAGE
                : dev.otectus.mcacrime.property.PropertyOwnerKind.PLAYER;
        java.util.UUID owner = settlement || !(source.getEntity()
                instanceof net.minecraft.server.level.ServerPlayer player) ? null : player.getUUID();
        var policy = dev.otectus.mcacrime.property.PropertyPolicy.container(
                level.dimension().location(), where, ref, ownerKind, owner, rule,
                rule == dev.otectus.mcacrime.property.PropertyAccessRule.FORBIDDEN,
                dev.otectus.mcacrime.property.PropertySource.MANUAL, source.getTextName(),
                level.getGameTime());
        if (!dev.otectus.mcacrime.property.PropertyRegistry.put(source.getServer(), policy)) {
            source.sendFailure(Component.literal("Could not record the policy; the property table may be "
                    + "full or the store read-only this session."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Claimed " + policy.describe()), true);
        if (!dev.otectus.mcacrime.property.PropertyRegistry.enabled()) {
            source.sendSuccess(() -> Component.literal("  note: townstead.propertyLaw is off, so nothing "
                    + "evaluates this policy yet.").withStyle(ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    /** Unclaims whatever covers a position. */
    private static int propertyRelease(CommandContext<CommandSourceStack> ctx, @Nullable BlockPos pos) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        BlockPos where = pos != null ? pos : BlockPos.containing(source.getPosition());
        var policy = dev.otectus.mcacrime.property.PropertyRegistry.policyAt(level, where).orElse(null);
        if (policy == null) {
            source.sendFailure(Component.literal("Nothing claims " + where.getX() + "," + where.getY()
                    + "," + where.getZ() + "."));
            return 0;
        }
        if (!dev.otectus.mcacrime.property.PropertyRegistry.remove(source.getServer(), policy.id())) {
            source.sendFailure(Component.literal("Could not release that policy; the store is read-only "
                    + "this session."));
            return 0;
        }
        // Receipts are deliberately not removed: a loss that happened under this policy still happened,
        // and restitution is still owed to whoever owned it at the time.
        source.sendSuccess(() -> Component.literal("Released " + policy.describe()
                + "; the losses already recorded against it stand."), true);
        return 1;
    }

    // --- civic service (0.7.4) --------------------------------------------------------------------

    /** Every civic contract, or one offender's. */
    private static int serviceList(CommandContext<CommandSourceStack> ctx,
                                   @Nullable net.minecraft.world.entity.Entity offender) {
        CommandSourceStack source = ctx.getSource();
        source.sendSuccess(() -> Component.literal(serviceState()), false);
        var data = CrimeWorldData.get(source.getServer());
        var contracts = offender == null
                ? data.serviceContracts()
                : data.serviceContractsFor(offender.getUUID());
        if (contracts.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No civic contract has been issued"
                    + (offender == null ? " in this world." : " to them.")), false);
            return 0;
        }
        for (var contract : contracts) {
            source.sendSuccess(() -> Component.literal("  " + contract.describe()), false);
        }
        return contracts.size();
    }

    /** Offers one contract, naming the fine it stands in for. */
    private static int serviceOffer(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        net.minecraft.world.entity.Entity offender;
        try {
            offender = EntityArgument.getEntity(ctx, "offender");
        } catch (CommandSyntaxException e) {
            source.sendFailure(Component.literal("No such offender."));
            return 0;
        }
        String raw = StringArgumentType.getString(ctx, "task");
        var task = dev.otectus.mcacrime.civic.CivicTask.parse(raw).orElse(null);
        if (task == null) {
            source.sendFailure(Component.literal("Unknown civic task '" + raw + "'. Expected one of "
                    + dev.otectus.mcacrime.civic.CivicTask.names()));
            return 0;
        }
        var offer = dev.otectus.mcacrime.civic.CivicWorkService.offer(source.getServer(),
                offender.getUUID(), offender instanceof net.minecraft.server.level.ServerPlayer,
                task, null, null);
        if (!offer.made()) {
            source.sendFailure(Component.literal("No contract was offered: " + offer.refusal().reason()
                    + "."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Offered " + offer.contract().describe()
                + "; it stands in for a fine of ")
                .append(Currencies.active().format(offer.fineAvoided()))
                .append("."), true);
        source.sendSuccess(() -> Component.literal("  They accept it from the crime action menu; "
                + "nothing is settled until the work is done.").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** Withdraws a contract. The case it named is untouched, because nothing was ever taken off it. */
    private static int serviceCancel(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String raw = StringArgumentType.getString(ctx, "contract");
        var data = CrimeWorldData.get(source.getServer());
        var contract = data.serviceContracts().stream()
                .filter(candidate -> candidate.contractId().toString().startsWith(raw))
                .findFirst().orElse(null);
        if (contract == null) {
            source.sendFailure(Component.literal("No civic contract starts with '" + raw + "'."));
            return 0;
        }
        if (!dev.otectus.mcacrime.civic.CivicWorkService.cancel(source.getServer(),
                contract.contractId())) {
            source.sendFailure(Component.literal("That contract is already closed, or the store is "
                    + "read-only this session."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Cancelled " + contract.contractId()
                + "; case " + contract.caseId() + " stands exactly as it did."), true);
        return 1;
    }

    private static String serviceState() {
        boolean on = dev.otectus.mcacrime.civic.CivicWorkService.enabled();
        return "community service: " + (on ? "on" : "off")
                + " (townstead.communityService), prison repairs "
                + (dev.otectus.mcacrime.civic.CivicWorkService.enabled(
                        dev.otectus.mcacrime.civic.CivicTask.PRISON_REPAIR) ? "on" : "off")
                + ", work suspension "
                + TownsteadDiagnostics.describe(
                        dev.otectus.mcacrime.compat.TownsteadCapability.WORK_SUSPENSION)
                + ", coordination " + TownsteadDiagnostics.describe(
                        dev.otectus.mcacrime.compat.TownsteadCapability.ACTIVITY_COORDINATION);
    }

    private static String propertyState() {
        boolean on = dev.otectus.mcacrime.property.PropertyRegistry.enabled();
        return "property law: " + (on ? "on" : "off")
                + " (townstead.propertyLaw), auto-protect "
                + (dev.otectus.mcacrime.property.PropertyRegistry.autoProtectEnabled() ? "on" : "off")
                + ", storage hook "
                + dev.otectus.mcacrime.compat.TownsteadDiagnostics.describe(
                        dev.otectus.mcacrime.compat.TownsteadCapability.STORAGE_POLICY)
                + ", watching " + dev.otectus.mcacrime.property.PropertyLawHandlers.watcherCount()
                + " container(s)";
    }

    private static String roleNames() {
        StringBuilder out = new StringBuilder();
        for (dev.otectus.mcacrime.facility.FacilityRole role
                : dev.otectus.mcacrime.facility.FacilityRole.values()) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(role.id());
        }
        return out.toString();
    }

    private static int debugGuards(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!(player.level() instanceof ServerLevel level)) {
            return 0;
        }
        StringBuilder sb = new StringBuilder("Guard population debug (ratio ")
                .append(McaCrimeConfig.COMMON.guardPopulationRatio.get())
                .append(", minimum ").append(McaCrimeConfig.COMMON.guardPopulationMinimum.get())
                .append("):");
        for (String line : dev.otectus.mcacrime.enforcement.GuardPopulationService.report(level)) {
            sb.append("\n  ").append(line);
        }
        for (LivingEntity guard : level.getEntitiesOfClass(LivingEntity.class,
                player.getBoundingBox().inflate(McaCrimeConfig.COMMON.guardAggroRadius.get()),
                dev.otectus.mcacrime.detect.EntitySelectors::isResponder).stream().limit(16).toList()) {
            var decision = dev.otectus.mcacrime.justice.JusticeService.forGuard(level, guard, player);
            sb.append("\n  responder=").append(guard.getUUID())
                    .append(" jurisdiction=").append(decision.jurisdiction())
                    .append(" basis=").append(decision.basis())
                    .append(" caseCount=").append(decision.cases().size())
                    .append(" cases=").append(decision.caseIds().stream().limit(16).toList());
        }
        var challenge = dev.otectus.mcacrime.enforcement.GuardChallengeService.open(player.getUUID());
        if (challenge != null) sb.append("\n  encounter=").append(challenge.encounterId())
                .append(" revision=").append(challenge.revision()).append(" fine=").append(challenge.assessedFine())
                .append(" remainingTicks=").append(challenge.remaining(level.getGameTime()));
        String out = sb.toString();
        ctx.getSource().sendSuccess(() -> Component.literal(out), false);
        return 1;
    }

    /**
     * How the held item classifies, and which rule layer said so.
     *
     * <p>"My sword does not open the menu" is otherwise unanswerable without reading the config, the
     * tags and the auto-detection order at once. This prints the one line that names the deciding layer.
     */
    private static int debugWeapon(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        net.minecraft.world.item.ItemStack stack = player.getMainHandItem();
        dev.otectus.mcacrime.item.weapon.WeaponMatch match =
                dev.otectus.mcacrime.item.weapon.WeaponDetector.classify(stack);
        String id = stack.isEmpty() ? "-" : String.valueOf(
                net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem()));
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.debug.weapon",
                id, match.weaponClass().name(), match.layer(),
                dev.otectus.mcacrime.item.weapon.WeaponDetector.minAttackDamage()), false);
        return match.isWeapon() ? 1 : 0;
    }

    /**
     * Where an operator starts when hitting a villager does nothing, or when a right-click opens no
     * menu: which of the Epic Fight family is installed, what each one takes away, the MCA binding, and
     * how the held item classifies — the four answers those two reports always need at once.
     */
    private static int debugCompat(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        for (String line : dev.otectus.mcacrime.compat.EpicFightCompat.diagnosticLines()) {
            ChatFormatting colour = line.contains("BLOCKED") ? ChatFormatting.RED : ChatFormatting.WHITE;
            source.sendSuccess(() -> Component.literal(line).withStyle(colour), false);
        }
        source.sendSuccess(() -> Component.literal("mca binding: "
                + dev.otectus.mcacrime.compat.mca.McaBinding.describe()), false);
        source.sendSuccess(() -> Component.literal("Active currency: "
                + dev.otectus.mcacrime.economy.Currencies.active().id()), false);
        // Last, and only for a player: the console has no hand to classify, and the lines above are
        // the ones an operator reading a headless log needs, so they must not be lost to that check.
        if (source.getEntity() instanceof ServerPlayer) {
            debugWeapon(ctx);
        } else {
            source.sendSuccess(() -> Component.literal("held item: run as a player to classify it"), false);
        }
        return dev.otectus.mcacrime.compat.EpicFightCompat.playerDamageToVillagersBlocked() ? 0 : 1;
    }

    /** The arrest lifecycle for the calling player: one authoritative phase, and what it is gating. */
    private static int debugArrest(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        dev.otectus.mcacrime.enforcement.ArrestPhase phase =
                dev.otectus.mcacrime.enforcement.ArrestStates.phaseOf(player);
        dev.otectus.mcacrime.enforcement.ArrestState state =
                dev.otectus.mcacrime.enforcement.ArrestStates.of(player);
        StringBuilder sb = new StringBuilder("Arrest debug:");
        sb.append("\n  phase=").append(phase);
        sb.append("\n  restrained=").append(
                dev.otectus.mcacrime.enforcement.ArrestPhases.isRestrained(phase));
        sb.append("\n  challengeable=").append(
                dev.otectus.mcacrime.enforcement.ArrestPhases.canOpenChallenge(phase));
        sb.append("\n  guard=").append(state == null ? "-" : state.getGuard());
        sb.append("\n  destination=").append(state == null || state.anchor() == null
                ? "-" : state.anchor().pos() + " in " + state.anchor().dim());
        sb.append("\n  sentenceTicks=").append(state == null ? 0L : state.getSentenceTicks());
        sb.append("\n  jailRemaining=").append(
                dev.otectus.mcacrime.util.TickFormat.compact(JailService.remainingTicks(player)));
        sb.append("\n  openChallenges=")
                .append(dev.otectus.mcacrime.enforcement.GuardChallengeService.openCount())
                .append(", escorts=")
                .append(dev.otectus.mcacrime.enforcement.EscortService.activeCount());
        String out = sb.toString();
        ctx.getSource().sendSuccess(() -> Component.literal(out), false);
        return 1;
    }

    private static int debugCustody(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MinecraftServer server = ctx.getSource().getServer();
        PlayerCrimeData data = CrimeCapabilities.get(player).orElse(null);
        StringBuilder sb = new StringBuilder("Custody debug:");
        sb.append("\n  heldCaptive=").append(data == null ? "-" : data.getHeldCaptiveRef());
        sb.append("\n  heldBy=").append(data == null ? "-" : data.getHeldByRef());
        if (server != null) {
            CustodyRecord rec = CrimeWorldData.get(server).getCustody(player.getUUID());
            sb.append("\n  asCaptive=").append(rec == null ? "-"
                    : (rec.isLawful() ? "lawful" : "kidnap") + " by " + rec.getOwner().type());
        }
        CrimeTargetResolver.Resolution aimed = CrimeTargetResolver.resolve(player, CrimeTargetResolver.Request.of(
                CrimeTargetResolver.Policy.DIAGNOSTIC, CrimeTargetResolver.Need.MCA_VILLAGER, "/crime debug villager <target>"));
        Entity villager = aimed.entity();
        if (!aimed.selected()) {
            sb.append("\n  villager: ").append(aimed.outcome().id());
        } else {
            sb.append("\n  relationshipApi=").append(McaCompat.isRelationshipApiAvailable());
            sb.append("\n  villager.spouse=").append(McaCompat.getSpouseUuid(villager).map(UUID::toString).orElse("-"));
            sb.append("\n  villager.parents=").append(McaCompat.getParentUuids(villager).size());
            sb.append("\n  villager.children=").append(McaCompat.getChildUuids(villager).size());
            sb.append("\n  villager.siblings=").append(McaCompat.getSiblingUuids(villager).size());
            sb.append("\n  villager.isAdult=").append(McaCompat.isAdult(villager));
        }
        String message = sb.toString();
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /** A band's localized name, tinted to its band color for command output. */
    private static MutableComponent bandComponent(Band band) {
        ChatFormatting color = switch (band) {
            case BLUE -> ChatFormatting.BLUE;
            case RED -> ChatFormatting.RED;
            case GREY -> ChatFormatting.GRAY;
        };
        return Component.translatable("mcacrime.band." + band.lower()).withStyle(color);
    }

    // ------------------------------------------------------------------ capital sentencing (§3.19)

    /** What the law has decided about this subject, and whether an order is armed right now. */
    private static int capitalInspect(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var server = ctx.getSource().getServer();
        var view = dev.otectus.mcacrime.api.McaCrimeApi.capitalSentence(server, target.getUUID());
        if (view.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.capital.inspect.none",
                    target.getDisplayName()), false);
            return 0;
        }
        var sentence = view.get();
        var finding = CrimeWorldData.get(server).sentenceDecision(sentence.sentenceId());
        if (finding != null) ctx.getSource().sendSuccess(() -> Component.literal(finding.summary()
                + " · revision=" + finding.revision() + " · supporting cases=" + finding.cases().size()), false);
        if (sentence.pendingExecution()) {
            long[] device = sentence.device().orElse(new long[] {0L, 0L, 0L});
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.capital.inspect.pending",
                    target.getDisplayName(), device[0] + ", " + device[1] + ", " + device[2]), false);
        } else {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.capital.inspect",
                    target.getDisplayName(),
                    Component.translatable("mcacrime.capital.condemned")), false);
        }
        return 1;
    }

    /** Commutes a capital sentence to a custodial one. The holding term is untouched. */
    private static int capitalCommute(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var outcome = dev.otectus.mcacrime.ledger.CapitalSentenceService.commute(
                ctx.getSource().getServer(), target.getUUID());
        return reportClemency(ctx, target, outcome, "mcacrime.capital.commuted");
    }

    /** Pardons a capital sentence and closes the cases it was for. A privileged transaction. */
    private static int capitalPardon(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var source = ctx.getSource().getEntity();
        var outcome = dev.otectus.mcacrime.ledger.CapitalSentenceService.pardon(
                ctx.getSource().getServer(), target.getUUID(),
                source == null ? null : source.getUUID());
        return reportClemency(ctx, target, outcome, "mcacrime.capital.pardoned");
    }

    private static int reportClemency(CommandContext<CommandSourceStack> ctx,
                                      net.minecraft.world.entity.Entity target,
                                      dev.otectus.mcacrime.ledger.CapitalSentenceService.Clemency outcome,
                                      String grantedKey) {
        switch (outcome) {
            case GRANTED -> ctx.getSource().sendSuccess(() ->
                    Component.translatable(grantedKey, target.getDisplayName()), true);
            case NOT_CONDEMNED -> ctx.getSource().sendFailure(
                    Component.translatable("mcacrime.capital.not_condemned", target.getDisplayName()));
            case REFUSED -> ctx.getSource().sendFailure(
                    Component.translatable("mcacrime.capital.refused"));
        }
        return outcome == dev.otectus.mcacrime.ledger.CapitalSentenceService.Clemency.GRANTED ? 1 : 0;
    }

    /**
     * The operator's own act: start a guard-carried execution through the device and escort path.
     *
     * <p>Never a shortcut past the device and never a kill command. With an assigned execution site and
     * a standing guillotine in range this begins the ordinary escort, which places the prisoner in the
     * device, arms an order and waits out the ceremony like every other execution. With no usable site
     * the sentence stands, the prisoner stays in custody, and the operator is told so. (Before 0.8.0
     * this comment also described a direct execution where no device existed; the body has not done
     * that since the device requirement became absolute, and the comment now says what the code does.)
     *
     * <p>The walker is the command's own living source when it has one -- an operator in game -- and
     * otherwise the nearest available guard to the prisoner, which is what makes the command usable
     * from the console. Every refusal names its reason.
     */
    private static int capitalExecute(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var server = ctx.getSource().getServer();
        if (!(target instanceof net.minecraft.world.entity.LivingEntity captive)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.capital.not_condemned",
                    target.getDisplayName()));
            return 0;
        }
        if (!dev.otectus.mcacrime.ledger.CapitalSentenceService.condemned(server, captive.getUUID())) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.capital.not_condemned",
                    target.getDisplayName()));
            return 0;
        }
        var level = captive.level() instanceof net.minecraft.server.level.ServerLevel lvl ? lvl : null;
        net.minecraft.world.entity.LivingEntity executor =
                ctx.getSource().getEntity() instanceof net.minecraft.world.entity.LivingEntity actor ? actor
                        : level == null ? null : nearestAvailableGuard(level, captive);
        if (level == null || executor == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.capital.escort.no_guard",
                    target.getDisplayName()));
            return 0;
        }
        var outcome = dev.otectus.mcacrime.enforcement.CondemnedEscortService.begin(level, executor, captive);
        switch (outcome) {
            case BEGUN -> {
                ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.capital.escort.begun",
                        target.getDisplayName()), true);
                return 1;
            }
            case NO_SITE -> ctx.getSource().sendFailure(Component.translatable("mcacrime.capital.escort.no_site",
                    target.getDisplayName()));
            case NOT_PERMITTED -> ctx.getSource().sendFailure(Component.translatable(
                    !dev.otectus.mcacrime.detention.ExecutionAuthorization.featureEnabled()
                            ? "mcacrime.execution.refused.disabled"
                            : !dev.otectus.mcacrime.detention.ExecutionAuthorization.guardMayExecute()
                                    ? "mcacrime.capital.escort.guards_forbidden"
                                    : "mcacrime.readonly"));
            case ALREADY_ESCORTING -> ctx.getSource().sendFailure(Component.translatable(
                    "mcacrime.capital.escort.already", target.getDisplayName()));
            case NOT_CONDEMNED -> ctx.getSource().sendFailure(Component.translatable(
                    "mcacrime.capital.escort.not_in_custody", target.getDisplayName()));
            case SITE_RESERVED -> ctx.getSource().sendFailure(Component.translatable(
                    "mcacrime.capital.escort.site_reserved"));
            case NO_CLAIM -> ctx.getSource().sendFailure(Component.translatable(
                    "mcacrime.capital.escort.walker_busy", executor.getDisplayName()));
        }
        return 0;
    }

    /** The nearest guard able to respond, within sixteen blocks of the prisoner, for a console order. */
    @Nullable
    private static net.minecraft.world.entity.LivingEntity nearestAvailableGuard(ServerLevel level,
                                                                                 net.minecraft.world.entity.LivingEntity captive) {
        return level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                        captive.getBoundingBox().inflate(16.0D),
                        entity -> entity != captive && entity.isAlive()
                                && dev.otectus.mcacrime.detect.EntitySelectors.isAvailableResponder(entity))
                .stream()
                .min(Comparator.comparingDouble(entity -> entity.distanceToSqr(captive)))
                .orElse(null);
    }

    /** Live capital sentences, pending orders and the escorts walking toward them. */
    private static int debugCapital(CommandContext<CommandSourceStack> ctx) {
        var server = ctx.getSource().getServer();
        var data = CrimeWorldData.get(server);
        var live = dev.otectus.mcacrime.ledger.CapitalSentenceService.live(data);
        ctx.getSource().sendSuccess(() -> Component.literal("capital sentences: " + live.size()
                + ", pending orders: "
                + dev.otectus.mcacrime.detention.ExecutionAuthorization.all().size()
                + ", escorts: "
                + dev.otectus.mcacrime.enforcement.CondemnedEscortService.activeCount()
                + ", remembered devices: "
                + dev.otectus.mcacrime.enforcement.ExecutionSiteRegistry.size()), false);
        live.forEach((sentenceId, subject) -> ctx.getSource().sendSuccess(() -> Component.literal(
                "  " + subject + " under " + sentenceId
                        + (dev.otectus.mcacrime.enforcement.CondemnedEscortService.ceremonyRunning(subject)
                                ? " (ceremony running)" : "")), false));
        return live.size();
    }

    // ------------------------------------------------------------------ the physical engine (§3.14)

    /** What is on this subject, what holds them and what device has them. Read-only. */
    private static int restraintInspect(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var server = ctx.getSource().getServer();
        var view = dev.otectus.mcacrime.api.McaCrimeApi.restraints(server, target.getUUID());
        if (view.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.restraint.none",
                    target.getDisplayName()), false);
            return 0;
        }
        var state = view.get();
        ctx.getSource().sendSuccess(() -> Component.literal(target.getDisplayName().getString()
                + ": " + state.slots().size() + " worn, generation " + state.generation()
                + (state.tetherId().isPresent() ? ", held" : "")
                + (state.detentionId().isPresent() ? ", detained" : "")), false);
        state.slots().forEach(slot -> ctx.getSource().sendSuccess(() -> Component.literal(
                "  " + slot.slot() + ": " + slot.definitionId()
                        + " " + Math.round(slot.durability() * 100.0F) + "%"
                        + (slot.systemIssued() ? " (system-issued)" : "")), false));
        return state.slots().size();
    }

    /**
     * Puts a restraint on somebody, administratively.
     *
     * <p>System-issued and administrative: nothing is taken from anybody's inventory and removal owes
     * nobody an item, because an operator command did not buy the cuffs it conjured.
     */
    private static int restraintApply(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        String definition = StringArgumentType.getString(ctx, "definition");
        var id = definition.contains(":") ? net.minecraft.resources.ResourceLocation.tryParse(definition)
                : dev.otectus.mcacrime.McaCrime.id(definition);
        var known = dev.otectus.mcacrime.restraint.RestraintDefinitions.get(id).orElse(null);
        if (!(target instanceof net.minecraft.world.entity.LivingEntity subject) || known == null
                || known.slot().isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.restraint.unknown",
                    definition));
            return 0;
        }
        boolean applied = dev.otectus.mcacrime.restraint.RestraintService.applySystemIssued(subject, id,
                known.slot().orElseThrow(),
                dev.otectus.mcacrime.restraint.AppliedRestraint.ApplicationContext.ADMINISTRATIVE, null);
        if (!applied) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.restraint.refused",
                    id.toString()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.restraint.applied",
                id.toString(), target.getDisplayName()), true);
        return 1;
    }

    /** Takes one restraint off. Physical only: this pardons nobody and releases nobody. */
    private static int restraintRemove(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        String slotArg = StringArgumentType.getString(ctx, "slot");
        var slot = dev.otectus.mcacrime.restraint.RestraintSlot.parse(slotArg).orElse(null);
        if (!(target instanceof net.minecraft.world.entity.LivingEntity subject) || slot == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.restraint.refused",
                    slotArg));
            return 0;
        }
        var result = dev.otectus.mcacrime.restraint.RemovalService.remove(subject, slot,
                dev.otectus.mcacrime.restraint.RemovalService.Reason.ADMINISTRATIVE, null);
        if (!result.removed()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.restraint.refused",
                    slot.id()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.restraint.removed",
                slot.id(), target.getDisplayName()), true);
        return 1;
    }

    /** Chains a subject to a holder. The ordinary transport rules apply, including the privacy one. */
    private static int anchorSet(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        var holder = EntityArgument.getEntity(ctx, "holder");
        var data = CrimeWorldData.get(ctx.getSource().getServer());
        var tether = dev.otectus.mcacrime.tether.TetherService.attach(data, target, holder,
                dev.otectus.mcacrime.tether.TetherKind.CHAIN, null, false);
        if (tether.isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable(
                    dev.otectus.mcacrime.tether.TetherService.messageKey(
                            dev.otectus.mcacrime.tether.TetherService.evaluate(data, target, holder,
                                    dev.otectus.mcacrime.tether.TetherKind.CHAIN))));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.transport.attached"), true);
        return 1;
    }

    /** Drops every hold on a subject. Not a release either: they may still be in custody. */
    private static int anchorRemove(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        var target = EntityArgument.getEntity(ctx, "target");
        int dropped = dev.otectus.mcacrime.tether.TetherService.detachAll(ctx.getSource().getServer(),
                target.getUUID(), dev.otectus.mcacrime.tether.TetherService.DetachReason.ADMINISTRATIVE);
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.anchor.removed",
                dropped, target.getDisplayName()), true);
        return dropped;
    }

    /** What the lock at this block is, without ever naming a key binding. */
    private static int lockInspect(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        var level = ctx.getSource().getLevel();
        var data = CrimeWorldData.get(ctx.getSource().getServer());
        var lock = dev.otectus.mcacrime.locks.LockService.at(data, level, level.dimension().location(), pos).orElse(null);
        if (lock == null) {
            ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.command.lock.none"), false);
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("lock " + lock.lockId() + ": "
                + (lock.locked() ? "locked" : "unlocked")
                + (lock.reinforced() ? ", reinforced" : "")
                + ", binding revision " + lock.bindingRevision()), false);
        return 1;
    }

    /** Rotates the binding, invalidating every key cut for it. The command form of a bind breaker. */
    private static int lockReset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        var level = ctx.getSource().getLevel();
        var data = CrimeWorldData.get(ctx.getSource().getServer());
        var lock = dev.otectus.mcacrime.locks.LockService.at(data, level, level.dimension().location(), pos).orElse(null);
        if (lock == null || dev.otectus.mcacrime.locks.LockService.rekey(data, lock.lockId()).isEmpty()) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.command.lock.none"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("mcacrime.lock.rekeyed_by_operator",
                Component.literal(lock.lockId().toString())), true);
        return 1;
    }

    /** Every restrained subject, every hold and every occupied device. */
    private static int debugRestraints(CommandContext<CommandSourceStack> ctx) {
        var data = CrimeWorldData.get(ctx.getSource().getServer());
        var worn = data.physicalRestraints();
        ctx.getSource().sendSuccess(() -> Component.literal("restrained subjects: " + worn.size()
                + ", tethers: " + data.tethers().size()
                + ", detentions: " + data.detentions().size()
                + ", locks: " + data.locks().size()), false);
        worn.forEach(state -> ctx.getSource().sendSuccess(() -> Component.literal(
                "  " + state.subject() + " generation " + state.generation()
                        + " revision " + state.revision()), false));
        return worn.size();
    }
}
