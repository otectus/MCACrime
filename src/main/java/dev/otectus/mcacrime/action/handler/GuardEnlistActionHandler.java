package dev.otectus.mcacrime.action.handler;

import dev.otectus.mcacrime.action.ActionAvailability;
import dev.otectus.mcacrime.action.ActionCategory;
import dev.otectus.mcacrime.action.ActionDescriptor;
import dev.otectus.mcacrime.action.ActionDuration;
import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.action.ActionRequirement;
import dev.otectus.mcacrime.action.ActionResult;
import dev.otectus.mcacrime.action.ActionSession;
import dev.otectus.mcacrime.action.CrimeActionHandler;
import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.action.CrimeActor;
import dev.otectus.mcacrime.guard.GuardService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

/**
 * Enlisting with one of a village's guards (0.8.0 review G1). Instant and lawful; the server checks the village, the
 * recruiter and the player's standing at the moment it is chosen. Hidden from anybody already commissioned.
 */
public final class GuardEnlistActionHandler implements CrimeActionHandler {
    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.of(CrimeActionIds.GUARD_ENLIST,
            ActionCategory.SPECIAL, ActionLegality.LAWFUL, ActionDuration.INSTANT, false, ActionRequirement.AUTHORITY);

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        ServerPlayer player = actor.asPlayer();
        if (player == null || !dev.otectus.mcacrime.detect.EntitySelectors.isAvailableResponder(target)
                || !dev.otectus.mcacrime.McaCrimeConfig.COMMON.guardServiceEnabled.get()) {
            return ActionAvailability.hidden("");
        }
        var commission = dev.otectus.mcacrime.state.world.CrimeWorldData.get(level.getServer()).store(dev.otectus.mcacrime.guard.GuardStore.class)
                .commission(player.getUUID());
        if (commission == null) {
            return ActionAvailability.available();
        }
        return switch (commission.status()) {
            case ACTIVE -> ActionAvailability.hidden("");
            case SUSPENDED -> ActionAvailability.blocked("mcacrime.guard.duty.suspended");
            case REVOKED -> ActionAvailability.blocked("mcacrime.guard.join.revoked");
            case RESIGNED -> ActionAvailability.available();
        };
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        ServerPlayer player = actor.asPlayer();
        if (player == null) {
            return ActionResult.rejected("mcacrime.guard.not_officer");
        }
        GuardService.Result result = GuardService.join(player, target);
        if (result.ok()) {
            player.sendSystemMessage(result.message());
            return ActionResult.accepted("mcacrime.action.feedback_sent");
        }
        return ActionResult.rejected(result.key(), result.args());
    }

    @Override
    public void tick(ActionSession session, CrimeActor actor, LivingEntity target, ServerLevel level) {
    }
}
