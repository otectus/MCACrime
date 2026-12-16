package dev.otectus.mcacrime.block;

import net.minecraft.core.Direction;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Pure horizontal wall-mounting orientation helpers for {@link BunkBlock}, kept decoupled from
 * {@link net.minecraft.world.level.block.Block} static registration for headless tests.
 */
public final class BunkPlacement {

    private BunkPlacement() {
    }

    /**
     * Which horizontal side of the bunk its wall-mounting chains attach to (matching
     * {@code bunk_left.json} / {@code bunk_right.json}): clockwise of {@link BunkBlock#FACING}.
     */
    public static Direction wallSide(@Nullable Direction facing) {
        Direction horizontal = facing == null || facing.getAxis().isVertical() ? Direction.NORTH : facing;
        return horizontal.getClockWise();
    }

    /**
     * Pure wall-aware bunk placement resolver. When placed against a horizontal wall face, orients
     * the bunk so its chains anchor onto that wall; when placed on a floor, prefers an orientation
     * whose {@link #wallSide} rests against a sturdy wall.
     */
    @Nullable
    public static Direction resolvePlacementFacing(@Nullable Direction clickedFace,
                                                   Direction playerHorizontal,
                                                   Predicate<Direction> canFit,
                                                   Predicate<Direction> hasWallSupport) {
        if (playerHorizontal == null || playerHorizontal.getAxis().isVertical()) {
            playerHorizontal = Direction.NORTH;
        }
        if (clickedFace != null && clickedFace.getAxis().isHorizontal()) {
            Direction mounted = clickedFace.getOpposite().getCounterClockWise();
            if (canFit.test(mounted)) {
                return mounted;
            }
        }
        Direction[] candidates = new Direction[] {
                playerHorizontal,
                playerHorizontal.getCounterClockWise(),
                playerHorizontal.getOpposite(),
                playerHorizontal.getClockWise()
        };
        for (Direction candidate : candidates) {
            if (canFit.test(candidate) && hasWallSupport.test(candidate)) {
                return candidate;
            }
        }
        return canFit.test(playerHorizontal) ? playerHorizontal : null;
    }
}
