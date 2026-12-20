package dev.otectus.mcacrime.bounty.pursuit;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.enforcement.ArrestStates;
import dev.otectus.mcacrime.enforcement.OutlawResolver;
import dev.otectus.mcacrime.ledger.WarrantService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.EntityTeleportEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingConversionEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingExperienceDropEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * Forge gameplay event subscribers for dispatched bounty guards and pre-intake rescue escorts (1.0.1 §§3-4):
 * zero gear/loot/XP drops, conversion & interaction locks, collateral-damage prevention, nonlethal subdual,
 * orphan reconciliation after chunk load/restart, and mount/portal/item-teleport escape blocks.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class BountyPursuitEvents {

    private BountyPursuitEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            BountyPursuitService.tickServer(server);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BountyPursuitService.onPlayerLogin(player);
        }
    }

    /** Reconciles loaded bounty guards & retires legacy Crime-owned raiders without touching natural mobs. */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        if (BountyGuardSpawner.isLegacyBountyRaider(entity)) {
            BountyGuardSpawner.withdrawGuard(entity);
            event.setCanceled(true);
            return;
        }
        if (!BountyGuardSpawner.isBountyGuard(entity) || BountyGuardSpawner.isSpawningNow(entity)) {
            return;
        }
        BountyPursuitStore store = BountyPursuitService.store(level.getServer());
        if (store == null || store.activeForGuard(entity.getUUID()) == null) {
            // Orphaned temporary bounty guard from an ended or expired encounter: retire cleanly
            BountyGuardSpawner.withdrawGuard(entity);
            event.setCanceled(true);
            return;
        }
        if (entity instanceof LivingEntity living) {
            if (living instanceof Mob mob) {
                BountyGuardSpawner.activateGuardBrain(mob, level);
                BountyGuardSpawner.equipEliteLoadout(mob);
            }
            BountyGuardSpawner.applyAttributes(living, BountyGuardSpawner.configuredGuardHealth(), false);
            BountyGuardSpawner.refreshTemporaryStatus(living);
        }
    }

    // -------------------------------------------------------------------------
    // Hard zero-loot, zero-XP, zero-conversion, and zero-inventory-access rules
    // -------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeathCleanup(net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        if (!event.isCanceled() && (BountyGuardSpawner.isBountyGuard(event.getEntity())
                || BountyGuardSpawner.isLegacyBountyRaider(event.getEntity()))) {
            BountyGuardSpawner.clearBountyInventoryAndSlots(event.getEntity());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDrops(LivingDropsEvent event) {
        if (BountyGuardSpawner.isBountyGuard(event.getEntity())
                || BountyGuardSpawner.isLegacyBountyRaider(event.getEntity())) {
            event.getDrops().clear();
            event.setCanceled(true);
            return;
        }
        event.getDrops().removeIf(itemEntity -> BountyGuardSpawner.isBountyGear(itemEntity.getItem()));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onExperienceDrop(LivingExperienceDropEvent event) {
        if (BountyGuardSpawner.isBountyGuard(event.getEntity())
                || BountyGuardSpawner.isLegacyBountyRaider(event.getEntity())) {
            event.setDroppedExperience(0);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingConversion(LivingConversionEvent.Pre event) {
        if (BountyGuardSpawner.isBountyGuard(event.getEntity())) {
            event.setCanceled(true);
            BountyGuardSpawner.withdrawGuard(event.getEntity());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (BountyGuardSpawner.isBountyGuard(event.getTarget())) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
            return;
        }
        // Close-range discoverable friend/Town Guard rescue channel when sneak-right-clicking or using a cutting tool
        if (event.getEntity() instanceof ServerPlayer rescuer
                && event.getTarget() instanceof ServerPlayer captive
                && !rescuer.getUUID().equals(captive.getUUID())
                && event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                && BountyPursuitService.isActiveEscortCaptive(rescuer.getServer(), captive.getUUID())) {
            net.minecraft.world.item.ItemStack held = rescuer.getMainHandItem();
            boolean keyHandledByRestraint = dev.otectus.mcacrime.item.CrimeItems.keyOpens(held).isPresent()
                    || dev.otectus.mcacrime.restraint.RemovalService.isOperatorTool(held);
            if (!keyHandledByRestraint && (rescuer.isShiftKeyDown()
                    || dev.otectus.mcacrime.item.CrimeItems.hasCuttingTool(rescuer)
                    || held.is(dev.otectus.mcacrime.item.CrimeItems.LOCKPICK.get()))) {
                dev.otectus.mcacrime.action.CrimeActionService.startTargeted(
                        rescuer, dev.otectus.mcacrime.action.CrimeActionIds.RESCUE,
                        captive.getUUID(), java.util.UUID.randomUUID());
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (BountyGuardSpawner.isBountyGuard(event.getTarget())) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    // -------------------------------------------------------------------------
    // Collateral protection & nonlethal capture at <= bountyCaptureHealthFraction
    // -------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        if (!BountyGuardSpawner.isBountyGuard(event.getEntity())
                || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        LivingEntity proposed = event.getNewTarget();
        if (proposed == null) {
            return;
        }
        if (!isPermittedBountyGuardTarget(level, event.getEntity(), proposed)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        Entity attacker = event.getSource().getEntity();
        if (!BountyGuardSpawner.isBountyGuard(attacker)
                || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        if (!isPermittedBountyGuardTarget(level, attacker, event.getEntity())) {
            event.setCanceled(true);
        }
    }

    private static boolean isPermittedBountyGuardTarget(ServerLevel level, Entity guard, LivingEntity candidate) {
        if (candidate == null || candidate == guard || BountyGuardSpawner.isBountyGuard(candidate)) {
            return false;
        }
        if (candidate instanceof Enemy) {
            return true; // Lawful self-defense against monsters
        }
        if (McaCompat.isMcaVillager(candidate) || candidate instanceof Animal || candidate instanceof OwnableEntity) {
            return false; // Zero collateral targeting of residents, town guards, pets, or livestock
        }
        BountyEncounter enc = BountyPursuitService.activeEncounterForGuard(level.getServer(), guard.getUUID());
        if (enc == null || !enc.isPursuit()) {
            return false; // Never attack captives already in ESCORT or uninvolved players!
        }
        return candidate instanceof ServerPlayer sp && sp.getUUID().equals(enc.targetPlayerId());
    }

    /**
     * Runs at LOWEST priority on {@code LivingDamageEvent} (after armor, Resistance, Absorption, and earlier
     * cancellations on Forge 1.20.1, before {@code DamageIncidentService}'s default priority if needed — note
     * {@code EventPriority.LOW} runs after {@code NORMAL} mitigations and before death finality).
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer victim)
                || victim instanceof FakePlayer
                || !(victim.level() instanceof ServerLevel level)) {
            return;
        }
        Entity rawAttacker = event.getSource().getEntity();
        if (!(rawAttacker instanceof Mob guard) || !BountyGuardSpawner.isBountyGuard(guard)) {
            return;
        }
        MinecraftServer server = level.getServer();
        BountyEncounter enc = BountyPursuitService.activeEncounterForGuard(server, guard.getUUID());
        if (enc == null || !enc.targetPlayerId().equals(victim.getUUID())) {
            event.setCanceled(true);
            return;
        }
        if (!enc.isPursuit()) {
            // Simultaneous second guard hit in the same tick after capture already transitioned to ESCORT!
            event.setCanceled(true);
            return;
        }

        CrimeWorldData data = CrimeWorldData.get(server);
        CustodyRecord held = data.getCustody(victim.getUUID());
        boolean alreadyHeld = (held != null && (held.isLawful() ? held.getOwner().type() != CustodyOwnerType.NONE : true))
                || ArrestStates.inProgress(victim);
        boolean guardInRangeAndSight = guard.isAlive()
                && guard.level() == level
                && guard.distanceToSqr(victim) <= 9.0D * 9.0D
                && guard.hasLineOfSight(victim);
        boolean warrantOpen = WarrantService.open(server, victim.getUUID()).isPresent();
        boolean eligible = OutlawResolver.resolve(victim).bountyEligible();
        boolean exemptMode = victim.isCreative() || victim.isSpectator();

        BountyCaptureRules.CaptureDecision decision = BountyCaptureRules.evaluateHit(
                victim.getHealth(),
                victim.getMaxHealth(),
                victim.getAbsorptionAmount(),
                event.getAmount(),
                true, // Forge 1.20.1 Player.actuallyHurt already consumed absorption before LivingDamageEvent
                McaCrimeConfig.COMMON.bountyCaptureHealthFraction.get(),
                event.isCanceled(),
                victim.isAlive(),
                warrantOpen,
                eligible,
                enc.isPursuit(),
                guardInRangeAndSight,
                exemptMode,
                alreadyHeld);

        if (!decision.capture()) {
            return;
        }
        event.setAmount(decision.adjustedDamage());
        if (decision.adjustedDamage() <= 0.0F) {
            event.setAmount(0.0F);
        }
        BountyPursuitService.beginEscortFromCapture(victim, guard);
    }

    // -------------------------------------------------------------------------
    // Prevent mounts, portals, and item teleports from bypassing escort custody
    // -------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityMount(EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof ServerPlayer player
                && BountyPursuitService.isActiveEscortCaptive(player.getServer(), player.getUUID())) {
            event.setCanceled(true);
            player.displayClientMessage(
                    Component.translatable("mcacrime.bounty.escort.action_blocked"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onTravelToDimension(EntityTravelToDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && BountyPursuitService.isActiveEscortCaptive(player.getServer(), player.getUUID())) {
            event.setCanceled(true);
            player.displayClientMessage(
                    Component.translatable("mcacrime.bounty.escort.action_blocked"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onItemTeleport(EntityTeleportEvent event) {
        // Block player-item teleports (Ender Pearl, Chorus Fruit) while preserving server/command teleports!
        if ((event instanceof EntityTeleportEvent.EnderPearl || event instanceof EntityTeleportEvent.ChorusFruit)
                && event.getEntity() instanceof ServerPlayer player
                && BountyPursuitService.isActiveEscortCaptive(player.getServer(), player.getUUID())) {
            event.setCanceled(true);
            player.displayClientMessage(
                    Component.translatable("mcacrime.bounty.escort.action_blocked"), true);
        }
    }
}
