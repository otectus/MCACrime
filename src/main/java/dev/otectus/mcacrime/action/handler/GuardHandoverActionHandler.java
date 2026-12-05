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
 * Handing the subject of an officer's arrest or recovery task to one of the village's guards (0.8.0 review G2).
 * Shown only to an on-duty officer holding such a task.
 */
public final class GuardHandoverActionHandler implements CrimeActionHandler {
    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.of(CrimeActionIds.GUARD_HANDOVER,
            ActionCategory.SPECIAL, ActionLegality.LAWFUL, ActionDuration.INSTANT, false, ActionRequirement.AUTHORITY);

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        ServerPlayer player = actor.asPlayer();
        if (player == null || !dev.otectus.mcacrime.detect.EntitySelectors.isAvailableResponder(target)
                || GuardService.onDuty(player) == null) {
            return ActionAvailability.hidden("");
        }
        var task = GuardService.currentTask(player).orElse(null);
        return task != null && (task.kind() == dev.otectus.mcacrime.guard.GuardTask.Kind.ARREST
                || task.kind() == dev.otectus.mcacrime.guard.GuardTask.Kind.RECOVER)
                ? ActionAvailability.available() : ActionAvailability.hidden("");
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        ServerPlayer player = actor.asPlayer();
        if (player == null) {
            return ActionResult.rejected("mcacrime.guard.not_officer");
        }
        GuardService.Result result = GuardService.handover(player, target);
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
