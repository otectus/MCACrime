package dev.otectus.mcacrime.news;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Bounded optional projection. Never owns custody, property or legal evidence. */
public final class CrimeNewsData {
    public static final int MAX_FACTS = 4096, MAX_SUBSCRIBERS = 4096, MAX_ENVELOPES = 8192;
    public static final long RETENTION = 7L * 24000;

    public static final int CAT_REPORTS = 0x01;
    public static final int CAT_ARRESTS = 0x02;
    public static final int CAT_ESCAPES = 0x04;
    public static final int CAT_OUTCOMES = 0x08;
    public static final int CAT_ALL = CAT_REPORTS | CAT_ARRESTS | CAT_ESCAPES | CAT_OUTCOMES;

    private static final Set<String> VALID_KINDS = Set.of(
            "reported", "investigation_opened", "identified", "warrant",
            "apprehended", "imprisoned", "escaped", "released",
            "fine_imposed", "fine_paid", "dismissed", "resolved", "investigation_closed",
            "arrested", "served", "closed", "dead", "recovered");

    public record Fact(
            UUID caseId,
            @Nullable UUID suspect,
            @Nullable UUID recipient,
            String community,
            String kind,
            long at,
            long revision,
            int caseNumber,
            String offenseId,
            String facilityName,
            String landmarkHint,
            long incidentTick,
            long metric,
            String detail,
            boolean urgent) {

        public Fact {
            Objects.requireNonNull(caseId, "caseId");
            community = community == null ? "" : clip(community, 256);
            kind = kind == null ? "reported" : kind;
            offenseId = clip(offenseId, 128);
            facilityName = clip(facilityName, 64);
            landmarkHint = clip(landmarkHint, 64);
            detail = clip(detail, 128);
        }

        /** 7-argument convenience constructor preserved for backwards compatibility and unit tests. */
        public Fact(UUID caseId, @Nullable UUID suspect, @Nullable UUID recipient,
                    String community, String kind, long at, long revision) {
            this(caseId, suspect, recipient, community, kind, at, revision,
                    0, "", "", "", at, 0L, "", "escaped".equals(kind));
        }

        private static String clip(@Nullable String s, int max) {
            if (s == null || s.isEmpty()) {
                return "";
            }
            return s.length() <= max ? s : s.substring(0, max);
        }
    }

    public static final class Subscription {
        public boolean enabled = true;
        public int categories = CAT_ALL;
        public long cursor, next, interval;
        public UUID lastStaffDigest;
        public long staffRevision;
        public final LinkedHashSet<Long> seen = new LinkedHashSet<>();
        public final LinkedHashMap<String, Long> communities = new LinkedHashMap<>();

        public boolean allowsCategory(String kind) {
            return (categories & categoryBitForKind(kind)) != 0;
        }
    }

    public record Envelope(
            UUID id,
            UUID recipient,
            CompoundTag letter,
            long created,
            long expires,
            List<UUID> caseIds,
            String primaryKind,
            boolean urgent) {

        public Envelope {
            caseIds = caseIds == null ? List.of() : List.copyOf(caseIds);
            primaryKind = primaryKind == null ? "" : primaryKind;
        }

        public Envelope(UUID id, UUID recipient, CompoundTag letter, long created, long expires) {
            this(id, recipient, letter, created, expires, List.of(), "", false);
        }
    }

    public final LinkedHashMap<String, Fact> facts = new LinkedHashMap<>();
    public final LinkedHashMap<UUID, Subscription> subscriptions = new LinkedHashMap<>();
    public final LinkedHashMap<UUID, Envelope> envelopes = new LinkedHashMap<>();
    private final ListTag quarantine = new ListTag();
    public UUID worldId = UUID.randomUUID();
    public long sequence, dropped;

    public static int categoryBitForKind(@Nullable String kind) {
        if (kind == null) {
            return CAT_REPORTS;
        }
        return switch (kind) {
            case "visit", "apprehended", "imprisoned", "arrested" -> CAT_ARRESTS;
            case "escaped" -> CAT_ESCAPES;
            case "released", "fine_imposed", "fine_paid", "dismissed", "resolved", "served", "closed", "dead",
                 "recovered", "petition", "bail", "transfer", "exchange", "release", "helpfine" -> CAT_OUTCOMES;
            default -> CAT_REPORTS;
        };
    }

    private static String factKey(UUID caseId, @Nullable UUID recipient, String community, String kind) {
        return caseId + "/" + (recipient == null ? community : recipient) + "/"
                + ("recovered".equals(kind) ? "recovery" : "case");
    }

    public void report(UUID caseId, @Nullable UUID suspect, @Nullable UUID recipient, String community, long filedAt) {
        if (!facts.containsKey(factKey(caseId, recipient, community, "reported"))) {
            publish(caseId, suspect, recipient, community, "reported", filedAt);
        }
    }

    public Fact latest(Fact fact) {
        return facts.getOrDefault(factKey(fact.caseId, fact.recipient, fact.community, fact.kind), fact);
    }

    public void publish(UUID caseId, @Nullable UUID suspect, @Nullable UUID recipient,
                        String community, String kind, long at) {
        publishDetailed(caseId, suspect, recipient, community, kind, at,
                0, "", "", "", at, 0L, "", "escaped".equals(kind));
    }

    public void publishDetailed(UUID caseId,
                                @Nullable UUID suspect,
                                @Nullable UUID recipient,
                                String community,
                                String kind,
                                long at,
                                int caseNumber,
                                String offenseId,
                                String facilityName,
                                String landmarkHint,
                                long incidentTick,
                                long metric,
                                String detail,
                                boolean urgent) {
        if (caseId == null || at < 0 || !VALID_KINDS.contains(kind)) {
            return;
        }
        String safeCommunity = community == null ? "" : community;
        if (recipient == null && safeCommunity.isEmpty()) {
            return;
        }
        String key = factKey(caseId, recipient, safeCommunity, kind);
        Fact old = facts.get(key);
        if (old != null && old.kind().equals(kind)
                && Objects.equals(old.suspect(), suspect)
                && old.caseNumber() == caseNumber
                && old.facilityName().equals(facilityName == null ? "" : facilityName)
                && old.detail().equals(detail == null ? "" : detail)) {
            return;
        }
        prune(at);
        if (old == null && (facts.size() >= MAX_FACTS
                || (!safeCommunity.isEmpty()
                && facts.values().stream().filter(f -> f.community().equals(safeCommunity)).count() >= 64))) {
            dropped++;
            return;
        }
        facts.put(key, new Fact(caseId, suspect, recipient, safeCommunity, kind, at, ++sequence,
                caseNumber, offenseId, facilityName, landmarkHint, incidentTick, metric, detail, urgent));
    }

    /** Removes queued undelivered custody notices for {@code caseId} overtaken by escape, dismissal, or release. */
    public int supersedeCaseCustodyEnvelopes(@Nullable UUID caseId) {
        if (caseId == null || envelopes.isEmpty()) {
            return 0;
        }
        int removed = 0;
        var it = envelopes.entrySet().iterator();
        while (it.hasNext()) {
            Envelope env = it.next().getValue();
            if (env.caseIds().contains(caseId) && ("apprehended".equals(env.primaryKind())
                    || "imprisoned".equals(env.primaryKind())
                    || "arrested".equals(env.primaryKind()))) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public Subscription subscribe(UUID player, long now) {
        Subscription existing = subscriptions.get(player);
        if (existing != null) {
            return existing;
        }
        if (subscriptions.size() >= MAX_SUBSCRIBERS) {
            return null;
        }
        Subscription added = new Subscription();
        added.cursor = sequence;
        added.next = now;
        subscriptions.put(player, added);
        return added;
    }

    public void connect(Subscription sub, String community, long now) {
        sub.communities.remove(community);
        sub.communities.put(community, now);
        while (sub.communities.size() > 3) {
            sub.communities.remove(sub.communities.keySet().iterator().next());
        }
    }

    public void preference(UUID player, boolean enabled, long now) {
        Subscription sub = subscribe(player, now);
        if (sub == null) {
            return;
        }
        sub.enabled = enabled;
        sub.cursor = sequence;
        sub.next = now;
        sub.seen.clear();
        envelopes.values().removeIf(e -> e.recipient().equals(player));
    }

    public void setCategory(UUID player, int bit, boolean enabled, long now) {
        Subscription sub = subscribe(player, now);
        if (sub == null) {
            return;
        }
        int cleanBit = bit & CAT_ALL;
        if (enabled) {
            sub.categories = (sub.categories | cleanBit) & CAT_ALL;
        } else {
            sub.categories = (sub.categories & ~cleanBit) & CAT_ALL;
        }
    }

    public void setPreferences(UUID player, boolean enabled, int categoriesMask, long now) {
        Subscription sub = subscribe(player, now);
        if (sub == null) {
            return;
        }
        if (sub.enabled != enabled) {
            preference(player, enabled, now);
        }
        sub.categories = categoriesMask & CAT_ALL;
    }

    public void prune(long now) {
        facts.values().removeIf(f -> now >= f.at() && now - f.at() > RETENTION);
        envelopes.values().removeIf(e -> now >= e.expires());
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("world", worldId);
        tag.putLong("sequence", sequence);
        tag.putLong("dropped", dropped);
        ListTag fs = new ListTag();
        facts.forEach((key, f) -> {
            CompoundTag row = new CompoundTag();
            row.putString("key", key);
            row.putUUID("case", f.caseId());
            if (f.suspect() != null) {
                row.putUUID("suspect", f.suspect());
            }
            if (f.recipient() != null) {
                row.putUUID("recipient", f.recipient());
            }
            row.putString("community", f.community());
            row.putString("kind", f.kind());
            row.putLong("at", f.at());
            row.putLong("revision", f.revision());
            if (f.caseNumber() > 0) row.putInt("caseNum", f.caseNumber());
            if (!f.offenseId().isEmpty()) row.putString("offense", f.offenseId());
            if (!f.facilityName().isEmpty()) row.putString("facility", f.facilityName());
            if (!f.landmarkHint().isEmpty()) row.putString("landmark", f.landmarkHint());
            if (f.incidentTick() != f.at()) row.putLong("incidentTick", f.incidentTick());
            if (f.metric() != 0L) row.putLong("metric", f.metric());
            if (!f.detail().isEmpty()) row.putString("detail", f.detail());
            if (f.urgent()) row.putBoolean("urgent", true);
            fs.add(row);
        });
        tag.put("facts", fs);
        ListTag ss = new ListTag();
        subscriptions.forEach((id, sub) -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("player", id);
            row.putBoolean("enabled", sub.enabled);
            row.putInt("categories", sub.categories & CAT_ALL);
            row.putLongArray("seen", sub.seen.stream().mapToLong(Long::longValue).toArray());
            if (sub.lastStaffDigest != null) row.putUUID("staffDigest", sub.lastStaffDigest);
            if (sub.staffRevision > 0) row.putLong("staffRevision", sub.staffRevision);
            row.putLong("cursor", sub.cursor);
            row.putLong("next", sub.next);
            row.putLong("interval", sub.interval);
            ListTag cs = new ListTag();
            sub.communities.forEach((key, at) -> {
                CompoundTag c = new CompoundTag();
                c.putString("key", key);
                c.putLong("at", at);
                cs.add(c);
            });
            row.put("communities", cs);
            ss.add(row);
        });
        tag.put("subscriptions", ss);
        ListTag es = new ListTag();
        envelopes.values().forEach(e -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("id", e.id());
            row.putUUID("recipient", e.recipient());
            row.put("letter", e.letter().copy());
            row.putLong("created", e.created());
            row.putLong("expires", e.expires());
            if (!e.caseIds().isEmpty()) {
                ListTag cids = new ListTag();
                for (UUID cid : e.caseIds()) {
                    CompoundTag c = new CompoundTag();
                    c.putUUID("id", cid);
                    cids.add(c);
                }
                row.put("caseIds", cids);
            }
            if (!e.primaryKind().isEmpty()) row.putString("primaryKind", e.primaryKind());
            if (e.urgent()) row.putBoolean("urgent", true);
            es.add(row);
        });
        tag.put("envelopes", es);
        tag.put("quarantine", quarantine.copy());
        return tag;
    }

    public static boolean validLetter(CompoundTag letter) {
        if (!letter.contains("pages", Tag.TAG_LIST) || letter.toString().length() > 8192) {
            return false;
        }
        ListTag pages = letter.getList("pages", Tag.TAG_STRING);
        if (pages.isEmpty() || pages.size() > 4) {
            return false;
        }
        int total = 0;
        for (int i = 0; i < pages.size(); i++) {
            String json = pages.getString(i);
            if (json.length() > 1200) {
                return false;
            }
            total += json.length();
            if (total > 3600) {
                return false;
            }
            try {
                if (net.minecraft.network.chat.Component.Serializer.fromJson(json, RegistryAccess.EMPTY) == null) {
                    return false;
                }
            } catch (RuntimeException invalid) {
                return false;
            }
        }
        return true;
    }

    private void quarantine(String table, CompoundTag invalid) {
        dropped++;
        if (quarantine.size() >= 128 || invalid.toString().length() > 8192) {
            return;
        }
        CompoundTag entry = new CompoundTag();
        entry.putString("table", table);
        entry.put("row", invalid.copy());
        quarantine.add(entry);
    }

    public static CrimeNewsData load(CompoundTag tag) {
        CrimeNewsData data = new CrimeNewsData();
        if (tag.hasUUID("world")) {
            data.worldId = tag.getUUID("world");
        }
        data.sequence = Math.max(0, Math.min(Long.MAX_VALUE / 2, tag.getLong("sequence")));
        data.dropped = Math.max(0, tag.getLong("dropped"));
        ListTag oldQuarantine = tag.getList("quarantine", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(128, oldQuarantine.size()); i++) {
            if (oldQuarantine.getCompound(i).toString().length() <= 8192) {
                data.quarantine.add(oldQuarantine.getCompound(i).copy());
            }
        }
        ListTag fs = tag.getList("facts", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(MAX_FACTS, fs.size()); i++) {
            CompoundTag f = fs.getCompound(i);
            String kind = f.getString("kind");
            String community = f.getString("community");
            if (!f.hasUUID("case") || f.getLong("at") < 0 || f.getLong("revision") <= 0
                    || f.getLong("revision") >= Long.MAX_VALUE / 2
                    || !VALID_KINDS.contains(kind)
                    || community.length() > 256
                    || (!community.isEmpty()
                    && dev.otectus.mcacrime.api.model.CrimeCommunityKey.tryParse(community).isEmpty())) {
                data.quarantine("facts", f);
                continue;
            }
            UUID recipient = f.hasUUID("recipient") ? f.getUUID("recipient") : null;
            if (recipient == null && community.isEmpty()) {
                data.quarantine("facts", f);
                continue;
            }
            long revision = f.getLong("revision");
            if (data.facts.values().stream().anyMatch(x -> x.revision == revision)) {
                data.quarantine("facts", f);
                continue;
            }
            String key = factKey(f.getUUID("case"), recipient, community, kind);
            data.sequence = Math.max(data.sequence, revision);
            long at = f.getLong("at");
            long incTick = f.contains("incidentTick") ? f.getLong("incidentTick") : at;
            UUID suspect = f.hasUUID("suspect") ? f.getUUID("suspect") : null;
            data.facts.put(key, new Fact(
                    f.getUUID("case"),
                    suspect,
                    recipient,
                    community,
                    kind,
                    at,
                    revision,
                    Math.max(0, f.getInt("caseNum")),
                    f.getString("offense"),
                    f.getString("facility"),
                    f.getString("landmark"),
                    incTick,
                    f.getLong("metric"),
                    f.getString("detail"),
                    f.getBoolean("urgent") || "escaped".equals(kind)));
        }
        ListTag ss = tag.getList("subscriptions", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(MAX_SUBSCRIBERS, ss.size()); i++) {
            CompoundTag row = ss.getCompound(i);
            if (!row.hasUUID("player")) {
                data.quarantine("subscriptions", row);
                continue;
            }
            Subscription sub = new Subscription();
            sub.enabled = row.getBoolean("enabled");
            sub.categories = row.contains("categories") ? (row.getInt("categories") & CAT_ALL) : CAT_ALL;
            sub.cursor = Math.max(0, Math.min(data.sequence, row.getLong("cursor")));
            for (long seen : row.getLongArray("seen")) {
                if (seen > sub.cursor && seen <= data.sequence && sub.seen.size() < 256) {
                    sub.seen.add(seen);
                }
            }
            sub.next = Math.max(0, row.getLong("next"));
            sub.interval = Math.max(0, row.getLong("interval"));
            if (row.hasUUID("staffDigest")) sub.lastStaffDigest = row.getUUID("staffDigest");
            sub.staffRevision = Math.max(0, row.getLong("staffRevision"));
            ListTag cs = row.getList("communities", Tag.TAG_COMPOUND);
            for (int n = 0; n < Math.min(3, cs.size()); n++) {
                CompoundTag c = cs.getCompound(n);
                String key = c.getString("key");
                if (key.length() <= 256
                        && dev.otectus.mcacrime.api.model.CrimeCommunityKey.tryParse(key).isPresent()
                        && c.getLong("at") >= 0) {
                    sub.communities.put(key, c.getLong("at"));
                }
            }
            data.subscriptions.put(row.getUUID("player"), sub);
        }
        ListTag es = tag.getList("envelopes", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(MAX_ENVELOPES, es.size()); i++) {
            CompoundTag e = es.getCompound(i);
            if (!e.hasUUID("id") || !e.hasUUID("recipient") || e.getLong("created") < 0
                    || e.getLong("expires") < e.getLong("created")
                    || e.getLong("expires") - e.getLong("created") > RETENTION
                    || !validLetter(e.getCompound("letter"))) {
                data.quarantine("envelopes", e);
                continue;
            }
            UUID recipient = e.getUUID("recipient");
            if (data.envelopes.values().stream().filter(x -> x.recipient().equals(recipient)).count() >= 8) {
                continue;
            }
            List<UUID> cids = new ArrayList<>();
            ListTag cidList = e.getList("caseIds", Tag.TAG_COMPOUND);
            for (int j = 0; j < cidList.size(); j++) {
                if (cidList.getCompound(j).hasUUID("id")) {
                    cids.add(cidList.getCompound(j).getUUID("id"));
                }
            }
            data.envelopes.put(e.getUUID("id"), new Envelope(
                    e.getUUID("id"),
                    recipient,
                    e.getCompound("letter").copy(),
                    e.getLong("created"),
                    e.getLong("expires"),
                    cids,
                    e.getString("primaryKind"),
                    e.getBoolean("urgent")));
        }
        return data;
    }
}
