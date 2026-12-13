package dev.otectus.mcacrime.npccrime;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.activity.CrimeActivityRegistry;
import dev.otectus.mcacrime.activity.CrimeActivityView;
import dev.otectus.mcacrime.ai.CrimeNavigation;
import dev.otectus.mcacrime.ai.NpcAwareness;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.detention.DetentionService;
import dev.otectus.mcacrime.enforcement.ActiveIncidentRegistry;
import dev.otectus.mcacrime.incident.IncidentService;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.ledger.CrimeFlag;
import dev.otectus.mcacrime.mug.npc.MuggingThreats;
import dev.otectus.mcacrime.mug.npc.StolenGoodsLedger;
import dev.otectus.mcacrime.mug.npc.TheftExecutor;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Serious NPC crime (0.8.0 review F3/F4): a bounded scheduler and the three activity loops it runs.
 *
 * <h2>Scheduling</h2>
 * Only while the world's effective serious-crime switch is on, and only in loaded villages: one village considered per
 * {@code npccrime.directorIntervalTicks}, on a rotating cursor, never more than
 * {@code npccrime.maxActiveNpcCrimesPerVillage} episodes in it at once and never sooner than
 * {@code npccrime.minTimeBetweenNpcCrimes} after its last. Actor and victim cool down separately. The existing thief
 * mugging loop is untouched and keeps its own switches.
 *
 * <h2>The loops</h2>
 * <ul>
 *   <li>Theft: an opportunist (a profiled villager or a Thief) takes one real stack from an adult villager's own
 *       inventory into its own, recorded in the stolen-goods ledger with the owner's identity, and walks off. Arrest
 *       returns it through the ordinary paths; a villager owner gets it back in their inventory, or in durable
 *       escrow until they can.</li>
 *   <li>Assault: a violent offender walks up, makes a visible threat, and strikes with ordinary attributed melee
 *       damage. Never lethal unless the server switched lethal attacks on and the village is under its daily
 *       casualty limit; otherwise it stops short of killing. The victim may fight back under the self-defence rule.</li>
 *   <li>Kidnapping: a kidnapper restrains its victim (system-issued tape, which returns nothing), holds them in its own
 *       typed custody on an escort tether, and walks them to a nearby holding place, where it waits. Rescue, escape,
 *       the captor's arrest or death, the victim's logout and the captivity limit all end it, once.</li>
 * </ul>
 *
 * <h2>Consequences</h2>
 * Each act commits an ordinary NPC incident (theft, harming a villager, assaulting a player, a killing, a kidnapping)
 * under an id derived from the episode, with live witnesses; guards see an open incident and pursue as they do a
 * mugger. Nobody's Karma or Heat moves, because villagers have neither.
 *
 * <h2>Stopping</h2>
 * Switching serious crime off interrupts every episode cleanly and releases anybody held; cases are kept. An episode
 * found mid-act after a restart ends there, and nothing is replayed.
 */
public final class NpcCrimeDirector {

    private static final String OWNER = "npccrime/NpcCrimeDirector";
    /** How far an actor looks for a victim. */
    static final double VICTIM_RADIUS = 24.0D;
    /** How close the visible threat begins. */
    static final double THREAT_RANGE = 6.0D;
    /** How long the threat is visible before the act. */
    static final long THREAT_TICKS = 40L;
    /** How long an approach may take before it is abandoned. */
    static final long APPROACH_TICKS = 600L;
    /** How long the act may take. */
    static final long ACTION_TICKS = 400L;
    /** How long an offender runs before the episode is over. */
    static final long FLEE_TICKS = 200L;
    /** Blows a violent offender lands before it runs. */
    static final int MAX_HITS = 4;
    static final float BLOW_DAMAGE = 3.0F;

    private static int counter;
    private static int advanceCounter;
    private static int levelCursor;
    private static final java.util.Map<ResourceLocation, Integer> VILLAGE_CURSORS = new java.util.HashMap<>();
    private static int advanceCursor;
    private static long sessionStart = Long.MIN_VALUE;

    private NpcCrimeDirector() {
    }

    static NpcCrimeStore store(MinecraftServer server) {
        return CrimeWorldData.get(server).store(NpcCrimeStore.class);
    }

    // --- the tick ------------------------------------------------------------------------------------------------

    public static void tick(@Nullable MinecraftServer server) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        long now = server.overworld().getGameTime();
        NpcCrimeStore store = store(server);
        if (sessionStart == Long.MIN_VALUE) {
            sessionStart = now;
            recoverAfterRestart(server, store, now);
        }
        boolean on = enabled(server);
        if (++advanceCounter >= 10) {
            advanceCounter = 0;
            if (!on) {
                settleAll(server, store, now, "disabled");
            } else {
                advanceAll(server, store, now);
            }
        }
        if (!on || ++counter < directorInterval()) {
            return;
        }
        counter = 0;
        store.prune(now);
        try {
            schedule(server, store, now);
        } catch (RuntimeException failure) {
            McaCrime.LOGGER.debug("MCA: Crime NPC crime director skipped a pass", failure);
        }
    }

    /** Server stop. */
    public static void reset() {
        sessionStart = Long.MIN_VALUE;
        counter = 0;
        advanceCounter = 0;
        levelCursor = 0;
        VILLAGE_CURSORS.clear();
        advanceCursor = 0;
    }

    static boolean enabled(MinecraftServer server) {
        try {
            return CrimeWorldSettings.resolve(server).seriousNpcCrime() && McaHandles.villageGeometryAvailable();
        } catch (RuntimeException notReady) {
            return false;
        }
    }

    // --- scheduling ------------------------------------------------------------------------------------------------

    static void schedule(MinecraftServer server, NpcCrimeStore store, long now) {
        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        if (levels.isEmpty()) {
            return;
        }
        // 0.9.3: a level without a real village no longer costs the pass. The cursor used to land on one level per
        // pass, so a pack with twenty dimensions (most of them dungeons and pocket worlds) looked at its overworld
        // villages once every twenty passes -- a hidden twentyfold slowdown of every configured rate. Each pass still
        // considers exactly one village; it just finds a level that has one first. Bounded by the level count.
        ServerLevel level = null;
        List<Object> villages = List.of();
        for (int i = 0; i < levels.size() && level == null; i++) {
            ServerLevel candidate = levels.get(Math.floorMod(levelCursor++, levels.size()));
            List<Object> real = new ArrayList<>();
            for (Object village : McaHandles.villagesIn(candidate)) {
                if (McaHandles.isRealVillage(village)) {
                    real.add(village);
                }
            }
            if (!real.isEmpty()) {
                level = candidate;
                villages = real;
            }
        }
        if (level == null) {
            diagnose("-", "no level has a real MCA village");
            return;
        }
        ResourceLocation dimension = level.dimension().location();
        villages.sort(java.util.Comparator.comparingInt(McaHandles::villageIdOf));
        int next = VILLAGE_CURSORS.getOrDefault(dimension, 0);
        Object village = villages.get(Math.floorMod(next, villages.size()));
        VILLAGE_CURSORS.put(dimension, next + 1);
        int villageId = McaHandles.villageIdOf(village);
        String key = dimension + "/" + villageId;
        long active = store.live().stream().filter(e -> e.villageId() == villageId
                && e.dimension().equals(dimension)).count();
        if (active >= maxActive()) {
            diagnose(key, "at its limit of " + maxActive() + " live episode(s)");
            return;
        }
        long lastStart = store.lastStart(key);
        if (!villageCooledDown(now, lastStart, minBetween())) {
            diagnose(key, "cooling down for " + (minBetween() - (now - lastStart)) + " more tick(s)");
            return;
        }
        List<LivingEntity> residents = new ArrayList<>();
        for (Object resident : McaHandles.villageResidents(village, level)) {
            if (resident instanceof LivingEntity living && living.isAlive() && living.level() == level) {
                residents.add(living);
            }
        }
        if (residents.isEmpty()) {
            diagnose(key, "no loaded resident");
            return;
        }
        RandomSource random = level.getRandom();
        assignProfiles(store, residents, now, random);
        List<NpcCrimeEpisode.Kind> kinds = new ArrayList<>();
        if (theftOn()) {
            kinds.add(NpcCrimeEpisode.Kind.THEFT);
        }
        if (violenceOn()) {
            kinds.add(NpcCrimeEpisode.Kind.ASSAULT);
        }
        if (kidnappingOn()) {
            kinds.add(NpcCrimeEpisode.Kind.KIDNAP);
        }
        if (kinds.isEmpty()) {
            diagnose(key, "every episode kind is switched off");
            return;
        }
        // Shuffle the full order so each viable kind has the same chance to be the first viable one.
        shuffle(kinds, random::nextInt);
        List<String> refusals = new ArrayList<>();
        for (NpcCrimeEpisode.Kind kind : kinds) {
            LivingEntity actor = chooseActor(server, store, residents, kind, now, random);
            if (actor == null) {
                refusals.add(kind + ": no eligible offender");
                continue;
            }
            LivingEntity victim = chooseVictim(server, store, level, actor, kind, now);
            if (victim == null) {
                refusals.add(kind + ": no reachable eligible victim");
                continue;
            }
            start(server, store, level, villageId, key, kind, actor, victim, now);
            return;
        }
        diagnose(key, String.join("; ", refusals));
    }

    /**
     * Whether a village may start another episode. Pure.
     *
     * <p>0.9.3: {@link NpcCrimeStore#lastStart} answers {@link Long#MIN_VALUE} for a village that never had one, and
     * {@code now - Long.MIN_VALUE} overflows to a negative number, which is always "too soon". Every village that had
     * never had an episode was therefore cooling down for ever, and with the master switch on no serious NPC crime
     * ever started anywhere. A clock that went backwards (an operator's {@code /time}) no longer locks a village
     * out either.
     */
    static boolean villageCooledDown(long now, long lastStart, long minBetween) {
        if (lastStart == Long.MIN_VALUE || lastStart > now || minBetween <= 0L) {
            return true;
        }
        return now - lastStart >= minBetween;
    }

    /** Fisher–Yates shuffle with the server's existing random source. */
    static void shuffle(List<NpcCrimeEpisode.Kind> kinds, java.util.function.IntUnaryOperator nextInt) {
        for (int i = kinds.size() - 1; i > 0; i--) {
            java.util.Collections.swap(kinds, i, nextInt.applyAsInt(i + 1));
        }
    }

    private static void start(MinecraftServer server, NpcCrimeStore store, ServerLevel level, int villageId, String key,
                              NpcCrimeEpisode.Kind kind, LivingEntity actor, LivingEntity victim, long now) {
        boolean lethal = kind == NpcCrimeEpisode.Kind.ASSAULT && lethalOn()
                && store.casualties(key, now / 24_000L) < maxCasualties();
        long claim = CrimeActivityRegistry.claim(actor.getUUID(), level.dimension().location(),
                CrimeActivityView.Kind.NPC_CRIME, OWNER, now, 200);
        if (claim == CrimeActivityRegistry.REFUSED) {
            diagnose(key, kind + ": the offender's activity claim was refused");
            return;
        }
        NpcCrimeEpisode episode = new NpcCrimeEpisode(UUID.randomUUID(), kind, actor.getUUID(), victim.getUUID(),
                victim instanceof ServerPlayer, level.dimension().location(), villageId,
                NpcCrimeEpisode.Stage.RESERVED, now, now, null, lethal, 0, "");
        if (!store.put(episode)) {
            CrimeActivityRegistry.releaseOwned(actor.getUUID(), CrimeActivityView.Kind.NPC_CRIME, OWNER);
            diagnose(key, kind + ": the episode store refused the write");
            return;
        }
        store.noteStart(key, now);
        store.cooldown(actor.getUUID(), now + actorCooldown());
        store.cooldown(victim.getUUID(), now + victimCooldown());
        dev.otectus.mcacrime.util.CrimeDebug.crime("npc crime episode {} ({}) {} -> {}", episode.id(), kind,
                actor.getUUID(), victim.getUUID());
    }

    /** One opt-in diagnostic line per skipped pass, with the reason (debug.debugLogging). */
    private static void diagnose(String village, String reason) {
        dev.otectus.mcacrime.util.CrimeDebug.crime("npc crime director: village {} skipped: {}", village, reason);
    }

    /** At most one opportunist thief, one violent offender, and one kidnapper per village, chosen among eligible adults, and kept. */
    static void assignProfiles(NpcCrimeStore store, List<LivingEntity> residents, long now, RandomSource random) {
        for (NpcCrimeStore.Archetype archetype : List.of(
                NpcCrimeStore.Archetype.OPPORTUNIST,
                NpcCrimeStore.Archetype.VIOLENT,
                NpcCrimeStore.Archetype.KIDNAPPER)) {
            if (archetype == NpcCrimeStore.Archetype.OPPORTUNIST && !theftOn()
                    || archetype == NpcCrimeStore.Archetype.VIOLENT && !violenceOn()
                    || archetype == NpcCrimeStore.Archetype.KIDNAPPER && !kidnappingOn()) {
                continue;
            }
            boolean present = false;
            List<LivingEntity> eligible = new ArrayList<>();
            for (LivingEntity resident : residents) {
                NpcCrimeStore.Profile profile = store.profile(resident.getUUID());
                if (profile != null && profile.archetype() == archetype) {
                    present = true;
                    break;
                }
                if (profile == null && eligibleOffender(resident)) {
                    eligible.add(resident);
                }
            }
            if (!present && !eligible.isEmpty() && random.nextInt(4) == 0) {
                store.setProfile(eligible.get(random.nextInt(eligible.size())).getUUID(), archetype, "director", now);
            }
        }
    }

    @Nullable
    static LivingEntity chooseActor(MinecraftServer server, NpcCrimeStore store, List<LivingEntity> residents,
                                    NpcCrimeEpisode.Kind kind, long now, RandomSource random) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity resident : residents) {
            if (!eligibleOffender(resident) || store.cooling(resident.getUUID(), now)
                    || store.involving(resident.getUUID()) != null || busy(server, resident)) {
                continue;
            }
            NpcCrimeStore.Profile profile = store.profile(resident.getUUID());
            NpcCrimeStore.Archetype archetype = profile == null ? null : profile.archetype();
            boolean fits = switch (kind) {
                case THEFT -> archetype == NpcCrimeStore.Archetype.OPPORTUNIST
                        || dev.otectus.mcacrime.job.CriminalProfessions.THIEF_ID.equals(
                        McaCompat.getProfessionId(resident).orElse(null));
                case ASSAULT -> archetype == NpcCrimeStore.Archetype.VIOLENT;
                case KIDNAP -> archetype == NpcCrimeStore.Archetype.KIDNAPPER;
            };
            if (fits) {
                out.add(resident);
            }
        }
        return out.isEmpty() ? null : out.get(random.nextInt(out.size()));
    }

    /** An adult MCA villager, not a guard, awake, free and able to walk. */
    static boolean eligibleOffender(LivingEntity entity) {
        return McaCompat.isMcaVillager(entity) && McaCompat.isAdult(entity) && !McaCompat.isGuard(entity)
                && !EntitySelectors.isResponder(entity) && !McaCompat.isVillagerSleeping(entity)
                && NpcAwareness.canNavigate(entity) && entity instanceof Mob;
    }

    /** Held, detained, restrained, or claimed by somebody with authority. */
    static boolean busy(MinecraftServer server, LivingEntity entity) {
        CrimeWorldData data = CrimeWorldData.get(server);
        var physical = data.physicalRestraint(entity.getUUID());
        return data.getCustody(entity.getUUID()) != null || physical != null && physical.restrained()
                || DetentionService.forSubject(data, entity.getUUID()).isPresent()
                || CrimeActivityRegistry.activeFor(entity.getUUID(), entity.level().getGameTime()).isPresent();
    }

    @Nullable
    static LivingEntity chooseVictim(MinecraftServer server, NpcCrimeStore store, ServerLevel level, LivingEntity actor,
                                     NpcCrimeEpisode.Kind kind, long now) {
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        AABB box = actor.getBoundingBox().inflate(VICTIM_RADIUS);
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, box, LivingEntity::isAlive)) {
            if (candidate == actor || store.cooling(candidate.getUUID(), now) || store.involving(candidate.getUUID()) != null
                    || !eligibleVictim(server, candidate, kind)) {
                continue;
            }
            double distance = candidate.distanceToSqr(actor);
            if (distance >= bestDistance) {
                continue;
            }
            Path path = ((Mob) actor).getNavigation().createPath(candidate, 1);
            if (path == null || !path.canReach()) {
                continue;
            }
            best = candidate;
            bestDistance = distance;
        }
        return best;
    }

    static boolean eligibleVictim(MinecraftServer server, LivingEntity candidate, NpcCrimeEpisode.Kind kind) {
        if (candidate instanceof ServerPlayer player) {
            if (player.isCreative() || player.isSpectator() || JailService.isJailed(player) || busy(server, player)) {
                return false;
            }
            return kind == NpcCrimeEpisode.Kind.ASSAULT || kind == NpcCrimeEpisode.Kind.KIDNAP && kidnapPlayersOn();
        }
        if (!McaCompat.isMcaVillager(candidate) || !McaCompat.isAdult(candidate) || McaCompat.isGuard(candidate)
                || EntitySelectors.isResponder(candidate) || busy(server, candidate)) {
            return false;
        }
        if (kind == NpcCrimeEpisode.Kind.THEFT) {
            return McaCompat.villagerInventory(candidate).map(NpcCrimeDirector::hasValuable).orElse(false);
        }
        return true;
    }

    static boolean hasValuable(Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    // --- advancing -----------------------------------------------------------------------------------------------

    static void advanceAll(MinecraftServer server, NpcCrimeStore store, long now) {
        List<NpcCrimeEpisode> live = store.live();
        if (live.isEmpty()) {
            advanceCursor = 0;
            return;
        }
        int start = Math.floorMod(advanceCursor, live.size());
        int count = Math.min(32, live.size());
        advanceCursor = start + count;
        for (int i = 0; i < count; i++) {
            NpcCrimeEpisode episode = live.get((start + i) % live.size());
            try {
                advance(server, store, episode, now);
            } catch (RuntimeException failure) {
                McaCrime.LOGGER.warn("MCA: Crime ended NPC crime episode {} after an error", episode.id(), failure);
                end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "error");
            }
        }
    }

    static void advance(MinecraftServer server, NpcCrimeStore store, NpcCrimeEpisode episode, long now) {
        ServerLevel level = JailService.resolveLevel(server, episode.dimension());
        Entity actorEntity = level == null ? null : level.getEntity(episode.actor());
        Entity victimEntity = level == null ? null : server.getPlayerList().getPlayer(episode.victim()) != null
                ? server.getPlayerList().getPlayer(episode.victim()) : level.getEntity(episode.victim());
        if (!(actorEntity instanceof Mob actor) || !actor.isAlive()) {
            // The offender is gone or dead: whatever they held is let go, once, and the cases stand.
            end(server, store, episode, NpcCrimeEpisode.Stage.RECOVERED, now, "actor_gone");
            return;
        }
        if (!(victimEntity instanceof LivingEntity victim) || victim.level() != level) {
            end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "victim_gone");
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord actorHeld = data.getCustody(actor.getUUID());
        if (actorHeld != null || DetentionService.forSubject(data, actor.getUUID()).isPresent()) {
            // Arrested, detained or held: the law has taken over.
            end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "stopped");
            return;
        }
        CrimeActivityRegistry.claim(actor.getUUID(), level.dimension().location(), CrimeActivityView.Kind.NPC_CRIME,
                OWNER, now, 200);
        switch (episode.stage()) {
            case RESERVED -> {
                walk(actor, victim.blockPosition());
                store.put(episode.to(NpcCrimeEpisode.Stage.APPROACHING, now));
            }
            case APPROACHING -> {
                if (actor.distanceToSqr(victim) <= THREAT_RANGE * THREAT_RANGE && actor.hasLineOfSight(victim)) {
                    threaten(level, episode, actor, victim, now);
                    store.put(episode.to(NpcCrimeEpisode.Stage.THREAT, now));
                } else if (now - episode.stageAt() > APPROACH_TICKS) {
                    end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "no_approach");
                } else if (now % 20L < 10L) {
                    walk(actor, victim.blockPosition());
                }
            }
            case THREAT -> {
                walk(actor, victim.blockPosition());
                if (now - episode.stageAt() >= THREAT_TICKS) {
                    store.put(episode.to(NpcCrimeEpisode.Stage.ACTION, now));
                }
            }
            case ACTION -> act(server, store, level, episode, actor, victim, now);
            case ESCORTING -> escort(server, store, level, episode, actor, victim, now);
            case FLEEING -> {
                if (now - episode.stageAt() >= FLEE_TICKS) {
                    end(server, store, episode, NpcCrimeEpisode.Stage.COMPLETED, now, "");
                }
            }
            case HOLDING -> hold(server, store, level, episode, actor, victim, now);
            default -> {
            }
        }
    }

    /** The visible threat: the victim (a player) is told, nearby players see it, guards may respond. */
    static void threaten(ServerLevel level, NpcCrimeEpisode episode, Mob actor, LivingEntity victim, long now) {
        MuggingThreats.opened(episode.id(), actor.getUUID(), victim.getUUID(), now);
        String act = switch (episode.kind()) {
            case THEFT -> "theft";
            case ASSAULT -> "assault";
            case KIDNAP -> "kidnap";
        };
        ActiveIncidentRegistry.open(new ActiveIncidentRegistry.ActiveIncident(episode.incident(act), actor.getUUID(),
                victim.getUUID(), level.dimension(), now, EnumSet.of(CrimeFlag.NPC_OFFENDER),
                ActiveIncidentRegistry.Phase.THREAT));
        if (episode.kind() == NpcCrimeEpisode.Kind.THEFT) {
            return; // a pickpocket does not announce itself; only the act is visible
        }
        Component warning = Component.translatable("mcacrime.npccrime.threat." + act, actor.getDisplayName(),
                victim.getDisplayName());
        if (victim instanceof ServerPlayer player) {
            player.sendSystemMessage(warning);
        }
        for (ServerPlayer near : level.getEntitiesOfClass(ServerPlayer.class, actor.getBoundingBox().inflate(16.0D))) {
            if (near != victim && near.hasLineOfSight(actor)) {
                near.displayClientMessage(warning, true);
            }
        }
    }

    static void act(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                    LivingEntity victim, long now) {
        if (now - episode.stageAt() > ACTION_TICKS) {
            flee(store, episode, actor, victim, now, "timeout");
            return;
        }
        double reach = episode.kind() == NpcCrimeEpisode.Kind.ASSAULT ? 2.5D : 2.0D;
        if (actor.distanceToSqr(victim) > reach * reach || !actor.hasLineOfSight(victim)) {
            walk(actor, victim.blockPosition());
            if (episode.kind() == NpcCrimeEpisode.Kind.ASSAULT && actor.distanceToSqr(victim) > 144.0D && episode.hits() > 0) {
                flee(store, episode, actor, victim, now, "victim_fled");
            }
            return;
        }
        switch (episode.kind()) {
            case THEFT -> steal(server, store, level, episode, actor, victim, now);
            case ASSAULT -> strike(server, store, level, episode, actor, victim, now);
            case KIDNAP -> seize(server, store, level, episode, actor, victim, now);
        }
    }

    /** One real stack from the villager's own inventory into the thief's. Nothing is invented. */
    static void steal(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                      LivingEntity victim, long now) {
        Container from = McaCompat.villagerInventory(victim).orElse(null);
        Container into = McaCompat.villagerInventory(actor).orElse(null);
        if (from == null || into == null) {
            flee(store, episode, actor, victim, now, "nothing");
            return;
        }
        int slot = valuableSlot(from);
        if (slot < 0) {
            flee(store, episode, actor, victim, now, "nothing");
            return;
        }
        ItemStack taken = from.getItem(slot).copy();
        int room = roomFor(into, taken);
        if (room <= 0) {
            flee(store, episode, actor, victim, now, "full");
            return;
        }
        taken.setCount(Math.min(room, taken.getCount()));
        from.removeItem(slot, taken.getCount());
        insert(into, taken.copy());
        from.setChanged();
        into.setChanged();
        actor.swing(InteractionHand.MAIN_HAND);
        UUID incident = episode.incident("theft");
        CrimeWorldData data = CrimeWorldData.get(server);
        StolenGoodsLedger.record(data, server.registryAccess(), incident, actor.getUUID(), victim.getUUID(),
                new TheftExecutor.TheftResult(taken, 0L), now);
        commit(level, incident, actor, CrimeIds.THEFT, victim);
        ActiveIncidentRegistry.advance(actor.getUUID(), ActiveIncidentRegistry.Phase.COMMITTED);
        flee(store, episode.withOutcome("stole"), actor, victim, now, "");
    }

    static int valuableSlot(Container container) {
        int any = -1;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(Items.EMERALD) || stack.is(Items.GOLD_INGOT) || stack.is(Items.DIAMOND)) {
                return i;
            }
            if (any < 0) {
                any = i;
            }
        }
        return any;
    }

    static int roomFor(Container container, ItemStack stack) {
        int room = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack held = container.getItem(i);
            if (held.isEmpty()) {
                room += stack.getMaxStackSize();
            } else if (ItemStack.isSameItemSameComponents(held, stack)) {
                room += held.getMaxStackSize() - held.getCount();
            }
        }
        return room;
    }

    static void insert(Container container, ItemStack stack) {
        for (int i = 0; i < container.getContainerSize() && !stack.isEmpty(); i++) {
            ItemStack held = container.getItem(i);
            if (!held.isEmpty() && ItemStack.isSameItemSameComponents(held, stack)) {
                int move = Math.min(stack.getCount(), held.getMaxStackSize() - held.getCount());
                held.grow(move);
                stack.shrink(move);
            }
        }
        for (int i = 0; i < container.getContainerSize() && !stack.isEmpty(); i++) {
            if (container.getItem(i).isEmpty()) {
                container.setItem(i, stack.split(stack.getMaxStackSize()));
            }
        }
    }

    /** One blow, every second, attributed to the offender. Stops short of killing unless lethal. */
    static void strike(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                       LivingEntity victim, long now) {
        if (now % 20L >= 10L) {
            return;
        }
        float damage = BLOW_DAMAGE;
        if (!episode.lethal()) {
            damage = Math.min(damage, victim.getHealth() - 1.0F);
            if (damage <= 0.0F) {
                flee(store, episode, actor, victim, now, "spared");
                return;
            }
        }
        actor.swing(InteractionHand.MAIN_HAND);
        var source = level.damageSources().mobAttack(actor);
        boolean landed = episode.lethal() ? victim.hurt(source, damage)
                : NonlethalNpcHit.hurt(victim, source, damage);
        if (!landed) {
            return; // shields, invulnerability, protection: nothing happened, and nothing is charged
        }
        NpcCrimeEpisode next = episode.hit().withOutcome("harmed");
        store.put(next);
        commit(level, episode.incident("assault"), actor,
                victim instanceof ServerPlayer ? CrimeIds.ASSAULT_PLAYER : CrimeIds.HARM_VILLAGER, victim);
        ActiveIncidentRegistry.advance(actor.getUUID(), ActiveIncidentRegistry.Phase.COMMITTED);
        if (!victim.isAlive()) {
            // A confirmed death: the killing is its own act, committed once.
            commit(level, episode.incident("kill"), actor,
                    victim instanceof ServerPlayer ? CrimeIds.MURDER_PLAYER : CrimeIds.KILL_VILLAGER, victim);
            if (!(victim instanceof ServerPlayer)) {
                store.noteCasualty(episode.dimension() + "/" + episode.villageId(), now / 24_000L);
            }
            flee(store, next.withOutcome("killed"), actor, victim, now, "");
            return;
        }
        if (next.hits() >= MAX_HITS) {
            flee(store, next, actor, victim, now, "");
        }
    }

    /** Restrains and takes the victim, then heads for a holding place. */
    static void seize(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                      LivingEntity victim, long now) {
        if (!RestraintService.restrainable(victim)) {
            flee(store, episode, actor, victim, now, "not_restrainable");
            return;
        }
        java.util.Map<RestraintSlot, ResourceLocation> desired = new java.util.LinkedHashMap<>();
        boolean applyHead = victim instanceof ServerPlayer
                && read(() -> McaCrimeConfig.COMMON.npcKidnapApplyHeadTape.get(), true);
        boolean applyLegs = victim instanceof ServerPlayer
                && read(() -> McaCrimeConfig.COMMON.npcKidnapApplyLegTape.get(), false);
        if (applyHead) {
            desired.put(RestraintSlot.HEAD, RestraintDefinitions.DUCK_TAPE_HEAD);
        }
        desired.put(RestraintSlot.ARMS, RestraintDefinitions.DUCK_TAPE_ARMS);
        if (applyLegs) {
            desired.put(RestraintSlot.LEGS, RestraintDefinitions.DUCK_TAPE_LEGS);
        }

        if (CustodyService.captureByNpcQuiet(server, actor, victim) != CaptureCommitResult.CAPTURED) {
            flee(store, episode, actor, victim, now, "held_elsewhere");
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(victim.getUUID());
        if (custody == null) {
            CustodyService.releaseQuiet(server, victim.getUUID(), CustodyReleaseReason.RELEASED_BY_CAPTOR);
            flee(store, episode, actor, victim, now, "custody_missing");
            return;
        }
        List<RestraintSlot> newlyApplied = RestraintService.applySystemIssuedBatchOrRollback(
                victim, desired, true, AppliedRestraint.ApplicationContext.UNLAWFUL, custody.getCustodyId());
        var state = data.physicalRestraint(victim.getUUID());
        if ((newlyApplied.isEmpty() && (state == null || !state.restrained()))
                || state == null || !state.restrained()) {
            RestraintService.rollbackSlots(victim, newlyApplied);
            CustodyService.releaseQuiet(server, victim.getUUID(), CustodyReleaseReason.RELEASED_BY_CAPTOR);
            flee(store, episode, actor, victim, now, "restraint_failed");
            return;
        }
        Optional<dev.otectus.mcacrime.tether.TetherRecord> escortTether = TetherService.escort(actor, victim);
        if (escortTether.isEmpty() || !actor.getUUID().equals(escortTether.get().holder())) {
            RestraintService.rollbackSlots(victim, newlyApplied);
            CustodyService.releaseQuiet(server, victim.getUUID(), CustodyReleaseReason.RELEASED_BY_CAPTOR);
            flee(store, episode, actor, victim, now, "escort_failed");
            return;
        }

        actor.swing(InteractionHand.MAIN_HAND);
        commit(level, episode.incident("kidnap"), actor, CrimeIds.KIDNAP, victim);
        ActiveIncidentRegistry.advance(actor.getUUID(), ActiveIncidentRegistry.Phase.COMMITTED);

        long limit = episode.victimIsPlayer() ? playerCaptivityMax() : villagerCaptivityMax();
        long realCapTicks = Math.max(20L,
                (long) readInt(() -> McaCrimeConfig.COMMON.maxCaptivityRealMinutes.get(), 360) * 1200L);
        long deadline = now + (episode.victimIsPlayer() ? Math.min(limit, realCapTicks) : limit);

        BlockPos hideout = hideout(level, actor, victim).orElse(actor.blockPosition());
        NpcCrimeEpisode updated = episode.withDestination(hideout)
                .withCaptivityDeadline(deadline)
                .withOutcome("held");
        if (actor.blockPosition().distSqr(hideout) > 6.25D) {
            walk(actor, hideout);
            store.put(updated.to(NpcCrimeEpisode.Stage.ESCORTING, now));
        } else {
            McaCompat.holdPosition(actor);
            McaCompat.faceEntity(actor, victim);
            store.put(updated.to(NpcCrimeEpisode.Stage.HOLDING, now));
        }

        if (victim instanceof ServerPlayer player) {
            dev.otectus.mcacrime.network.CrimeNetwork.sendCaptiveStatus(player);
            boolean hasHead = state.occupied(RestraintSlot.HEAD);
            boolean muffled = hasHead && read(() -> McaCrimeConfig.COMMON.headTapeMufflesTextChat.get(), false);
            String key = muffled ? "mcacrime.npccrime.taken.head_muffled"
                    : hasHead ? "mcacrime.npccrime.taken.head"
                    : "mcacrime.npccrime.taken.free_mouth";
            player.sendSystemMessage(Component.translatable(key, actor.getDisplayName()));
        }
    }

    /** A loaded, safe, reachable place 12 to 24 blocks away from where the victim was taken. */
    static Optional<BlockPos> hideout(ServerLevel level, Mob actor, LivingEntity victim) {
        RandomSource random = level.getRandom();
        for (int attempt = 0; attempt < 8; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0D;
            int distance = 12 + random.nextInt(13);
            BlockPos probe = BlockPos.containing(victim.getX() + Math.cos(angle) * distance, victim.getY(),
                    victim.getZ() + Math.sin(angle) * distance);
            if (!level.isLoaded(probe)) {
                continue;
            }
            BlockPos stand = SafeCustodyDestination.validate(level, probe, 4).orElse(null);
            if (stand == null) {
                continue;
            }
            Path path = actor.getNavigation().createPath(stand, 1);
            if (path != null && path.canReach()) {
                return Optional.of(stand);
            }
        }
        return Optional.empty();
    }

    /** Walks the restrained captive to the chosen hideout with bounded stall recovery. */
    static void escort(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                       LivingEntity victim, long now) {
        if (!validateActiveCaptivity(server, store, episode, actor, victim, now)) {
            return;
        }
        BlockPos dest = episode.destination();
        if (dest == null || actor.blockPosition().distSqr(dest) <= 6.25D) {
            McaCompat.stopModNavigation(actor);
            McaCompat.holdPosition(actor);
            McaCompat.faceEntity(actor, victim);
            store.put(episode.withDestination(dest == null ? actor.blockPosition() : dest)
                    .to(NpcCrimeEpisode.Stage.HOLDING, now));
            return;
        }
        long elapsed = now - episode.stageAt();
        if (now % 20L == 0L) {
            dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(actor.getUUID(), now);
            boolean stalled = elapsed >= 100L || actor.getNavigation().isDone()
                    || !actor.getBrain().hasMemoryValue(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET);
            if (!stalled) {
                return;
            }
            Path path = actor.getNavigation().createPath(dest, 1);
            if (path != null && path.canReach() && elapsed < 100L) {
                CrimeNavigation.start(actor, path, dest, 1.05D, McaCompat.isMcaVillager(actor));
                return;
            }
            if (episode.escortRetries() < 2) {
                Optional<BlockPos> alt = alternateHideout(level, actor, victim, dest);
                if (alt.isPresent()) {
                    walk(actor, alt.get());
                    store.put(episode.withDestination(alt.get()).withEscortRetry()
                            .to(NpcCrimeEpisode.Stage.ESCORTING, now));
                    return;
                }
            }
            if (safeHoldSpot(level, actor.blockPosition())) {
                McaCompat.stopModNavigation(actor);
                McaCompat.holdPosition(actor);
                McaCompat.faceEntity(actor, victim);
                store.put(episode.withDestination(actor.blockPosition())
                        .to(NpcCrimeEpisode.Stage.HOLDING, now));
            } else {
                abandonAndFlee(server, store, episode, actor, victim, now, "escort_blocked");
            }
        }
    }

    /** Waits at the holding place, opens a single ransom demand, watches the captive and reacts to interference. */
    static void hold(MinecraftServer server, NpcCrimeStore store, ServerLevel level, NpcCrimeEpisode episode, Mob actor,
                     LivingEntity victim, long now) {
        if (!validateActiveCaptivity(server, store, episode, actor, victim, now)) {
            return;
        }
        if (wasAttackedByHelper(actor, victim, now)) {
            abandonAndFlee(server, store, episode, actor, victim, now, "interrupted");
            return;
        }
        long deadline = effectiveDeadline(episode);
        if (victim instanceof ServerPlayer player
                && episode.ransomDemandId() == null
                && episode.holdReactionTicks() == 0) {
            Optional<dev.otectus.mcacrime.ransom.RansomState> opened = dev.otectus.mcacrime.ransom.RansomService
                    .openNpcDemand(server, episode, actor, player, deadline);
            NpcCrimeEpisode next = episode.withHoldReactionTicks(1);
            if (opened.isPresent()) {
                next = next.withRansomDemand(opened.get().getDemandId());
            } else if (read(() -> McaCrimeConfig.COMMON.enableNpcKidnapRansom.get(), true)) {
                next = next.withCaptivityDeadline(Math.min(deadline, now + 400L));
            }
            store.put(next);
            episode = next;
        }
        if (episode.ransomDemandId() != null) {
            var demand = CrimeWorldData.get(server).getRansomForVictim(victim.getUUID());
            if (demand == null || !episode.ransomDemandId().equals(demand.getDemandId())
                    || demand.getStatus() == dev.otectus.mcacrime.ransom.RansomStatus.DECLINED
                    || demand.getStatus() == dev.otectus.mcacrime.ransom.RansomStatus.EXPIRED) {
                abandonAndFlee(server, store, episode, actor, victim, now, "demand_failed");
                return;
            }
        }
        if (episode.destination() != null && actor.blockPosition().distSqr(episode.destination()) > 9.0D) {
            if (now % 20L == 0L) {
                walk(actor, episode.destination());
            }
        } else if (now % 10L == 0L) {
            dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(actor.getUUID(), now);
            McaCompat.holdPosition(actor);
            McaCompat.faceEntity(actor, victim);
        }
    }

    static boolean isPreemptedByOtherActivity(@Nullable CrimeActivityView claim) {
        return claim != null && !(claim.kind() == CrimeActivityView.Kind.NPC_CRIME && OWNER.equals(claim.owner()));
    }

    private static boolean captorPreemptedOrDetained(MinecraftServer server, Mob actor, long now) {
        CrimeWorldData data = CrimeWorldData.get(server);
        var physical = data.physicalRestraint(actor.getUUID());
        if (data.getCustody(actor.getUUID()) != null
                || (physical != null && physical.restrained())
                || DetentionService.forSubject(data, actor.getUUID()).isPresent()) {
            return true;
        }
        return CrimeActivityRegistry.activeFor(actor.getUUID(), now)
                .map(NpcCrimeDirector::isPreemptedByOtherActivity)
                .orElse(false);
    }

    private static boolean validateActiveCaptivity(MinecraftServer server, NpcCrimeStore store, NpcCrimeEpisode episode,
                                                   Mob actor, LivingEntity victim, long now) {
        if (!victim.isAlive()) {
            end(server, store, episode, NpcCrimeEpisode.Stage.RECOVERED, now, "victim_dead");
            return false;
        }
        if (!kidnappingOn() || (episode.victimIsPlayer() && !kidnapPlayersOn())) {
            end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "disabled");
            return false;
        }
        if (captorPreemptedOrDetained(server, actor, now)) {
            end(server, store, episode, NpcCrimeEpisode.Stage.RECOVERED, now, "captor_arrested");
            return false;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(victim.getUUID());
        if (custody == null || custody.getOwner().type() != CustodyOwnerType.NPC_CAPTOR
                || !custody.getOwner().ownerUuid().map(actor.getUUID()::equals).orElse(false)) {
            end(server, store, episode, NpcCrimeEpisode.Stage.COMPLETED, now, "freed");
            return false;
        }
        if (now >= effectiveDeadline(episode)) {
            end(server, store, episode, NpcCrimeEpisode.Stage.COMPLETED, now, "limit");
            return false;
        }
        var state = data.physicalRestraint(victim.getUUID());
        if (state == null || !state.restrained()) {
            end(server, store, episode, NpcCrimeEpisode.Stage.COMPLETED, now, "escaped");
            return false;
        }
        Optional<dev.otectus.mcacrime.tether.TetherRecord> tether = TetherService.active(data, victim.getUUID());
        boolean escortHeld = tether.isPresent()
                && tether.get().kind() == dev.otectus.mcacrime.tether.TetherKind.ESCORT
                && actor.getUUID().equals(tether.get().holder());
        if (!escortHeld) {
            if (actor.distanceToSqr(victim) > 256.0D || TetherService.escort(actor, victim).isEmpty()) {
                end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "escort_lost");
                return false;
            }
        }
        return true;
    }

    private static long effectiveDeadline(NpcCrimeEpisode episode) {
        if (episode.captivityDeadline() > 0L) {
            return episode.captivityDeadline();
        }
        long limit = episode.victimIsPlayer() ? playerCaptivityMax() : villagerCaptivityMax();
        return episode.startedAt() + limit;
    }

    private static boolean wasAttackedByHelper(Mob actor, LivingEntity victim, long now) {
        LivingEntity attacker = actor.getLastHurtByMob();
        return attacker != null && attacker != victim && !attacker.getUUID().equals(actor.getUUID())
                && (actor.tickCount - actor.getLastHurtByMobTimestamp()) <= 30
                && attacker.distanceToSqr(actor) <= 64.0D;
    }

    private static void abandonAndFlee(MinecraftServer server, NpcCrimeStore store, NpcCrimeEpisode episode,
                                       Mob actor, LivingEntity victim, long now, String reason) {
        dev.otectus.mcacrime.ransom.RansomService.cancelNpcEpisodeDemand(server, episode.id(), reason, now);
        CustodyRecord custody = CrimeWorldData.get(server).getCustody(victim.getUUID());
        if (custody != null && custody.getOwner().type() == CustodyOwnerType.NPC_CAPTOR
                && custody.getOwner().ownerUuid().map(actor.getUUID()::equals).orElse(false)) {
            CustodyService.releaseQuiet(server, victim.getUUID(), CustodyReleaseReason.RELEASED_BY_CAPTOR);
            TetherService.endEscort(server, victim.getUUID(), TetherService.DetachReason.ADMINISTRATIVE);
            if (victim instanceof ServerPlayer player) {
                dev.otectus.mcacrime.network.CrimeNetwork.sendCaptiveStatus(player);
                player.sendSystemMessage(Component.translatable("mcacrime.npccrime.released"));
            }
        }
        flee(store, episode, actor, victim, now, reason);
    }

    private static Optional<BlockPos> alternateHideout(ServerLevel level, Mob actor, LivingEntity victim, BlockPos avoid) {
        int[][] offsets = {
                {10, 0}, {-10, 0}, {0, 10}, {0, -10},
                {12, 8}, {-12, 8}, {12, -8}, {-12, -8},
                {14, 0}, {0, 14}, {-14, 0}, {0, -14}
        };
        BlockPos origin = actor.blockPosition();
        for (int[] off : offsets) {
            BlockPos probeXZ = origin.offset(off[0], 0, off[1]);
            if (!level.isLoaded(probeXZ)) {
                continue;
            }
            for (int dy = 3; dy >= -3; dy--) {
                BlockPos candidate = probeXZ.offset(0, dy, 0);
                if (candidate.distSqr(avoid) < 16.0D || !safeHoldSpot(level, candidate)) {
                    continue;
                }
                Path path = actor.getNavigation().createPath(candidate, 1);
                if (path != null && path.canReach()) {
                    return Optional.of(candidate);
                }
            }
        }
        return Optional.empty();
    }

    private static boolean safeHoldSpot(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos) || !level.isLoaded(pos.below())) {
            return false;
        }
        var feet = level.getBlockState(pos);
        var head = level.getBlockState(pos.above());
        var floor = level.getBlockState(pos.below());
        return !floor.getCollisionShape(level, pos.below()).isEmpty()
                && floor.getFluidState().isEmpty()
                && feet.getCollisionShape(level, pos).isEmpty()
                && feet.getFluidState().isEmpty()
                && head.getCollisionShape(level, pos.above()).isEmpty();
    }

    static void flee(NpcCrimeStore store, NpcCrimeEpisode episode, Mob actor, LivingEntity victim, long now,
                     String reason) {
        Vec3 away = actor.position().subtract(victim.position());
        away = new Vec3(away.x, 0.0D, away.z);
        if (away.lengthSqr() < 1.0E-4D) {
            away = new Vec3(1.0D, 0.0D, 0.0D);
        }
        BlockPos rawTarget = BlockPos.containing(actor.position().add(away.normalize().scale(16.0D)));
        BlockPos target = actor.level() instanceof ServerLevel sl
                ? SafeCustodyDestination.validate(sl, rawTarget, 4).orElse(rawTarget)
                : rawTarget;
        walk(actor, target);
        NpcCrimeEpisode next = reason.isEmpty() ? episode : episode.withOutcome(reason);
        store.put(next.to(NpcCrimeEpisode.Stage.FLEEING, now));
    }

    /**
     * Guard intervention against an in-progress {@link NpcCrimeEpisode.Stage#THREAT} episode.
     * Records a caught-in-act case and interrupts the episode so guards stop serious NPC crimes before they land.
     */
    public static Optional<ActiveIncidentRegistry.ActiveIncident> observeIntervention(
            ServerLevel level, LivingEntity guard, ActiveIncidentRegistry.ActiveIncident incident) {
        if (level == null || guard == null || incident == null || !ServerMutationGate.allows(level.getServer())) {
            return Optional.empty();
        }
        ActiveIncidentRegistry.ActiveIncident current = ActiveIncidentRegistry.get(incident.offenderId()).orElse(null);
        if (current == null || current.phase() != ActiveIncidentRegistry.Phase.THREAT
                || !current.incidentId().equals(incident.incidentId())) {
            return Optional.empty();
        }
        MinecraftServer server = level.getServer();
        NpcCrimeStore store = store(server);
        NpcCrimeEpisode episode = store.involving(incident.offenderId());
        if (episode == null || episode.stage() != NpcCrimeEpisode.Stage.THREAT) {
            return Optional.empty();
        }
        String act = switch (episode.kind()) {
            case THEFT -> "theft";
            case ASSAULT -> "assault";
            case KIDNAP -> "kidnap";
        };
        if (!episode.incident(act).equals(incident.incidentId())) {
            return Optional.empty();
        }
        if (!(level.getEntity(episode.actor()) instanceof Mob actor) || !actor.isAlive() || actor.isInvisible()
                || !(level.getEntity(episode.victim()) instanceof LivingEntity victim) || !victim.isAlive()) {
            return Optional.empty();
        }
        double radius = McaCrimeConfig.COMMON.guardThiefResponseRadius.get();
        if (actor.level() != level || !guard.hasLineOfSight(actor)
                || guard.distanceToSqr(actor) > radius * radius) {
            return Optional.empty();
        }
        ResourceLocation crimeId = switch (episode.kind()) {
            case THEFT -> CrimeIds.ATTEMPTED_MUGGING;
            case ASSAULT -> victim instanceof ServerPlayer ? CrimeIds.ASSAULT_PLAYER : CrimeIds.HARM_VILLAGER;
            case KIDNAP -> CrimeIds.KIDNAP;
        };
        long now = level.getGameTime();
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.recordById(incident.incidentId()).isEmpty()) {
            IncidentService.commitNpcSnapshot(level, incident.incidentId(), actor.getUUID(), victim.getUUID(),
                    crimeId, level.dimension().location(), actor.blockPosition(), now,
                    dev.otectus.mcacrime.memory.ReportService.jurisdictionOf(level, guard),
                    Set.of(guard.getUUID()), "npc_guard_intervention",
                    java.util.EnumSet.of(CrimeFlag.NPC_OFFENDER, CrimeFlag.CAUGHT_IN_ACT));
        }
        end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, "guard_intervention");
        return data.recordById(incident.incidentId())
                .map(record -> new ActiveIncidentRegistry.ActiveIncident(record.id(), record.offender(),
                        record.victim(), level.dimension(), record.timeCommitted(),
                        CrimeFlag.decode(record.context().get(CrimeFlag.CONTEXT_KEY)),
                        ActiveIncidentRegistry.Phase.COMMITTED));
    }

    /** Ends an episode once: threats closed, a held victim released, the offender's claim given back. */
    static void end(MinecraftServer server, NpcCrimeStore store, NpcCrimeEpisode episode, NpcCrimeEpisode.Stage stage,
                    long now, String reason) {
        MuggingThreats.closed(episode.id(), episode.actor(), episode.victim(), now);
        ActiveIncidentRegistry.get(episode.actor()).ifPresent(open -> {
            if (open.victimId().equals(episode.victim())) {
                ActiveIncidentRegistry.close(episode.actor());
            }
        });
        dev.otectus.mcacrime.ransom.RansomService.cancelNpcEpisodeDemand(server, episode.id(), reason, now);
        CustodyRecord custody = CrimeWorldData.get(server).getCustody(episode.victim());
        if (custody != null && custody.getOwner().type() == CustodyOwnerType.NPC_CAPTOR
                && custody.getOwner().ownerUuid().map(episode.actor()::equals).orElse(false)) {
            CustodyService.releaseQuiet(server, episode.victim(), stage == NpcCrimeEpisode.Stage.RECOVERED
                    ? CustodyReleaseReason.CAPTOR_GONE : CustodyReleaseReason.RELEASED_BY_CAPTOR);
            TetherService.endEscort(server, episode.victim(), TetherService.DetachReason.ADMINISTRATIVE);
            ServerPlayer player = server.getPlayerList().getPlayer(episode.victim());
            if (player != null) {
                dev.otectus.mcacrime.network.CrimeNetwork.sendCaptiveStatus(player);
                player.sendSystemMessage(Component.translatable("mcacrime.npccrime.released"));
            }
        }
        CrimeActivityRegistry.releaseOwned(episode.actor(), CrimeActivityView.Kind.NPC_CRIME, OWNER);
        NpcCrimeEpisode ended = reason.isEmpty() ? episode : episode.withOutcome(reason);
        store.put(ended.to(stage, now));
        dev.otectus.mcacrime.util.CrimeDebug.crime("npc crime episode {} ({}) ended {} ({})", episode.id(),
                episode.kind(), stage, ended.outcome());
    }

    /** Switching serious crime off: every live episode ends, cleanly, and anybody held is let go. */
    static void settleAll(MinecraftServer server, NpcCrimeStore store, long now, String reason) {
        for (NpcCrimeEpisode episode : store.live()) {
            end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, now, reason);
        }
    }

    /** After a restart nothing is replayed: every episode that was running ends, and its captive is freed. */
    static void recoverAfterRestart(MinecraftServer server, NpcCrimeStore store, long now) {
        for (NpcCrimeEpisode episode : store.live()) {
            end(server, store, episode, NpcCrimeEpisode.Stage.RECOVERED, now, "restart");
        }
    }

    /** A player victim logged out: their captivity ends at once. Never held while away. */
    public static void onLogout(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        NpcCrimeStore store = store(server);
        NpcCrimeEpisode episode = store.involving(player.getUUID());
        if (episode != null) {
            end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, server.overworld().getGameTime(), "logout");
        }
    }

    static void commit(ServerLevel level, UUID incident, LivingEntity offender, ResourceLocation crime, LivingEntity victim) {
        IncidentService.commitNpc(incident, offender, crime, victim, level, "npc_episode",
                Set.of(CrimeFlag.NPC_OFFENDER));
    }

    static void walk(Mob actor, BlockPos to) {
        Path path = actor.getNavigation().createPath(to, 1);
        if (path != null) {
            CrimeNavigation.start(actor, path, to, 1.0D, McaCompat.isMcaVillager(actor));
        }
    }

    // --- operator ------------------------------------------------------------------------------------------------

    /** Sets or clears one villager's profile. */
    public static boolean setProfile(MinecraftServer server, UUID villager, @Nullable NpcCrimeStore.Archetype archetype) {
        return store(server).setProfile(villager, archetype, "operator", server.overworld().getGameTime());
    }

    /** Ends one episode by id prefix, cleanly. */
    public static boolean stop(MinecraftServer server, String idPrefix) {
        NpcCrimeStore store = store(server);
        for (NpcCrimeEpisode episode : store.live()) {
            if (episode.id().toString().startsWith(idPrefix)) {
                end(server, store, episode, NpcCrimeEpisode.Stage.INTERRUPTED, server.overworld().getGameTime(),
                        "operator");
                return true;
            }
        }
        return false;
    }

    // --- settings ------------------------------------------------------------------------------------------------

    static boolean theftOn() {
        return read(() -> McaCrimeConfig.COMMON.npcCrimeTheft.get(), true);
    }

    static boolean violenceOn() {
        return read(() -> McaCrimeConfig.COMMON.npcCrimeViolence.get(), true);
    }

    static boolean kidnappingOn() {
        return read(() -> McaCrimeConfig.COMMON.npcCrimeKidnapping.get(), true);
    }

    static boolean lethalOn() {
        return read(() -> McaCrimeConfig.COMMON.npcLethalAttacks.get(), false);
    }

    static boolean kidnapPlayersOn() {
        return read(() -> McaCrimeConfig.COMMON.npcKidnapPlayers.get(), false);
    }

    static int maxActive() {
        return readInt(() -> McaCrimeConfig.COMMON.maxActiveNpcCrimesPerVillage.get(), 2);
    }

    static long minBetween() {
        return readInt(() -> McaCrimeConfig.COMMON.minTimeBetweenNpcCrimes.get(), 6000);
    }

    static int directorInterval() {
        return Math.max(20, readInt(() -> McaCrimeConfig.COMMON.npcCrimeDirectorIntervalTicks.get(), 200));
    }

    static long actorCooldown() {
        return readInt(() -> McaCrimeConfig.COMMON.npcCrimeActorCooldownTicks.get(), 12000);
    }

    static long victimCooldown() {
        return readInt(() -> McaCrimeConfig.COMMON.npcCrimeVictimCooldownTicks.get(), 24000);
    }

    static int maxCasualties() {
        return readInt(() -> McaCrimeConfig.COMMON.npcCrimeMaxCasualtiesPerDay.get(), 1);
    }

    static long playerCaptivityMax() {
        return readInt(() -> McaCrimeConfig.COMMON.npcPlayerCaptivityMaxTicks.get(), 6000);
    }

    static long villagerCaptivityMax() {
        return readInt(() -> McaCrimeConfig.COMMON.npcVillagerCaptivityMaxTicks.get(), 24000);
    }

    private static boolean read(java.util.function.Supplier<Boolean> value, boolean fallback) {
        try {
            Boolean read = value.get();
            return read == null ? fallback : read;
        } catch (IllegalStateException notLoaded) {
            return fallback;
        }
    }

    private static int readInt(java.util.function.Supplier<Integer> value, int fallback) {
        try {
            Integer read = value.get();
            return read == null ? fallback : read;
        } catch (IllegalStateException notLoaded) {
            return fallback;
        }
    }

    /** For diagnostics. */
    public static OptionalInt activeEpisodes(MinecraftServer server) {
        return OptionalInt.of(store(server).live().size());
    }
}
