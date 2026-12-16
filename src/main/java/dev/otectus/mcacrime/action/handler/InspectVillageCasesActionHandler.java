package dev.otectus.mcacrime.action.handler;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.action.ActionAvailability;
import dev.otectus.mcacrime.action.ActionCategory;
import dev.otectus.mcacrime.action.ActionDescriptor;
import dev.otectus.mcacrime.action.ActionDuration;
import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.action.ActionResult;
import dev.otectus.mcacrime.action.ActionSession;
import dev.otectus.mcacrime.action.CrimeActionHandler;
import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.action.CrimeActor;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.detect.CrimeCommunityResolver;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.dialogue.CrimeDialogueService;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

/** Peaceful guard interaction that opens the server-authorized Case Registry for the guard's jurisdiction. */
public final class InspectVillageCasesActionHandler implements CrimeActionHandler {

    private static final ResourceLocation CASE_INQUIRY_EVENT = McaCrime.id("case_inquiry");
    private static final ActionDescriptor DESCRIPTOR = ActionDescriptor.of(CrimeActionIds.INSPECT_CASES,
            ActionCategory.INVESTIGATE, ActionLegality.LAWFUL, ActionDuration.INSTANT, false);

    @Override
    public ActionDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ActionAvailability evaluate(CrimeActor actor, LivingEntity target, ServerLevel level, long now) {
        ServerPlayer player = actor.asPlayer();
        if (player == null || !EntitySelectors.isResponder(target)) {
            return ActionAvailability.hidden("");
        }
        if (!EntitySelectors.isAvailableResponder(target)) {
            return ActionAvailability.blocked("mcacrime.report.rejected.guard_unavailable");
        }
        return ActionAvailability.available();
    }

    @Override
    public ActionResult start(CrimeActor actor, LivingEntity target, ServerLevel level, UUID nonce) {
        ActionAvailability available = evaluate(actor, target, level, level.getGameTime());
        if (!available.isAvailable()) {
            return ActionResult.rejected(available.reason());
        }
        ServerPlayer player = actor.asPlayer();
        String scope = CrimeCommunityResolver.resolve(target, level)
                .map(CrimeCommunityKey::toString)
                .orElse("");
        CrimeDialogueService.speak(target, player, CASE_INQUIRY_EVENT,
                CrimeDialogueService.context(level, target, player, nonce, CASE_INQUIRY_EVENT));
        CaseAccessPolicy.RegistryPage page = CaseAccessPolicy.queryPage(player,
                CaseAccessPolicy.Tab.VILLAGE_DOCKET, CaseAccessPolicy.Filter.ALL_ACTIVE, scope, "", 0);
        CrimeNetwork.sendCaseRegistryPage(player, CaseRegistryPageS2CPacket.from(page, true));
        return ActionResult.accepted("mcacrime.action.feedback_sent");
    }

    @Override
    public void tick(ActionSession session, CrimeActor actor, LivingEntity target, ServerLevel level) {
    }
}
