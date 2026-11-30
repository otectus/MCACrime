package dev.otectus.mcacrime.justice;

import net.minecraft.core.Holder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lawful-execution provenance (0.8.0 review R08): a strike covers exactly its own damage source and victim, while
 * open and for a short while after, and never a later blow by the same actor.
 */
class ExecutionScopeTest {

    private static final UUID HANGMAN = UUID.randomUUID();
    private static final UUID CONDEMNED = UUID.randomUUID();

    private static DamageSource source() {
        // Identity is all the scope compares, so the damage type itself is never consulted.
        return new DamageSource(Holder.<DamageType>direct(null));
    }

    @AfterEach
    void clear() {
        ExecutionScope.clear();
    }

    @Test
    void anOpenStrikeCoversItsOwnSourceAndVictimOnly() {
        DamageSource blade = source();
        DamageSource other = source();
        ExecutionScope.Strike strike = new ExecutionScope.Strike(HANGMAN, CONDEMNED, blade, UUID.randomUUID(), "gallows");
        AtomicReference<ExecutionScope.Strike> seen = new AtomicReference<>();
        assertTrue(ExecutionScope.strike(strike, 100L, () -> {
            seen.set(ExecutionScope.covering(CONDEMNED, 100L, blade));
            assertNull(ExecutionScope.covering(CONDEMNED, 100L, other), "another source is another blow");
            assertNull(ExecutionScope.covering(UUID.randomUUID(), 100L, blade), "another victim is another blow");
            assertSame(strike, ExecutionScope.open(CONDEMNED, HANGMAN));
            return true;
        }));
        assertSame(strike, seen.get());
    }

    @Test
    void aClosedStrikeIsRememberedBrieflyAndNeverLentToTheActor() {
        DamageSource blade = source();
        ExecutionScope.Strike strike = new ExecutionScope.Strike(HANGMAN, CONDEMNED, blade, null, "guillotine");
        ExecutionScope.strike(strike, 1_000L, () -> true);
        assertSame(strike, ExecutionScope.covering(CONDEMNED, 1_000L + ExecutionScope.REMEMBER_TICKS, blade),
                "a deferred judgement of the same damage still sees the execution");
        assertNull(ExecutionScope.covering(CONDEMNED, 1_001L + ExecutionScope.REMEMBER_TICKS, blade));
        assertNull(ExecutionScope.open(CONDEMNED, HANGMAN), "a later blow by the same actor borrows nothing");
    }

    @Test
    void theScopeClosesWhenTheDamageThrows() {
        DamageSource blade = source();
        ExecutionScope.Strike strike = new ExecutionScope.Strike(HANGMAN, CONDEMNED, blade, null, "gallows");
        assertThrows(IllegalStateException.class, () -> ExecutionScope.strike(strike, 5L, () -> {
            throw new IllegalStateException("damage handler failed");
        }));
        assertNull(ExecutionScope.open(CONDEMNED, HANGMAN), "an exception must not leave the scope open");
    }

    @Test
    void nestedStrikesUnwindInOrder() {
        DamageSource outer = source();
        DamageSource inner = source();
        UUID second = UUID.randomUUID();
        ExecutionScope.Strike first = new ExecutionScope.Strike(HANGMAN, CONDEMNED, outer, null, "gallows");
        ExecutionScope.Strike nested = new ExecutionScope.Strike(HANGMAN, second, inner, null, "gallows");
        ExecutionScope.strike(first, 1L, () -> {
            ExecutionScope.strike(nested, 1L, () -> {
                assertSame(nested, ExecutionScope.open(second, HANGMAN));
                assertSame(first, ExecutionScope.open(CONDEMNED, HANGMAN));
                return true;
            });
            assertNull(ExecutionScope.open(second, HANGMAN), "the inner strike closed");
            assertSame(first, ExecutionScope.open(CONDEMNED, HANGMAN), "the outer one is still open");
            return true;
        });
        assertNull(ExecutionScope.open(CONDEMNED, HANGMAN));
    }

    @Test
    void anIncompleteStrikeIsNoScopeAtAll() {
        assertFalse(ExecutionScope.strike(new ExecutionScope.Strike(HANGMAN, CONDEMNED, null, null, "x"), 1L,
                () -> ExecutionScope.open(CONDEMNED, HANGMAN) != null));
    }
}
