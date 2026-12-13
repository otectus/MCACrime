package dev.otectus.mcacrime.mixin;

import dev.otectus.mcacrime.locks.BlockLockItemHandlers;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.LazyOptional;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/** Wraps Forge {@code IItemHandler} capabilities exposed by furnaces/smokers/blast furnaces in lock enforcement. */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class FurnaceCapabilityLockMixin {

    @Inject(method = "getCapability", at = @At("RETURN"), cancellable = true, remap = false)
    private <T> void mcacrime$wrapItemHandler(Capability<T> cap, @Nullable Direction side,
                                                CallbackInfoReturnable<LazyOptional<T>> cir) {
        BlockLockItemHandlers.wrapCapability((AbstractFurnaceBlockEntity) (Object) this, cap, side, cir);
    }
}
