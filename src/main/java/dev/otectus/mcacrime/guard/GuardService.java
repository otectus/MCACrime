package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.audio.CrimeSounds;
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
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.GuardStatusS2CPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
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
    /** How close a patrol waypoint counts as visited (XZ and vertical tolerance). */
    static final double WAYPOINT_RADIUS = 4.5D;
    static final double WAYPOINT_VERTICAL_RADIUS = 4.0D;
    /** How long a resignation bars re-enrolment, and a revocation. */
    static final long RESIGN_COOLDOWN_TICKS = 24_000L;
    static final long REVOKED_BAR_TICKS = 24_000L * 7L;
    /** No reward for handing over the same person again within this long. */
    static final long REPEAT_HANDOVER_TICKS = 24_000L * 3L;

    private static int tickCounter;
    private static int villageCheckCounter;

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
                    if (!"mcacrime.guard.reason.village_gone".equals(existing.reason())
                            && now - existing.endedAt() < RESIGN_COOLDOWN_TICKS) {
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
                GuardCommission.Status.ACTIVE, existing == null ? 0 : existing.revision() + 1, now, 0L, false, "", name,
                existing == null ? 0 : existing.completedTasks());
        if (!store.put(commission)) {
            return Result.no("mcacrime.guard.read_only");
        }
        issueBadge(player, name);
        syncTo(player);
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
        dev.otectus.mcacrime.ledger.CaseManagementStore cases =
                data.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class);
        for (CrimeRecord record : data.actionableFor(player.getUUID())) {
            if (record.communityKey().filter(community::equals).isEmpty()) {
                continue;
            }
            dev.otectus.mcacrime.ledger.CaseMetadata meta = cases.metadata(record.id());
            boolean maskedConcealed = "true".equalsIgnoreCase(record.context().get(
                    dev.otectus.mcacrime.ledger.CrimeContext.MASKED))
                    && (meta == null || !meta.internalLeadKnown());
            if (maskedConcealed) {
                continue;
            }
            return Result.no("mcacrime.guard.join.open_case");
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
            abandonTask(player.getServer(), player.getUUID(), true);
        }
        store.put(commission.duty(next));
        syncTo(player);
        CrimeNetwork.sendCaseInvalidated(player,
                CrimeWorldData.get(player.getServer()).store(dev.otectus.mcacrime.ledger.CaseManagementStore.class)
                        .worldCaseRevision());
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
            syncTo(officer);
            CrimeNetwork.sendCaseInvalidated(officer,
                    CrimeWorldData.get(server).store(dev.otectus.mcacrime.ledger.CaseManagementStore.class)
                            .worldCaseRevision());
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
                existing == null ? 0 : existing.revision() + 1, server.overworld().getGameTime(), 0L, false, "", name,
                existing == null ? 0 : existing.completedTasks()));
        issueBadge(target, name);
        syncTo(target);
        return Result.ok("mcacrime.guard.join.done", name);
    }

    /** Operator reinstatement: restores a SUSPENDED commission back to ACTIVE. */
    public static Result reinstate(ServerPlayer target) {
        MinecraftServer server = target.getServer();
        GuardStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return Result.no("mcacrime.guard.read_only");
        }
        GuardCommission commission = store.commission(target.getUUID());
        if (commission == null) {
            return Result.no("mcacrime.guard.not_officer");
        }
        if (commission.status() != GuardCommission.Status.SUSPENDED) {
            return Result.no("mcacrime.guard.reinstate.not_suspended", commission.villageName());
        }
        store.put(commission.reinstate());
        syncTo(target);
        target.sendSystemMessage(Component.translatable("mcacrime.guard.reinstate.notify", commission.villageName())
                .withStyle(ChatFormatting.GREEN));
        return Result.ok("mcacrime.guard.reinstate.done", target.getDisplayName(), commission.villageName());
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
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        int live = 0;
        List<GuardTask> existing = new ArrayList<>();
        for (GuardTask task : store.tasks()) {
            if (task.live(now) && task.villageId() == commission.villageId()
                    && task.dimension().equals(commission.dimension())) {
                if (!isTaskValid(level, data, task, now)) {
                    retireTask(level.getServer(), store, task, "mcacrime.guard.task.stale");
                    continue;
                }
                live++;
                existing.add(task);
            } else if ((task.state() == GuardTask.State.OPEN || task.state() == GuardTask.State.ACCEPTED)
                    && now >= task.expiresAt()) {
                retireTask(level.getServer(), store, task, "mcacrime.guard.task.expired");
            }
        }
        int ceiling = maxOpenTasks();
        if (live >= ceiling) {
            return;
        }
        CrimeCommunityKey community = new CrimeCommunityKey(commission.dimension(), commission.villageId());
        long expires = now + taskExpiryTicks();
        List<GuardTask> posted = new ArrayList<>();
        // Arrests: an actionable case the village's guards know about, with a named, reachable offender who is not held.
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
            Entity target = level.getEntity(record.offender());
            boolean eligibleTarget = target instanceof ServerPlayer sp
                    ? sp.isAlive() && !JailService.isJailed(sp) && sp.level() == level
                    : target instanceof LivingEntity living && living.isAlive() && !living.isRemoved()
                            && dev.otectus.mcacrime.enforcement.NpcArrestService.arrestableSuspect(level.getServer(), living);
            if (!eligibleTarget) {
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
            if (captive == null || !captive.isAlive() || captive.isRemoved()
                    || McaHandles.villageAt(level, captive.blockPosition()).orElse(-1) != commission.villageId()
                    || custody.getOwner().ownerUuid().map(commission.officer()::equals).orElse(false)) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.RESCUE, custody.getCaptive(), null, List.of(), 0, null, GuardTask.State.OPEN, now,
                    expires, 0));
        }
        // Recoveries: a villager in this village carrying recoverable stolen goods.
        java.util.Set<UUID> thieves = new java.util.LinkedHashSet<>();
        for (var goods : data.stolenGoods()) {
            if (!goods.recoverable()) {
                continue;
            }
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
            if (!(holder instanceof LivingEntity living) || !living.isAlive() || living.isRemoved()
                    || holder instanceof ServerPlayer
                    || McaHandles.villageAt(level, holder.blockPosition()).orElse(-1) != commission.villageId()
                    || has(existing, posted, GuardTask.Kind.RECOVER, thief)
                    || dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider.countRecoverableDisplayable(living) <= 0
                    || !dev.otectus.mcacrime.enforcement.NpcArrestService.arrestableSuspect(level.getServer(), living)) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.RECOVER, thief, null, List.of(), 0, null, GuardTask.State.OPEN, now, expires, 0));
        }
        // Interviews: a capable villager witness who saw an actionable act in this village and has not reported it yet.
        int scanned = 0;
        for (CrimeObservation observation : data.observationsView()) {
            if (live + posted.size() >= ceiling || ++scanned > 256) {
                break;
            }
            if (!observation.pending() || observation.expired(now) || !observation.sawAct()
                    || !observation.dimension().equals(commission.dimension())
                    || has(existing, posted, GuardTask.Kind.INTERVIEW, observation.observerId())
                    || data.recordById(observation.incidentId()).map(r -> !r.actionable()).orElse(false)) {
                continue;
            }
            Entity witness = level.getEntity(observation.observerId());
            if (!(witness instanceof LivingEntity living) || witness instanceof ServerPlayer
                    || !McaCompat.isMcaVillager(witness)
                    || !ReportService.canInterviewWitness(level.getServer(), living)
                    || McaHandles.villageAt(level, observation.location()).orElse(-1) != commission.villageId()) {
                continue;
            }
            posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                    GuardTask.Kind.INTERVIEW, observation.observerId(), observation.incidentId(), List.of(), 0, null,
                    GuardTask.State.OPEN, now, expires, 0));
        }
        // A patrol, when the board has none.
        if (live + posted.size() < ceiling && !hasKind(existing, posted, GuardTask.Kind.PATROL)) {
            PatrolPointFinder.Route route = patrolRoute(level, commission, now / 6000L);
            if (route.points().size() >= 2) {
                posted.add(new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                        GuardTask.Kind.PATROL, null, null, route.points(), route.labels(), 0, null,
                        GuardTask.State.OPEN, now, expires, 0));
            }
        }
        posted.forEach(store::put);
    }

    static boolean isTaskValid(ServerLevel level, CrimeWorldData data, GuardTask task, long now) {
        if (level == null || data == null || task == null || !task.live(now)) {
            return false;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !level.dimension().location().equals(task.dimension())) {
            return false;
        }
        boolean accepted = task.state() == GuardTask.State.ACCEPTED;
        CrimeCommunityKey community = new CrimeCommunityKey(task.dimension(), task.villageId());
        return switch (task.kind()) {
            case PATROL -> !task.waypoints().isEmpty();
            case ARREST -> {
                if (task.subject() == null || task.caseId() == null) {
                    yield false;
                }
                CrimeRecord record = data.recordById(task.caseId()).orElse(null);
                if (record == null || !record.actionable() || !task.subject().equals(record.offender())
                        || !ReportService.knownCase(server, record, community, now)) {
                    yield false;
                }
                CustodyRecord custody = data.getCustody(task.subject());
                if (custody != null) {
                    boolean heldByAssignee = accepted && custody.isLawful()
                            && custody.getOwner().type() == CustodyOwnerType.OFFICER
                            && custody.getOwner().ownerUuid().map(task.assignee()::equals).orElse(false);
                    if (!heldByAssignee) {
                        yield false;
                    }
                }
                ServerPlayer player = server.getPlayerList().getPlayer(task.subject());
                if (player != null) {
                    yield player.isAlive() && !JailService.isJailed(player)
                            && player.level().dimension().location().equals(task.dimension());
                }
                Entity entity = level.getEntity(task.subject());
                if (entity == null) {
                    yield accepted;
                }
                yield entity instanceof LivingEntity living && living.isAlive() && !living.isRemoved()
                        && dev.otectus.mcacrime.enforcement.NpcArrestService.arrestableSuspect(server, living);
            }
            case RESCUE -> {
                if (task.subject() == null) {
                    yield false;
                }
                CustodyRecord custody = data.getCustody(task.subject());
                if (custody == null || custody.isLawful()) {
                    yield false;
                }
                Entity captive = level.getEntity(task.subject());
                if (captive == null) {
                    yield accepted;
                }
                if (!captive.isAlive() || captive.isRemoved()) {
                    yield false;
                }
                yield accepted || McaHandles.villageAt(level, captive.blockPosition()).orElse(-1) == task.villageId();
            }
            case RECOVER -> {
                if (task.subject() == null) {
                    yield false;
                }
                boolean hasRecoverable = false;
                for (var goods : data.stolenGoodsByThief(task.subject())) {
                    if (goods.recoverable()) {
                        hasRecoverable = true;
                        break;
                    }
                }
                if (!hasRecoverable) {
                    yield false;
                }
                Entity holder = level.getEntity(task.subject());
                if (holder == null) {
                    yield accepted;
                }
                yield holder instanceof LivingEntity living && living.isAlive() && !living.isRemoved()
                        && !(holder instanceof ServerPlayer)
                        && dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider.countRecoverableDisplayable(living) > 0
                        && dev.otectus.mcacrime.enforcement.NpcArrestService.arrestableSuspect(server, living);
            }
            case INTERVIEW -> {
                if (task.subject() == null || task.caseId() == null) {
                    yield false;
                }
                boolean hasPending = false;
                for (CrimeObservation obs : data.observationsBy(task.subject())) {
                    if (task.caseId().equals(obs.incidentId()) && obs.pending() && !obs.expired(now)) {
                        hasPending = true;
                        break;
                    }
                }
                if (!hasPending) {
                    yield false;
                }
                if (data.recordById(task.caseId()).map(r -> !r.actionable()).orElse(false)) {
                    yield false;
                }
                Entity witness = level.getEntity(task.subject());
                if (witness == null) {
                    yield accepted;
                }
                yield witness instanceof LivingEntity living && living.isAlive() && !living.isRemoved()
                        && (accepted || ReportService.canInterviewWitness(server, living));
            }
        };
    }

    private static void retireTask(@Nullable MinecraftServer server, GuardStore store, GuardTask task,
                                   String notifyKey) {
        if (server == null || store == null || task == null) {
            return;
        }
        boolean wasAccepted = task.state() == GuardTask.State.ACCEPTED;
        UUID assigneeId = task.assignee();
        store.put(task.finish(GuardTask.State.ENDED));
        if (wasAccepted && assigneeId != null && task.subject() != null) {
            releaseOfficerCustody(server, assigneeId, task.subject());
        }
        if (wasAccepted && assigneeId != null) {
            ServerPlayer assignee = server.getPlayerList().getPlayer(assigneeId);
            if (assignee != null) {
                if (!notifyKey.isEmpty()) {
                    assignee.sendSystemMessage(Component.translatable(notifyKey).withStyle(ChatFormatting.YELLOW));
                }
                syncTo(assignee);
            }
        }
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

    /** A street-level walkable route through the village (0.8.1). */
    static List<BlockPos> patrolRoute(ServerLevel level, GuardCommission commission) {
        return patrolRoute(level, commission, level.getGameTime() / 6000L).points();
    }

    static PatrolPointFinder.Route patrolRoute(ServerLevel level, GuardCommission commission, long seed) {
        return PatrolPointFinder.generateRoute(level, commission.villageId(), seed, patrolWaypoints());
    }

    /** Takes an open task. One at a time. */
    public static Result accept(ServerPlayer officer, String shortId) {
        if (officer == null || !officer.isAlive() || officer.isRemoved() || officer.isSpectator()) {
            return Result.no("mcacrime.guard.not_on_duty");
        }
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
        ResourceLocation officerDim = officer.level().dimension().location();
        for (GuardTask task : store.tasks()) {
            if (task.shortId().equalsIgnoreCase(shortId) || task.id().toString().equalsIgnoreCase(shortId)) {
                if (!task.live(now) || task.state() != GuardTask.State.OPEN || task.villageId() != commission.villageId()
                        || !task.dimension().equals(commission.dimension()) || !task.dimension().equals(officerDim)) {
                    return Result.no("mcacrime.guard.accept.gone");
                }
                if (officer.level() instanceof ServerLevel level
                        && !isTaskValid(level, CrimeWorldData.get(officer.getServer()), task, now)) {
                    retireTask(officer.getServer(), store, task, "");
                    return Result.no("mcacrime.guard.accept.gone");
                }
                GuardTask accepted = task.accept(officer.getUUID());
                store.put(accepted);
                if (accepted.caseId() != null && (accepted.kind() == GuardTask.Kind.INTERVIEW
                        || accepted.kind() == GuardTask.Kind.RECOVER)) {
                    dev.otectus.mcacrime.news.CrimeNewsService.onInvestigationOpened(
                            officer.getServer(), accepted.caseId(), now);
                }
                syncTo(officer, accepted.kind() == GuardTask.Kind.PATROL ? 100 : 0, null);
                if (accepted.kind() == GuardTask.Kind.PATROL && !accepted.waypoints().isEmpty()) {
                    announcePatrolStart(officer, store, commission, accepted, now);
                }
                return Result.ok("mcacrime.guard.accept.done", describe(officer.getServer(), accepted));
            }
        }
        return Result.no("mcacrime.guard.accept.unknown", shortId);
    }

    private static void announcePatrolStart(ServerPlayer officer, GuardStore store, GuardCommission commission,
                                            GuardTask task, long now) {
        int idx = Math.min(task.progress(), task.waypoints().size() - 1);
        BlockPos first = task.waypoints().get(idx);
        String label = formatWaypointLabel(task, idx);
        int dist = horizontalDistance(officer.blockPosition(), first);
        String dir = PatrolPointFinder.cardinalDirection(officer.blockPosition(), first);
        officer.sendSystemMessage(Component.translatable("mcacrime.guard.patrol.start_guide",
                task.waypoints().size(), commission.villageName(), idx + 1, label,
                first.getX(), first.getY(), first.getZ(), dir, dist).withStyle(ChatFormatting.AQUA));
        long lastPatrol = store.lastPatrol(officer.getUUID());
        if (lastPatrol != Long.MIN_VALUE && now - lastPatrol < patrolCooldownTicks()) {
            long mins = Math.max(1L, (patrolCooldownTicks() - (now - lastPatrol)) / 1200L);
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.patrol.cooldown_warn", mins)
                    .withStyle(ChatFormatting.YELLOW));
        }
        officer.sendSystemMessage(Component.translatable("mcacrime.guard.patrol.hint")
                .withStyle(ChatFormatting.GRAY));
        CrimeSounds.toPlayer(officer, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.7F, 1.1F);
    }

    /** Gives the officer's task back to the board. */
    public static Result abandon(ServerPlayer officer) {
        boolean dropped = abandonTask(officer.getServer(), officer.getUUID(), true);
        if (dropped) {
            syncTo(officer);
        }
        return dropped ? Result.ok("mcacrime.guard.abandon.done") : Result.no("mcacrime.guard.abandon.none");
    }

    /** Re-announces and pulses the active patrol waypoint (or shows current task). */
    public static Result ping(ServerPlayer officer) {
        GuardCommission commission = onDuty(officer);
        if (commission == null) {
            return Result.no("mcacrime.guard.not_on_duty");
        }
        GuardTask task = currentTask(officer).orElse(null);
        if (task == null) {
            return Result.no("mcacrime.guard.abandon.none");
        }
        syncTo(officer, 100, null);
        if (task.kind() == GuardTask.Kind.PATROL && task.progress() < task.waypoints().size()) {
            BlockPos next = task.waypoints().get(task.progress());
            String label = formatWaypointLabel(task, task.progress());
            int dist = horizontalDistance(officer.blockPosition(), next);
            String dir = PatrolPointFinder.cardinalDirection(officer.blockPosition(), next);
            CrimeSounds.toPlayer(officer, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.75F, 1.25F);
            return Result.ok("mcacrime.guard.patrol.ping", task.progress() + 1, task.waypoints().size(),
                    label, next.getX(), next.getY(), next.getZ(), dir, dist);
        }
        MinecraftServer server = officer.getServer();
        if (server != null && task.subject() != null && officer.level() instanceof ServerLevel level
                && level.dimension().location().equals(task.dimension())) {
            CrimeWorldData data = CrimeWorldData.get(server);
            CustodyRecord custody = data.getCustody(task.subject());
            boolean holding = custody != null && custody.isLawful()
                    && custody.getOwner().type() == CustodyOwnerType.OFFICER
                    && custody.getOwner().ownerUuid().map(officer.getUUID()::equals).orElse(false);
            if (holding && task.kind() == GuardTask.Kind.ARREST) {
                LivingEntity guard = nearestGuard(level, officer.position(), commission.villageId(), 96.0D);
                CrimeSounds.toPlayer(officer, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.75F, 1.25F);
                if (guard != null) {
                    BlockPos pos = guard.blockPosition();
                    return Result.ok("mcacrime.guard.ping.handover_guard", guard.getDisplayName(),
                            PatrolPointFinder.cardinalDirection(officer.blockPosition(), pos),
                            horizontalDistance(officer.blockPosition(), pos),
                            pos.getX(), pos.getY(), pos.getZ());
                }
                return Result.ok("mcacrime.guard.ping.handover_no_guard", name(server, task.dimension(), task.subject()));
            }
            if (holding && task.kind() == GuardTask.Kind.RECOVER) {
                Entity found = level.getEntity(task.subject());
                int remaining = found instanceof LivingEntity living
                        ? dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider.countRecoverableDisplayable(living)
                        : 0;
                CrimeSounds.toPlayer(officer, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.75F, 1.25F);
                return Result.ok("mcacrime.guard.ping.recover_frisk",
                        name(server, task.dimension(), task.subject()), remaining);
            }
            Entity target = level.getEntity(task.subject());
            if (target != null && target.isAlive() && !target.isRemoved()) {
                BlockPos pos = target.blockPosition();
                CrimeSounds.toPlayer(officer, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.75F, 1.25F);
                return Result.ok("mcacrime.guard.ping.subject_spotted", target.getDisplayName(),
                        PatrolPointFinder.cardinalDirection(officer.blockPosition(), pos),
                        horizontalDistance(officer.blockPosition(), pos),
                        pos.getX(), pos.getY(), pos.getZ());
            }
            return Result.ok("mcacrime.guard.ping.subject_unseen",
                    name(server, task.dimension(), task.subject()), commission.villageName());
        }
        return Result.ok("mcacrime.guard.status.task", describe(officer.getServer(), task));
    }

    private static final long REROLL_COOLDOWN_TICKS = 600L;
    private static final java.util.Map<UUID, Long> LAST_REROLL = new java.util.concurrent.ConcurrentHashMap<>();

    /** Replaces a broken or inconvenient patrol with a fresh validated route for the officer's village. */
    public static Result rerollPatrol(ServerPlayer officer) {
        GuardCommission commission = onDuty(officer);
        if (commission == null) {
            return Result.no("mcacrime.guard.not_on_duty");
        }
        if (!(officer.level() instanceof ServerLevel level) || !level.dimension().location().equals(commission.dimension())) {
            return Result.no("mcacrime.guard.patrol.wrong_dimension", commission.villageName());
        }
        GuardStore store = store(officer.getServer());
        if (store == null || !ServerMutationGate.allows(officer.getServer())) {
            return Result.no("mcacrime.guard.read_only");
        }
        GuardTask current = currentTask(officer).orElse(null);
        if (current != null && current.kind() != GuardTask.Kind.PATROL) {
            return Result.no("mcacrime.guard.accept.busy", current.shortId());
        }
        long now = level.getGameTime();
        Long previousReroll = LAST_REROLL.get(officer.getUUID());
        if (previousReroll != null && now >= previousReroll && now - previousReroll < REROLL_COOLDOWN_TICKS) {
            long remainingSeconds = Math.max(1L, (REROLL_COOLDOWN_TICKS - (now - previousReroll) + 19L) / 20L);
            return Result.no("mcacrime.guard.patrol.reroll_cooldown", remainingSeconds);
        }
        if (current != null) {
            store.removeTask(current.id());
        }
        for (GuardTask existing : store.tasks()) {
            if (existing.kind() == GuardTask.Kind.PATROL && existing.state() == GuardTask.State.OPEN
                    && existing.villageId() == commission.villageId() && existing.dimension().equals(commission.dimension())) {
                store.removeTask(existing.id());
            }
        }
        PatrolPointFinder.Route route = patrolRoute(level, commission, now ^ System.nanoTime());
        if (route.points().size() < 2) {
            syncTo(officer);
            return Result.no("mcacrime.guard.patrol.reroll_failed");
        }
        if (LAST_REROLL.size() > 1024) {
            LAST_REROLL.clear();
        }
        LAST_REROLL.put(officer.getUUID(), now);
        GuardTask fresh = new GuardTask(UUID.randomUUID(), commission.dimension(), commission.villageId(),
                GuardTask.Kind.PATROL, null, null, route.points(), route.labels(), 0, officer.getUUID(),
                GuardTask.State.ACCEPTED, now, now + taskExpiryTicks(), 0);
        store.put(fresh);
        syncTo(officer, 100, null);
        announcePatrolStart(officer, store, commission, fresh, now);
        return Result.ok("mcacrime.guard.patrol.rerolled", fresh.waypoints().size());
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
            CustodyService.releaseQuiet(server, subject, CustodyReleaseReason.ADMIN);
            TetherService.detachHeldBy(server, officer, TetherService.DetachReason.RELEASED);
        }
    }

    /** Releases any suspect held under an officer's task when the officer dies; patrols survive death. */
    static void onOfficerDeath(ServerPlayer officer) {
        if (officer == null || officer.getServer() == null) {
            return;
        }
        GuardStore store = store(officer.getServer());
        if (store == null || !ServerMutationGate.allows(officer.getServer())) {
            return;
        }
        for (GuardTask task : store.tasks()) {
            if (task.heldBy(officer.getUUID()) && task.subject() != null) {
                releaseOfficerCustody(officer.getServer(), officer.getUUID(), task.subject());
            }
        }
        syncTo(officer);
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

    /** Whether the officer's current task authorises access to the lock at {@code pos}: their village's jail in that dimension only. */
    public static boolean taskAuthorisesAccess(ServerPlayer officer, ResourceLocation dimension, BlockPos pos) {
        return dev.otectus.mcacrime.facility.PrisonKeys.escortDoor(officer, dimension, pos);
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
            GuardTask task = currentTask(officer).orElse(null);
            String capturedKey = task != null && task.kind() == GuardTask.Kind.RECOVER
                    ? "mcacrime.guard.captured.recover" : "mcacrime.guard.captured";
            officer.sendSystemMessage(Component.translatable(capturedKey, subject.getDisplayName()));
            // The capture is a scene the server saw: it is attached to the case the task serves (0.8.0 review I1).
            if (task != null && task.caseId() != null) {
                dev.otectus.mcacrime.evidence.EvidenceService.attachScene(
                        officer.serverLevel(), task.caseId(), "capture", subject.blockPosition(), officer.getUUID(),
                        subject);
            }
            syncTo(officer);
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
        if (!(officer.level() instanceof ServerLevel level)
                || !level.dimension().location().equals(commission.dimension())) {
            return Result.no("mcacrime.guard.handover.no_task");
        }
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(task.subject());
        Entity found = level.getEntity(task.subject());
        if (!(found instanceof LivingEntity subject) || !subject.isAlive() || subject.isRemoved()
                || custody == null || !custody.isLawful()
                || custody.getOwner().type() != CustodyOwnerType.OFFICER && custody.getOwner().type() != CustodyOwnerType.BOUNTY_HUNTER
                || !custody.getOwner().ownerUuid().map(officer.getUUID()::equals).orElse(false)) {
            return Result.no("mcacrime.guard.handover.not_held");
        }
        LivingEntity receiving = guard != null && recruits(guard, commission.villageId()) ? guard
                : nearestGuard(level, officer.position(), commission.villageId(), HANDOVER_RADIUS);
        if (receiving == null || receiving.distanceToSqr(officer) > HANDOVER_RADIUS * HANDOVER_RADIUS) {
            return Result.no("mcacrime.guard.handover.no_guard");
        }
        if (subject.distanceToSqr(officer) > HANDOVER_RADIUS * HANDOVER_RADIUS
                || subject.distanceToSqr(receiving) > HANDOVER_RADIUS * HANDOVER_RADIUS) {
            return Result.no("mcacrime.guard.handover.subject_too_far", subject.getDisplayName(),
                    (int) HANDOVER_RADIUS);
        }
        boolean bounty = custody.getOwner().type() == CustodyOwnerType.BOUNTY_HUNTER;
        boolean fugitive = subject instanceof ServerPlayer target && JailService.sentencePaused(target);
        boolean delivered;
        if (subject instanceof ServerPlayer suspect) {
            var outcome = ArrestService.arrest(suspect, receiving, ArrestService.Cause.DELIVERED);
            delivered = outcome == ArrestService.Outcome.ARRESTED || outcome == ArrestService.Outcome.ALREADY_SERVING;
            if (!delivered) {
                return Result.no("mcacrime.guard.handover.refused", Component.translatable("mcacrime.guard.handover.outcome."
                        + outcome.name().toLowerCase(Locale.ROOT)));
            }
            TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
        } else {
            CrimeRecord charge = task.caseId() == null ? null : data.recordById(task.caseId()).orElse(null);
            if (charge == null && task.kind() == GuardTask.Kind.RECOVER) {
                List<dev.otectus.mcacrime.state.world.StolenGoodsRecord> held = data.stolenGoodsByThief(subject.getUUID());
                int moved = dev.otectus.mcacrime.mug.npc.StolenGoodsLedger.escrowAll(data, subject.getUUID(),
                        level.getGameTime());
                if (moved > 0) {
                    java.util.Set<UUID> ownersToDeliver = new java.util.LinkedHashSet<>();
                    for (var entry : held) {
                        if (data.stolenGoods(entry.transactionId()) == null) {
                            dev.otectus.mcacrime.evidence.EvidenceService.attachRecoveredGoods(
                                    level, entry, officer.getUUID());
                            dev.otectus.mcacrime.news.CrimeNewsService.recovered(
                                    server, entry.transactionId(), subject.getUUID(), entry.owner());
                            ownersToDeliver.add(entry.owner());
                        }
                    }
                    for (UUID owner : ownersToDeliver) {
                        ServerPlayer ownerPlayer = server.getPlayerList().getPlayer(owner);
                        if (ownerPlayer != null && ownerPlayer.isAlive()) {
                            dev.otectus.mcacrime.engine.CrimeReconciler.deliverEscrow(ownerPlayer, server);
                        } else {
                            dev.otectus.mcacrime.npccrime.NpcEscrowDelivery.deliverForOwner(server, owner);
                        }
                    }
                }
                CustodyService.releaseQuiet(server, subject.getUUID(), CustodyReleaseReason.ADMIN);
                TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
                if (moved > 0) {
                    return complete(officer, task, rewardFor(task), "");
                }
                GuardStore recoverStore = store(server);
                if (recoverStore != null) {
                    recoverStore.put(task.finish(GuardTask.State.ENDED));
                }
                syncTo(officer);
                return Result.no("mcacrime.guard.task.stale");
            }
            if (charge == null || !charge.actionable()) {
                GuardStore staleStore = store(server);
                if (staleStore != null) {
                    staleStore.put(task.finish(GuardTask.State.ENDED));
                }
                CustodyService.releaseQuiet(server, subject.getUUID(), CustodyReleaseReason.ADMIN);
                TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
                syncTo(officer);
                return Result.no("mcacrime.guard.handover.refused",
                        Component.translatable("mcacrime.guard.handover.outcome.no_sentence"));
            }
            if (!dev.otectus.mcacrime.enforcement.NpcArrestService.canArrestFor(level, subject, receiving, charge, true)) {
                return Result.no("mcacrime.guard.handover.refused",
                        Component.translatable("mcacrime.guard.handover.outcome.refused"));
            }
            CustodyService.releaseQuiet(server, subject.getUUID(), CustodyReleaseReason.ADMIN);
            TetherService.detachHeldBy(server, officer.getUUID(), TetherService.DetachReason.RELEASED);
            delivered = dev.otectus.mcacrime.enforcement.NpcArrestService.arrestFor(level, subject,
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
        } else {
            long lastHandover = store.lastHandover(officer.getUUID(), subject.getUUID());
            if (lastHandover != Long.MIN_VALUE && now - lastHandover < REPEAT_HANDOVER_TICKS) {
                amount = 0L;
                note = "mcacrime.guard.note.repeat";
            } else {
                CrimeRecord charge = task.caseId() == null ? null : data.recordById(task.caseId()).orElse(null);
                if (charge != null && officer.getUUID().equals(charge.victim())) {
                    amount = 0L;
                    note = "mcacrime.guard.note.own_case";
                }
            }
        }
        store.noteHandover(officer.getUUID(), subject.getUUID(), now);
        return complete(officer, task, amount, note, null,
                task.kind() == GuardTask.Kind.ARREST && note.isEmpty() ? (fugitive ? "prison_recover" : "prison_escort") : null);
    }

    /** The officer interviewed {@code witness}: their statement reaches the village's guards and the case's evidence. */
    public static Result interview(ServerPlayer officer, LivingEntity witness) {
        GuardCommission commission = onDuty(officer);
        GuardTask task = currentTask(officer).orElse(null);
        if (commission == null || task == null || task.kind() != GuardTask.Kind.INTERVIEW
                || !witness.getUUID().equals(task.subject())) {
            return Result.no("mcacrime.guard.interview.no_task");
        }
        if (!(officer.level() instanceof ServerLevel level) || officer.distanceToSqr(witness) > 16.0D
                || !officer.hasLineOfSight(witness)) {
            return Result.no("mcacrime.guard.interview.too_far");
        }
        MinecraftServer server = level.getServer();
        if (!ReportService.canInterviewWitness(server, witness)) {
            return Result.no("mcacrime.guard.interview.unavailable");
        }
        long now = level.getGameTime();
        CrimeWorldData data = CrimeWorldData.get(server);
        List<CrimeObservation> matching = new ArrayList<>();
        for (CrimeObservation observation : data.observationsBy(witness.getUUID())) {
            if (observation.incidentId().equals(task.caseId()) && observation.pending() && !observation.expired(now)) {
                matching.add(observation);
            }
        }
        if (matching.isEmpty()) {
            retireTask(server, store(server), task, "");
            syncTo(officer);
            return Result.no("mcacrime.guard.interview.nothing");
        }
        CrimeObservation primary = matching.get(0);
        // The statement is attached to the case either way: what the witness saw, never more.
        dev.otectus.mcacrime.evidence.EvidenceService.attachWitnessAccount(level, primary, officer.getUUID());
        if (primary.suspectedActorId() != null && task.caseId() != null) {
            var attr = primary.confidence() >= McaCrimeConfig.COMMON.reportConfidenceThreshold.get()
                    ? dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.PUBLICLY_IDENTIFIED
                    : dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.LEAD_ONLY;
            dev.otectus.mcacrime.ledger.CaseAttributionService.promote(
                    server, task.caseId(), attr, null, now);
        }
        // File directly with the witness as reporter so the observation moves out of PENDING and cannot
        // regenerate endlessly on the guard board (0.9.8).
        CrimeCommunityKey jurisdiction = new CrimeCommunityKey(commission.dimension(), commission.villageId());
        Optional<dev.otectus.mcacrime.memory.CrimeReport> filed = Optional.empty();
        for (CrimeObservation obs : matching) {
            Optional<dev.otectus.mcacrime.memory.CrimeReport> next = ReportService.fileFromInterview(
                    level, witness, obs, jurisdiction);
            if (filed.isEmpty() && next.isPresent()) {
                filed = next;
            }
        }
        boolean stillPending = data.observation(primary.observationId())
                .map(obs -> obs.pending() && !obs.expired(now))
                .orElse(false);
        if (stillPending) {
            return Result.no("mcacrime.guard.read_only");
        }
        if (filed.isPresent() && level.dimension().location().equals(commission.dimension())) {
            LivingEntity guard = nearestGuard(level, witness.position(), commission.villageId(), 32.0D);
            if (guard != null) {
                ReportService.pursueCriminalSuspect(level, guard, filed.get(), primary);
            }
        }
        sendInterviewSummary(officer, server, commission.dimension(), witness, primary);
        return complete(officer, task, rewardFor(task), "");
    }

    private static void sendInterviewSummary(ServerPlayer officer, MinecraftServer server,
                                             ResourceLocation dimension, LivingEntity witness,
                                             CrimeObservation statement) {
        Component crimeName = Component.translatableWithFallback(dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.translationKey(statement.actionId()),
                            dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.display(statement.actionId()));
        int confidencePct = (int) Math.round(statement.confidence() * 100.0D);
        if (statement.suspectedActorId() != null) {
            Component suspectName = name(server, dimension, statement.suspectedActorId());
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.interview.summary",
                    witness.getDisplayName(), crimeName, suspectName, confidencePct)
                    .withStyle(ChatFormatting.AQUA));
        } else {
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.interview.summary_unknown",
                    witness.getDisplayName(), crimeName, confidencePct)
                    .withStyle(ChatFormatting.AQUA));
        }
    }

    /** Called when an officer opens a lawful frisk screen on their recovery task's subject. */
    public static void onLawfulSearchOpened(ServerPlayer officer, LivingEntity subject,
                                            dev.otectus.mcacrime.frisk.FriskSession session) {
        GuardTask task = currentTask(officer).orElse(null);
        if (onDuty(officer) == null || task == null || task.kind() != GuardTask.Kind.RECOVER
                || !subject.getUUID().equals(task.subject())) {
            return;
        }
        int stolenCount = dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider.countRecoverableDisplayable(subject);
        if (stolenCount > 0) {
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.recover.search_hint", stolenCount)
                    .withStyle(ChatFormatting.GOLD));
            syncTo(officer);
        } else {
            retireTask(officer.getServer(), store(officer.getServer()), task, "mcacrime.guard.task.stale");
            session.markReleaseOfficerCustodyOnClose();
        }
    }

    /** Called after an officer confiscates a stolen item during a lawful search; completes only when cleared. */
    public static void onStolenGoodsSeized(ServerPlayer officer, LivingEntity subject,
                                           dev.otectus.mcacrime.frisk.FriskSession session) {
        GuardTask task = currentTask(officer).orElse(null);
        if (onDuty(officer) == null || task == null || task.kind() != GuardTask.Kind.RECOVER
                || !subject.getUUID().equals(task.subject())) {
            return;
        }
        int remaining = dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider.countRecoverableDisplayable(subject);
        if (remaining > 0) {
            officer.displayClientMessage(Component.translatable("mcacrime.guard.recover.remaining", remaining), true);
            syncTo(officer);
            return;
        }
        Result result = complete(officer, task, rewardFor(task), "");
        officer.sendSystemMessage(result.message());
        officer.sendSystemMessage(Component.translatable("mcacrime.guard.recover.release_hint",
                subject.getDisplayName()).withStyle(ChatFormatting.GREEN));
        session.markReleaseOfficerCustodyOnClose();
    }

    /** Releases completed recovery custody once the officer closes the frisk menu. */
    public static void onFriskMenuClosed(@Nullable ServerPlayer searcher,
                                         @Nullable dev.otectus.mcacrime.frisk.FriskSession session) {
        if (searcher == null || session == null || !session.releaseOfficerCustodyOnClose()
                || searcher.getServer() == null || session.target() == null) {
            return;
        }
        GuardTask current = currentTask(searcher).orElse(null);
        if (current != null && (current.kind() == GuardTask.Kind.ARREST || current.kind() == GuardTask.Kind.RECOVER)
                && session.target().equals(current.subject())) {
            return;
        }
        releaseOfficerCustody(searcher.getServer(), searcher.getUUID(), session.target());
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
        return complete(officer, task, amount, note, null);
    }

    static Result complete(ServerPlayer officer, GuardTask task, long amount, String note,
                           @Nullable BlockPos lastReachedPos) {
        return complete(officer, task, amount, note, lastReachedPos, null);
    }

    private static Result complete(ServerPlayer officer, GuardTask task, long amount, String note,
                                   @Nullable BlockPos lastReachedPos, @Nullable String signal) {
        MinecraftServer server = officer.getServer();
        GuardStore store = store(server);
        if (store == null) {
            return Result.no("mcacrime.guard.read_only");
        }
        store.put(task.finish(GuardTask.State.DONE));
        GuardCommission commission = store.commission(officer.getUUID());
        if (amount > 0L && commission != null && commission.active()) {
            commission = commission.withCompletedTask();
            store.put(commission);
        }
        long now = server.overworld().getGameTime();
        if (store.record(new GuardReward(task.id(), officer.getUUID(), amount, 0L, task.kind().id(), note, now,
                Currencies.active().id().toString()))) {
            if (signal != null) dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(officer, signal);
            deliver(officer, store);
        }
        if (!note.isEmpty()) {
            officer.sendSystemMessage(Component.translatable(note).withStyle(ChatFormatting.GRAY));
        }
        if (commission != null) {
            officer.sendSystemMessage(Component.translatable("mcacrime.guard.shift_summary",
                    Component.translatable(commission.rank().translationKey()), commission.completedTasks())
                    .withStyle(ChatFormatting.DARK_AQUA));
        }
        syncTo(officer, 0, lastReachedPos);
        return Result.ok("mcacrime.guard.task.done", Component.translatable("mcacrime.guard.kind." + task.kind().id()));
    }

    /** Pays whatever is owed to {@code officer}, as far as their inventory and each reward's currency allow. */
    static long deliver(ServerPlayer officer, GuardStore store) {
        long total = 0L;
        for (GuardReward reward : store.rewardsFor(officer.getUUID())) {
            if (reward.settled()) {
                continue;
            }
            Currency currency = rewardCurrency(reward);
            if (currency == null) {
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

    @Nullable
    private static Currency rewardCurrency(GuardReward reward) {
        if (reward.currency().isEmpty()) {
            return Currencies.active();
        }
        ResourceLocation parsed = ResourceLocation.tryParse(reward.currency());
        return parsed == null ? null : Currencies.byId(parsed).orElse(null);
    }

    /** {@code /crime guard collect}: whatever is still owed. */
    public static long collect(ServerPlayer officer) {
        GuardStore store = store(officer.getServer());
        long paid = store == null || !ServerMutationGate.allows(officer.getServer()) ? 0L : deliver(officer, store);
        if (paid > 0L) {
            syncTo(officer);
        }
        return paid;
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

    /** Once a second: patrol progress, task expiry, and commissions whose village is gone. */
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
        if (++villageCheckCounter >= 5) {
            villageCheckCounter = 0;
            expireTasks(server, store, now);
            validateAcceptedTasks(server, store, now);
            sweepOrphanedOfficerCustody(server, store, now);
            if (McaHandles.available()) {
                for (GuardCommission commission : store.commissions()) {
                    if (!commission.active()) {
                        continue;
                    }
                    ServerLevel level = JailService.resolveLevel(server, commission.dimension());
                    if (level != null && McaHandles.village(level, commission.villageId()) == null) {
                        end(server, commission, GuardCommission.Status.RESIGNED,
                                "mcacrime.guard.reason.village_gone");
                    }
                }
            }
        }
        for (ServerPlayer officer : server.getPlayerList().getPlayers()) {
            GuardTask task = currentTask(officer).orElse(null);
            if (task == null || task.kind() != GuardTask.Kind.PATROL || onDuty(officer) == null
                    || !officer.level().dimension().location().equals(task.dimension())) {
                continue;
            }
            if (task.progress() >= task.waypoints().size()) {
                continue;
            }
            int idx = task.progress();
            BlockPos next = task.waypoints().get(idx);
            BlockPos snapped = PatrolPointFinder.resnapIfNeeded(officer.serverLevel(), next);
            if (!snapped.equals(next)) {
                task = task.withWaypoint(idx, snapped);
                store.put(task);
                next = snapped;
                syncTo(officer);
            }
            double dx = officer.getX() - (next.getX() + 0.5D);
            double dz = officer.getZ() - (next.getZ() + 0.5D);
            if (dx * dx + dz * dz > WAYPOINT_RADIUS * WAYPOINT_RADIUS
                    || Math.abs(officer.getY() - next.getY()) > WAYPOINT_VERTICAL_RADIUS) {
                continue;
            }
            officer.serverLevel().sendParticles(officer, ParticleTypes.HAPPY_VILLAGER, true,
                    next.getX() + 0.5D, next.getY() + 1.0D, next.getZ() + 0.5D, 12, 0.45D, 0.45D, 0.45D, 0.04D);
            GuardTask advanced = task.advance();
            store.put(advanced);
            if (advanced.progress() >= advanced.waypoints().size()) {
                long lastPatrol = store.lastPatrol(officer.getUUID());
                boolean cooled = lastPatrol == Long.MIN_VALUE || now - lastPatrol >= patrolCooldownTicks();
                if (cooled) {
                    store.notePatrol(officer.getUUID(), now);
                }
                CrimeSounds.toPlayer(officer, SoundEvents.PLAYER_LEVELUP, 0.75F, 1.15F);
                officer.sendSystemMessage(complete(officer, advanced, cooled ? rewardFor(advanced) : 0L,
                        cooled ? "" : "mcacrime.guard.note.patrol_cooldown", next).message());
            } else {
                BlockPos after = advanced.waypoints().get(advanced.progress());
                CrimeSounds.toPlayer(officer, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7F, 1.25F);
                officer.displayClientMessage(Component.translatable("mcacrime.guard.patrol.next",
                        advanced.progress(), advanced.waypoints().size(), after.getX(), after.getY(), after.getZ()), true);
                String label = formatWaypointLabel(advanced, advanced.progress());
                int dist = horizontalDistance(officer.blockPosition(), after);
                String dir = PatrolPointFinder.cardinalDirection(officer.blockPosition(), after);
                officer.sendSystemMessage(Component.translatable("mcacrime.guard.patrol.next_chat",
                        advanced.progress(), advanced.waypoints().size(), label, after.getX(), after.getY(),
                        after.getZ(), dir, dist).withStyle(ChatFormatting.AQUA));
                syncTo(officer, 40, next);
            }
        }
    }

    private static void expireTasks(MinecraftServer server, GuardStore store, long now) {
        for (GuardTask task : store.tasks()) {
            if (task.state() == GuardTask.State.ACCEPTED && now >= task.expiresAt()) {
                retireTask(server, store, task, "mcacrime.guard.task.expired");
            }
        }
    }

    private static void validateAcceptedTasks(MinecraftServer server, GuardStore store, long now) {
        CrimeWorldData data = CrimeWorldData.get(server);
        for (GuardTask task : store.tasks()) {
            if (task.state() != GuardTask.State.ACCEPTED || !task.live(now)) {
                continue;
            }
            ServerLevel level = JailService.resolveLevel(server, task.dimension());
            if (level != null && !isTaskValid(level, data, task, now)) {
                retireTask(server, store, task, "mcacrime.guard.task.stale");
            }
        }
    }

    private static void sweepOrphanedOfficerCustody(MinecraftServer server, GuardStore store, long now) {
        CrimeWorldData data = CrimeWorldData.get(server);
        var sessions = dev.otectus.mcacrime.restraint.SessionRegistry.server();
        for (CustodyRecord custody : data.custodyRecords()) {
            if (!custody.isLawful() || custody.getOwner().type() != CustodyOwnerType.OFFICER) {
                continue;
            }
            UUID officerId = custody.getOwner().ownerUuid().orElse(null);
            if (officerId == null) {
                continue;
            }
            ServerPlayer officer = server.getPlayerList().getPlayer(officerId);
            GuardCommission commission = store.commission(officerId);
            boolean activeHold = officer != null && commission != null && commission.active() && commission.onDuty();
            if (activeHold) {
                boolean hasMatchingTask = false;
                for (GuardTask task : store.tasks()) {
                    if (task.heldBy(officerId) && task.live(now)
                            && (task.kind() == GuardTask.Kind.ARREST || task.kind() == GuardTask.Kind.RECOVER)
                            && custody.getCaptive().equals(task.subject())) {
                        hasMatchingTask = true;
                        break;
                    }
                }
                if (!hasMatchingTask) {
                    activeHold = sessions.forActor(officerId)
                            .filter(dev.otectus.mcacrime.frisk.FriskSession.class::isInstance)
                            .map(dev.otectus.mcacrime.frisk.FriskSession.class::cast)
                            .filter(fs -> custody.getCaptive().equals(fs.target()))
                            .isPresent();
                }
            }
            if (!activeHold) {
                CustodyService.releaseQuiet(server, custody.getCaptive(), CustodyReleaseReason.ADMIN);
                TetherService.detachHeldBy(server, officerId, TetherService.DetachReason.RELEASED);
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
        var maintenance = dev.otectus.mcacrime.facility.PrisonBoard.requests(officer);
        lines.addAll(maintenance);
        if (tasks.isEmpty() && maintenance.isEmpty()) {
            lines.add(Component.translatable("mcacrime.guard.board.empty").withStyle(ChatFormatting.GRAY));
        }
        for (GuardTask task : tasks) {
            MutableComponent line = Component.literal(task.shortId() + " ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(describe(officer.getServer(), task).copy().withStyle(ChatFormatting.WHITE));
            if (task.heldBy(officer.getUUID())) {
                line.append(Component.literal(" ")).append(Component.translatable("mcacrime.guard.board.yours")
                        .withStyle(ChatFormatting.GREEN));
                line.append(Component.literal(" ")).append(clickableCommand(
                        "mcacrime.guard.board.locate", "/crime guard ping", ChatFormatting.AQUA));
                line.append(Component.literal(" ")).append(clickableCommand(
                        "mcacrime.guard.board.abandon", "/crime guard abandon", ChatFormatting.YELLOW));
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

    /** Syncs the player's current guard commission and active task state to their client. */
    public static void syncTo(@Nullable ServerPlayer player) {
        syncTo(player, 0, null);
    }

    public static void syncTo(@Nullable ServerPlayer player, int pingTicks, @Nullable BlockPos lastReachedPos) {
        if (player == null || player.getServer() == null) {
            return;
        }
        CrimeNetwork.sendGuardStatus(player, buildStatusPacket(player.getServer(), player, pingTicks, lastReachedPos));
    }

    public static GuardStatusS2CPacket buildStatusPacket(MinecraftServer server, ServerPlayer player,
                                                         int pingTicks, @Nullable BlockPos lastReachedPos) {
        GuardStore store = store(server);
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission == null) {
            return GuardStatusS2CPacket.empty();
        }
        long owed = 0L;
        for (GuardReward reward : store.rewardsFor(player.getUUID())) {
            owed += reward.owed();
        }
        GuardTask task = currentTask(player).orElse(null);
        long now = player.level().getGameTime();
        boolean hasTask = task != null && commission.onDuty();
        long remaining = hasTask ? Math.max(0L, task.expiresAt() - now) : 0L;
        String summary = hasTask ? hudSummary(server, player, task) : "";
        return new GuardStatusS2CPacket(
                true,
                commission.status().name().toLowerCase(Locale.ROOT),
                commission.onDuty(),
                commission.villageName(),
                commission.rank().translationKey(),
                commission.completedTasks(),
                owed,
                hasTask,
                hasTask ? task.shortId() : "",
                hasTask ? task.kind().id() : "",
                hasTask ? task.dimension() : commission.dimension(),
                summary,
                remaining,
                hasTask ? task.progress() : 0,
                hasTask ? task.waypoints() : List.of(),
                hasTask ? task.waypointLabels() : List.of(),
                pingTicks,
                lastReachedPos
        );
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
        lines.add(Component.translatable("mcacrime.guard.status.rank",
                Component.translatable(commission.rank().translationKey()), commission.completedTasks(),
                payRateText()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(commission.onDuty()
                ? "mcacrime.guard.rules.on_duty" : "mcacrime.guard.rules.off_duty").withStyle(ChatFormatting.DARK_GRAY));
        if (!commission.reason().isEmpty() && !commission.active()) {
            lines.add(Component.translatable(commission.reason()).withStyle(ChatFormatting.GRAY));
        }
        currentTask(player).ifPresent(task -> {
            lines.add(Component.translatable("mcacrime.guard.status.task", describe(player.getServer(), task))
                    .withStyle(ChatFormatting.AQUA));
            if (task.kind() == GuardTask.Kind.PATROL) {
                appendPatrolWaypointLines(lines, player, task);
            }
        });
        java.util.Map<ResourceLocation, Long> owedByCurrency = new java.util.LinkedHashMap<>();
        for (GuardReward reward : store.rewardsFor(player.getUUID())) {
            if (reward.settled()) continue;
            Currency resolved = rewardCurrency(reward);
            ResourceLocation cid = resolved != null ? resolved.id()
                    : (reward.currency().isEmpty() ? Currencies.active().id() : ResourceLocation.tryParse(reward.currency()));
            if (cid != null) {
                owedByCurrency.merge(cid, reward.owed(), Long::sum);
            }
        }
        if (commission.active()) {
            if (!commission.onDuty()) {
                lines.add(clickableCommand("mcacrime.guard.status.btn_duty_on",
                        "/crime guard duty on", ChatFormatting.GREEN));
            } else {
                lines.add(clickableCommand("mcacrime.guard.status.btn_board",
                        "/crime guard board", ChatFormatting.AQUA));
            }
        }
        owedByCurrency.forEach((cid, amt) -> {
            if (amt > 0L) {
                Currency c = Currencies.byId(cid).orElse(Currencies.active());
                lines.add(Component.translatable("mcacrime.guard.owed", c.format(amt))
                        .append(Component.literal(" "))
                        .append(clickableCommand("mcacrime.guard.status.btn_collect",
                                "/crime guard collect", ChatFormatting.GOLD)));
            }
        });
        return lines;
    }

    private static Component clickableCommand(String key, String command, ChatFormatting color) {
        return Component.translatable(key).withStyle(Style.EMPTY.withColor(color).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    private static String hudSummary(MinecraftServer server, ServerPlayer player, GuardTask task) {
        if (task.kind() == GuardTask.Kind.PATROL || task.subject() == null) {
            return describe(server, task).getString();
        }
        Component subject = name(server, task.dimension(), task.subject());
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(task.subject());
        boolean holding = custody != null && custody.isLawful()
                && custody.getOwner().type() == CustodyOwnerType.OFFICER
                && custody.getOwner().ownerUuid().map(player.getUUID()::equals).orElse(false);
        return switch (task.kind()) {
            case ARREST -> Component.translatable(holding
                    ? "mcacrime.guard.hud.arrest.escort" : "mcacrime.guard.hud.arrest.detain", subject).getString();
            case RECOVER -> {
                if (holding) {
                    int remaining = 0;
                    ServerLevel level = JailService.resolveLevel(server, task.dimension());
                    Entity found = level == null ? null : level.getEntity(task.subject());
                    if (found instanceof LivingEntity living) {
                        remaining = dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider
                                .countRecoverableDisplayable(living);
                    }
                    yield Component.translatable("mcacrime.guard.hud.recover.search", subject, remaining).getString();
                }
                yield Component.translatable("mcacrime.guard.hud.recover.detain", subject).getString();
            }
            case INTERVIEW -> Component.translatable("mcacrime.guard.hud.interview", subject).getString();
            case RESCUE -> Component.translatable("mcacrime.guard.hud.rescue", subject).getString();
            default -> describe(server, task).getString();
        };
    }

    /** Concise guard duty lines included inside {@code /crime status}. */
    public static List<Component> crimeStatusLines(ServerPlayer player) {
        List<Component> lines = new ArrayList<>();
        GuardStore store = store(player.getServer());
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission == null) {
            return lines;
        }
        lines.add(Component.translatable("mcacrime.guard.status.line", commission.villageName(),
                Component.translatable("mcacrime.guard.status." + commission.status().name().toLowerCase(Locale.ROOT)),
                Component.translatable(commission.onDuty() ? "mcacrime.help.state.on" : "mcacrime.help.state.off")));
        currentTask(player).ifPresent(task -> {
            lines.add(Component.translatable("mcacrime.guard.status.task", describe(player.getServer(), task))
                    .withStyle(ChatFormatting.AQUA));
            if (task.kind() == GuardTask.Kind.PATROL) {
                appendPatrolWaypointLines(lines, player, task);
            }
        });
        return lines;
    }

    private static void appendPatrolWaypointLines(List<Component> lines, ServerPlayer player, GuardTask task) {
        boolean sameDim = player.level().dimension().location().equals(task.dimension());
        List<BlockPos> pts = task.waypoints();
        for (int i = 0; i < pts.size(); i++) {
            BlockPos pos = pts.get(i);
            String label = formatWaypointLabel(task, i);
            String stateKey = i < task.progress() ? "mcacrime.guard.patrol.wp.done"
                    : i == task.progress() ? "mcacrime.guard.patrol.wp.next"
                    : "mcacrime.guard.patrol.wp.pending";
            ChatFormatting color = i < task.progress() ? ChatFormatting.GREEN
                    : i == task.progress() ? ChatFormatting.GOLD : ChatFormatting.GRAY;
            if (sameDim) {
                int dist = horizontalDistance(player.blockPosition(), pos);
                String dir = PatrolPointFinder.cardinalDirection(player.blockPosition(), pos);
                lines.add(Component.translatable("mcacrime.guard.patrol.wp_line",
                        Component.translatable(stateKey), i + 1, label,
                        pos.getX(), pos.getY(), pos.getZ(), dir, dist).withStyle(color));
            } else {
                lines.add(Component.translatable("mcacrime.guard.patrol.wp_line_dim",
                        Component.translatable(stateKey), i + 1, label,
                        pos.getX(), pos.getY(), pos.getZ(), task.dimension().getPath()).withStyle(color));
            }
        }
        lines.add(Component.translatable("mcacrime.guard.patrol.actions_hint").withStyle(ChatFormatting.DARK_GRAY));
    }

    private static Component payRateText() {
        Currency currency = Currencies.active();
        try {
            McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
            int patrol = c.guardRewardPatrol.get();
            int handover = c.guardRewardHandover.get();
            int recovery = c.guardRewardRecovery.get();
            int rescue = c.guardRewardRescue.get();
            int investigation = c.guardRewardInvestigation.get();
            int min = Math.min(patrol, Math.min(handover, Math.min(recovery, Math.min(rescue, investigation))));
            int max = Math.max(patrol, Math.max(handover, Math.max(recovery, Math.max(rescue, investigation))));
            if (min == max) {
                return currency.format(min);
            }
            return Component.translatable("mcacrime.guard.pay_range", currency.format(min), currency.format(max));
        } catch (IllegalStateException notLoaded) {
            return Component.translatable("mcacrime.guard.pay_range", currency.format(2L), currency.format(8L));
        }
    }

    static String formatWaypointLabel(GuardTask task, int index) {
        String label = task.labelAt(index);
        return label.isEmpty() ? ("Point #" + (index + 1)) : label;
    }

    static int horizontalDistance(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        return (int) Math.round(Math.sqrt(dx * dx + dz * dz));
    }

    static Component name(MinecraftServer server, ResourceLocation dimension, UUID id) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return player.getDisplayName();
        }
        var cache = server.getProfileCache();
        if (cache != null) {
            var profile = cache.get(id);
            if (profile.isPresent()) {
                return Component.literal(profile.get().getName());
            }
        }
        ServerLevel level = JailService.resolveLevel(server, dimension);
        Entity entity = level == null ? null : level.getEntity(id);
        if (entity != null) {
            return entity.getDisplayName();
        }
        for (ServerLevel other : server.getAllLevels()) {
            Entity otherEntity = other.getEntity(id);
            if (otherEntity != null) {
                return otherEntity.getDisplayName();
            }
        }
        return Component.translatable("mcacrime.guard.someone");
    }

    static String reasonKey(GuardCommission commission) {
        return commission.reason().isEmpty() ? "mcacrime.guard.reason.unknown" : commission.reason();
    }

    // --- recruiting guards -----------------------------------------------------------------------------------------------

    /** Whether {@code entity} is an available guard who serves {@code villageId}. */
    static boolean recruits(LivingEntity entity, int villageId) {
        return EntitySelectors.isAvailableResponder(entity)
                && !McaCompat.isVillagerSleeping(entity)
                && !entity.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)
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
