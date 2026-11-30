package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.Currency;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.enforcement.ArrestService;
import dev.otectus.mcacrime.enforcement.ArrestStates;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.item.GuardBadgeItem;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.memory.CrimeObservation;
import dev.otectus.mcacrime.memory.ReportService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Player guard service (0.8.0 review G): enrolment, duty, the board, lawful powers within a task, handover, and
 * rewards for verified outcomes.
 *
 * <h2>Authority</h2>
 * Everything an officer may do is decided here from the current commission and the current task, at the moment of
 * the act. A commission alone authorises nothing beyond reading the board; a task authorises what its kind needs
 * against its own subject only (an arrest or recovery: restrain, search, escort; a task inside the village's jail:
 * open its doors). Never lethal force, an execution, a pardon, another container, another person.
 *
 * <h2>Evidence</h2>
 * The board is built from what the village's own guards could act on: a case a confident witness reported, a known
 * kidnapping, stolen goods on a villager, a witness who has not spoken yet. An unidentified offender yields an
 * interview, never an arrest.
 *
 * <h2>Rewards</h2>
 * A receipt keyed by the task's id is written once when the outcome is verified, then paid; what cannot be delivered
 * waits. No reward for a repeated handover of the same person by the same officer, a case where the officer is the
 * victim, an outcome a bounty already paid for, or a patrol inside its cooldown.
 */
public final class GuardService {

    /** How close a guard must stand to recruit, or to take a handover. */
    static final double RECRUIT_RADIUS = 16.0D;
    static final double HANDOVER_RADIUS = 6.0D;
    /** How close a patrol waypoint counts as visited. */
    static final double WAYPOINT_RADIUS = 4.0D;
    /** How long a resignation bars re-enrolment, and a revocation. */
    static final long RESIGN_COOLDOWN_TICKS = 24_000L;
    static final long REVOKED_BAR_TICKS = 24_000L * 7L;
    /** No reward for handing over the same person again within this long. */
    static final long REPEAT_HANDOVER_TICKS = 24_000L * 3L;

    private static int tickCounter;

    private GuardService() {
    }

    /** The outcome of an officer's request: a translation key and its arguments. */
    public record Result(boolean ok, String key, Object... args) {
        static Result ok(String key, Object... args) {
            return new Result(true, key, args);
        }

        static Result no(String key, Object... args) {
            return new Result(false, key, args);
        }

        public Component message() {
            return Component.translatable(key, args);
        }
    }

    @Nullable
    static GuardStore store(@Nullable MinecraftServer server) {
        return server == null ? null : CrimeWorldData.get(server).store(dev.otectus.mcacrime.guard.GuardStore.class);
    }

    static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.guardServiceEnabled.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    // --- enrolment ----------------------------------------------------------------------------------------------

    /**
     * Enlists {@code player} in the village they stand in, recruited by {@code recruiter} (a guard of that village)
     * or by any such guard within {@link #RECRUIT_RADIUS}.
     */
    public static Result join(ServerPlayer player, @Nullable LivingEntity recruiter) {
        MinecraftServer server = player.getServer();
        if (!enabled()) {
            return Result.no("mcacrime.guard.disabled");
        }
        if (server == null || !ServerMutationGate.allows(server) || !(player.level() instanceof ServerLevel level)) {
            return Result.no("mcacrime.guard.read_only");
        }
        GuardStore store = store(server);
        long now = level.getGameTime();
        GuardCommission existing = store.commission(player.getUUID());
        if (existing != null) {
            switch (existing.status()) {
                case ACTIVE -> {
                    return Result.no("mcacrime.guard.join.already", existing.villageName());
                }
                case SUSPENDED -> {
                    return Result.no("mcacrime.guard.join.suspended", Component.translatable(reasonKey(existing)));
                }
                case REVOKED -> {
                    if (now - existing.endedAt() < REVOKED_BAR_TICKS) {
                        return Result.no("mcacrime.guard.join.revoked");
                    }
                }
                case RESIGNED -> {
                    if (now - existing.endedAt() < RESIGN_COOLDOWN_TICKS) {
                        return Result.no("mcacrime.guard.join.cooldown");
                    }
                }
            }
        }
        OptionalInt village = McaHandles.villageAt(level, player.blockPosition());
        if (village.isEmpty()) {
            return Result.no("mcacrime.guard.join.no_village");
        }
        int villageId = village.getAsInt();
        LivingEntity authority = recruiter != null && recruits(recruiter, villageId) ? recruiter
                : nearestGuard(level, player.position(), villageId, RECRUIT_RADIUS);
        if (authority == null) {
            return Result.no("mcacrime.guard.join.no_recruiter");
        }
        Result eligible = eligibility(server, player, new CrimeCommunityKey(level.dimension().location(), villageId));
        if (!eligible.ok()) {
            return eligible;
        }
        String name = McaHandles.villageName(level, villageId).orElse("#" + villageId);
        GuardCommission commission = new GuardCommission(player.getUUID(), level.dimension().location(), villageId,
                GuardCommission.Status.ACTIVE, existing == null ? 0 : existing.revision() + 1, now, 0L, false, "", name);
        if (!store.put(commission)) {
            return Result.no("mcacrime.guard.read_only");
        }
        issueBadge(player, name);
        return Result.ok("mcacrime.guard.join.done", name);
    }

    /** Whether {@code player} may hold a commission in {@code community} now. */
    static Result eligibility(MinecraftServer server, ServerPlayer player, CrimeCommunityKey community) {
        if (JailService.isJailed(player) || ArrestStates.isRestrained(player)
                || dev.otectus.mcacrime.enforcement.ArrestPhases.inProgress(ArrestStates.phaseOf(player))) {
            return Result.no("mcacrime.guard.join.arrested");
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.getCustody(player.getUUID()) != null) {
            return Result.no("mcacrime.guard.join.held");
        }
        if (dev.otectus.mcacrime.ledger.CapitalSentenceService.condemned(server, player.getUUID())) {
            return Result.no("mcacrime.guard.join.condemned");
        }
        for (CrimeRecord record : data.actionableFor(player.getUUID())) {
            if (record.communityKey().filter(community::equals).isPresent()) {
                return Result.no("mcacrime.guard.join.open_case");
            }
        }
        Band band = CrimeState.getBand(player);
        boolean lawfulRequired = "LAWFUL".equalsIgnoreCase(requiredStanding());
        if (band == Band.RED || lawfulRequired && band != Band.BLUE || CrimeState.isWanted(player)) {
            return Result.no(lawfulRequired ? "mcacrime.guard.join.standing_lawful" : "mcacrime.guard.join.standing");
        }
        return Result.ok("");
    }

    static String requiredStanding() {
        try {
            return McaCrimeConfig.COMMON.guardRequiredStanding.get();
        } catch (IllegalStateException notLoaded) {
            return "NEUTRAL";
        }
    }

    /** The badge, once per enrolment: presentation only. */
    private static void issueBadge(ServerPlayer player, String villageName) {
        ItemStack badge = new ItemStack(CrimeItems.GUARD_BADGE.get());
        badge.getOrCreateTag().putString(GuardBadgeItem.TAG_ISSUED_FOR, villageName);
        if (!player.getInventory().add(badge)) {
            player.drop(badge, false);
        }
    }

    /** Ends {@code player}'s own commission. */
    public static Result leave(ServerPlayer player) {
        GuardStore store = store(player.getServer());
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission == null || !commission.active() && commission.status() != GuardCommission.Status.SUSPENDED) {
            return Result.no("mcacrime.guard.not_officer");
        }
        end(player.getServer(), commission, GuardCommission.Status.RESIGNED, "mcacrime.guard.reason.resigned");
        return Result.ok("mcacrime.guard.leave.done", commission.villageName());
    }

    /** Turns duty on or off; {@code on} null toggles. */
    public static Result duty(ServerPlayer player, @Nullable Boolean on) {
        GuardStore store = store(player.getServer());
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission == null || !commission.active()) {
            return Result.no(commission != null && commission.status() == GuardCommission.Status.SUSPENDED
                    ? "mcacrime.guard.duty.suspended" : "mcacrime.guard.not_officer");
        }
        boolean next = on == null ? !commission.onDuty() : on;
        if (!next) {
            abandonTask(player.getServer(), player.getUUID(), false);
        }
        store.put(commission.duty(next));
        return Result.ok(next ? "mcacrime.guard.duty.on" : "mcacrime.guard.duty.off", commission.villageName());
    }

    /**
     * Ends a commission, at once: duty off, the task given back, and whoever the officer held under it released
     * (their custody was the commission's; without it, holding them is no longer lawful).
     */
    public static void end(@Nullable MinecraftServer server, GuardCommission commission, GuardCommission.Status status,
                           String reasonKey) {
        GuardStore store = store(server);
        if (store == null) {
            return;
        }
        long now = server.overworld().getGameTime();
        abandonTask(server, commission.officer(), true);
        store.put(commission.end(status, now, reasonKey));
        ServerPlayer officer = server.getPlayerList().getPlayer(commission.officer());
        if (officer != null) {
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.ended",
                    Component.translatable(reasonKey)).withStyle(ChatFormatting.GOLD));
        }
    }

    /** Operator appointment: enrols {@code target} in a village by id, skipping the recruiter, never the law. */
    public static Result appoint(ServerPlayer target, ResourceLocation dimension, int villageId) {
        MinecraftServer server = target.getServer();
        GuardStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return Result.no("mcacrime.guard.read_only");
        }
        Result eligible = eligibility(server, target, new CrimeCommunityKey(dimension, villageId));
        if (!eligible.ok()) {
            return eligible;
        }
        ServerLevel level = JailService.resolveLevel(server, dimension);
        String name = level == null ? "#" + villageId : McaHandles.villageName(level, villageId).orElse("#" + villageId);
        GuardCommission existing = store.commission(target.getUUID());
        store.put(new GuardCommission(target.getUUID(), dimension, villageId, GuardCommission.Status.ACTIVE,
                existing == null ? 0 : existing.revision() + 1, server.overworld().getGameTime(), 0L, false, "", name));
        issueBadge(target, name);
        return Result.ok("mcacrime.guard.join.done", name);
    }

    // --- the board ------------------------------------------------------------------------------------------------

    /** The board for an on-duty officer: refreshed from current evidence, the officer's own task first. */
    public static List<GuardTask> board(ServerPlayer officer) {
        GuardCommission commission = onDuty(officer);
        if (commission == null || !(officer.level() instanceof ServerLevel level)
                || !level.dimension().location().equals(commission.dimension())) {
            return List.of();
        }
        GuardStore store = store(officer.getServer());
        long now = level.getGameTime();
        refresh(level, store, commission, now);
        List<GuardTask> out = new ArrayList<>();
        for (GuardTask task : store.tasks()) {
            if (task.live(now) && task.villageId() == commission.villageId()
                    && task.dimension().equals(commission.dimension())
                    && (task.state() == GuardTask.State.OPEN || task.heldBy(officer.getUUID()))) {
                out.add(task);
            }
        }
        out.sort((a, b) -> Boolean.compare(!a.heldBy(officer.getUUID()), !b.heldBy(officer.getUUID())));
        return out;
    }

    /** Posts new tasks for the village from current evidence, up to the board's ceiling. */
    static void refresh(ServerLevel level, GuardStore store, GuardCommission commission, long now) {
        store.prune(now);
        int live = 0;
        List<GuardTask> existing = new ArrayList<>();
        for (GuardTask task : store.tasks()) {
            if (task.live(now) && task.villageId() == commission.villageId()
                    && task.dimension().equals(commission.dimension())) {
                live++;
                existing.add(task);
            } else if ((task.state() == GuardTask.State.OPEN || task.state() == GuardTask.State.ACCEPTED)
                    && now >= task.expiresAt()) {
                store.put(task.finish(GuardTask.State.ENDED));
            }
        }
        int ceiling = maxOpenTasks();
        if (live >= ceiling) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        CrimeCommunityKey community = new CrimeCommunityKey(commission.dimension(), commission.villageId());
        long expires = now + taskExpiryTicks();
        List<GuardTask> posted = new ArrayList<>();
        // Arrests: an actionable case the village's guards know about, with a named offender who is not held.
        for (CrimeRecord record : data.recordsInCommunity(community, 64)) {
            if (live + posted.size() >= ceiling) {
                break;
            }
            if (!record.actionable() || record.offender() == null
                    || record.offender().equals(commission.officer())
                    || data.getCustody(record.offender()) != null
                    || has(existing, posted, GuardTask.Kind.ARREST, record.offender())
                    || !ReportService.knownCase(level.getServer(), record, community, now)) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.ARREST, record.offender(), record.id(), List.of(), 0, null, GuardTask.State.OPEN,
                    now, expires, 0));
        }
        // Rescues: somebody held unlawfully, in this village.
        for (CustodyRecord custody : data.custodyRecords()) {
            if (live + posted.size() >= ceiling) {
                break;
            }
            if (custody.isLawful() || has(existing, posted, GuardTask.Kind.RESCUE, custody.getCaptive())) {
                continue;
            }
            Entity captive = level.getEntity(custody.getCaptive());
            if (captive == null || McaHandles.villageAt(level, captive.blockPosition()).orElse(-1) != commission.villageId()
                    || custody.getOwner().ownerUuid().map(commission.officer()::equals).orElse(false)) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.RESCUE, custody.getCaptive(), null, List.of(), 0, null, GuardTask.State.OPEN, now,
                    expires, 0));
        }
        // Recoveries: a villager in this village carrying goods stolen from somebody else.
        java.util.Set<UUID> thieves = new java.util.LinkedHashSet<>();
        for (var goods : data.stolenGoods()) {
            thieves.add(goods.thief());
            if (thieves.size() > 64) {
                break;
            }
        }
        for (UUID thief : thieves) {
            if (live + posted.size() >= ceiling) {
                break;
            }
            Entity holder = level.getEntity(thief);
            if (!(holder instanceof LivingEntity living) || holder instanceof ServerPlayer
                    || McaHandles.villageAt(level, holder.blockPosition()).orElse(-1) != commission.villageId()
                    || has(existing, posted, GuardTask.Kind.RECOVER, thief)
                    || !dev.otectus.mcacrime.enforcement.NpcArrestService.arrestableSuspect(level.getServer(), living)) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.RECOVER, thief, null, List.of(), 0, null, GuardTask.State.OPEN, now, expires, 0));
        }
        // Interviews: a villager witness who saw an act in this village and has not reported it yet.
        int scanned = 0;
        for (CrimeObservation observation : data.observationsView()) {
            if (live + posted.size() >= ceiling || ++scanned > 256) {
                break;
            }
            if (!observation.pending() || observation.expired(now) || !observation.sawAct()
                    || !observation.dimension().equals(commission.dimension())
                    || has(existing, posted, GuardTask.Kind.INTERVIEW, observation.observerId())) {
                continue;
            }
            Entity witness = level.getEntity(observation.observerId());
            if (witness == null || witness instanceof ServerPlayer || !McaCompat.isMcaVillager(witness)
                    || McaHandles.villageAt(level, observation.location()).orElse(-1) != commission.villageId()) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.INTERVIEW, observation.observerId(), observation.incidentId(), List.of(), 0, null,
                    GuardTask.State.OPEN, now, expires, 0));
        }
        // A patrol, when the board has none.
        if (live + posted.size() < ceiling && !hasKind(existing, posted, GuardTask.Kind.PATROL)) {
            List<BlockPos> route = patrolRoute(level, commission);
            if (route.size() >= 2) {
                posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                        GuardTask.Kind.PATROL, null, null, route, 0, null, GuardTask.State.OPEN, now, expires, 0));
            }
        }
        posted.forEach(store::put);
    }

    private static boolean has(List<GuardTask> existing, List<GuardTask> posted, GuardTask.Kind kind, UUID subject) {
        for (List<GuardTask> list : List.of(existing, posted)) {
            for (GuardTask task : list) {
                if (task.kind() == kind && subject.equals(task.subject())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasKind(List<GuardTask> existing, List<GuardTask> posted, GuardTask.Kind kind) {
        for (List<GuardTask> list : List.of(existing, posted)) {
            for (GuardTask task : list) {
                if (task.kind() == kind) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A route through the village: its centre and a few of its buildings, in a loop. */
    static List<BlockPos> patrolRoute(ServerLevel level, GuardCommission commission) {
        int count = patrolWaypoints();
        Object village = McaHandles.village(level, commission.villageId());
        List<BlockPos> route = new ArrayList<>();
        BlockPos center = village == null ? null : McaHandles.villageCenter(village).orElse(null);
        if (center != null) {
            route.add(ground(level, center));
        }
        if (village != null) {
            for (McaHandles.BuildingView building : McaHandles.villageBuildings(village)) {
                if (route.size() >= count) {
                    break;
                }
                BlockPos mid = new BlockPos((building.min().getX() + building.max().getX()) / 2, building.min().getY(),
                        (building.min().getZ() + building.max().getZ()) / 2);
                if (center == null || mid.distSqr(center) > 9.0D) {
                    route.add(ground(level, mid));
                }
            }
        }
        return route;
    }

    private static BlockPos ground(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return pos;
        }
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                pos.getX(), pos.getZ());
        return new BlockPos(pos.getX(), y, pos.getZ());
    }

    /** Takes an open task. One at a time. */
    public static Result accept(ServerPlayer officer, String shortId) {
        GuardCommission commission = onDuty(officer);
        if (commission == null) {
            return Result.no("mcacrime.guard.not_on_duty");
        }
        GuardStore store = store(officer.getServer());
        long now = officer.level().getGameTime();
        for (GuardTask task : store.tasks()) {
            if (task.heldBy(officer.getUUID()) && task.live(now)) {
                return Result.no("mcacrime.guard.accept.busy", task.shortId());
            }
        }
        for (GuardTask task : store.tasks()) {
            if (task.shortId().equalsIgnoreCase(shortId) || task.id().toString().equalsIgnoreCase(shortId)) {
                if (!task.live(now) || task.state() != GuardTask.State.OPEN || task.villageId() != commission.villageId()
                        || !task.dimension().equals(commission.dimension())) {
                    return Result.no("mcacrime.guard.accept.gone");
                }
                store.put(task.accept(officer.getUUID()));
                return Result.ok("mcacrime.guard.accept.done", describe(officer.getServer(), task));
            }
        }
        return Result.no("mcacrime.guard.accept.unknown", shortId);
    }

    /** Gives the officer's task back to the board. */
    public static Result abandon(ServerPlayer officer) {
        return abandonTask(officer.getServer(), officer.getUUID(), true)
                ? Result.ok("mcacrime.guard.abandon.done") : Result.no("mcacrime.guard.abandon.none");
    }

    /**
     * Gives back whatever task {@code officer} holds. With {@code releaseHeld}, a subject the officer holds under it
     * is released: the lawful basis was the task.
     */
    static boolean abandonTask(@Nullable MinecraftServer server, UUID officer, boolean releaseHeld) {
        GuardStore store = store(server);
        if (store == null) {
            return false;
        }
        boolean any = false;
        for (GuardTask task : store.tasks()) {
            if (task.state() == GuardTask.State.ACCEPTED && officer.equals(task.assignee())) {
                store.put(task.reopen());
                any = true;
                if (releaseHeld && task.subject() != null) {
                    releaseOfficerCustody(server, officer, task.subject());
                }
            }
        }
        return any;
    }

    private static void releaseOfficerCustody(MinecraftServer server, UUID officer, UUID subject) {
        CustodyRecord custody = CrimeWorldData.get(server).getCustody(subject);
        if (custody != null && custody.getOwner().type() == CustodyOwnerType.OFFICER
                && custody.getOwner().ownerUuid().map(officer::equals).orElse(false)) {
            CustodyService.release(server, subject, CustodyReleaseReason.ADMIN);
            TetherService.detachHeldBy(server, officer, TetherService.DetachReason.RELEASED);
        }
    }

    // --- authority ---------------------------------------------------------------------------------------------------

    /** The officer's commission when active and on duty, else null. */
    @Nullable
    public static GuardCommission onDuty(@Nullable ServerPlayer officer) {
        if (officer == null || !enabled()) {
            return null;
        }
        GuardStore store = store(officer.getServer());
        GuardCommission commission = store == null ? null : store.commission(officer.getUUID());
        return commission != null && commission.active() && commission.onDuty() ? commission : null;
    }

    /** The task {@code officer} holds now, if live. */
    public static Optional<GuardTask> currentTask(@Nullable ServerPlayer officer) {
        GuardStore store = officer == null ? null : store(officer.getServer());
        if (store == null) {
            return Optional.empty();
        }
        long now = officer.level().getGameTime();
        for (GuardTask task : store.tasks()) {
            if (task.heldBy(officer.getUUID()) && task.live(now)) {
                return Optional.of(task);
            }
        }
        return Optional.empty();
    }

    /** Whether the officer's current task authorises access to the lock at {@code pos}: their village's jail only. */
    public static boolean taskAuthorisesAccess(ServerPlayer officer, ResourceLocation dimension, BlockPos pos) {
        GuardCommission commission = onDuty(officer);
        if (commission == null || currentTask(officer).isEmpty()) {
            return false;
        }
        var jails = CrimeWorldData.get(officer.getServer()).store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
        for (var jail : jails.jails()) {
            if (jail.villageId() == commission.villageId() && jail.contains(dimension, pos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the officer's current task authorises detaining {@code subject}: an arrest or a recovery naming exactly
     * this subject, with the case it answers still actionable.
     */
    public static boolean taskAuthorisesDetention(ServerPlayer officer, LivingEntity subject) {
        if (onDuty(officer) == null || subject == null) {
            return false;
        }
        GuardTask task = currentTask(officer).orElse(null);
        if (task == null || !subject.getUUID().equals(task.subject())
                || task.kind() != GuardTask.Kind.ARREST && task.kind() != GuardTask.Kind.RECOVER) {
            return false;
        }
        if (task.kind() == GuardTask.Kind.ARREST) {
            CrimeRecord record = CrimeWorldData.get(officer.getServer()).recordById(task.caseId()).orElse(null);
            return record != null && record.actionable() && subject.getUUID().equals(record.offender());
        }
        return true;
    }

    /** Records a lawful capture by an officer acting on their task: the custody is the officer's, and lawful. */
    public static boolean lawfulCapture(ServerPlayer officer, LivingEntity subject) {
        MinecraftServer server = officer.getServer();
        if (server == null || !taskAuthorisesDetention(officer, subject)) {
            return false;
        }
        if (CrimeWorldData.get(server).getCustody(subject.getUUID()) != null) {
            return false;
        }
        var result = subject instanceof ServerPlayer player
                ? CustodyService.captureLawful(server, player, CustodyOwner.officer(officer.getUUID()),
                        subject.blockPosition(), subject.level().dimension().location())
                : CustodyService.captureNpcLawful(server, subject, CustodyOwner.officer(officer.getUUID()),
                        subject.blockPosition(), subject.level().dimension().location());
        if (result.ok()) {
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.captured", subject.getDisplayName()));
            // The capture is a scene the server saw: it is attached to the case the task serves (0.8.0 review I1).
            currentTask(officer).map(GuardTask::caseId).ifPresent(caseId -> dev.otectus.mcacrime.evidence.EvidenceService
                    .attachScene(officer.serverLevel(), caseId, "capture", subject.blockPosition(), officer.getUUID(),
                            subject));
        }
        return result.ok();
    }

    // --- completing tasks ----------------------------------------------------------------------------------------------

    /**
     * Hands the officer's task subject to a guard of the village. A player goes through the ordinary arrest at the
     * guard's hands; a villager through the ordinary villager arrest. A refused destination leaves the task open
     * and the officer still holding them.
     */
    public static Result handover(ServerPlayer officer, @Nullable LivingEntity guard) {
        GuardCommission commission = onDuty(officer);
        GuardTask task = currentTask(officer).orElse(null);
        if (commission == null || task == null
                || task.kind() != GuardTask.Kind.ARREST && task.kind() != GuardTask.Kind.RECOVER) {
            return Result.no("mcacrime.guard.handover.no_task");
        }
        if (!(officer.level() instanceof ServerLevel level)) {
            return Result.no("mcacrime.guard.handover.no_task");
        }
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(task.subject());
        Entity found = level.getEntity(task.subject());
        if (!(found instanceof LivingEntity subject) || custody == null || !custody.isLawful()
                || custody.getOwner().type() != CustodyOwnerType.OFFICER && custody.getOwner().type() != CustodyOwnerType.BOUNTY_HUNTER
                || !custody.getOwner().ownerUuid().map(officer.getUUID()::equals).orElse(false)) {
            return Result.no("mcacrime.guard.handover.not_held");
        }
        LivingEntity receiving = guard != null && recruits(guard, commission.villageId()) ? guard
                : nearestGuard(level, officer.position(), commission.villageId(), HANDOVER_RADIUS);
        if (receiving == null || receiving.distanceToSqr(officer) > HANDOVER_RADIUS * HANDOVER_RADIUS) {
            return Result.no("mcacrime.guard.handover.no_guard");
        }
        boolean bounty = custody.getOwner().type() == CustodyOwnerType.BOUNTY_HUNTER;
        boolean delivered;
        if (subject instanceof ServerPlayer suspect) {
            var outcome = ArrestService.arrest(suspect, receiving, ArrestService.Cause.DELIVERED);
            delivered = outcome == ArrestService.Outcome.ARRESTED || outcome == ArrestService.Outcome.ALREADY_SERVING;
            if (!delivered) {
                return Result.no("mcacrime.guard.handover.refused", Component.translatable("mcacrime.guard.handover.outcome."
                        + outcome.name().toLowerCase(Locale.ROOT)));
            }
        } else {
            CrimeRecord charge = task.caseId() == null ? null : data.recordById(task.caseId()).orElse(null);
            if (charge == null && task.kind() == GuardTask.Kind.RECOVER) {
                // A recovery that found the goods needs no arrest: the villager is let go, the goods are already
                // on their way back. Completing here is what pays for the search.
                CustodyService.release(server, subject.getUUID(), CustodyReleaseReason.ADMIN);
                TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
                return complete(officer, task, rewardFor(task), "");
            }
            CustodyService.release(server, subject.getUUID(), CustodyReleaseReason.ADMIN);
            TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
            delivered = charge != null && dev.otectus.mcacrime.enforcement.NpcArrestService.arrestFor(level, subject,
                    receiving, charge);
            if (!delivered) {
                // Taken back at once: a refused handover must not set a prisoner free.
                CustodyService.captureNpcLawful(server, subject, CustodyOwner.officer(officer.getUUID()),
                        subject.blockPosition(), level.dimension().location());
                return Result.no("mcacrime.guard.handover.refused",
                        Component.translatable("mcacrime.guard.handover.outcome.no_cell"));
            }
        }
        if (task.caseId() != null) {
            dev.otectus.mcacrime.evidence.EvidenceService.attachScene(level, task.caseId(), "handover",
                    receiving.blockPosition(), officer.getUUID(), subject);
        }
        GuardStore store = store(server);
        long now = level.getGameTime();
        String note = "";
        long amount = rewardFor(task);
        if (bounty) {
            amount = 0L;
            note = "mcacrime.guard.note.bounty";
        } else if (now - store.lastHandover(officer.getUUID(), subject.getUUID()) < REPEAT_HANDOVER_TICKS) {
            amount = 0L;
            note = "mcacrime.guard.note.repeat";
        } else {
            CrimeRecord charge = task.caseId() == null ? null : data.recordById(task.caseId()).orElse(null);
            if (charge != null && officer.getUUID().equals(charge.victim())) {
                amount = 0L;
                note = "mcacrime.guard.note.own_case";
            }
        }
        store.noteHandover(officer.getUUID(), subject.getUUID(), now);
        return complete(officer, task, amount, note);
    }

    /** The officer interviewed {@code witness}: their statement reaches the village's guards and the case's evidence. */
    public static Result interview(ServerPlayer officer, LivingEntity witness) {
        GuardTask task = currentTask(officer).orElse(null);
        if (onDuty(officer) == null || task == null || task.kind() != GuardTask.Kind.INTERVIEW
                || !witness.getUUID().equals(task.subject())) {
            return Result.no("mcacrime.guard.interview.no_task");
        }
        if (!(officer.level() instanceof ServerLevel level) || officer.distanceToSqr(witness) > 16.0D
                || !officer.hasLineOfSight(witness)) {
            return Result.no("mcacrime.guard.interview.too_far");
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        CrimeObservation statement = null;
        for (CrimeObservation observation : data.observationsBy(witness.getUUID())) {
            if (observation.incidentId().equals(task.caseId())) {
                statement = observation;
                break;
            }
        }
        if (statement == null) {
            return Result.no("mcacrime.guard.interview.nothing");
        }
        // The statement is attached to the case either way: what the witness saw, never more.
        dev.otectus.mcacrime.evidence.EvidenceService.attachWitnessAccount(level, statement, officer.getUUID());
        // A pending statement also reaches a guard of the village who can act on it, exactly as if the witness
        // had walked over themselves.
        GuardCommission commission = onDuty(officer);
        LivingEntity guard = commission == null ? null
                : nearestGuard(level, witness.position(), commission.villageId(), 32.0D);
        if (statement.pending() && guard != null) {
            ReportService.fileDirect(level, guard, statement);
        }
        return complete(officer, task, rewardFor(task), "");
    }

    /** A lawful search by the officer of their recovery task's subject. */
    public static void onLawfulSearch(ServerPlayer officer, LivingEntity subject) {
        GuardTask task = currentTask(officer).orElse(null);
        if (onDuty(officer) == null || task == null || task.kind() != GuardTask.Kind.RECOVER
                || !subject.getUUID().equals(task.subject())) {
            return;
        }
        Result result = complete(officer, task, rewardFor(task), "");
        officer.sendSystemMessage(result.message());
    }

    /** {@code rescuer} freed {@code captive} from somebody else's unlawful custody. */
    public static void onRescued(@Nullable ServerPlayer rescuer, UUID captive, @Nullable UUID captor) {
        if (rescuer == null || onDuty(rescuer) == null) {
            return;
        }
        GuardTask task = currentTask(rescuer).orElse(null);
        if (task == null || task.kind() != GuardTask.Kind.RESCUE || !captive.equals(task.subject())) {
            return;
        }
        if (task.caseId() != null && rescuer.level() instanceof ServerLevel level) {
            dev.otectus.mcacrime.evidence.EvidenceService.attachScene(level, task.caseId(), "rescue",
                    rescuer.blockPosition(), rescuer.getUUID(), level.getEntity(captive));
        }
        boolean independent = captor == null || !captor.equals(rescuer.getUUID());
        Result result = complete(rescuer, task, independent ? rewardFor(task) : 0L,
                independent ? "" : "mcacrime.guard.note.own_case");
        rescuer.sendSystemMessage(result.message());
    }

    /** Marks a task done and pays its reward once. */
    static Result complete(ServerPlayer officer, GuardTask task, long amount, String note) {
        MinecraftServer server = officer.getServer();
        GuardStore store = store(server);
        if (store == null) {
            return Result.no("mcacrime.guard.read_only");
        }
        store.put(task.finish(GuardTask.State.DONE));
        long now = server.overworld().getGameTime();
        if (store.record(new GuardReward(task.id(), officer.getUUID(), amount, 0L, task.kind().id(), note, now))) {
            deliver(officer, store);
        }
        if (!note.isEmpty()) {
            officer.sendSystemMessage(Component.translatable(note).withStyle(ChatFormatting.GRAY));
        }
        return Result.ok("mcacrime.guard.task.done", Component.translatable("mcacrime.guard.kind." + task.kind().id()));
    }

    /** Pays whatever is owed to {@code officer}, as far as their inventory and the currency allow. */
    static long deliver(ServerPlayer officer, GuardStore store) {
        long total = 0L;
        Currency currency = Currencies.active();
        for (GuardReward reward : store.rewardsFor(officer.getUUID())) {
            if (reward.settled()) {
                continue;
            }
            long owed = reward.owed();
            long left = currency.creditBounded(officer, owed, TransactionReason.GUARD_REWARD);
            if (left < 0L) {
                continue; // the currency refused; the receipt keeps it owed
            }
            long paid = owed - left;
            if (paid > 0L) {
                store.update(reward.delivered(paid));
                total += paid;
                officer.sendSystemMessage(Component.translatable("mcacrime.guard.paid", currency.format(paid),
                        Component.translatable("mcacrime.guard.kind." + reward.kind())));
            }
            if (left > 0L) {
                officer.sendSystemMessage(Component.translatable("mcacrime.guard.owed", currency.format(left)));
            }
        }
        if (total > 0L) {
            officer.containerMenu.broadcastChanges();
        }
        return total;
    }

    /** {@code /crime guard collect}: whatever is still owed. */
    public static long collect(ServerPlayer officer) {
        GuardStore store = store(officer.getServer());
        return store == null || !ServerMutationGate.allows(officer.getServer()) ? 0L : deliver(officer, store);
    }

    static long rewardFor(GuardTask task) {
        try {
            McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
            return switch (task.kind()) {
                case PATROL -> c.guardRewardPatrol.get();
                case ARREST -> c.guardRewardHandover.get();
                case INTERVIEW -> c.guardRewardInvestigation.get();
                case RECOVER -> c.guardRewardRecovery.get();
                case RESCUE -> c.guardRewardRescue.get();
            };
        } catch (IllegalStateException notLoaded) {
            return 0L;
        }
    }

    // --- the tick --------------------------------------------------------------------------------------------------------

    /** Once a second: patrol progress, and commissions whose village is gone. */
    public static void tick(MinecraftServer server) {
        if (server == null || !enabled() || ++tickCounter < 20) {
            return;
        }
        tickCounter = 0;
        GuardStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return;
        }
        long now = server.overworld().getGameTime();
        for (ServerPlayer officer : server.getPlayerList().getPlayers()) {
            GuardTask task = currentTask(officer).orElse(null);
            if (task == null || task.kind() != GuardTask.Kind.PATROL || onDuty(officer) == null
                    || !officer.level().dimension().location().equals(task.dimension())) {
                continue;
            }
            if (task.progress() >= task.waypoints().size()) {
                continue;
            }
            BlockPos next = task.waypoints().get(task.progress());
            if (officer.position().distanceToSqr(next.getX() + 0.5D, officer.getY(), next.getZ() + 0.5D)
                    > WAYPOINT_RADIUS * WAYPOINT_RADIUS) {
                continue;
            }
            GuardTask advanced = task.advance();
            store.put(advanced);
            if (advanced.progress() >= advanced.waypoints().size()) {
                boolean cooled = now - store.lastPatrol(officer.getUUID()) >= patrolCooldownTicks();
                store.notePatrol(officer.getUUID(), now);
                officer.sendSystemMessage(complete(officer, advanced, cooled ? rewardFor(advanced) : 0L,
                        cooled ? "" : "mcacrime.guard.note.patrol_cooldown").message());
            } else {
                BlockPos after = advanced.waypoints().get(advanced.progress());
                officer.displayClientMessage(Component.translatable("mcacrime.guard.patrol.next", advanced.progress() + 1,
                        advanced.waypoints().size(), after.getX(), after.getY(), after.getZ()), true);
            }
        }
    }

    // --- presentation ----------------------------------------------------------------------------------------------------

    /** One line describing a task for the board. */
    public static Component describe(MinecraftServer server, GuardTask task) {
        Component subject = task.subject() == null ? Component.empty() : name(server, task.dimension(), task.subject());
        return switch (task.kind()) {
            case PATROL -> Component.translatable("mcacrime.guard.task.patrol", task.waypoints().size(),
                    task.progress());
            case ARREST -> Component.translatable("mcacrime.guard.task.arrest", subject);
            case INTERVIEW -> Component.translatable("mcacrime.guard.task.interview", subject);
            case RECOVER -> Component.translatable("mcacrime.guard.task.recover", subject);
            case RESCUE -> Component.translatable("mcacrime.guard.task.rescue", subject);
        };
    }

    /** The board as chat lines, each task clickable to accept. */
    public static List<Component> boardLines(ServerPlayer officer) {
        List<Component> lines = new ArrayList<>();
        GuardCommission commission = onDuty(officer);
        if (commission == null) {
            lines.add(Component.translatable("mcacrime.guard.not_on_duty"));
            return lines;
        }
        lines.add(Component.translatable("mcacrime.guard.board.header", commission.villageName())
                .withStyle(ChatFormatting.GOLD));
        List<GuardTask> tasks = board(officer);
        if (tasks.isEmpty()) {
            lines.add(Component.translatable("mcacrime.guard.board.empty").withStyle(ChatFormatting.GRAY));
        }
        for (GuardTask task : tasks) {
            MutableComponent line = Component.literal(task.shortId() + " ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(describe(officer.getServer(), task).copy().withStyle(ChatFormatting.WHITE));
            if (task.heldBy(officer.getUUID())) {
                line.append(Component.literal(" ")).append(Component.translatable("mcacrime.guard.board.yours")
                        .withStyle(ChatFormatting.GREEN));
            } else {
                String command = "/crime guard accept " + task.shortId();
                line.append(Component.literal(" ")).append(Component.translatable("mcacrime.guard.board.accept")
                        .withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command)))));
            }
            lines.add(line);
        }
        return lines;
    }

    /** The officer's status as chat lines. */
    public static List<Component> statusLines(ServerPlayer player) {
        List<Component> lines = new ArrayList<>();
        GuardStore store = store(player.getServer());
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission == null) {
            lines.add(Component.translatable("mcacrime.guard.status.none"));
            return lines;
        }
        lines.add(Component.translatable("mcacrime.guard.status.line", commission.villageName(),
                Component.translatable("mcacrime.guard.status." + commission.status().name().toLowerCase(Locale.ROOT)),
                Component.translatable(commission.onDuty() ? "mcacrime.help.state.on" : "mcacrime.help.state.off")));
        if (!commission.reason().isEmpty() && !commission.active()) {
            lines.add(Component.translatable(commission.reason()).withStyle(ChatFormatting.GRAY));
        }
        currentTask(player).ifPresent(task -> lines.add(Component.translatable("mcacrime.guard.status.task",
                describe(player.getServer(), task))));
        long owed = 0L;
        for (GuardReward reward : store.rewardsFor(player.getUUID())) {
            owed += reward.owed();
        }
        if (owed > 0L) {
            lines.add(Component.translatable("mcacrime.guard.owed", Currencies.active().format(owed)));
        }
        return lines;
    }

    static Component name(MinecraftServer server, ResourceLocation dimension, UUID id) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return player.getDisplayName();
        }
        ServerLevel level = JailService.resolveLevel(server, dimension);
        Entity entity = level == null ? null : level.getEntity(id);
        return entity != null ? entity.getDisplayName() : Component.translatable("mcacrime.guard.someone");
    }

    static String reasonKey(GuardCommission commission) {
        return commission.reason().isEmpty() ? "mcacrime.guard.reason.unknown" : commission.reason();
    }

    // --- recruiting guards -----------------------------------------------------------------------------------------------

    /** Whether {@code entity} is an available guard who serves {@code villageId}. */
    static boolean recruits(LivingEntity entity, int villageId) {
        return EntitySelectors.isAvailableResponder(entity)
                && McaCompat.getHomeVillageId(entity).orElse(-1) == villageId;
    }

    /** The nearest available guard of {@code villageId} within {@code radius}, or null. */
    @Nullable
    static LivingEntity nearestGuard(ServerLevel level, net.minecraft.world.phys.Vec3 at, int villageId, double radius) {
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, new AABB(at, at).inflate(radius),
                entity -> entity.isAlive() && recruits(entity, villageId))) {
            double distance = candidate.distanceToSqr(at);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    // --- settings -----------------------------------------------------------------------------------------------------

    static int maxOpenTasks() {
        try {
            return McaCrimeConfig.COMMON.guardMaxOpenTasksPerVillage.get();
        } catch (IllegalStateException notLoaded) {
            return 8;
        }
    }

    static long taskExpiryTicks() {
        try {
            return McaCrimeConfig.COMMON.guardTaskExpiryTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 48_000L;
        }
    }

    static long patrolCooldownTicks() {
        try {
            return McaCrimeConfig.COMMON.guardPatrolCooldownTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 12_000L;
        }
    }

    static int patrolWaypoints() {
        try {
            return McaCrimeConfig.COMMON.guardPatrolWaypoints.get();
        } catch (IllegalStateException notLoaded) {
            return 4;
        }
    }

    /** Logged a line for operators when something about a commission is worth knowing. */
    static void log(String message, Object... args) {
        McaCrime.LOGGER.info(message, args);
    }
}
