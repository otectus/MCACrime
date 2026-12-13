package dev.otectus.mcacrime.enforcement;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.ai.ArmedResolver;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.util.CrimeDebug;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A guard chasing a criminal villager (spec §"Guards and thief arrests").
 *
 * <p>The chase is non-lethal by default, and that is the whole design. MCA's guard brain kills what
 * it is given as an attack target, so handing it the thief would end every intervention in a corpse —
 * and a dead thief is exactly the outcome the stolen-goods return exists to stop being the best one.
 * A pursued thief is walked down with plain navigation and arrested on contact. {@code
 * setGuardTarget} is reached for only when the thief is armed and {@code guardsUseForceOnArmedThieves}
 * is on, because an armed criminal that cannot be fought is one a guard can never take.
 *
 * <p>Bounded three ways: one pursuit per guard, a re-path every ten ticks rather than every tick, and
 * two independent give-up conditions ({@code guardThiefPursuitTimeoutTicks} and getting further away
 * than {@code guardAggroRadius}). Memory-only — a restart that lost a chase lost a chase.
 */
public final class NpcCriminalPursuit {

    /** How often the guard's path is re-issued. MCA re-paths underneath us on its own schedule. */
    private static final int REPATH_INTERVAL_TICKS = 10;
    /** Squared distance at which the guard has the thief. Two blocks. */
    private static final double ARREST_REACH_SQR = 4.0D;
    private static final double PURSUE_SPEED = 1.15D;

    /** guard id -> what it is chasing. One guard chases one thief. */
    private static final Map<UUID, Pursuit> ACTIVE = new ConcurrentHashMap<>();

    private record Pursuit(UUID thiefId, ResourceLocation dimension, long startedAt, long nextThinkAt,
                           @Nullable ActiveIncidentRegistry.ActiveIncident incident) {

        Pursuit scheduled(long next) {
            return new Pursuit(thiefId, dimension, startedAt, next, incident);
        }
    }

    private NpcCriminalPursuit() {
    }

    /**
     * Puts this guard onto this offender. Idempotent per guard: a guard already chasing somebody is
     * left alone rather than being re-pointed every scan.
     */
    public static void engage(ServerLevel level, LivingEntity guard, ActiveIncidentRegistry.ActiveIncident incident) {
        if (level == null || guard == null || incident == null || !dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard)) {
            return;
        }
        if (guard.getUUID().equals(incident.offenderId())) {
            return; // a guard is not sent after itself
        }
        if (!(level.getEntity(incident.offenderId()) instanceof LivingEntity suspect)
                || !NpcArrestService.arrestableSuspect(level.getServer(), suspect)) return;
        long now = level.getGameTime();
        if (ResponderAssignments.isCommitted(guard.getUUID(),
                dev.otectus.mcacrime.activity.CrimeActivityView.Kind.PURSUIT, now)) {
            return; // in custody, or otherwise owned by something a chase must not interrupt
        }
        Pursuit existing = ACTIVE.get(guard.getUUID());
        if (existing != null && existing.thiefId().equals(incident.offenderId())) {
            return;
        }
        if (existing != null) {
            return; // busy with somebody else; the other guards in range can take this one
        }
        if (ResponderAssignments.isEscorting(level.getServer(), guard.getUUID(), incident.offenderId())) return;
        ActiveIncidentRegistry.ActiveIncident evidence =
                NpcArrestService.observeIntervention(level, guard, incident).orElse(null);
        if (evidence == null) return;
        ACTIVE.put(guard.getUUID(), new Pursuit(incident.offenderId(), level.dimension().location(),
                now, 0L, evidence));
        CrimeDebug.crime("guard {} is pursuing criminal villager {}", guard.getUUID(), incident.offenderId());

        // Detection, not contact, is what saves the victim (spec §"Player mugging interaction"): the
        // moment a guard has the thief in its sights the mugging is over, and the chase that follows is
        // about catching a thief rather than about beating it to the theft.
    }

    /** Engages a guard onto an already-committed, publicly identified reported NPC case (0.9.7). */
    public static boolean engageReported(ServerLevel level, LivingEntity guard, LivingEntity suspect,
                                         dev.otectus.mcacrime.ledger.CrimeRecord charge) {
        if (level == null || guard == null || suspect == null || charge == null
                || !charge.actionable() || !charge.offender().equals(suspect.getUUID())
                || !dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard)
                || guard.getUUID().equals(suspect.getUUID())
                || !NpcArrestService.arrestableSuspect(level.getServer(), suspect)) {
            return false;
        }
        long now = level.getGameTime();
        if (ResponderAssignments.isCommitted(guard.getUUID(),
                dev.otectus.mcacrime.activity.CrimeActivityView.Kind.PURSUIT, now)) {
            return false;
        }
        if (ACTIVE.containsKey(guard.getUUID())
                || ResponderAssignments.isEscorting(level.getServer(), guard.getUUID(), suspect.getUUID())) {
            return false;
        }
        ActiveIncidentRegistry.ActiveIncident incident = new ActiveIncidentRegistry.ActiveIncident(
                charge.id(), charge.offender(), charge.victim(), level.dimension(), charge.timeCommitted(),
                dev.otectus.mcacrime.ledger.CrimeFlag.decode(
                        charge.context().get(dev.otectus.mcacrime.ledger.CrimeFlag.CONTEXT_KEY)),
                ActiveIncidentRegistry.Phase.COMMITTED);
        if (NpcArrestService.admissibleCase(level, guard, incident).isEmpty()) {
            return false;
        }
        ACTIVE.put(guard.getUUID(), new Pursuit(suspect.getUUID(), level.dimension().location(),
                now, 0L, incident));
        CrimeDebug.crime("guard {} is pursuing reported NPC suspect {} on case {}",
                guard.getUUID(), suspect.getUUID(), charge.id());
        return true;
    }

    /** Cancels all active guard pursuits against {@code offender}. */
    public static void cancelFor(@Nullable UUID offender) {
        if (offender == null || ACTIVE.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, Pursuit> entry : List.copyOf(ACTIVE.entrySet())) {
            if (offender.equals(entry.getValue().thiefId())) {
                ACTIVE.remove(entry.getKey());
                lastSeen.remove(entry.getKey());
            }
        }
    }

    /** Whether anybody is already chasing this offender, so a scan does not pile guards onto one thief. */
    public static boolean isPursued(UUID offender) {
        if (offender == null) {
            return false;
        }
        for (Pursuit pursuit : ACTIVE.values()) {
            if (pursuit.thiefId().equals(offender)) {
                return true;
            }
        }
        return false;
    }

    public static int activeCount() {
        return ACTIVE.size();
    }

    public static boolean isAssignedElsewhere(UUID guard, UUID suspect) {
        Pursuit active = ACTIVE.get(guard);
        return active != null && !active.thiefId().equals(suspect);
    }

    /** Drops every chase. Called on server stop so a restart never inherits one. */
    public static void clearAll() {
        ACTIVE.clear();
    }

    /** Advances every chase. One bounded map walk, and nothing at all when nobody is chasing. */
    public static void tick(MinecraftServer server) {
        if (server == null || ACTIVE.isEmpty()) {
            return;
        }
        int timeout = McaCrimeConfig.COMMON.guardThiefPursuitTimeoutTicks.get();
        double leash = McaCrimeConfig.COMMON.guardAggroRadius.get();
        boolean force = McaCrimeConfig.COMMON.guardsUseForceOnArmedThieves.get();

        for (Map.Entry<UUID, Pursuit> entry : List.copyOf(ACTIVE.entrySet())) {
            UUID guardId = entry.getKey();
            Pursuit pursuit = entry.getValue();
            ServerLevel level = levelOf(server, pursuit.dimension());
            if (level == null) {
                ACTIVE.remove(guardId);
                continue;
            }
            if (!(level.getEntity(guardId) instanceof LivingEntity guard) || !guard.isAlive()) {
                ACTIVE.remove(guardId);
                continue;
            }
            if (!dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard)) {
                giveUp(guardId, guard, null, "guard asleep");
                continue;
            }
            if (!(level.getEntity(pursuit.thiefId()) instanceof LivingEntity thief) || !thief.isAlive()) {
                giveUp(guardId, guard, null, "gone");
                continue;
            }
            if (CustodyRegistry.isCaptive(server, pursuit.thiefId())) {
                // Somebody else got there first, or this is a second pass after the arrest.
                giveUp(guardId, guard, thief, "already in custody");
                continue;
            }

            long now = level.getGameTime();
            if (NpcArrestService.admissibleCase(level, guard, pursuit.incident()).isEmpty()) {
                giveUp(guardId, guard, thief, "case no longer actionable");
                continue;
            }
            if (now - pursuit.startedAt() > timeout) {
                giveUp(guardId, guard, thief, "timed out");
                continue;
            }
            double distanceSqr = guard.distanceToSqr(thief);
            if (distanceSqr > leash * leash) {
                giveUp(guardId, guard, thief, "out of range");
                continue;
            }
            // Arrest reach is close contact, which sand never takes away: a blinded guard with their
            // hand on the suspect still makes the arrest (0.7.2 §13.5).
            if (distanceSqr <= ARREST_REACH_SQR
                    && dev.otectus.mcacrime.ai.NpcAwareness.canSeeNow(guard, thief) && !thief.isInvisible()) {
                if (NpcArrestService.arrest(level, thief, guard, pursuit.incident())) {
                    lastSeen.remove(guardId);
                    ACTIVE.remove(guardId);
                    McaCompat.clearGuardTarget(guard, thief);
                } else {
                    giveUp(guardId, guard, thief, "arrest declined");
                }
                continue;
            }
            if (now < pursuit.nextThinkAt()) {
                continue;
            }
            ACTIVE.replace(guardId, pursuit, pursuit.scheduled(now + REPATH_INTERVAL_TICKS));
            // A sanded guard does not get to re-read the suspect's live coordinates every repath.
            // The pursuit is not dropped -- the case and the identity survive -- but the guard walks
            // to where they last actually saw them and keeps walking there (0.7.2 §13.5, SAND-07).
            boolean sighted = dev.otectus.mcacrime.ai.NpcAwareness.canSeeNow(guard, thief);
            if (sighted) {
                lastSeen.put(guardId, thief.position());
                McaCompat.faceEntity(guard, thief);
            }
            net.minecraft.world.phys.Vec3 target = sighted ? thief.position()
                    : lastSeen.getOrDefault(guardId, thief.position());
            McaCompat.moveVillagerTo(guard, target.x, target.y, target.z, PURSUE_SPEED);
            if (sighted && force && ArmedResolver.classify(thief).armed()) {
                McaCompat.setGuardTarget(guard, thief);
            }
        }
    }

    /** Where each pursuing guard last genuinely saw their suspect; only sand ever makes it stale. */
    private static final Map<UUID, net.minecraft.world.phys.Vec3> lastSeen = new java.util.concurrent.ConcurrentHashMap<>();

    private static void giveUp(UUID guardId, LivingEntity guard, @Nullable LivingEntity thief, String why) {
        lastSeen.remove(guardId);
        ACTIVE.remove(guardId);
        McaCompat.clearGuardTarget(guard, thief);
        McaCompat.releaseVillagerControl(guard);
        CrimeDebug.crime("guard {} broke off a pursuit ({})", guardId, why);
    }

    @Nullable
    private static ServerLevel levelOf(MinecraftServer server, ResourceLocation dimension) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
    }
}
