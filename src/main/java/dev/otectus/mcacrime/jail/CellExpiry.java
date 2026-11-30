package dev.otectus.mcacrime.jail;

/**
 * What the lifetime sweep may do with one holding cell (0.8.0 review R07). Pure.
 *
 * <p>The lifetime cap exists to stop a cage outliving a prisoner who never returns. It was applied regardless
 * of a live sentence: a cell could be taken down around somebody online and serving, after which the sentence
 * kept running with nowhere to be served. Facility expiry and custody are separate questions, so the sweep
 * now asks who is in the cell before it asks how old it is.
 */
public final class CellExpiry {

    /** Who the cell is serving right now. */
    public enum Occupancy {
        /** Nobody: no sentence, no custody, or an escape already ended its use. */
        NONE,
        /** A prisoner online (or a loaded villager) serving this cell's sentence, or on the lawful way to it. */
        ACTIVE,
        /** A sentence or custody that may still be live, held by somebody offline or unloaded. */
        AWAY
    }

    /** The sweep's answer. */
    public enum Decision {
        /** Not expired: nothing to do on lifetime grounds. */
        KEEP,
        /** Expired, but serving a live sentence now: never taken down by age. */
        RETAIN_ACTIVE,
        /** Expired, holding an away prisoner's sentence within the retention window. */
        RETAIN_AWAY,
        /**
         * Expired past the retention window with an away prisoner: their custody is resolved administratively
         * (a released villager; a player rehomed or released at their next login with cases still open, never
         * charged with an escape), then the cell comes down.
         */
        RECLAIM_AWAY,
        /** Expired and serving nobody: take it down (moving anyone inside first). */
        DISMANTLE
    }

    private CellExpiry() {
    }

    /**
     * @param age        ticks since the cell was built
     * @param lifetime   {@code holdingCellLifetimeTicks}; 0 or less never expires
     * @param retention  {@code holdingCellOfflineRetentionTicks} past the lifetime for an away prisoner
     */
    public static Decision decide(Occupancy occupancy, long age, long lifetime, long retention) {
        if (lifetime <= 0L || age < lifetime) {
            return Decision.KEEP;
        }
        return switch (occupancy == null ? Occupancy.NONE : occupancy) {
            case ACTIVE -> Decision.RETAIN_ACTIVE;
            case AWAY -> age - lifetime < Math.max(0L, retention) ? Decision.RETAIN_AWAY : Decision.RECLAIM_AWAY;
            case NONE -> Decision.DISMANTLE;
        };
    }
}
