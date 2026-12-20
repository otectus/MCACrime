package dev.otectus.mcacrime.action;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.handler.AskDistractionActionHandler;
import dev.otectus.mcacrime.action.handler.AskEscapeHelpActionHandler;
import dev.otectus.mcacrime.action.handler.AskLookoutActionHandler;
import dev.otectus.mcacrime.action.handler.ApologizeActionHandler;
import dev.otectus.mcacrime.action.handler.PayBailActionHandler;
import dev.otectus.mcacrime.action.handler.EscapeActionHandler;
import dev.otectus.mcacrime.action.handler.FenceTradeActionHandler;
import dev.otectus.mcacrime.action.handler.FriskActionHandler;
import dev.otectus.mcacrime.action.handler.MugActionHandler;
import dev.otectus.mcacrime.action.handler.PayRansomActionHandler;
import dev.otectus.mcacrime.action.handler.RansomActionHandler;
import dev.otectus.mcacrime.action.handler.ReleaseCaptiveActionHandler;
import dev.otectus.mcacrime.action.handler.RescueActionHandler;
import dev.otectus.mcacrime.action.handler.BailActionHandler;
import dev.otectus.mcacrime.action.handler.CivicServiceActionHandler;
import dev.otectus.mcacrime.action.handler.RestrainActionHandler;
import dev.otectus.mcacrime.action.handler.ReportCrimeActionHandler;
import dev.otectus.mcacrime.action.handler.SettleCaseActionHandler;
import dev.otectus.mcacrime.action.handler.SurrenderActionHandler;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.item.weapon.WeaponDetector;
import dev.otectus.mcacrime.ransom.RansomService;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.util.CrimeDebug;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.PacketDistributor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The single server-authoritative entry point for every gameplay action, whether it arrived from the
 * MCA interaction screen, a world interaction, the captive panel, or a {@code /crime} fallback.
 *
 * <p>Spec §26's Phase 1 gate is that mug, restrain, escape, fine, surrender and ransom all enter here
 * and that no direct command-only mutation remains. The command adapters below therefore do no work of
 * their own: they resolve a target and hand over, so a command can never gain a bonus, skip a lock, or
 * miss a cooldown that the UI path applies.
 */
public final class CrimeActionService {
    private static boolean bootstrapped;
    private static final Map<UUID, ActionMenuSession> MENUS = new ConcurrentHashMap<>();
    private static final long MENU_TTL = 200L;

    /** Actions offered against a villager, in the order the screen groups them. */
    private static final List<ResourceLocation> VILLAGER_MENU = List.of(
            CrimeActionIds.MUG,
            CrimeActionIds.RESTRAIN,
            CrimeActionIds.RANSOM,
            CrimeActionIds.RELEASE_CAPTIVE,
            CrimeActionIds.RESCUE,
            CrimeActionIds.FRISK,
            CrimeActionIds.FENCE_TRADE,
            CrimeActionIds.APOLOGIZE,
            CrimeActionIds.ASK_LOOKOUT,
            CrimeActionIds.ASK_DISTRACTION,
            CrimeActionIds.ASK_ESCAPE_HELP,
            CrimeActionIds.PAY_BAIL,
            CrimeActionIds.REPORT_CRIME,
            CrimeActionIds.INSPECT_CASES,
            CrimeActionIds.ROYAL_DECREE,
            CrimeActionIds.GUARD_ENLIST,
            CrimeActionIds.GUARD_HANDOVER,
            CrimeActionIds.GUARD_INTERVIEW);

    /** Actions offered to a player about their own situation — the captive panel and the player card. */
    private static final List<ResourceLocation> SELF_MENU = List.of(
            CrimeActionIds.ESCAPE,
            CrimeActionIds.CALL_FOR_HELP,
            CrimeActionIds.SURRENDER,
            CrimeActionIds.SETTLE_CASE,
            CrimeActionIds.BAIL,
            CrimeActionIds.CIVIC_SERVICE,
            CrimeActionIds.PAY_RANSOM);

    private CrimeActionService() {}

    public static synchronized void bootstrap() {
        if (bootstrapped) return;
        ActionHandlerRegistry.register(CrimeActionIds.MUG, new MugActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.RESTRAIN, new RestrainActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.APOLOGIZE, new ApologizeActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.RANSOM, new RansomActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.RELEASE_CAPTIVE, new ReleaseCaptiveActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.ESCAPE, new EscapeActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.CALL_FOR_HELP,
                new dev.otectus.mcacrime.action.handler.CallForHelpActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.SURRENDER, new SurrenderActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.SETTLE_CASE, new SettleCaseActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.PAY_RANSOM, new PayRansomActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.RESCUE, new RescueActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.BAIL, new BailActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.FENCE_TRADE, new FenceTradeActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.ASK_LOOKOUT, new AskLookoutActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.ASK_DISTRACTION, new AskDistractionActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.ASK_ESCAPE_HELP, new AskEscapeHelpActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.PAY_BAIL, new PayBailActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.CIVIC_SERVICE, new CivicServiceActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.REPORT_CRIME, new ReportCrimeActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.INSPECT_CASES,
                new dev.otectus.mcacrime.action.handler.InspectVillageCasesActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.FRISK, new FriskActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.GUARD_ENLIST,
                new dev.otectus.mcacrime.action.handler.GuardEnlistActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.GUARD_HANDOVER,
                new dev.otectus.mcacrime.action.handler.GuardHandoverActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.GUARD_INTERVIEW,
                new dev.otectus.mcacrime.action.handler.GuardInterviewActionHandler());
        ActionHandlerRegistry.register(CrimeActionIds.ROYAL_DECREE,
                new dev.otectus.mcacrime.action.handler.RoyalDecreeActionHandler());
        bootstrapped = true;
    }

    public static ActionResult startTargeted(ServerPlayer actor, ResourceLocation action, UUID targetId, UUID nonce) {
        bootstrap();
        if (!(actor.level() instanceof ServerLevel level)) return ActionResult.rejected("mcacrime.action.server_only");
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(actor)) {
            return ActionResult.rejected("mcacrime.action.invalid_target");
        }
        if (!ServerMutationGate.allows(actor.getServer())) return ActionResult.rejected("mcacrime.readonly");
        ActionResult replay = ActionSessionManager.replay(actor.getUUID(), nonce).orElse(null);
        if (replay != null) return replay;
        ActionSession active = ActionSessionManager.forActor(actor.getUUID()).orElse(null);
        if (active != null && active.requestNonce().equals(nonce)) {
            return ActionResult.accepted("mcacrime.action.in_progress");
        }
        if (!actor.getUUID().equals(targetId)
                && !dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(actor,
                        dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_ENTITY)) {
            return ActionResult.rejected("mcacrime.arrest.restrained_denied");
        }
        Entity entity = level.getEntity(targetId);
        if (!(entity instanceof LivingEntity target)) return ActionResult.rejected("mcacrime.action.target_gone");
        if (!actor.getUUID().equals(targetId)
                && (!target.isAlive() || target.isRemoved()
                || !level.dimension().location().equals(target.level().dimension().location())
                || actor.distanceToSqr(target) > 25.0D
                || !CrimeTargetResolver.hasDirectLineOfSight(actor, target, false))) {
            return ActionResult.rejected("mcacrime.action.target_gone");
        }
        CrimeActionHandler handler = ActionHandlerRegistry.get(action);
        if (handler == null) return ActionResult.rejected("mcacrime.action.unknown");
        ActionResult result = handler.start(new PlayerActor(actor), target, level, nonce);
        // Timed and capture actions remember their nonce when their session finishes. Immediate ones
        // do not own an ActionSession, so remember their result here as the replay backstop.
        if (ActionSessionManager.forActor(actor.getUUID()).isEmpty()) {
            ActionSessionManager.remember(actor.getUUID(), nonce, result);
        }
        return result;
    }

    /** Contextual reach, matching the menu's own 4-block gate so both routes agree on "close enough". */
    private static final double CONTEXTUAL_REACH_SQR = 16.0D;

    /**
     * Whether a server-observed world interaction is close enough, present enough and coherent enough
     * to be trusted as a contextual action (0.7.2 12.3).
     *
     * <p>Split out as plain values so the identity, dimension and distance rejections are testable
     * without a level: the caller supplies what it observed, this decides nothing else.
     */
    public static boolean contextualReachValid(UUID actorId, @Nullable UUID targetId,
                                               @Nullable ResourceLocation actorDimension,
                                               @Nullable ResourceLocation targetDimension,
                                               double distanceSqr, boolean lineOfSight, boolean targetAlive) {
        if (actorId == null || targetId == null || actorId.equals(targetId)) return false;
        if (!targetAlive) return false;
        if (actorDimension == null || !actorDimension.equals(targetDimension)) return false;
        return distanceSqr <= CONTEXTUAL_REACH_SQR && lineOfSight;
    }

    /**
     * The trusted contextual entry point: an action the <em>server itself</em> observed the player ask
     * for by interacting with a villager in the world, rather than one a client packet claims was
     * offered on a menu.
     *
     * <p>It therefore mints its own request identity instead of accepting or fabricating a menu nonce --
     * {@link #startFromMenu}'s offered-action and replay checks stay exactly as strict as they were,
     * because nothing here goes through them. What replaces that authorisation is context the server
     * can verify on its own: who asked, that the target is the live entity at that id, same dimension,
     * within reach and in sight, that no session or custody flow already owns either party, and that
     * the action is a peaceful one. Coercion still requires the menu and its weapon gate.
     */
    public static ActionResult startContextual(ServerPlayer actor, ResourceLocation action, LivingEntity target) {
        bootstrap();
        if (!(actor.level() instanceof ServerLevel level)) return ActionResult.rejected("mcacrime.action.server_only");
        if (!actor.isAlive() || actor.isRemoved() || actor.isSpectator())
            return ActionResult.rejected("mcacrime.action.invalid_target");
        if (!ServerMutationGate.allows(actor.getServer())) return ActionResult.rejected("mcacrime.readonly");
        if (!dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(actor,
                dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_ENTITY)) {
            return ActionResult.rejected("mcacrime.arrest.restrained_denied");
        }
        if (target == null) return ActionResult.rejected("mcacrime.action.target_gone");
        // Identity: the entity this id resolves to in this level now, not a reference held from earlier.
        if (level.getEntity(target.getUUID()) != target) return ActionResult.rejected("mcacrime.action.target_gone");
        if (!contextualReachValid(actor.getUUID(), target.getUUID(), level.dimension().location(),
                target.level().dimension().location(), actor.distanceToSqr(target),
                CrimeTargetResolver.hasDirectLineOfSight(actor, target, false),
                target.isAlive() && !target.isRemoved())) {
            return ActionResult.rejected("mcacrime.action.target_gone");
        }
        // A committed flow keeps its claim: an arrest, a mugging or a capture in progress owns these
        // two entities until it ends.
        if (ActionSessionManager.forActor(actor.getUUID()).isPresent()
                || ActionSessionManager.targetLocked(target.getUUID())
                || ActionSessionManager.activeCoerciveAgainst(target.getUUID()).isPresent()) {
            return ActionResult.rejected("mcacrime.action.in_progress");
        }
        if (CustodyRegistry.isCaptive(actor.getServer(), target.getUUID())
                || CustodyRegistry.isCaptive(actor.getServer(), actor.getUUID())) {
            return ActionResult.rejected("mcacrime.action.in_progress");
        }
        CrimeActionHandler handler = ActionHandlerRegistry.get(action);
        if (handler == null) return ActionResult.rejected("mcacrime.action.unknown");
        // Peaceful only. A coercive action is exactly the kind that must be chosen deliberately.
        if (handler.coercive()) return ActionResult.rejected("mcacrime.action.requires_weapon");
        // Server-owned request identity. Immediate actions own no session, so the result is remembered
        // here as the same replay backstop every other route gets.
        UUID nonce = UUID.randomUUID();
        ActionResult result = handler.start(new PlayerActor(actor), target, level, nonce);
        if (ActionSessionManager.forActor(actor.getUUID()).isEmpty()) {
            ActionSessionManager.remember(actor.getUUID(), nonce, result);
        }
        return result;
    }

    /**
     * Starts an action the player performs on themself. Routed through {@link #startTargeted} with the
     * actor as its own target so escape, surrender, fines and ransom payment inherit the same replay
     * cache, the same conflict check and the same handler contract as a targeted action — which is the
     * whole point of the Phase 1 gate.
     */
    public static ActionResult startSelf(ServerPlayer actor, ResourceLocation action, UUID nonce) {
        return startTargeted(actor, action, actor.getUUID(), nonce);
    }

    /**
     * {@code /crime mug}: the MCA villager under the player's crosshair, within the action's own four
     * blocks and in clear view, or a precise reason (0.8.0). Never the nearest villager: gameplay
     * selection does not fall back, so a command cannot rob a bystander the player did not look at.
     * Selection uses the same feet-to-feet reach and sight test the mug handler applies, so the command
     * never offers an action that the handler would then refuse for reach.
     */
    public static int startMugFromCommand(ServerPlayer actor) {
        if (!commandFallbackAllowed(actor)) return 0;
        CrimeTargetResolver.Resolution target = CrimeTargetResolver.resolve(actor, CrimeTargetResolver.Request.of(
                CrimeTargetResolver.Policy.GAMEPLAY, CrimeTargetResolver.Need.MCA_VILLAGER, "/crime mug"));
        if (!target.selected() || !(target.entity() instanceof LivingEntity victim)) {
            actor.sendSystemMessage(target.explain());
            return 0;
        }
        return reportCommandResult(actor, startTargeted(actor, CrimeActionIds.MUG, victim.getUUID(), UUID.randomUUID()));
    }

    /** Command adapter for every self action. Identical validation, timing, locks, and cooldowns. */
    public static int startSelfFromCommand(ServerPlayer actor, ResourceLocation action) {
        if (!commandFallbackAllowed(actor)) return 0;
        return reportCommandResult(actor, startSelf(actor, action, UUID.randomUUID()));
    }

    private static boolean commandFallbackAllowed(ServerPlayer actor) {
        if (McaCrimeConfig.COMMON.allowGameplayCommandFallback.get()) return true;
        actor.sendSystemMessage(Component.translatable("mcacrime.action.commands_disabled"));
        return false;
    }

    /**
     * Reports a command result, staying silent when the handler already explained itself. A service
     * that has messaged the player returns {@code feedback_sent} precisely so the command layer does
     * not print a second, vaguer line on top of the specific one.
     */
    private static int reportCommandResult(ServerPlayer actor, ActionResult result) {
        if (!result.accepted() && !"mcacrime.action.feedback_sent".equals(result.code())) {
            actor.sendSystemMessage(result.message());
        }
        return result.accepted() ? 1 : 0;
    }

    public static boolean openMenu(ServerPlayer actor, UUID targetId) {
        bootstrap();
        if (!(actor.level() instanceof ServerLevel level)) return false;
        if (actor.getUUID().equals(targetId)) return false;
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(actor)) return false;
        if (!dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(actor,
                dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_ENTITY)) {
            return false;
        }
        // Refused at the menu rather than at the action: offering choices that will all be rejected is
        // a worse experience than saying up front that nothing can be done this session.
        if (!ServerMutationGate.allows(actor.getServer())) return false;
        Entity entity = level.getEntity(targetId);
        if (!(entity instanceof LivingEntity target)
                || dev.otectus.mcacrime.bounty.pursuit.BountyGuardSpawner.isBountyGuard(target)
                || !target.isAlive()
                || target.isRemoved()
                || (target instanceof ServerPlayer sp && sp.isSpectator())
                || !level.dimension().location().equals(target.level().dimension().location())
                || actor.distanceToSqr(target) > 16.0D
                || !CrimeTargetResolver.hasDirectLineOfSight(actor, target, false)) return false;
        // Reconciliation must remain reachable with the weapon lowered, including while the
        // villager refuses ordinary conversation. The weapon requirement only filters coercion.
        boolean unarmed = McaCrimeConfig.COMMON.requireWeaponForCrimeMenu.get()
                && WeaponDetector.drawnWeapon(actor).isEmpty();
        return sendMenu(actor, level, target, targetId, VILLAGER_MENU, ActionMenuKind.VILLAGER, unarmed);
    }

    /**
     * Opens the menu a player has about their own situation. The target is the player, so the captive
     * panel and the player card go through the identical validation order as the villager menu.
     */
    public static boolean openSelfMenu(ServerPlayer actor, ActionMenuKind kind) {
        bootstrap();
        if (!(actor.level() instanceof ServerLevel level)) return false;
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(actor)) return false;
        if (!ServerMutationGate.allows(actor.getServer())) return false;
        return sendMenu(actor, level, actor, actor.getUUID(), SELF_MENU, kind, false);
    }

    /**
     * @param nonCoerciveOnly drops coercive entries for unarmed players while retaining peaceful
     *         options such as apologies, release, rescue and fence trading.
     */
    private static boolean sendMenu(ServerPlayer actor, ServerLevel level, LivingEntity target, UUID targetId,
                                    List<ResourceLocation> actionIds, ActionMenuKind kind,
                                    boolean nonCoerciveOnly) {
        long now = level.getGameTime();
        CrimeActor crimeActor = new PlayerActor(actor);
        List<ActionMenuEntry> actions = new ArrayList<>(actionIds.size());
        for (ResourceLocation actionId : actionIds) {
            CrimeActionHandler handler = ActionHandlerRegistry.get(actionId);
            if (nonCoerciveOnly && handler != null && handler.coerciveFor(crimeActor, target, level)) continue;
            ActionMenuEntry entry = buildEntry(actionId, crimeActor, target, level, now);
            if (entry != null) actions.add(entry);
        }
        java.util.Set<ResourceLocation> offered = actions.stream().map(ActionMenuEntry::actionId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        ActionMenuSession menu = new ActionMenuSession(UUID.randomUUID(), actor.getUUID(), targetId,
                level.dimension().location(), 1, now + MENU_TTL, offered);
        MENUS.put(actor.getUUID(), menu);
        ActionMenuContext context = ActionMenuContextBuilder.build(actor, target, level, kind);
        CrimeNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> actor), new ActionMenuS2CPacket(
                menu.id(), menu.revision(), targetId, kind, describe(target), actions, context));
        return true;
    }

    /**
     * Builds one presentation row, or {@code null} when the action should not be shown at all.
     *
     * <p>A {@code HIDDEN} action is one the player has no business knowing exists for this target —
     * "Demand Ransom" against somebody you are not holding names a captive relationship that is not
     * yours. A {@code BLOCKED} action is one they can see but cannot use yet, and it carries the
     * reason, because "you cannot do this and here is why" teaches the rules and an absent row does not.
     */
    @Nullable
    private static ActionMenuEntry buildEntry(ResourceLocation actionId, CrimeActor actor, LivingEntity target,
                                              ServerLevel level, long now) {
        CrimeActionHandler handler = ActionHandlerRegistry.get(actionId);
        if (handler == null) return null;
        ActionAvailability availability = handler.evaluate(actor, target, level, now);
        if (availability.status() == ActionAvailability.Status.HIDDEN) return null;
        ActionDescriptor descriptor = handler.descriptorFor(actor, target, level);
        return new ActionMenuEntry(actionId, descriptor.labelKey(), descriptor.descriptionKey(),
                descriptor.category(), descriptor.legality(), descriptor.duration(),
                descriptor.requirementKeys(), descriptor.hostile(),
                availability.isAvailable(), availability.reason());
    }

    /** Whether this action is one a weapon is the price of admission for. Unknown ids are not. */
    private static boolean isCoercive(ResourceLocation actionId) {
        CrimeActionHandler handler = ActionHandlerRegistry.get(actionId);
        return handler != null && handler.coercive();
    }

    /** The target header shown above the rows: who this is, and nothing quantitative about them. */
    private static Component describe(LivingEntity target) {
        return target.getDisplayName() == null ? Component.empty() : target.getDisplayName().copy();
    }

    public static ActionResult startFromMenu(ServerPlayer actor, StartActionC2SPacket request) {
        if (!(actor.level() instanceof ServerLevel level)) return ActionResult.rejected("mcacrime.action.server_only");
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(actor)) {
            return ActionResult.rejected("mcacrime.action.invalid_target");
        }
        if (!ServerMutationGate.allows(actor.getServer())) return ActionResult.rejected("mcacrime.readonly");
        ActionSession active = ActionSessionManager.forActor(actor.getUUID()).orElse(null);
        if (active != null && active.requestNonce().equals(request.nonce())) {
            return ActionResult.accepted("mcacrime.action.in_progress");
        }
        ActionMenuSession menu = MENUS.get(actor.getUUID());
        if (menu == null || !menu.valid(actor.getUUID(), request.targetId(), level.dimension().location(),
                request.menuId(), request.menuRevision(), level.getGameTime())) {
            actor.sendSystemMessage(Component.translatable("mcacrime.action.stale_menu"));
            return ActionResult.rejected("mcacrime.action.stale_menu");
        }
        // The row has to have been on the menu. A valid menu id is a target context, not a licence for
        // every action the registry knows about.
        if (!menu.offers(request.actionId())) {
            CrimeDebug.crime("Action {} from {} refused: not offered by menu {}",
                    request.actionId(), actor.getGameProfile().getName(), menu.id());
            actor.sendSystemMessage(Component.translatable("mcacrime.action.stale_menu"));
            return ActionResult.rejected("mcacrime.action.stale_menu");
        }
        // Same nonce, different request: a replayed authorisation pointed at something else.
        if (!ActionSessionManager.claimNonce(actor.getUUID(), request.nonce(),
                ActionSessionManager.payloadHash(request.nonce(), request.actionId(), request.targetId(),
                        request.menuRevision()))) {
            CrimeDebug.crime("Action {} from {} refused: nonce {} reused with a different payload",
                    request.actionId(), actor.getGameProfile().getName(), request.nonce());
            actor.sendSystemMessage(Component.translatable("mcacrime.action.stale_menu"));
            return ActionResult.rejected("mcacrime.action.stale_menu");
        }
        // The weapon gate again, on the action rather than on the menu: a menu opened with a sword out
        // and started after it was put away is exactly the sequence a stale panel produces on its own.
        Entity targetEntity = level.getEntity(request.targetId());
        CrimeActionHandler requested = ActionHandlerRegistry.get(request.actionId());
        boolean coercive = targetEntity instanceof LivingEntity livingTarget && requested != null
                ? requested.coerciveFor(new PlayerActor(actor), livingTarget, level)
                : isCoercive(request.actionId());
        if (coercive && McaCrimeConfig.COMMON.requireWeaponForCrimeMenu.get()
                && WeaponDetector.drawnWeapon(actor).isEmpty()) {
            CrimeDebug.crime("Coercive action {} from {} refused: no weapon drawn",
                    request.actionId(), actor.getGameProfile().getName());
            actor.sendSystemMessage(Component.translatable("mcacrime.action.requires_weapon"));
            return ActionResult.rejected("mcacrime.action.requires_weapon");
        }
        ActionResult result = startTargeted(actor, request.actionId(), request.targetId(), request.nonce());
        if (!result.accepted() && !"mcacrime.action.feedback_sent".equals(result.code())) {
            actor.sendSystemMessage(result.message());
        }
        return result;
    }

    /**
     * Drops a player's open menu session. Called on logout: without it {@code MENUS} grows by one
     * dead entry per player who ever opened a menu and is never emptied for the life of the server.
     */
    public static void forgetMenu(UUID actor) {
        MENUS.remove(actor);
        PayBailActionHandler.forget(actor);
    }

    /**
     * The menu this player currently has open.
     *
     * <p>Exposed for the one handler that has to send the client something the client then answers
     * <em>through the same menu session</em>: a bail quote is only payable against the menu it was
     * quoted from, and the alternative would be a second authorisation mechanism beside the one the
     * action engine already validates.
     */
    public static java.util.Optional<ActionMenuSession> openMenuFor(UUID actor) {
        return java.util.Optional.ofNullable(MENUS.get(actor));
    }

    /** Player-facing recovery valve for any authoritative custody record, including legacy orphan records. */
    public static int releaseOwnedCaptives(ServerPlayer player) {
        if (player.getServer() == null) return 0;
        List<CustodyRecord> owned = List.copyOf(CustodyRegistry.byOwner(player.getServer(), player.getUUID()));
        int released = 0;
        for (CustodyRecord record : owned) {
            if (!record.isLawful()) {
                CustodyService.release(player.getServer(), record.getCaptive(), CustodyReleaseReason.RELEASED_BY_CAPTOR);
                released++;
            }
        }
        player.sendSystemMessage(Component.translatable(
                released == 0 ? "mcacrime.release.none" : "mcacrime.release.all", released));
        return released;
    }

    /**
     * Demanding a ransom names a specific captive, so it stays a targeted action. The command form
     * resolves the captive the caller actually owns rather than asking them to type a UUID.
     */
    public static int demandRansomFromCommand(ServerPlayer player) {
        if (!commandFallbackAllowed(player)) return 0;
        return RansomService.demand(player);
    }

    /**
     * The living entity under the player's crosshair within {@code reach} of their eyes, or null.
     *
     * <p>0.8.0 fix: this used to pass {@code reach * reach} to the {@code ProjectileUtil} overload whose
     * last argument is a hitbox <em>inflation</em>, so every candidate box grew by sixteen blocks, the
     * player's eye sat inside all of them, and the ray clipped nothing -- {@code /crime mug} and
     * {@code /crime report} could not target anything at all. It now uses the resolver's crosshair:
     * blocks clipped first, then hitboxes with vanilla's pick radius. Commands use
     * {@link CrimeTargetResolver} directly, which also explains a miss.
     */
    @Nullable
    public static LivingEntity rayTraceLiving(ServerPlayer player, double reach) {
        return CrimeTargetResolver.crosshair(player, reach) instanceof LivingEntity living ? living : null;
    }
}
