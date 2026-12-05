package dev.otectus.mcacrime.compat.mana;

import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * The isolated Silence drain adapters (0.7.5 M6.2, specification §15.1).
 *
 * <p>One class, three spell mods, and not one of them is named as a Java type: every member is
 * resolved by string through reflection, because none of the three is on this mod's compile
 * classpath and because {@code OptionalClassloadTest} requires that nothing outside this package is
 * reachable without the mod that needs it. {@code compat/ManaCompat} reaches this class by name and
 * is the only caller.
 *
 * <p>Each adapter is a <b>probe first, drain second</b>: {@link #probe()} resolves the exact members
 * it will later call and records what it found, and {@link #drain} does nothing at all for a mod
 * whose probe failed. That is the difference between an integration and a claim — upstream's TacZ
 * adapter is an empty class whose presence alone sets an unrelated voice-chat flag
 * ({@code CuffedMod.java:176-179}), which is precisely the shape this avoids.
 *
 * <p>No adapter changes a user setting, writes a config or registers anything. The only mutation any
 * of them performs is reducing a pool value the owning mod already exposes a setter for, once per
 * drain call, clamped at zero.
 */
public final class ManaDrainAdapters {

    /** Iron's Spells 'n Spellbooks. */
    private static final String IRONS_ID = "irons_spellbooks";
    /** Ars Nouveau. */
    private static final String ARS_ID = "ars_nouveau";
    /** Mana and Artifice. */
    private static final String MNA_ID = "mna";

    private static volatile Adapter irons;
    private static volatile Adapter ars;
    private static volatile Adapter mna;
    private static volatile boolean probed;

    private ManaDrainAdapters() {
    }

    /** One bound pool: how to read it, how to read its maximum, how to write it back, and how to sync. */
    private record Adapter(String modId, String version, Method accessor, Method getter, Method setter,
                           Method maximum, java.lang.reflect.Field maxAttributeField, Method registryGet,
                           java.lang.reflect.Constructor<?> syncPacketCtor, Method sendToPlayer,
                           Method syncMethod, boolean viaLazyOptional) {
    }

    /**
     * Binds whichever pools are present and returns a one-line report naming each outcome.
     *
     * <p>The report is what {@code /crime debug} and the startup log show, and it always names every
     * installed mod — supported or not — so "installed but unsupported" can never be mistaken for
     * "absent".
     */
    public static synchronized String probe() {
        List<String> report = new ArrayList<>(3);
        irons = bindIrons(report);
        ars = bindArs(report);
        mna = bindManaAndArtifice(report);
        probed = true;
        return report.isEmpty() ? "no supported spell mod installed" : String.join("; ", report);
    }

    /**
     * Removes {@code fraction} of the player's maximum pool from their current pool.
     *
     * @param playerObject a {@code ServerPlayer}, passed as {@code Object} so the bridge needs no
     *                     shared type with this package
     * @return true when at least one supported pool was reduced
     */
    public static boolean drain(Object playerObject, double fraction) {
        if (playerObject == null || !Double.isFinite(fraction) || fraction <= 0.0D) {
            return false;
        }
        if (!probed) {
            probe();
        }
        boolean drained = false;
        drained |= apply(irons, playerObject, fraction);
        drained |= apply(ars, playerObject, fraction);
        drained |= apply(mna, playerObject, fraction);
        return drained;
    }

    /** Whether {@code probe()} has bound an adapter for {@code modId}. */
    public static synchronized boolean isBound(String modId) {
        if (IRONS_ID.equals(modId)) {
            return irons != null;
        }
        if (ARS_ID.equals(modId)) {
            return ars != null;
        }
        if (MNA_ID.equals(modId)) {
            return mna != null;
        }
        return false;
    }

    /** What the last probe found, for diagnostics. */
    public static synchronized String status() {
        return probed ? describe() : "not probed";
    }

    private static String describe() {
        List<String> parts = new ArrayList<>(3);
        if (irons != null) {
            parts.add(irons.modId() + " " + irons.version() + " bound");
        }
        if (ars != null) {
            parts.add(ars.modId() + " " + ars.version() + " bound");
        }
        if (mna != null) {
            parts.add(mna.modId() + " " + mna.version() + " bound");
        }
        return parts.isEmpty() ? "no pool bound" : String.join("; ", parts);
    }

    // --- the three probes -----------------------------------------------------------------------------

    /**
     * Iron's Spells 'n Spellbooks: {@code MagicData.getPlayerMagicData(player)}, then {@code getMana}
     * and {@code setMana}, with the maximum read from the player's own max-mana attribute holder.
     */
    private static Adapter bindIrons(List<String> report) {
        if (!loaded(IRONS_ID)) {
            return null;
        }
        try {
            Class<?> magicData = Class.forName("io.redspace.ironsspellbooks.api.magic.MagicData");
            Method accessor = resolveIronsAccessor(magicData);
            Method getter = magicData.getMethod("getMana");
            Method setter = magicData.getMethod("setMana", float.class);
            Method maximum = null;
            java.lang.reflect.Field maxAttrField = null;
            Method registryGet = null;
            try {
                maximum = magicData.getMethod("getMaxMana");
            } catch (NoSuchMethodException ignored) {
                // Iron's Spellbooks 3.x stores max mana in AttributeRegistry.MAX_MANA rather than MagicData.
                Class<?> attributes = Class.forName("io.redspace.ironsspellbooks.api.registry.AttributeRegistry");
                maxAttrField = attributes.getField("MAX_MANA");
                registryGet = maxAttrField.getType().getMethod("get");
            }
            java.lang.reflect.Constructor<?> syncPacketCtor = null;
            Method sendToPlayer = null;
            try {
                Class<?> packetClass = Class.forName("io.redspace.ironsspellbooks.network.SyncManaPacket");
                syncPacketCtor = packetClass.getConstructor(magicData);
                try {
                    Class<?> messagesClass = Class.forName("io.redspace.ironsspellbooks.setup.Messages");
                    sendToPlayer = messagesClass.getMethod("sendToPlayer",
                            Object.class, Class.forName("net.minecraft.server.level.ServerPlayer"));
                } catch (Throwable ignored) {
                    // On 1.21.1 NeoForge SyncManaPacket is a CustomPacketPayload sent via PacketDistributor.
                    sendToPlayer = null;
                }
            } catch (Throwable ignored) {
                // Sync packet is best-effort; draining still updates server state if packet API moves.
                syncPacketCtor = null;
                sendToPlayer = null;
            }
            report.add(IRONS_ID + " " + version(IRONS_ID) + ": supported");
            return new Adapter(IRONS_ID, version(IRONS_ID), accessor, getter, setter, maximum,
                    maxAttrField, registryGet, syncPacketCtor, sendToPlayer, null, false);
        } catch (Throwable t) {
            report.add(IRONS_ID + " " + version(IRONS_ID) + ": unsupported build ("
                    + t.getClass().getSimpleName() + "); Silence drains nothing");
            return null;
        }
    }

    private static Method resolveIronsAccessor(Class<?> magicData) throws NoSuchMethodException, ClassNotFoundException {
        try {
            return magicData.getMethod("getPlayerMagicData",
                    Class.forName("net.minecraft.world.entity.LivingEntity"));
        } catch (NoSuchMethodException ignored) {
            return magicData.getMethod("getPlayerMagicData",
                    Class.forName("net.minecraft.world.entity.player.Player"));
        }
    }

    /**
     * Ars Nouveau: {@code CapabilityRegistry.getMana(entity)} returns a {@code LazyOptional}, whose
     * resolved value carries {@code getCurrentMana}, {@code setMana} and {@code getMaxMana}.
     */
    private static Adapter bindArs(List<String> report) {
        if (!loaded(ARS_ID)) {
            return null;
        }
        try {
            Class<?> registry =
                    Class.forName("com.hollingsworth.arsnouveau.setup.registry.CapabilityRegistry");
            Method accessor = registry.getMethod("getMana",
                    Class.forName("net.minecraft.world.entity.LivingEntity"));
            Class<?> manaCap = Class.forName("com.hollingsworth.arsnouveau.api.mana.IManaCap");
            Method getter = manaCap.getMethod("getCurrentMana");
            Method setter = manaCap.getMethod("setMana", double.class);
            Method maximum = manaCap.getMethod("getMaxMana");
            report.add(ARS_ID + " " + version(ARS_ID) + ": supported");
            return new Adapter(ARS_ID, version(ARS_ID), accessor, getter, setter, maximum,
                    null, null, null, null, null, true);
        } catch (Throwable t) {
            report.add(ARS_ID + " " + version(ARS_ID) + ": unsupported build ("
                    + t.getClass().getSimpleName() + "); Silence drains nothing");
            return null;
        }
    }

    /**
     * Mana and Artifice: the player's magic capability, reached through its own provider's static
     * capability token. Its pool exposes {@code getCastingResource}, which carries the amount.
     */
    private static Adapter bindManaAndArtifice(List<String> report) {
        if (!loaded(MNA_ID)) {
            return null;
        }
        try {
            Class<?> magic = Class.forName("com.mna.api.capabilities.IPlayerMagic");
            Method getter = magic.getMethod("getCastingResource");
            Class<?> resource = getter.getReturnType();
            Method amount = resource.getMethod("getAmount");
            Method maximum;
            try {
                maximum = resource.getMethod("getMaxAmount");
            } catch (NoSuchMethodException ignored) {
                maximum = amount;
            }
            Method consume = resolveMnaConsume(resource);
            Method syncMethod = null;
            try {
                syncMethod = resource.getMethod("setNeedsSync");
            } catch (NoSuchMethodException ignored) {
                // Best-effort sync flag if exposed.
            }
            report.add(MNA_ID + " " + version(MNA_ID) + ": supported");
            return new Adapter(MNA_ID, version(MNA_ID), null, amount, consume, maximum,
                    null, null, null, null, syncMethod, false);
        } catch (Throwable t) {
            report.add(MNA_ID + " " + version(MNA_ID) + ": unsupported build ("
                    + t.getClass().getSimpleName() + "); Silence drains nothing");
            return null;
        }
    }

    private static Method resolveMnaConsume(Class<?> resource) throws NoSuchMethodException, ClassNotFoundException {
        try {
            return resource.getMethod("consume",
                    Class.forName("net.minecraft.world.entity.LivingEntity"), float.class);
        } catch (NoSuchMethodException ignored) {
            return resource.getMethod("consume", float.class);
        }
    }

    // --- the drain ------------------------------------------------------------------------------------

    private static boolean apply(Adapter adapter, Object player, double fraction) {
        if (adapter == null) {
            return false;
        }
        try {
            if (MNA_ID.equals(adapter.modId())) {
                return drainManaAndArtifice(adapter, player, fraction);
            }
            Object pool = adapter.accessor().invoke(null, player);
            if (adapter.viaLazyOptional()) {
                pool = resolveLazy(pool);
            }
            if (pool == null) {
                return false;
            }
            double max = readMaxMana(adapter, player, pool);
            double current = ((Number) adapter.getter().invoke(pool)).doubleValue();
            if (!Double.isFinite(max) || !Double.isFinite(current) || max <= 0.0D || current <= 0.0D) {
                return false;
            }
            double drained = Math.max(0.0D, current - max * fraction);
            if (adapter.setter().getParameterTypes()[0] == float.class) {
                adapter.setter().invoke(pool, (float) drained);
            } else {
                adapter.setter().invoke(pool, drained);
            }
            if (adapter.syncPacketCtor() != null) {
                try {
                    Object packet = adapter.syncPacketCtor().newInstance(pool);
                    if (adapter.sendToPlayer() != null) {
                        adapter.sendToPlayer().invoke(null, packet, player);
                    } else if (packet instanceof net.minecraft.network.protocol.common.custom.CustomPacketPayload payload
                            && player instanceof net.minecraft.server.level.ServerPlayer sp) {
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, payload);
                    }
                } catch (Throwable ignored) {
                    // Best-effort sync packet.
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static double readMaxMana(Adapter adapter, Object player, Object pool) throws Exception {
        if (adapter.maximum() != null) {
            return ((Number) adapter.maximum().invoke(pool)).doubleValue();
        }
        if (adapter.maxAttributeField() != null
                && player instanceof net.minecraft.world.entity.LivingEntity living) {
            Object registryObj = adapter.maxAttributeField().get(null);
            if (registryObj instanceof net.minecraft.core.Holder<?> rawHolder) {
                @SuppressWarnings("unchecked")
                net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attrHolder =
                        (net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>) rawHolder;
                return living.getAttributeValue(attrHolder);
            }
            if (adapter.registryGet() != null) {
                Object attrObj = adapter.registryGet().invoke(registryObj);
                if (attrObj instanceof net.minecraft.core.Holder<?> rawHolder) {
                    @SuppressWarnings("unchecked")
                    net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attrHolder =
                            (net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>) rawHolder;
                    return living.getAttributeValue(attrHolder);
                }
                if (attrObj instanceof net.minecraft.world.entity.ai.attributes.Attribute attr) {
                    return living.getAttributeValue(
                            net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.wrapAsHolder(attr));
                }
            }
        }
        return 0.0D;
    }

    /** Mana and Artifice consumes rather than assigning, so its pool is reduced, never overwritten. */
    private static boolean drainManaAndArtifice(Adapter adapter, Object player, double fraction) {
        try {
            Object magic = capability(player, "com.mna.capabilities.playerdata.magic.PlayerMagicProvider",
                    "MAGIC");
            if (magic == null) {
                return false;
            }
            Object resource = magic.getClass().getMethod("getCastingResource").invoke(magic);
            if (resource == null) {
                return false;
            }
            double current = ((Number) adapter.getter().invoke(resource)).doubleValue();
            double max = ((Number) adapter.maximum().invoke(resource)).doubleValue();
            if (!Double.isFinite(current) || !Double.isFinite(max) || current <= 0.0D || max <= 0.0D) {
                return false;
            }
            float toDrain = (float) Math.min(current, max * fraction);
            if (adapter.setter().getParameterCount() == 2) {
                adapter.setter().invoke(resource, player, toDrain);
            } else {
                adapter.setter().invoke(resource, toDrain);
            }
            if (adapter.syncMethod() != null) {
                try {
                    adapter.syncMethod().invoke(resource);
                } catch (Throwable ignored) {
                    // Best-effort client sync flag.
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Resolves an optional or lazy capability wrapper without naming any platform wrapper type.
     */
    private static Object resolveLazy(Object lazy) throws Exception {
        if (lazy == null) {
            return null;
        }
        if (lazy instanceof java.util.Optional<?> directOptional) {
            return directOptional.orElse(null);
        }
        try {
            Object optional = lazy.getClass().getMethod("resolve").invoke(lazy);
            if (optional instanceof java.util.Optional<?> resolved) {
                return resolved.orElse(null);
            }
        } catch (NoSuchMethodException ignored) {
            // NeoForge capability queries often return the capability instance directly.
            return lazy;
        }
        return null;
    }

    /** Reads a capability or attachment off a player through a provider's static token, entirely by name. */
    private static Object capability(Object player, String providerClass, String tokenField)
            throws Exception {
        Object token = Class.forName(providerClass).getField(tokenField).get(null);
        if (token == null) {
            return null;
        }
        try {
            Class<?> entityCap = Class.forName("net.neoforged.neoforge.capabilities.EntityCapability");
            if (entityCap.isInstance(token)) {
                Method getCap = player.getClass().getMethod("getCapability", entityCap);
                return resolveLazy(getCap.invoke(player, token));
            }
        } catch (Throwable ignored) {
            // Fall through to AttachmentType lookup below.
        }
        try {
            Class<?> attachmentType = Class.forName("net.neoforged.neoforge.attachment.AttachmentType");
            if (attachmentType.isInstance(token)) {
                Method getData = player.getClass().getMethod("getData", attachmentType);
                return getData.invoke(player, token);
            }
        } catch (Throwable ignored) {
            // No supported NeoForge lookup matched.
        }
        return null;
    }

    private static boolean loaded(String modId) {
        ModList list = ModList.get();
        return list != null && list.isLoaded(modId);
    }

    /** The installed version of one mod, or {@code unknown} when its metadata cannot be read. */
    private static String version(String modId) {
        try {
            ModList list = ModList.get();
            return list == null ? "unknown" : list.getModContainerById(modId)
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("unknown");
        } catch (Throwable t) {
            return "unknown";
        }
    }
}
