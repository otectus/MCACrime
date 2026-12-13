package dev.otectus.mcacrime.mixin;

import dev.otectus.mcacrime.enforcement.RestraintHandlers;
import dev.otectus.mcacrime.restraint.RestraintAction;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Blocks merchant trade selection packets while a captive player is restrained against inventory mutations (0.9.7).
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class RestraintTradeSelectMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleSelectTrade", at = @At("HEAD"), cancellable = true)
    private void mcacrime$restraintBlocksTradeSelect(ServerboundSelectTradePacket packet, CallbackInfo ci) {
        if (this.player != null && !RestraintHandlers.permits(this.player, RestraintAction.MUTATE_INVENTORY)) {
            ci.cancel();
        }
    }
}
