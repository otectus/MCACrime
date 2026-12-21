package dev.otectus.mcacrime.bounty.pursuit;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.schedule.Schedule;
import net.minecraft.world.entity.schedule.ScheduleBuilder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Spawns, equips, refreshes, and cleanly withdraws temporary elite MCA bounty guards (1.0.1 §3).
 *
 * <p>Uses actual {@code mca:male_villager} / {@code mca:female_villager} entities with profession
 * {@code mca:guard} and refreshed positive {@code DespawnDelay} so villagers never flee in panic and
 * temporary hunters never claim beds or drift village population counts. Enforces full Netherite
 * {@code Protection III} + {@code Sharpness III} + {@code Curse of Vanishing} equipment with hard
 * zero drop chances and an explicit {@code mcacrime_bounty_gear} {@code CUSTOM_DATA} component flag.
 */
public final class BountyGuardSpawner {

    public static final String BOUNTY_GUARD_TAG = "mcacrime_bounty_guard";
    public static final String LEGACY_BOUNTY_RAIDER_TAG = "mcacrime_bounty_raider";
    public static final String BOUNTY_GEAR_NBT = "mcacrime_bounty_gear";

    public static final int TEMPORARY_DESPAWN_DELAY = 24_000;
    private static final float LOW_HEALTH_RETREAT_FRACTION = 0.25F;
    private static volatile Schedule activeDutySchedule;
    private static final ResourceLocation HEALTH_MOD_ID = McaCrime.id("bounty_guard_health");
    private static final ResourceLocation KNOCKBACK_MOD_ID = McaCrime.id("bounty_guard_steadfast");

    private static final ResourceLocation MCA_MALE = ResourceLocation.fromNamespaceAndPath("mca", "male_villager");
    private static final ResourceLocation MCA_FEMALE = ResourceLocation.fromNamespaceAndPath("mca", "female_villager");
    private static final java.util.Set<java.util.UUID> SPAWNING_NOW = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private BountyGuardSpawner() {
    }

    public static boolean isSpawningNow(@Nullable Entity entity) {
        return entity != null && SPAWNING_NOW.contains(entity.getUUID());
    }

    public static boolean isBountyGuard(@Nullable Entity entity) {
        return entity != null && entity.getTags().contains(BOUNTY_GUARD_TAG);
    }

    public static boolean isLegacyBountyRaider(@Nullable Entity entity) {
        return entity != null && entity.getTags().contains(LEGACY_BOUNTY_RAIDER_TAG);
    }

    public static boolean isBountyGear(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CustomData custom = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return custom.contains(BOUNTY_GEAR_NBT) && custom.copyTag().getBoolean(BOUNTY_GEAR_NBT);
    }

    /** Registry-free overload for unit tests verifying the non-droppable gear marker. */
    public static ItemStack createBountyGear(Item item, boolean weapon) {
        return createBountyGear(null, item, weapon);
    }

    /** Builds one piece of elite Netherite bounty-guard equipment stamped non-droppable. */
    public static ItemStack createBountyGear(@Nullable HolderLookup.Provider registries, Item item, boolean weapon) {
        ItemStack stack = new ItemStack(item);
        if (registries != null) {
            HolderLookup.RegistryLookup<Enchantment> enchLookup =
                    registries.lookup(Registries.ENCHANTMENT).orElse(null);
            if (enchLookup != null) {
                enchLookup.get(weapon ? Enchantments.SHARPNESS : Enchantments.PROTECTION)
                        .ifPresent(holder -> stack.enchant(holder, 3));
                enchLookup.get(Enchantments.VANISHING_CURSE)
                        .ifPresent(holder -> stack.enchant(holder, 1));
            }
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(BOUNTY_GEAR_NBT, true));
        stack.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        return stack;
    }

    /**
     * Equips full Netherite armor + sword with zero drop chance and no loot pickup, seeding the
     * villager's carrier inventory with the exact same {@link ItemStack} instances passed to
     * {@code setItemSlot} so MCA's {@code VillagerEntityMCA.setItemSlot} recognizes them as borrowed
     * equipment instead of overflowing and dropping items onto the ground.
     */
    public static void equipEliteLoadout(Mob guard) {
        clearBountyInventoryAndSlots(guard);
        HolderLookup.Provider registries = guard.registryAccess();
        ItemStack head = createBountyGear(registries, Items.NETHERITE_HELMET, false);
        ItemStack chest = createBountyGear(registries, Items.NETHERITE_CHESTPLATE, false);
        ItemStack legs = createBountyGear(registries, Items.NETHERITE_LEGGINGS, false);
        ItemStack feet = createBountyGear(registries, Items.NETHERITE_BOOTS, false);
        ItemStack sword = createBountyGear(registries, Items.NETHERITE_SWORD, true);
        if (guard instanceof net.minecraft.world.entity.npc.InventoryCarrier carrier
                && carrier.getInventory() != null) {
            carrier.getInventory().addItem(head);
            carrier.getInventory().addItem(chest);
            carrier.getInventory().addItem(legs);
            carrier.getInventory().addItem(feet);
            carrier.getInventory().addItem(sword);
        }
        EquipmentSlot dominant = McaCompat.dominantSlot(guard);
        EquipmentSlot opposing = dominant == EquipmentSlot.OFFHAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
        guard.setItemSlot(EquipmentSlot.HEAD, head);
        guard.setItemSlot(EquipmentSlot.CHEST, chest);
        guard.setItemSlot(EquipmentSlot.LEGS, legs);
        guard.setItemSlot(EquipmentSlot.FEET, feet);
        guard.setItemSlot(dominant, sword);
        guard.setItemSlot(opposing, ItemStack.EMPTY);
        McaCompat.setArmorWear(guard, true);
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            guard.setDropChance(slot, 0.0F);
        }
        guard.setCanPickUpLoot(false);
    }

    /** True when the guard is currently wearing full bounty-stamped armor and holding a bounty weapon. */
    public static boolean hasCompleteBountyLoadout(Mob guard) {
        EquipmentSlot dominant = McaCompat.dominantSlot(guard);
        return isBountyGear(guard.getItemBySlot(EquipmentSlot.HEAD))
                && isBountyGear(guard.getItemBySlot(EquipmentSlot.CHEST))
                && isBountyGear(guard.getItemBySlot(EquipmentSlot.LEGS))
                && isBountyGear(guard.getItemBySlot(EquipmentSlot.FEET))
                && isBountyGear(guard.getItemBySlot(dominant));
    }

    /** Idempotently applies configured max health (~40 HP default) and knockback resistance. */
    public static void applyAttributes(LivingEntity guard, double targetMaxHealth, boolean healToFull) {
        AttributeInstance maxHealth = guard.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.removeModifier(HEALTH_MOD_ID);
            double delta = Math.max(0.0D, targetMaxHealth - maxHealth.getBaseValue());
            if (delta > 0.0D) {
                maxHealth.addPermanentModifier(new AttributeModifier(
                        HEALTH_MOD_ID, delta, AttributeModifier.Operation.ADD_VALUE));
            }
            if (healToFull || guard.getHealth() > guard.getMaxHealth()) {
                guard.setHealth(guard.getMaxHealth());
            }
        }
        AttributeInstance kb = guard.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (kb != null) {
            kb.removeModifier(KNOCKBACK_MOD_ID);
            kb.addPermanentModifier(new AttributeModifier(
                    KNOCKBACK_MOD_ID, 0.25D, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** Keeps the temporary MCA guard exempt from bed/home claiming and premature internal despawn. */
    public static void refreshTemporaryStatus(Entity guard) {
        McaCompat.setDespawnDelay(guard, TEMPORARY_DESPAWN_DELAY);
        if (guard instanceof Mob mob) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                mob.setDropChance(slot, 0.0F);
            }
            mob.setCanPickUpLoot(false);
        }
    }

    /** Pure-vanilla 24/7 WORK schedule so active temporary bounty guards stay on duty day and night. */
    public static Schedule activeDutySchedule() {
        Schedule s = activeDutySchedule;
        if (s == null) {
            s = new ScheduleBuilder(new Schedule()).changeActivityAt(0, Activity.WORK).build();
            activeDutySchedule = s;
        }
        return s;
    }

    /** Installs the 24/7 active-duty WORK schedule on a temporary bounty guard without suppressing low-HP retreat. */
    public static void installActiveDutySchedule(@Nullable LivingEntity entity) {
        if (entity == null || !isBountyGuard(entity)) {
            return;
        }
        try {
            var brain = entity.getBrain();
            Schedule duty = activeDutySchedule();
            if (brain.getSchedule() != duty) {
                brain.setSchedule(duty);
            }
            if (entity.getHealth() >= entity.getMaxHealth() * LOW_HEALTH_RETREAT_FRACTION
                    && !brain.isActive(Activity.WORK)) {
                brain.setActiveActivityIfPossible(Activity.WORK);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Erases residential/worksite POI memories so temporary bounty guards never claim beds or village slots. */
    private static void eraseResidentialMemories(LivingEntity entity) {
        try {
            var brain = entity.getBrain();
            brain.eraseMemory(MemoryModuleType.HOME);
            brain.eraseMemory(MemoryModuleType.JOB_SITE);
            brain.eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
            brain.eraseMemory(MemoryModuleType.MEETING_POINT);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Activates MCA's {@code getGuardCorePackage()} combat brain while keeping {@code DespawnDelay > 0}
     * afterward so temporary bounty guards never claim beds or drift village population.
     */
    public static void activateGuardBrain(Mob mob, ServerLevel level) {
        VillagerProfession guardProf = McaCompat.guardProfession().orElse(null);
        eraseResidentialMemories(mob);
        McaCompat.setDespawnDelay(mob, 0);
        if (guardProf != null) {
            McaHandles.setProfession(mob, guardProf);
        }
        dev.otectus.mcacrime.compat.OccupationCompat.refreshBrain(mob, level);
        McaCompat.setDespawnDelay(mob, TEMPORARY_DESPAWN_DELAY);
        installActiveDutySchedule(mob);
        McaCompat.setArmorWear(mob, true);
        eraseResidentialMemories(mob);
    }

    /**
     * Cheap drift-only readiness guard called during active pursuit/escort ticks. Repairs profession,
     * schedule, bogus healthy-HP panic, or stripped bounty gear ONLY when drift is actually detected;
     * never heals HP and preserves MCA's legitimate low-health ({@code < 25%} HP) tactical retreat.
     */
    public static void ensureGuardReady(Mob mob, ServerLevel level) {
        if (mob == null || !mob.isAlive() || !isBountyGuard(mob)) {
            return;
        }
        boolean healthy = mob.getHealth() >= mob.getMaxHealth() * LOW_HEALTH_RETREAT_FRACTION;
        boolean lostGuardRole = !McaCompat.isGuard(mob);
        boolean bogusPanic = healthy && McaCompat.isPanicking(mob);
        if (lostGuardRole || bogusPanic) {
            activateGuardBrain(mob, level);
        } else {
            installActiveDutySchedule(mob);
            McaCompat.setArmorWear(mob, true);
        }
        if (!hasCompleteBountyLoadout(mob)) {
            equipEliteLoadout(mob);
        }
    }

    /** Clears combat orders, carrier inventory, and equipment before discarding a temporary bounty guard cleanly. */
    public static void clearBountyInventoryAndSlots(@Nullable Entity guard) {
        if (guard instanceof net.minecraft.world.entity.npc.InventoryCarrier carrier
                && carrier.getInventory() != null) {
            carrier.getInventory().clearContent();
        }
        if (guard instanceof LivingEntity living) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                living.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
        if (guard instanceof net.minecraft.world.entity.npc.InventoryCarrier carrier
                && carrier.getInventory() != null) {
            carrier.getInventory().clearContent();
        }
    }

    public static void withdrawGuard(@Nullable Entity guard) {
        if (guard == null) {
            return;
        }
        McaCompat.releaseVillagerControl(guard);
        clearBountyInventoryAndSlots(guard);
        if (!guard.isRemoved()) {
            guard.discard();
        }
    }

    /**
     * Spawns up to {@code count} temporary elite MCA bounty guards on safe, loaded exterior ground
     * 18..30 blocks from {@code targetPos}, outside residential MCA buildings and protected claims.
     */
    public static List<Mob> spawnParty(ServerLevel level, BlockPos targetPos, int count, double configuredHealth) {
        EntityType<?> maleType = BuiltInRegistries.ENTITY_TYPE.getOptional(MCA_MALE).orElse(null);
        EntityType<?> femaleType = BuiltInRegistries.ENTITY_TYPE.getOptional(MCA_FEMALE).orElse(null);
        VillagerProfession guardProf = McaCompat.guardProfession().orElse(null);
        if ((maleType == null && femaleType == null) || guardProf == null || !McaHandles.available()) {
            return List.of();
        }

        List<McaHandles.BuildingView> nearbyBuildings = resolveNearbyBuildings(level, targetPos);
        List<BlockPos> spawnPositions = findSafeSpawnPositions(level, targetPos, count, nearbyBuildings);
        if (spawnPositions.isEmpty()) {
            return List.of();
        }

        List<Mob> spawned = new ArrayList<>(spawnPositions.size());
        RandomSource random = level.getRandom();
        for (int i = 0; i < spawnPositions.size(); i++) {
            BlockPos pos = spawnPositions.get(i);
            EntityType<?> chosen = (i % 2 == 0)
                    ? (maleType != null ? maleType : femaleType)
                    : (femaleType != null ? femaleType : maleType);
            Entity raw = chosen.create(level);
            if (!(raw instanceof Mob mob)) {
                if (raw != null) {
                    raw.discard();
                }
                continue;
            }
            mob.moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, random.nextFloat() * 360.0F, 0.0F);
            try {
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null);
            } catch (Throwable ignored) {
            }
            mob.addTag(BOUNTY_GUARD_TAG);
            mob.setPersistenceRequired();
            McaHandles.setProfession(mob, guardProf);
            applyAttributes(mob, configuredHealth, true);
            SPAWNING_NOW.add(mob.getUUID());
            final boolean added;
            try {
                added = level.addFreshEntity(mob);
            } finally {
                SPAWNING_NOW.remove(mob.getUUID());
            }
            if (added) {
                activateGuardBrain(mob, level);
                equipEliteLoadout(mob);
                applyAttributes(mob, configuredHealth, true);
                spawned.add(mob);
            } else {
                withdrawGuard(mob);
            }
        }
        return spawned;
    }

    private static List<McaHandles.BuildingView> resolveNearbyBuildings(ServerLevel level, BlockPos near) {
        var vid = McaCompat.findNearestVillageId(level, near, 96);
        if (vid.isEmpty()) {
            return List.of();
        }
        return McaHandles.villageBuildings(McaHandles.village(level, vid.getAsInt()));
    }

    private static List<BlockPos> findSafeSpawnPositions(ServerLevel level, BlockPos targetPos, int desired,
                                                         List<McaHandles.BuildingView> buildings) {
        List<BlockPos> found = new ArrayList<>(desired);
        RandomSource random = level.getRandom();
        double baseAngle = random.nextDouble() * (Math.PI * 2.0D);
        int[] radii = { 22, 26, 19, 29 };

        for (int r : radii) {
            for (int step = 0; step < 16 && found.size() < desired; step++) {
                double angle = baseAngle + (step * (Math.PI * 2.0D) / 16.0D);
                int cx = targetPos.getX() + (int) Math.round(Math.cos(angle) * r);
                int cz = targetPos.getZ() + (int) Math.round(Math.sin(angle) * r);
                if (!level.hasChunk(cx >> 4, cz >> 4)) {
                    continue;
                }
                int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
                BlockPos candidate = new BlockPos(cx, surfaceY, cz);
                if (Math.abs(candidate.getY() - targetPos.getY()) > 14) {
                    continue;
                }
                Optional<BlockPos> safe = SafeCustodyDestination.validate(level, candidate, 1);
                if (safe.isEmpty()) {
                    continue;
                }
                BlockPos pos = safe.get();
                if (!level.canSeeSky(pos) && level.dimensionType().hasSkyLight()) {
                    continue;
                }
                if (insideAnyBuilding(pos, buildings)) {
                    continue;
                }
                if (!JailConstructionPolicy.allows(level, List.of(pos))) {
                    continue;
                }
                double distSqr = pos.distSqr(targetPos);
                if (distSqr < 15.0D * 15.0D || distSqr > 34.0D * 34.0D) {
                    continue;
                }
                boolean spaced = true;
                for (BlockPos existing : found) {
                    if (existing.distSqr(pos) < 4.0D) {
                        spaced = false;
                        break;
                    }
                }
                if (spaced) {
                    found.add(pos.immutable());
                }
            }
            if (found.size() >= desired) {
                break;
            }
        }
        return found;
    }

    private static boolean insideAnyBuilding(BlockPos pos, List<McaHandles.BuildingView> buildings) {
        for (McaHandles.BuildingView b : buildings) {
            if (pos.getX() >= b.min().getX() - 1 && pos.getX() <= b.max().getX() + 1
                    && pos.getY() >= b.min().getY() - 1 && pos.getY() <= b.max().getY() + 1
                    && pos.getZ() >= b.min().getZ() - 1 && pos.getZ() <= b.max().getZ() + 1) {
                return true;
            }
        }
        return false;
    }

    public static double configuredGuardHealth() {
        try {
            return McaCrimeConfig.COMMON.bountyGuardHealth.get();
        } catch (IllegalStateException ex) {
            return 40.0D;
        }
    }
}
