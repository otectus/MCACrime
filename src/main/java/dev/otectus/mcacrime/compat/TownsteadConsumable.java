package dev.otectus.mcacrime.compat;

/**
 * Townstead's judgement of one item for one consumer, as custody needs it.
 *
 * <p>Read through Townstead's internal consumable and diet tables (the v1 API has no consumption
 * transaction), so a prisoner is offered what Townstead's own feeding would let them have: datapack
 * drinks a thirst mod adds, diet foods a root lives on (a gem for a stone eater), and never a food their
 * diet refuses or a serving whose {@code requires} condition they fail. Whether a villager actually eats
 * is still Townstead's {@code startConsuming}, which re-checks all of it.
 *
 * @param food      whether it would restore hunger for this consumer
 * @param drink     whether it would restore thirst for this consumer
 * @param permitted whether this consumer may have it at all
 * @param servings  how many servings Townstead's serving transaction gives it; 0 or 1 is one item
 * @param reason    why it is not permitted, when it is not
 */
public record TownsteadConsumable(boolean food, boolean drink, boolean permitted, int servings, String reason) {

    public TownsteadConsumable {
        reason = reason == null ? "" : reason;
        servings = Math.max(0, servings);
    }

    /** Whether this is something custody may hand over: permitted, and one item is one serving. */
    public boolean offerable() {
        return permitted && (food || drink) && servings <= 1;
    }
}
