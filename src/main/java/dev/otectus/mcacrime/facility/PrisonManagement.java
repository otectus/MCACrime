package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** A page is a single-use capability for one server-selected registration in one jurisdiction. */
public final class PrisonManagement {
    private PrisonManagement() {}

    private record Session(UUID context, String dimension, int village, int filter, int page,
                           PermanentJail jail, PermanentJailStore.Priority priority, boolean draining,
                           long expiry, UUID deletion, JailRescan.Preview scan, PermanentJailStore.Proposal proposal, int cellPage, boolean global, PrisonDetails.Selection detail) {}
    private static final Map<ServerPlayer, Session> sessions = new WeakHashMap<>();

    static {
        PrisonEvents.subscribe((server, changed) -> {
            long now = server.overworld().getGameTime();
            for (var viewer : server.getPlayerList().getPlayers()) {
                var open = sessions.get(viewer);
                if (open == null || open.jail() == null || open.expiry() <= now || !changed.equals(open.jail().id()))
                    continue;
                // Re-evaluate authority and invalidate any earlier confirmation, including deletion previews.
                handle(viewer, new PrisonRequestC2SPacket(open.context(), 15), false);
            }
        });
    }

    private static String limit(String value) {
        return value.length() > 150 ? value.substring(0, 150) : value;
    }

    public static void handle(ServerPlayer player, PrisonRequestC2SPacket request) {
        handle(player, request, false);
    }

    public static void openDesk(ServerPlayer player) {
        handle(player, new PrisonRequestC2SPacket(new UUID(0, 0), 0), true);
    }

    private static void handle(ServerPlayer player, PrisonRequestC2SPacket request, boolean desk) {
        var level = player.serverLevel();
        var server = level.getServer();
        var store = PermanentJails.store(server);
        var dim = level.dimension().location();
        int village = McaHandles.villageAt(level, player.blockPosition()).orElse(-1);
        boolean admin = player.hasPermissions(3);
        var powers = PrisonAuthority.powers(PrisonAuthority.role(player, dim, village));
        boolean manage = powers.contains(PrisonAuthority.Power.MANAGE);
        long now = server.overworld().getGameTime();
        var old = sessions.remove(player);
        int action = request.action();
        if (old != null && old.deletion() != null && (!admin || action != 13 || !old.context().equals(request.context()))) {
            JailDeletion.cancel(player.createCommandSourceStack());
        }
        if (!powers.contains(PrisonAuthority.Power.VIEW) || store == null || action < 0 || action > 37
                || action != 0 && (old == null || !old.context().equals(request.context())
                || old.expiry() <= now || !dim.toString().equals(old.dimension()) || old.village() != village)) {
            CrimeNetwork.sendPrisonPage(player, new PrisonPageS2CPacket(request.context(), "", "", "", "",
                    0, 0, 0, 0, 0, 0, 0, -1, desk ? "desk" : "denied", null, null));
            return;
        }
        boolean previousScope = admin && (action == 0 ? village < 0 : old.global());
        boolean global = action == 25 && admin && village >= 0 ? !previousScope : previousScope;
        int cellPage = -1;
        int filter = action == 0 ? 0 : old.filter();
        int page = action == 0 ? 0 : old.page();
        UUID deletion = null;
        JailDeletion.Preview details = null;
        JailRescan.Preview scan = null;
        PermanentJailStore.Proposal proposal = null;
        String feedback = desk ? "desk" : "";
        if (action == 1) page--;
        if (action == 2) page++;
        if (action >= 3 && action <= 5) {
            filter = action - 3;
            page = 0;
        }
        if (action == 25) page = 0;
        PrisonDetails.Selection detail = null;
        if (action >= 26 || action == 15 && old.detail() != null) {
            var jail = old.jail();
            var prior = old.detail();
            if (jail != null && jail.equals(store.jail(jail.id())) && (admin || jail.villageId() == village)
                    && (action >= 26 && action <= 29 || prior != null)) {
                int tab = action >= 26 && action <= 29 ? action : prior.page().tab();
                int index = prior == null || prior.page().tab() != tab ? 0 : prior.page().index();
                if (action == 30) index--;
                if (action == 31) index++;
                if (action >= 32) {
                    boolean changed = PrisonDetails.change(player, jail, prior, action, now);
                    feedback = changed ? "updated" : "blocked";
                    if (changed) PrisonEvents.onJailChanged(server, jail.id());
                }
                detail = PrisonDetails.page(player, jail, tab, index, now);
            }
            if (detail == null) feedback = "blocked";
        } else if (action >= 6 && action != 15 && action != 25 && !(action == 24 && old.detail() != null)) {
            var jail = old.jail();
            boolean fresh = jail != null && jail.equals(store.jail(jail.id()))
                    && old.priority() == store.priority(jail.id()) && old.draining() == store.draining(jail.id())
                    && (admin || jail.villageId() == village) && jail.dimension().equals(dim)
                    && ServerMutationGate.allows(server);
            boolean ok = false;
            boolean browsing = action == 20 || action == 21 || action == 22 || action == 24;
            if (fresh && (manage || browsing)) {
                var source = player.createCommandSourceStack();
                switch (action) {
                    case 6, 7, 8, 9 -> ok = store.setPriority(jail, PermanentJailStore.Priority.values()[action - 6]);
                    case 16 -> {
                        proposal = store.propose(jail, PermanentJails.availableCells(server, jail, store));
                        ok = proposal != null;
                    }
                    case 17, 18, 19 -> ok = old.proposal() != null && jail.equals(old.proposal().incoming())
                            && store.replace(old.proposal(), PermanentJailStore.Replacement.values()[action - 17],
                            PermanentJails.availableCells(server, jail, store));
                    case 20 -> {
                        cellPage = Math.max(0, old.cellPage());
                        ok = !jail.slots().isEmpty();
                    }
                    case 21, 22, 23, 24 -> {
                        if (old.cellPage() >= 0 && old.cellPage() < jail.slots().size()) {
                            cellPage = old.cellPage();
                            if (action == 21) cellPage--;
                            if (action == 22) cellPage++;
                            if (action == 24) cellPage = -1;
                            ok = true;
                            if (action == 23) {
                                var selected = jail.slots().get(cellPage);
                                ok = jail.active() && !store.incoming(jail.id(), selected.index())
                                        && store.at(jail.id(), selected.index(), now) == null
                                        && store.put(jail.withSlots(jail.slots().stream().map(slot ->
                                        slot == selected ? slot.withDisabled(!slot.disabled()) : slot).toList()));
                            }
                        }
                    }
                    case 10 -> ok = store.setDraining(jail, !old.draining());
                    case 11 -> {
                        if (jail.active()) {
                            var why = new PermanentJailStore.Retirement(now, player.getUUID(),
                                    player.getGameProfile().getName(), "management");
                            ok = !PermanentJails.hasCustodyAt(server, jail) && store.retire(jail, why);
                            if (ok) PermanentJails.retired(server, jail, why);
                        } else ok = PermanentJails.restore(level, jail).isEmpty();
                    }
                    case 12 -> {
                        if (admin) details = JailDeletion.preview(source, jail).orElse(null);
                        if (details != null) deletion = details.token();
                        ok = deletion != null;
                    }
                    case 13 -> ok = admin && old.deletion() != null && JailDeletion.confirm(source,
                            jail.id().toString(), old.deletion().toString());
                    case 14 -> {
                        if (old.scan() == null) {
                            scan = JailRescan.preview(level, jail, findings -> CellSurvey.report(source, findings)).orElse(null);
                            ok = scan != null;
                        } else {
                            ok = JailRescan.apply(level, old.scan());
                            if (ok && old.scan().repaired() > 0)
                                dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_repair");
                        }
                    }
                }
                if (ok && (action < 20 || action == 23) && deletion == null && scan == null && proposal == null) {
                    if (action != 13 && !(action == 11 && jail.active())) {
                        var after = store.jail(jail.id());
                        if (after != null) {
                            String kind = switch (action) {
                                case 10 -> "drain";
                                case 11 -> jail.active() ? "retired" : "restored";
                                case 14 -> "rescan";
                                case 23 -> "cell";
                                default -> "priority";
                            };
                            String change = switch (action) {
                                case 10 -> old.draining() + " → " + store.draining(jail.id());
                                case 11 -> jail.state() + " → " + after.state();
                                case 14 -> jail.slots().size() + " → " + after.slots().size();
                                case 23 -> "#" + jail.slots().get(cellPage).index() + " disabled "
                                        + jail.slots().get(cellPage).disabled() + " → " + after.slots().get(cellPage).disabled();
                                default -> old.priority() + " → " + store.priority(jail.id());
                            };
                            PrisonRecords.log(server, jail.id(), player, kind, change);
                            PrisonEvents.onJailChanged(server, jail.id());
                        }
                    }
                    McaCrime.LOGGER.info("Prison management actor={} village={} jail={} action={} tick={}",
                            player.getUUID(), jail.villageId(), jail.id(), action, now);
                }
            }
            feedback = !ok ? ((action == 11 || action == 12 || action == 13) && JailDeletion.checking(server)
                    ? "checking" : "blocked") : deletion != null ? "irreversible" : scan != null
                    ? "scan/" + scan.added() + "/" + scan.repaired() : "updated";
        }
        if (action >= 20 && action != 23 && feedback.equals("updated")) feedback = "";
        var view = PermanentJailStore.View.values()[filter];
        List<PermanentJail> rows = PrisonDirectory.permanent(store, dim, view,
                j -> global || j.villageId() == village).stream().sorted(java.util.Comparator.comparingInt(
                j -> j.villageId() == village ? 0 : 1)).toList();
        if (action >= 6 && action != 25 && old.jail() != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).id().equals(old.jail().id())) {
                    page = i;
                    break;
                }
            }
        }
        page = Math.max(0, Math.min(page, rows.size() - 1));
        var current = rows.isEmpty() ? null : rows.get(page);
        var priority = current == null ? null : store.priority(current.id());
        boolean draining = current != null && store.draining(current.id());
        var context = UUID.randomUUID();
        PrisonPageS2CPacket.Cell cell = null;
        if (cellPage >= 0 && current != null && current.equals(store.jail(old.jail().id()))
                && !current.slots().isEmpty() && dim.toString().length() <= 256) {
            cellPage = Math.min(cellPage, current.slots().size() - 1);
            var slot = current.slots().get(cellPage);
            var hold = store.at(current.id(), slot.index(), now);
            boolean loaded = level.isLoaded(slot.stand()) && (slot.door() == null || level.isLoaded(slot.door()))
                    && (slot.bed() == null || level.isLoaded(slot.bed()));
            String health = !loaded ? "unknown" : !PermanentJails.isSlotDoorHealthy(level, slot) ? "door_fault"
                    : !PermanentJails.bedReady(level, slot) ? "bed_fault"
                    : !PermanentJails.isSlotStandHealthy(level, slot) ? "blocked_stand" : !slot.valid() ? "invalid" : "safe";
            cell = new PrisonPageS2CPacket.Cell(cellPage, slot.index(), slot.stand(), slot.door(), slot.bed(),
                    slot.hasBounds() ? slot.min() : slot.stand(), slot.hasBounds() ? slot.max() : slot.stand().above(),
                    current.entrance(), dim.toString(), health, store.incoming(current.id(), slot.index()) ? "reserved" : hold == null ? "vacant" : hold.occupied()
                    ? "occupied" : "reserved", slot.disabled(), store.admitting(current));
        } else cellPage = -1;
        if (detail != null && (current == null || !detail.jail().equals(current.id()))) detail = null;
        sessions.put(player, new Session(context, dim.toString(), village, filter, page, current,
                priority, draining, now + 1200, deletion, scan, proposal, cellPage, global, detail));
        int free = 0, occupied = 0, reserved = 0, flags = admin && village >= 0 ? (global ? 1024 : 512) : 0;
        String label = "", name = "", status = "", entrance = "";
        if (current != null) {
            label = current.villageId() < 0 ? "" : McaHandles.villageName(level, current.villageId()).orElse("#" + current.villageId());
            name = current.name() + " · " + current.id().toString().substring(0, 8);
            var capacity = PermanentJails.capacity(server, current, store);
            status = current.origin().name() + " · " + capacity.condition(store, current) + " · " + priority.name();
            entrance = current.entrance().toShortString();
            free = store.admitting(current) ? capacity.available() : 0;
            occupied = capacity.occupied();
            reserved = capacity.reserved();
            if (manage && current.active()) flags |= 1;
            if (powers.contains(PrisonAuthority.Power.PRISONERS)) flags |= 8192;
            if (manage) flags |= 16384;
            flags |= JailerDuty.coverage(level, current);
            if (manage && current.state() == PermanentJail.State.RETIRED) flags |= 2;
            if (admin) flags |= 4;
            if (draining) flags |= 8;
            if (details != null) {
                flags |= 16;
                feedback = "irreversible/" + current.id() + "/" + details.links() + "/" + details.free()
                        + "/" + details.policy().name();
            }
            if (scan != null) flags |= 32;
            if (proposal != null) {
                flags |= 64;
                var previous = proposal.incumbent();
                long holds = proposal.dependencies().stream().filter(h -> previous.id().equals(h.jailId())).count();
                feedback = "replace/" + previous.name().replace('/', ' ')
                        .substring(0, Math.min(40, previous.name().length())) + " " + previous.id().toString().substring(0, 8)
                        + "/" + holds + "/" + proposal.available();
            } else if (current.active() && priority == PermanentJailStore.Priority.INACTIVE
                    && store.propose(current, 1) != null) flags |= 128;
        }
        CrimeNetwork.sendPrisonPage(player, new PrisonPageS2CPacket(context, limit(label), limit(name), status,
                entrance, page, rows.size(), filter, free,
                occupied, reserved, current == null ? 0 : current.slots().size(), flags, feedback, cell, detail == null ? null : detail.page()));
    }
}
