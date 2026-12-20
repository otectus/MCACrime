package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * MCA: Kingdoms, read by name through its public API: which realm a village belongs to, who may review petitions there
 * and which realms are at war. Every question is answered by Kingdoms' own records. Without it, or on a build whose API
 * differs, nobody is a ruler and nobody is at war.
 */
public final class KingdomsRealm {
    private static final String MOD = "mcakingdoms";
    private static final String API = "dev.otectus.mcakingdoms.api.";

    private KingdomsRealm() {}

    /** @param kingdom the realm's id, which is never shown; {@code name} is */
    public record Realm(ResourceLocation kingdom, UUID settlement, String name) {}

    private record Binding(Method service, Method settlement, Method settlementId, Method kingdom, Method politics,
                           Method authorized, Object review, Method government, Method regency, @Nullable War war) {}

    private record War(Method provider, Method polity, Method polityId, Method polityName, Method active,
                       Method attacker, Method defender) {}

    private static volatile Binding binding;
    private static volatile String failure = "";
    private static volatile boolean tried;

    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded(MOD);
    }

    private static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.kingdomsJustice.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    /** "absent", "off", "ready" or the first member this build lacks. */
    public static String status() {
        if (!installed()) return "absent";
        if (!enabled()) return "off";
        return bind() == null ? failure : bind().war() == null ? "ready, no warfare API" : "ready";
    }

    @Nullable
    private static Binding bind() {
        if (!tried) synchronized (KingdomsRealm.class) {
            if (!tried) {
                try {
                    binding = resolve(KingdomsRealm.class.getClassLoader());
                } catch (ReflectiveOperationException | LinkageError | RuntimeException missing) {
                    failure = String.valueOf(missing.getMessage());
                    McaCrime.LOGGER.warn("MCA: Kingdoms justice link unavailable: {}", failure);
                }
                tried = true;
            }
        }
        return binding;
    }

    /** Resolves every member this class calls, or throws naming the one that is missing. Replayed by the probe test. */
    static Binding resolve(ClassLoader loader) throws ReflectiveOperationException {
        var service = Class.forName(API + "KingdomsService", false, loader);
        var settlement = Class.forName(API + "SettlementView", false, loader);
        var politics = Class.forName(API + "politics.PoliticalService", false, loader);
        var permission = Class.forName(API + "politics.Politics$Permission", false, loader);
        Object review = null;
        for (var value : permission.getEnumConstants()) if (((Enum<?>) value).name().equals("REVIEW")) review = value;
        if (review == null) throw new NoSuchFieldException("Politics.Permission.REVIEW");
        War war = null;
        try {
            var api = Class.forName(API + "warfare.v1.NativeWarfareApi", false, loader);
            var provider = Class.forName(API + "warfare.v1.NativeWarfareApi$Provider", false, loader);
            var polity = Class.forName(API + "warfare.v1.NativeWarfareApi$PolitySummary", false, loader);
            var summary = Class.forName(API + "warfare.v1.NativeWarfareApi$WarSummary", false, loader);
            war = new War(api.getMethod("get", MinecraftServer.class), provider.getMethod("polityForSettlement", UUID.class),
                    polity.getMethod("id"), polity.getMethod("displayName"), provider.getMethod("activeWars"),
                    summary.getMethod("attackerPolityId"), summary.getMethod("defenderPolityId"));
        } catch (ClassNotFoundException | NoSuchMethodException older) {
            McaCrime.LOGGER.info("MCA: Kingdoms has no native warfare API; wartime detention is unavailable");
        }
        return new Binding(Class.forName(API + "McaKingdomsApi", false, loader).getMethod("get", MinecraftServer.class),
                service.getMethod("getSettlementForMcaVillage", ResourceLocation.class, int.class),
                settlement.getMethod("id"), settlement.getMethod("kingdomId"),
                Class.forName(API + "politics.KingdomsPoliticsApi", false, loader).getMethod("get", MinecraftServer.class),
                politics.getMethod("authorized", ServerPlayer.class, String.class, permission), review,
                politics.getMethod("government", String.class), politics.getMethod("isRegencyActive", String.class), war);
    }

    /** The realm a village belongs to, when it has a functioning government. */
    public static Optional<Realm> realm(@Nullable ServerLevel level, int village) {
        if (level == null || village < 0 || !installed() || !enabled()) return Optional.empty();
        var api = bind();
        if (api == null) return Optional.empty();
        try {
            var server = level.getServer();
            var settlement = (Optional<?>) api.settlement().invoke(api.service().invoke(null, server),
                    level.dimension().location(), village);
            if (settlement.isEmpty()) return Optional.empty();
            var id = (UUID) api.settlementId().invoke(settlement.get());
            var kingdom = (ResourceLocation) api.kingdom().invoke(settlement.get());
            if (id == null || kingdom == null) return Optional.empty();
            if (((Optional<?>) api.government().invoke(api.politics().invoke(null, server), kingdom.toString())).isEmpty())
                return Optional.empty();
            var polity = polity(api, server, id);
            return Optional.of(new Realm(kingdom, id, polity == null ? kingdom.getPath().replace('_', ' ')
                    : String.valueOf(api.war().polityName().invoke(polity))));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    /** Whether Kingdoms lets this player review petitions in the realm this village belongs to. */
    public static boolean rules(ServerPlayer player, int village) {
        var realm = realm(player.serverLevel(), village).orElse(null);
        var api = realm == null ? null : bind();
        if (api == null) return false;
        try {
            var service = api.politics().invoke(null, player.serverLevel().getServer());
            String kingdom = realm.kingdom().toString();
            if (!Boolean.TRUE.equals(api.authorized().invoke(service, player, kingdom, api.review()))
                    || !Boolean.FALSE.equals(api.regency().invoke(service, kingdom))) return false;
            var government = ((Optional<?>) api.government().invoke(service, kingdom)).orElse(null);
            if (government == null || !"ACTIVE".equals(String.valueOf(read(government, "state")))
                    || !kingdom.equals(read(government, "kingdom"))) return false;
            var offices = (java.util.Map<?, ?>) read(government, "offices");
            Object leader = offices.get("mcakingdoms:leader");
            if (leader == null || read(leader, "settlement") != null
                    || !"mcakingdoms:leader".equals(read(leader, "definitionId"))) return false;
            Object holder = read(leader, "holder");
            return holder != null && "PLAYER".equals(String.valueOf(read(holder, "kind")))
                    && player.getUUID().equals(read(holder, "id"));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    private static Object read(Object record, String component) throws ReflectiveOperationException {
        return record.getClass().getMethod(component).invoke(record);
    }

    @Nullable
    private static Object polity(Binding api, MinecraftServer server, UUID settlement) throws ReflectiveOperationException {
        if (api.war() == null) return null;
        var provider = (Optional<?>) api.war().provider().invoke(null, server);
        return provider.isEmpty() ? null : ((Optional<?>) api.war().polity().invoke(provider.get(), settlement)).orElse(null);
    }

    /** Whether the realms of two villages are fighting each other now. False for anything that cannot be established. */
    public static boolean atWar(MinecraftServer server, Realm first, Realm second) {
        var api = first == null || second == null || !installed() || !enabled() ? null : bind();
        if (api == null || api.war() == null) return false;
        try {
            var a = polity(api, server, first.settlement());
            var b = polity(api, server, second.settlement());
            if (a == null || b == null) return false;
            var one = api.war().polityId().invoke(a);
            var two = api.war().polityId().invoke(b);
            var provider = ((Optional<?>) api.war().provider().invoke(null, server)).orElseThrow();
            for (var war : (Collection<?>) api.war().active().invoke(provider)) {
                var attacker = api.war().attacker().invoke(war);
                var defender = api.war().defender().invoke(war);
                if (one.equals(attacker) && two.equals(defender) || one.equals(defender) && two.equals(attacker)) return true;
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }
}
