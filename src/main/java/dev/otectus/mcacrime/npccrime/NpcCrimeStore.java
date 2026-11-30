package dev.otectus.mcacrime.npccrime;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The persisted half of serious NPC crime (0.8.0 review F, world schema 19): hidden behaviour profiles, episodes
 * (live ones and the recently ended, kept for cooldowns and history), per-subject cooldown deadlines and per-village
 * scheduling memory. Hosted by {@code CrimeWorldData}; bounded; read-only whenever the world data is.
 *
 * <p>A profile is a hidden propensity, never a conviction: nothing shows it to a player, an officer or a guard, and
 * it gives nobody any licence. A profile whose archetype a later version does not know is kept as it was written.
 */
public final class NpcCrimeStore {

    /** A villager's hidden propensity. */
    public enum Archetype {
        OPPORTUNIST, VIOLENT, KIDNAPPER;

        @Nullable
        public static Archetype parse(@Nullable String raw) {
            if (raw != null) {
                for (Archetype archetype : values()) {
                    if (archetype.name().equalsIgnoreCase(raw.trim())) {
                        return archetype;
                    }
                }
            }
            return null;
        }
    }

    /**
     * One villager's profile.
     *
     * @param raw    the archetype as stored, kept verbatim even when this version does not know it
     * @param origin {@code director} or {@code operator}
     */
    public record Profile(UUID villager, String raw, String origin, long assignedAt) {
        @Nullable
        public Archetype archetype() {
            return Archetype.parse(raw);
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("villager", villager);
            tag.putString("archetype", raw);
            tag.putString("origin", origin);
            tag.putLong("at", assignedAt);
            return tag;
        }

        @Nullable
        static Profile load(CompoundTag tag) {
            return tag.hasUUID("villager") ? new Profile(tag.getUUID("villager"), tag.getString("archetype"),
                    tag.getString("origin"), tag.getLong("at")) : null;
        }
    }

    public static final int MAX_PROFILES = 2048;
    public static final int MAX_EPISODES = 2048;
    public static final int MAX_COOLDOWNS = 8192;
    /** How long an ended episode is kept: three in-game days. */
    public static final long ENDED_RETENTION_TICKS = 72_000L;

    private final BooleanSupplier writable;
    private final Runnable dirty;
    private final Map<UUID, Profile> profiles = new LinkedHashMap<>();
    private final Map<UUID, NpcCrimeEpisode> episodes = new LinkedHashMap<>();
    /** Subject (actor or victim) to the game time before which it may not be chosen again. */
    private final Map<UUID, Long> cooldowns = new LinkedHashMap<>();
    /** Village key to the game time its last episode started. */
    private final Map<String, Long> lastStart = new LinkedHashMap<>();
    /** "villageKey#day" to the villagers killed by serious NPC crime that day. */
    private final Map<String, Integer> casualties = new LinkedHashMap<>();

    public NpcCrimeStore(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    private boolean write() {
        if (!writable.getAsBoolean()) {
            return false;
        }
        dirty.run();
        return true;
    }

    // --- profiles ------------------------------------------------------------------------------------------------

    @Nullable
    public Profile profile(@Nullable UUID villager) {
        return villager == null ? null : profiles.get(villager);
    }

    public List<Profile> profiles() {
        return new ArrayList<>(profiles.values());
    }

    public boolean setProfile(UUID villager, @Nullable Archetype archetype, String origin, long now) {
        if (villager == null || !write()) {
            return false;
        }
        if (archetype == null) {
            profiles.remove(villager);
            return true;
        }
        if (!profiles.containsKey(villager) && profiles.size() >= MAX_PROFILES) {
            return false;
        }
        profiles.put(villager, new Profile(villager, archetype.name().toLowerCase(Locale.ROOT), origin, now));
        return true;
    }

    // --- episodes ------------------------------------------------------------------------------------------------

    public List<NpcCrimeEpisode> episodes() {
        return new ArrayList<>(episodes.values());
    }

    @Nullable
    public NpcCrimeEpisode episode(@Nullable UUID id) {
        return id == null ? null : episodes.get(id);
    }

    public List<NpcCrimeEpisode> live() {
        List<NpcCrimeEpisode> out = new ArrayList<>();
        for (NpcCrimeEpisode episode : episodes.values()) {
            if (episode.live()) {
                out.add(episode);
            }
        }
        return out;
    }

    /** The live episode {@code subject} takes part in, as actor or victim. */
    @Nullable
    public NpcCrimeEpisode involving(@Nullable UUID subject) {
        if (subject == null) {
            return null;
        }
        for (NpcCrimeEpisode episode : episodes.values()) {
            if (episode.live() && (episode.actor().equals(subject) || episode.victim().equals(subject))) {
                return episode;
            }
        }
        return null;
    }

    public boolean put(NpcCrimeEpisode episode) {
        if (episode == null || !episodes.containsKey(episode.id()) && episodes.size() >= MAX_EPISODES || !write()) {
            return false;
        }
        episodes.put(episode.id(), episode);
        return true;
    }

    public void prune(long now) {
        List<UUID> stale = new ArrayList<>();
        episodes.forEach((id, episode) -> {
            if (episode.stage().ended() && now - episode.stageAt() > ENDED_RETENTION_TICKS) {
                stale.add(id);
            }
        });
        List<UUID> cooled = new ArrayList<>();
        cooldowns.forEach((id, until) -> {
            if (until <= now) {
                cooled.add(id);
            }
        });
        if ((!stale.isEmpty() || !cooled.isEmpty()) && write()) {
            stale.forEach(episodes::remove);
            cooled.forEach(cooldowns::remove);
        }
    }

    // --- scheduling memory -----------------------------------------------------------------------------------------

    public boolean cooling(UUID subject, long now) {
        Long until = cooldowns.get(subject);
        return until != null && now < until;
    }

    public void cooldown(UUID subject, long until) {
        if (subject == null || !write()) {
            return;
        }
        if (cooldowns.size() >= MAX_COOLDOWNS && !cooldowns.containsKey(subject)) {
            cooldowns.remove(cooldowns.keySet().iterator().next());
        }
        cooldowns.merge(subject, until, Math::max);
    }

    public long lastStart(String villageKey) {
        Long at = lastStart.get(villageKey);
        return at == null ? Long.MIN_VALUE : at;
    }

    public void noteStart(String villageKey, long now) {
        if (write()) {
            if (lastStart.size() >= MAX_COOLDOWNS && !lastStart.containsKey(villageKey)) {
                lastStart.remove(lastStart.keySet().iterator().next());
            }
            lastStart.put(villageKey, now);
        }
    }

    public int casualties(String villageKey, long day) {
        return casualties.getOrDefault(villageKey + "#" + day, 0);
    }

    public void noteCasualty(String villageKey, long day) {
        if (write()) {
            if (casualties.size() >= MAX_COOLDOWNS) {
                casualties.remove(casualties.keySet().iterator().next());
            }
            casualties.merge(villageKey + "#" + day, 1, Integer::sum);
        }
    }

    // --- persistence --------------------------------------------------------------------------------------------------

    public void save(CompoundTag root) {
        ListTag profileList = new ListTag();
        profiles.values().forEach(p -> profileList.add(p.save()));
        root.put("npcCrimeProfiles", profileList);
        ListTag episodeList = new ListTag();
        episodes.values().forEach(e -> episodeList.add(e.save()));
        root.put("npcCrimeEpisodes", episodeList);
        CompoundTag cooldownTag = new CompoundTag();
        cooldowns.forEach((id, until) -> cooldownTag.putLong(id.toString(), until));
        root.put("npcCrimeCooldowns", cooldownTag);
        CompoundTag startTag = new CompoundTag();
        lastStart.forEach(startTag::putLong);
        root.put("npcCrimeVillageStarts", startTag);
        CompoundTag casualtyTag = new CompoundTag();
        casualties.forEach(casualtyTag::putInt);
        root.put("npcCrimeCasualties", casualtyTag);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        profiles.clear();
        episodes.clear();
        cooldowns.clear();
        lastStart.clear();
        casualties.clear();
        ListTag profileList = root.getList("npcCrimeProfiles", Tag.TAG_COMPOUND);
        for (int i = 0; i < profileList.size(); i++) {
            Profile profile = Profile.load(profileList.getCompound(i));
            if (profile == null || profiles.size() >= MAX_PROFILES) {
                quarantine.accept("npc crime profile", profileList.getCompound(i));
            } else {
                profiles.put(profile.villager(), profile);
            }
        }
        ListTag episodeList = root.getList("npcCrimeEpisodes", Tag.TAG_COMPOUND);
        for (int i = 0; i < episodeList.size(); i++) {
            NpcCrimeEpisode episode = NpcCrimeEpisode.load(episodeList.getCompound(i));
            if (episode == null || episodes.size() >= MAX_EPISODES) {
                quarantine.accept("npc crime episode", episodeList.getCompound(i));
            } else {
                episodes.put(episode.id(), episode);
            }
        }
        CompoundTag cooldownTag = root.getCompound("npcCrimeCooldowns");
        for (String key : cooldownTag.getAllKeys()) {
            try {
                cooldowns.put(UUID.fromString(key), cooldownTag.getLong(key));
            } catch (IllegalArgumentException malformed) {
                // a cooldown keyed by something that is not a UUID is not worth keeping
            }
        }
        CompoundTag startTag = root.getCompound("npcCrimeVillageStarts");
        startTag.getAllKeys().forEach(key -> lastStart.put(key, startTag.getLong(key)));
        CompoundTag casualtyTag = root.getCompound("npcCrimeCasualties");
        casualtyTag.getAllKeys().forEach(key -> casualties.put(key, casualtyTag.getInt(key)));
    }
}
