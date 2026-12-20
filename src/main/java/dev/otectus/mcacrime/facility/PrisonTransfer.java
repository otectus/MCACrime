package dev.otectus.mcacrime.facility;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

/**
 * A destination lease, never a second occupancy. The original row is the compare-and-swap token.
 *
 * <p>Two clocks: while queued ({@code tether == null}) {@code started..expires} is the queue window, at most
 * {@link #QUEUE} ticks, so a batch of up to sixteen prisoners led one at a time by one escort is not aborted while it
 * waits its turn. When the walk starts the window is renewed to a fresh {@link #LEASE} from that tick.
 */
record PrisonTransfer(UUID operation, UUID escort, UUID custody, long generation, CellOccupancy origin,
                      UUID destination, int slot, long started, long expires, UUID tether) {
    static final int LIMIT = 64;
    /** How long one walk may take once the prisoner is on the lead. */
    static final long LEASE = 2400L;
    /** How long a queued job may wait for its escort: sixteen full walks plus slack. */
    static final long QUEUE = 48000L;

    UUID prisoner() { return origin.prisoner(); }
    String target() { return CellOccupancy.key(destination, slot); }

    /** The walk begins now: the queue window is replaced by a fresh walk lease. */
    PrisonTransfer walking(UUID lead, long now) {
        return new PrisonTransfer(operation, escort, custody, generation, origin, destination, slot, now,
                now + LEASE, lead);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("version", 1);
        tag.putUUID("operation", operation);
        tag.putUUID("escort", escort);
        tag.putUUID("custody", custody);
        tag.putLong("generation", generation);
        tag.put("origin", origin.save());
        tag.putUUID("destination", destination);
        tag.putInt("slot", slot);
        tag.putLong("started", started);
        tag.putLong("expires", expires);
        if (tether != null) tag.putUUID("tether", tether);
        return tag;
    }

    static PrisonTransfer load(CompoundTag tag) {
        if (tag.getInt("version") != 1 || !tag.hasUUID("operation") || !tag.hasUUID("escort")
                || !tag.hasUUID("custody") || !tag.hasUUID("destination") || !tag.contains("slot", 3)
                || !tag.contains("generation", 4) || !tag.contains("started", 4) || !tag.contains("expires", 4)
                || tag.contains("tether") && !tag.hasUUID("tether")) return null;
        var origin = CellOccupancy.load(tag.getCompound("origin"));
        if (origin == null || !origin.occupied() || origin.sentenceId() == null) return null;
        long start = tag.getLong("started");
        long end = tag.getLong("expires");
        boolean walking = tag.hasUUID("tether");
        if (start < 0 || end <= start || end - start > (walking ? LEASE : QUEUE)) return null;
        return new PrisonTransfer(tag.getUUID("operation"), tag.getUUID("escort"), tag.getUUID("custody"),
                tag.getLong("generation"), origin, tag.getUUID("destination"), tag.getInt("slot"), start, end,
                tag.hasUUID("tether") ? tag.getUUID("tether") : null);
    }
}
