package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.network.PrisonPageS2CPacket.Detail;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** The client can page through records, but only the server knows the identity behind an action. */
final class PrisonDetails {
    private PrisonDetails() {}

    record Selection(UUID jail, UUID resident, PrisonRecords.Staff member, PrisonRecords.Rules rules, Detail page) {}
    private record Row(UUID resident, PrisonRecords.Staff member, String title, String note, String state) {}

    static Selection page(ServerPlayer actor, PermanentJail jail, int tab, int index, long now) {
        var level = actor.serverLevel();
        var server = level.getServer();
        var store = PermanentJails.store(server);
        if (jail == null || store == null || !jail.equals(store.jail(jail.id()))
                || !level.dimension().location().equals(jail.dimension())) return null;
        var powers = PrisonAuthority.powers(PrisonAuthority.role(actor, jail.dimension(), jail.villageId()));
        if (!powers.contains(PrisonAuthority.Power.VIEW)) return null;
        var records = PrisonRecords.of(server);
        var rules = records.rules(jail.id());
        var rows = new ArrayList<Row>();
        int flags = 0;
        switch (tab) {
            case 26 -> {
                if (!powers.contains(PrisonAuthority.Power.PRISONERS)) return null;
                var data = CrimeWorldData.get(server);
                for (var slot : jail.slots()) {
                    var hold = store.at(jail.id(), slot.index(), now);
                    if (hold == null) continue;
                    var target = level.getEntity(hold.prisoner());
                    var custody = data.getCustody(hold.prisoner());
                    String label = target == null ? hold.prisoner().toString() : target.getName().getString();
                    String term = custody == null || !Objects.equals(custody.getSentenceId(), hold.sentenceId())
                            ? "?" : String.valueOf((custody.getRemainingJailTicks() + 19L) / 20L);
                    rows.add(new Row(null, null, "#" + slot.index() + " · " + label, term,
                            store.transfer(hold.prisoner()) != null ? "transfer" : hold.occupied() ? "occupied" : "reserved"));
                }
            }
            case 27 -> {
                boolean edit = jail.active() && powers.contains(PrisonAuthority.Power.STAFF);
                for (var staff : records.staff(jail.id())) {
                    rows.add(new Row(staff.resident(), staff, staff.name(), staff.resident().toString(),
                            staff.shift().name().toLowerCase(Locale.ROOT)));
                }
                if (edit) {
                    flags |= 1;
                    for (var resident : PrisonStaffing.candidates(level, jail, 16))
                        rows.add(new Row(resident.getUUID(), null, resident.getName().getString(),
                                resident.getUUID().toString(), "candidate"));
                }
            }
            case 28 -> {
                if (!powers.contains(PrisonAuthority.Power.MANAGE)) return null;
                var history = records.history(jail.id());
                for (int i = history.size() - 1; i >= 0; i--) {
                    var line = history.get(i);
                    rows.add(new Row(null, null, line.tick() + " · " + line.name(), line.detail(), line.action()));
                }
            }
            case 29 -> {
                if (jail.active() && powers.contains(PrisonAuthority.Power.RULES)) flags |= 2;
                rows.add(new Row(null, null, "", "", ""));
            }
            default -> { return null; }
        }
        index = Math.max(0, Math.min(index, rows.size() - 1));
        var row = rows.isEmpty() ? new Row(null, null, "", "", "empty") : rows.get(index);
        if (row.member() != null) flags |= 4;
        var detail = new Detail(tab, index, rows.size(), flags, PrisonRecords.clean(row.title(), 120),
                PrisonRecords.clean(row.note(), 120), row.state(), rules.visits(), rules.bail(), rules.opens(), rules.closes());
        return new Selection(jail.id(), row.resident(), row.member(), rules, detail);
    }

    static boolean change(ServerPlayer actor, PermanentJail jail, Selection prior, int action, long now) {
        var level = actor.serverLevel();
        var server = level.getServer();
        if (prior == null || !ServerMutationGate.allows(server)
                || !prior.equals(page(actor, jail, prior.page().tab(), prior.page().index(), now))) return false;
        var records = PrisonRecords.of(server);
        var id = prior.resident();
        if (prior.page().tab() == 27 && (prior.page().flags() & 1) != 0 && id != null) {
            return switch (action) {
                case 32 -> prior.member() == null && level.getEntity(id) instanceof Villager v
                        && PrisonStaffing.appoint(actor, jail, v) == null;
                case 33 -> prior.member() != null && PrisonStaffing.nextShift(actor, jail, id);
                case 34 -> prior.member() != null && PrisonStaffing.dismiss(actor, level, jail, id, "staff_dismissed");
                default -> false;
            };
        }
        if (prior.page().tab() != 29 || (prior.page().flags() & 2) == 0) return false;
        var old = prior.rules();
        var next = switch (action) {
            case 35 -> new PrisonRecords.Rules(!old.visits(), old.opens(), old.closes(), old.bail());
            case 36 -> new PrisonRecords.Rules(old.visits(), old.opens(), old.closes(), !old.bail());
            case 37 -> new PrisonRecords.Rules(old.visits(), old.opens() == 1000 ? 6000 : 1000, 11000, old.bail());
            default -> null;
        };
        if (next == null || !records.setRules(jail.id(), next)) return false;
        String change = switch (action) {
            case 35 -> "visits=" + old.visits() + " → " + next.visits();
            case 36 -> "bail=" + old.bail() + " → " + next.bail();
            default -> "hours=" + (6 + old.opens() / 1000) % 24 + ":00 → " + (6 + next.opens() / 1000) % 24 + ":00";
        };
        PrisonRecords.log(server, jail.id(), actor, "rules", change);
        if (!next.visits()) {
            var store = PermanentJails.store(server);
            for (var visit : store.visits())
                if (visit.jail().equals(jail.id())) PrisonVisits.release(server, store, visit.inmate());
        }
        return true;
    }
}
