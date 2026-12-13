package dev.otectus.mcacrime.npccrime;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * One serious NPC crime, from the moment its actor and victim are reserved to its end (0.8.0 review F3).
 *
 * <pre>
 * RESERVED → APPROACHING → THREAT → ACTION → FLEEING / HOLDING → COMPLETED | INTERRUPTED | RECOVERED
 * </pre>
 *
 * <p>Every act of one episode commits under an incident id derived from the episode's own id and the act, so the
 * attempt, the theft, the injury, the killing and the captivity are distinct records where they are distinct acts,
 * and one act is never committed twice: not by a second blow, a restart, or a second judge of the same damage.
 *
 * <p>Deadlines are world (overworld) game time. Nothing is replayed after an unload or a restart: an episode found
 * mid-act on load ends as {@link Stage#INTERRUPTED}, and a held captive is released.
 *
 * @param id          stable identity
 * @param kind        what the episode is
 * @param actor       the villager offender
 * @param victim      the victim (player or villager)
 * @param victimIsPlayer whether the victim is a player
 * @param dimension   where it happens
 * @param villageId   the village it was scheduled in
 * @param stage       where it is
 * @param stageAt     game time the stage began
 * @param startedAt   game time it was reserved
 * @param destination a kidnapper's holding place, else null
 * @param lethal      whether this episode may kill (decided at scheduling from the server's switch)
 * @param hits        blows landed so far
 * @param outcome     what happened, for history: stole, harmed, killed, held, or empty
 */
public record NpcCrimeEpisode(UUID id, Kind kind, UUID actor, UUID victim, boolean victimIsPlayer,
                              ResourceLocation dimension, int villageId, Stage stage, long stageAt, long startedAt,
                              @Nullable BlockPos destination, boolean lethal, int hits, String outcome,
                              long captivityDeadline, int escortRetries, @Nullable UUID ransomDemandId,
                              int holdReactionTicks) {

    public NpcCrimeEpisode(UUID id, Kind kind, UUID actor, UUID victim, boolean victimIsPlayer,
                           ResourceLocation dimension, int villageId, Stage stage, long stageAt, long startedAt,
                           @Nullable BlockPos destination, boolean lethal, int hits, String outcome) {
        this(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt, startedAt,
                destination, lethal, hits, outcome, 0L, 0, null, 0);
    }

    public enum Kind {
        /** An opportunist takes something real from a villager. */
        THEFT,
        /** A violent offender threatens and attacks a player or an adult villager. */
        ASSAULT,
        /** A kidnapper restrains somebody and carries them off. */
        KIDNAP;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind parse(String raw) {
            for (Kind kind : values()) {
                if (kind.name().equalsIgnoreCase(raw)) {
                    return kind;
                }
            }
            return THEFT;
        }
    }

    public enum Stage {
        RESERVED, APPROACHING, THREAT, ACTION, ESCORTING, FLEEING, HOLDING, COMPLETED, INTERRUPTED, RECOVERED;

        public boolean ended() {
            return this == COMPLETED || this == INTERRUPTED || this == RECOVERED;
        }

        static Stage parse(String raw) {
            for (Stage stage : values()) {
                if (stage.name().equalsIgnoreCase(raw)) {
                    return stage;
                }
            }
            return INTERRUPTED;
        }
    }

    public NpcCrimeEpisode {
        outcome = outcome == null ? "" : outcome;
        hits = Math.max(0, hits);
        destination = destination == null ? null : destination.immutable();
        captivityDeadline = Math.max(0L, captivityDeadline);
        escortRetries = Math.max(0, escortRetries);
        holdReactionTicks = Math.max(0, holdReactionTicks);
    }

    public boolean live() {
        return !stage.ended();
    }

    /** Advances stages while keeping {@link #startedAt} and {@link #captivityDeadline} strictly fixed. */
    public NpcCrimeEpisode to(Stage next, long now) {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, next, now, startedAt,
                destination, lethal, hits, outcome, captivityDeadline, escortRetries, ransomDemandId, holdReactionTicks);
    }

    public NpcCrimeEpisode withDestination(@Nullable BlockPos next) {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, next, lethal, hits, outcome, captivityDeadline, escortRetries, ransomDemandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode hit() {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits + 1, outcome, captivityDeadline, escortRetries, ransomDemandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode withOutcome(String add) {
        String next = outcome.isEmpty() ? add : outcome.contains(add) ? outcome : outcome + "," + add;
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits, next, captivityDeadline, escortRetries, ransomDemandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode withCaptivityDeadline(long deadline) {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits, outcome, deadline, escortRetries, ransomDemandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode withEscortRetry() {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits, outcome, captivityDeadline, escortRetries + 1, ransomDemandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode withRansomDemand(@Nullable UUID demandId) {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits, outcome, captivityDeadline, escortRetries, demandId,
                holdReactionTicks);
    }

    public NpcCrimeEpisode withHoldReactionTicks(int ticks) {
        return new NpcCrimeEpisode(id, kind, actor, victim, victimIsPlayer, dimension, villageId, stage, stageAt,
                startedAt, destination, lethal, hits, outcome, captivityDeadline, escortRetries, ransomDemandId, ticks);
    }

    /** The incident id of one act of this episode: stable, so each act commits at most once. */
    public UUID incident(String act) {
        return UUID.nameUUIDFromBytes(("npc-episode:" + id + ":" + act).getBytes(StandardCharsets.UTF_8));
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("kind", kind.id());
        tag.putUUID("actor", actor);
        tag.putUUID("victim", victim);
        tag.putBoolean("victimIsPlayer", victimIsPlayer);
        tag.putString("dimension", dimension.toString());
        tag.putInt("village", villageId);
        tag.putString("stage", stage.name().toLowerCase(Locale.ROOT));
        tag.putLong("stageAt", stageAt);
        tag.putLong("startedAt", startedAt);
        if (destination != null) {
            tag.put("destination", NbtUtils.writeBlockPos(destination));
        }
        tag.putBoolean("lethal", lethal);
        tag.putInt("hits", hits);
        tag.putString("outcome", outcome);
        if (captivityDeadline > 0L) {
            tag.putLong("captivityDeadline", captivityDeadline);
        }
        if (escortRetries > 0) {
            tag.putInt("escortRetries", escortRetries);
        }
        if (ransomDemandId != null) {
            tag.putUUID("ransomDemandId", ransomDemandId);
        }
        if (holdReactionTicks > 0) {
            tag.putInt("holdReactionTicks", holdReactionTicks);
        }
        return tag;
    }

    @Nullable
    public static NpcCrimeEpisode load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("actor") || !tag.hasUUID("victim")) {
            return null;
        }
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        if (dimension == null) {
            return null;
        }
        return new NpcCrimeEpisode(tag.getUUID("id"), Kind.parse(tag.getString("kind")), tag.getUUID("actor"),
                tag.getUUID("victim"), tag.getBoolean("victimIsPlayer"), dimension, tag.getInt("village"),
                Stage.parse(tag.getString("stage")), tag.getLong("stageAt"), tag.getLong("startedAt"),
                tag.contains("destination") ? NbtUtils.readBlockPos(tag.getCompound("destination")) : null,
                tag.getBoolean("lethal"), tag.getInt("hits"), tag.getString("outcome"),
                tag.getLong("captivityDeadline"), tag.getInt("escortRetries"),
                tag.hasUUID("ransomDemandId") ? tag.getUUID("ransomDemandId") : null,
                tag.getInt("holdReactionTicks"));
    }
}
