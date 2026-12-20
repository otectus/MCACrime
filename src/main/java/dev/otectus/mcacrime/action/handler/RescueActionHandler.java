package dev.otectus.mcacrime.action.handler;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.*;
import dev.otectus.mcacrime.audio.CrimeSounds;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.dialogue.CrimeDialogueService;
import dev.otectus.mcacrime.dialogue.DialogueEvents;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cutting somebody else's captive free (spec §14.3).
 *
 * <p>This is the counterplay kidnapping did not have. Until now a captivity ended in exactly three
 * ways — the captor chose to end it, the captive ground out the escape work, or the real-time cap
 * expired — and none of those involve anybody else in the world. A kidnapping nobody else can
 * intervene in is not a crime in a village, it is a private timer, and the rest of the mod's
 * machinery (witnesses telling guards, a ransom being negotiated, a family paying) has no ending it
 * can actually produce.
 *
 * <p>Restraint strength is expressed as the rescuer's time and equipment rather than as a die roll,
 * matching the escape redesign in §14.6: rope yields to any blade, cuffs take substantially longer
 * without a key, and locked cuffs need one. That keeps the counterplay legible — a rescuer can look
 * at what the captor used and know what they need.
 *
 * <p>Rescuing is never a crime, including when the captivity is lawful — but a lawful captive is a
 * prisoner, and freeing one is the {@code jailbreak} that {@code JailConfine} already commits. So
 * this handler refuses lawful custody outright and leaves that path where it is, rather than opening
 * a second, unpoliced way out of a jail sentence.
 */
public final class RescueActionHandler implements CrimeActionHandler {

    private static final double REACH_SQR = 16.0D;
    /** How much longer cuffs take than rope when the rescuer has no key. */
    private static final double CUFFS_WITHOUT_KEY = 2.5D;
    /** How much faster the right key makes it. */
    private static final double WITH_KEY = 0.5D;

    private record PinnedCustody(@javax.annotation.Nullable UUID custodyId, long generation) {
    }

    private static final Map<UUID, PinnedCustody> PINNED = new ConcurrentHashMap<>();

    public static void clearRuntime() {
        PINNED.clear();
    }

    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.of(CrimeActionIds.RESCUE,
            ActionCategory.RESOLVE, ActionLegality.LAWFUL, ActionDuration.SHORT, false,
            ActionRequirement.KEY);

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        if (!McaCrimeConfig.COMMON.enableRescue.get()) {
            return ActionAvailability.hidden("mcacrime.rescue.disabled");
        }
        ServerPlayer player = actor.asPlayer();
        MinecraftServer server = level.getServer();
        if (player == null || server == null) {
            return ActionAvailability.hidden("mcacrime.rescue.invalid");
        }
        if (actor.id().equals(target.getUUID())) {
            // Freeing yourself is escaping, and escaping has its own work, cooldown and single roll.
            // Offering it here as well would be a second way out with none of those.
            return ActionAvailability.hidden("mcacrime.rescue.self");
        }
        CustodyRecord record = CrimeWorldData.get(server).getCustody(target.getUUID());
        if (record == null) {
            return ActionAvailability.hidden("mcacrime.rescue.not_held");
        }
        boolean bountyEscort = target instanceof ServerPlayer
                && dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.isActiveEscortCaptive(
                        server, target.getUUID());
        if (record.isLawful() && !bountyEscort) {
            return ActionAvailability.blocked("mcacrime.rescue.lawful");
        }
        if (record.getOwner().ownerUuid().filter(actor.id()::equals).isPresent()) {
            return ActionAvailability.hidden("mcacrime.rescue.own_captive");
        }
        if (CrimeWorldData.get(server).isCaptive(actor.id())) {
            return ActionAvailability.blocked("mcacrime.rescue.while_held");
        }
        if (!actor.canReach(target, REACH_SQR)) {
            return ActionAvailability.blocked("mcacrime.rescue.range");
        }
        // Unlawful kidnapping cuffs require a key; pre-intake bounty escorts permit close-range prying or tools (§4).
        if (!bountyEscort && needsKey(server, target.getUUID()) && !CrimeItems.hasKey(player)) {
            return ActionAvailability.blocked("mcacrime.rescue.needs_key");
        }
        return ActionAvailability.available();
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        long now = level.getGameTime();
        ActionAvailability availability = evaluate(actor, target, level, now);
        if (!availability.isAvailable()) {
            return ActionResult.rejected(availability.reason());
        }
        ServerPlayer player = actor.asPlayer();
        CustodyRecord record = CrimeWorldData.get(level.getServer()).getCustody(target.getUUID());
        ActionSession session = new ActionSession(UUID.randomUUID(), nonce, CrimeActionIds.RESCUE,
                actor.id(), target.getUUID(), level.dimension().location(), actor.entity().position(), now,
                channelTicks(player, record));
        PINNED.put(session.sessionId(), new PinnedCustody(
                record == null ? null : record.getCustodyId(),
                record == null ? 0L : record.getGeneration()));
        if (!ActionSessionManager.begin(session)) {
            PINNED.remove(session.sessionId());
            return ActionResult.rejected("mcacrime.action.conflict");
        }
        if (player != null && target instanceof ServerPlayer
                && dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.isActiveEscortCaptive(
                        level.getServer(), target.getUUID())) {
            dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.beginRescueObservation(
                    session.sessionId(), level, player, target);
        }
        actor.sendMessage(Component.translatable("mcacrime.rescue.started"));
        return ActionResult.accepted("mcacrime.rescue.started");
    }

    @Override
    public void tick(ActionSession session, CrimeActor actor, LivingEntity target, ServerLevel level) {
        LivingEntity self = actor.entity();
        if (self.distanceToSqr(session.actorStart()) > 2.25D) {
            ActionSessionManager.cancel(session, CancelReason.MOVED);
            return;
        }
        if (self.distanceToSqr(target) > REACH_SQR) {
            ActionSessionManager.cancel(session, CancelReason.OUT_OF_RANGE);
            return;
        }
        if (!self.hasLineOfSight(target)) {
            ActionSessionManager.cancel(session, CancelReason.LOST_SIGHT);
            return;
        }
        if (!McaCrimeConfig.COMMON.enableRescue.get()) {
            ActionSessionManager.cancel(session, CancelReason.REFUSED);
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !server.isSameThread()) {
            return;
        }
        CustodyRecord record = CrimeWorldData.get(server).getCustody(target.getUUID());
        PinnedCustody pinned = PINNED.get(session.sessionId());
        boolean bountyEscort = target instanceof ServerPlayer
                && dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.isActiveEscortCaptive(
                        server, target.getUUID());
        if (record == null || (record.isLawful() && !bountyEscort)
                || (pinned != null && (!Objects.equals(pinned.custodyId(), record.getCustodyId())
                || pinned.generation() != record.getGeneration()))) {
            dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.forgetRescueObservation(session.sessionId());
            ActionSessionManager.cancel(session, CancelReason.TARGET_GONE);
            return;
        }
        ServerPlayer rescuer = actor.asPlayer();
        if (bountyEscort && rescuer != null && (level.getGameTime() % 5L == 0L)) {
            dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.sampleRescueObservation(
                    session.sessionId(), level, rescuer, target);
        }
        if (!session.advance()) {
            return;
        }

        if (bountyEscort) {
            PINNED.remove(session.sessionId());
            if (rescuer == null || !(target instanceof ServerPlayer captivePlayer)
                    || !dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.completePlayerRescue(
                            rescuer, captivePlayer, session.sessionId())) {
                dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.forgetRescueObservation(session.sessionId());
                ActionSessionManager.cancel(session, CancelReason.TARGET_GONE);
                return;
            }
            CrimeSounds.rescued(target);
            ActionSessionManager.finish(session, ActionResult.accepted("mcacrime.rescue.done",
                    target.getDisplayName()));
            return;
        }

        if (rescuer != null && needsKey(server, target.getUUID()) && !CrimeItems.hasKey(rescuer)) {
            rescuer.sendSystemMessage(Component.translatable("mcacrime.rescue.needs_key"));
            ActionSessionManager.cancel(session, CancelReason.REFUSED);
            return;
        }
        PINNED.remove(session.sessionId());
        java.util.UUID captor = record.getOwner().ownerUuid().orElse(null);
        boolean released = CustodyService.release(server, target.getUUID(), CustodyReleaseReason.RESCUED,
                session.sessionId());
        if (!released) {
            ActionSessionManager.cancel(session, CancelReason.TARGET_GONE);
            return;
        }
        // An officer's rescue task is done (0.8.0 review G2); paid only for a captor other than themselves.
        dev.otectus.mcacrime.guard.GuardService.onRescued(rescuer, target.getUUID(), captor);
        CrimeSounds.rescued(target);

        if (rescuer != null) {
            // The gratitude payout. rescueHeartGain has been in the config since 0.1.0 with nothing
            // reading it; this is the action it was always describing.
            int hearts = McaCrimeConfig.COMMON.rescueHeartGain.get();
            if (McaCompat.isMcaVillager(target)) {
                if (hearts > 0) {
                    McaCompat.addHearts(rescuer, target, hearts);
                }
                grantFamilyGratitude(server, rescuer, target, McaCrimeConfig.COMMON.familyHeartGain.get());
                dev.otectus.mcacrime.integration.CrimeIntegrationHooks.onCaptiveRescued(
                        server, rescuer, target, record.getCustodyId());
            }
            rescuer.sendSystemMessage(Component.translatable("mcacrime.rescue.done",
                    McaCompat.getVillagerDisplayName(target)));
            if (McaCompat.isMcaVillager(target)) {
                CrimeDialogueService.speak(target, rescuer, DialogueEvents.CAPTIVE_RESCUED,
                        CrimeDialogueService.context(level, target, rescuer, session.sessionId(),
                                DialogueEvents.CAPTIVE_RESCUED));
            }
        }
        ActionSessionManager.finish(session, ActionResult.accepted("mcacrime.rescue.done",
                McaCompat.getVillagerDisplayName(target)));
    }

    @Override
    public void cancel(ActionSession session, CancelReason reason) {
        PINNED.remove(session.sessionId());
        dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.forgetRescueObservation(session.sessionId());
    }

    /**
     * The freed villager's family thinks well of the rescuer too, by {@code familyHeartGain}.
     *
     * <p>This mirrors the {@code familyHeartLoss} that kidnapping already applies in the other
     * direction. Taking somebody's spouse costs you with the spouse; giving them back should be worth
     * something to the same person, or the relationship graph only ever moves one way. The amount is
     * its own key rather than a fraction of {@code rescueHeartGain}: the two have sat side by side in
     * the config since 0.1.0, and until now the family one was never read.
     */
    private static void grantFamilyGratitude(MinecraftServer server, ServerPlayer rescuer,
                                             LivingEntity rescued, int familyHearts) {
        if (familyHearts <= 0 || !McaCompat.isRelationshipApiAvailable()) {
            return;
        }
        for (UUID relative : McaCompat.getCloseRelativeUuids(rescued, 1)) {
            for (ServerLevel level : server.getAllLevels()) {
                var entity = level.getEntity(relative);
                if (entity instanceof LivingEntity family && McaCompat.isMcaVillager(family)) {
                    McaCompat.addHearts(rescuer, family, familyHearts);
                    break;
                }
            }
        }
    }

    /**
     * Whether anything worn on this captive needs a key to come off.
     *
     * <p>Asked of the physical state rather than the custody row, which stopped naming a restraint in
     * 0.7.5. A captive wearing tape and cuffs needs the key for the cuffs, so any keyed slot counts.
     */
    private static boolean needsKey(MinecraftServer server, UUID captive) {
        var state = CrimeWorldData.get(server).physicalRestraint(captive);
        if (state == null) {
            return false;
        }
        for (var slot : dev.otectus.mcacrime.restraint.RestraintSlot.values()) {
            boolean keyed = state.slot(slot)
                    .flatMap(dev.otectus.mcacrime.restraint.AppliedRestraint::definition)
                    .map(definition -> definition.keyItem().isPresent())
                    .orElse(false);
            if (keyed) {
                return true;
            }
        }
        return false;
    }

    /**
     * How long this rescue takes, from what is on the captive and what the rescuer brought.
     *
     * <p>A keyed restraint never reaches here without a key — {@link #evaluate} blocks that — so the
     * key discount is the only branch it has. Keyless gear is cut or peeled off, and a rescuer with a
     * blade is quicker at it.
     */
    private static int channelTicks(ServerPlayer rescuer, CustodyRecord record) {
        int base = McaCrimeConfig.COMMON.rescueChannelTicks.get();
        MinecraftServer server = rescuer == null ? null : rescuer.getServer();
        if (server != null && record != null
                && dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService.isActiveEscortCaptive(
                        server, record.getCaptive())) {
            boolean fastTool = CrimeItems.hasKey(rescuer)
                    || rescuer.getMainHandItem().is(CrimeItems.LOCKPICK.get())
                    || rescuer.getOffhandItem().is(CrimeItems.LOCKPICK.get());
            double mult = fastTool ? WITH_KEY : (CrimeItems.hasCuttingTool(rescuer) ? 1.0D : 1.75D);
            return Math.max(10, (int) Math.round(base * mult));
        }
        boolean keyed = server != null && record != null && needsKey(server, record.getCaptive());
        double multiplier = keyed
                ? (CrimeItems.hasKey(rescuer) ? WITH_KEY : CUFFS_WITHOUT_KEY)
                : (CrimeItems.hasCuttingTool(rescuer) ? 0.5D : 1.0D);
        return Math.max(1, (int) Math.round(base * multiplier));
    }
}
