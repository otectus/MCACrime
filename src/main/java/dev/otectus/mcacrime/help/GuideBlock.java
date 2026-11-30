package dev.otectus.mcacrime.help;

import java.util.List;

/**
 * One piece of a field guide chapter (0.8.0 review B1). Common code, read by the guide screen, by
 * {@code /crime guide ... text} and by the content tests; every word is a translation key, so a resource pack
 * can translate or rewrite the guide without touching code.
 */
public sealed interface GuideBlock {

    /** A section heading. */
    record Heading(String key) implements GuideBlock {
    }

    /** A paragraph. {@code keybinds} are key-mapping names substituted, in order, as live key names. */
    record Text(String key, List<String> keybinds) implements GuideBlock {
        public Text {
            keybinds = keybinds == null ? List.of() : List.copyOf(keybinds);
        }
    }

    /**
     * One tutorial step. Every step names, under {@code <key>.}: {@code do} (the items, the hand and the key),
     * {@code needs} (prerequisites), {@code see} (what success looks like), {@code refused} (the likely
     * refusal) and {@code fix} (how to recover).
     */
    record Step(int number, String key, List<String> keybinds) implements GuideBlock {
        public static final List<String> PARTS = List.of("do", "needs", "see", "refused", "fix");

        public Step {
            keybinds = keybinds == null ? List.of() : List.copyOf(keybinds);
        }
    }

    /** A row of items, drawn as icons with their names. Ids are registry ids; an unknown id is skipped. */
    record Items(List<String> itemIds) implements GuideBlock {
        public Items {
            itemIds = List.copyOf(itemIds);
        }
    }

    /**
     * A crafting illustration drawn from the recipe the server actually loaded under {@code recipeId}: a
     * datapack that changes the recipe changes the picture, and one that removes it shows "not available".
     */
    record Recipe(String recipeId) implements GuideBlock {
    }

    /** A left-to-right sequence of items with a caption under each: the shape of a procedure. */
    record Diagram(List<Cell> cells) implements GuideBlock {
        public Diagram {
            cells = List.copyOf(cells);
        }

        /** One cell: an item id and the caption key under it. */
        public record Cell(String itemId, String captionKey) {
        }
    }

    /** Where the server's live values for this chapter are shown ("server rules unavailable" without them). */
    record Live() implements GuideBlock {
    }

    /**
     * A command with what it does. {@code permission} above 0 hides it from anybody without that level, on
     * the screen and in chat alike.
     */
    record Command(String command, String key, int permission) implements GuideBlock {
    }
}
