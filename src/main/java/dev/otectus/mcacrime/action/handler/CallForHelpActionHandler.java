package dev.otectus.mcacrime.action.handler;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.*;
import dev.otectus.mcacrime.ai.NpcAwareness;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.enforcement.NpcCriminalPursuit;
import dev.otectus.mcacrime.enforcement.ResponderAssignments;
import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate-limited local captive call-for-help action (0.9.7).
 *
 * <p>When head/mouth tape is still applied ({@code voiceGag()}), emits a short-range muffled cry and reminds the
 * captive to free their mouth first. Once able to speak, notifies nearby players and alerts eligible local guards
 * under normal auditory/distance rules without global omniscience.
 */
public final class CallForHelpActionHandler implements CrimeActionHandler {

    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.self(CrimeActionIds.CALL_FOR_HELP,
            ActionCategory.RESTRAIN, ActionLegality.CONTEXTUAL, ActionDuration.INSTANT, false);
    private static final ActionDescriptor LAWFUL_DESCRIPTOR = ActionDescriptor.self(CrimeActionIds.CALL_FOR_HELP,
            ActionCategory.RESTRAIN, ActionLegality.LAWFUL, ActionDuration.INSTANT, false);
    private static final ActionDescriptor CRIMINAL_DESCRIPTOR = ActionDescriptor.self(CrimeActionIds.CALL_FOR_HELP,
            ActionCategory.RESTRAIN, ActionLegality.CRIMINAL, ActionDuration.INSTANT, false);

    private static final Map<UUID, Long> LAST_CALL_TICK = new ConcurrentHashMap<>();

    public static void clearCooldowns() {
        LAST_CALL_TICK.clear();
    }

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionDescriptor descriptorFor(CrimeActor actor, LivingEntity target, ServerLevel level) {
        if (actor == null || level == null) {
            return DESCRIPTOR;
        }
        return CustodyRegistry.get(level.getServer(), actor.id())
                .map(c -> c.isLawful() ? CRIMINAL_DESCRIPTOR : LAWFUL_DESCRIPTOR)
                .orElse(DESCRIPTOR);
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        ServerPlayer player = actor.asPlayer();
        if (player == null || !actor.id().equals(target.getUUID())) {
            return ActionAvailability.hidden("mcacrime.action.invalid_target");
        }
        PhysicalRestraintState state = RestraintService.state(player);
        boolean restrained = state != null && state.restrained();
        boolean captive = CustodyRegistry.isCaptive(level.getServer(), actor.id());
        if (!restrained && !captive) {
            return ActionAvailability.hidden("mcacrime.captive.escape.not_held");
        }
        if (RestraintService.policy(player).voiceGag()) {
            return ActionAvailability.available();
        }
        return ActionAvailability.available();
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        ServerPlayer captive = actor.asPlayer();
        if (captive == null || !evaluate(actor, target, level, level.getGameTime()).isAvailable()) {
            return ActionResult.rejected("mcacrime.captive.escape.not_held");
        }
        long now = level.getGameTime();
        int cooldown = McaCrimeConfig.COMMON.captiveCallForHelpCooldownTicks.get();
        Long last = LAST_CALL_TICK.get(captive.getUUID());
        if (last != null && now >= last && now - last < cooldown) {
            long wait = cooldown - (now - last);
            captive.sendSystemMessage(Component.translatable("mcacrime.captive.callhelp.cooldown", wait));
            return ActionResult.rejected("mcacrime.action.feedback_sent");
        }
        LAST_CALL_TICK.put(captive.getUUID(), now);

        double radius = McaCrimeConfig.COMMON.captiveCallForHelpRadius.get();
        boolean gagged = RestraintService.policy(captive).voiceGag();
        if (gagged) {
            double muffledRadius = Math.max(4.0D, radius * 0.5D);
            level.playSound(null, captive.blockPosition(), SoundEvents.VILLAGER_AMBIENT, SoundSource.PLAYERS,
                    0.45F, 0.7F);
            captive.sendSystemMessage(Component.translatable("mcacrime.captive.callhelp.muffled_self"));
            AABB box = captive.getBoundingBox().inflate(muffledRadius);
            for (ServerPlayer listener : level.getEntitiesOfClass(ServerPlayer.class, box)) {
                if (listener != captive && listener.distanceToSqr(captive) <= muffledRadius * muffledRadius) {
                    listener.sendSystemMessage(Component.translatable(
                            "mcacrime.captive.callhelp.muffled_heard", captive.getDisplayName()));
                }
            }
            return ActionResult.accepted("mcacrime.action.feedback_sent");
        }

        level.playSound(null, captive.blockPosition(), SoundEvents.VILLAGER_HURT, SoundSource.PLAYERS,
                0.9F, 1.15F);
        AABB box = captive.getBoundingBox().inflate(radius);
        int playersHeard = 0;
        for (ServerPlayer listener : level.getEntitiesOfClass(ServerPlayer.class, box)) {
            if (listener == captive || listener.distanceToSqr(captive) > radius * radius) {
                continue;
            }
            int dist = (int) Math.round(Math.sqrt(listener.distanceToSqr(captive)));
            listener.sendSystemMessage(Component.translatable(
                    "mcacrime.captive.callhelp.heard", captive.getDisplayName(), dist));
            playersHeard++;
        }

        // Alert local eligible guards / responders under normal auditory awareness within radius
        int respondersAlerted = 0;
        CustodyRecord custody = CrimeWorldData.get(level.getServer()).getCustody(captive.getUUID());
        boolean unlawful = custody != null && !custody.isLawful();
        if (unlawful) {
            for (LivingEntity responder : level.getEntitiesOfClass(LivingEntity.class, box,
                    e -> e != captive && e.isAlive()
                            && EntitySelectors.isAvailableResponder(e)
                            && NpcAwareness.canRespondAsGuard(e)
                            && e.distanceToSqr(captive) <= radius * radius)) {
                if (ResponderAssignments.isEscorting(level.getServer(), responder.getUUID(), captive.getUUID())
                        || NpcCriminalPursuit.isAssignedElsewhere(responder.getUUID(), captive.getUUID())) {
                    continue;
                }
                if (McaCompat.moveVillagerTo(responder, captive.getX(), captive.getY(), captive.getZ(), 1.05D)) {
                    respondersAlerted++;
                }
            }
        }
        captive.sendSystemMessage(Component.translatable("mcacrime.captive.callhelp.sent",
                playersHeard, respondersAlerted));
        return ActionResult.accepted("mcacrime.action.feedback_sent");
    }

    @Override
    public void tick(ActionSession session, CrimeActor actor, LivingEntity target, ServerLevel level) {}
}
