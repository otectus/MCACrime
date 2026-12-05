package dev.otectus.mcacrime.guard;

/**
 * Presentation-only guard rank derived from completed guard shifts/tasks.
 * Authority always comes from the live commission and accepted task, never from rank.
 */
public enum GuardRank {
    RECRUIT(0, "recruit"),
    WATCHMAN(3, "watchman"),
    CONSTABLE(8, "constable"),
    SERGEANT(15, "sergeant"),
    CAPTAIN(30, "captain");

    private final int minCompleted;
    private final String id;

    GuardRank(int minCompleted, String id) {
        this.minCompleted = minCompleted;
        this.id = id;
    }

    public int minCompleted() {
        return minCompleted;
    }

    public String id() {
        return id;
    }

    public String translationKey() {
        return "mcacrime.guard.rank." + id;
    }

    public static GuardRank forCompleted(int completedTasks) {
        GuardRank best = RECRUIT;
        for (GuardRank rank : values()) {
            if (completedTasks >= rank.minCompleted) {
                best = rank;
            }
        }
        return best;
    }
}
