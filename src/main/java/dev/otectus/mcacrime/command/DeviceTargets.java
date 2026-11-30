package dev.otectus.mcacrime.command;

import dev.otectus.mcacrime.block.PilloryBlock;
import dev.otectus.mcacrime.detention.DeviceLoading;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/** Which loadable device stands at a position, as the load operation sees it. */
final class DeviceTargets {

    private DeviceTargets() {
    }

    @Nullable
    static DeviceLoading.Device at(Level level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof PilloryBlock pillory) {
            return pillory.loadTarget(level, PilloryBlock.devicePos(state, pos));
        }
        if (state.getBlock() instanceof dev.otectus.mcacrime.block.GallowsBlock gallows) {
            return gallows.loadTarget(level, dev.otectus.mcacrime.block.GallowsBlock.devicePos(state, pos));
        }
        return null;
    }
}
