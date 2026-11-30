package dev.otectus.mcacrime.locks;

import dev.otectus.mcacrime.facility.TownsteadBuildingRef;
import dev.otectus.mcacrime.locks.LockTamperingService.Act;
import dev.otectus.mcacrime.locks.LockTamperingService.Authorization;
import dev.otectus.mcacrime.locks.LockTamperingService.Facts;
import dev.otectus.mcacrime.locks.LockTamperingService.Stage;
import dev.otectus.mcacrime.property.PropertyAccess;
import dev.otectus.mcacrime.property.PropertyAccessRule;
import dev.otectus.mcacrime.property.PropertyActor;
import dev.otectus.mcacrime.property.PropertyOwnerKind;
import dev.otectus.mcacrime.property.PropertyPolicy;
import dev.otectus.mcacrime.property.PropertySource;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lock-tampering law row by row (0.8.0 review D3), and how a foreign lock's title is read from property law.
 */
class LockTamperingTableTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final BlockPos AT = new BlockPos(10, 64, -3);
    private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static Act act(UUID owner, boolean known, boolean communal, boolean granted) {
        return new Act(UUID.randomUUID(), "test", null, 0L, OVERWORLD, AT, owner, known, Stage.BYPASS, communal,
                granted);
    }

    /** A stranger with no special standing, inside a village, on a server with default law. */
    private static Facts stranger() {
        return new Facts(true, ACTOR, false, false, false, false, true, false, true);
    }

    private static Facts with(boolean keyHolder, boolean officer, boolean captive, boolean prisoner) {
        return new Facts(true, ACTOR, keyHolder, officer, captive, prisoner, true, false, true);
    }

    @Test
    void aStrangerBypassingAPrivateLockIsTampering() {
        assertEquals(Authorization.UNAUTHORISED, LockTamperingService.decide(act(OWNER, true, false, false), stranger()));
    }

    @Test
    void theOwnerTestingTheirOwnLockIsNot() {
        assertEquals(Authorization.OWNER, LockTamperingService.decide(act(ACTOR, true, false, false), stranger()));
    }

    @Test
    void eachLawfulStandingAuthorisesInTheTablesOrder() {
        Act privateLock = act(OWNER, true, false, false);
        assertEquals(Authorization.KEY_HOLDER, LockTamperingService.decide(privateLock, with(true, false, false, false)));
        assertEquals(Authorization.OFFICER_TASK, LockTamperingService.decide(privateLock, with(false, true, false, false)));
        assertEquals(Authorization.ESCAPING_CAPTIVE, LockTamperingService.decide(privateLock, with(false, false, true, false)));
        assertEquals(Authorization.LAWFUL_PRISONER, LockTamperingService.decide(privateLock, with(false, false, false, true)));
        // the owner answer comes first: an owner who is also a prisoner is still opening their own lock
        assertEquals(Authorization.OWNER, LockTamperingService.decide(act(ACTOR, true, false, false),
                with(false, false, false, true)));
    }

    @Test
    void aPropertyGrantAuthorisesAForeignPick() {
        assertEquals(Authorization.ACCESS_GRANT,
                LockTamperingService.decide(act(OWNER, true, false, true), stranger()));
    }

    @Test
    void unknownOwnershipInventsNeitherAnOwnerNorGuilt() {
        // inside a village whose law protects unowned locks, and still nothing is charged
        Facts strictest = new Facts(true, ACTOR, false, false, false, false, true, true, true);
        Authorization answer = LockTamperingService.decide(act(null, false, false, false), strictest);
        assertEquals(Authorization.OWNERSHIP_UNKNOWN, answer);
        assertFalse(answer.criminal());
    }

    @Test
    void aCommunalOwnerIsProtectedWhateverTheUnownedLockSetting() {
        Facts lenient = new Facts(true, ACTOR, false, false, false, false, true, false, false);
        assertEquals(Authorization.UNAUTHORISED, LockTamperingService.decide(act(null, true, true, false), lenient));
    }

    @Test
    void wildernessLocksAreNoVillageOffenceUnlessTheServerSaysSo() {
        Act wild = act(null, true, false, false);
        Facts outside = new Facts(true, ACTOR, false, false, false, false, false, false, true);
        assertEquals(Authorization.NO_LEGAL_OWNER, LockTamperingService.decide(wild, outside));
        Facts strict = new Facts(true, ACTOR, false, false, false, false, false, true, true);
        assertEquals(Authorization.UNAUTHORISED, LockTamperingService.decide(wild, strict));
    }

    @Test
    void anUnownedVillageLockFollowsTheSettlementSetting() {
        Act unowned = act(null, true, false, false);
        assertEquals(Authorization.UNAUTHORISED, LockTamperingService.decide(unowned, stranger()));
        Facts lenient = new Facts(true, ACTOR, false, false, false, false, true, false, false);
        assertEquals(Authorization.NO_LEGAL_OWNER, LockTamperingService.decide(unowned, lenient));
    }

    @Test
    void theLawSwitchSilencesEveryRow() {
        Facts off = new Facts(false, ACTOR, false, false, false, false, true, true, true);
        assertEquals(Authorization.DISABLED, LockTamperingService.decide(act(OWNER, true, false, false), off));
    }

    @Test
    void onlyUnauthorisedIsCriminal() {
        EnumSet<Authorization> criminal = EnumSet.noneOf(Authorization.class);
        for (Authorization answer : Authorization.values()) {
            if (answer.criminal()) {
                criminal.add(answer);
            }
        }
        assertEquals(EnumSet.of(Authorization.UNAUTHORISED), criminal);
    }

    @Test
    void theNativeConstructorIsNeverCommunalOrGranted() {
        Act nativeAct = new Act(UUID.randomUUID(), "native", null, 3L, OVERWORLD, AT, OWNER, true, Stage.ATTEMPT);
        assertFalse(nativeAct.communal());
        assertFalse(nativeAct.accessGranted());
    }

    // --- a foreign lock's title -------------------------------------------------------------------------------

    private static PropertyPolicy policy(PropertyOwnerKind kind, UUID owner, PropertyAccessRule rule) {
        return PropertyPolicy.container(OVERWORLD, AT, TownsteadBuildingRef.unbound(OVERWORLD), kind, owner, rule,
                false, PropertySource.MANUAL, "test", 0L);
    }

    @Test
    void aPersonalOwnerDeniedAccessIsThePersonWronged() {
        PropertyPolicy policy = policy(PropertyOwnerKind.PLAYER, OWNER, PropertyAccessRule.OWNER_ONLY);
        ForeignPickHook.Title title = ForeignPickHook.title(policy,
                PropertyAccess.decide(policy, PropertyActor.player(ACTOR, -1, false), PropertyAccess.Operation.TAKE));
        assertEquals(OWNER, title.owner());
        assertTrue(title.known());
        assertFalse(title.communal());
        assertFalse(title.granted());
    }

    @Test
    void theOwnerPickingTheirOwnClaimIsGranted() {
        PropertyPolicy policy = policy(PropertyOwnerKind.PLAYER, ACTOR, PropertyAccessRule.OWNER_ONLY);
        ForeignPickHook.Title title = ForeignPickHook.title(policy,
                PropertyAccess.decide(policy, PropertyActor.player(ACTOR, -1, false), PropertyAccess.Operation.TAKE));
        assertTrue(title.granted());
    }

    @Test
    void aSealedFacilityIsCommunal() {
        PropertyPolicy policy = policy(PropertyOwnerKind.FACILITY, null, PropertyAccessRule.FORBIDDEN);
        ForeignPickHook.Title title = ForeignPickHook.title(policy,
                PropertyAccess.decide(policy, PropertyActor.player(ACTOR, -1, false), PropertyAccess.Operation.TAKE));
        assertNull(title.owner());
        assertTrue(title.known());
        assertTrue(title.communal());
        assertFalse(title.granted());
        Act act = new Act(UUID.randomUUID(), ForeignPickHook.PROVIDER, null, 0L, OVERWORLD, AT, title.owner(),
                title.known(), Stage.BYPASS, title.communal(), title.granted());
        assertEquals(Authorization.UNAUTHORISED, LockTamperingService.decide(act, stranger()));
    }

    @Test
    void anUnidentifiedActorLeavesTheTitleUnknown() {
        PropertyPolicy policy = policy(PropertyOwnerKind.PLAYER, OWNER, PropertyAccessRule.OWNER_ONLY);
        ForeignPickHook.Title title = ForeignPickHook.title(policy,
                PropertyAccess.decide(policy, PropertyActor.unknown(), PropertyAccess.Operation.TAKE));
        assertFalse(title.known());
    }
}
