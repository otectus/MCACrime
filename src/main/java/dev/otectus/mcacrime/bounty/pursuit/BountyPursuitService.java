package dev.otectus.mcacrime.bounty.pursuit;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.config.LawOverrides;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.detect.WitnessChecker;
import dev.otectus.mcacrime.detect.WitnessResult;
import dev.otectus.mcacrime.economy.RepeatSentencing;
import dev.otectus.mcacrime.economy.SentenceCalculator;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.enforcement.ArrestStates;
import dev.otectus.mcacrime.enforcement.ContrabandSearchService;
import dev.otectus.mcacrime.enforcement.OutlawResolver;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.incident.IncidentContext;
import dev.otectus.mcacrime.incident.IncidentService;
import dev.otectus.mcacrime.incident.ObservationSnapshot;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.HoldingCellService;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.justice.JusticeService;
import dev.otectus.mcacrime.ledger.CapitalSentenceService;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.SentenceAssignmentService;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.ledger.WarrantService;
import dev.otectus.mcacrime.mask.Masks;
import dev.otectus.mcacrime.network.BountyEscortStatusS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.restraint.StruggleInput;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative lifecycle orchestrator for elite bounty-guard pursuit, nonlethal subdual,
 * the >= 6,000-tick pre-intake rescue escort window, solo struggle escape, monster distraction/release,
 * and stage-sampled masked/unmasked/Town Guard rescue accountability (1.0.1 §§3-4).
 */
public final class BountyPursuitService {

    /** Bounded grace period (5s) on login/chunk wake to distinguish unloaded escorts from confirmed deaths. */
    private static final int UNLOADED_GUARD_GRACE_TICKS = 100;
    /** Minimum server ticks between accepted alternating struggle inputs (~2.5 inputs/sec max). */
    private static final int STRUGGLE_MIN_INTERVAL_TICKS = 8;
    /** Default player Heat and adverse Karma for recognized unlawful bounty-escort rescue. */
    public static final long PLAYER_AIDING_HEAT = 30L;
    public static final long PLAYER_AIDING_KARMA = -25L;

    private record StruggleCadence(long lastTick, int lastInputIndex, int lastClientSeq) {
    }

    private record RescueStageTracker(
            BountyCaptureRules.RescueVisibilityStage visibility,
            Set<UUID> combinedWitnessIds,
            int maxScanned) {
    }

    private static final Map<UUID, StruggleCadence> STRUGGLE_STATE = new ConcurrentHashMap<>();
    private static final Map<UUID, RescueStageTracker> RESCUE_STAGES = new ConcurrentHashMap<>();
    private static long lastDispatchScanTick = Long.MIN_VALUE;

    private BountyPursuitService() {
    }

    public static void clearRuntimeCaches() {
        STRUGGLE_STATE.clear();
        RESCUE_STAGES.clear();
        lastDispatchScanTick = Long.MIN_VALUE;
    }

    @Nullable
    public static BountyPursuitStore store(@Nullable MinecraftServer server) {
        return server == null ? null : CrimeWorldData.get(server).store(BountyPursuitStore.class);
    }

    public static boolean isActiveEscortCaptive(@Nullable MinecraftServer server, @Nullable UUID playerId) {
        BountyPursuitStore store = store(server);
        if (store == null || playerId == null) {
            return false;
        }
        BountyEncounter enc = store.activeForTarget(playerId);
        return enc != null && enc.isEscort();
    }

    public static boolean isGuardInActiveEncounter(@Nullable MinecraftServer server, @Nullable UUID guardId) {
        BountyPursuitStore store = store(server);
        return store != null && guardId != null && store.activeForGuard(guardId) != null;
    }

    @Nullable
    public static BountyEncounter activeEncounterForTarget(@Nullable MinecraftServer server, @Nullable UUID playerId) {
        BountyPursuitStore store = store(server);
        return store == null || playerId == null ? null : store.activeForTarget(playerId);
    }

    @Nullable
    public static BountyEncounter activeEncounterForGuard(@Nullable MinecraftServer server, @Nullable UUID guardId) {
        BountyPursuitStore store = store(server);
        return store == null || guardId == null ? null : store.activeForGuard(guardId);
    }

    // -------------------------------------------------------------------------
    // Authoritative issuer resolution (§3: never substitute nearest unrelated town!)
    // -------------------------------------------------------------------------

    public record ResolvedIssuer(
            CrimeCommunityKey community,
            String settlementName,
            BlockPos targetWaypoint) {
    }

    public static Optional<ResolvedIssuer> resolveAuthoritativeIssuer(MinecraftServer server, UUID offenderId,
                                                                      Warrant warrant) {
        if (server == null || offenderId == null || warrant == null || !warrant.open()) {
            return Optional.empty();
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        List<CrimeRecord> actionable = data.actionableFor(offenderId);
        Map<UUID, CrimeRecord> actionableById = new LinkedHashMap<>();
        for (CrimeRecord rec : actionable) {
            actionableById.put(rec.id(), rec);
        }
        CrimeCommunityKey issuer = null;

        // 1. Prefer newest open case explicitly linked to this warrant
        List<UUID> linked = warrant.recordIds();
        for (int i = linked.size() - 1; i >= 0; i--) {
            CrimeRecord rec = actionableById.get(linked.get(i));
            if (rec != null && rec.actionable() && rec.communityKey().isPresent()) {
                issuer = rec.communityKey().get();
                break;
            }
        }
        // 2. Fallback to newest actionable open case on the offender's ledger
        if (issuer == null) {
            for (CrimeRecord rec : actionable) {
                if (rec.communityKey().isPresent()) {
                    issuer = rec.communityKey().get();
                    break;
                }
            }
        }
        if (issuer == null || issuer.villageId() < 0) {
            return Optional.empty();
        }

        ServerLevel level = JailService.resolveLevel(server, issuer.dimension());
        if (level == null) {
            return Optional.empty();
        }

        PermanentJailStore jailStore = data.store(PermanentJailStore.class);
        PermanentJail activeJail = null;
        for (PermanentJail j : jailStore.jailsIn(issuer.dimension())) {
            if (j.active() && j.villageId() == issuer.villageId()) {
                activeJail = j;
                break;
            }
        }
        SettlementRecord settlement = null;
        for (SettlementRecord s : jailStore.settlements()) {
            if (issuer.dimension().equals(s.dimension()) && s.linkedMcaVillageId() == issuer.villageId()) {
                settlement = s;
                break;
            }
        }

        Optional<BlockPos> mcaCenter = McaHandles.villageCenter(McaHandles.village(level, issuer.villageId()));
        BlockPos waypoint = activeJail != null ? activeJail.entrance()
                : (settlement != null ? settlement.center() : mcaCenter.orElse(null));
        if (waypoint == null) {
            return Optional.empty(); // Missing/dissolved town: refuse undeliverable pursuit/escort!
        }

        String name = McaCompat.getVillageName(level, issuer.villageId())
                .filter(s -> !s.isBlank())
                .orElse(settlement != null && !settlement.mcaVillageName().isBlank()
                        ? settlement.mcaVillageName()
                        : (activeJail != null && !activeJail.name().isBlank()
                                ? activeJail.name()
                                : "Village #" + issuer.villageId()));
        return Optional.of(new ResolvedIssuer(issuer, name, waypoint.immutable()));
    }

    // -------------------------------------------------------------------------
    // Main per-tick orchestration (called on ServerTickEvent.Phase.END)
    // -------------------------------------------------------------------------

    public static void tickServer(MinecraftServer server) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        BountyPursuitStore store = store(server);
        if (store == null) {
            return;
        }
        long now = server.overworld().getGameTime();

        // 1. Step every active encounter (ESCORT ticks per-tick for exact 6,000-tick online timing; PURSUIT every 5 ticks)
        List<BountyEncounter> active = store.activeEncounters();
        for (BountyEncounter enc : active) {
            if (enc.isEscort()) {
                tickEscortEncounter(server, store, enc, now);
            } else if (enc.isPursuit() && (now % 5L == 0L)) {
                tickPursuitEncounter(server, store, enc, now);
            }
        }

        // 2. Throttled dispatch scan for new eligible bounties
        int dispatchInterval = Math.max(40, McaCrimeConfig.COMMON.bountyDispatchIntervalTicks.get());
        if (lastDispatchScanTick == Long.MIN_VALUE || now < lastDispatchScanTick
                || now - lastDispatchScanTick >= dispatchInterval) {
            lastDispatchScanTick = now;
            scanAndDispatch(server, store, now);
        }
    }

    private static void scanAndDispatch(MinecraftServer server, BountyPursuitStore store, long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (!c.bountyEnabled.get() || !c.enableBountyGuards.get()) {
            return;
        }
        int maxParties = c.bountyMaxActiveParties.get();
        if (store.activeCount() >= maxParties) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (store.activeCount() >= maxParties) {
                break;
            }
            tryDispatchForPlayer(server, store, player, now);
        }
    }

    public static Optional<BountyEncounter> tryDispatchForPlayer(MinecraftServer server, BountyPursuitStore store,
                                                                 ServerPlayer target, long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (target == null || target instanceof FakePlayer || !target.isAlive()
                || target.isCreative() || target.isSpectator()
                || !(target.level() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        if (!c.bountyEnabled.get() || !c.enableBountyGuards.get()) {
            return Optional.empty();
        }
        UUID targetId = target.getUUID();
        if (store.activeForTarget(targetId) != null || store.onCooldown(targetId, now)) {
            return Optional.empty();
        }
        if (JailService.isJailed(target) && !JailService.sentencePaused(target)) {
            return Optional.empty();
        }
        if (ArrestStates.inProgress(target) || CrimeWorldData.get(server).isCaptive(targetId)) {
            return Optional.empty();
        }
        if (!OutlawResolver.resolve(target).bountyEligible()) {
            return Optional.empty();
        }
        Warrant warrant = WarrantService.open(server, targetId).orElse(null);
        if (warrant == null) {
            return Optional.empty();
        }
        ResolvedIssuer issuer = resolveAuthoritativeIssuer(server, targetId, warrant).orElse(null);
        if (issuer == null || !level.dimension().location().equals(issuer.community().dimension())) {
            return Optional.empty();
        }

        int partySize = Math.max(1, Math.min(4, c.bountyGuardsPerParty.get()));
        List<Mob> guards = BountyGuardSpawner.spawnParty(
                level, target.blockPosition(), partySize, c.bountyGuardHealth.get());
        if (guards.isEmpty()) {
            return Optional.empty();
        }

        List<UUID> guardIds = new ArrayList<>(guards.size());
        for (Mob guard : guards) {
            guardIds.add(guard.getUUID());
        }
        BountyEncounter encounter = new BountyEncounter(
                UUID.randomUUID(),
                targetId,
                warrant.id(),
                warrant.revision(),
                issuer.community(),
                issuer.settlementName(),
                issuer.targetWaypoint(),
                BountyEncounter.State.PURSUIT,
                guardIds,
                guardIds.get(0),
                false,
                now,
                now,
                target.blockPosition(),
                0,
                0,
                0,
                c.bountyStruggleRequiredInputs.get(),
                0,
                false);
        if (!store.put(encounter)) {
            for (Mob g : guards) {
                BountyGuardSpawner.withdrawGuard(g);
            }
            return Optional.empty();
        }
        for (Mob guard : guards) {
            McaCompat.setGuardTarget(guard, target);
        }
        target.sendSystemMessage(Component.translatable(
                "mcacrime.bounty.pursuit.dispatched", issuer.settlementName()));
        return Optional.of(encounter);
    }

    // -------------------------------------------------------------------------
    // PURSUIT phase
    // -------------------------------------------------------------------------

    private static void tickPursuitEncounter(MinecraftServer server, BountyPursuitStore store,
                                             BountyEncounter enc, long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        ServerPlayer target = server.getPlayerList().getPlayer(enc.targetPlayerId());
        if (!c.bountyEnabled.get() || !c.enableBountyGuards.get()) {
            withdrawAndClose(server, store, enc, 0L, now);
            return;
        }
        if (target == null) {
            // Player disconnected during active chase: withdraw temporary hunters cleanly with cooldown
            withdrawAndClose(server, store, enc, c.bountyPursuitCooldownTicks.get(), now);
            return;
        }
        Warrant warrant = WarrantService.open(server, target.getUUID()).orElse(null);
        boolean surrenderedOrJailed = (JailService.isJailed(target) && !JailService.sentencePaused(target))
                || ArrestStates.inProgress(target);
        ServerLevel level = target.level() instanceof ServerLevel sl ? sl : null;
        boolean wrongDim = level == null
                || !level.dimension().location().equals(enc.issuingCommunity().dimension());
        boolean exempt = target.isCreative() || target.isSpectator()
                || !OutlawResolver.resolve(target).bountyEligible();
        if (warrant == null || surrenderedOrJailed || wrongDim || exempt) {
            withdrawAndClose(server, store, enc, 0L, now);
            return;
        }

        List<Mob> loadedGuards = new ArrayList<>();
        boolean anyUnloaded = false;
        BountyEncounter current = enc;
        for (UUID gid : enc.guardIds()) {
            Entity e = level.getEntity(gid);
            if (e instanceof Mob mob && mob.isAlive()) {
                loadedGuards.add(mob);
                if (now % 200L == 0L) {
                    BountyGuardSpawner.refreshTemporaryStatus(mob);
                }
            } else if (e != null && !e.isAlive()) {
                current = current.withoutGuard(gid);
            } else {
                anyUnloaded = true;
            }
        }
        if (current != enc) {
            store.put(current);
            enc = current;
        }
        if (enc.guardIds().isEmpty()) {
            // All dispatched hunters killed: start cooldown, no instant replacement wave!
            withdrawAndClose(server, store, enc, c.bountyPursuitCooldownTicks.get(), now);
            return;
        }
        if (loadedGuards.isEmpty() && anyUnloaded) {
            if (now - enc.lastSightTick() >= c.bountySearchDurationTicks.get()) {
                target.sendSystemMessage(Component.translatable("mcacrime.bounty.pursuit.lost_sight"));
                withdrawAndClose(server, store, enc, c.bountyPursuitCooldownTicks.get(), now);
            }
            return;
        }

        boolean seesTarget = false;
        for (Mob guard : loadedGuards) {
            if (guard.distanceToSqr(target) <= 42.0D * 42.0D && guard.hasLineOfSight(target)) {
                seesTarget = true;
                break;
            }
        }

        if (seesTarget) {
            BountyEncounter sighted = enc.withSight(now, target.blockPosition());
            store.put(sighted);
            for (Mob guard : loadedGuards) {
                if (!isFightingMonster(guard)) {
                    McaCompat.setGuardTarget(guard, target);
                }
            }
            return;
        }

        // Sight lost: stop tracking through walls, search last known position for ~30s, then withdraw!
        long elapsedWithoutSight = Math.max(0L, now - enc.lastSightTick());
        if (elapsedWithoutSight >= c.bountySearchDurationTicks.get()) {
            target.sendSystemMessage(Component.translatable("mcacrime.bounty.pursuit.lost_sight"));
            withdrawAndClose(server, store, enc, c.bountyPursuitCooldownTicks.get(), now);
            return;
        }
        BlockPos searchPos = enc.lastKnownTargetPos();
        for (Mob guard : loadedGuards) {
            McaCompat.clearGuardTarget(guard, target);
            if (searchPos != null && !isFightingMonster(guard) && (now % 20L == 0L)) {
                McaCompat.moveVillagerTo(guard,
                        searchPos.getX() + 0.5D, searchPos.getY(), searchPos.getZ() + 0.5D, 0.65D);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Transition: PURSUIT -> ESCORT (nonlethal capture at <= 25% max health)
    // -------------------------------------------------------------------------

    public static boolean beginEscortFromCapture(ServerPlayer target, Mob capturingGuard) {
        MinecraftServer server = target == null ? null : target.getServer();
        if (server == null || capturingGuard == null || !(target.level() instanceof ServerLevel level)
                || !ServerMutationGate.allows(server)) {
            return false;
        }
        BountyPursuitStore store = store(server);
        if (store == null) {
            return false;
        }
        BountyEncounter enc = store.activeForTarget(target.getUUID());
        if (enc == null || !enc.isPursuit() || !enc.guardIds().contains(capturingGuard.getUUID())) {
            return false;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.isCaptive(target.getUUID()) || ArrestStates.inProgress(target)) {
            return false;
        }

        // 1. Immediately halt attacks from every guard in the party
        for (UUID gid : enc.guardIds()) {
            Entity g = level.getEntity(gid);
            if (g != null) {
                McaCompat.clearGuardTarget(g, target);
                McaCompat.releaseVillagerControl(g);
            }
        }
        if (target.isPassenger()) {
            target.stopRiding();
        }

        // 2. Commit lawful pre-intake guard custody
        CaptureCommitResult captured = CustodyService.captureLawful(
                server, target, CustodyOwner.guard(capturingGuard.getUUID()),
                target.blockPosition(), level.dimension().location());
        if (!captured.ok()) {
            return false;
        }
        CustodyRecord custody = data.getCustody(target.getUUID());
        UUID custodyId = custody == null ? null : custody.getCustodyId();

        // 3. Apply encounter-owned breakable arm handcuffs + visible ESCORT tether
        RestraintService.applySystemIssuedBatchOrRollback(
                target,
                Map.of(RestraintSlot.ARMS, RestraintDefinitions.HANDCUFFS_ARMS),
                false,
                AppliedRestraint.ApplicationContext.LAWFUL,
                custodyId);
        TetherService.escort(capturingGuard, target);

        // 4. Enforce >= 6,000 online server ticks minimum rescue window
        long now = server.overworld().getGameTime();
        int configuredDuration = Math.max(BountyEncounter.MIN_ESCORT_DURATION_TICKS,
                McaCrimeConfig.COMMON.bountyEscortDurationTicks.get());
        int requiredStruggle = Math.max(16, McaCrimeConfig.COMMON.bountyStruggleRequiredInputs.get());
        BountyEncounter escorted = enc.beginEscort(
                capturingGuard.getUUID(), configuredDuration, requiredStruggle, now);
        store.put(escorted);
        STRUGGLE_STATE.remove(target.getUUID());

        target.sendSystemMessage(Component.translatable(
                "mcacrime.bounty.escort.captured", escorted.issuingSettlementName()));
        target.sendSystemMessage(Component.translatable("mcacrime.bounty.escort.hint_struggle"));
        syncEscortHud(target, escorted);
        return true;
    }

    // -------------------------------------------------------------------------
    // ESCORT phase (serialized: death/release/rescue/escape BEFORE 6,000-tick intake!)
    // -------------------------------------------------------------------------

    private static void tickEscortEncounter(MinecraftServer server, BountyPursuitStore store,
                                            BountyEncounter enc, long now) {
        ServerPlayer target = server.getPlayerList().getPlayer(enc.targetPlayerId());
        if (target == null) {
            // Offline: never count down rescue-window ticks while disconnected!
            return;
        }

        // 1. Serialize competing transitions BEFORE any pending timer commit!
        if (!target.isAlive() || target.isRemoved()) {
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.CAPTIVE_DIED, 0L, null);
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(target.getUUID());
        // Operator /crime release, administrative pardon, or closed warrant terminates escort immediately
        if (custody == null || !custody.isLawful()
                || custody.getOwner().type() != CustodyOwnerType.GUARD) {
            cleanupOrphanedEscortAfterExternalRelease(server, store, enc, target, now);
            return;
        }
        if (WarrantService.open(server, target.getUUID()).isEmpty()) {
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.ADMIN, 0L,
                    "mcacrime.bounty.escort.warrant_cleared");
            return;
        }
        if (!(target.level() instanceof ServerLevel level)
                || !level.dimension().location().equals(enc.issuingCommunity().dimension())) {
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.CAPTOR_GONE,
                    McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                    "mcacrime.bounty.escort.guards_lost");
            return;
        }

        // 2. Reconcile escort guards, single holder-transfer on death, and unloaded chunk grace
        List<Mob> livingLoaded = new ArrayList<>();
        Mob leadMob = null;
        boolean leadConfirmedDead = false;
        BountyEncounter updated = enc;
        for (UUID gid : enc.guardIds()) {
            Entity e = level.getEntity(gid);
            if (e instanceof Mob mob && mob.isAlive()) {
                livingLoaded.add(mob);
                if (gid.equals(enc.leadGuardId())) {
                    leadMob = mob;
                }
                if (now % 200L == 0L) {
                    BountyGuardSpawner.refreshTemporaryStatus(mob);
                }
            } else if (e != null && !e.isAlive()) {
                if (gid.equals(enc.leadGuardId())) {
                    leadConfirmedDead = true;
                }
                updated = updated.withoutGuard(gid);
            }
        }
        if (updated != enc) {
            store.put(updated);
            enc = updated;
        }

        if (leadMob == null) {
            if (leadConfirmedDead || enc.leadGuardId() == null) {
                // Lead escort fell (e.g. monster attack): transfer AT MOST ONCE to a nearby capable party guard!
                if (!enc.holderTransferred() && !livingLoaded.isEmpty()) {
                    Mob replacement = null;
                    for (Mob cand : livingLoaded) {
                        if (cand.distanceToSqr(target) <= 24.0D * 24.0D) {
                            replacement = cand;
                            break;
                        }
                    }
                    if (replacement != null
                            && CustodyService.transferLawfulCustody(
                                    server, target.getUUID(), CustodyOwner.guard(replacement.getUUID()))) {
                        TetherService.endEscort(server, target.getUUID(), TetherService.DetachReason.HOLDER_LOST);
                        TetherService.escort(replacement, target);
                        enc = enc.withTransferredLead(replacement.getUUID());
                        store.put(enc);
                        leadMob = replacement;
                        target.displayClientMessage(
                                Component.translatable("mcacrime.bounty.escort.holder_transferred"), true);
                    } else {
                        releaseFromEscort(server, store, enc, target, CustodyReleaseReason.CAPTOR_GONE,
                                McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                                "mcacrime.bounty.escort.guards_defeated");
                        return;
                    }
                } else {
                    releaseFromEscort(server, store, enc, target, CustodyReleaseReason.CAPTOR_GONE,
                            McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                            "mcacrime.bounty.escort.guards_defeated");
                    return;
                }
            } else {
                // Temporarily unloaded guard (e.g. right after login or chunk boundary): bounded grace wait
                int nextGrace = enc.unloadedGraceTicks() + 1;
                if (nextGrace >= UNLOADED_GUARD_GRACE_TICKS) {
                    releaseFromEscort(server, store, enc, target, CustodyReleaseReason.CAPTOR_GONE,
                            McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                            "mcacrime.bounty.escort.guards_lost");
                    return;
                }
                enc = enc.tickEscort(Math.max(1, enc.remainingEscortTicks() - 1), nextGrace, false);
                store.put(enc);
                if (now % 20L == 0L) {
                    syncEscortHud(target, enc);
                }
                return;
            }
        }

        // 3. Check distraction (hostile monsters engaging the escort) & visible local waypoint walking
        boolean distracted = false;
        for (Mob guard : livingLoaded) {
            McaCompat.clearGuardTarget(guard, target);
            if (engageNearbyMonsterThreat(level, guard)) {
                distracted = true;
            }
        }
        if (!distracted && (now % 25L == 0L)) {
            walkEscortTowardSettlement(level, leadMob, livingLoaded, target, enc.targetWaypoint());
        }
        // Ensure escort tether stays active without spamming
        if (now % 20L == 0L && TetherService.active(data, target.getUUID()).isEmpty()) {
            TetherService.escort(leadMob, target);
        }

        // 4. Advance online rescue-window clock by 1 tick
        int nextRemaining = enc.remainingEscortTicks() - 1;
        if (nextRemaining > 0) {
            boolean stateChanged = distracted != enc.distracted() || enc.unloadedGraceTicks() != 0;
            enc = enc.tickEscort(nextRemaining, 0, distracted);
            store.put(enc);
            if (stateChanged || (nextRemaining % 20 == 0)) {
                syncEscortHud(target, enc);
            }
            return;
        }

        // 5. Expiry reached (6,000+ active online ticks completed): enter DELIVERY and commit intake once!
        BountyEncounter delivering = enc.enterDelivery();
        store.put(delivering);
        commitDeliveryAtExpiry(server, level, store, delivering, target, leadMob, now);
    }

    private static boolean isFightingMonster(Mob guard) {
        LivingEntity cur = guard.getTarget();
        return cur != null && cur.isAlive() && cur instanceof Enemy;
    }

    private static boolean engageNearbyMonsterThreat(ServerLevel level, Mob guard) {
        LivingEntity lastHurtBy = guard.getLastHurtByMob();
        if (lastHurtBy != null && lastHurtBy.isAlive() && lastHurtBy instanceof Enemy
                && guard.distanceToSqr(lastHurtBy) <= 16.0D * 16.0D) {
            McaCompat.setGuardTarget(guard, lastHurtBy);
            return true;
        }
        if (isFightingMonster(guard)) {
            return true;
        }
        List<Mob> monsters = level.getEntitiesOfClass(Mob.class, guard.getBoundingBox().inflate(9.0D),
                m -> m.isAlive() && m instanceof Enemy && (m.getTarget() == guard || guard.distanceToSqr(m) <= 36.0D));
        if (!monsters.isEmpty()) {
            McaCompat.setGuardTarget(guard, monsters.get(0));
            return true;
        }
        return false;
    }

    private static void walkEscortTowardSettlement(ServerLevel level, Mob lead, List<Mob> party,
                                                   ServerPlayer prisoner, BlockPos finalGoal) {
        // Keep lead guard waiting safely if prisoner fell > 7 blocks behind so tether never drags through walls/hazards
        if (lead.distanceToSqr(prisoner) > 49.0D) {
            McaCompat.moveVillagerTo(lead, prisoner.getX(), prisoner.getY(), prisoner.getZ(), 0.50D);
            return;
        }
        Vec3 from = lead.position();
        Vec3 to = Vec3.atCenterOf(finalGoal);
        Vec3 delta = new Vec3(to.x - from.x, 0.0D, to.z - from.z);
        double horizDist = delta.horizontalDistance();
        if (horizDist < 4.5D) {
            // Reached town outside while rescue timer continues: wait safely on street without entering early!
            McaCompat.releaseVillagerControl(lead);
            return;
        }
        Vec3 dir = delta.scale(1.0D / horizDist);
        double stepDist = Math.min(12.0D, horizDist);
        int wx = (int) Math.round(from.x + dir.x * stepDist);
        int wz = (int) Math.round(from.z + dir.z * stepDist);
        if (!level.hasChunk(wx >> 4, wz >> 4)) {
            // Never force-load unloaded route chunks; wait safely while timer continues
            return;
        }
        int wy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz);
        BlockPos localStep = new BlockPos(wx, wy, wz);
        if (Math.abs(localStep.getY() - lead.getBlockY()) <= 6) {
            McaCompat.moveVillagerTo(lead, localStep.getX() + 0.5D, localStep.getY(), localStep.getZ() + 0.5D, 0.52D);
            for (Mob wing : party) {
                if (wing != lead && !isFightingMonster(wing)) {
                    McaCompat.moveVillagerTo(wing,
                            localStep.getX() + 1.5D, localStep.getY(), localStep.getZ() + 1.5D, 0.54D);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // DELIVERY commit at 6,000-tick expiry (§4)
    // -------------------------------------------------------------------------

    private static void commitDeliveryAtExpiry(MinecraftServer server, ServerLevel currentLevel,
                                               BountyPursuitStore store, BountyEncounter enc,
                                               ServerPlayer target, @Nullable Mob leadGuard, long now) {
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(target.getUUID());
        Warrant warrant = WarrantService.open(server, target.getUUID()).orElse(null);
        ResolvedIssuer liveIssuer = warrant == null
                ? null
                : resolveAuthoritativeIssuer(server, target.getUUID(), warrant).orElse(null);
        ServerLevel issuingLevel = JailService.resolveLevel(server, enc.issuingCommunity().dimension());

        if (!target.isAlive()
                || custody == null || !custody.isLawful()
                || warrant == null
                || liveIssuer == null
                || !liveIssuer.community().equals(enc.issuingCommunity())
                || issuingLevel == null) {
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.ADMIN,
                    McaCrimeConfig.COMMON.bountyPursuitCooldownTicks.get(),
                    "mcacrime.bounty.delivery.no_safe_jail");
            return;
        }

        // Compute sentence strictly within the issuing jurisdiction
        var decision = JusticeService.forJurisdiction(issuingLevel, target, enc.issuingCommunity());
        List<CrimeRecord> assessed = decision.cases();
        if (assessed.isEmpty()) {
            assessed = data.actionableFor(target.getUUID()).stream()
                    .filter(r -> r.communityKey().map(enc.issuingCommunity()::equals).orElse(false))
                    .toList();
        }
        List<UUID> assessedIds = assessed.stream().map(CrimeRecord::id).toList();
        long heat = CrimeState.getHeat(target);
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        long sentence = SentenceCalculator.sentenceFor(
                heat, CrimeState.getBand(target), assessedIds.size(),
                c.sentenceBaseTicks.get(), c.sentenceTicksPerHeat.get(),
                c.sentenceTicksPerCharge.get(), c.blueFineMultiplier.get(), c.maxJailCommandTicks.get());
        if (!JailService.isJailed(target)) {
            sentence = RepeatSentencing.apply(data, target.getUUID(), assessed, now, sentence);
        }
        sentence = SentenceAssignmentService.applyPriorServedCredit(data, assessedIds, sentence);
        UUID sentenceId = JailService.isJailed(target) && JailService.sentencePaused(target)
                ? CrimeCapabilities.get(target).map(PlayerCrimeData::getJail)
                        .map(JailState::getSentenceId).orElse(UUID.randomUUID())
                : UUID.randomUUID();
        if (JailService.isJailed(target) && JailService.sentencePaused(target)) {
            PermanentJails.vacateOnEscape(server, target.getUUID());
            sentence = Math.max(1L, JailService.remainingTicks(target));
        }

        // Resolve destination in the issuing town's prison directory (never holding a slot during the 5m timer!)
        JailAnchor destination = resolveIssuingTownIntakeAnchor(
                server, issuingLevel, target, sentenceId, enc.issuingCommunity(), liveIssuer.targetWaypoint());
        if (destination == null) {
            // Missing jail, full cells, broken stairs, unloaded town, or disabled building -> safe release + cooldown!
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.ADMIN,
                    c.bountyPursuitCooldownTicks.get(),
                    "mcacrime.bounty.delivery.no_safe_jail");
            return;
        }

        // Assign cases once before intake commit
        SentenceAssignmentService.Assignment assignment = SentenceAssignmentService.assignResult(
                data, target.getUUID(), sentenceId, assessedIds, now);
        if (!assignment.successful()) {
            PermanentJails.releaseFor(server, target.getUUID());
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.ADMIN,
                    c.bountyPursuitCooldownTicks.get(),
                    "mcacrime.bounty.delivery.no_safe_jail");
            return;
        }

        // Strip encounter-owned pre-intake cuffs & escort tether right as intake commits
        TetherService.endEscort(server, target.getUUID(), TetherService.DetachReason.ADMINISTRATIVE);
        if (custody.getCustodyId() != null) {
            RestraintService.releaseFor(server, target.getUUID(), custody.getCustodyId());
        }

        boolean jailed = JailService.jail(target, Math.max(200L, sentence), destination, sentenceId, false);
        if (!jailed) {
            SentenceAssignmentService.cancel(data, target.getUUID(), sentenceId);
            PermanentJails.releaseFor(server, target.getUUID());
            releaseFromEscort(server, store, enc, target, CustodyReleaseReason.ADMIN,
                    c.bountyPursuitCooldownTicks.get(),
                    "mcacrime.bounty.delivery.no_safe_jail");
            return;
        }

        CapitalSentenceService.mark(data, target.getUUID(), sentenceId, false, heat, heat, assignment.fresh());
        if (leadGuard != null && leadGuard.level() == currentLevel) {
            ContrabandSearchService.onArrest(currentLevel, target, leadGuard);
        }
        withdrawPartyGuards(server, enc);
        store.close(enc.encounterId());
        STRUGGLE_STATE.remove(target.getUUID());
        CrimeNetwork.sendBountyEscortStatus(target, BountyEscortStatusS2CPacket.inactive());
    }

    @Nullable
    private static JailAnchor resolveIssuingTownIntakeAnchor(MinecraftServer server, ServerLevel issuingLevel,
                                                             ServerPlayer prisoner, UUID sentenceId,
                                                             CrimeCommunityKey issuingCommunity,
                                                             BlockPos townWaypoint) {
        // 1. Live loaded permanent/registered prison slot in the issuing settlement
        Optional<PermanentJails.Reserved> reserved = PermanentJails.reserveLoaded(
                issuingLevel, prisoner.getUUID(), sentenceId, townWaypoint);
        if (reserved.isPresent()) {
            PermanentJail jail = reserved.get().jail();
            if (jail.villageId() < 0 || jail.villageId() == issuingCommunity.villageId()) {
                return reserved.get().anchor();
            }
            // Reserved a neighboring village's jail by distance fallback -> release reservation and decline!
            PermanentJails.releaseFor(server, prisoner.getUUID());
        }
        if (PermanentJails.policy(server) == JailProvisioning.PERMANENT_ONLY) {
            return null;
        }
        // 2. Lawful temporary holding cell ONLY if allowed by policy/config and terrain is loaded & natural
        if (PermanentJails.temporaryCellsAllowed(server)) {
            BlockPos buildNear = issuingLevel.isLoaded(townWaypoint)
                    ? townWaypoint
                    : (prisoner.level() == issuingLevel ? prisoner.blockPosition() : null);
            if (buildNear != null && issuingLevel.isLoaded(buildNear)
                    && !PermanentJails.blocksFallback(server, issuingLevel.dimension().location(), buildNear)) {
                HoldingCell cell = HoldingCellService.provision(
                        issuingLevel, buildNear, prisoner.getUUID(), sentenceId);
                if (cell != null) {
                    return cell.toAnchor();
                }
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Solo player struggle escape (~30-45s alternating ATTACK/USE, 2x when distracted)
    // -------------------------------------------------------------------------

    public enum BountyStruggleResult {
        NOT_IN_BOUNTY_ESCORT,
        RATE_LIMITED_OR_REPEATED,
        PROGRESSED,
        ESCAPED
    }

    public static BountyStruggleResult handleStruggleInput(ServerPlayer subject, StruggleInput input, int clientSeq) {
        if (subject == null || input == null || subject.level().isClientSide()) {
            return BountyStruggleResult.NOT_IN_BOUNTY_ESCORT;
        }
        MinecraftServer server = subject.getServer();
        BountyPursuitStore store = store(server);
        if (server == null || store == null || !ServerMutationGate.allows(server)) {
            return BountyStruggleResult.NOT_IN_BOUNTY_ESCORT;
        }
        BountyEncounter enc = store.activeForTarget(subject.getUUID());
        if (enc == null || !enc.isEscort()) {
            return BountyStruggleResult.NOT_IN_BOUNTY_ESCORT;
        }
        if (!subject.isAlive() || subject.isSpectator()) {
            return BountyStruggleResult.RATE_LIMITED_OR_REPEATED;
        }

        long now = server.overworld().getGameTime();
        StruggleCadence prev = STRUGGLE_STATE.get(subject.getUUID());
        if (prev != null) {
            if (clientSeq > 0 && prev.lastClientSeq() > 0 && clientSeq <= prev.lastClientSeq()) {
                return BountyStruggleResult.RATE_LIMITED_OR_REPEATED;
            }
            if (now >= prev.lastTick() && now - prev.lastTick() < STRUGGLE_MIN_INTERVAL_TICKS) {
                return BountyStruggleResult.RATE_LIMITED_OR_REPEATED;
            }
            if (input.index() == prev.lastInputIndex()) {
                subject.displayClientMessage(
                        Component.translatable("mcacrime.bounty.escort.hint_struggle"), true);
                return BountyStruggleResult.RATE_LIMITED_OR_REPEATED;
            }
        }
        STRUGGLE_STATE.put(subject.getUUID(), new StruggleCadence(
                now, input.index(), Math.max(clientSeq, prev == null ? 0 : prev.lastClientSeq())));

        int required = Math.max(16, McaCrimeConfig.COMMON.bountyStruggleRequiredInputs.get());
        int gain = enc.distracted() ? 2 : 1;
        int nextProgress = enc.struggleProgress() + gain;
        if (nextProgress < required) {
            BountyEncounter progressed = enc.withStruggleProgress(nextProgress, required);
            store.put(progressed);
            syncEscortHud(subject, progressed);
            return BountyStruggleResult.PROGRESSED;
        }

        // Struggle succeeded! Release from escort, keep warrant intact, grant recapture grace period!
        releaseFromEscort(server, store, enc, subject, CustodyReleaseReason.ESCAPED,
                McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                "mcacrime.bounty.escort.escaped_struggle");
        return BountyStruggleResult.ESCAPED;
    }

    /** Server-generated alternating struggle step for {@code /crime escape} and accessibility bindings. */
    public static boolean tryServerStruggleStep(ServerPlayer subject) {
        if (subject == null || !isActiveEscortCaptive(subject.getServer(), subject.getUUID())) {
            return false;
        }
        StruggleCadence prev = STRUGGLE_STATE.get(subject.getUUID());
        StruggleInput nextInput = (prev == null || prev.lastInputIndex() != StruggleInput.LEFT.index())
                ? StruggleInput.LEFT
                : StruggleInput.RIGHT;
        BountyStruggleResult res = handleStruggleInput(subject, nextInput, 0);
        return res == BountyStruggleResult.PROGRESSED || res == BountyStruggleResult.ESCAPED;
    }

    // -------------------------------------------------------------------------
    // Friend & Town Guard rescue with stage-sampled mask/witness recognition (§4)
    // -------------------------------------------------------------------------

    public static void beginRescueObservation(UUID sessionId, ServerLevel level, ServerPlayer rescuer,
                                              LivingEntity captive) {
        if (sessionId == null || level == null || rescuer == null || captive == null) {
            return;
        }
        WitnessResult witnesses = sampleEscortWitnesses(level, rescuer, captive);
        boolean masked = Masks.isMasked(rescuer);
        Set<UUID> ids = new LinkedHashSet<>(witnesses.witnessIds());
        RESCUE_STAGES.put(sessionId, new RescueStageTracker(
                BountyCaptureRules.RescueVisibilityStage.initial(level.getGameTime(), masked, witnesses.witnessed()),
                ids,
                witnesses.scannedCandidates()));
    }

    public static void sampleRescueObservation(UUID sessionId, ServerLevel level, ServerPlayer rescuer,
                                               LivingEntity captive) {
        if (sessionId == null || level == null || rescuer == null || captive == null) {
            return;
        }
        RescueStageTracker prev = RESCUE_STAGES.get(sessionId);
        WitnessResult witnesses = sampleEscortWitnesses(level, rescuer, captive);
        boolean masked = Masks.isMasked(rescuer);
        if (prev == null) {
            beginRescueObservation(sessionId, level, rescuer, captive);
            return;
        }
        Set<UUID> mergedIds = new LinkedHashSet<>(prev.combinedWitnessIds());
        mergedIds.addAll(witnesses.witnessIds());
        RESCUE_STAGES.put(sessionId, new RescueStageTracker(
                prev.visibility().sample(level.getGameTime(), masked, witnesses.witnessed()),
                mergedIds,
                Math.max(prev.maxScanned(), witnesses.scannedCandidates())));
    }

    public static void forgetRescueObservation(@Nullable UUID sessionId) {
        if (sessionId != null) {
            RESCUE_STAGES.remove(sessionId);
        }
    }

    /**
     * Completes an unlawful rescue of a bounty-escort prisoner by {@code rescuer} (friend or on-duty Town Guard),
     * either via the close-range {@code RescueActionHandler} channel or via direct restraint-tool removal.
     *
     * <p>Never awards lawful rescue hearts, {@code CAPTIVE_RESCUED}, or guard task rewards, never charges
     * bystanders or the prisoner, and applies {@code mcacrime:aiding_a_criminal} against {@code rescuer}
     * once using stage-sampled mask/witness recognition (suspending an identified on-duty Town Guard via
     * {@code GuardEvents.onCrime} and banking deferred Heat when successfully concealed).
     */
    public static boolean completePlayerRescue(ServerPlayer rescuer, ServerPlayer captive,
                                               @Nullable UUID actionSessionId) {
        if (rescuer == null || captive == null || rescuer.getUUID().equals(captive.getUUID())
                || !(rescuer.level() instanceof ServerLevel level)) {
            return false;
        }
        MinecraftServer server = level.getServer();
        BountyPursuitStore store = store(server);
        if (server == null || store == null || !ServerMutationGate.allows(server)) {
            return false;
        }
        BountyEncounter enc = store.activeForTarget(captive.getUUID());
        if (enc == null || !enc.isEscort()) {
            forgetRescueObservation(actionSessionId);
            return false;
        }

        // Final stage sample at completion before guards are withdrawn!
        if (actionSessionId != null) {
            sampleRescueObservation(actionSessionId, level, rescuer, captive);
        }
        RescueStageTracker tracker = actionSessionId == null ? null : RESCUE_STAGES.remove(actionSessionId);
        WitnessResult finalSample = sampleEscortWitnesses(level, rescuer, captive);
        boolean maskedAtEnd = Masks.isMasked(rescuer);

        BountyCaptureRules.RescueVisibilityStage stage = tracker != null
                ? tracker.visibility().sample(level.getGameTime(), maskedAtEnd, finalSample.witnessed())
                : BountyCaptureRules.RescueVisibilityStage.initial(
                        level.getGameTime(), maskedAtEnd, finalSample.witnessed());
        Set<UUID> witnessIds = new LinkedHashSet<>();
        if (tracker != null) {
            witnessIds.addAll(tracker.combinedWitnessIds());
        }
        witnessIds.addAll(finalSample.witnessIds());
        WitnessResult combinedWitnesses = witnessIds.isEmpty()
                ? WitnessResult.none()
                : WitnessResult.of(Set.copyOf(witnessIds), Set.of(),
                        Math.max(finalSample.scannedCandidates(), witnessIds.size()), witnessIds.size());

        LivingEntity primaryGuard = resolvePrimaryEscortWitness(level, enc);

        // Release prisoner from escort without filing jailbreak and without granting rescue rewards
        releaseFromEscort(server, store, enc, captive, CustodyReleaseReason.RESCUED,
                McaCrimeConfig.COMMON.bountyEscapeGraceTicks.get(),
                "mcacrime.bounty.escort.rescued_captive", actionSessionId);

        // Charge rescuer (and nobody else!) through IncidentService using the stage-sampled snapshot
        boolean effectivelyConcealed = stage.effectivelyConcealed();
        ObservationSnapshot snapshot = new ObservationSnapshot(
                combinedWitnesses, effectivelyConcealed, stage.firstObservedTick());
        IncidentContext ctx = IncidentContext.at(level.dimension().location(), rescuer.blockPosition())
                .withEventCommunity(enc.issuingCommunity());
        long karma = Math.round(LawOverrides.number(CrimeIds.AIDING_A_CRIMINAL, "karmaDelta", PLAYER_AIDING_KARMA));
        long heat = Math.round(LawOverrides.number(CrimeIds.AIDING_A_CRIMINAL, "heatDelta", PLAYER_AIDING_HEAT));
        if (karma == 0L) {
            karma = PLAYER_AIDING_KARMA;
        }
        if (heat == 0L) {
            heat = PLAYER_AIDING_HEAT;
        }
        Map<String, String> provenance = new LinkedHashMap<>();
        provenance.put("bounty_encounter", enc.encounterId().toString());
        provenance.put("assisted_prisoner", captive.getUUID().toString());

        IncidentService.commitPlayer(
                enc.encounterId(), rescuer, CrimeIds.AIDING_A_CRIMINAL, primaryGuard,
                level, combinedWitnesses, "bounty_rescue", provenance,
                karma, heat, snapshot, ctx);

        if (combinedWitnesses.witnessed() && !effectivelyConcealed) {
            rescuer.sendSystemMessage(Component.translatable("mcacrime.bounty.rescue.recognized"));
        } else if (effectivelyConcealed) {
            rescuer.sendSystemMessage(Component.translatable("mcacrime.bounty.rescue.concealed"));
        } else {
            rescuer.sendSystemMessage(Component.translatable("mcacrime.bounty.rescue.completed"));
        }
        return true;
    }

    private static WitnessResult sampleEscortWitnesses(ServerLevel level, ServerPlayer rescuer, LivingEntity captive) {
        WitnessResult base = WitnessChecker.resolve(level, rescuer, captive);
        BountyPursuitStore store = store(level.getServer());
        BountyEncounter enc = store == null ? null : store.activeForTarget(captive.getUUID());
        if (enc == null) {
            return base;
        }
        Set<UUID> merged = new LinkedHashSet<>(base.witnessIds());
        for (UUID gid : enc.guardIds()) {
            Entity e = level.getEntity(gid);
            if (e instanceof LivingEntity guard && guard.isAlive()
                    && !isFightingMonster((Mob) guard)
                    && guard.distanceToSqr(rescuer) <= 28.0D * 28.0D
                    && (guard.hasLineOfSight(rescuer) || guard.hasLineOfSight(captive))) {
                merged.add(gid);
            }
        }
        if (merged.isEmpty()) {
            return base;
        }
        return WitnessResult.of(Set.copyOf(merged), base.loyalIds(),
                Math.max(base.scannedCandidates(), merged.size()),
                Math.max(base.totalWitnesses(), merged.size()));
    }

    @Nullable
    private static LivingEntity resolvePrimaryEscortWitness(ServerLevel level, BountyEncounter enc) {
        if (enc.leadGuardId() != null && level.getEntity(enc.leadGuardId()) instanceof LivingEntity lead
                && lead.isAlive()) {
            return lead;
        }
        for (UUID gid : enc.guardIds()) {
            if (level.getEntity(gid) instanceof LivingEntity g && g.isAlive()) {
                return g;
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Shared cleanup, login reconciliation & HUD sync
    // -------------------------------------------------------------------------

    public static void onPlayerLogin(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        BountyPursuitStore store = store(server);
        if (server == null || store == null) {
            return;
        }
        BountyEncounter enc = store.activeForTarget(player.getUUID());
        if (enc == null || !enc.isEscort()) {
            CrimeNetwork.sendBountyEscortStatus(player, BountyEscortStatusS2CPacket.inactive());
            return;
        }
        // Reconcile warrant & custody BEFORE restoring any movement restriction
        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord custody = data.getCustody(player.getUUID());
        if (WarrantService.open(server, player.getUUID()).isEmpty()
                || custody == null || !custody.isLawful()
                || custody.getOwner().type() != CustodyOwnerType.GUARD) {
            releaseFromEscort(server, store, enc, player, CustodyReleaseReason.ADMIN, 0L, null);
            return;
        }
        syncEscortHud(player, enc);
    }

    public static void releaseFromEscort(MinecraftServer server, BountyPursuitStore store,
                                         BountyEncounter enc, @Nullable ServerPlayer target,
                                         CustodyReleaseReason reason, long cooldownTicks,
                                         @Nullable String messageKey) {
        releaseFromEscort(server, store, enc, target, reason, cooldownTicks, messageKey, null);
    }

    public static void releaseFromEscort(MinecraftServer server, BountyPursuitStore store,
                                         BountyEncounter enc, @Nullable ServerPlayer target,
                                         CustodyReleaseReason reason, long cooldownTicks,
                                         @Nullable String messageKey, @Nullable UUID keepSessionId) {
        long now = server.overworld().getGameTime();
        UUID targetId = enc.targetPlayerId();
        TetherService.endEscort(server, targetId, TetherService.DetachReason.RELEASED);
        CustodyRecord custody = CrimeWorldData.get(server).getCustody(targetId);
        if (custody != null && custody.isLawful() && custody.getOwner().type() == CustodyOwnerType.GUARD) {
            if (keepSessionId != null) {
                CustodyService.release(server, targetId, reason, keepSessionId);
            } else {
                CustodyService.releaseQuiet(server, targetId, reason);
            }
        }
        withdrawPartyGuards(server, enc);
        store.close(enc.encounterId());
        if (cooldownTicks > 0L) {
            store.stampCooldown(targetId, now + cooldownTicks, now);
        }
        STRUGGLE_STATE.remove(targetId);
        if (target != null) {
            CrimeNetwork.sendBountyEscortStatus(target, BountyEscortStatusS2CPacket.inactive());
            if (messageKey != null) {
                target.sendSystemMessage(Component.translatable(messageKey));
            }
        }
    }

    private static void cleanupOrphanedEscortAfterExternalRelease(MinecraftServer server, BountyPursuitStore store,
                                                                  BountyEncounter enc, ServerPlayer target, long now) {
        TetherService.endEscort(server, enc.targetPlayerId(), TetherService.DetachReason.ADMINISTRATIVE);
        withdrawPartyGuards(server, enc);
        store.close(enc.encounterId());
        STRUGGLE_STATE.remove(enc.targetPlayerId());
        CrimeNetwork.sendBountyEscortStatus(target, BountyEscortStatusS2CPacket.inactive());
    }

    private static void withdrawAndClose(MinecraftServer server, BountyPursuitStore store,
                                         BountyEncounter enc, long cooldownTicks, long now) {
        withdrawPartyGuards(server, enc);
        store.close(enc.encounterId());
        if (cooldownTicks > 0L) {
            store.stampCooldown(enc.targetPlayerId(), now + cooldownTicks, now);
        }
        STRUGGLE_STATE.remove(enc.targetPlayerId());
        ServerPlayer online = server.getPlayerList().getPlayer(enc.targetPlayerId());
        if (online != null) {
            CrimeNetwork.sendBountyEscortStatus(online, BountyEscortStatusS2CPacket.inactive());
        }
    }

    private static void withdrawPartyGuards(MinecraftServer server, BountyEncounter enc) {
        for (ServerLevel level : server.getAllLevels()) {
            for (UUID gid : enc.guardIds()) {
                Entity e = level.getEntity(gid);
                if (e != null) {
                    BountyGuardSpawner.withdrawGuard(e);
                }
            }
        }
    }

    public static void syncEscortHud(ServerPlayer target, BountyEncounter enc) {
        if (target == null || enc == null || !enc.isEscort()) {
            return;
        }
        CrimeNetwork.sendBountyEscortStatus(target, new BountyEscortStatusS2CPacket(
                true,
                enc.issuingSettlementName(),
                enc.remainingEscortTicks(),
                enc.totalEscortTicks(),
                enc.struggleProgress(),
                enc.struggleRequired(),
                enc.distracted()));
    }
}
