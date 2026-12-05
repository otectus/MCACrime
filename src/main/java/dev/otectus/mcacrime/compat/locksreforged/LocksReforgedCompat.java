package dev.otectus.mcacrime.compat.locksreforged;

import dev.otectus.mcacrime.economy.fence.FenceGoodsRegistry;
import dev.otectus.mcacrime.economy.fence.IllicitGoodsProvider;
import dev.otectus.mcacrime.util.CrimeDebug;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Locks Reforged as a source of fence stock (spec section "Locks Reforged compatibility").
 *
 * <p>Locks and lockpicks are the one contraband category this mod does not have to invent: that mod
 * already tiers them by security, and its own documentation treats picks as something the economy
 * hands out. What a fence adds is the other half of that economy -- somewhere to buy a pick without
 * asking a blacksmith, and somewhere to sell a lock nobody should ask where you got.
 *
 * <p><b>No Locks type is named anywhere in this file, and none may be.</b> The items are looked up by
 * registry id and an id nothing registers is skipped in silence, which is what makes the class safe
 * to load whether or not the mod is installed, and makes removing the mod later cost a fence a row
 * rather than corrupting anything. The tier table is therefore plain strings and numbers, and is a
 * pure static so it can be asserted without a registry.
 */
public final class LocksReforgedCompat implements IllicitGoodsProvider {

    /** The Locks Reforged mod id, and the namespace every lookup below uses. */
    public static final String MOD_ID = "locks";

    /** What a fence charges for one Locks Reforged good before any Karma/Heat modifier. */
    public record LocksGood(String id, long basePrice) {
    }

    /** Security tier -> what a lock of that tier is worth. Picks are priced off the same table. */
    private static final Map<String, Long> LOCK_TIERS = new LinkedHashMap<>();
    /** A key is worth what it opens, which is nothing until somebody cuts it. */
    private static final long KEY_PRICE = 3L;
    /** A key that opens everything is the most valuable thing on this counter. */
    private static final long MASTER_KEY_PRICE = 48L;
    /** A pick is worth three quarters of the lock it defeats: always cheaper than what it beats. */
    private static final double PICK_RATIO = 0.75D;

    static {
        LOCK_TIERS.put("wood", 4L);
        LOCK_TIERS.put("copper", 5L);
        LOCK_TIERS.put("iron", 8L);
        LOCK_TIERS.put("steel", 10L);
        LOCK_TIERS.put("gold", 12L);
        LOCK_TIERS.put("diamond", 20L);
        LOCK_TIERS.put("netherite", 32L);
    }

    /** Resolved once: Locks Reforged's own "is anything lockable here" lookup, or null. */
    private static volatile java.lang.reflect.Method intersecting;
    private static volatile boolean intersectingResolved;
    private static volatile boolean ownershipProbeReported;
    /** What the last failed probe said, for the UNAVAILABLE reason. */
    private static volatile String probeFailure;

    /**
     * Whether Locks Reforged already owns a lock covering {@code pos} (§3.16, spec §10.4).
     *
     * <p>Reflective, like everything else about this mod: the method looked up is
     * {@code LocksUtil.intersecting(Level, BlockPos)}, which is that mod's own answer to "which of my
     * lockables cover this block". Asking it is what lets {@code locks.foreignLockPolicy = REFUSE}
     * decline to be a second, contradictory access check on one chest.
     *
     * <p>Three answers since the 0.8.0 review (R11): {@code OWNED}, {@code NOT_OWNED}, or
     * {@code UNAVAILABLE:<reason>} when the lookup could not be reached or failed. "I could not determine
     * this" is no longer folded into "not owned": the caller decides what an unknown answer means, and under
     * REFUSE it refuses a new native attachment rather than risk two locks on one block. A probe failure is
     * still reported once.
     *
     * @param level a {@code Level}; anything else answers UNAVAILABLE
     * @param pos   a {@code BlockPos}
     */
    public static String ownership(Object level, Object pos) {
        if (!(level instanceof net.minecraft.world.level.Level world)
                || !(pos instanceof net.minecraft.core.BlockPos blockPos)) {
            return "UNAVAILABLE:not a level and a block position";
        }
        java.lang.reflect.Method method = resolveIntersecting();
        if (method == null) {
            return "UNAVAILABLE:" + (probeFailure == null ? "lookup not found" : probeFailure);
        }
        try {
            Object result = method.invoke(null, world, blockPos);
            if (result instanceof java.util.stream.Stream<?> stream) {
                return stream.findAny().isPresent() ? "OWNED" : "NOT_OWNED";
            }
            String shape = result == null ? "null" : result.getClass().getName();
            reportProbeFailure("unexpected lookup result " + shape);
            return "UNAVAILABLE:unexpected lookup result " + shape;
        } catch (Throwable t) {
            reportProbeFailure(t.toString());
            return "UNAVAILABLE:" + t;
        }
    }

    /** The pre-review boolean: true only for a positive answer. */
    public static boolean ownsLock(Object level, Object pos) {
        return "OWNED".equals(ownership(level, pos));
    }

    private static java.lang.reflect.Method resolveIntersecting() {
        if (intersectingResolved) {
            return intersecting;
        }
        synchronized (LocksReforgedCompat.class) {
            if (intersectingResolved) {
                return intersecting;
            }
            intersectingResolved = true;
            try {
                intersecting = Class.forName("melonslise.locks.common.util.LocksUtil")
                        .getMethod("intersecting", net.minecraft.world.level.Level.class,
                                net.minecraft.core.BlockPos.class);
            } catch (Throwable t) {
                intersecting = null;
                reportProbeFailure(t.toString());
            }
            return intersecting;
        }
    }

    private static void reportProbeFailure(String detail) {
        probeFailure = detail;
        if (ownershipProbeReported) {
            return;
        }
        ownershipProbeReported = true;
        dev.otectus.mcacrime.McaCrime.LOGGER.warn("MCA: Crime - Locks Reforged is installed but its lock "
                + "lookup could not be reached, so locks.foreignLockPolicy cannot tell which blocks it "
                + "already owns. Under REFUSE, new MCA: Crime locks are refused until it can (existing locks "
                + "keep working); IGNORE allows them. ({})", detail);
    }

    /** Test hook: forgets the resolved probe. */
    public static synchronized void resetOwnershipProbe() {
        intersecting = null;
        intersectingResolved = false;
        ownershipProbeReported = false;
        probeFailure = null;
    }

    /**
     * Installs the provider. Called only by {@code LocksReforgedBridge}, and only once the mod is
     * confirmed present and the integration is switched on.
     */
    public static void register() {
        FenceGoodsRegistry.registerProvider(new LocksReforgedCompat());
        CrimeDebug.compat("Locks Reforged illicit-goods provider enabled");
    }

    /**
     * Registers {@code mcacrime:lockpick} stats (strength 0.35, enchantability 10, durability 48) into
     * Locks Reforged's {@code LockTypeRegistry} reflectively so our pick opens tiered locks without
     * fallback-stat log spam and survives datapack/config reloads.
     */
    @SuppressWarnings("unchecked")
    public static boolean registerLockpickStats() {
        try {
            Class<?> registryClass = Class.forName("melonslise.locks.common.init.LockTypeRegistry");
            Class<?> statsClass = Class.forName("melonslise.locks.common.init.LockTypeRegistry$LockPickStats");
            Object stats = statsClass.getConstructor(float.class, boolean.class, int.class, int.class)
                    .newInstance(0.35F, false, 10, 48);
            ResourceLocation id = dev.otectus.mcacrime.McaCrime.id("lockpick");

            var defaultsField = registryClass.getDeclaredField("LOCKPICK_DEFAULTS");
            defaultsField.setAccessible(true);
            Object defaultsObj = defaultsField.get(null);
            if (defaultsObj instanceof Map<?, ?> defaults) {
                ((Map<ResourceLocation, Object>) defaults).putIfAbsent(id, stats);
            }

            var statsField = registryClass.getDeclaredField("LOCKPICK_STATS");
            statsField.setAccessible(true);
            Object activeObj = statsField.get(null);
            if (activeObj instanceof Map<?, ?> active) {
                ((Map<ResourceLocation, Object>) active).putIfAbsent(id, stats);
            }
            CrimeDebug.compat("Registered mcacrime:lockpick stats with Locks Reforged LockTypeRegistry");
            return true;
        } catch (Throwable t) {
            dev.otectus.mcacrime.McaCrime.LOGGER.debug(
                    "MCA: Crime - could not register mcacrime:lockpick stats in Locks Reforged LockTypeRegistry ({})",
                    t.toString());
            return false;
        }
    }

    /**
     * Every Locks Reforged good a fence deals in, priced. Pure: no registry, no mod, no game.
     *
     * <p>Locks by ascending tier, then picks by ascending tier, then keys -- the order a fence's book
     * reads in, and the order the test asserts against.
     */
    public static List<LocksGood> tierTable() {
        List<LocksGood> table = new ArrayList<>();
        LOCK_TIERS.forEach((tier, price) -> table.add(new LocksGood(tier + "_lock", price)));
        LOCK_TIERS.forEach((tier, price) ->
                table.add(new LocksGood(tier + "_lock_pick", Math.max(1L, Math.round(price * PICK_RATIO)))));
        table.add(new LocksGood("key", KEY_PRICE));
        table.add(new LocksGood("key_blank", KEY_PRICE));
        table.add(new LocksGood("key_ring", KEY_PRICE));
        table.add(new LocksGood("master_key", MASTER_KEY_PRICE));
        return table;
    }

    /**
     * Adds whatever of the table this installation actually has.
     *
     * <p>Both directions for everything: the spec asks for picks and locks to be sold and, optionally,
     * bought, and a fence that would sell you a lock but not take one off your hands is a shop rather
     * than a fence. The tags remain the finer control, and the blacklist still beats this.
     */
    @Override
    public void contribute(FenceGoodsRegistry registry) {
        try {
            if (!dev.otectus.mcacrime.McaCrimeConfig.COMMON.locksReforgedFenceTrades.get()) {
                return;
            }
        } catch (IllegalStateException ignored) {
            // Tests or pre-config reloads still evaluate defaults.
        }
        int added = 0;
        for (LocksGood good : tierTable()) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(MOD_ID, good.id());
            if (BuiltInRegistries.ITEM.getOptional(id).isEmpty()) {
                continue; // this installation does not have that one; say nothing about it
            }
            registry.contribute(id, good.basePrice(), true, true);
            added++;
        }
        CrimeDebug.compat("Locks Reforged contributed {} good(s) to the fence pool", added);
    }
}
