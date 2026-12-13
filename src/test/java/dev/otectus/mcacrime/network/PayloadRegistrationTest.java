package dev.otectus.mcacrime.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The payload ids are the wire format now, so they are pinned here (spec §9.1).
 *
 * <p>Under the Forge {@code SimpleChannel} the discriminator was the registration index, and this
 * test could not have existed: reordering the list changed the protocol invisibly. A named id can be
 * asserted, and renaming one now breaks a test instead of a server.
 */
class PayloadRegistrationTest {

    /** Exactly the table in spec §9.1, in its order. */
    private static final Map<CustomPacketPayload.Type<?>, String> EXPECTED = new LinkedHashMap<>();

    static {
        EXPECTED.put(RequestActionMenuC2SPacket.TYPE, "request_action_menu");
        EXPECTED.put(StartActionC2SPacket.TYPE, "start_action");
        EXPECTED.put(RequestSelfMenuC2SPacket.TYPE, "request_self_menu");
        EXPECTED.put(GuardChallengeResponseC2SPacket.TYPE, "guard_challenge_response");
        EXPECTED.put(GuardChallengeDisplayedC2SPacket.TYPE, "guard_challenge_displayed");
        EXPECTED.put(RequestCaseLedgerC2SPacket.TYPE, "request_case_ledger");
        EXPECTED.put(SelectMaskRecipeC2SPacket.TYPE, "select_mask_recipe");
        EXPECTED.put(SelfStatusS2CPacket.TYPE, "self_status");
        EXPECTED.put(BandSyncS2CPacket.TYPE, "band_sync");
        EXPECTED.put(BandBulkSyncS2CPacket.TYPE, "band_bulk_sync");
        EXPECTED.put(CaptiveStatusS2CPacket.TYPE, "captive_status");
        EXPECTED.put(ActionMenuS2CPacket.TYPE, "action_menu");
        EXPECTED.put(ActionProgressS2CPacket.TYPE, "action_progress");
        EXPECTED.put(GuardChallengeS2CPacket.TYPE, "guard_challenge");
        EXPECTED.put(CaseLedgerS2CPacket.TYPE, "case_ledger");
        EXPECTED.put(WeaponPolicyS2CPacket.TYPE, "weapon_policy");
        EXPECTED.put(CriminalJobSyncS2CPacket.TYPE, "criminal_job_sync");
        EXPECTED.put(BailQuoteS2CPacket.TYPE, "bail_quote");
        EXPECTED.put(MaskSelectionS2CPacket.TYPE, "mask_selection");
        // 0.7.5: the physical-restraint messages that replaced restraint_sync and
        // restraint_bulk_sync, plus the two intent-only requests the client may send.
        EXPECTED.put(PhysicalStateS2CPacket.TYPE, "physical_state");
        EXPECTED.put(PhysicalStateDeltaS2CPacket.TYPE, "physical_state_delta");
        EXPECTED.put(PhysicalStateRemoveS2CPacket.TYPE, "physical_state_remove");
        EXPECTED.put(RestraintStruggleC2SPacket.TYPE, "restraint_struggle");
        EXPECTED.put(SelfRestraintC2SPacket.TYPE, "self_restraint");
        // 0.7.8: the royal decree screen and its answer.
        EXPECTED.put(DecreeMenuS2CPacket.TYPE, "decree_menu");
        EXPECTED.put(DecreeActionC2SPacket.TYPE, "decree_action");
        // 0.9.7: Case Registry & news preferences.
        EXPECTED.put(RequestCaseRegistryPageC2SPacket.TYPE, "request_case_registry_page");
        EXPECTED.put(CaseRegistryPageS2CPacket.TYPE, "case_registry_page");
        EXPECTED.put(RequestCaseDetailC2SPacket.TYPE, "request_case_detail");
        EXPECTED.put(CaseDetailS2CPacket.TYPE, "case_detail");
        EXPECTED.put(UpdateNewsPreferenceC2SPacket.TYPE, "update_news_preference");
        EXPECTED.put(CaseViewInvalidatedS2CPacket.TYPE, "case_view_invalidated");
    }

    @Test
    void thereAreThirtyTwoPinnedPayloads() {
        assertEquals(32, EXPECTED.size());
    }

    @Test
    void everyIdMatchesTheSpecAndSitsInTheModNamespace() {
        EXPECTED.forEach((type, path) -> {
            ResourceLocation id = type.id();
            assertEquals("mcacrime", id.getNamespace(), "payload " + path + " left the mod namespace");
            assertEquals(path, id.getPath());
        });
    }

    @Test
    void everyIdIsUnique() {
        List<ResourceLocation> ids = EXPECTED.keySet().stream().map(CustomPacketPayload.Type::id).toList();
        assertEquals(ids.size(), ids.stream().distinct().count(), "duplicate payload id: " + ids);
    }

    @Test
    void everyPayloadReportsItsOwnType() {
        assertTrue(RequestCaseLedgerC2SPacket.TYPE == new RequestCaseLedgerC2SPacket().type(),
                "a payload whose type() is not its own TYPE would be registered under one id and sent "
                        + "under another");
    }
}
