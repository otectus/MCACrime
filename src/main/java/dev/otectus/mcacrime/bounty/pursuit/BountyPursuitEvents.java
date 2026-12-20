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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.UUID;

/**
 * NeoForge 1.21.1 gameplay event subscribers for dispatched bounty guards and pre-intake rescue escorts (1.0.1 §§3-4):
 * zero gear/loot/XP drops, conversion & interaction locks, collateral-damage prevention, nonlethal subdual,
 * orphan reconciliation after chunk load/restart, and mount/portal/item-teleport escape blocks.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class BountyPursuitEvents {

    private BountyPursuitEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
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
    public static void onLivingDeathCleanup(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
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
        if (event.getEntity() instanceof ServerPlayer rescuer
                && event.getTarget() instanceof ServerPlayer captive
                && !rescuer.getUUID().equals(captive.getUUID())
                && event.getHand() == InteractionHand.MAIN_HAND
                && BountyPursuitService.isActiveEscortCaptive(rescuer.getServer(), captive.getUUID())) {
            ItemStack held = rescuer.getMainHandItem();
            boolean keyHandledByRestraint = dev.otectus.mcacrime.item.CrimeItems.keyOpens(held).isPresent()
                    || dev.otectus.mcacrime.restraint.RemovalService.isOperatorTool(held);
            if (!keyHandledByRestraint && (rescuer.isShiftKeyDown()
                    || dev.otectus.mcacrime.item.CrimeItems.hasCuttingTool(rescuer)
                    || held.is(dev.otectus.mcacrime.item.CrimeItems.LOCKPICK.get()))) {
                dev.otectus.mcacrime.action.CrimeActionService.startTargeted(
                        rescuer, dev.otectus.mcacrime.action.CrimeActionIds.RESCUE,
                        captive.getUUID(), UUID.randomUUID());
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
        LivingEntity proposed = event.getNewAboutToBeSetTarget();
        if (proposed == null) {
            return;
        }
        if (!isPermittedBountyGuardTarget(level, event.getEntity(), proposed)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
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
            return true;
        }
        if (McaCompat.isMcaVillager(candidate) || candidate instanceof Animal || candidate instanceof OwnableEntity) {
            return false;
        }
        BountyEncounter enc = BountyPursuitService.activeEncounterForGuard(level.getServer(), guard.getUUID());
        if (enc == null || !enc.isPursuit()) {
            return false;
        }
        return candidate instanceof ServerPlayer sp && sp.getUUID().equals(enc.targetPlayerId());
    }

    /**
     * Runs at {@code EventPriority.LOW} on {@code LivingDamageEvent.Pre} (post-armor & post-resistance,
     * immediately before NeoForge 1.21.1 {@code DamageContainer.Reduction.ABSORPTION}). Passing
     * {@code absorptionAlreadyConsumed = false} into {@link BountyCaptureRules#evaluateHit} yields the
     * exact same post-hit health & absorption outcome as Forge 1.20.1.
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onLivingDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)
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
        if (enc == null || !enc.targetPlayerId().equals(victim.getUUID()) || !enc.isPursuit()) {
            event.setNewDamage(0.0F);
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
                event.getNewDamage(),
                false, // NeoForge 1.21.1 LivingDamageEvent.Pre runs BEFORE absorption subtraction
                McaCrimeConfig.COMMON.bountyCaptureHealthFraction.get(),
                false,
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
        event.setNewDamage(Math.max(0.0F, decision.adjustedDamage()));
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
    public static void onEnderPearlTeleport(EntityTeleportEvent.EnderPearl event) {
        ServerPlayer player = event.getPlayer();
        if (player != null && BountyPursuitService.isActiveEscortCaptive(player.getServer(), player.getUUID())) {
            event.setCanceled(true);
            player.displayClientMessage(
                    Component.translatable("mcacrime.bounty.escort.action_blocked"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onChorusFruitTeleport(EntityTeleportEvent.ChorusFruit event) {
        if (event.getEntityLiving() instanceof ServerPlayer player
                && BountyPursuitService.isActiveEscortCaptive(player.getServer(), player.getUUID())) {
            event.setCanceled(true);
            player.displayClientMessage(
                    Component.translatable("mcacrime.bounty.escort.action_blocked"), true);
        }
    }
}
