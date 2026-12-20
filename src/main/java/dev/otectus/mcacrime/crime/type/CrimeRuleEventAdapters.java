package dev.otectus.mcacrime.crime.type;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** A cancellable block event is only a candidate until the final world state is known. */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeRuleEventAdapters {
    private record Pending(ServerPlayer actor, ServerLevel level, BlockPos pos, BlockState state, ItemStack tool,
                           UUID operation, String trigger, boolean breaking, BooleanSupplier cancelled) {}
    private static final Queue<Pending> PENDING = new ArrayDeque<>();
    private CrimeRuleEventAdapters() {}

    @SubscribeEvent
    public static void blockBreak(BlockEvent.BreakEvent event) {
        if (!CrimeTypeRegistry.listens("mcacrime:block_break") || event.isCanceled()
                || !(event.getPlayer() instanceof ServerPlayer player)
                || !(event.getLevel() instanceof ServerLevel level)) return;
        queue(player, level, event.getPos(), event.getState(), true, event::isCanceled);
    }

    @SubscribeEvent
    public static void blockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!CrimeTypeRegistry.listens("mcacrime:block_place") || event.isCanceled()
                || !(event.getEntity() instanceof ServerPlayer player)
                || !(event.getLevel() instanceof ServerLevel level)) return;
        // Skip synthetic no-op permission probes (e.g. build-permission checks firing EntityPlaceEvent on an existing block).
        if (event.getBlockSnapshot() != null && event.getBlockSnapshot().getReplacedBlock() != null
                && event.getBlockSnapshot().getReplacedBlock().equals(event.getPlacedBlock())) return;
        queue(player, level, event.getPos(), event.getPlacedBlock(), false, event::isCanceled);
    }

    private static void queue(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state,
                              boolean breaking, BooleanSupplier cancelled) {
        if (state.isAir() || PENDING.size() >= 16384 || !level.getServer().isSameThread()) return;
        String trigger = breaking ? "mcacrime:block_break" : "mcacrime:block_place";
        String key = level.dimension().location() + "/" + pos.asLong() + "/" + level.getGameTime();
        PENDING.add(new Pending(player, level, pos.immutable(), state, breaking ? player.getMainHandItem().copy() : null,
                UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)), trigger, breaking, cancelled));
    }

    @SubscribeEvent
    public static void itemFinished(LivingEntityUseItemEvent.Finish event) {
        if (!CrimeTypeRegistry.listens("mcacrime:item_use") || !(event.getEntity() instanceof ServerPlayer player)) return;
        String key = player.serverLevel().getGameTime() + "/" + event.getItem().getItem();
        CrimeTypeRegistry.action(player, "mcacrime:item_use", UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)),
                player.blockPosition(), null, event.getItem(), null);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        for (int remaining = PENDING.size(); remaining > 0; remaining--) {
            var pending = PENDING.remove();
            if (pending.cancelled.getAsBoolean() || pending.actor.isRemoved() || pending.actor.level() != pending.level
                    || !pending.level.hasChunkAt(pending.pos)) continue;
            BlockState current = pending.level.getBlockState(pending.pos);
            if (pending.breaking == current.is(pending.state.getBlock())) continue;
            CrimeTypeRegistry.action(pending.actor, pending.trigger, pending.operation, pending.pos, pending.state,
                    pending.tool, null);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) { PENDING.clear(); }
}
