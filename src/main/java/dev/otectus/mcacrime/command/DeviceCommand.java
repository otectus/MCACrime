package dev.otectus.mcacrime.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcacrime.detention.DeviceLoading;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

/**
 * {@code /crime device load <pos> <subject>}: the choice a player makes from the list the boards offer when
 * they are leading more than one prisoner (0.8.0 review C2).
 *
 * <p>Not a privilege. It runs exactly the same server-side load operation the boards do, pinned to the
 * subject chosen: the subject must still be led by this player, the device must be within reach and open,
 * and every check is made again. A forged or stale command can do no more than clicking the boards could.
 */
public final class DeviceCommand {

    /** How far a player may stand from a device they load by command: the same as using it. */
    static final double REACH = 6.0D;

    private DeviceCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("device")
                .then(Commands.literal("load")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(Commands.argument("subject", UuidArgument.uuid())
                                        .executes(DeviceCommand::load))));
    }

    private static int load(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(player)
                || !dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(player,
                        dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_BLOCK)) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.arrest.restrained_denied"));
            return 0;
        }
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        UUID subject = UuidArgument.getUuid(ctx, "subject");
        ServerLevel level = player.serverLevel();
        if (player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D) > REACH * REACH) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.device.load.out_of_reach"));
            return 0;
        }
        BlockState state = level.getBlockState(pos);
        DeviceLoading.Device device = DeviceTargets.at(level, pos, state);
        if (device == null) {
            ctx.getSource().sendFailure(Component.translatable("mcacrime.device.load.no_device"));
            return 0;
        }
        DeviceLoading.Refusal refusal = DeviceLoading.request(level, device, player, subject);
        return refusal == DeviceLoading.Refusal.NONE || refusal == DeviceLoading.Refusal.WALKING ? 1 : 0;
    }
}
