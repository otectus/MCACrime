package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * What people decided about a jail: who works there, which local rules apply and what was changed. Kept apart from
 * {@link PermanentJailStore}, which owns the cells, so that losing a row here never touches anyone's custody.
 */
public final class PrisonRecords {
    static final int HISTORY = 32;
    static final int STAFF = 8;
    private static final int MAX_JAILS = PermanentJailStore.MAX_JAILS;
    private static final String TAG = "prisonRecords";
    private static final String TAG_BAIL = "prisonBail";

    private final BooleanSupplier writable;
    private final Runnable dirty;

    public PrisonRecords(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    /** When an appointed resident works. Anyone assigned by MCA at a Warden's Desk keeps MCA's own hours. */
    public enum Shift {
        ANY, DAY, NIGHT;

        public boolean covers(long dayTime) {
            long hour = Math.floorMod(dayTime, 24000L);
            return this == ANY || (hour < 12000) == (this == DAY);
        }

        Shift next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    /** @param by who appointed them */
    public record Staff(UUID resident, String name, Shift shift, UUID by, long since, @Nullable BlockPos assignedDesk) {
        public Staff {
            name = clean(name, 64);
            if (assignedDesk != null) assignedDesk = assignedDesk.immutable();
        }

        Staff on(Shift next) {
            return new Staff(resident, name, next, by, since, assignedDesk);
        }
    }

    /** @param actor null when the server did it on its own */
    public record Entry(long tick, @Nullable UUID actor, String name, String action, String detail) {
        public Entry {
            name = clean(name, 64);
            action = clean(action, 32);
            detail = clean(detail, 120);
        }
    }

    /** Local choices. A server setting that is off stays off whatever is chosen here. */
    public record Rules(boolean visits, int opens, int closes, boolean bail) {
        public static final Rules DEFAULT = new Rules(true, 1000, 11000, true);

        public Rules {
            opens = Math.floorMod(opens, 24000);
            closes = Math.floorMod(closes, 24000);
        }

        public boolean visiting(long dayTime) {
            long hour = Math.floorMod(dayTime, 24000L);
            return visits && (opens <= closes ? hour >= opens && hour < closes : hour >= opens || hour < closes);
        }
    }

    static String clean(@Nullable String text, int limit) {
        if (text == null) return "";
        var plain = new StringBuilder();
        text.codePoints().filter(c -> !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT && c != 167)
                .limit(limit).forEach(plain::appendCodePoint);
        return plain.toString().strip();
    }

    private static final class Row {
        private final List<Entry> history = new ArrayList<>();
        private final Map<UUID, Staff> staff = new LinkedHashMap<>();
        private Rules rules = Rules.DEFAULT;

        private boolean empty() {
            return history.isEmpty() && staff.isEmpty() && rules.equals(Rules.DEFAULT);
        }
    }

    private final Map<UUID, Row> rows = new LinkedHashMap<>();
    private final Map<UUID, UUID> workplaces = new java.util.HashMap<>();
    private final Map<UUID, PrisonBail> bails = new LinkedHashMap<>();
    /** Prisoner to the bail they are out on. Guards ask for this on every decision. */
    private final Map<UUID, PrisonBail> released = new java.util.HashMap<>();

    private boolean write() {
        if (!writable.getAsBoolean()) return false;
        dirty.run();
        return true;
    }

    @Nullable
    private Row row(UUID jail) {
        var row = rows.get(jail);
        if (row == null && rows.size() < MAX_JAILS) rows.put(jail, row = new Row());
        return row;
    }

    // --- history ---------------------------------------------------------------------------------------------------

    public boolean log(UUID jail, Entry entry) {
        if (!write()) return false;
        var row = row(jail);
        if (row == null) return false;
        row.history.add(entry);
        while (row.history.size() > HISTORY) row.history.remove(0);
        return true;
    }

    /** One line of a jail's history. {@code actor} is null for anything the server did without being asked. */
    public static void log(MinecraftServer server, UUID jail, @Nullable ServerPlayer actor, String action, String detail) {
        of(server).log(jail, new Entry(server.overworld().getGameTime(), actor == null ? null : actor.getUUID(),
                actor == null ? "" : actor.getGameProfile().getName(), action, detail));
    }

    public static PrisonRecords of(MinecraftServer server) {
        return dev.otectus.mcacrime.state.world.CrimeWorldData.get(server).store(PrisonRecords.class);
    }

    /** Oldest first. */
    public List<Entry> history(UUID jail) {
        var row = rows.get(jail);
        return row == null ? List.of() : List.copyOf(row.history);
    }

    /** The last change of this kind, such as the retirement of a jail that is still retired. */
    @Nullable
    public Entry last(UUID jail, String action) {
        var history = history(jail);
        for (int i = history.size() - 1; i >= 0; i--) if (history.get(i).action().equals(action)) return history.get(i);
        return null;
    }

    // --- staff -----------------------------------------------------------------------------------------------------

    public List<Staff> staff(UUID jail) {
        var row = rows.get(jail);
        return row == null ? List.of() : List.copyOf(row.staff.values());
    }

    /** Where this resident was appointed, or null. Nobody serves at two jails. */
    @Nullable
    public UUID workplace(UUID resident) {
        return workplaces.get(resident);
    }

    @Nullable
    public Staff member(UUID jail, UUID resident) {
        var row = rows.get(jail);
        return row == null ? null : row.staff.get(resident);
    }

    boolean appoint(UUID jail, Staff staff) {
        var current = workplace(staff.resident());
        if (current != null && !current.equals(jail) || !writable.getAsBoolean()) return false;
        var row = row(jail);
        if (row == null || !row.staff.containsKey(staff.resident()) && row.staff.size() >= STAFF) return false;
        row.staff.put(staff.resident(), staff);
        workplaces.put(staff.resident(), jail);
        return write();
    }

    boolean dismiss(UUID jail, UUID resident) {
        var row = rows.get(jail);
        if (row == null || !row.staff.containsKey(resident) || !write()) return false;
        row.staff.remove(resident);
        workplaces.remove(resident);
        return true;
    }

    // --- rules -----------------------------------------------------------------------------------------------------

    public Rules rules(UUID jail) {
        var row = rows.get(jail);
        return row == null ? Rules.DEFAULT : row.rules;
    }

    boolean setRules(UUID jail, Rules next) {
        if (rules(jail).equals(next) || !write()) return false;
        var row = row(jail);
        if (row == null) return false;
        row.rules = next;
        return true;
    }

    /** The registration is gone. Nothing here may attach to whatever is registered next. */
    void forget(UUID jail) {
        if (!rows.containsKey(jail) || !write()) return;
        rows.remove(jail);
        workplaces.values().removeIf(jail::equals);
    }

    // --- bail ------------------------------------------------------------------------------------------------------

    public List<PrisonBail> bails() {
        return List.copyOf(bails.values());
    }

    @Nullable
    public PrisonBail released(UUID prisoner) {
        return released.get(prisoner);
    }

    @Nullable
    public PrisonBail bail(UUID sentence) {
        return bails.get(sentence);
    }

    /** Replaces exactly {@code expected}, so a repeated or stale decision does nothing. */
    private static boolean allowsTransition(@Nullable PrisonBail prior, PrisonBail next) {
        var stage = next.stage();
        if (prior == null || prior.stage() == PrisonBail.Stage.LAPSED)
            return stage == PrisonBail.Stage.REQUESTED && next.payer() == null;
        if (stage == PrisonBail.Stage.RELEASED && (next.payer() == null || next.cases().isEmpty())) return false;
        if (stage == PrisonBail.Stage.OFFERED && next.payer() != null) return false;
        if (prior.payer() != null && stage != PrisonBail.Stage.OFFERED
                && (!prior.payer().equals(next.payer()) || !prior.cases().equals(next.cases()))) return false;
        return switch (prior.stage()) {
            case REQUESTED -> stage == PrisonBail.Stage.OFFERED || stage == PrisonBail.Stage.DENIED
                    || stage == PrisonBail.Stage.LAPSED;
            case OFFERED -> stage == PrisonBail.Stage.LAPSED || stage == PrisonBail.Stage.RELEASED
                    && prior.cases().equals(next.cases());
            case RELEASED -> stage == PrisonBail.Stage.OFFERED || stage == PrisonBail.Stage.REFUND_DUE
                    || stage == PrisonBail.Stage.FORFEITED
                    || stage == PrisonBail.Stage.RELEASED && next.due() >= prior.due();
            case REFUND_DUE -> stage == PrisonBail.Stage.REFUNDED;
            default -> false;
        };
    }

    boolean changeBail(@Nullable PrisonBail expected, PrisonBail next) {
        var current = bails.get(next.sentence());
        if (!java.util.Objects.equals(expected, current) || !allowsTransition(current, next)
                || current != null && (!current.prisoner().equals(next.prisoner())
                || current.stage() != PrisonBail.Stage.LAPSED && (!current.jail().equals(next.jail())
                || current.created() != next.created() || current.deposit() != next.deposit()
                || !current.currency().equals(next.currency())))
                || next.stage() == PrisonBail.Stage.RELEASED && released.containsKey(next.prisoner())
                && !released.get(next.prisoner()).sentence().equals(next.sentence()) || !write()) return false;
        if (current == null && bails.size() >= PrisonBail.LIMIT) {
            var done = bails.values().stream().filter(PrisonBail::closed).findFirst().orElse(null);
            if (done == null) return false;
            bails.remove(done.sentence());
        }
        bails.put(next.sentence(), next);
        index(next);
        return true;
    }

    private void index(PrisonBail bail) {
        var known = released.get(bail.prisoner());
        if (bail.stage() == PrisonBail.Stage.RELEASED) released.put(bail.prisoner(), bail);
        else if (known != null && known.sentence().equals(bail.sentence())) released.remove(bail.prisoner());
    }

    // --- persistence -----------------------------------------------------------------------------------------------

    public void save(CompoundTag root) {
        var list = new ListTag();
        rows.forEach((id, row) -> {
            if (row.empty()) return;
            var tag = new CompoundTag();
            tag.putUUID("jail", id);
            var history = new ListTag();
            for (var entry : row.history) {
                var line = new CompoundTag();
                line.putLong("tick", entry.tick());
                if (entry.actor() != null) line.putUUID("actor", entry.actor());
                line.putString("name", entry.name());
                line.putString("action", entry.action());
                line.putString("detail", entry.detail());
                history.add(line);
            }
            if (!history.isEmpty()) tag.put("history", history);
            var staff = new ListTag();
            for (var member : row.staff.values()) {
                var line = new CompoundTag();
                line.putUUID("id", member.resident());
                line.putString("name", member.name());
                line.putString("shift", member.shift().name());
                line.putUUID("by", member.by());
                line.putLong("since", member.since());
                if (member.assignedDesk() != null) line.putLong("assignedDesk", member.assignedDesk().asLong());
                staff.add(line);
            }
            if (!staff.isEmpty()) tag.put("staff", staff);
            if (!row.rules.equals(Rules.DEFAULT)) {
                tag.putBoolean("visits", row.rules.visits());
                tag.putInt("opens", row.rules.opens());
                tag.putInt("closes", row.rules.closes());
                tag.putBoolean("bail", row.rules.bail());
            }
            list.add(tag);
        });
        if (!list.isEmpty()) root.put(TAG, list);
        var bonds = new ListTag();
        bails.values().forEach(bail -> bonds.add(bail.save()));
        if (!bonds.isEmpty()) root.put(TAG_BAIL, bonds);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        load(root, quarantine, bail -> true);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine,
                     java.util.function.Predicate<PrisonBail> supported) {
        rows.clear();
        bails.clear();
        released.clear();
        workplaces.clear();
        for (var raw : root.getList(TAG, Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) raw;
            if (!tag.hasUUID("jail") || rows.size() >= MAX_JAILS) {
                quarantine.accept(TAG, tag);
                continue;
            }
            var row = new Row();
            for (var each : tag.getList("history", Tag.TAG_COMPOUND)) {
                var line = (CompoundTag) each;
                row.history.add(new Entry(line.getLong("tick"), line.hasUUID("actor") ? line.getUUID("actor") : null,
                        line.getString("name"), line.getString("action"), line.getString("detail")));
            }
            while (row.history.size() > HISTORY) row.history.remove(0);
            for (var each : tag.getList("staff", Tag.TAG_COMPOUND)) {
                var line = (CompoundTag) each;
                Shift shift;
                try {
                    shift = Shift.valueOf(line.getString("shift"));
                } catch (IllegalArgumentException unknown) {
                    shift = Shift.ANY;
                }
                if (line.hasUUID("id") && line.hasUUID("by") && row.staff.size() < STAFF
                        && workplace(line.getUUID("id")) == null) row.staff.put(line.getUUID("id"),
                        new Staff(line.getUUID("id"), line.getString("name"), shift, line.getUUID("by"), line.getLong("since"),
                                line.contains("assignedDesk", Tag.TAG_LONG) ? BlockPos.of(line.getLong("assignedDesk")) : null));
            }
            if (tag.contains("visits", Tag.TAG_BYTE)) row.rules = new Rules(tag.getBoolean("visits"), tag.getInt("opens"),
                    tag.getInt("closes"), tag.getBoolean("bail"));
            rows.put(tag.getUUID("jail"), row);
            row.staff.keySet().forEach(id -> workplaces.put(id, tag.getUUID("jail")));
        }
        for (var raw : root.getList(TAG_BAIL, Tag.TAG_COMPOUND)) {
            var bail = PrisonBail.load((CompoundTag) raw);
            // A deposit is somebody's money. An unreadable one is kept for an operator, never dropped.
            if (bail == null || !supported.test(bail) || bails.size() >= PrisonBail.LIMIT
                    || bail.stage() == PrisonBail.Stage.RELEASED && released.containsKey(bail.prisoner())
                    || bails.putIfAbsent(bail.sentence(), bail) != null) quarantine.accept(TAG_BAIL, (CompoundTag) raw);
            else index(bail);
        }
    }
}
