package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Read-only, server-side projections. A site groups records for display only, never for writes or permission grants. */
public final class PrisonDirectory {
    private PrisonDirectory() {}

    public sealed interface Entry permits Registered, Assigned, Manual, Temporary {}
    public record Registered(PermanentJail jail) implements Entry {}
    public record Assigned(FacilityAssignment assignment) implements Entry {}
    public record Manual(JailAnchor anchor) implements Entry {}
    /** Omit prisoner identity and restoration data from the directory. */
    public record Temporary(@Nullable UUID sentence, ResourceLocation dimension, BlockPos anchor) implements Entry {}
    public record Site(List<Entry> entries) {
        public Site { entries = List.copyOf(entries); }
    }
    public record Page(List<Site> sites, int retired) {
        public Page { sites = List.copyOf(sites); }
    }
    private record Location(ResourceLocation dimension, BlockPos pos) {}

    /** Fast path for destinations, management and public views. Does not enumerate unrelated detentions. */
    public static List<PermanentJail> permanent(PermanentJailStore store, @Nullable ResourceLocation dimension,
                                                PermanentJailStore.View view, Predicate<PermanentJail> scope) {
        var input = dimension == null ? store.jails() : store.jailsIn(dimension);
        return input.stream().filter(scope).filter(j -> view == PermanentJailStore.View.ALL
                || (view == PermanentJailStore.View.RETIRED) == (j.state() == PermanentJail.State.RETIRED)).toList();
    }

    public static Page current(CrimeWorldData data, Predicate<PermanentJail> scope,
                               BiPredicate<ResourceLocation, BlockPos> local) {
        return group(data.store(PermanentJailStore.class), scope, local, data.facilities(null),
                data.jailAnchors(), data.holdingCells());
    }

    static Page group(PermanentJailStore store, Predicate<PermanentJail> scope,
                      BiPredicate<ResourceLocation, BlockPos> local, List<FacilityAssignment> assignments,
                      List<JailAnchor> anchors, List<HoldingCell> temporary) {
        var sites = new LinkedHashMap<Object, List<Entry>>();
        int retired = 0;
        var all = store.jails();
        for (var jail : all) {
            if (!scope.test(jail)) continue;
            if (jail.state() == PermanentJail.State.RETIRED) retired++;
            else sites.computeIfAbsent(jail.id(), k -> new ArrayList<>()).add(new Registered(jail));
        }
        // Only a unique, exact volume match links an alias. Never infer ownership from the nearest entrance.
        java.util.function.BiConsumer<Location, Entry> add = (location, entry) -> {
            if (!local.test(location.dimension(), location.pos())) return;
            Object key = location;
            if (!(entry instanceof Assigned a) || a.assignment().holdsPrisoners()) {
                PermanentJail match = null;
                for (var jail : all) {
                    if (!jail.contains(location.dimension(), location.pos())) continue;
                    if (match != null) {
                        match = null;
                        break;
                    }
                    match = jail;
                }
                if (match != null) {
                    if (sites.containsKey(match.id())) key = match.id();
                    else if (!(entry instanceof Temporary)) return;
                }
            } else key = entry;
            sites.computeIfAbsent(key, k -> new ArrayList<>()).add(entry);
        };
        for (var row : assignments) add.accept(new Location(row.ref().dimension(), row.anchor()), new Assigned(row));
        for (var row : anchors) add.accept(new Location(row.dim(), row.pos()), new Manual(row));
        for (var row : temporary) add.accept(new Location(row.dim(), row.anchor()),
                new Temporary(row.sentenceId(), row.dim(), row.anchor()));
        return new Page(sites.values().stream().map(Site::new).toList(), retired);
    }
}
