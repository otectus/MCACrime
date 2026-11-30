package dev.otectus.mcacrime.npccrime;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Serious NPC crime's persisted half (0.8.0 review F, schema 19). */
class NpcCrimeStoreTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static NpcCrimeEpisode episode(NpcCrimeEpisode.Kind kind, NpcCrimeEpisode.Stage stage, long at) {
        return new NpcCrimeEpisode(UUID.randomUUID(), kind, UUID.randomUUID(), UUID.randomUUID(), false, OVERWORLD,
                7, stage, at, at, kind == NpcCrimeEpisode.Kind.KIDNAP ? new BlockPos(5, 70, -5) : null, false, 0, "");
    }

    @Test
    void everythingRoundTripsAndAnUnknownArchetypeIsKeptVerbatim() {
        NpcCrimeStore store = new NpcCrimeStore(() -> true, () -> { });
        UUID thief = UUID.randomUUID();
        assertTrue(store.setProfile(thief, NpcCrimeStore.Archetype.OPPORTUNIST, "director", 10L));
        NpcCrimeEpisode kidnap = episode(NpcCrimeEpisode.Kind.KIDNAP, NpcCrimeEpisode.Stage.HOLDING, 50L).hit()
                .withOutcome("held");
        assertTrue(store.put(kidnap));
        store.cooldown(kidnap.victim(), 9_000L);
        store.noteStart("minecraft:overworld/7", 50L);
        store.noteCasualty("minecraft:overworld/7", 0L);

        CompoundTag root = new CompoundTag();
        store.save(root);
        CompoundTag future = new CompoundTag();
        UUID arsonist = UUID.randomUUID();
        future.putUUID("villager", arsonist);
        future.putString("archetype", "arsonist");
        future.putString("origin", "director");
        root.getList("npcCrimeProfiles", 10).add(future);

        List<String> quarantined = new ArrayList<>();
        NpcCrimeStore loaded = new NpcCrimeStore(() -> true, () -> { });
        loaded.load(root, (what, tag) -> quarantined.add(what));
        assertTrue(quarantined.isEmpty());
        assertEquals(NpcCrimeStore.Archetype.OPPORTUNIST, loaded.profile(thief).archetype());
        assertNull(loaded.profile(arsonist).archetype(), "a later version's archetype is not guessed at");
        assertEquals("arsonist", loaded.profile(arsonist).raw(), "and it is written back as it was read");
        assertEquals(kidnap, loaded.episode(kidnap.id()));
        assertSame(null, loaded.involving(UUID.randomUUID()));
        assertEquals(kidnap.id(), loaded.involving(kidnap.victim()).id());
        assertTrue(loaded.cooling(kidnap.victim(), 8_999L));
        assertFalse(loaded.cooling(kidnap.victim(), 9_000L));
        assertEquals(50L, loaded.lastStart("minecraft:overworld/7"));
        assertEquals(1, loaded.casualties("minecraft:overworld/7", 0L));
    }

    @Test
    void eachActOfAnEpisodeHasItsOwnStableIncident() {
        NpcCrimeEpisode episode = episode(NpcCrimeEpisode.Kind.ASSAULT, NpcCrimeEpisode.Stage.ACTION, 0L);
        assertEquals(episode.incident("injury"), episode.incident("injury"), "one act commits at most once");
        assertNotEquals(episode.incident("injury"), episode.incident("killing"), "distinct acts are distinct records");
        NpcCrimeEpisode later = episode.to(NpcCrimeEpisode.Stage.FLEEING, 40L).hit();
        assertEquals(episode.incident("injury"), later.incident("injury"), "the id survives every stage change");
    }

    @Test
    void endedEpisodesAndSpentCooldownsArePruned() {
        NpcCrimeStore store = new NpcCrimeStore(() -> true, () -> { });
        NpcCrimeEpisode old = episode(NpcCrimeEpisode.Kind.THEFT, NpcCrimeEpisode.Stage.COMPLETED, 0L);
        NpcCrimeEpisode live = episode(NpcCrimeEpisode.Kind.THEFT, NpcCrimeEpisode.Stage.APPROACHING, 0L);
        store.put(old);
        store.put(live);
        store.cooldown(old.actor(), 10L);
        store.prune(NpcCrimeStore.ENDED_RETENTION_TICKS + 1);
        assertNull(store.episode(old.id()));
        assertEquals(live, store.episode(live.id()), "a live episode is never pruned by age");
        assertFalse(store.cooling(old.actor(), 0L), "a spent cooldown is gone");
    }

    @Test
    void aReadOnlyWorldChangesNothing() {
        AtomicBoolean writable = new AtomicBoolean(false);
        NpcCrimeStore store = new NpcCrimeStore(writable::get, () -> { });
        assertFalse(store.setProfile(UUID.randomUUID(), NpcCrimeStore.Archetype.VIOLENT, "operator", 0L));
        assertFalse(store.put(episode(NpcCrimeEpisode.Kind.ASSAULT, NpcCrimeEpisode.Stage.RESERVED, 0L)));
        assertTrue(store.episodes().isEmpty());
    }

    @Test
    void aMalformedEpisodeIsQuarantined() {
        CompoundTag root = new CompoundTag();
        ListTag episodes = new ListTag();
        episodes.add(new CompoundTag());
        root.put("npcCrimeEpisodes", episodes);
        List<String> quarantined = new ArrayList<>();
        new NpcCrimeStore(() -> true, () -> { }).load(root, (what, tag) -> quarantined.add(what));
        assertEquals(List.of("npc crime episode"), quarantined);
    }
}
