package dev.otectus.mcacrime.detect;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.CombatExemptionProvider;
import dev.otectus.mcacrime.api.model.CombatActKind;
import dev.otectus.mcacrime.api.model.CombatActView;
import dev.otectus.mcacrime.api.model.CombatExemptionDecision;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCA: Crime's side of the scoped combat-exemption contract: registered providers, the scope rule, and
 * one remembered decision per actor and victim so a delayed killing blow or a projectile that lands later
 * is judged by the same decision as the blow that started the fight.
 *
 * <h2>What this does not do</h2>
 *
 * <p>It does not narrow Townstead 0.8.0's own capture amnesty, which is a mixin merged into
 * {@code CrimeGate} that drops the offender before this is ever reached. A second listener cannot undo
 * an offender another mod has already erased. That amnesty is detected and reported as what it is; this
 * class is what Townstead would register instead, once it disables that mixin for a negotiated contract.
 */
public final class CombatExemptions {

    /** How many actor/victim decisions are remembered. A ceiling on memory, not on fights. */
    private static final int MAX_REMEMBERED = 512;

    private static final Map<ResourceLocation, CombatExemptionProvider> PROVIDERS = new ConcurrentHashMap<>();

    private record Pair(UUID actor, UUID victim) {
    }

    private static final Map<Pair, CombatExemptionDecision> REMEMBERED = new LinkedHashMap<>();

    private CombatExemptions() {
    }

    public static void register(ResourceLocation id, CombatExemptionProvider provider) {
        if (id != null && provider != null) {
            PROVIDERS.put(id, provider);
            McaCrime.LOGGER.info("MCA: Crime — combat-exemption provider {} registered; its decisions apply only "
                    + "within the scope each one names.", id);
        }
    }

    public static void unregister(ResourceLocation id) {
        if (id != null) {
            PROVIDERS.remove(id);
        }
    }

    public static List<ResourceLocation> providers() {
        return List.copyOf(PROVIDERS.keySet());
    }

    /**
     * The scope rule, pure. A decision covers an act only when every one of these holds: same dimension,
     * inside the window, a kind the decision names, both sides listed as participants, and a victim that is
     * not a player. Nothing else widens it.
     */
    public static boolean covers(CombatActView act, @Nullable CombatExemptionDecision decision) {
        if (act == null || decision == null) {
            return false;
        }
        return !act.victimIsPlayer()
                && act.dimension().equals(decision.dimension())
                && act.gameTime() <= decision.expiresAt()
                && decision.kinds().contains(act.kind())
                && decision.participants().contains(act.actorId())
                && decision.participants().contains(act.victimId());
    }

    /**
     * Whether a registered provider exempts this act. The remembered decision for this actor and victim is
     * asked first, so the whole of one fight is judged by one decision; a fresh one is asked only when none
     * is remembered or the remembered one has lapsed.
     */
    public static boolean exempts(ServerLevel level, ServerPlayer actor, LivingEntity victim, CombatActKind kind) {
        if (PROVIDERS.isEmpty() || level == null || actor == null || victim == null) {
            return false;
        }
        CombatActView act = new CombatActView(actor.getUUID(), victim.getUUID(), level.dimension().location(),
                victim.blockPosition().getX(), victim.blockPosition().getY(), victim.blockPosition().getZ(),
                level.getGameTime(), kind, victim instanceof ServerPlayer);
        Pair pair = new Pair(act.actorId(), act.victimId());
        CombatExemptionDecision remembered;
        synchronized (REMEMBERED) {
            remembered = REMEMBERED.get(pair);
        }
        if (remembered != null && act.gameTime() <= remembered.expiresAt() && covers(act, remembered)) {
            return true;
        }
        for (Map.Entry<ResourceLocation, CombatExemptionProvider> entry : PROVIDERS.entrySet()) {
            Optional<CombatExemptionDecision> decision;
            try {
                decision = entry.getValue().decide(act);
            } catch (Throwable t) {
                continue;
            }
            if (decision != null && decision.isPresent() && covers(act, decision.get())) {
                remember(pair, decision.get());
                return true;
            }
        }
        return false;
    }

    private static void remember(Pair pair, CombatExemptionDecision decision) {
        synchronized (REMEMBERED) {
            if (REMEMBERED.size() >= MAX_REMEMBERED) {
                REMEMBERED.remove(REMEMBERED.keySet().iterator().next());
            }
            REMEMBERED.put(pair, decision);
        }
    }

    /** Server stop: remembered decisions belong to one world session. Providers stay registered. */
    public static void clearDecisions() {
        synchronized (REMEMBERED) {
            REMEMBERED.clear();
        }
    }
}
