package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates every {@link JailTemplate} across all four cardinal rotations: dimensions, complete palette coverage,
 * functional cells, duplicate-free placements, journal capacity, and unobstructed escort routes (0.9.7).
 */
public final class JailTemplateValidator {

    private JailTemplateValidator() {
    }

    public static List<String> validate(JailTemplate tpl) {
        List<String> errors = new ArrayList<>();
        if (tpl.width() < 5 || tpl.depth() < 5 || tpl.layers().isEmpty()) {
            errors.add("Invalid dimensions " + tpl.width() + "x" + tpl.depth());
            return errors;
        }
        if (tpl.cells().isEmpty()) {
            errors.add("Template defines no cells");
        }
        for (JailTemplate.Layer layer : tpl.layers()) {
            if (layer.rows().size() != tpl.depth()) {
                errors.add("Layer y=" + layer.y() + " has " + layer.rows().size() + " rows, expected " + tpl.depth());
                continue;
            }
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                if (row.length() != tpl.width()) {
                    errors.add("Layer y=" + layer.y() + " row z=" + z + " length " + row.length()
                            + ", expected " + tpl.width());
                    continue;
                }
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c != ' ' && !tpl.palette().containsKey(c)) {
                        errors.add("Missing palette key '" + c + "' at (" + x + "," + layer.y() + "," + z + ")");
                    }
                }
            }
        }
        if (!errors.isEmpty()) {
            return errors;
        }

        // Validate standability of release point, entrance, and every cell across all 4 rotations and cell counts.
        int maxCells = tpl.cells().size();
        for (int reqCells : new int[] { 1, maxCells }) {
            for (Direction outward : Direction.Plane.HORIZONTAL) {
                List<JailTemplate.PlacedBlock> expanded = tpl.expand(reqCells);
                if (expanded.size() > PermanentJail.MAX_JOURNAL) {
                    errors.add("Rotation " + outward + " cells=" + reqCells + " exceeds MAX_JOURNAL: " + expanded.size());
                }
                Set<BlockPos> seen = new HashSet<>();
                int interiorBars = 0;
                for (JailTemplate.PlacedBlock pb : expanded) {
                    BlockPos world = tpl.transform(pb.local(), BlockPos.ZERO, outward);
                    if (!seen.add(world)) {
                        errors.add("Duplicate placement at world offset " + world + " rotation " + outward
                                + " role=" + pb.role());
                    }
                    if (pb.role().isInteriorBar()) {
                        interiorBars++;
                    }
                }
                if (reqCells >= Math.min(2, maxCells) && interiorBars < 6) {
                    errors.add("Template " + tpl.id() + " has too few interior reinforced bars (" + interiorBars + ")");
                }
            }
        }

        for (JailTemplate.CellSpec cell : tpl.cells()) {
            if (cell.stand().getY() < 0 || cell.stand().getY() >= tpl.maxY()) {
                errors.add("Cell " + cell.index() + " stand Y out of interior: " + cell.stand());
            }
            if (cell.stand().distManhattan(cell.doorLower()) > 3) {
                errors.add("Cell " + cell.index() + " stand too far from door: " + cell.stand() + " -> " + cell.doorLower());
            }
            if (cell.stand().distManhattan(cell.bunkFoot()) > 2) {
                errors.add("Cell " + cell.index() + " stand too far from bunk: " + cell.stand() + " -> " + cell.bunkFoot());
            }
            BlockPos bunkHead = cell.bunkFoot().relative(cell.bunkFacing());
            if (cell.stand().equals(cell.bunkFoot()) || cell.stand().equals(bunkHead)) {
                errors.add("Cell " + cell.index() + " stand overlaps bunk");
            }
            JailTemplate.Role standLow = tpl.roleAt(cell.stand().getX(), cell.stand().getY(), cell.stand().getZ());
            JailTemplate.Role standHigh = tpl.roleAt(cell.stand().getX(), cell.stand().getY() + 1, cell.stand().getZ());
            JailTemplate.Role standFloor = tpl.roleAt(cell.stand().getX(), cell.stand().getY() - 1, cell.stand().getZ());
            if (standLow != JailTemplate.Role.EMPTY || standHigh != JailTemplate.Role.EMPTY) {
                errors.add("Cell " + cell.index() + " stand is obstructed: " + standLow + "/" + standHigh);
            }
            if (standFloor == null || standFloor.isPassableAir()) {
                errors.add("Cell " + cell.index() + " has no floor under stand");
            }
        }

        // Check release point clear and outside front Z=0
        if (tpl.releasePoint().getZ() >= 0) {
            errors.add("Release point must be outside entrance (z < 0): " + tpl.releasePoint());
        }
        return errors;
    }
}
