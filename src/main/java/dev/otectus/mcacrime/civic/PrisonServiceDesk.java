package dev.otectus.mcacrime.civic;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** One voluntary, receipted delivery. No inventory is taken for asking about or accepting work. */
public final class PrisonServiceDesk {
    private PrisonServiceDesk() {}

    private static final CivicTask TASK = CivicTask.PRISON_REPAIR;

    public static boolean interact(ServerPlayer player, BlockPos desk) {
        var stack = player.getMainHandItem();
        if (!stack.is(Items.PAPER) && !stack.is(Items.IRON_BARS) && !stack.is(Items.BOOK)) return false;
        var level = player.serverLevel();
        var server = level.getServer();
        var id = player.getUUID();
        var data = CrimeWorldData.get(server);
        var contract = data.openServiceContractFor(id);
        if (contract != null && contract.task() != TASK) return false;
        if (!ServerMutationGate.allows(data) || player.isSpectator()) return true;
        if (stack.is(Items.BOOK)) {
            if (contract == null) return false;
            if (CivicWorkService.cancel(server, contract.contractId())) tell(player, "cancel");
            return true;
        }
        if (!CivicWorkService.enabled(CivicTask.PRISON_REPAIR)) return false;
        var now = server.overworld().getGameTime();
        if (contract != null && contract.expired(now)) {
            CivicWorkService.fail(server, contract, now);
            return true;
        }
        int village = dev.otectus.mcacrime.facility.PrisonAuthority.localVillageId(player);
        var dim = level.dimension().location();
        var store = data.store(PermanentJailStore.class);
        if (store == null || !level.isLoaded(desk)
                || !level.getBlockState(desk).is(dev.otectus.mcacrime.block.CrimeBlocks.WARDENS_DESK.get())
                || !player.blockPosition().closerThan(desk, 8)) return true;
        var nearby = store.jailsIn(dim).stream().filter(j -> j.villageId() >= 0 && j.active()
                && !j.intakeDeferred()
                && (j.contains(dim, desk) || j.entrance().closerThan(desk, 16)
                    || j.slots().stream().anyMatch(s -> s.door() != null && s.door().closerThan(desk, 16)))
                && (village < 0 || village == j.villageId())).toList();
        if (nearby.size() != 1) {
            tell(player, "site");
            return true;
        }
        var jail = nearby.get(0);
        var community = new CrimeCommunityKey(dim, jail.villageId());
        if (contract == null) {
            if (!stack.is(Items.PAPER)) {
                tell(player, "start");
                return true;
            }
            for (var record : data.actionableFor(id).stream().limit(64).toList()) {
                if (record.communityKey().filter(community::equals).isEmpty()) continue;
                var eligible = CivicWorkService.eligibility(server, id, TASK, record.id());
                if (!eligible.eligible()) continue;
                var offer = CivicWorkService.offer(server, id, true, TASK, record.id(), null);
                if (offer.contract() == null) break;
                tell(player, "offer", record.id().toString().substring(0, 8), offer.fineAvoided(), TASK.defaultUnits());
                return true;
            }
            tell(player, "none");
            return true;
        }
        if (!contract.community().equals(community)) {
            tell(player, "site");
            return true;
        }
        if (!contract.active()) {
            if (stack.is(Items.PAPER) && CivicWorkService.accept(server, id, contract.contractId()).isPresent())
                tell(player, "deliver", contract.remainingUnits(), Math.max(0, contract.deadline() - now));
            else tell(player, "accept");
            return true;
        }
        int count = contract.remainingUnits();
        if (count <= 0 || stack.getCount() < count || !ItemStack.isSameItemSameComponents(stack, new ItemStack(Items.IRON_BARS))) {
            tell(player, "deliver", count, Math.max(0, contract.deadline() - now));
            return true;
        }
        var quote = CivicWorkService.quoteFor(data, id, CrimeState.getHeat(player), CrimeState.getBand(player),
                contract.caseId(), now);
        if (quote.reject().isPresent() || data.recordById(contract.caseId()).filter(r ->
                r.actionable() && r.witnessed() && r.offender().equals(id)
                        && r.communityKey().filter(community::equals).isPresent()).isEmpty()) {
            tell(player, "none");
            return true;
        }
        var result = CivicWorkService.credit(server, id, TASK, "desk-delivery", count);
        if (result.isPresent() && result.get().state() == ServiceContract.State.COMPLETED && data.recordById(contract.caseId())
                .filter(r -> !r.actionable()).isPresent()) {
            stack.shrink(count);
            dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_service");
            tell(player, "receipt", count, contract.contractId().toString());
        } else tell(player, "none");
        return true;
    }

    private static void tell(ServerPlayer player, String key, Object... values) {
        player.sendSystemMessage(Component.translatable("mcacrime.civic.desk." + key, values));
    }
}
