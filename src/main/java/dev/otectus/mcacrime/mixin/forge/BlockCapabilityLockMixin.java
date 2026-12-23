package dev.otectus.mcacrime.mixin.forge;

import dev.otectus.mcacrime.locks.BlockLockItemHandlers;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityProvider;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Extends Forge {@code IItemHandler} lock wrapping to non-{@code BaseContainerBlockEntity} modded
 * {@link BlockEntity}s whose item-handler capability flows through {@link CapabilityProvider#getCapability}
 * (such as {@code AttachCapabilitiesEvent} or delegating subclasses) (CR-013).
 *
 * <p>Short-circuits immediately on non-{@code ITEM_HANDLER} queries and non-{@code BlockEntity}
 * providers ({@code ItemStack}, {@code Entity}, {@code Level}, {@code LevelChunk}) before touching
 * any lock store or wrapper cache.
 */
@Mixin(value = CapabilityProvider.class, remap = false)
public abstract class BlockCapabilityLockMixin {

    @Inject(method = "getCapability", at = @At("RETURN"), cancellable = true, remap = false)
    private <T> void mcacrime$wrapModdedBlockItemHandler(Capability<T> cap, @Nullable Direction side,
                                                         CallbackInfoReturnable<LazyOptional<T>> cir) {
        if (cap != ForgeCapabilities.ITEM_HANDLER
                || !((Object) this instanceof BlockEntity be)) {
            return;
        }
        BlockLockItemHandlers.wrapCapability(be, cap, side, cir);
    }
}
