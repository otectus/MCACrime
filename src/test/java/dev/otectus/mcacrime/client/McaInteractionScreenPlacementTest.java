package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge;
import dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge.Bounds;
import dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge.Slot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McaInteractionScreenPlacementTest {

    @Test
    void bottomAnchorStacksBelowInteractAndAvoidsQuestsButton() {
        Bounds talk = new Bounds(340, 100, 80, 20, true);
        Bounds interact = new Bounds(340, 122, 80, 20, true);
        Bounds questsButton = new Bounds(340, 144, 80, 20, true);

        Slot slot = McaInteractionScreenBridge.computeSlot(
                480, 270, interact, talk, List.of(talk, interact, questsButton),
                McaCrimeConfig.CrimeButtonAnchor.BOTTOM);

        assertEquals(340, slot.x());
        assertEquals(166, slot.y());
        assertEquals(80, slot.width());
    }

    @Test
    void bottomAnchorFallsBackToLeftColumnWhenBottomIsExhausted() {
        Bounds talk = new Bounds(340, 180, 80, 20, true);
        Bounds interact = new Bounds(340, 202, 80, 20, true);
        Bounds bottomWidget = new Bounds(340, 224, 80, 20, true);

        Slot slot = McaInteractionScreenBridge.computeSlot(
                480, 250, interact, talk, List.of(talk, interact, bottomWidget),
                McaCrimeConfig.CrimeButtonAnchor.BOTTOM);

        assertTrue(slot.x() < interact.x(), "falls back one column left instead of clipping off-screen");
        assertEquals(interact.y(), slot.y());
    }

    @Test
    void topRightAnchorAvoidsExistingWidget() {
        Bounds interact = new Bounds(340, 122, 80, 20, true);
        Bounds existingTopRight = new Bounds(394, 6, 80, 20, true);

        Slot slot = McaInteractionScreenBridge.computeSlot(
                480, 270, interact, null, List.of(interact, existingTopRight),
                McaCrimeConfig.CrimeButtonAnchor.TOP_RIGHT);

        assertFalse(slot.y() == 6 && slot.x() == 394);
        assertEquals(28, slot.y());
    }
}
