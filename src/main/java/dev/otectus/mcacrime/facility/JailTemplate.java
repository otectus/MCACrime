package dev.otectus.mcacrime.facility;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Editable data-driven village jail template with separate metadata for entrance, release point, approach path,
 * guard desk, support anchors and independently reservable cells (0.9.7).
 *
 * <p>Canonical coordinates place the front facade at {@code z = 0}, with outward entrance facing {@link Direction#NORTH}
 * ({@code -Z}) and inward depth running along {@code +Z}. Width runs {@code 0 .. width-1} along {@code +X}.
 */
public record JailTemplate(
        ResourceLocation id,
        String style,
        Size size,
        SettlementRecord.ElevationMode elevationMode,
        int width,
        int depth,
        int minY,
        int maxY,
        int maxSupportDrop,
        BlockPos entranceDoor,
        BlockPos releasePoint,
        List<BlockPos> approachPath,
        @Nullable BlockPos guardDesk,
        List<CellSpec> cells,
        Map<Character, PaletteEntry> palette,
        List<Layer> layers) {

    public enum Size {
        STANDARD, COMPACT;

        public static Size parse(String raw) {
            return "compact".equalsIgnoreCase(raw) ? COMPACT : STANDARD;
        }
    }

    /** Semantic role of a template cell before palette theming. */
    public enum Role {
        EMPTY,
        SUPPORT_PILLAR,
        FOUNDATION,
        FLOOR_EXTERIOR,
        FLOOR_CELL,
        WALL_PRIMARY,
        WALL_ACCENT,
        WALL_CELL,
        PILLAR,
        ROOF_PRIMARY,
        ROOF_SLAB,
        ROOF_STAIRS_NORTH,
        ROOF_STAIRS_SOUTH,
        ROOF_STAIRS_EAST,
        ROOF_STAIRS_WEST,
        PORCH_FENCE,
        PORCH_STAIRS,
        DESK_BLOCK,
        SEAT_STAIRS,
        LANTERN,
        LAMP,
        BARS_EXTERIOR,
        BARS_INTERIOR,
        BARS_GAP,
        GLASS_SHUTTER,
        ENTRANCE_DOOR,
        CELL_DOOR,
        BUNK_NORTH,
        BUNK_SOUTH,
        BUNK_EAST,
        BUNK_WEST,
        PATH_BLOCK;

        public static Role parse(String raw) {
            for (Role r : values()) {
                if (r.name().equalsIgnoreCase(raw)) {
                    return r;
                }
            }
            return WALL_PRIMARY;
        }

        public boolean isPassableAir() {
            return this == EMPTY;
        }

        public boolean isSolidStructural() {
            return this != EMPTY && this != LANTERN && this != ENTRANCE_DOOR && this != CELL_DOOR
                    && this != BUNK_NORTH && this != BUNK_SOUTH && this != BUNK_EAST && this != BUNK_WEST
                    && this != PATH_BLOCK;
        }

        public boolean isInteriorBar() {
            return this == BARS_INTERIOR || this == BARS_GAP;
        }
    }

    public record PaletteEntry(char symbol, Role role, @Nullable String explicitBlockId) {
    }

    public record CellSpec(
            int index,
            BlockPos doorLower,
            DoorHingeSide hinge,
            Direction doorFacing,
            BlockPos stand,
            BlockPos bunkFoot,
            Direction bunkFacing,
            BlockPos min,
            BlockPos max) {
    }

    public record Layer(int y, List<String> rows) {
    }

    /** Which wall side a bunk's mounting chains attach to (clockwise of {@code bunkFacing}). */
    public static Direction bunkWallSide(Direction bunkFacing) {
        Direction horizontal = bunkFacing == null || bunkFacing.getAxis().isVertical()
                ? Direction.NORTH : bunkFacing;
        return horizontal.getClockWise();
    }

    /** Rotation step count clockwise around Y from canonical NORTH (-Z outward). */
    public static int cwSteps(Direction outwardFacing) {
        return switch (outwardFacing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    public static Rotation rotationFor(Direction outwardFacing) {
        return switch (cwSteps(outwardFacing)) {
            case 1 -> Rotation.CLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    public static Direction rotateDir(Direction localDir, Direction outwardFacing) {
        Direction d = localDir;
        int steps = cwSteps(outwardFacing);
        for (int i = 0; i < steps; i++) {
            d = d.getClockWise();
        }
        return d;
    }

    /** Transforms canonical local coordinates into world coordinates relative to {@code origin}. */
    public BlockPos transform(BlockPos local, BlockPos origin, Direction outwardFacing) {
        return transform(local.getX(), local.getY(), local.getZ(), origin, outwardFacing);
    }

    public BlockPos transform(int lx, int ly, int lz, BlockPos origin, Direction outwardFacing) {
        int wx;
        int wz;
        switch (cwSteps(outwardFacing)) {
            case 1 -> { // EAST
                wx = depth - 1 - lz;
                wz = lx;
            }
            case 2 -> { // SOUTH
                wx = width - 1 - lx;
                wz = depth - 1 - lz;
            }
            case 3 -> { // WEST
                wx = lz;
                wz = width - 1 - lx;
            }
            default -> { // NORTH
                wx = lx;
                wz = lz;
            }
        }
        return origin.offset(wx, ly, wz);
    }

    public int worldSpanX(Direction outwardFacing) {
        return cwSteps(outwardFacing) % 2 == 0 ? width : depth;
    }

    public int worldSpanZ(Direction outwardFacing) {
        return cwSteps(outwardFacing) % 2 == 0 ? depth : width;
    }

    public BlockPos worldMin(BlockPos origin, Direction outwardFacing) {
        return origin.offset(0, minY, 0);
    }

    public BlockPos worldMax(BlockPos origin, Direction outwardFacing) {
        return origin.offset(worldSpanX(outwardFacing) - 1, maxY, worldSpanZ(outwardFacing) - 1);
    }

    @Nullable
    public Role roleAt(int lx, int ly, int lz) {
        for (Layer layer : layers) {
            if (layer.y() != ly) {
                continue;
            }
            if (lz < 0 || lz >= layer.rows().size()) {
                return null;
            }
            String row = layer.rows().get(lz);
            if (lx < 0 || lx >= row.length()) {
                return null;
            }
            char c = row.charAt(lx);
            PaletteEntry entry = palette.get(c);
            return entry != null ? entry.role() : Role.EMPTY;
        }
        return null;
    }

    public record PlacedBlock(BlockPos local, Role role, @Nullable Direction localFacing,
                              @Nullable DoubleBlockHalf doorHalf, @Nullable DoorHingeSide doorHinge,
                              @Nullable BedPart bedPart, @Nullable String explicitBlockId) {
    }

    /** Expands layered template + doors/bunks in clean build order respecting {@code requestedCells}. */
    public List<PlacedBlock> expand(int requestedCells) {
        int cellLimit = Math.max(1, Math.min(requestedCells, cells.size()));
        List<CellSpec> disabledCells = cells.size() > cellLimit
                ? cells.subList(cellLimit, cells.size())
                : List.of();
        List<PlacedBlock> out = new ArrayList<>();
        // First pass: base structural blocks bottom-up (skip upper halves of doors and bunk parts placed via spec)
        for (Layer layer : layers) {
            int y = layer.y();
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c == ' ') continue;
                    PaletteEntry pe = palette.get(c);
                    if (pe == null) continue;
                    Role role = pe.role();
                    BlockPos pos = new BlockPos(x, y, z);

                    // If a higher cell is disabled because permanentCellsPerJail==1, convert its door/bunk cleanly.
                    if (isDisabledCellFitting(pos, role, disabledCells)) {
                        role = switch (role) {
                            case CELL_DOOR -> Role.WALL_CELL;
                            case BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> Role.EMPTY;
                            default -> role;
                        };
                    }

                    switch (role) {
                        case ENTRANCE_DOOR -> {
                            // Placed explicitly in door pass
                        }
                        case CELL_DOOR -> {
                            // Placed explicitly in door pass
                        }
                        case BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> {
                            // Placed explicitly via cell spec
                        }
                        default -> out.add(new PlacedBlock(pos, role, defaultLocalFacing(role),
                                null, null, null, pe.explicitBlockId()));
                    }
                }
            }
        }
        // Second pass: entrance door (lower + upper)
        out.add(new PlacedBlock(entranceDoor, Role.ENTRANCE_DOOR, Direction.NORTH,
                DoubleBlockHalf.LOWER, DoorHingeSide.LEFT, null, null));
        out.add(new PlacedBlock(entranceDoor.above(), Role.ENTRANCE_DOOR, Direction.NORTH,
                DoubleBlockHalf.UPPER, DoorHingeSide.LEFT, null, null));
        // Active cell doors (lower + upper) and bunks (foot + head)
        for (int i = 0; i < cellLimit; i++) {
            CellSpec cell = cells.get(i);
            out.add(new PlacedBlock(cell.doorLower(), Role.CELL_DOOR, cell.doorFacing(),
                    DoubleBlockHalf.LOWER, cell.hinge(), null, null));
            out.add(new PlacedBlock(cell.doorLower().above(), Role.CELL_DOOR, cell.doorFacing(),
                    DoubleBlockHalf.UPPER, cell.hinge(), null, null));
            Role bunkRole = switch (cell.bunkFacing()) {
                case NORTH -> Role.BUNK_NORTH;
                case SOUTH -> Role.BUNK_SOUTH;
                case EAST -> Role.BUNK_EAST;
                default -> Role.BUNK_WEST;
            };
            out.add(new PlacedBlock(cell.bunkFoot(), bunkRole, cell.bunkFacing(),
                    null, null, BedPart.FOOT, null));
            out.add(new PlacedBlock(cell.bunkFoot().relative(cell.bunkFacing()), bunkRole, cell.bunkFacing(),
                    null, null, BedPart.HEAD, null));
        }
        return out;
    }

    private static boolean isDisabledCellFitting(BlockPos pos, Role role, List<CellSpec> disabled) {
        if (disabled.isEmpty()) return false;
        for (CellSpec cell : disabled) {
            if (pos.equals(cell.doorLower()) || pos.equals(cell.doorLower().above())) {
                return true;
            }
            if (pos.equals(cell.bunkFoot()) || pos.equals(cell.bunkFoot().relative(cell.bunkFacing()))) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static Direction defaultLocalFacing(Role role) {
        return switch (role) {
            case ROOF_STAIRS_NORTH, PORCH_STAIRS -> Direction.SOUTH;
            case ROOF_STAIRS_SOUTH -> Direction.NORTH;
            case ROOF_STAIRS_EAST -> Direction.WEST;
            case ROOF_STAIRS_WEST -> Direction.EAST;
            case SEAT_STAIRS -> Direction.NORTH;
            default -> null;
        };
    }

    public static JailTemplate parseJson(ResourceLocation id, JsonObject obj) {
        String style = obj.get("style").getAsString().toLowerCase(Locale.ROOT);
        Size size = obj.has("size") ? Size.parse(obj.get("size").getAsString()) : Size.STANDARD;
        SettlementRecord.ElevationMode elev = obj.has("elevation_mode")
                ? SettlementRecord.ElevationMode.parse(obj.get("elevation_mode").getAsString())
                : SettlementRecord.ElevationMode.SURFACE;
        int width = obj.get("width").getAsInt();
        int depth = obj.get("depth").getAsInt();
        int maxSupportDrop = obj.has("max_support_drop") ? obj.get("max_support_drop").getAsInt() : 4;
        BlockPos entranceDoor = readPos(obj.getAsJsonArray("entrance_door"));
        BlockPos releasePoint = readPos(obj.getAsJsonArray("release_point"));
        List<BlockPos> approach = new ArrayList<>();
        if (obj.has("approach_path") && obj.get("approach_path").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("approach_path")) {
                approach.add(readPos(el.getAsJsonArray()));
            }
        }
        BlockPos guardDesk = obj.has("guard_desk") && obj.get("guard_desk").isJsonArray()
                ? readPos(obj.getAsJsonArray("guard_desk"))
                : null;

        List<CellSpec> cells = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray("cells")) {
            JsonObject co = el.getAsJsonObject();
            int index = co.has("index") ? co.get("index").getAsInt() : cells.size();
            BlockPos doorLower = readPos(co.getAsJsonArray("door"));
            DoorHingeSide hinge = co.has("hinge") && "right".equalsIgnoreCase(co.get("hinge").getAsString())
                    ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
            Direction doorFacing = co.has("door_facing")
                    ? parseDir(co.get("door_facing").getAsString(), Direction.NORTH)
                    : Direction.NORTH;
            BlockPos stand = readPos(co.getAsJsonArray("stand"));
            BlockPos bunkFoot = readPos(co.getAsJsonArray("bunk_foot"));
            Direction bunkFacing = co.has("bunk_facing")
                    ? parseDir(co.get("bunk_facing").getAsString(), Direction.EAST)
                    : Direction.EAST;
            BlockPos min = readPos(co.getAsJsonArray("min"));
            BlockPos max = readPos(co.getAsJsonArray("max"));
            cells.add(new CellSpec(index, doorLower, hinge, doorFacing, stand, bunkFoot, bunkFacing, min, max));
        }

        Map<Character, PaletteEntry> palette = new LinkedHashMap<>();
        JsonObject palObj = obj.getAsJsonObject("palette");
        for (Map.Entry<String, JsonElement> e : palObj.entrySet()) {
            if (e.getKey().length() != 1) continue;
            char sym = e.getKey().charAt(0);
            if (e.getValue().isJsonPrimitive()) {
                palette.put(sym, new PaletteEntry(sym, Role.parse(e.getValue().getAsString()), null));
            } else if (e.getValue().isJsonObject()) {
                JsonObject po = e.getValue().getAsJsonObject();
                Role role = Role.parse(po.get("role").getAsString());
                String block = po.has("block") ? po.get("block").getAsString() : null;
                palette.put(sym, new PaletteEntry(sym, role, block));
            }
        }

        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        List<Layer> layers = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray("layers")) {
            JsonObject lo = el.getAsJsonObject();
            int y = lo.get("y").getAsInt();
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
            List<String> rows = new ArrayList<>();
            for (JsonElement r : lo.getAsJsonArray("rows")) {
                rows.add(r.getAsString());
            }
            layers.add(new Layer(y, List.copyOf(rows)));
        }
        return new JailTemplate(id, style, size, elev, width, depth, minY, maxY, maxSupportDrop,
                entranceDoor, releasePoint, List.copyOf(approach), guardDesk, List.copyOf(cells),
                Map.copyOf(palette), List.copyOf(layers));
    }

    private static BlockPos readPos(JsonArray arr) {
        return new BlockPos(arr.get(0).getAsInt(), arr.get(1).getAsInt(), arr.get(2).getAsInt());
    }

    private static Direction parseDir(String s, Direction fallback) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (d.getName().equalsIgnoreCase(s)) {
                return d;
            }
        }
        return fallback;
    }
}
