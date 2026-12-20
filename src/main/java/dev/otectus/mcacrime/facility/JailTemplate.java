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
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Editable data-driven village jail template with separate metadata for entrance, release point, approach path,
 * Warden's Desk, support anchors, one-cell archive conversion layers and independently reservable cells (0.9.7;
 * multi-floor architectural overhaul in 1.0.1).
 *
 * <p>Canonical coordinates place the front facade toward {@code -Z}, with outward entrance facing
 * {@link Direction#NORTH} ({@code -Z}) and inward depth running along {@code +Z}. Width runs {@code 0 .. width-1}
 * along {@code +X}.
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
        Direction guardDeskFacing,
        List<CellSpec> cells,
        Map<Character, PaletteEntry> palette,
        List<Layer> layers,
        List<Layer> oneCellLayers) {

    private static final Set<String> ALLOWED_PALETTE_KEYS = Set.of(
            "role", "block", "facing", "half", "slab", "axis", "hanging", "open");

    /** Backward-compatible 16-arg constructor for existing callers and tests. */
    public JailTemplate(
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
        this(id, style, size, elevationMode, width, depth, minY, maxY, maxSupportDrop, entranceDoor, releasePoint,
                approachPath, guardDesk, Direction.WEST, cells, palette, layers, List.of());
    }

    public enum Size {
        STANDARD, COMPACT;

        public static Size parse(String raw) {
            if ("compact".equalsIgnoreCase(raw)) {
                return COMPACT;
            }
            if ("standard".equalsIgnoreCase(raw)) {
                return STANDARD;
            }
            throw new IllegalArgumentException("Unknown template size '" + raw + "' (expected standard or compact)");
        }
    }

    /** Semantic role of a template cell before palette theming. */
    public enum Role {
        EMPTY,
        SUPPORT_PILLAR,
        FOUNDATION,
        FLOOR_EXTERIOR,
        FLOOR_UPPER,
        FLOOR_CELL,
        WALL_PRIMARY,
        WALL_UPPER,
        WALL_ACCENT,
        WALL_CELL,
        CHISELED_CELL,
        REINFORCED_SLAB,
        REINFORCED_STAIRS,
        PILLAR,
        ROOF_PRIMARY,
        ROOF_SLAB,
        ROOF_STAIRS_NORTH,
        ROOF_STAIRS_SOUTH,
        ROOF_STAIRS_EAST,
        ROOF_STAIRS_WEST,
        STAIR_NORTH,
        STAIR_SOUTH,
        STAIR_EAST,
        STAIR_WEST,
        TRIM_STAIRS,
        TRIM_SLAB,
        PORCH_FENCE,
        RAIL_FENCE,
        PORCH_STAIRS,
        WARDENS_DESK,
        DESK_BLOCK,
        BOOKSHELF,
        SEAT_STAIRS,
        LANTERN,
        LAMP,
        BARS_EXTERIOR,
        BARS_INTERIOR,
        BARS_GAP,
        GLASS_SHUTTER,
        WINDOW_PANE,
        TRAPDOOR_TRIM,
        ENTRANCE_DOOR,
        CELL_DOOR,
        BUNK_NORTH,
        BUNK_SOUTH,
        BUNK_EAST,
        BUNK_WEST,
        PATH_BLOCK;

        public static Role parseStrict(String raw) {
            if (raw != null) {
                for (Role r : values()) {
                    if (r.name().equalsIgnoreCase(raw.trim())) {
                        return r;
                    }
                }
            }
            throw new IllegalArgumentException("Unknown template role '" + raw + "'");
        }

        public static Role parse(String raw) {
            return parseStrict(raw);
        }

        public boolean isPassableAir() {
            return this == EMPTY;
        }

        public boolean isWalkableStair() {
            return this == STAIR_NORTH || this == STAIR_SOUTH || this == STAIR_EAST || this == STAIR_WEST;
        }

        public boolean isStairRole() {
            return isWalkableStair()
                    || this == ROOF_STAIRS_NORTH || this == ROOF_STAIRS_SOUTH
                    || this == ROOF_STAIRS_EAST || this == ROOF_STAIRS_WEST
                    || this == PORCH_STAIRS || this == SEAT_STAIRS
                    || this == TRIM_STAIRS || this == REINFORCED_STAIRS;
        }

        public boolean isSlabRole() {
            return this == ROOF_SLAB || this == TRIM_SLAB || this == REINFORCED_SLAB;
        }

        /** True only for full, solid, secure block volumes suitable for cell floors, ceilings and bunk walls. */
        public boolean isFullSolidBlock() {
            return switch (this) {
                case SUPPORT_PILLAR, FOUNDATION, FLOOR_EXTERIOR, FLOOR_UPPER, FLOOR_CELL,
                     WALL_PRIMARY, WALL_UPPER, WALL_ACCENT, WALL_CELL, CHISELED_CELL,
                     PILLAR, ROOF_PRIMARY, LAMP, BOOKSHELF, WARDENS_DESK, DESK_BLOCK -> true;
                default -> false;
            };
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

    public record PaletteEntry(
            char symbol,
            Role role,
            @Nullable String explicitBlockId,
            @Nullable Direction facing,
            @Nullable Half stairHalf,
            @Nullable SlabType slabType,
            @Nullable Direction.Axis axis,
            @Nullable Boolean hanging,
            @Nullable Boolean open) {

        public PaletteEntry(char symbol, Role role, @Nullable String explicitBlockId) {
            this(symbol, role, explicitBlockId, null, null, null, null, null, null);
        }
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
        if (localDir == null || localDir.getAxis().isVertical()) {
            return localDir;
        }
        Direction d = localDir;
        int steps = cwSteps(outwardFacing);
        for (int i = 0; i < steps; i++) {
            d = d.getClockWise();
        }
        return d;
    }

    public static Direction.Axis rotateAxis(Direction.Axis localAxis, Direction outwardFacing) {
        if (localAxis == null || localAxis == Direction.Axis.Y || cwSteps(outwardFacing) % 2 == 0) {
            return localAxis;
        }
        return localAxis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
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

    /** Full build/protection envelope covering the template box, public release landing, and approach path. */
    public BlockPos worldProtectionMin(BlockPos origin, Direction outwardFacing) {
        BlockPos min = worldMin(origin, outwardFacing);
        BlockPos rel = transform(releasePoint, origin, outwardFacing);
        int x = Math.min(min.getX(), rel.getX());
        int y = Math.min(min.getY(), rel.getY());
        int z = Math.min(min.getZ(), rel.getZ());
        for (BlockPos ap : approachPath) {
            BlockPos w = transform(ap, origin, outwardFacing);
            x = Math.min(x, w.getX());
            y = Math.min(y, w.getY());
            z = Math.min(z, w.getZ());
        }
        return new BlockPos(x, y, z);
    }

    /** Full build/protection envelope covering the template box, public release landing headroom, and approach path. */
    public BlockPos worldProtectionMax(BlockPos origin, Direction outwardFacing) {
        BlockPos max = worldMax(origin, outwardFacing);
        BlockPos rel = transform(releasePoint, origin, outwardFacing);
        int x = Math.max(max.getX(), rel.getX());
        int y = Math.max(max.getY(), rel.getY() + 1);
        int z = Math.max(max.getZ(), rel.getZ());
        for (BlockPos ap : approachPath) {
            BlockPos w = transform(ap, origin, outwardFacing);
            x = Math.max(x, w.getX());
            y = Math.max(y, w.getY());
            z = Math.max(z, w.getZ());
        }
        return new BlockPos(x, y, z);
    }

    public BlockPos worldOperationalMin(BlockPos origin, Direction outwardFacing) {
        BlockPos a = transform(JailTemplateValidator.operationalLocalMin(this), origin, outwardFacing);
        BlockPos b = transform(JailTemplateValidator.operationalLocalMax(this), origin, outwardFacing);
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
    }

    public BlockPos worldOperationalMax(BlockPos origin, Direction outwardFacing) {
        BlockPos a = transform(JailTemplateValidator.operationalLocalMin(this), origin, outwardFacing);
        BlockPos b = transform(JailTemplateValidator.operationalLocalMax(this), origin, outwardFacing);
        return new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
    }

    @Nullable
    public Role roleAt(int lx, int ly, int lz) {
        PaletteEntry pe = entryAt(cells.size(), lx, ly, lz);
        return pe != null ? pe.role() : null;
    }

    @Nullable
    public Role roleAt(int requestedCells, int lx, int ly, int lz) {
        PaletteEntry pe = entryAt(requestedCells, lx, ly, lz);
        return pe != null ? pe.role() : null;
    }

    @Nullable
    public PaletteEntry entryAt(int requestedCells, int lx, int ly, int lz) {
        int cellLimit = Math.max(1, Math.min(requestedCells, cells.size()));
        if (cellLimit == 1 && !oneCellLayers.isEmpty()) {
            for (Layer over : oneCellLayers) {
                if (over.y() != ly || lz < 0 || lz >= over.rows().size()) {
                    continue;
                }
                String row = over.rows().get(lz);
                if (lx >= 0 && lx < row.length()) {
                    char c = row.charAt(lx);
                    if (c != ' ') {
                        return palette.get(c);
                    }
                }
            }
        }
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
            if (c == ' ') {
                return null;
            }
            PaletteEntry entry = palette.get(c);
            if (entry == null) {
                return null;
            }
            if (cellLimit < cells.size()) {
                List<CellSpec> disabled = cells.subList(cellLimit, cells.size());
                BlockPos pos = new BlockPos(lx, ly, lz);
                if (isDisabledCellFitting(pos, entry.role(), disabled)) {
                    Role converted = switch (entry.role()) {
                        case CELL_DOOR, BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> Role.EMPTY;
                        default -> entry.role();
                    };
                    return new PaletteEntry(entry.symbol(), converted, null);
                }
            }
            return entry;
        }
        return null;
    }

    public record PlacedBlock(
            BlockPos local,
            Role role,
            @Nullable Direction localFacing,
            @Nullable DoubleBlockHalf doorHalf,
            @Nullable DoorHingeSide doorHinge,
            @Nullable BedPart bedPart,
            @Nullable String explicitBlockId,
            @Nullable Half stairHalf,
            @Nullable SlabType slabType,
            @Nullable Direction.Axis axis,
            @Nullable Boolean hanging,
            @Nullable Boolean open) {

        public PlacedBlock(BlockPos local, Role role, @Nullable Direction localFacing,
                           @Nullable DoubleBlockHalf doorHalf, @Nullable DoorHingeSide doorHinge,
                           @Nullable BedPart bedPart, @Nullable String explicitBlockId) {
            this(local, role, localFacing, doorHalf, doorHinge, bedPart, explicitBlockId,
                    null, null, null, null, null);
        }
    }

    /** Expands layered template + doors/bunks in clean build order respecting {@code requestedCells}. */
    public List<PlacedBlock> expand(int requestedCells) {
        int cellLimit = Math.max(1, Math.min(requestedCells, cells.size()));
        List<CellSpec> disabledCells = cells.size() > cellLimit
                ? cells.subList(cellLimit, cells.size())
                : List.of();
        List<PlacedBlock> out = new ArrayList<>();

        // First pass: base structural blocks bottom-up (applying one-cell archive conversion when cellLimit == 1)
        for (Layer layer : layers) {
            int y = layer.y();
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                for (int x = 0; x < row.length(); x++) {
                    char c = charAtWithOneCellOverlay(layer, x, z, cellLimit == 1);
                    if (c == ' ') {
                        continue;
                    }
                    PaletteEntry pe = palette.get(c);
                    if (pe == null) {
                        continue;
                    }
                    Role role = pe.role();
                    String explicitBlock = pe.explicitBlockId();
                    BlockPos pos = new BlockPos(x, y, z);

                    // Fallback for templates without explicit one_cell_layers: open disabled cell doorway & remove bunk
                    if (oneCellLayers.isEmpty() && isDisabledCellFitting(pos, role, disabledCells)) {
                        role = switch (role) {
                            case CELL_DOOR, BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> Role.EMPTY;
                            default -> role;
                        };
                        explicitBlock = null;
                    }

                    // Upgrade DESK_BLOCK at guardDesk to actual WARDENS_DESK with configured facing
                    Direction localFacing = pe.facing() != null ? pe.facing() : defaultLocalFacing(role);
                    if (guardDesk != null && pos.equals(guardDesk)
                            && (role == Role.DESK_BLOCK || role == Role.WARDENS_DESK)) {
                        role = Role.WARDENS_DESK;
                        localFacing = pe.facing() != null ? pe.facing() : guardDeskFacing;
                    }

                    switch (role) {
                        case ENTRANCE_DOOR, CELL_DOOR, BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> {
                            // Placed explicitly in door/bunk pass
                        }
                        default -> out.add(new PlacedBlock(pos, role, localFacing, null, null, null,
                                explicitBlock, pe.stairHalf(), pe.slabType(), pe.axis(), pe.hanging(), pe.open()));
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

    private char charAtWithOneCellOverlay(Layer baseLayer, int x, int z, boolean applyOneCell) {
        if (applyOneCell && !oneCellLayers.isEmpty()) {
            for (Layer over : oneCellLayers) {
                if (over.y() == baseLayer.y() && z < over.rows().size()) {
                    String orow = over.rows().get(z);
                    if (x < orow.length() && orow.charAt(x) != ' ') {
                        return orow.charAt(x);
                    }
                }
            }
        }
        return baseLayer.rows().get(z).charAt(x);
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
    public static Direction defaultLocalFacing(Role role) {
        return switch (role) {
            case STAIR_NORTH -> Direction.NORTH;
            case STAIR_SOUTH -> Direction.SOUTH;
            case STAIR_EAST -> Direction.EAST;
            case STAIR_WEST -> Direction.WEST;
            case ROOF_STAIRS_NORTH, PORCH_STAIRS -> Direction.SOUTH;
            case ROOF_STAIRS_SOUTH -> Direction.NORTH;
            case ROOF_STAIRS_EAST -> Direction.WEST;
            case ROOF_STAIRS_WEST -> Direction.EAST;
            case SEAT_STAIRS -> Direction.NORTH;
            case WARDENS_DESK -> Direction.WEST;
            default -> null;
        };
    }

    public static JailTemplate parseJson(ResourceLocation id, JsonObject obj) {
        if (!obj.has("style") || !obj.has("width") || !obj.has("depth")
                || !obj.has("entrance_door") || !obj.has("release_point")
                || !obj.has("cells") || !obj.has("palette") || !obj.has("layers")) {
            throw new IllegalArgumentException("Template " + id + " is missing required top-level fields");
        }
        String style = obj.get("style").getAsString().toLowerCase(Locale.ROOT);
        Size size = obj.has("size") ? Size.parse(obj.get("size").getAsString()) : Size.STANDARD;
        SettlementRecord.ElevationMode elev = obj.has("elevation_mode")
                ? parseElevationStrict(id, obj.get("elevation_mode").getAsString())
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
        Direction guardDeskFacing = obj.has("guard_desk_facing")
                ? parseHorizontalDirStrict(id, "guard_desk_facing", obj.get("guard_desk_facing").getAsString())
                : Direction.WEST;

        List<CellSpec> cells = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray("cells")) {
            JsonObject co = el.getAsJsonObject();
            int index = co.has("index") ? co.get("index").getAsInt() : cells.size();
            BlockPos doorLower = readPos(co.getAsJsonArray("door"));
            DoorHingeSide hinge = co.has("hinge")
                    ? parseHingeStrict(id, co.get("hinge").getAsString())
                    : DoorHingeSide.LEFT;
            Direction doorFacing = co.has("door_facing")
                    ? parseHorizontalDirStrict(id, "door_facing", co.get("door_facing").getAsString())
                    : Direction.NORTH;
            BlockPos stand = readPos(co.getAsJsonArray("stand"));
            BlockPos bunkFoot = readPos(co.getAsJsonArray("bunk_foot"));
            Direction bunkFacing = co.has("bunk_facing")
                    ? parseHorizontalDirStrict(id, "bunk_facing", co.get("bunk_facing").getAsString())
                    : Direction.EAST;
            BlockPos min = readPos(co.getAsJsonArray("min"));
            BlockPos max = readPos(co.getAsJsonArray("max"));
            cells.add(new CellSpec(index, doorLower, hinge, doorFacing, stand, bunkFoot, bunkFacing, min, max));
        }

        Map<Character, PaletteEntry> palette = new LinkedHashMap<>();
        JsonObject palObj = obj.getAsJsonObject("palette");
        for (Map.Entry<String, JsonElement> e : palObj.entrySet()) {
            if (e.getKey().length() != 1 || " ".equals(e.getKey())) {
                throw new IllegalArgumentException("Template " + id + " has invalid palette symbol key '"
                        + e.getKey() + "'");
            }
            char sym = e.getKey().charAt(0);
            if (e.getValue().isJsonPrimitive()) {
                Role role = Role.parseStrict(e.getValue().getAsString());
                palette.put(sym, new PaletteEntry(sym, role, null));
            } else if (e.getValue().isJsonObject()) {
                JsonObject po = e.getValue().getAsJsonObject();
                for (String key : po.keySet()) {
                    if (!ALLOWED_PALETTE_KEYS.contains(key)) {
                        throw new IllegalArgumentException("Template " + id + " palette '" + sym
                                + "' contains unknown property '" + key + "'");
                    }
                }
                if (!po.has("role")) {
                    throw new IllegalArgumentException("Template " + id + " palette '" + sym + "' lacks 'role'");
                }
                Role role = Role.parseStrict(po.get("role").getAsString());
                String block = po.has("block") && !po.get("block").isJsonNull()
                        ? po.get("block").getAsString().trim() : null;
                if (block != null) {
                    validateExplicitBlockId(id, sym, role, block);
                }
                Direction facing = po.has("facing") && !po.get("facing").isJsonNull()
                        ? parseAnyDirStrict(id, sym, po.get("facing").getAsString()) : null;
                Half stairHalf = po.has("half") && !po.get("half").isJsonNull()
                        ? parseHalfStrict(id, sym, po.get("half").getAsString()) : null;
                SlabType slabType = po.has("slab") && !po.get("slab").isJsonNull()
                        ? parseSlabStrict(id, sym, po.get("slab").getAsString()) : null;
                Direction.Axis axis = po.has("axis") && !po.get("axis").isJsonNull()
                        ? parseAxisStrict(id, sym, po.get("axis").getAsString()) : null;
                Boolean hanging = po.has("hanging") && !po.get("hanging").isJsonNull()
                        ? po.get("hanging").getAsBoolean() : null;
                Boolean open = po.has("open") && !po.get("open").isJsonNull()
                        ? po.get("open").getAsBoolean() : null;
                validatePropertyCombination(id, sym, role, facing, stairHalf, slabType, axis);
                palette.put(sym, new PaletteEntry(sym, role, block, facing, stairHalf, slabType, axis, hanging, open));
            } else {
                throw new IllegalArgumentException("Template " + id + " palette '" + sym + "' must be string or object");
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

        List<Layer> oneCellLayers = new ArrayList<>();
        if (obj.has("one_cell_layers") && obj.get("one_cell_layers").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("one_cell_layers")) {
                JsonObject lo = el.getAsJsonObject();
                int y = lo.get("y").getAsInt();
                List<String> rows = new ArrayList<>();
                for (JsonElement r : lo.getAsJsonArray("rows")) {
                    rows.add(r.getAsString());
                }
                oneCellLayers.add(new Layer(y, List.copyOf(rows)));
            }
        }

        return new JailTemplate(id, style, size, elev, width, depth, minY, maxY, maxSupportDrop,
                entranceDoor, releasePoint, List.copyOf(approach), guardDesk, guardDeskFacing,
                List.copyOf(cells), Map.copyOf(palette), List.copyOf(layers), List.copyOf(oneCellLayers));
    }

    private static void validateExplicitBlockId(ResourceLocation id, char sym, Role role, String block) {
        ResourceLocation rl = ResourceLocation.tryParse(block);
        if (rl == null) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' has malformed block ID '" + block + "'");
        }
        if (!LocalArchitectureSampler.isAllowedNamespace(rl)) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' uses forbidden block namespace '" + block
                    + "' (only 'minecraft' and 'mcacrime' blocks are permitted)");
        }
        if ("minecraft".equals(rl.getNamespace()) && rl.getPath().endsWith("_bed")) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' uses civilian bed '" + block + "'; use mcacrime:bunk via cell specs instead");
        }
        if ("minecraft:air".equals(rl.toString()) && role != Role.EMPTY) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' maps non-EMPTY role " + role + " to minecraft:air");
        }
    }

    private static void validatePropertyCombination(ResourceLocation id, char sym, Role role,
                                                    @Nullable Direction facing, @Nullable Half stairHalf,
                                                    @Nullable SlabType slabType, @Nullable Direction.Axis axis) {
        if (stairHalf != null && slabType != null) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' cannot combine 'half' and 'slab'");
        }
        if (role.isWalkableStair() && stairHalf == Half.TOP) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' cannot set half=top on walkable stair role " + role);
        }
        if (facing != null && facing.getAxis().isVertical()
                && (role.isStairRole() || role == Role.WARDENS_DESK || role == Role.DESK_BLOCK)) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' has vertical facing '" + facing + "' on horizontal role " + role);
        }
        if (slabType != null && role == Role.EMPTY) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' sets slab='" + slabType + "' on EMPTY role");
        }
        if (axis != null && role == Role.EMPTY) {
            throw new IllegalArgumentException("Template " + id + " palette '" + sym
                    + "' sets axis='" + axis + "' on EMPTY role");
        }
    }

    private static SettlementRecord.ElevationMode parseElevationStrict(ResourceLocation id, String raw) {
        for (SettlementRecord.ElevationMode m : SettlementRecord.ElevationMode.values()) {
            if (m.name().equalsIgnoreCase(raw.trim())) {
                return m;
            }
        }
        throw new IllegalArgumentException("Template " + id + " has unknown elevation_mode '" + raw + "'");
    }

    private static DoorHingeSide parseHingeStrict(ResourceLocation id, String raw) {
        if ("left".equalsIgnoreCase(raw.trim())) return DoorHingeSide.LEFT;
        if ("right".equalsIgnoreCase(raw.trim())) return DoorHingeSide.RIGHT;
        throw new IllegalArgumentException("Template " + id + " has invalid door hinge '" + raw + "'");
    }

    private static Direction parseHorizontalDirStrict(ResourceLocation id, String field, String raw) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (d.getName().equalsIgnoreCase(raw.trim())) {
                return d;
            }
        }
        throw new IllegalArgumentException("Template " + id + " field '" + field
                + "' requires horizontal direction, got '" + raw + "'");
    }

    private static Direction parseAnyDirStrict(ResourceLocation id, char sym, String raw) {
        for (Direction d : Direction.values()) {
            if (d.getName().equalsIgnoreCase(raw.trim())) {
                return d;
            }
        }
        throw new IllegalArgumentException("Template " + id + " palette '" + sym
                + "' has invalid facing '" + raw + "'");
    }

    private static Half parseHalfStrict(ResourceLocation id, char sym, String raw) {
        if ("bottom".equalsIgnoreCase(raw.trim())) return Half.BOTTOM;
        if ("top".equalsIgnoreCase(raw.trim())) return Half.TOP;
        throw new IllegalArgumentException("Template " + id + " palette '" + sym
                + "' has invalid half '" + raw + "' (expected top or bottom)");
    }

    private static SlabType parseSlabStrict(ResourceLocation id, char sym, String raw) {
        for (SlabType t : SlabType.values()) {
            if (t.getSerializedName().equalsIgnoreCase(raw.trim()) || t.name().equalsIgnoreCase(raw.trim())) {
                return t;
            }
        }
        throw new IllegalArgumentException("Template " + id + " palette '" + sym
                + "' has invalid slab '" + raw + "' (expected bottom, top or double)");
    }

    private static Direction.Axis parseAxisStrict(ResourceLocation id, char sym, String raw) {
        for (Direction.Axis a : Direction.Axis.values()) {
            if (a.getName().equalsIgnoreCase(raw.trim())) {
                return a;
            }
        }
        throw new IllegalArgumentException("Template " + id + " palette '" + sym
                + "' has invalid axis '" + raw + "' (expected x, y or z)");
    }

    private static BlockPos readPos(JsonArray arr) {
        return new BlockPos(arr.get(0).getAsInt(), arr.get(1).getAsInt(), arr.get(2).getAsInt());
    }
}
