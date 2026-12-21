package dev.otectus.mcacrime.engine;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.event.CrimeBandSync;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.PropertyEscrow;
import dev.otectus.mcacrime.state.world.PropertyLot;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * Login reconciliation (spec §2 "on login the player capability is reconciled against SavedData"). In
 * 0.1.0 there is nothing authoritative for the capability to pull back from {@code mcacrime.dat} (the
 * ledger is a later phase), so this is deliberately minimal: it ensures the world store exists, brings
 * the cached band / wanted flag in line with the <em>current</em> config (thresholds may have changed
 * between sessions), and pushes the initial display sync. It is also the documented seam where later
 * phases restore ledger-driven consequences on login.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeReconciler {

    private CrimeReconciler() {
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            onLogin(player);
            dev.otectus.mcacrime.decree.ExternalWarrants.onLogin(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            dev.otectus.mcacrime.facility.PrisonBailService.onLogout(player);
        }
    }

    @SubscribeEvent
    public static void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        dev.otectus.mcacrime.facility.PrisonBailService.onServerStarted(event.getServer());
    }

    /** Respawn replaces the player entity; refresh the display from the copied server state. */
    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            CrimeState.recomputeDerived(player);
            dev.otectus.mcacrime.restraint.RestraintSyncService.sendFullState(player,
                    dev.otectus.mcacrime.restraint.RestraintService.data(player));
            CrimeNetwork.sendSelfStatus(player);
            CrimeNetwork.sendCaptiveStatus(player);
        }
    }

    public static void onLogin(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server != null) {
            // Touch (and dirty) the store so mcacrime.dat actually serialises even while empty.
            CrimeWorldData.get(server).setDirty();
            warnOperator(player, server);
            dev.otectus.mcacrime.bounty.BountyService.collect(player);
            dev.otectus.mcacrime.facility.PrisonBailService.onLogin(player);
        }
        CrimeState.recomputeDerived(player);
        dev.otectus.mcacrime.ledger.CaseLifecycleService.drainPendingForPlayer(player);
        dev.otectus.mcacrime.facility.PrisonTransfers.reconcileOnLogin(player);
        JailService.reconcileOnLogin(player); // free a player whose jail became unusable (§7.4 no softlock)
        CustodyService.reconcileOnLogin(player); // free a kidnapping captive whose captor is gone (§8.4)
        if (server != null) {
            CrimeWorldData loginData = CrimeWorldData.get(server);
            dev.otectus.mcacrime.detention.DetentionService.forSubject(loginData, player.getUUID())
                    .ifPresent(record -> {
                        boolean sameDim = record.dimension() != null
                                && record.dimension().equals(player.level().dimension().location());
                        boolean nearDevice = record.devicePos() != null
                                && player.blockPosition().distSqr(record.devicePos()) <= 256.0D;
                        if (!sameDim || !nearDevice) {
                            dev.otectus.mcacrime.detention.DetentionService.release(server, loginData,
                                            record.id(),
                                            dev.otectus.mcacrime.detention.DetentionService.ReleaseReason.ADMINISTRATIVE)
                                    .ifPresent(ended -> dev.otectus.mcacrime.restraint.CustodyTransitionService
                                            .onDetentionEnded(server, ended,
                                                    dev.otectus.mcacrime.detention.DetentionService.ReleaseReason.ADMINISTRATIVE,
                                                    player));
                        }
                    });
        }
        // Finish an arrest whose escort was interrupted by the logout, a restart, or a death. The walk
        // is not replayed -- the sentence is what matters, and nobody was there to watch the walk.
        dev.otectus.mcacrime.enforcement.ArrestService.reconcileOnLogin(player);
        if (server != null) {
            deliverEscrow(player, server);
        }
        // 0.7.7: last, after the arrest has had its own chance: whatever a crash, an interrupted escort or
        // a failed listener left behind -- an orphaned cell, custody or restraint, a stale escape, a
        // pardoned sentence still running -- is put right, the safe subset only. /crime repair runs the
        // same checks on demand and explains each one.
        var repaired = dev.otectus.mcacrime.jail.JailRecovery.repair(player, true);
        if (!repaired.isEmpty()) {
            dev.otectus.mcacrime.McaCrime.LOGGER.info("Reconciled {} at login: {}",
                    player.getGameProfile().getName(), repaired);
        }
        // Third removal path for the movement penalty, after the transition chokepoint and the respawn
        // handler: a crash between applying it and saving would otherwise leave a permanently slow
        // player with no arrest to explain it.
        // Read through the policy, not the arrest phases alone: a player who logs back in still held
        // in somebody's rope keeps the penalty, and one whom neither source holds any longer loses a
        // modifier that nothing else would ever have taken off.
        // Also the moment a save that predates 0.7.5 gets the gear its arrest phase implied: the world
        // pass cannot read an arrest phase, because that lives on the player's own attachment.
        dev.otectus.mcacrime.restraint.RestraintMigrationReconciler.reconcileArrestPhase(
                dev.otectus.mcacrime.restraint.RestraintService.data(player), player.getUUID(),
                dev.otectus.mcacrime.enforcement.ArrestStates.isRestrained(player),
                player.level().getGameTime());
        if (dev.otectus.mcacrime.enforcement.RestraintHandlers.policy(player).unrestrictedPolicy()) {
            dev.otectus.mcacrime.enforcement.RestraintHandlers.onReleased(player);
        } else {
            dev.otectus.mcacrime.enforcement.RestraintHandlers.onRestrained(player);
        }
        dev.otectus.mcacrime.restraint.RestraintSyncService.sendFullState(player,
                dev.otectus.mcacrime.restraint.RestraintService.data(player));
        dev.otectus.mcacrime.restraint.RestraintSyncService.broadcastDelta(player,
                dev.otectus.mcacrime.restraint.RestraintService.data(player));
        CrimeNetwork.sendSelfStatus(player);
        // The weapon gate the Crime button greys itself out on is the server's, not the client's own
        // config file, so the client is told it rather than left to guess.
        CrimeNetwork.sendWeaponPolicy(player);
        // Likewise the numbers a tooltip quotes, such as the key ring's capacity (0.8.0).
        CrimeNetwork.sendServerRules(player);
        CrimeNetwork.sendCaptiveStatus(player); // restore the captive screen/indicator on re-login
        // Once per player, ever: the field guide exists (0.8.0 review B1). Nothing is given.
        if (readGuideNotice()) {
            dev.otectus.mcacrime.help.GuideHints.once(player, dev.otectus.mcacrime.help.GuideHints.GUIDE,
                    net.minecraft.network.chat.Component.translatable("mcacrime.guide.discovery",
                            dev.otectus.mcacrime.help.GuideChapter.FIRST_STEPS.link()));
        }
        CrimeBandSync.syncOnLogin(player);
    }

    /**
     * Tells whoever can act on it that this session is read-only.
     *
     * <p>Permission level 2 and above only. An ordinary player learns it the moment they try to do
     * something, from the refusal itself; an operator needs to know before anybody reports that crime
     * has stopped working, because the fix is theirs -- restore a backup, or update the mod.
     */
    private static void warnOperator(ServerPlayer player, MinecraftServer server) {
        if (ServerMutationGate.allows(server) || !player.hasPermissions(2)) {
            return;
        }
        player.sendSystemMessage(Component.translatable("mcacrime.readonly"));
    }

    /**
     * Hands over anything this player is owed and could not be given at the time.
     *
     * <p>Called on login and after confirmed thief death for owners who are online and alive.
     * What does not fit remains in escrow for a later login. An ambiguous external result records
     * a receipt and suspends automatic retry until it can be reconciled.
     */
    public static void deliverEscrow(ServerPlayer player, MinecraftServer server) {
        if (player == null || !player.isAlive() || !ServerMutationGate.allows(server)) return;
        if (dev.otectus.mcacrime.jail.JailService.isJailed(player)) return;
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.isCaptive(player.getUUID())) return;
        if (data.propertyEscrowFor(player.getUUID()).isEmpty()) {
            return;
        }
        int closed = PropertyEscrow.deliverPending(data, player.getUUID(), lot -> handover(player, lot), server.overworld().getGameTime());
        if (closed > 0) {
            player.sendSystemMessage(Component.translatable("mcacrime.escrow.delivered", closed));
        }
    }

    /**
     * One lot into one player's inventory or balance.
     *
     * <p>{@code Inventory.add} shrinks the stack it is handed and leaves the overflow in it, so what
     * comes back from this is literally what the inventory refused. The currency adapter must
     * confirm its credit; a failure is ambiguous and must not be retried automatically.
     */
    private static PropertyLot handover(ServerPlayer player, PropertyLot lot) {
        var currency = lot.providerId().isEmpty()
                ? Currencies.active()
                : java.util.Optional.ofNullable(net.minecraft.resources.ResourceLocation.tryParse(lot.providerId()))
                        .flatMap(Currencies::byId)
                        .orElse(null);
        if (lot.currency() > 0L && currency == null) return lot;
        CompoundTag stillOwed = null;
        if (lot.hasStack()) {
            ItemStack stack = lot.stack(player.registryAccess());
            if (stack.isEmpty()) return lot; // A missing item mod cannot erase the saved stack.
            player.getInventory().add(stack);
            if (!stack.isEmpty()) stillOwed = (CompoundTag) stack.save(player.registryAccess(), new CompoundTag());
        }
        long owedCurrency = lot.currency();
        if (owedCurrency > 0L) {
            long left = currency.creditBounded(player, owedCurrency, TransactionReason.RECOVERY);
            if (left < 0L)
                throw new IllegalStateException("Currency provider did not confirm property delivery");
            owedCurrency = left;
        }
        if (java.util.Objects.equals(stillOwed, lot.stackTag()) && owedCurrency == lot.currency()) return lot;
        return lot.remaining(stillOwed, owedCurrency);
    }

    private static boolean readGuideNotice() {
        try {
            return dev.otectus.mcacrime.McaCrimeConfig.COMMON.guideDiscoveryNotice.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }
}
