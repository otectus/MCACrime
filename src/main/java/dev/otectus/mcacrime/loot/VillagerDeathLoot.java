package dev.otectus.mcacrime.loot;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.TownsteadEquipmentProvenance;
import dev.otectus.mcacrime.economy.fence.FenceDeathStock;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.util.*;

/** Drops equipment and one output bundle per available trade; MCA continues to own its carried-inventory drop. */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class VillagerDeathLoot {
    private static final Map<LivingEntity, Gear> PENDING = new WeakHashMap<>();
    private static final class Gear {
        final Map<EquipmentSlot, ItemStack> removed = new EnumMap<>(EquipmentSlot.class);
        final Set<ItemStack> identities = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean handled;
    }
    private static final ClassValue<Boolean> MCA_PRESERVES_EQUIPMENT = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    c.getDeclaredField("borrowedEquipment");
                    return true;
                } catch (NoSuchFieldException ignored) {
                }
            }
            return false;
        }
    };

    /**
     * True on MCA 7.8.0+, where {@code VillagerEntityMCA} moves non-borrowed cleared equipment
     * into {@code inventory} and drops it itself during {@code die()}.
     */
    public static boolean mcaPreservesEquipmentOnDeath(LivingEntity entity) {
        return entity != null && MCA_PRESERVES_EQUIPMENT.get(entity.getClass());
    }

    private VillagerDeathLoot() {}

    /** Called before MCA clears equipment in die(), which happens before LivingDeathEvent. */
    public static void beforeEquipmentChange(Mob mob, EquipmentSlot slot, ItemStack replacement) {
        if (mob.level().isClientSide || mob.isAlive() || !replacement.isEmpty()
                || dev.otectus.mcacrime.compat.MobCompatibilityBridge.isProxy(mob)
                || mcaPreservesEquipmentOnDeath(mob)
                || !McaCompat.isMcaVillager(mob) || !McaCrimeConfig.COMMON.dropVillagerEquipment.get()) return;
        ItemStack equipped = mob.getItemBySlot(slot);
        if (equipped.isEmpty() || !dropsAsEquipment(mob, slot, equipped)) return;
        Gear gear = PENDING.computeIfAbsent(mob, ignored -> new Gear());
        if (!gear.handled && gear.identities.add(equipped)) gear.removed.putIfAbsent(slot, equipped.copy());
    }

    /**
     * Whether this mod has to make sure an equipped stack drops.
     *
     * <p>The old rule was "is this the same object as an inventory stack?", and it survives here as
     * the {@code UNKNOWN} answer: MCA equips inventory items by reference, so an equal but separate
     * item really is extra loot, and reference identity is the only way to tell. Townstead adds a
     * third possibility the rule cannot see — a stack that belongs to nobody because it is a copy the
     * settlement mod put in the hand for the look of a work shift. Dropping that is how one hoe
     * became two.
     *
     * <p>Note what does not appear here: no comparison by equality, anywhere. Two identical iron hoes
     * on one villager are two items and have to produce two drops.
     */
    private static boolean dropsAsEquipment(LivingEntity entity, EquipmentSlot slot, ItemStack stack) {
        return TownsteadEquipmentProvenance.classify(entity, slot, stack).dropsAsEquipment();
    }

    @SubscribeEvent
    public static void onLivingTick(EntityTickEvent.Pre event) {
        if (PENDING.isEmpty()) return;
        if (event.getEntity() instanceof LivingEntity living && !living.level().isClientSide && living.isAlive()) {
            PENDING.remove(living);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level)
                || dev.otectus.mcacrime.compat.MobCompatibilityBridge.isProxy(victim)
                || !McaCompat.isMcaVillager(victim)
                || !(victim instanceof AbstractVillager villager)) return;
        Gear gear = PENDING.computeIfAbsent(victim, ignored -> new Gear());
        if (gear.handled) return;
        gear.handled = true;
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) return;

        if (McaCrimeConfig.COMMON.dropVillagerEquipment.get()) {
            if (!mcaPreservesEquipmentOnDeath(victim)) {
                // Older/newer MCA builds may leave gear for vanilla. Cover both without duplicating it.
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    ItemStack stack = victim.getItemBySlot(slot);
                    if (!stack.isEmpty() && dropsAsEquipment(victim, slot, stack))
                        gear.removed.putIfAbsent(slot, stack.copy());
                }
                List<ItemStack> existing = new ArrayList<>();
                event.getDrops().forEach(drop -> existing.add(drop.getItem().copy()));
                for (ItemStack stack : gear.removed.values()) {
                    if (DeathLoot.vanishes(stack)) continue;
                    ItemStack missing = DeathLoot.missingEquipment(stack, existing);
                    if (!missing.isEmpty()) add(level, victim, event, List.of(missing));
                }
            }
            // The other half of the Townstead swap, and the only item in this method that nothing else
            // can possibly have dropped: while a villager is on shift, whatever they were carrying
            // before it lives in Townstead's own map -- not in the inventory MCA drops, and not in a
            // hand anything reads. It is therefore added verbatim rather than reconciled against the
            // existing drops: the reconciliation above exists to avoid duplicating what MCA already
            // dropped, and applying it here would delete a genuine second copy of a tool the villager
            // happened to own twice.
            ItemStack stashed = TownsteadEquipmentProvenance.unclaimedStash(victim);
            if (!stashed.isEmpty() && !DeathLoot.vanishes(stashed))
                add(level, victim, event, List.of(stashed.copy()));
        }

        if (McaCrimeConfig.COMMON.dropVillagerTradeStock.get() && !villager.isBaby()) {
            int budget = McaCrimeConfig.COMMON.maxTradeDeathDropStacks.get();
            if (FenceDeathStock.isFence(level, villager)) {
                add(level, victim, event, FenceDeathStock.take(level, villager, budget));
            } else {
                // Only current, unlocked offers. Sold-out offers have nothing left to drop.
                for (var offer : villager.getOffers()) {
                    if (budget <= 0) break;
                    var stacks = DeathLoot.split(offer.getResult(), DeathLoot.tradeDropCount(offer), budget);
                    if (stacks.isEmpty()) continue;
                    add(level, victim, event, stacks);
                    budget -= stacks.size();
                    offer.setToOutOfStock();
                }
            }
        }
        gear.removed.clear();
        gear.identities.clear();
        // The villager is gone, so Townstead's work-tool record for them is too. Townstead clears
        // its own on the next tick that reaches it, but a dead villager may never get one.
        TownsteadEquipmentProvenance.forget(victim.getUUID());
    }

    private static void add(ServerLevel level, LivingEntity victim, LivingDropsEvent event, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            ItemEntity drop = new ItemEntity(level, victim.getX(), victim.getY(), victim.getZ(), stack);
            drop.setDefaultPickUpDelay();
            event.getDrops().add(drop);
        }
    }
}
