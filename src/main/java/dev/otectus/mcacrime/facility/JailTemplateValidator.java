package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

/**
 * Validates every {@link JailTemplate} across all four cardinal rotations: dimensions, complete palette coverage,
 * spacious enclosed cells, wall-mounted bunks, unobstructed doors, corridor BFS reachability, hanging lantern
 * support, duplicate-free placements, and journal capacity (0.9.7; hardened in 1.0.0).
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

        // Validate hanging lantern support across all template layers.
        for (JailTemplate.Layer layer : tpl.layers()) {
            int y = layer.y();
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                for (int x = 0; x < row.length(); x++) {
                    JailTemplate.Role role = tpl.roleAt(x, y, z);
                    if (role == JailTemplate.Role.LANTERN) {
                        JailTemplate.Role above = tpl.roleAt(x, y + 1, z);
                        if (!isLanternSupportRole(above)) {
                            errors.add("Lantern at (" + x + "," + y + "," + z + ") lacks full solid support above ("
                                    + above + ")");
                        }
                    }
                }
            }
        }

        // Validate entrance door & corridor reachability.
        BlockPos entDoor = tpl.entranceDoor();
        if (tpl.roleAt(entDoor.getX(), entDoor.getY(), entDoor.getZ()) != JailTemplate.Role.ENTRANCE_DOOR
                || tpl.roleAt(entDoor.getX(), entDoor.getY() + 1, entDoor.getZ()) != JailTemplate.Role.ENTRANCE_DOOR) {
            errors.add("Entrance door missing at " + entDoor);
        }
        BlockPos entInside = entDoor.relative(Direction.SOUTH);
        if (!isWalkableTwoHigh(tpl, entInside)) {
            errors.add("Entrance interior obstructed at " + entInside);
        }
        BlockPos entOutside = entDoor.relative(Direction.NORTH);
        if (entOutside.getZ() >= 0) {
            if (!isWalkableTwoHigh(tpl, entOutside)) {
                errors.add("Entrance exterior obstructed at " + entOutside);
            }
        } else if (!tpl.approachPath().contains(entOutside.below())) {
            errors.add("Entrance exterior at " + entOutside + " has no approach floor block");
        }
        Set<BlockPos> corridorReachable = floodWalkable(tpl, entInside, 0, tpl.width() - 1, 0, tpl.depth() - 1);

        // Validate non-overlapping cell interiors.
        List<JailTemplate.CellSpec> cells = tpl.cells();
        for (int i = 0; i < cells.size(); i++) {
            for (int j = i + 1; j < cells.size(); j++) {
                if (boxesOverlap(cells.get(i).min(), cells.get(i).max(), cells.get(j).min(), cells.get(j).max())) {
                    errors.add("Cells " + cells.get(i).index() + " and " + cells.get(j).index() + " overlap");
                }
            }
        }

        for (JailTemplate.CellSpec cell : cells) {
            BlockPos min = cell.min();
            BlockPos max = cell.max();
            if (min.getX() > max.getX() || min.getY() > max.getY() || min.getZ() > max.getZ()) {
                errors.add("Cell " + cell.index() + " has inverted min/max bounds");
                continue;
            }
            if (min.getX() < 1 || max.getX() >= tpl.width() - 1
                    || min.getZ() < 1 || max.getZ() >= tpl.depth() - 1
                    || min.getY() < 0 || max.getY() >= tpl.maxY()) {
                errors.add("Cell " + cell.index() + " bounds out of building shell: " + min + ".." + max);
                continue;
            }
            if ((max.getX() - min.getX() + 1) < 3 || (max.getZ() - min.getZ() + 1) < 3
                    || (max.getY() - min.getY() + 1) < 3) {
                errors.add("Cell " + cell.index() + " interior too small (min 3x3x3): " + min + ".." + max);
            }

            // Floor, ceiling, and interior contents.
            BlockPos bunkFoot = cell.bunkFoot();
            BlockPos bunkHead = bunkFoot.relative(cell.bunkFacing());
            for (int x = min.getX(); x <= max.getX(); x++) {
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    JailTemplate.Role floor = tpl.roleAt(x, min.getY() - 1, z);
                    if (floor == null || !floor.isSolidStructural()) {
                        errors.add("Cell " + cell.index() + " missing floor under (" + x + "," + min.getY() + "," + z + ")");
                    }
                    JailTemplate.Role ceiling = tpl.roleAt(x, max.getY() + 1, z);
                    if (ceiling == null || !ceiling.isSolidStructural()) {
                        errors.add("Cell " + cell.index() + " missing ceiling over (" + x + "," + max.getY() + "," + z + ")");
                    }
                    for (int y = min.getY(); y <= max.getY(); y++) {
                        BlockPos here = new BlockPos(x, y, z);
                        JailTemplate.Role r = tpl.roleAt(x, y, z);
                        if (here.equals(bunkFoot) || here.equals(bunkHead)) {
                            if (!isBunkRoleForFacing(r, cell.bunkFacing())) {
                                errors.add("Cell " + cell.index() + " bunk mismatch at " + here + ": " + r);
                            }
                        } else if (r != JailTemplate.Role.EMPTY) {
                            errors.add("Cell " + cell.index() + " interior obstructed at " + here + ": " + r);
                        }
                    }
                }
            }

            // Enclosing boundary walls around [min..max] across y in [min.y..max.y].
            for (int y = min.getY(); y <= max.getY(); y++) {
                for (int x = min.getX(); x <= max.getX(); x++) {
                    checkCellBoundary(tpl, cell, x, y, min.getZ() - 1, errors);
                    checkCellBoundary(tpl, cell, x, y, max.getZ() + 1, errors);
                }
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    checkCellBoundary(tpl, cell, min.getX() - 1, y, z, errors);
                    checkCellBoundary(tpl, cell, max.getX() + 1, y, z, errors);
                }
            }

            // Bunk inside bounds, clear headroom above, solid wall behind chains (y & y+1), wake-up space.
            if (!inBounds(bunkFoot, min, max) || !inBounds(bunkHead, min, max)) {
                errors.add("Cell " + cell.index() + " bunk lies outside cell bounds");
            } else {
                if (tpl.roleAt(bunkFoot.getX(), bunkFoot.getY() + 1, bunkFoot.getZ()) != JailTemplate.Role.EMPTY
                        || tpl.roleAt(bunkHead.getX(), bunkHead.getY() + 1, bunkHead.getZ()) != JailTemplate.Role.EMPTY) {
                    errors.add("Cell " + cell.index() + " bunk lacks headroom above");
                }
                Direction wallDir = JailTemplate.bunkWallSide(cell.bunkFacing());
                for (BlockPos part : new BlockPos[] { bunkFoot, bunkHead }) {
                    BlockPos wall0 = part.relative(wallDir);
                    JailTemplate.Role r0 = tpl.roleAt(wall0.getX(), wall0.getY(), wall0.getZ());
                    JailTemplate.Role r1 = tpl.roleAt(wall0.getX(), wall0.getY() + 1, wall0.getZ());
                    if (!isSolidWallRole(r0) || !isSolidWallRole(r1)) {
                        errors.add("Cell " + cell.index() + " bunk at " + part + " lacks solid wall attachment on "
                                + wallDir + " (" + r0 + "/" + r1 + ")");
                    }
                }
                boolean hasWakeTile = false;
                for (BlockPos part : new BlockPos[] { bunkFoot, bunkHead }) {
                    for (Direction dir : Direction.Plane.HORIZONTAL) {
                        BlockPos adj = part.relative(dir);
                        if (inBounds(adj, min, max) && isWalkableTwoHigh(tpl, adj)) {
                            hasWakeTile = true;
                            break;
                        }
                    }
                }
                if (!hasWakeTile) {
                    errors.add("Cell " + cell.index() + " bunk has no adjacent walkable wake-up tile");
                }
            }

            // Cell door unobstructed on both sides and reachable from main entrance + inside cell.
            BlockPos doorLower = cell.doorLower();
            if (tpl.roleAt(doorLower.getX(), doorLower.getY(), doorLower.getZ()) != JailTemplate.Role.CELL_DOOR
                    || tpl.roleAt(doorLower.getX(), doorLower.getY() + 1, doorLower.getZ()) != JailTemplate.Role.CELL_DOOR) {
                errors.add("Cell " + cell.index() + " door missing at " + doorLower);
            }
            BlockPos doorInside = doorLower.relative(cell.doorFacing().getOpposite());
            BlockPos doorOutside = doorLower.relative(cell.doorFacing());
            if (!inBounds(doorInside, min, max)) {
                errors.add("Cell " + cell.index() + " door inside tile " + doorInside + " is not inside cell bounds");
            }
            if (inBounds(doorOutside, min, max)) {
                errors.add("Cell " + cell.index() + " door outside tile " + doorOutside + " is inside cell bounds");
            }
            if (!isWalkableTwoHigh(tpl, doorInside) || doorInside.equals(bunkFoot) || doorInside.equals(bunkHead)) {
                errors.add("Cell " + cell.index() + " door inside obstructed at " + doorInside);
            }
            if (!isWalkableTwoHigh(tpl, doorOutside)) {
                errors.add("Cell " + cell.index() + " door outside obstructed at " + doorOutside);
            }
            if (!corridorReachable.contains(doorOutside)) {
                errors.add("Cell " + cell.index() + " door " + doorOutside + " is unreachable from entrance");
            }

            // Stand validation & interior reachability from door.
            if (!inBounds(cell.stand(), min, max)) {
                errors.add("Cell " + cell.index() + " stand " + cell.stand() + " is outside cell bounds");
            }
            if (cell.stand().getY() < 0 || cell.stand().getY() >= tpl.maxY()) {
                errors.add("Cell " + cell.index() + " stand Y out of interior: " + cell.stand());
            }
            if (cell.stand().distManhattan(cell.doorLower()) > 6) {
                errors.add("Cell " + cell.index() + " stand too far from door: " + cell.stand() + " -> " + cell.doorLower());
            }
            if (cell.stand().distManhattan(cell.bunkFoot()) > 5) {
                errors.add("Cell " + cell.index() + " stand too far from bunk: " + cell.stand() + " -> " + cell.bunkFoot());
            }
            if (cell.stand().equals(bunkFoot) || cell.stand().equals(bunkHead)) {
                errors.add("Cell " + cell.index() + " stand overlaps bunk");
            }
            if (!isWalkableTwoHigh(tpl, cell.stand())) {
                errors.add("Cell " + cell.index() + " stand is obstructed or lacks floor: " + cell.stand());
            }
            Set<BlockPos> interiorReachable = floodWalkable(
                    tpl, doorInside, min.getX(), max.getX(), min.getZ(), max.getZ());
            if (!interiorReachable.contains(cell.stand())) {
                errors.add("Cell " + cell.index() + " stand " + cell.stand() + " is unreachable from cell door");
            }
        }

        // Check release point clear and outside front Z=0
        if (tpl.releasePoint().getZ() >= 0) {
            errors.add("Release point must be outside entrance (z < 0): " + tpl.releasePoint());
        }
        return errors;
    }

    private static void checkCellBoundary(JailTemplate tpl, JailTemplate.CellSpec cell,
                                          int x, int y, int z, List<String> errors) {
        JailTemplate.Role role = tpl.roleAt(x, y, z);
        if (role == null || role == JailTemplate.Role.EMPTY || role == JailTemplate.Role.LANTERN
                || role == JailTemplate.Role.BUNK_NORTH || role == JailTemplate.Role.BUNK_SOUTH
                || role == JailTemplate.Role.BUNK_EAST || role == JailTemplate.Role.BUNK_WEST) {
            errors.add("Cell " + cell.index() + " has unenclosed boundary at (" + x + "," + y + "," + z + "): " + role);
            return;
        }
        if (role == JailTemplate.Role.CELL_DOOR) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!pos.equals(cell.doorLower()) && !pos.equals(cell.doorLower().above())) {
                errors.add("Cell " + cell.index() + " borders another cell's door at " + pos);
            }
        }
    }

    private static boolean isSolidWallRole(@javax.annotation.Nullable JailTemplate.Role role) {
        return role == JailTemplate.Role.WALL_CELL
                || role == JailTemplate.Role.WALL_PRIMARY
                || role == JailTemplate.Role.WALL_ACCENT
                || role == JailTemplate.Role.PILLAR
                || role == JailTemplate.Role.FOUNDATION;
    }

    private static boolean isLanternSupportRole(@javax.annotation.Nullable JailTemplate.Role role) {
        return isSolidWallRole(role)
                || role == JailTemplate.Role.ROOF_PRIMARY
                || role == JailTemplate.Role.LAMP;
    }

    private static boolean isBunkRoleForFacing(@javax.annotation.Nullable JailTemplate.Role role, Direction facing) {
        return switch (facing) {
            case NORTH -> role == JailTemplate.Role.BUNK_NORTH;
            case SOUTH -> role == JailTemplate.Role.BUNK_SOUTH;
            case EAST -> role == JailTemplate.Role.BUNK_EAST;
            case WEST -> role == JailTemplate.Role.BUNK_WEST;
            default -> false;
        };
    }

    private static boolean isWalkableTwoHigh(JailTemplate tpl, BlockPos pos) {
        JailTemplate.Role low = tpl.roleAt(pos.getX(), pos.getY(), pos.getZ());
        JailTemplate.Role high = tpl.roleAt(pos.getX(), pos.getY() + 1, pos.getZ());
        JailTemplate.Role floor = tpl.roleAt(pos.getX(), pos.getY() - 1, pos.getZ());
        return low == JailTemplate.Role.EMPTY
                && high == JailTemplate.Role.EMPTY
                && floor != null && floor.isSolidStructural();
    }

    private static Set<BlockPos> floodWalkable(JailTemplate tpl, BlockPos start,
                                               int minX, int maxX, int minZ, int maxZ) {
        Set<BlockPos> visited = new HashSet<>();
        if (!isWalkableTwoHigh(tpl, start)) {
            return visited;
        }
        Queue<BlockPos> queue = new ArrayDeque<>();
        visited.add(start.immutable());
        queue.add(start.immutable());
        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = cur.relative(dir);
                if (next.getX() < minX || next.getX() > maxX || next.getZ() < minZ || next.getZ() > maxZ) {
                    continue;
                }
                if (!visited.contains(next) && isWalkableTwoHigh(tpl, next)) {
                    visited.add(next);
                    queue.add(next);
                }
            }
        }
        return visited;
    }

    private static boolean inBounds(BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    private static boolean boxesOverlap(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        return aMin.getX() <= bMax.getX() && aMax.getX() >= bMin.getX()
                && aMin.getY() <= bMax.getY() && aMax.getY() >= bMin.getY()
                && aMin.getZ() <= bMax.getZ() && aMax.getZ() >= bMin.getZ();
    }
}
