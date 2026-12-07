package dev.otectus.mcacrime.enforcement;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.ai.CrimeNavigation;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.jail.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * Routes the escort to a reachable intake stand; only the prisoner is moved through the bars.
 *
 * <p>0.9.3: an intake stand for a permanent cell is outside its door, never the cell's own standing place behind an
 * iron door no guard can open; a reachable stand is preferred to a partial path toward an unreachable one; the
 * prisoner walks after the guard (through doorways and round corners the tether's straight pull cannot take them);
 * and arrival accepts the prisoner anywhere inside the slack the guard already waits for. Before this a guard could
 * stand at the cell with its prisoner one block too far behind, or shuttle between two partial paths outside an iron
 * door, until the escort timeout teleported the prisoner in.
 */
public final class JailEscortNavigation {
    private static final Map<UUID, Route> ROUTES = new HashMap<>();
    /** A prisoner closer than this to the guard is not given a walk order; the guard is right there. */
    static final double FOLLOW_GAP = 2.5D;
    /** How many fully reachable intake stands one re-plan may try before falling back to a partial path. */
    static final int REACHABLE_PROBES = 6;
    public record Progress(boolean arrived, boolean stuck) { }
    private static final class Route {
        UUID guard;
        JailAnchor jail;
        BlockPos target;
        BlockPos segment;
        Vec3 guardPosition;
        Vec3 prisonerPosition;
        int idleScans;
        int candidateOffset;
        long nextNavigation;
        long nextFollow;
        /** Scans the guard has spent at its intake stand without its prisoner coming up. */
        int waitingScans;
        /** True while the guard walks a partial path toward {@link #target}, which it cannot reach yet. */
        boolean partial;
    }
    private JailEscortNavigation() { }

    /** Following a detour is progress even when it temporarily leads away from the cell. */
    public static int idleScans(double guardMovedSqr, double prisonerMovedSqr, int previous) {
        return guardMovedSqr >= 0.04D || prisonerMovedSqr >= 0.04D ? 0 : Math.max(0, previous) + 1;
    }

    public static boolean usefulSegment(double startDistanceSqr, double endDistanceSqr, int nodes) {
        return nodes > 1 && endDistanceSqr + 1D < startDistanceSqr;
    }

    /**
     * How far behind the guard a prisoner may be when the guard stops to wait for them: one block past the leash,
     * and short of the tether's breaking length.
     */
    public static double waitDistance(double leash, double tether) {
        return Math.max(1D, Math.min(leash + 1D, tether - 1D));
    }

    /**
     * Arrival: the guard is on its intake stand and the prisoner is within the slack the guard waits for.
     *
     * <p>Pure, so the dead band that stranded escorts in 0.9.0 to 0.9.2 is pinned: arrival used to demand the prisoner
     * within four blocks while the leash only pulls beyond five, so a prisoner trailing four and a half blocks behind
     * was neither close enough to arrive nor far enough to be pulled.
     */
    public static boolean arrived(double guardToTargetSqr, double prisonerToGuardSqr, double waitDistance) {
        return guardToTargetSqr <= 2.25D && prisonerToGuardSqr <= waitDistance * waitDistance;
    }

    /**
     * Whether a guard waiting at the intake stand has waited long enough for its prisoner. The pair are already at the
     * jail, so a prisoner who cannot come the last few blocks is delivered from where they stand rather than kept
     * waiting for the escort timeout.
     */
    public static boolean waitedOut(int waitingScans, int stuckScans) {
        return EscortService.isStuck(waitingScans, Math.max(1, stuckScans));
    }

    public static Progress advance(ServerLevel level, Entity guard, Entity prisoner, JailAnchor anchor) {
        if (!anchor.dim().equals(level.dimension().location())) return new Progress(false, true);
        if (!(guard instanceof Mob mob)) return new Progress(false, true);
        // The escort is still under way, whether or not this pass issues a fresh path: a guard waiting
        // for a prisoner on the lead is as much mid-escort as one walking, and a lease that lapsed
        // there would hand the guard straight back to a workbench.
        dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(guard.getUUID(), level.getGameTime());
        Route route = ROUTES.computeIfAbsent(prisoner.getUUID(), id -> new Route());
        if (!guard.getUUID().equals(route.guard) || !anchor.equals(route.jail)) {
            route = new Route();
            route.guard = guard.getUUID();
            route.jail = anchor;
            ROUTES.put(prisoner.getUUID(), route);
        }
        if (route.guardPosition != null) route.idleScans = idleScans(
                guard.position().distanceToSqr(route.guardPosition),
                prisoner.position().distanceToSqr(route.prisonerPosition), route.idleScans);
        route.guardPosition = guard.position();
        route.prisonerPosition = prisoner.position();
        double wait = waitDistance(McaCrimeConfig.COMMON.escortLeashBlocks.get(),
                McaCrimeConfig.COMMON.escortTetherBlocks.get());
        int stuckScans = McaCrimeConfig.COMMON.escortStuckScans.get();
        long now = level.getGameTime();
        boolean atIntake = route.target != null && !route.partial
                && guard.distanceToSqr(Vec3.atBottomCenterOf(route.target)) <= 2.25D;
        if (atIntake && arrived(guard.distanceToSqr(Vec3.atBottomCenterOf(route.target)),
                prisoner.distanceToSqr(guard), wait)) {
            McaCompat.stopModNavigation(guard);
            return new Progress(true, false);
        }
        follow(level, guard, prisoner, route, now);
        if (atIntake) {
            // At the door with the prisoner still out of reach: hold here, and give them a bounded time to come up.
            McaCompat.holdPosition(guard);
            route.waitingScans++;
            return new Progress(false, waitedOut(route.waitingScans, 2 * stuckScans)
                    || EscortService.isStuck(route.idleScans, stuckScans));
        }
        route.waitingScans = 0;
        if (guard.distanceToSqr(prisoner) > wait * wait) {
            // A guard should wait for the person on the lead before its own route breaks the tether.
            McaCompat.holdPosition(guard);
            return new Progress(false, EscortService.isStuck(route.idleScans, stuckScans));
        }
        if (now >= route.nextNavigation) {
            route.nextNavigation = now + Math.max(1, McaCrimeConfig.COMMON.escortNavigationIntervalTicks.get());
            // Retain a working path. Re-plan when it ends early or stops making progress.
            var current = mob.getNavigation().getPath();
            if (route.target == null || mob.getNavigation().isDone() || route.idleScans >= 3
                    || current == null || !current.getTarget().equals(route.segment)) {
                findRoute(level, mob, prisoner, anchor, route);
            }
        }
        return new Progress(false, EscortService.isStuck(route.idleScans, stuckScans));
    }

    /**
     * Walks the prisoner after the guard. The tether only pulls in a straight line once the leash is taut, which
     * cannot bring anybody through a doorway or round a corner; a walk order to where the guard stands can.
     */
    private static void follow(ServerLevel level, Entity guard, Entity prisoner, Route route, long now) {
        if (!(prisoner instanceof Mob walker) || !walker.isAlive()) {
            return;
        }
        if (prisoner.distanceToSqr(guard) <= FOLLOW_GAP * FOLLOW_GAP) {
            return;
        }
        if (now < route.nextFollow && !walker.getNavigation().isDone()) {
            return;
        }
        route.nextFollow = now + Math.max(1, McaCrimeConfig.COMMON.escortNavigationIntervalTicks.get() / 2);
        BlockPos to = guard.blockPosition();
        Path path = walker.getNavigation().createPath(to, 1);
        if (path != null) {
            CrimeNavigation.start(walker, path, to, McaCrimeConfig.COMMON.escortWalkSpeed.get(),
                    McaCompat.isMcaVillager(walker));
        }
    }

    /** Where a guard may stand to hand this prisoner in. Outside a permanent cell's door, never inside it. */
    static List<BlockPos> intakeColumns(ServerLevel level, Entity prisoner, JailAnchor anchor) {
        HoldingCell cell = HoldingCellService.existingFor(level.getServer(), prisoner.getUUID());
        List<BlockPos> columns = new ArrayList<>();
        if (cell != null && cell.dim().equals(anchor.dim())) {
            columns.addAll(CellOccupants.perimeter(cell.anchor(), CellBlueprint.RADIUS + 1));
            columns.addAll(CellOccupants.perimeter(cell.anchor(), CellBlueprint.RADIUS + 2));
            return columns;
        }
        Optional<BlockPos> door = dev.otectus.mcacrime.facility.PermanentJails.doorOf(level.getServer(),
                anchor.dim(), anchor.pos());
        if (door.isPresent()) {
            // Both sides of the door at one and two blocks: the corridor tiles are reachable, the cell side is
            // reachable only through an open door, and reachability decides between them.
            columns.addAll(CellOccupants.perimeter(door.get(), 1));
            columns.addAll(CellOccupants.perimeter(door.get(), 2));
            columns.addAll(CellOccupants.perimeter(anchor.pos(), 2));
            return columns;
        }
        columns.add(anchor.pos());
        for (int r = 1; r <= Math.min(4, anchor.radius()); r++) columns.addAll(CellOccupants.perimeter(anchor.pos(), r));
        return columns;
    }

    private static void findRoute(ServerLevel level, Mob guard, Entity prisoner, JailAnchor anchor, Route route) {
        boolean regionBound = HoldingCellService.existingFor(level.getServer(), prisoner.getUUID()) == null
                && dev.otectus.mcacrime.facility.PermanentJails.doorOf(level.getServer(), anchor.dim(),
                anchor.pos()).isEmpty();
        List<BlockPos> columns = new ArrayList<>(new LinkedHashSet<>(intakeColumns(level, prisoner, anchor)));
        // Nearest the jail first: the stand by the door, not the one round the back that happens to be nearer.
        columns.sort(Comparator.comparingDouble(pos -> pos.distSqr(anchor.pos())));
        List<BlockPos> stands = new ArrayList<>();
        for (BlockPos column : columns) {
            for (int dy : new int[] {0, -1, 1, -2, 2}) {
                BlockPos feet = column.offset(0, dy, 0);
                if (regionBound && !JailRegion.contains(anchor.pos(), anchor.radius(), anchor.dim(),
                        feet, level.dimension().location())) continue;
                if (CellOccupants.fits(level, guard, feet)) {
                    stands.add(feet);
                    break;
                }
            }
        }
        // A stand the guard can actually reach comes first. Only when none can be is a partial path walked, and then
        // in bounded segments toward the nearest.
        for (int i = 0; i < Math.min(REACHABLE_PROBES, stands.size()); i++) {
            BlockPos target = stands.get(i);
            var path = guard.getNavigation().createPath(target, 0, 48);
            if (path != null && path.canReach() && CrimeNavigation.start(guard, path, target,
                    McaCrimeConfig.COMMON.escortWalkSpeed.get(), McaCompat.isMcaVillager(guard))) {
                route.target = target;
                route.segment = target;
                route.partial = false;
                route.candidateOffset = 0;
                return;
            }
        }
        // Bounded per re-plan. Rotate through the other entrances after a failed batch.
        for (int i = 0; i < Math.min(4, stands.size()); i++) {
            BlockPos target = stands.get((route.candidateOffset + i) % stands.size());
            var path = guard.getNavigation().createPath(target, 0, 48);
            BlockPos segment = target;
            // A distant assigned jail is walked in bounded segments. A partial path is never arrival.
            if (path != null && !path.canReach() && path.getEndNode() != null
                    && usefulSegment(guard.blockPosition().distSqr(target),
                    path.getEndNode().asBlockPos().distSqr(target), path.getNodeCount())) {
                segment = path.getEndNode().asBlockPos();
                if (!CellOccupants.fits(level, guard, segment)) continue;
                path = guard.getNavigation().createPath(segment, 0, 48);
            }
            if (CrimeNavigation.start(guard, path, segment, McaCrimeConfig.COMMON.escortWalkSpeed.get(),
                    McaCompat.isMcaVillager(guard))) {
                // A segment end is not an intake stand: arrival is only ever judged at a stand the guard reached.
                route.target = target;
                route.partial = !segment.equals(target) || path == null || !path.canReach();
                route.segment = segment;
                route.candidateOffset = 0;
                return;
            }
        }
        route.candidateOffset = stands.isEmpty() ? 0 : (route.candidateOffset + 4) % stands.size();
        route.target = null;
    }

    public static void forget(UUID prisoner) { ROUTES.remove(prisoner); }
    public static void clear() { ROUTES.clear(); }
}
