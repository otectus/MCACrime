package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Applies subtle weathered / overgrown blocks to abandoned-village jails while keeping reinforced cells, doors,
 * locks and movement paths strictly intact (0.9.7).
 */
public final class AbandonedPaletteOverlay {

    private AbandonedPaletteOverlay() {
    }

    public static BlockState apply(BlockPos pos, JailTemplate.Role role, BlockState state) {
        long hash = Math.abs((pos.getX() * 341873128712L) ^ (pos.getZ() * 132897987541L) ^ (pos.getY() * 918273L));
        int mod = (int) (hash % 5L);
        if (mod != 0) {
            return state;
        }
        return switch (role) {
            case FOUNDATION, SUPPORT_PILLAR -> {
                if (state.is(Blocks.COBBLESTONE)) yield Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                if (state.is(Blocks.STONE_BRICKS)) yield Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
                yield state;
            }
            case WALL_ACCENT -> {
                if (state.is(Blocks.COBBLESTONE)) yield Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                if (state.is(Blocks.STONE_BRICKS)) yield Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
                if (state.is(Blocks.DEEPSLATE_BRICKS)) yield Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState();
                yield state;
            }
            case LANTERN -> Blocks.AIR.defaultBlockState(); // unlit exterior porch lantern in abandoned town
            default -> state;
        };
    }
}
