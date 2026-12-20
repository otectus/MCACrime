package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.JailRegistry;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * "Where would the next arrest go?" — the arrest destination ladder of {@code ArrestService.resolveDestination},
 * walked without reserving anything, building anything or loading a chunk, and without the mutation gate.
 *
 * <p>Order, under the world's provisioning policy: a free permanent cell (priority, then loaded, then distance, then
 * a stable tie-break, exactly as {@link PermanentJails#reserve} sorts), and under {@code PERMANENT_ONLY} nothing
 * else; then the nearest usable assigned jail-cell facility; then the nearest manual anchor inside
 * {@code jailAssignedMaxDistance} that no registered jail blocks; then a temporary holding cell where the policy
 * allows one; then the configured fallback anchor. A preview is advice: the real arrest re-checks everything.
 */
public final class PrisonRoute {
    private PrisonRoute() {}

    public enum Kind { PERMANENT, ASSIGNMENT, MANUAL_ANCHOR, TEMPORARY_CELL, CONFIG_FALLBACK, REFUSED }

    /**
     * @param loaded false when the destination's chunk is not loaded: shown as unknown and re-checked on arrival
     * @param slot   the permanent cell index, or -1
     */
    public record Step(Kind kind, @Nullable UUID id, String name, @Nullable ResourceLocation dimension,
                       @Nullable BlockPos pos, int slot, boolean loaded) {}

    /** @param steps the chosen destination first, then the alternatives that would follow it */
    public record Route(JailProvisioning policy, List<Step> steps) {
        @Nullable
        public Step chosen() {
            return steps.isEmpty() ? null : steps.get(0);
        }
    }

    /** At most {@code limit} permanent alternatives are listed; the lower rungs add one step each at most. */
    public static Route preview(ServerLevel level, BlockPos from, int limit) {
        var server = level.getServer();
        var store = PermanentJails.store(server);
        var policy = store == null ? JailProvisioning.LEGACY_TEMPORARY : store.policy();
        var dim = level.dimension().location();
        var steps = new ArrayList<Step>();
        if (store != null && policy != JailProvisioning.LEGACY_TEMPORARY) {
            var seen = new java.util.HashSet<UUID>();
            for (var candidate : PermanentJails.candidates(level, store, from, level.getGameTime(), true)) {
                if (steps.size() >= Math.max(1, limit)) break;
                // One line per jail: the first free cell of each, in routing order.
                if (!seen.add(candidate.jail().id())) continue;
                steps.add(new Step(Kind.PERMANENT, candidate.jail().id(), PermanentJails.describe(candidate.jail()),
                        dim, candidate.slot().stand(), candidate.slot().index(), candidate.loaded()));
            }
        }
        if (policy == JailProvisioning.PERMANENT_ONLY) {
            if (steps.isEmpty()) steps.add(refused());
            return new Route(policy, List.copyOf(steps));
        }
        var facility = CrimeFacilityService.selectDestination(level, FacilityRole.JAIL_CELL, from).orElse(null);
        if (facility != null) {
            steps.add(new Step(Kind.ASSIGNMENT, facility.id(), facility.role().label() + " " + facility.shortId(),
                    facility.ref().dimension(), facility.anchor(), -1, level.isLoaded(facility.anchor())));
        }
        double ceiling = PermanentJails.assignedMaxDistance();
        JailRegistry.all(server).stream()
                .filter(anchor -> anchor.dim().equals(dim))
                .filter(anchor -> !PermanentJails.blocksFallback(server, dim, anchor.pos()))
                .filter(anchor -> JailRegistry.withinCeiling(anchor.pos().distSqr(from), ceiling))
                .min(Comparator.comparingDouble(anchor -> anchor.pos().distSqr(from)))
                .ifPresent(anchor -> steps.add(new Step(Kind.MANUAL_ANCHOR, null, "/crime jail",
                        anchor.dim(), anchor.pos(), -1, level.isLoaded(anchor.pos()))));
        if (PermanentJails.temporaryCellsAllowed(server)) {
            steps.add(new Step(Kind.TEMPORARY_CELL, null, "", dim, from.immutable(), -1, level.isLoaded(from)));
        }
        JailService.allowedFallback(server).ifPresent(anchor -> {
            var owner = JailService.resolveLevel(server, anchor.dim());
            steps.add(new Step(Kind.CONFIG_FALLBACK, null, "", anchor.dim(), anchor.pos(), -1,
                    owner != null && owner.isLoaded(anchor.pos())));
        });
        if (steps.isEmpty()) steps.add(refused());
        return new Route(policy, List.copyOf(steps));
    }

    private static Step refused() {
        return new Step(Kind.REFUSED, null, "", null, null, -1, true);
    }

    /** Whether any reservation exists for this assignment right now, for capacity lines. */
    static int reserved(CrimeWorldData data, FacilityAssignment facility, long now) {
        return data.cellReservationsFor(facility.id(), now).size();
    }
}
