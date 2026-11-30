package dev.otectus.mcacrime.compat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The external-close mark and the remembered HUD state the Townstead dialogue bridge restores. */
class TownsteadDialogueStateTest {

    @AfterEach
    void clear() {
        TownsteadDialogueState.clear();
    }

    @Test
    void aMarkIsConsumedOnceAndOnlyForThatScreen() {
        Object dialogue = new Object();
        Object other = new Object();
        TownsteadDialogueState.markExternalClose(dialogue);
        assertFalse(TownsteadDialogueState.consumeExternalClose(other));
        assertTrue(TownsteadDialogueState.consumeExternalClose(dialogue));
        assertFalse(TownsteadDialogueState.consumeExternalClose(dialogue), "cleanup runs exactly once");
    }

    @Test
    void theFirstRecordedHudStateWinsSoAResizeCannotOverwriteIt() {
        Object dialogue = new Object();
        TownsteadDialogueState.rememberHud(dialogue, true);  // the player plays with the HUD hidden
        TownsteadDialogueState.rememberHud(dialogue, false); // a later init, after the dialogue forced it
        assertEquals(Boolean.TRUE, TownsteadDialogueState.takeOriginalHud(dialogue).orElseThrow());
        assertTrue(TownsteadDialogueState.takeOriginalHud(dialogue).isEmpty(), "restored once");
    }

    @Test
    void anUnknownHudStateIsReportedAsUnknown() {
        assertTrue(TownsteadDialogueState.takeOriginalHud(new Object()).isEmpty());
    }
}
