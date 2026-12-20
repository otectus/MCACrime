package dev.otectus.mcacrime.facility;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

record PrisonVisit(UUID id, UUID jail, UUID sentence, UUID inmate, UUID guest, UUID requester, Kind kind,
                   Stage stage, long created, long expires, UUID reviewer) {
    enum Kind { PLAYER, SPOUSE, RELATIVE, FRIEND, RESIDENT }
    enum Stage { CONSENT, REVIEW, APPROVED, VISITING }
    static final long REQUEST = 24000;
    static final long DURATION = 1200;
    static final int LIMIT = 64;

    boolean party(UUID who) { return who.equals(inmate) || who.equals(guest); }
    boolean overlaps(PrisonVisit other) {
        return party(other.inmate) || party(other.guest)
                || jail.equals(other.jail) && approved() && other.approved();
    }
    boolean approved() { return stage == Stage.APPROVED || stage == Stage.VISITING; }
    boolean live(long now) { return now >= created && now < expires; }
    PrisonVisit accept(UUID who, long now) {
        if (!live(now) || stage != Stage.CONSENT || !party(who) || requester.equals(who)) return null;
        return new PrisonVisit(id, jail, sentence, inmate, guest, requester, kind, Stage.REVIEW, created, expires, null);
    }
    PrisonVisit approve(UUID who, long now) {
        if (who == null || party(who) || stage != Stage.REVIEW || !live(now)) return null;
        return new PrisonVisit(id, jail, sentence, inmate, guest, requester, kind, Stage.APPROVED, created, expires, who);
    }
    PrisonVisit begin(long now) {
        if (!live(now) || stage != Stage.APPROVED) return null;
        return new PrisonVisit(id, jail, sentence, inmate, guest, requester, kind, Stage.VISITING, created, now + DURATION, reviewer);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("version", 1);
        tag.putUUID("id", id);
        tag.putUUID("jail", jail);
        tag.putUUID("sentence", sentence);
        tag.putUUID("inmate", inmate);
        tag.putUUID("guest", guest);
        tag.putUUID("requester", requester);
        tag.putString("kind", kind.name());
        tag.putString("stage", stage.name());
        tag.putLong("created", created);
        tag.putLong("expires", expires);
        if (reviewer != null) tag.putUUID("reviewer", reviewer);
        return tag;
    }

    static PrisonVisit load(CompoundTag tag) {
        if (tag.getInt("version") != 1 || !tag.hasUUID("id") || !tag.hasUUID("jail")
                || !tag.hasUUID("sentence") || !tag.hasUUID("inmate") || !tag.hasUUID("guest")
                || !tag.hasUUID("requester") || tag.contains("reviewer") && !tag.hasUUID("reviewer")
                || !tag.contains("created", 4) || !tag.contains("expires", 4)) return null;
        try {
            var visit = new PrisonVisit(tag.getUUID("id"), tag.getUUID("jail"), tag.getUUID("sentence"),
                    tag.getUUID("inmate"), tag.getUUID("guest"), tag.getUUID("requester"),
                    Kind.valueOf(tag.getString("kind")), Stage.valueOf(tag.getString("stage")),
                    tag.getLong("created"), tag.getLong("expires"),
                    tag.hasUUID("reviewer") ? tag.getUUID("reviewer") : null);
            if (visit.created < 0 || visit.expires <= visit.created || visit.expires - visit.created > REQUEST + DURATION
                    || visit.inmate.equals(visit.guest) || !visit.party(visit.requester)
                    || visit.approved() != (visit.reviewer != null) || visit.reviewer != null && visit.party(visit.reviewer)
                    || visit.kind != Kind.PLAYER && (visit.stage == Stage.CONSENT
                    || !visit.requester.equals(visit.kind == Kind.RESIDENT ? visit.guest : visit.inmate)))
                return null;
            return visit;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
