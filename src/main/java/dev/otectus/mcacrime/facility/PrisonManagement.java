package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** A page is a single-use capability for one server-selected registration in one jurisdiction. */
public final class PrisonManagement {
    private PrisonManagement() {}

    private record Session(UUID context, String dimension, int village, int filter, int page,
                           PermanentJail jail, PermanentJailStore.Priority priority, boolean draining,
                           long expiry, UUID deletion, JailRescan.Preview scan, PermanentJailStore.Proposal proposal,
                           int cellPage, boolean global, PrisonDetails.Selection detail) {}
    private static final Map<ServerPlayer, Session> sessions = new WeakHashMap<>();

    static {
        PrisonEvents.subscribe((server, changed) -> {
            long now = server.overworld().getGameTime();
            PermanentJailStore store = PermanentJails.store(server);
            PermanentJail updated = store == null ? null : store.jail(changed);
            // Copy matching viewers first to avoid concurrent modification while refreshing sessions.
            List<Map.Entry<ServerPlayer, Session>> targets = new ArrayList<>();
            for (var viewer : server.getPlayerList().getPlayers()) {
                var open = sessions.get(viewer);
                if (open == null || open.expiry() <= now) continue;
                boolean sameJail = open.jail() != null && changed.equals(open.jail().id());
                boolean sameScope = updated != null && open.dimension().equals(updated.dimension().toString())
                        && (open.global() || open.village() == updated.villageId());
                boolean removedFromScope = updated == null
                        && (sameJail || open.global() || open.jail() == null);
                if (sameJail || sameScope || removedFromScope) {
                    targets.add(Map.entry(viewer, open));
                }
            }
            for (var entry : targets) {
                var viewer = entry.getKey();
                var open = entry.getValue();
                if (sessions.get(viewer) != open) continue;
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

    /** Clears active sessions (used in server stop / test isolation). */
    public static void clearSessions() {
        sessions.clear();
    }

    private static void handle(ServerPlayer player, PrisonRequestC2SPacket request, boolean desk) {
        var level = player.serverLevel();
        var server = level.getServer();
        var store = PermanentJails.store(server);
        var dim = level.dimension().location();
        int village = PrisonAuthority.localVillageId(player);
        boolean admin = player.hasPermissions(3);
        var powers = PrisonAuthority.powers(PrisonAuthority.role(player, dim, village));
        boolean manage = powers.contains(PrisonAuthority.Power.MANAGE);
        long now = server.overworld().getGameTime();
        var old = sessions.remove(player);
        int action = request.action();
        if (old != null && old.deletion() != null && (!admin || action != 13 || !old.context().equals(request.context()))) {
            JailDeletion.cancel(player.createCommandSourceStack());
        }
        if (!powers.contains(PrisonAuthority.Power.VIEW) || store == null || action < 0 || action > 39
                || action != 0 && (old == null || !old.context().equals(request.context())
                || old.expiry() <= now || !dim.toString().equals(old.dimension()) || old.village() != village)) {
            CrimeNetwork.sendPrisonPage(player, new PrisonPageS2CPacket(request.context(), "", "", "", "",
                    null, "", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, desk ? "desk" : "denied", null, null, null));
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
        PrisonPageS2CPacket.Feedback notice = null;
        UUID focusJailId = action >= 6 && action != 25 && old != null && old.jail() != null ? old.jail().id() : null;
        if (action == 1) page--;
        if (action == 2) page++;
        if (action >= 3 && action <= 5) {
            filter = action - 3;
            page = 0;
        }
        if (action == 25) page = 0;
        PrisonDetails.Selection detail = null;
        if ((action >= 26 && action <= 37) || action == 15 && old != null && old.detail() != null) {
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
                    if (!changed) {
                        notice = FacilityActionResult.refuse(ServerMutationGate.allows(server)
                                ? FacilityActionResult.Code.STALE : FacilityActionResult.Code.READ_ONLY).toPacketFeedback();
                    }
                    if (changed) PrisonEvents.onJailChanged(server, jail.id());
                }
                detail = PrisonDetails.page(player, jail, tab, index, now);
            }
            if (detail == null) {
                feedback = "blocked";
                if (notice == null) {
                    notice = FacilityActionResult.refuse(FacilityActionResult.Code.STALE).toPacketFeedback();
                }
            }
        } else if (action == 38) {
            var jail = old.jail();
            if (jail != null && jail.equals(store.jail(jail.id())) && jail.active()
                    && jail.dimension().equals(dim) && manage && PrisonExitSelection.begin(player, jail)) {
                return;
            }
            feedback = "blocked";
            notice = diagnoseBasicGate(server, store, jail, dim, village, admin, manage, true).toPacketFeedback();
        } else if (action == 39) {
            var jail = old.jail();
            if (jail != null && jail.equals(store.jail(jail.id())) && jail.active()
                    && jail.dimension().equals(dim) && manage) {
                var result = PrisonReleaseExit.reset(server, player, false, jail);
                feedback = result.ok() ? "exit_reset" : "blocked";
                if (!result.ok()) {
                    notice = new PrisonPageS2CPacket.Feedback("error", result.reason().messageKey(),
                            result.reason() == PrisonReleaseExit.Reason.TOO_FAR
                                    ? List.of(Integer.toString(PrisonReleaseExit.MAX_OVERRIDE_DISTANCE)) : List.of(),
                            "", List.of());
                }
            } else {
                feedback = "blocked";
                notice = diagnoseBasicGate(server, store, jail, dim, village, admin, manage, true).toPacketFeedback();
            }
        } else if (action >= 6 && action != 15 && action != 25 && !(action == 24 && old.detail() != null)) {
            var jail = old.jail();
            boolean browsing = action == 20 || action == 21 || action == 22 || action == 24;
            boolean ok = false;
            FacilityActionResult actionResult = null;
            if (!browsing) {
                FacilityActionResult gate = diagnoseActionGate(server, store, old, dim, village, admin, manage);
                if (!gate.ok()) {
                    actionResult = gate;
                }
            }
            if (actionResult == null && jail != null && (manage || browsing)) {
                var source = player.createCommandSourceStack();
                switch (action) {
                    case 6, 7, 8, 9 -> {
                        var nextPriority = PermanentJailStore.Priority.values()[action - 6];
                        actionResult = store.setPriorityDetailed(jail, nextPriority);
                        ok = actionResult.ok();
                    }
                    case 16 -> {
                        proposal = store.propose(jail, PermanentJails.availableCells(server, jail, store));
                        ok = proposal != null;
                        if (!ok) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.REPLACEMENT_UNAVAILABLE);
                        }
                    }
                    case 17, 18, 19 -> {
                        ok = old.proposal() != null && jail.equals(old.proposal().incoming())
                                && store.replace(old.proposal(), PermanentJailStore.Replacement.values()[action - 17],
                                PermanentJails.availableCells(server, jail, store));
                        if (!ok) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
                        }
                    }
                    case 20 -> {
                        cellPage = Math.max(0, old.cellPage());
                        ok = !jail.slots().isEmpty();
                        if (!ok) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.NO_SLOTS,
                                    FacilityActionResult.jailLabel(jail));
                        }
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
                                if (!jail.active()) {
                                    ok = false;
                                    actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.NOT_ACTIVE,
                                            FacilityActionResult.jailLabel(jail));
                                } else if (store.incoming(jail.id(), selected.index())
                                        || store.at(jail.id(), selected.index(), now) != null) {
                                    ok = false;
                                    actionResult = FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_OCCUPIED,
                                            selected.stand(), selected.index(), Integer.toString(selected.index()));
                                } else {
                                    ok = store.put(jail.withSlots(jail.slots().stream().map(slot ->
                                            slot == selected ? slot.withDisabled(!slot.disabled()) : slot).toList()));
                                    if (!ok) {
                                        actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
                                    }
                                }
                            }
                        } else {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
                        }
                    }
                    case 10 -> {
                        actionResult = store.setDrainingDetailed(jail, !old.draining());
                        ok = actionResult.ok();
                    }
                    case 11 -> {
                        if (jail.active()) {
                            actionResult = PermanentJails.retireDetailed(server, jail, player.getUUID(),
                                    player.getGameProfile().getName(), "management");
                            ok = actionResult.ok();
                        } else {
                            actionResult = PermanentJails.restoreDetailed(level, jail, player.getUUID(),
                                    player.getGameProfile().getName());
                            ok = actionResult.ok();
                            if (ok) {
                                // Switch from Retired tab to Current tab focused on the freshly restored prison.
                                if (filter == PermanentJailStore.View.RETIRED.ordinal()) {
                                    filter = PermanentJailStore.View.CURRENT.ordinal();
                                }
                                focusJailId = jail.id();
                            }
                        }
                    }
                    case 12 -> {
                        if (!admin) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
                        } else {
                            var previewResult = JailDeletion.previewDetailed(source, jail);
                            details = previewResult.preview();
                            if (details != null) {
                                deletion = details.token();
                                ok = true;
                            } else {
                                actionResult = previewResult.status();
                            }
                        }
                    }
                    case 13 -> {
                        if (!admin) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
                        } else if (old.deletion() == null) {
                            actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
                        } else {
                            actionResult = JailDeletion.confirmDetailed(source, jail.id().toString(),
                                    old.deletion().toString());
                            ok = actionResult.ok();
                        }
                    }
                    case 14 -> {
                        if (old.scan() == null) {
                            var previewOutcome = JailRescan.previewDetailed(level, jail,
                                    findings -> CellSurvey.report(source, findings));
                            scan = previewOutcome.preview();
                            if (scan != null) {
                                ok = true;
                            } else {
                                actionResult = previewOutcome.status();
                            }
                        } else {
                            ok = JailRescan.apply(level, old.scan());
                            if (!ok) {
                                actionResult = FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
                            } else if (old.scan().repaired() > 0) {
                                dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_repair");
                            }
                        }
                    }
                }
                if (ok && (action < 20 || action == 23) && deletion == null && scan == null && proposal == null) {
                    // Action 11 (both retire and restore) and action 13 (delete) already log and broadcast events.
                    if (action != 13 && action != 11) {
                        var after = store.jail(jail.id());
                        if (after != null) {
                            String kind = switch (action) {
                                case 10 -> "drain";
                                case 14 -> "rescan";
                                case 23 -> "cell";
                                default -> "priority";
                            };
                            String change = switch (action) {
                                case 10 -> old.draining() + " → " + store.draining(jail.id());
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
            if (!ok) {
                if (actionResult != null) {
                    feedback = actionResult.code() == FacilityActionResult.Code.CHECKING_OFFLINE ? "checking" : "blocked";
                    notice = actionResult.toPacketFeedback();
                } else {
                    feedback = (action == 11 || action == 12 || action == 13) && JailDeletion.checking(server)
                            ? "checking" : "blocked";
                    if (feedback.equals("checking")) {
                        notice = FacilityActionResult.refuse(FacilityActionResult.Code.CHECKING_OFFLINE).toPacketFeedback();
                    }
                }
            } else if (deletion != null) {
                feedback = "irreversible";
            } else if (scan != null) {
                feedback = "scan/" + scan.added() + "/" + scan.repaired();
            } else {
                feedback = "updated";
                if (actionResult != null && (actionResult.code() == FacilityActionResult.Code.RESTORED
                        || actionResult.code() == FacilityActionResult.Code.RETIRED)) {
                    notice = actionResult.toPacketFeedback();
                }
            }
        }
        if (action >= 20 && action != 23 && feedback.equals("updated")) feedback = "";
        var view = PermanentJailStore.View.values()[filter];
        List<PermanentJail> rows = PrisonDirectory.permanent(store, dim, view,
                j -> global || j.villageId() == village).stream().sorted(java.util.Comparator.comparingInt(
                j -> j.villageId() == village ? 0 : 1)).toList();
        if (focusJailId != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).id().equals(focusJailId)) {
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
        if (cellPage >= 0 && current != null && old != null && old.jail() != null
                && current.id().equals(old.jail().id())
                && !current.slots().isEmpty() && dim.toString().length() <= 256) {
            cellPage = Math.min(cellPage, current.slots().size() - 1);
            var slot = current.slots().get(cellPage);
            var hold = store.at(current.id(), slot.index(), now);
            boolean incoming = store.incoming(current.id(), slot.index());
            PermanentJails.SlotHealth slotHealth = PermanentJails.diagnoseSlotHealth(level, current, slot);
            String occupancy = incoming ? "transfer" : hold == null ? "vacant"
                    : hold.occupied() ? "occupied" : "reserved";
            String availability = cellAvailability(store, current, slot);
            var exitStatus = PrisonReleaseExit.inspect(server, current);
            cell = new PrisonPageS2CPacket.Cell(cellPage, slot.index(), slot.stand(), slot.door(), slot.bed(),
                    slot.hasBounds() ? slot.min() : slot.stand(), slot.hasBounds() ? slot.max() : slot.stand().above(),
                    current.entrance(), exitStatus.effectiveExit(),
                    exitStatus.mode() == PrisonReleaseExit.Mode.MANUAL,
                    exitStatus.usingFallback() ? exitStatus.overrideHealth().code() : "",
                    dim.toString(), slotHealth.guiKey(), occupancy, slot.disabled(),
                    store.admitting(current), availability);
        } else cellPage = -1;
        if (detail != null && (current == null || !detail.jail().equals(current.id()))) detail = null;
        sessions.put(player, new Session(context, dim.toString(), village, filter, page, current,
                priority, draining, now + 1200, deletion, scan, proposal, cellPage, global, detail));
        int free = 0, occupied = 0, reserved = 0, ready = 0, damaged = 0, unloaded = 0, disabled = 0;
        int flags = admin && village >= 0 ? (global ? 1024 : 512) : 0;
        String label = "", name = "", status = "", entrance = "", exitFallback = "";
        net.minecraft.core.BlockPos manualExit = null;
        if (current != null) {
            label = current.villageId() < 0 ? "" : McaHandles.villageName(level, current.villageId()).orElse("#" + current.villageId());
            name = current.name() + " · " + current.id().toString().substring(0, 8);
            var capacity = PermanentJails.capacity(server, current, store);
            status = current.origin().name() + " · " + capacity.condition(store, current) + " · " + priority.name();
            var exitStatus = PrisonReleaseExit.inspect(server, current);
            entrance = current.entrance().toShortString();
            manualExit = exitStatus.manualExit();
            exitFallback = exitStatus.usingFallback() ? exitStatus.overrideHealth().code() : "";
            free = store.admitting(current) ? capacity.available() : 0;
            ready = capacity.available();
            occupied = capacity.occupied();
            reserved = capacity.reserved();
            damaged = capacity.damaged();
            unloaded = capacity.unknown();
            disabled = capacity.disabled();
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
                entrance, manualExit, exitFallback, page, rows.size(), filter, free,
                occupied, reserved, current == null ? 0 : current.slots().size(),
                ready, damaged, unloaded, disabled, flags, feedback, notice, cell,
                detail == null ? null : detail.page()));
    }

    private static String cellAvailability(PermanentJailStore store, PermanentJail jail, PermanentJail.Slot slot) {
        if (jail.state() == PermanentJail.State.RETIRED) return "retired";
        if (jail.state() == PermanentJail.State.BUILDING) return "building";
        if (slot.disabled()) return "disabled";
        if (store.draining(jail.id())) return "draining";
        if (jail.intakeDeferred()) return "deferred";
        if (store.priority(jail.id()) == PermanentJailStore.Priority.INACTIVE) return "inactive";
        if (store.review(jail.id()) != null
                || store.priority(jail.id()) == PermanentJailStore.Priority.PRIMARY && store.primaryConflict(jail)) {
            return "review";
        }
        return store.admitting(jail) ? "admitting" : "paused";
    }

    private static FacilityActionResult diagnoseActionGate(net.minecraft.server.MinecraftServer server,
                                                           PermanentJailStore store, Session old,
                                                           net.minecraft.resources.ResourceLocation dim,
                                                           int village, boolean admin, boolean manage) {
        if (!manage) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
        }
        if (!ServerMutationGate.allows(server)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        var jail = old.jail();
        if (jail == null) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        if (!jail.dimension().equals(dim)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.WRONG_DIMENSION, jail.dimension().toString());
        }
        if (!admin && jail.villageId() != village) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
        }
        if (!jail.equals(store.jail(jail.id()))
                || old.priority() != store.priority(jail.id())
                || old.draining() != store.draining(jail.id())) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        return FacilityActionResult.ok(jail);
    }

    private static FacilityActionResult diagnoseBasicGate(net.minecraft.server.MinecraftServer server,
                                                          PermanentJailStore store,
                                                          @Nullable PermanentJail jail,
                                                          net.minecraft.resources.ResourceLocation dim,
                                                          int village, boolean admin, boolean manage,
                                                          boolean requireActive) {
        if (!manage) return FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
        if (!ServerMutationGate.allows(server)) return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        if (jail == null || !jail.equals(store.jail(jail.id()))) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        if (!jail.dimension().equals(dim)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.WRONG_DIMENSION, jail.dimension().toString());
        }
        if (!admin && jail.villageId() != village) return FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
        if (requireActive && !jail.active()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.NOT_ACTIVE, FacilityActionResult.jailLabel(jail));
        }
        return FacilityActionResult.ok(jail);
    }
}
