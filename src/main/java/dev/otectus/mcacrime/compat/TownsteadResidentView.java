package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The last state Townstead saw for a resident, loaded or not (v1 {@code VillagersApi.record}).
 *
 * <p><b>Context, never perception.</b> A record says where somebody lived and how they were the last
 * time Townstead ticked them; it does not say they saw anything, are anywhere now, or can report.
 * Nothing here may stand in for a live witness, and nothing in MCA: Crime uses it that way. Its readings
 * do not advance while the villager is unloaded.
 */
public record TownsteadResidentView(
        UUID uuid,
        String name,
        Optional<CrimeCommunityKey> village,
        String professionId,
        int professionTier,
        Map<String, TownsteadNeedReading> levels,
        boolean collapsed,
        boolean loaded,
        long lastSeenGameTime,
        long lastSeenWorldDay,
        boolean alive) {

    public TownsteadResidentView {
        name = name == null ? "" : name;
        village = village == null ? Optional.empty() : village;
        professionId = professionId == null ? "" : professionId;
        levels = levels == null ? Map.of() : Map.copyOf(levels);
    }

    public String describe() {
        return "resident record: " + (name.isEmpty() ? uuid.toString() : name)
                + village.map(v -> " of " + v.asString()).orElse("")
                + (loaded ? ", loaded" : ", unloaded") + (alive ? "" : ", dead")
                + (collapsed ? ", collapsed when last seen" : "")
                + ", last seen day " + lastSeenWorldDay;
    }
}
