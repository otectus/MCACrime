package dev.otectus.mcacrime.crime.type;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** Server-confirmed facts only. Null denotes an unavailable fact, including for negative tests. */
record CrimeRuleContext(LivingEntity actor, LivingEntity victim, ServerLevel level, BlockPos pos,
                        BlockState block, ItemStack item, Boolean owner, Boolean permitted,
                        CrimeCommunityKey jurisdiction, java.util.UUID actorId) {
    CrimeRuleContext(LivingEntity actor, LivingEntity victim, ServerLevel level, BlockPos pos,
                     BlockState block, ItemStack item, Boolean owner, Boolean permitted, CrimeCommunityKey jurisdiction) {
        this(actor, victim, level, pos, block, item, owner, permitted, jurisdiction,
                actor == null ? null : actor.getUUID());
    }
}
