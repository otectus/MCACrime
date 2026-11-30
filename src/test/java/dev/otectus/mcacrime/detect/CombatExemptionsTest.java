package dev.otectus.mcacrime.detect;

import dev.otectus.mcacrime.api.model.CombatActKind;
import dev.otectus.mcacrime.api.model.CombatActView;
import dev.otectus.mcacrime.api.model.CombatExemptionDecision;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scope of a combat exemption: only the configured, scoped act. Participant combat may be exempt; an
 * uninvolved victim, a player victim, another dimension, an expired window, and a kind the decision does
 * not name are not.
 */
class CombatExemptionsTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation NETHER = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");
    private static final UUID ATTACKER = UUID.randomUUID();
    private static final UUID DEFENDER = UUID.randomUUID();
    private static final UUID BYSTANDER = UUID.randomUUID();

    private static CombatExemptionDecision capture(Set<CombatActKind> kinds) {
        return new CombatExemptionDecision(ResourceLocation.fromNamespaceAndPath("townstead", "capture"), "totem@1,2,3", OVERWORLD,
                kinds, Set.of(ATTACKER, DEFENDER), 1_000L, "capture in progress");
    }

    private static CombatActView act(UUID victim, ResourceLocation dimension, long time, CombatActKind kind,
                                     boolean playerVictim) {
        return new CombatActView(ATTACKER, victim, dimension, 0, 64, 0, time, kind, playerVictim);
    }

    @Test
    void participantCombatInsideTheScopeIsCovered() {
        var decision = capture(Set.of(CombatActKind.DAMAGE, CombatActKind.LETHAL));
        assertTrue(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 500L, CombatActKind.DAMAGE, false), decision));
        assertTrue(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 1_000L, CombatActKind.LETHAL, false), decision),
                "a delayed killing blow inside the window is the same fight");
    }

    @Test
    void anUninvolvedVictimIsNeverCovered() {
        assertFalse(CombatExemptions.covers(act(BYSTANDER, OVERWORLD, 500L, CombatActKind.DAMAGE, false),
                capture(Set.of(CombatActKind.DAMAGE))));
    }

    @Test
    void aPlayerVictimStaysGovernedByCrime() {
        assertFalse(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 500L, CombatActKind.DAMAGE, true),
                capture(Set.of(CombatActKind.DAMAGE))), "unrelated PvP is never exempted by a provider");
    }

    @Test
    void anotherDimensionOrAnExpiredWindowIsNotCovered() {
        var decision = capture(Set.of(CombatActKind.DAMAGE));
        assertFalse(CombatExemptions.covers(act(DEFENDER, NETHER, 500L, CombatActKind.DAMAGE, false), decision));
        assertFalse(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 1_001L, CombatActKind.DAMAGE, false), decision));
    }

    @Test
    void aNonDamagingActIsCoveredOnlyWhenNamed() {
        assertFalse(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 500L, CombatActKind.NON_DAMAGE, false),
                capture(Set.of(CombatActKind.DAMAGE, CombatActKind.LETHAL))),
                "sand is not damage, and is not exempt unless the decision says so");
        assertTrue(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 500L, CombatActKind.NON_DAMAGE, false),
                capture(Set.of(CombatActKind.NON_DAMAGE))));
    }

    @Test
    void noDecisionCoversNothing() {
        assertFalse(CombatExemptions.covers(act(DEFENDER, OVERWORLD, 500L, CombatActKind.DAMAGE, false), null));
    }
}
