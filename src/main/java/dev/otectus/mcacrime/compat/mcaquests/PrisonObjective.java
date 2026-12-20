package dev.otectus.mcacrime.compat.mcaquests;

import com.mojang.serialization.MapCodec;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.civic.CivicTask;
import dev.otectus.mcacrime.civic.CivicWorkService;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.guard.GuardTask;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcaquests.api.ExternalSignalObjective;
import dev.otectus.mcaquests.api.McaQuestsApi;
import dev.otectus.mcaquests.quest.condition.QuestContext;
import dev.otectus.mcaquests.quest.objective.ObjectiveProgress;
import dev.otectus.mcaquests.quest.objective.QuestObjective;
import dev.otectus.mcaquests.quest.objective.QuestObjectiveType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.UUID;

/** Standing assignments. Only Crime's server commit paths issue these signals. */
enum PrisonObjective implements QuestObjective, ExternalSignalObjective {
    BUILD("prison_build"), REPAIR("prison_repair"), ESCORT("prison_escort"),
    RECOVER("prison_recover"), SERVICE("prison_service");

    final ResourceLocation id;
    private QuestObjectiveType<PrisonObjective> type;

    PrisonObjective(String path) {
        id = McaCrime.id(path);
    }

    static void register() {
        for (var work : values()) {
            work.type = McaQuestsApi.registerObjective(work.id, MapCodec.unit(() -> work));
        }
    }

    @Override public QuestObjectiveType<?> type() { return type; }
    @Override public Component describe() { return Component.translatable("quest.mcacrime." + id.getPath()); }
    @Override public int required() { return 1; }
    @Override public int current(ServerPlayer player, ObjectiveProgress progress) { return Math.min(1, progress.count()); }
    @Override public boolean isSatisfied(ServerPlayer player, ObjectiveProgress progress) { return progress.count() >= 1; }
    @Override public boolean isEventDriven() { return true; }
    @Override public boolean matchesSignal(ResourceLocation signal, UUID villager) { return id.equals(signal); }

    @Override
    public Optional<Component> unofferableReason(QuestContext context) {
        return eligible(context.player()) ? Optional.empty()
                : Optional.of(Component.translatable("quest.mcacrime.prison.unavailable"));
    }

    boolean eligible(ServerPlayer player) {
        var level = player.serverLevel();
        var server = level.getServer();
        if (player.isSpectator() || !ServerMutationGate.allows(server)) return false;
        if (this == ESCORT || this == RECOVER) {
            var task = GuardService.currentTask(player).orElse(null);
            if (task == null || task.kind() != GuardTask.Kind.ARREST || task.subject() == null
                    || !level.dimension().location().equals(task.dimension()) || GuardService.onDuty(player) == null)
                return false;
            var suspect = server.getPlayerList().getPlayer(task.subject());
            return (suspect != null && JailService.sentencePaused(suspect)) == (this == RECOVER);
        }
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        if (store == null) return false;
        var dimension = level.dimension().location();
        if (this == SERVICE) {
            var contract = data.openServiceContractFor(player.getUUID());
            return CivicWorkService.enabled(CivicTask.PRISON_REPAIR) && contract != null && contract.task() == CivicTask.PRISON_REPAIR
                    && contract.active() && !contract.expired(server.overworld().getGameTime())
                    && store.jailsIn(dimension).stream().anyMatch(j -> j.villageId() >= 0 && j.active() && !j.intakeDeferred()
                    && new dev.otectus.mcacrime.api.model.CrimeCommunityKey(dimension, j.villageId()).equals(contract.community()));
        }
        int village = McaHandles.villageAt(level, player.blockPosition()).orElse(-1);
        boolean admin = player.hasPermissions(3);
        if (!dev.otectus.mcacrime.facility.PrisonAuthority.may(player, dimension, village,
                dev.otectus.mcacrime.facility.PrisonAuthority.Power.MANAGE)) return false;
        return this == BUILD || store.jailsIn(dimension).stream().anyMatch(j -> j.active()
                && (admin || j.villageId() == village) && j.origin() != PermanentJail.Origin.COMMISSIONED
                && j.slots().stream().anyMatch(s -> !s.valid()));
    }
}
