package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

/**
 * Validates every {@link JailTemplate} across all four cardinal rotations and cell configurations (1 and max):
 * dimensions, complete palette and namespace compliance, 3D stair-connected multi-floor walkability (both directions),
 * full secure cell floor/ceiling coverage, wall-mounted bunks, unobstructed doors, Warden's Desk accessibility,
 * operational-vs-public-landing separation, hanging lantern support, duplicate-free placements, and journal capacity
 * (0.9.7; hardened in 1.0.0; multi-floor architectural overhaul in 1.0.1).
 */
public final class JailTemplateValidator {

    private JailTemplateValidator() {
    }

    public static List<String> validate(JailTemplate tpl) {
        return validate(tpl, requiresTwoStoryBuiltInContract(tpl));
    }

    public static List<String> validate(JailTemplate tpl, boolean requireTwoStoryArchitecture) {
        List<String> errors = new ArrayList<>();
        if (tpl.width() < 5 || tpl.depth() < 5 || tpl.layers().isEmpty()) {
            errors.add("Invalid dimensions " + tpl.width() + "x" + tpl.depth());
            return errors;
        }
        if (tpl.cells().isEmpty()) {
            errors.add("Template defines no cells");
            return errors;
        }

        // 1. Validate palette block namespaces and properties
        for (JailTemplate.PaletteEntry pe : tpl.palette().values()) {
            if (pe.explicitBlockId() != null) {
                ResourceLocation rl = ResourceLocation.tryParse(pe.explicitBlockId());
                if (rl == null || !LocalArchitectureSampler.isAllowedNamespace(rl)) {
                    errors.add("Palette '" + pe.symbol() + "' uses forbidden block '" + pe.explicitBlockId() + "'");
                }
            }
        }

        // 2. Validate layer and one_cell_layers dimensions & palette coverage
        validateLayerGrid(tpl, tpl.layers(), "Layer", false, errors);
        if (!tpl.oneCellLayers().isEmpty()) {
            validateLayerGrid(tpl, tpl.oneCellLayers(), "OneCellLayer", true, errors);
        }
        if (!errors.isEmpty()) {
            return errors;
        }

        // 3. Operational bounds vs public release landing separation (§2.7)
        BlockPos opMin = operationalLocalMin(tpl);
        BlockPos opMax = operationalLocalMax(tpl);
        if (inBounds(tpl.releasePoint(), opMin, opMax) || tpl.releasePoint().getZ() >= opMin.getZ()) {
            errors.add("Release point " + tpl.releasePoint()
                    + " overlaps operational building bounds " + opMin + ".." + opMax);
        }
        if (tpl.releasePoint().getZ() >= 0) {
            errors.add("Release point must be outside entrance envelope (z < 0): " + tpl.releasePoint());
        }

        // 4. Validate across both cell configurations (1 and max) and all 4 rotations
        int maxCells = tpl.cells().size();
        int[] cellConfigs = maxCells > 1 ? new int[] { 1, maxCells } : new int[] { 1 };
        for (int reqCells : cellConfigs) {
            for (Direction outward : Direction.Plane.HORIZONTAL) {
                List<JailTemplate.PlacedBlock> expanded = tpl.expand(reqCells);
                if (expanded.size() > PermanentJail.MAX_JOURNAL) {
                    errors.add("Rotation " + outward + " cells=" + reqCells
                            + " exceeds MAX_JOURNAL: " + expanded.size());
                }
                Set<BlockPos> seen = new HashSet<>();
                int interiorBars = 0;
                int cellDoors = 0;
                int bunkParts = 0;
                for (JailTemplate.PlacedBlock pb : expanded) {
                    BlockPos world = tpl.transform(pb.local(), BlockPos.ZERO, outward);
                    if (!seen.add(world)) {
                        errors.add("Duplicate placement at world offset " + world + " rotation " + outward
                                + " cells=" + reqCells + " role=" + pb.role());
                    }
                    if (pb.role().isInteriorBar()) {
                        interiorBars++;
                    }
                    if (pb.role() == JailTemplate.Role.CELL_DOOR) {
                        cellDoors++;
                    }
                    if (pb.role() == JailTemplate.Role.BUNK_NORTH || pb.role() == JailTemplate.Role.BUNK_SOUTH
                            || pb.role() == JailTemplate.Role.BUNK_EAST || pb.role() == JailTemplate.Role.BUNK_WEST) {
                        bunkParts++;
                    }
                }
                if (reqCells >= Math.min(2, maxCells) && interiorBars < 6) {
                    errors.add("Template " + tpl.id() + " has too few interior reinforced bars (" + interiorBars + ")");
                }
                if (cellDoors != reqCells * 2) {
                    errors.add("Cells=" + reqCells + " expected " + (reqCells * 2)
                            + " CELL_DOOR halves, found " + cellDoors);
                }
                if (bunkParts != reqCells * 2) {
                    errors.add("Cells=" + reqCells + " expected " + (reqCells * 2)
                            + " BUNK parts, found " + bunkParts);
                }
            }

            // Validate lantern support, stair support, entrance, desk, 3D multi-floor walkability, and active cells
            validateConfiguration(tpl, reqCells, requireTwoStoryArchitecture, errors);
        }

        // 5. Non-overlapping cell interiors across full cell specification list
        List<JailTemplate.CellSpec> cells = tpl.cells();
        for (int i = 0; i < cells.size(); i++) {
            for (int j = i + 1; j < cells.size(); j++) {
                if (boxesOverlap(cells.get(i).min(), cells.get(i).max(), cells.get(j).min(), cells.get(j).max())) {
                    errors.add("Cells " + cells.get(i).index() + " and " + cells.get(j).index() + " overlap");
                }
            }
        }

        return errors;
    }

    /** Enforces the 2-story watchhouse contract on all 16 bundled IDs and any multi-floor template. */
    private static boolean requiresTwoStoryBuiltInContract(JailTemplate tpl) {
        return JailTemplateLoader.isBuiltInTemplateId(tpl.id())
                || !tpl.oneCellLayers().isEmpty()
                || tpl.cells().stream().anyMatch(c -> c.min().getY() >= 3);
    }

    /** Operational building local min corner (excluding exterior approach/landing and roof eave margin where open). */
    public static BlockPos operationalLocalMin(JailTemplate tpl) {
        int minDoorZ = Math.max(0, Math.min(tpl.entranceDoor().getZ(), 1));
        int minZ = tpl.entranceDoor().getZ() >= 2 ? 1 : minDoorZ;
        return new BlockPos(0, tpl.minY(), minZ);
    }

    public static BlockPos operationalLocalMax(JailTemplate tpl) {
        return new BlockPos(tpl.width() - 1, tpl.maxY(), tpl.depth() - 1);
    }

    private static void validateLayerGrid(JailTemplate tpl, List<JailTemplate.Layer> layers, String kind,
                                          boolean requireBaseLayer, List<String> errors) {
        Set<Integer> baseYs = new HashSet<>();
        for (JailTemplate.Layer base : tpl.layers()) {
            baseYs.add(base.y());
        }
        Set<Integer> seenYs = new HashSet<>();
        for (JailTemplate.Layer layer : layers) {
            if (!seenYs.add(layer.y())) {
                errors.add(kind + " duplicates y=" + layer.y());
            }
            if (requireBaseLayer && !baseYs.contains(layer.y())) {
                errors.add(kind + " y=" + layer.y() + " does not match any base layer");
            }
            if (layer.rows().size() != tpl.depth()) {
                errors.add(kind + " y=" + layer.y() + " has " + layer.rows().size()
                        + " rows, expected " + tpl.depth());
                continue;
            }
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                if (row.length() != tpl.width()) {
                    errors.add(kind + " y=" + layer.y() + " row z=" + z + " length " + row.length()
                            + ", expected " + tpl.width());
                    continue;
                }
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c != ' ' && !tpl.palette().containsKey(c)) {
                        errors.add("Missing palette key '" + c + "' in " + kind
                                + " at (" + x + "," + layer.y() + "," + z + ")");
                    }
                }
            }
        }
    }

    private static void validateConfiguration(JailTemplate tpl, int reqCells, boolean requireTwoStory,
                                              List<String> errors) {
        List<JailTemplate.CellSpec> activeCells = tpl.cells().subList(0, Math.min(reqCells, tpl.cells().size()));

        // Check hanging lantern support and walkable stair underlay
        for (JailTemplate.Layer layer : tpl.layers()) {
            int y = layer.y();
            for (int z = 0; z < tpl.depth(); z++) {
                for (int x = 0; x < tpl.width(); x++) {
                    JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
                    if (pe == null) continue;
                    if (pe.role() == JailTemplate.Role.LANTERN) {
                        boolean standing = Boolean.FALSE.equals(pe.hanging());
                        if (standing) {
                            JailTemplate.PaletteEntry below = tpl.entryAt(reqCells, x, y - 1, z);
                            if (!isStandingLanternSupport(below)) {
                                errors.add("Standing lantern at (" + x + "," + y + "," + z
                                        + ") cells=" + reqCells + " lacks support below");
                            }
                        } else {
                            JailTemplate.PaletteEntry above = tpl.entryAt(reqCells, x, y + 1, z);
                            if (!isHangingLanternSupport(above)) {
                                errors.add("Hanging lantern at (" + x + "," + y + "," + z
                                        + ") cells=" + reqCells + " lacks full solid support above ("
                                        + (above == null ? "null" : above.role()) + ")");
                            }
                        }
                    }
                    if (pe.role().isWalkableStair()) {
                        JailTemplate.PaletteEntry below = tpl.entryAt(reqCells, x, y - 1, z);
                        if (below == null || below.role() == JailTemplate.Role.EMPTY) {
                            errors.add("Walkable stair at (" + x + "," + y + "," + z
                                    + ") cells=" + reqCells + " has unsupported void directly below");
                        }
                    }
                }
            }
        }

        // Entrance door & exterior approach
        BlockPos entDoor = tpl.entranceDoor();
        if (tpl.roleAt(reqCells, entDoor.getX(), entDoor.getY(), entDoor.getZ()) != JailTemplate.Role.ENTRANCE_DOOR
                || tpl.roleAt(reqCells, entDoor.getX(), entDoor.getY() + 1, entDoor.getZ()) != JailTemplate.Role.ENTRANCE_DOOR) {
            errors.add("Entrance door missing at " + entDoor + " cells=" + reqCells);
        }
        BlockPos entInside = entDoor.relative(Direction.SOUTH);
        if (!isCorridorStandingTile(tpl, reqCells, entInside, activeCells)) {
            errors.add("Entrance interior obstructed at " + entInside + " cells=" + reqCells);
        }
        BlockPos entOutside = entDoor.relative(Direction.NORTH);
        if (entOutside.getZ() >= 0) {
            boolean coveredByApproach = tpl.approachPath().contains(entOutside.below());
            if (!isCorridorStandingTile(tpl, reqCells, entOutside, activeCells) && !coveredByApproach) {
                errors.add("Entrance exterior obstructed at " + entOutside + " cells=" + reqCells);
            } else if (coveredByApproach && (!isClearAir(tpl, reqCells, entOutside)
                    || !isClearAir(tpl, reqCells, entOutside.above()))) {
                errors.add("Entrance exterior obstructed above approach at " + entOutside + " cells=" + reqCells);
            }
        } else if (!tpl.approachPath().contains(entOutside.below())) {
            errors.add("Entrance exterior at " + entOutside + " has no approach floor block");
        }

        // 3D bidirectional corridor + staircase walk from entrance interior
        Set<BlockPos> forwardReachable = floodWalkable3D(tpl, reqCells, entInside, activeCells,
                0, tpl.width() - 1, 0, tpl.depth() - 1);

        // Warden's Desk presence and corridor reachability
        if (tpl.guardDesk() != null) {
            JailTemplate.PaletteEntry deskEntry = tpl.entryAt(reqCells,
                    tpl.guardDesk().getX(), tpl.guardDesk().getY(), tpl.guardDesk().getZ());
            if (deskEntry == null || (deskEntry.role() != JailTemplate.Role.DESK_BLOCK
                    && deskEntry.role() != JailTemplate.Role.WARDENS_DESK)) {
                errors.add("Guard desk missing at " + tpl.guardDesk() + " cells=" + reqCells);
            } else {
                boolean deskReachable = false;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos beside = tpl.guardDesk().relative(d);
                    if (forwardReachable.contains(beside)) {
                        deskReachable = true;
                        break;
                    }
                }
                if (!deskReachable) {
                    errors.add("Guard desk at " + tpl.guardDesk() + " is unreachable from entrance (cells=" + reqCells + ")");
                }
            }
        } else if (requireTwoStory) {
            errors.add("Two-story template " + tpl.id() + " must declare guard_desk");
        }

        // Two-story verification: must reach at least one walkable upper-floor room at Y >= 4 AND walk back down!
        if (requireTwoStory) {
            BlockPos upperSample = null;
            for (BlockPos p : forwardReachable) {
                if (p.getY() >= 4 && isFlatCorridorFloor(tpl.entryAt(reqCells, p.getX(), p.getY() - 1, p.getZ()))) {
                    upperSample = p;
                    break;
                }
            }
            if (upperSample == null) {
                errors.add("Two-story template " + tpl.id()
                        + " has no stair-reachable upper floor at Y>=4 (cells=" + reqCells + ")");
            } else {
                Set<BlockPos> returnWalk = floodWalkable3D(tpl, reqCells, upperSample, activeCells,
                        0, tpl.width() - 1, 0, tpl.depth() - 1);
                if (!returnWalk.contains(entInside)) {
                    errors.add("Two-story template " + tpl.id()
                            + " upper floor at " + upperSample + " has no return stair walk to entrance");
                }
            }
            // In 1-cell mode, Cell B (index 1) must convert into an unlocked walkable archive room with no door/bunk
            if (reqCells == 1 && tpl.cells().size() >= 2) {
                JailTemplate.CellSpec converted = tpl.cells().get(1);
                if (!forwardReachable.contains(converted.stand())) {
                    errors.add("One-cell archive conversion in " + tpl.id()
                            + " leaves converted room stand " + converted.stand() + " unreachable");
                }
                JailTemplate.Role doorRole = tpl.roleAt(1,
                        converted.doorLower().getX(), converted.doorLower().getY(), converted.doorLower().getZ());
                if (doorRole != JailTemplate.Role.EMPTY) {
                    errors.add("One-cell archive conversion in " + tpl.id()
                            + " must leave open entry at " + converted.doorLower() + ", found " + doorRole);
                }
            }
        }

        // Active cells validation
        for (JailTemplate.CellSpec cell : activeCells) {
            validateActiveCell(tpl, reqCells, cell, activeCells, forwardReachable, errors);
        }

        // Two-story architectural shell & roof integrity: no floating blocks/slabs, no backwards roof stairs,
        // no sunken slabs behind stair backs, and 2x2x2 sub-voxel watertight roof/wall enclosure.
        if (requireTwoStory) {
            validateRoofAndEnvelope(tpl, reqCells, errors);
        }
    }

    private static void validateActiveCell(JailTemplate tpl, int reqCells, JailTemplate.CellSpec cell,
                                           List<JailTemplate.CellSpec> activeCells, Set<BlockPos> corridorReachable,
                                           List<String> errors) {
        BlockPos min = cell.min();
        BlockPos max = cell.max();
        if (min.getX() > max.getX() || min.getY() > max.getY() || min.getZ() > max.getZ()) {
            errors.add("Cell " + cell.index() + " has inverted min/max bounds");
            return;
        }
        if (min.getX() < 1 || max.getX() >= tpl.width() - 1
                || min.getZ() < 1 || max.getZ() >= tpl.depth() - 1
                || min.getY() < 0 || max.getY() >= tpl.maxY()) {
            errors.add("Cell " + cell.index() + " bounds out of building shell: " + min + ".." + max);
            return;
        }
        if ((max.getX() - min.getX() + 1) < 3 || (max.getZ() - min.getZ() + 1) < 3
                || (max.getY() - min.getY() + 1) < 3) {
            errors.add("Cell " + cell.index() + " interior too small (min 3x3x3): " + min + ".." + max);
        }

        BlockPos bunkFoot = cell.bunkFoot();
        BlockPos bunkHead = bunkFoot.relative(cell.bunkFacing());
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                JailTemplate.PaletteEntry floor = tpl.entryAt(reqCells, x, min.getY() - 1, z);
                if (!isFullSecureSurface(floor)) {
                    errors.add("Cell " + cell.index() + " missing full secure floor under ("
                            + x + "," + min.getY() + "," + z + "): " + (floor == null ? "null" : floor.role()));
                }
                JailTemplate.PaletteEntry ceiling = tpl.entryAt(reqCells, x, max.getY() + 1, z);
                if (!isFullSecureSurface(ceiling)) {
                    errors.add("Cell " + cell.index() + " missing full secure ceiling over ("
                            + x + "," + max.getY() + "," + z + "): " + (ceiling == null ? "null" : ceiling.role()));
                }
                for (int y = min.getY(); y <= max.getY(); y++) {
                    BlockPos here = new BlockPos(x, y, z);
                    JailTemplate.Role r = tpl.roleAt(reqCells, x, y, z);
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

        for (int y = min.getY(); y <= max.getY(); y++) {
            for (int x = min.getX(); x <= max.getX(); x++) {
                checkCellBoundary(tpl, reqCells, cell, x, y, min.getZ() - 1, errors);
                checkCellBoundary(tpl, reqCells, cell, x, y, max.getZ() + 1, errors);
            }
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                checkCellBoundary(tpl, reqCells, cell, min.getX() - 1, y, z, errors);
                checkCellBoundary(tpl, reqCells, cell, max.getX() + 1, y, z, errors);
            }
        }

        if (!inBounds(bunkFoot, min, max) || !inBounds(bunkHead, min, max)) {
            errors.add("Cell " + cell.index() + " bunk lies outside cell bounds");
        } else {
            if (tpl.roleAt(reqCells, bunkFoot.getX(), bunkFoot.getY() + 1, bunkFoot.getZ()) != JailTemplate.Role.EMPTY
                    || tpl.roleAt(reqCells, bunkHead.getX(), bunkHead.getY() + 1, bunkHead.getZ()) != JailTemplate.Role.EMPTY) {
                errors.add("Cell " + cell.index() + " bunk lacks headroom above");
            }
            Direction wallDir = JailTemplate.bunkWallSide(cell.bunkFacing());
            for (BlockPos part : new BlockPos[] { bunkFoot, bunkHead }) {
                BlockPos wall0 = part.relative(wallDir);
                JailTemplate.Role r0 = tpl.roleAt(reqCells, wall0.getX(), wall0.getY(), wall0.getZ());
                JailTemplate.Role r1 = tpl.roleAt(reqCells, wall0.getX(), wall0.getY() + 1, wall0.getZ());
                if (!isSolidWallRole(r0) || !isSolidWallRole(r1)) {
                    errors.add("Cell " + cell.index() + " bunk at " + part + " lacks solid wall attachment on "
                            + wallDir + " (" + r0 + "/" + r1 + ")");
                }
            }
            boolean hasWakeTile = false;
            for (BlockPos part : new BlockPos[] { bunkFoot, bunkHead }) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos adj = part.relative(dir);
                    if (inBounds(adj, min, max) && isCellInteriorStandingTile(tpl, reqCells, adj)) {
                        hasWakeTile = true;
                        break;
                    }
                }
            }
            if (!hasWakeTile) {
                errors.add("Cell " + cell.index() + " bunk has no adjacent walkable wake-up tile");
            }
        }

        BlockPos doorLower = cell.doorLower();
        if (tpl.roleAt(reqCells, doorLower.getX(), doorLower.getY(), doorLower.getZ()) != JailTemplate.Role.CELL_DOOR
                || tpl.roleAt(reqCells, doorLower.getX(), doorLower.getY() + 1, doorLower.getZ()) != JailTemplate.Role.CELL_DOOR) {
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
        if (!isCellInteriorStandingTile(tpl, reqCells, doorInside)
                || doorInside.equals(bunkFoot) || doorInside.equals(bunkHead)) {
            errors.add("Cell " + cell.index() + " door inside obstructed at " + doorInside);
        }
        if (!isCorridorStandingTile(tpl, reqCells, doorOutside, activeCells)) {
            errors.add("Cell " + cell.index() + " door outside obstructed at " + doorOutside);
        }
        if (!corridorReachable.contains(doorOutside)) {
            errors.add("Cell " + cell.index() + " door " + doorOutside
                    + " is unreachable from entrance (cells=" + reqCells + ")");
        } else {
            // Require return walk from cell front back to entrance interior as well
            Set<BlockPos> backWalk = floodWalkable3D(tpl, reqCells, doorOutside, activeCells,
                    0, tpl.width() - 1, 0, tpl.depth() - 1);
            if (!backWalk.contains(tpl.entranceDoor().relative(Direction.SOUTH))) {
                errors.add("Cell " + cell.index() + " door " + doorOutside
                        + " lacks return walk to entrance (cells=" + reqCells + ")");
            }
        }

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
        if (!isCellInteriorStandingTile(tpl, reqCells, cell.stand())) {
            errors.add("Cell " + cell.index() + " stand is obstructed or lacks floor: " + cell.stand());
        }
        Set<BlockPos> interiorReachable = floodCellFloor(tpl, reqCells, doorInside, min, max);
        if (!interiorReachable.contains(cell.stand())) {
            errors.add("Cell " + cell.index() + " stand " + cell.stand() + " is unreachable from cell door");
        }
    }

    private static void checkCellBoundary(JailTemplate tpl, int reqCells, JailTemplate.CellSpec cell,
                                          int x, int y, int z, List<String> errors) {
        JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
        JailTemplate.Role role = pe == null ? null : pe.role();
        if (role == null || role == JailTemplate.Role.EMPTY || role == JailTemplate.Role.LANTERN
                || role == JailTemplate.Role.BUNK_NORTH || role == JailTemplate.Role.BUNK_SOUTH
                || role == JailTemplate.Role.BUNK_EAST || role == JailTemplate.Role.BUNK_WEST
                || (pe.slabType() != null && pe.slabType() != SlabType.DOUBLE)) {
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

    private static boolean isFullSecureSurface(@Nullable JailTemplate.PaletteEntry entry) {
        if (entry == null) return false;
        if (entry.role().isFullSolidBlock()) return true;
        return entry.role().isSlabRole() && entry.slabType() == SlabType.DOUBLE;
    }

    private static boolean isFlatCorridorFloor(@Nullable JailTemplate.PaletteEntry entry) {
        if (entry == null) return false;
        if (entry.role().isFullSolidBlock()) return true;
        return entry.role().isSlabRole()
                && (entry.slabType() == SlabType.TOP || entry.slabType() == SlabType.DOUBLE);
    }

    @Nullable
    private static Direction walkableStairAscent(@Nullable JailTemplate.PaletteEntry entry) {
        if (entry == null) return null;
        if (entry.stairHalf() == Half.TOP) return null;
        if (entry.role().isWalkableStair()) {
            return entry.facing() != null && entry.facing().getAxis().isHorizontal()
                    ? entry.facing()
                    : JailTemplate.defaultLocalFacing(entry.role());
        }
        if (entry.role() == JailTemplate.Role.PORCH_STAIRS
                || entry.role() == JailTemplate.Role.REINFORCED_STAIRS
                || entry.role() == JailTemplate.Role.TRIM_STAIRS) {
            if (entry.stairHalf() == Half.BOTTOM && entry.facing() != null && entry.facing().getAxis().isHorizontal()) {
                return entry.facing();
            }
        }
        return null;
    }

    private static boolean isSolidWallRole(@Nullable JailTemplate.Role role) {
        return role == JailTemplate.Role.WALL_CELL
                || role == JailTemplate.Role.CHISELED_CELL
                || role == JailTemplate.Role.WALL_PRIMARY
                || role == JailTemplate.Role.WALL_UPPER
                || role == JailTemplate.Role.WALL_ACCENT
                || role == JailTemplate.Role.PILLAR
                || role == JailTemplate.Role.FOUNDATION;
    }

    private static boolean isHangingLanternSupport(@Nullable JailTemplate.PaletteEntry above) {
        if (above == null) return false;
        if (isSolidWallRole(above.role())
                || above.role() == JailTemplate.Role.ROOF_PRIMARY
                || above.role() == JailTemplate.Role.FLOOR_UPPER
                || above.role() == JailTemplate.Role.FLOOR_CELL
                || above.role() == JailTemplate.Role.FLOOR_EXTERIOR
                || above.role() == JailTemplate.Role.LAMP
                || above.role() == JailTemplate.Role.PORCH_FENCE
                || above.role() == JailTemplate.Role.RAIL_FENCE) {
            return true;
        }
        if (above.role().isSlabRole()
                && (above.slabType() == SlabType.BOTTOM || above.slabType() == SlabType.DOUBLE)) {
            return true;
        }
        return above.role().isStairRole() && above.stairHalf() == Half.BOTTOM;
    }

    private static boolean isStandingLanternSupport(@Nullable JailTemplate.PaletteEntry below) {
        if (below == null) return false;
        return isFlatCorridorFloor(below)
                || below.role() == JailTemplate.Role.PORCH_FENCE
                || below.role() == JailTemplate.Role.RAIL_FENCE;
    }

    private static boolean isBunkRoleForFacing(@Nullable JailTemplate.Role role, Direction facing) {
        return switch (facing) {
            case NORTH -> role == JailTemplate.Role.BUNK_NORTH;
            case SOUTH -> role == JailTemplate.Role.BUNK_SOUTH;
            case EAST -> role == JailTemplate.Role.BUNK_EAST;
            case WEST -> role == JailTemplate.Role.BUNK_WEST;
            default -> false;
        };
    }

    private static boolean isClearAir(JailTemplate tpl, int reqCells, BlockPos pos) {
        return tpl.roleAt(reqCells, pos.getX(), pos.getY(), pos.getZ()) == JailTemplate.Role.EMPTY;
    }

    private static boolean isInsideAnyActiveCell(BlockPos pos, List<JailTemplate.CellSpec> activeCells) {
        for (JailTemplate.CellSpec cell : activeCells) {
            if (inBounds(pos, cell.min(), cell.max())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCorridorStandingTile(JailTemplate tpl, int reqCells, BlockPos pos,
                                                  List<JailTemplate.CellSpec> activeCells) {
        if (isInsideAnyActiveCell(pos, activeCells)) {
            return false;
        }
        if (!isClearAir(tpl, reqCells, pos) || !isClearAir(tpl, reqCells, pos.above())) {
            return false;
        }
        JailTemplate.PaletteEntry below = tpl.entryAt(reqCells, pos.getX(), pos.getY() - 1, pos.getZ());
        return isFlatCorridorFloor(below) || walkableStairAscent(below) != null;
    }

    private static boolean isCellInteriorStandingTile(JailTemplate tpl, int reqCells, BlockPos pos) {
        if (!isClearAir(tpl, reqCells, pos) || !isClearAir(tpl, reqCells, pos.above())) {
            return false;
        }
        return isFullSecureSurface(tpl.entryAt(reqCells, pos.getX(), pos.getY() - 1, pos.getZ()));
    }

    /**
     * Bounded 3D walk through public halls, open interior doorways, and walkable bottom-half stairs with
     * moving-hitbox head-sweep clearance, without ever crossing a locked cell door or active cell interior.
     */
    public static Set<BlockPos> floodWalkable3D(JailTemplate tpl, int reqCells, BlockPos start,
                                                List<JailTemplate.CellSpec> activeCells,
                                                int minX, int maxX, int minZ, int maxZ) {
        Set<BlockPos> visited = new HashSet<>();
        if (!isCorridorStandingTile(tpl, reqCells, start, activeCells)) {
            return visited;
        }
        Queue<BlockPos> queue = new ArrayDeque<>();
        visited.add(start.immutable());
        queue.add(start.immutable());
        while (!queue.isEmpty() && visited.size() <= 2048) {
            BlockPos cur = queue.poll();
            JailTemplate.PaletteEntry curBelow = tpl.entryAt(reqCells, cur.getX(), cur.getY() - 1, cur.getZ());
            boolean curFlat = isFlatCorridorFloor(curBelow);
            Direction curStairAscent = walkableStairAscent(curBelow);

            for (Direction dir : Direction.Plane.HORIZONTAL) {
                int nx = cur.getX() + dir.getStepX();
                int nz = cur.getZ() + dir.getStepZ();
                if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) {
                    continue;
                }

                // 1. Level transition (dy = 0): flat<->flat, top-stair->landing, landing->top-stair, or wide-stair lateral
                BlockPos sameY = new BlockPos(nx, cur.getY(), nz);
                if (!visited.contains(sameY) && isCorridorStandingTile(tpl, reqCells, sameY, activeCells)) {
                    JailTemplate.PaletteEntry nextBelow = tpl.entryAt(reqCells, nx, cur.getY() - 1, nz);
                    boolean nextFlat = isFlatCorridorFloor(nextBelow);
                    Direction nextStairAscent = walkableStairAscent(nextBelow);
                    boolean legalSameY = (curFlat && nextFlat)
                            || (curStairAscent == dir && nextFlat)
                            || (curFlat && nextStairAscent == dir.getOpposite())
                            || (curStairAscent != null && curStairAscent == nextStairAscent
                                && dir.getAxis() != curStairAscent.getAxis());
                    if (legalSameY) {
                        visited.add(sameY);
                        queue.add(sameY);
                    }
                }

                // 2. Ascending step (dy = +1): stepping onto a bottom-half stair ascending in dir
                BlockPos upY = new BlockPos(nx, cur.getY() + 1, nz);
                if (!visited.contains(upY) && isCorridorStandingTile(tpl, reqCells, upY, activeCells)
                        && isClearAir(tpl, reqCells, cur.above(2))) {
                    JailTemplate.PaletteEntry nextStair = tpl.entryAt(reqCells, nx, cur.getY(), nz);
                    Direction nextAscent = walkableStairAscent(nextStair);
                    if (nextAscent == dir && (curFlat || curStairAscent == dir)) {
                        visited.add(upY);
                        queue.add(upY);
                    }
                }

                // 3. Descending step (dy = -1): stepping down off a bottom-half stair in reverse of its ascent
                BlockPos downY = new BlockPos(nx, cur.getY() - 1, nz);
                if (cur.getY() - 1 >= tpl.minY() && !visited.contains(downY)
                        && isCorridorStandingTile(tpl, reqCells, downY, activeCells)
                        && isClearAir(tpl, reqCells, downY.above(2))) {
                    JailTemplate.PaletteEntry nextBelow = tpl.entryAt(reqCells, nx, cur.getY() - 2, nz);
                    boolean nextFlat = isFlatCorridorFloor(nextBelow);
                    Direction nextAscent = walkableStairAscent(nextBelow);
                    if (curStairAscent == dir.getOpposite() && (nextFlat || nextAscent == dir.getOpposite())) {
                        visited.add(downY);
                        queue.add(downY);
                    }
                }
            }
        }
        return visited;
    }

    private static Set<BlockPos> floodCellFloor(JailTemplate tpl, int reqCells, BlockPos start,
                                                BlockPos min, BlockPos max) {
        Set<BlockPos> visited = new HashSet<>();
        if (!isCellInteriorStandingTile(tpl, reqCells, start)) {
            return visited;
        }
        Queue<BlockPos> queue = new ArrayDeque<>();
        visited.add(start.immutable());
        queue.add(start.immutable());
        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = cur.relative(dir);
                if (!inBounds(next, min, max)) {
                    continue;
                }
                if (!visited.contains(next) && isCellInteriorStandingTile(tpl, reqCells, next)) {
                    visited.add(next);
                    queue.add(next);
                }
            }
        }
        return visited;
    }

    private static void validateRoofAndEnvelope(JailTemplate tpl, int reqCells, List<String> errors) {
        int w = tpl.width();
        int d = tpl.depth();
        int minY = tpl.minY();
        int maxY = tpl.maxY();

        Set<BlockPos> solidPositions = new HashSet<>();
        for (JailTemplate.Layer layer : tpl.layers()) {
            int y = layer.y();
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
                    if (pe == null || pe.role() == JailTemplate.Role.EMPTY) {
                        continue;
                    }
                    solidPositions.add(new BlockPos(x, y, z));

                    // No non-hanging block sitting directly on a bottom slab (0.5-block floating gap)
                    JailTemplate.PaletteEntry below = tpl.entryAt(reqCells, x, y - 1, z);
                    if (below != null && below.role() != JailTemplate.Role.EMPTY) {
                        boolean belowBottomSlab = below.role().isSlabRole()
                                && (below.slabType() == null || below.slabType() == SlabType.BOTTOM);
                        boolean hangingLantern = pe.role() == JailTemplate.Role.LANTERN
                                && !Boolean.FALSE.equals(pe.hanging());
                        if (belowBottomSlab && !hangingLantern) {
                            errors.add("Block " + pe.role() + " at (" + x + "," + y + "," + z
                                    + ") sits on bottom slab " + below.role() + " (cells=" + reqCells + ")");
                        }
                        if (isRoofStairRole(below.role()) && below.stairHalf() != Half.TOP
                                && pe.role() != JailTemplate.Role.LANTERN) {
                            errors.add("Block " + pe.role() + " at (" + x + "," + y + "," + z
                                    + ") sits on bottom-half roof stair " + below.role() + " (cells=" + reqCells + ")");
                        }
                    }

                    // Roof stairs must ascend toward structure, never away into open air or into a bottom slab
                    if (isRoofStairRole(pe.role()) && pe.stairHalf() != Half.TOP) {
                        Direction facing = pe.facing() != null && pe.facing().getAxis().isHorizontal()
                                ? pe.facing()
                                : JailTemplate.defaultLocalFacing(pe.role());
                        if (facing != null) {
                            int hx = x + facing.getStepX();
                            int hz = z + facing.getStepZ();
                            int lx = x - facing.getStepX();
                            int lz = z - facing.getStepZ();
                            boolean hiSupport = isNonEmpty(tpl, reqCells, hx, y, hz)
                                    || isNonEmpty(tpl, reqCells, hx, y + 1, hz);
                            boolean loSupport = isNonEmpty(tpl, reqCells, lx, y, lz)
                                    || isNonEmpty(tpl, reqCells, lx, y + 1, lz);
                            if (!hiSupport && loSupport) {
                                errors.add("Backwards roof stair " + pe.role() + " at (" + x + "," + y + "," + z
                                        + ") faces away from structure (cells=" + reqCells + ")");
                            }
                            JailTemplate.PaletteEntry behind = tpl.entryAt(reqCells, hx, y, hz);
                            if (behind != null && behind.role().isSlabRole()
                                    && (behind.slabType() == null || behind.slabType() == SlabType.BOTTOM)) {
                                errors.add("Sunken bottom slab behind roof stair " + pe.role()
                                        + " at (" + x + "," + y + "," + z + ") (cells=" + reqCells + ")");
                            }
                        }
                    }
                }
            }
        }

        // 3D 6-connectivity of all non-empty blocks to ground layer (minY)
        Set<BlockPos> grounded = new HashSet<>();
        Queue<BlockPos> connQueue = new ArrayDeque<>();
        for (BlockPos p : solidPositions) {
            if (p.getY() == minY) {
                grounded.add(p);
                connQueue.add(p);
            }
        }
        while (!connQueue.isEmpty()) {
            BlockPos cur = connQueue.poll();
            for (Direction dir : Direction.values()) {
                BlockPos nb = cur.relative(dir);
                if (solidPositions.contains(nb) && grounded.add(nb)) {
                    connQueue.add(nb);
                }
            }
        }
        if (grounded.size() < solidPositions.size()) {
            for (BlockPos p : solidPositions) {
                if (!grounded.contains(p)) {
                    errors.add("Floating disconnected block at " + p + " (cells=" + reqCells + ")");
                    break;
                }
            }
        }

        // 2x2x2 sub-voxel 3D flood fill from outside air: no interior/attic EMPTY tile (y>=0, z>=2) may leak outside
        int svX = (w + 2) * 2;
        int svY = (maxY - minY + 4) * 2;
        int svZ = (d + 2) * 2;
        int yOff = (minY - 1) * 2;
        int totalSv = svX * svY * svZ;
        boolean[] blocked = new boolean[totalSv];
        for (JailTemplate.Layer layer : tpl.layers()) {
            int y = layer.y();
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
                    if (pe == null) continue;
                    int mask = subVoxelOccupancyMask(pe);
                    if (mask == 0) continue;
                    int bx = (x + 1) * 2;
                    int by = y * 2 - yOff;
                    int bz = (z + 1) * 2;
                    for (int sy = 0; sy < 2; sy++) {
                        for (int sz = 0; sz < 2; sz++) {
                            for (int sx = 0; sx < 2; sx++) {
                                if ((mask & (1 << (sy * 4 + sz * 2 + sx))) != 0) {
                                    blocked[((by + sy) * svZ + (bz + sz)) * svX + (bx + sx)] = true;
                                }
                            }
                        }
                    }
                }
            }
        }

        boolean[] outside = new boolean[totalSv];
        int[] queue = new int[totalSv];
        int head = 0, tail = 0;
        int startIdx = ((svY - 1) * svZ) * svX;
        if (!blocked[startIdx]) {
            outside[startIdx] = true;
            queue[tail++] = startIdx;
        }
        while (head < tail) {
            int idx = queue[head++];
            int vx = idx % svX;
            int tmp = idx / svX;
            int vz = tmp % svZ;
            int vy = tmp / svZ;
            if (vx > 0) {
                int n = idx - 1;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
            if (vx + 1 < svX) {
                int n = idx + 1;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
            if (vz > 0) {
                int n = idx - svX;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
            if (vz + 1 < svZ) {
                int n = idx + svX;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
            if (vy > 0) {
                int n = idx - svX * svZ;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
            if (vy + 1 < svY) {
                int n = idx + svX * svZ;
                if (!blocked[n] && !outside[n]) { outside[n] = true; queue[tail++] = n; }
            }
        }

        int leakCount = 0;
        BlockPos firstLeak = null;
        for (JailTemplate.Layer layer : tpl.layers()) {
            int y = layer.y();
            if (y < 0) continue;
            for (int z = 2; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
                    if (pe == null || pe.role() != JailTemplate.Role.EMPTY) continue;
                    int bx = (x + 1) * 2;
                    int by = y * 2 - yOff;
                    int bz = (z + 1) * 2;
                    boolean leaked = false;
                    for (int sy = 0; sy < 2 && !leaked; sy++) {
                        for (int sz = 0; sz < 2 && !leaked; sz++) {
                            for (int sx = 0; sx < 2; sx++) {
                                if (outside[((by + sy) * svZ + (bz + sz)) * svX + (bx + sx)]) {
                                    leaked = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (leaked) {
                        leakCount++;
                        if (firstLeak == null) {
                            firstLeak = new BlockPos(x, y, z);
                        }
                    }
                }
            }
        }
        if (leakCount > 0) {
            errors.add("Roof/wall envelope leak reaches " + leakCount + " interior tile(s) (first at "
                    + firstLeak + ", cells=" + reqCells + ")");
        }
    }

    private static boolean isRoofStairRole(JailTemplate.Role role) {
        return role == JailTemplate.Role.ROOF_STAIRS_NORTH
                || role == JailTemplate.Role.ROOF_STAIRS_SOUTH
                || role == JailTemplate.Role.ROOF_STAIRS_EAST
                || role == JailTemplate.Role.ROOF_STAIRS_WEST;
    }

    private static boolean isNonEmpty(JailTemplate tpl, int reqCells, int x, int y, int z) {
        JailTemplate.PaletteEntry pe = tpl.entryAt(reqCells, x, y, z);
        return pe != null && pe.role() != JailTemplate.Role.EMPTY;
    }

    /** 8-bit occupancy mask over (sy in 0..1, sz in 0..1, sx in 0..1) for sub-voxel envelope leak testing. */
    private static int subVoxelOccupancyMask(JailTemplate.PaletteEntry pe) {
        JailTemplate.Role role = pe.role();
        if (role == JailTemplate.Role.EMPTY || role == JailTemplate.Role.LANTERN || role == JailTemplate.Role.PATH_BLOCK) {
            return 0;
        }
        if (role.isSlabRole()) {
            if (pe.slabType() == SlabType.DOUBLE) return 0xFF;
            if (pe.slabType() == SlabType.TOP) return 0xF0;
            return 0x0F;
        }
        if (role.isStairRole()) {
            Direction facing = pe.facing() != null && pe.facing().getAxis().isHorizontal()
                    ? pe.facing()
                    : JailTemplate.defaultLocalFacing(role);
            if (facing == null) facing = Direction.NORTH;
            boolean top = pe.stairHalf() == Half.TOP;
            int baseSy = top ? 1 : 0;
            int stepSy = 1 - baseSy;
            int mask = baseSy == 0 ? 0x0F : 0xF0;
            int stepShift = stepSy * 4;
            mask |= switch (facing) {
                case NORTH -> 0b0011 << stepShift; // sz=0, sx=0..1
                case SOUTH -> 0b1100 << stepShift; // sz=1, sx=0..1
                case WEST -> 0b0101 << stepShift;  // sx=0, sz=0..1
                case EAST -> 0b1010 << stepShift;  // sx=1, sz=0..1
                default -> 0;
            };
            return mask;
        }
        return 0xFF;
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
