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
 * Taking a witness's statement for an officer's interview task (0.8.0 review G2). Shown only on the task's own
 * witness, to the officer holding the task.
 */
public final class GuardInterviewActionHandler implements CrimeActionHandler {
    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.of(CrimeActionIds.GUARD_INTERVIEW,
            ActionCategory.INVESTIGATE, ActionLegality.LAWFUL, ActionDuration.INSTANT, false, ActionRequirement.AUTHORITY);

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        ServerPlayer player = actor.asPlayer();
        if (player == null || GuardService.onDuty(player) == null) {
            return ActionAvailability.hidden("");
        }
        var task = GuardService.currentTask(player).orElse(null);
        return task != null && task.kind() == dev.otectus.mcacrime.guard.GuardTask.Kind.INTERVIEW
                && target.getUUID().equals(task.subject()) ? ActionAvailability.available() : ActionAvailability.hidden("");
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        ServerPlayer player = actor.asPlayer();
        if (player == null) {
            return ActionResult.rejected("mcacrime.guard.not_officer");
        }
        GuardService.Result result = GuardService.interview(player, target);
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
