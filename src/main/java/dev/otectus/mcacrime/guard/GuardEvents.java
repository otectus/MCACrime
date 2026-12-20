package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.event.CrimeCommittedEvent;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.Set;

/**
 * The guard service's lifecycle (0.8.0 review G1/G3): duty ends at logout, owed rewards are paid at login, an
 * officer's own crime suspends or revokes the commission, and the patrol tick.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class GuardEvents {

    /** Crimes that end a commission outright; any other committed crime suspends it. */
    static final Set<String> REVOKING = Set.of("kill_villager", "kill_guard", "kill_bounty_guard",
            "murder_player", "mugging_murder", "kidnap");

    private GuardEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server != null) {
                GuardService.tick(server);
                dev.otectus.mcacrime.compat.McaQuestsBridge.get().reconcilePrisons(server);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !dutyEndsOnLogout()) {
            return;
        }
        GuardStore store = GuardService.store(player.getServer());
        GuardCommission commission = store == null ? null : store.commission(player.getUUID());
        if (commission != null && commission.onDuty() && ServerMutationGate.allows(player.getServer())) {
            GuardService.abandonTask(player.getServer(), player.getUUID(), true);
            store.put(commission.duty(false));
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (ServerMutationGate.allows(player.getServer())) {
            GuardStore store = GuardService.store(player.getServer());
            if (store != null && !store.rewardsFor(player.getUUID()).isEmpty()) {
                GuardService.collect(player);
            }
        }
        GuardService.syncTo(player);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GuardService.syncTo(player);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GuardService.syncTo(player);
        }
    }

    public static void confirmedDeath(net.minecraft.world.entity.LivingEntity victim) {
        if (victim instanceof net.minecraft.world.entity.npc.Villager resident)
            dev.otectus.mcacrime.facility.PrisonStaffing.died(resident);
        if (victim instanceof ServerPlayer player) GuardService.onOfficerDeath(player);
    }

    /**
     * Misconduct (0.8.0 review G3): an officer's crime is an ordinary crime, charged like anybody's, and it costs the
     * commission. There is no immunity, and nothing here retaliates beyond the commission itself.
     */
    @SubscribeEvent
    public static void onCrime(CrimeCommittedEvent event) {
        ServerPlayer offender = event.getPlayer();
        MinecraftServer server = offender == null ? null : offender.getServer();
        GuardStore store = GuardService.store(server);
        GuardCommission commission = store == null ? null : store.commission(offender.getUUID());
        if (commission == null || !commission.active() || !ServerMutationGate.allows(server)) {
            return;
        }
        // 1.0.1 §4: duty consequences apply when the officer is identified; a successfully concealed
        // masked rescuer remains unidentified unless witnessed unmasked or otherwise attributed.
        boolean concealed = event.getRecordView()
                .flatMap(v -> v.context(dev.otectus.mcacrime.ledger.CrimeContext.MASKED))
                .map("true"::equals).orElse(false)
                && McaCrimeConfig.COMMON.maskHidesIdentityFromWitnesses.get();
        if (concealed) {
            return;
        }
        ResourceLocation type = event.getCrimeType();
        boolean revoke = type != null && McaCrime.MOD_ID.equals(type.getNamespace()) && REVOKING.contains(type.getPath());
        GuardService.end(server, commission, revoke ? GuardCommission.Status.REVOKED : GuardCommission.Status.SUSPENDED,
                revoke ? "mcacrime.guard.reason.revoked_crime" : "mcacrime.guard.reason.suspended_crime");
    }

    static boolean dutyEndsOnLogout() {
        try {
            return McaCrimeConfig.COMMON.guardDutyEndsOnLogout.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    /** For diagnostics: how many commissions are active. */
    public static long activeCommissions(MinecraftServer server) {
        return CrimeWorldData.get(server).store(dev.otectus.mcacrime.guard.GuardStore.class).commissions().stream().filter(GuardCommission::active).count();
    }
}
