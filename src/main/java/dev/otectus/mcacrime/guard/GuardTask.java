package dev.otectus.mcacrime.guard;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * One task on a village's guard board (0.8.0 review G2). Built only from information the village's guards could
 * lawfully act on, and accepted by at most one officer at a time.
 *
 * @param id             stable identity, which is also the reward receipt's id
 * @param dimension      the village's dimension
 * @param villageId      the village
 * @param kind           what the task is
 * @param subject        who it concerns: the suspect, the witness, the thief holding goods, the captive; null for a patrol
 * @param caseId         the case it answers, when there is one
 * @param waypoints      a patrol's route, in order; empty otherwise
 * @param waypointLabels optional human-readable labels matching {@code waypoints}
 * @param progress       a patrol's next waypoint index
 * @param assignee       the officer who accepted it, or null while open
 * @param state          open, accepted, done or ended
 * @param createdAt      game time it was posted
 * @param expiresAt      game time it lapses if not done
 * @param revision       bumped on every change
 */
public record GuardTask(UUID id, ResourceLocation dimension, int villageId, Kind kind, @Nullable UUID subject,
                        @Nullable UUID caseId, List<BlockPos> waypoints, List<String> waypointLabels, int progress,
                        @Nullable UUID assignee, State state, long createdAt, long expiresAt, int revision) {

    public enum Kind {
        /** Walk a route of the village's waypoints, in order. */
        PATROL,
        /** Bring in a suspect a village case lawfully names. */
        ARREST,
        /** Take a witness's statement about a case with an unidentified offender. No power to arrest. */
        INTERVIEW,
        /** Lawfully search a villager holding stolen goods, so they go back to their owner. */
        RECOVER,
        /** Free a captive somebody holds unlawfully. */
        RESCUE;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind parse(String raw) {
            for (Kind kind : values()) {
                if (kind.name().equalsIgnoreCase(raw)) {
                    return kind;
                }
            }
            return PATROL;
        }
    }

    public enum State {
        OPEN, ACCEPTED, DONE, ENDED;

        static State parse(String raw) {
            for (State state : values()) {
                if (state.name().equalsIgnoreCase(raw)) {
                    return state;
                }
            }
            return ENDED;
        }
    }

    public GuardTask(UUID id, ResourceLocation dimension, int villageId, Kind kind, @Nullable UUID subject,
                     @Nullable UUID caseId, List<BlockPos> waypoints, int progress, @Nullable UUID assignee,
                     State state, long createdAt, long expiresAt, int revision) {
        this(id, dimension, villageId, kind, subject, caseId, waypoints, List.of(), progress, assignee, state,
                createdAt, expiresAt, revision);
    }

    public GuardTask {
        waypoints = List.copyOf(waypoints.size() > 8 ? waypoints.subList(0, 8) : waypoints);
        List<String> cleanLabels = new ArrayList<>();
        if (waypointLabels != null) {
            int limit = Math.min(8, waypointLabels.size());
            for (int i = 0; i < limit; i++) {
                String raw = waypointLabels.get(i);
                String safe = raw == null ? "" : raw.trim();
                cleanLabels.add(safe.length() > 48 ? safe.substring(0, 48) : safe);
            }
        }
        waypointLabels = List.copyOf(cleanLabels);
        progress = Math.max(0, progress);
        revision = Math.max(0, revision);
    }

    public String labelAt(int index) {
        return index >= 0 && index < waypointLabels.size() ? waypointLabels.get(index) : "";
    }

    public boolean live(long now) {
        return (state == State.OPEN || state == State.ACCEPTED) && now < expiresAt;
    }

    public boolean heldBy(@Nullable UUID officer) {
        return state == State.ACCEPTED && officer != null && officer.equals(assignee);
    }

    public GuardTask accept(UUID officer) {
        return new GuardTask(id, dimension, villageId, kind, subject, caseId, waypoints, waypointLabels, progress,
                officer, State.ACCEPTED, createdAt, expiresAt, revision + 1);
    }

    public GuardTask reopen() {
        return new GuardTask(id, dimension, villageId, kind, subject, caseId, waypoints, waypointLabels, 0, null,
                State.OPEN, createdAt, expiresAt, revision + 1);
    }

    public GuardTask advance() {
        return new GuardTask(id, dimension, villageId, kind, subject, caseId, waypoints, waypointLabels, progress + 1,
                assignee, state, createdAt, expiresAt, revision + 1);
    }

    public GuardTask withWaypoint(int index, BlockPos pos) {
        if (index < 0 || index >= waypoints.size() || pos == null || pos.equals(waypoints.get(index))) {
            return this;
        }
        List<BlockPos> copy = new ArrayList<>(waypoints);
        copy.set(index, pos);
        return new GuardTask(id, dimension, villageId, kind, subject, caseId, copy, waypointLabels, progress,
                assignee, state, createdAt, expiresAt, revision + 1);
    }

    public GuardTask finish(State end) {
        return new GuardTask(id, dimension, villageId, kind, subject, caseId, waypoints, waypointLabels, progress,
                assignee, end, createdAt, expiresAt, revision + 1);
    }

    /** The short id shown on the board and typed after {@code /crime guard accept}. */
    public String shortId() {
        return id.toString().substring(0, 8);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("dimension", dimension.toString());
        tag.putInt("village", villageId);
        tag.putString("kind", kind.id());
        if (subject != null) {
            tag.putUUID("subject", subject);
        }
        if (caseId != null) {
            tag.putUUID("case", caseId);
        }
        ListTag route = new ListTag();
        waypoints.forEach(pos -> route.add(dev.otectus.mcacrime.util.BlockPosNbt.write(pos)));
        tag.put("waypoints", route);
        if (!waypointLabels.isEmpty()) {
            ListTag labels = new ListTag();
            waypointLabels.forEach(l -> labels.add(StringTag.valueOf(l)));
            tag.put("waypointLabels", labels);
        }
        tag.putInt("progress", progress);
        if (assignee != null) {
            tag.putUUID("assignee", assignee);
        }
        tag.putString("state", state.name().toLowerCase(Locale.ROOT));
        tag.putLong("created", createdAt);
        tag.putLong("expires", expiresAt);
        tag.putInt("revision", revision);
        return tag;
    }

    @Nullable
    public static GuardTask load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.contains("dimension")) {
            return null;
        }
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        if (dimension == null) {
            return null;
        }
        List<BlockPos> route = new ArrayList<>();
        ListTag list = tag.getList("waypoints", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && route.size() < 8; i++) {
            route.add(dev.otectus.mcacrime.util.BlockPosNbt.read(list.getCompound(i)));
        }
        List<String> labels = new ArrayList<>();
        if (tag.contains("waypointLabels", Tag.TAG_LIST)) {
            ListTag labelList = tag.getList("waypointLabels", Tag.TAG_STRING);
            for (int i = 0; i < labelList.size() && labels.size() < 8; i++) {
                labels.add(labelList.getString(i));
            }
        }
        return new GuardTask(tag.getUUID("id"), dimension, tag.getInt("village"), Kind.parse(tag.getString("kind")),
                tag.hasUUID("subject") ? tag.getUUID("subject") : null, tag.hasUUID("case") ? tag.getUUID("case") : null,
                route, labels, tag.getInt("progress"), tag.hasUUID("assignee") ? tag.getUUID("assignee") : null,
                State.parse(tag.getString("state")), tag.getLong("created"), tag.getLong("expires"),
                tag.getInt("revision"));
    }
}
