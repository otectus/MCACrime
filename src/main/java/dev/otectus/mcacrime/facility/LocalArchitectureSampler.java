package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matches jail exterior architecture to nearby village buildings first, then settlement style, biome and safe
 * material defaults, while strictly enforcing vanilla ({@code minecraft}) and {@code mcacrime} block namespaces
 * across every generated write (0.9.7; hardened in 1.0.1).
 */
public final class LocalArchitectureSampler {

    public static final Set<String> ALLOWED_NAMESPACES = Set.of("minecraft", McaCrime.MOD_ID);

    public record MaterialPalette(
            String styleId,
            Block foundation,
            Block exteriorFloor,
            Block wallPrimary,
            Block wallUpper,
            Block wallAccent,
            Block pillar,
            Block roofPrimary,
            Block roofSlab,
            Block roofStairs,
            Block porchFence,
            Block porchStairs,
            Block deskBlock,
            Block seatStairs,
            Block lantern,
            Block glassShutter,
            Block entranceDoor,
            Block pathBlock) {

        /** Backward-compatible 17-arg constructor. */
        public MaterialPalette(
                String styleId,
                Block foundation,
                Block exteriorFloor,
                Block wallPrimary,
                Block wallAccent,
                Block pillar,
                Block roofPrimary,
                Block roofSlab,
                Block roofStairs,
                Block porchFence,
                Block porchStairs,
                Block deskBlock,
                Block seatStairs,
                Block lantern,
                Block glassShutter,
                Block entranceDoor,
                Block pathBlock) {
            this(styleId, foundation, exteriorFloor, wallPrimary, wallPrimary, wallAccent, pillar,
                    roofPrimary, roofSlab, roofStairs, porchFence, porchStairs, deskBlock, seatStairs,
                    lantern, glassShutter, entranceDoor, pathBlock);
        }

        public BlockState defaultForRole(JailTemplate.Role role) {
            BlockState resolved = switch (role) {
                case SUPPORT_PILLAR, FOUNDATION -> foundation.defaultBlockState();
                case FLOOR_EXTERIOR, FLOOR_UPPER -> exteriorFloor.defaultBlockState();
                case FLOOR_CELL -> CrimeBlocks.REINFORCED_STONE.get().defaultBlockState();
                case WALL_CELL -> CrimeBlocks.REINFORCED_SMOOTH_STONE.get().defaultBlockState();
                case CHISELED_CELL -> CrimeBlocks.CHISELED_REINFORCED_STONE.get().defaultBlockState();
                case REINFORCED_SLAB -> CrimeBlocks.REINFORCED_STONE_SLAB.get().defaultBlockState();
                case REINFORCED_STAIRS -> CrimeBlocks.REINFORCED_STONE_STAIRS.get().defaultBlockState();
                case WALL_PRIMARY -> wallPrimary.defaultBlockState();
                case WALL_UPPER -> wallUpper.defaultBlockState();
                case WALL_ACCENT -> wallAccent.defaultBlockState();
                case PILLAR -> pillar.defaultBlockState();
                case ROOF_PRIMARY -> roofPrimary.defaultBlockState();
                case ROOF_SLAB, TRIM_SLAB -> roofSlab.defaultBlockState();
                case ROOF_STAIRS_NORTH, ROOF_STAIRS_SOUTH, ROOF_STAIRS_EAST, ROOF_STAIRS_WEST, TRIM_STAIRS ->
                        roofStairs.defaultBlockState();
                case STAIR_NORTH, STAIR_SOUTH, STAIR_EAST, STAIR_WEST -> seatStairs.defaultBlockState();
                case PORCH_FENCE, RAIL_FENCE -> porchFence.defaultBlockState();
                case PORCH_STAIRS -> porchStairs.defaultBlockState();
                case WARDENS_DESK -> CrimeBlocks.WARDENS_DESK.get().defaultBlockState();
                case DESK_BLOCK -> deskBlock.defaultBlockState();
                case BOOKSHELF -> Blocks.BOOKSHELF.defaultBlockState();
                case SEAT_STAIRS -> seatStairs.defaultBlockState();
                case LANTERN -> lantern.defaultBlockState();
                case LAMP -> CrimeBlocks.REINFORCED_LAMP.get().defaultBlockState();
                case BARS_EXTERIOR, BARS_INTERIOR -> CrimeBlocks.REINFORCED_BARS.get().defaultBlockState();
                case BARS_GAP -> CrimeBlocks.REINFORCED_BARS_GAP.get().defaultBlockState();
                case GLASS_SHUTTER, WINDOW_PANE -> glassShutter.defaultBlockState();
                case TRAPDOOR_TRIM -> Blocks.SPRUCE_TRAPDOOR.defaultBlockState();
                case ENTRANCE_DOOR -> entranceDoor.defaultBlockState();
                case CELL_DOOR -> CrimeBlocks.CELL_DOOR.get().defaultBlockState();
                case BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> CrimeBlocks.BUNK.get().defaultBlockState();
                case PATH_BLOCK -> pathBlock.defaultBlockState();
                default -> Blocks.AIR.defaultBlockState();
            };
            return isAllowedBlock(resolved.getBlock()) ? resolved : styleDefault("plains").defaultForRole(role);
        }
    }

    private LocalArchitectureSampler() {
    }

    public static boolean isAllowedNamespace(@Nullable ResourceLocation id) {
        return id != null && ALLOWED_NAMESPACES.contains(id.getNamespace());
    }

    public static boolean isAllowedBlock(@Nullable Block block) {
        if (block == null) {
            return false;
        }
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
        return isAllowedNamespace(key);
    }

    public static MaterialPalette sample(ServerLevel level, BlockPos center, String style,
                                         List<McaHandles.BuildingView> buildings) {
        MaterialPalette base = styleDefault(style);
        Map<Block, Integer> plankCounts = new HashMap<>();
        Map<Block, Integer> logCounts = new HashMap<>();
        Map<Block, Integer> stoneCounts = new HashMap<>();
        Map<Block, Integer> stairCounts = new HashMap<>();
        Map<Block, Integer> slabCounts = new HashMap<>();
        Map<Block, Integer> doorCounts = new HashMap<>();
        Map<Block, Integer> roadCounts = new HashMap<>();

        if (buildings != null && !buildings.isEmpty()) {
            int visited = 0;
            for (McaHandles.BuildingView bv : buildings) {
                if ("prison".equals(bv.type())) continue;
                if (++visited > 6) break;
                sampleBox(level, bv.min(), bv.max(), 2, plankCounts, logCounts, stoneCounts,
                        stairCounts, slabCounts, doorCounts, roadCounts);
            }
        } else {
            sampleBox(level, center.offset(-28, -4, -28), center.offset(28, 12, 28), 3,
                    plankCounts, logCounts, stoneCounts, stairCounts, slabCounts, doorCounts, roadCounts);
        }

        Block sampledPlank = top(plankCounts);
        Block sampledLog = top(logCounts);
        Block sampledStone = top(stoneCounts);
        Block sampledStair = top(stairCounts);
        Block sampledSlab = top(slabCounts);
        Block sampledDoor = top(doorCounts);
        Block sampledRoad = top(roadCounts);

        // Preserve deliberate regional palettes (desert, end, cave, cherry) while letting local vanilla blocks inform others
        boolean preserveDistinctPalette = "desert".equals(style) || "end".equals(style)
                || "cave".equals(style) || "cherry".equals(style);
        Block foundation = sampledStone != null && !preserveDistinctPalette ? sampledStone : base.foundation();
        Block wallPrimary = sampledPlank != null && !preserveDistinctPalette ? sampledPlank : base.wallPrimary();
        Block wallAccent = sampledStone != null && !preserveDistinctPalette ? sampledStone : base.wallAccent();
        Block pillar = sampledLog != null && !preserveDistinctPalette ? sampledLog : base.pillar();
        Block roofStairs = sampledStair != null && !preserveDistinctPalette ? sampledStair : base.roofStairs();
        Block roofSlab = sampledSlab != null && !preserveDistinctPalette ? sampledSlab : base.roofSlab();
        Block door = sampledDoor != null && !preserveDistinctPalette ? sampledDoor : base.entranceDoor();
        Block path = sampledRoad != null ? sampledRoad : base.pathBlock();

        return new MaterialPalette(style, foundation, base.exteriorFloor(), wallPrimary, base.wallUpper(),
                wallAccent, pillar, base.roofPrimary(), roofSlab, roofStairs, base.porchFence(),
                base.porchStairs(), base.deskBlock(), base.seatStairs(), base.lantern(),
                base.glassShutter(), door, path);
    }

    private static void sampleBox(ServerLevel level, BlockPos min, BlockPos max, int stride,
                                  Map<Block, Integer> planks, Map<Block, Integer> logs,
                                  Map<Block, Integer> stones, Map<Block, Integer> stairs,
                                  Map<Block, Integer> slabs, Map<Block, Integer> doors,
                                  Map<Block, Integer> roads) {
        int minX = Math.min(min.getX(), max.getX());
        int maxX = Math.max(min.getX(), max.getX());
        int minY = Math.max(level.getMinBuildHeight(), Math.min(min.getY(), max.getY()));
        int maxY = Math.min(level.getMaxBuildHeight() - 1, Math.max(min.getY(), max.getY()));
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxZ = Math.max(min.getZ(), max.getZ());
        for (int x = minX; x <= maxX; x += stride) {
            for (int z = minZ; z <= maxZ; z += stride) {
                BlockPos col = new BlockPos(x, minY, z);
                if (!level.isLoaded(col)) continue;
                for (int y = minY; y <= maxY; y += 2) {
                    BlockState state = level.getBlockState(new BlockPos(x, y, z));
                    if (state.isAir() || state.getBlock() == Blocks.DIRT || state.getBlock() == Blocks.GRASS_BLOCK
                            || state.getBlock() == Blocks.STONE || state.getBlock() == Blocks.SAND) {
                        continue;
                    }
                    Block b = state.getBlock();
                    // Strictly reject third-party modded blocks before ranking sample candidates (§2.6 item 3)
                    if (!isAllowedBlock(b)) {
                        continue;
                    }
                    if (b == Blocks.DIRT_PATH || b == Blocks.SMOOTH_SANDSTONE || b == Blocks.GRAVEL
                            || b == Blocks.COBBLESTONE_SLAB || b == Blocks.DEEPSLATE_TILES) {
                        roads.merge(b, 1, Integer::sum);
                    } else if (state.is(BlockTags.PLANKS)) {
                        planks.merge(b, 1, Integer::sum);
                    } else if (state.is(BlockTags.LOGS) && b instanceof RotatedPillarBlock) {
                        logs.merge(b, 1, Integer::sum);
                    } else if (state.is(BlockTags.WOODEN_DOORS) && b instanceof DoorBlock) {
                        doors.merge(b, 1, Integer::sum);
                    } else if (b instanceof StairBlock && state.is(BlockTags.STAIRS)) {
                        stairs.merge(b, 1, Integer::sum);
                    } else if (b instanceof SlabBlock && state.is(BlockTags.SLABS)) {
                        slabs.merge(b, 1, Integer::sum);
                    } else if (b == Blocks.COBBLESTONE || b == Blocks.STONE_BRICKS || b == Blocks.MOSSY_COBBLESTONE
                            || b == Blocks.SANDSTONE || b == Blocks.DEEPSLATE_BRICKS || b == Blocks.TERRACOTTA
                            || b == Blocks.BLACKSTONE || b == Blocks.POLISHED_ANDESITE) {
                        stones.merge(b, 1, Integer::sum);
                    }
                }
            }
        }
    }

    @Nullable
    private static Block top(Map<Block, Integer> counts) {
        Block best = null;
        int bestCount = 2; // require at least 3 hits so random props don't override style
        for (Map.Entry<Block, Integer> e : counts.entrySet()) {
            if (isAllowedBlock(e.getKey()) && e.getValue() > bestCount) {
                bestCount = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    public static MaterialPalette styleDefault(String style) {
        return switch (style == null ? "plains" : style) {
            case "desert" -> new MaterialPalette("desert",
                    Blocks.CUT_SANDSTONE, Blocks.SMOOTH_SANDSTONE, Blocks.SANDSTONE, Blocks.SMOOTH_SANDSTONE,
                    Blocks.CHISELED_SANDSTONE, Blocks.CUT_SANDSTONE, Blocks.SMOOTH_SANDSTONE,
                    Blocks.SMOOTH_SANDSTONE_SLAB, Blocks.SANDSTONE_STAIRS, Blocks.SANDSTONE_WALL,
                    Blocks.SANDSTONE_STAIRS, Blocks.CRAFTING_TABLE, Blocks.SANDSTONE_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.ACACIA_DOOR, Blocks.SMOOTH_SANDSTONE);
            case "savanna" -> new MaterialPalette("savanna",
                    Blocks.STONE_BRICKS, Blocks.ACACIA_PLANKS, Blocks.TERRACOTTA, Blocks.YELLOW_TERRACOTTA,
                    Blocks.ORANGE_TERRACOTTA, Blocks.STRIPPED_ACACIA_LOG, Blocks.ACACIA_PLANKS,
                    Blocks.ACACIA_SLAB, Blocks.ACACIA_STAIRS, Blocks.ACACIA_FENCE,
                    Blocks.STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.ACACIA_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.ACACIA_DOOR, Blocks.DIRT_PATH);
            case "taiga" -> new MaterialPalette("taiga",
                    Blocks.COBBLESTONE, Blocks.SPRUCE_PLANKS, Blocks.SPRUCE_PLANKS, Blocks.STRIPPED_SPRUCE_WOOD,
                    Blocks.MOSSY_COBBLESTONE, Blocks.SPRUCE_LOG, Blocks.DEEPSLATE_BRICKS,
                    Blocks.SPRUCE_SLAB, Blocks.SPRUCE_STAIRS, Blocks.SPRUCE_FENCE,
                    Blocks.COBBLESTONE_STAIRS, Blocks.CRAFTING_TABLE, Blocks.SPRUCE_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.SPRUCE_DOOR, Blocks.DIRT_PATH);
            case "snowy" -> new MaterialPalette("snowy",
                    Blocks.STONE_BRICKS, Blocks.SPRUCE_PLANKS, Blocks.SPRUCE_PLANKS, Blocks.CALCITE,
                    Blocks.POLISHED_ANDESITE, Blocks.STRIPPED_SPRUCE_LOG, Blocks.DEEPSLATE_TILES,
                    Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS, Blocks.SPRUCE_FENCE,
                    Blocks.STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.SPRUCE_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.SPRUCE_DOOR, Blocks.STONE_BRICKS);
            case "jungle" -> new MaterialPalette("jungle",
                    Blocks.MOSSY_STONE_BRICKS, Blocks.JUNGLE_PLANKS, Blocks.JUNGLE_PLANKS, Blocks.BAMBOO_PLANKS,
                    Blocks.MOSSY_COBBLESTONE, Blocks.STRIPPED_JUNGLE_LOG, Blocks.MANGROVE_PLANKS,
                    Blocks.JUNGLE_SLAB, Blocks.JUNGLE_STAIRS, Blocks.JUNGLE_FENCE,
                    Blocks.MOSSY_STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.JUNGLE_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.JUNGLE_DOOR, Blocks.JUNGLE_PLANKS);
            case "swamp" -> new MaterialPalette("swamp",
                    Blocks.MUD_BRICKS, Blocks.DARK_OAK_PLANKS, Blocks.DARK_OAK_PLANKS, Blocks.MANGROVE_PLANKS,
                    Blocks.MUD_BRICKS, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.MANGROVE_PLANKS,
                    Blocks.DARK_OAK_SLAB, Blocks.DARK_OAK_STAIRS, Blocks.MANGROVE_FENCE,
                    Blocks.MUD_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.DARK_OAK_STAIRS,
                    Blocks.SOUL_LANTERN, Blocks.GLASS_PANE, Blocks.DARK_OAK_DOOR, Blocks.MANGROVE_PLANKS);
            case "cherry" -> new MaterialPalette("cherry",
                    Blocks.STONE_BRICKS, Blocks.CHERRY_PLANKS, Blocks.CALCITE, Blocks.WHITE_TERRACOTTA,
                    Blocks.CHERRY_PLANKS, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.DEEPSLATE_TILES,
                    Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS, Blocks.CHERRY_FENCE,
                    Blocks.STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.CHERRY_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.CHERRY_DOOR, Blocks.STONE_BRICKS);
            case "cave" -> new MaterialPalette("cave",
                    Blocks.DEEPSLATE_BRICKS, Blocks.DEEPSLATE_TILES, Blocks.STONE_BRICKS, Blocks.POLISHED_DEEPSLATE,
                    Blocks.CHISELED_DEEPSLATE, Blocks.POLISHED_DEEPSLATE, Blocks.DEEPSLATE_TILES,
                    Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS, Blocks.DEEPSLATE_BRICK_WALL,
                    Blocks.DEEPSLATE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.DEEPSLATE_BRICK_STAIRS,
                    Blocks.SOUL_LANTERN, Blocks.GLASS_PANE, Blocks.SPRUCE_DOOR, Blocks.DEEPSLATE_TILES);
            case "sky" -> new MaterialPalette("sky",
                    Blocks.STONE_BRICKS, Blocks.OAK_PLANKS, Blocks.BIRCH_PLANKS, Blocks.CALCITE,
                    Blocks.POLISHED_ANDESITE, Blocks.STRIPPED_OAK_LOG, Blocks.DEEPSLATE_TILES,
                    Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS, Blocks.OAK_FENCE,
                    Blocks.STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.OAK_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.OAK_DOOR, Blocks.STONE_BRICKS);
            case "end" -> new MaterialPalette("end",
                    Blocks.END_STONE_BRICKS, Blocks.END_STONE_BRICKS, Blocks.END_STONE_BRICKS, Blocks.END_STONE_BRICKS,
                    Blocks.PURPUR_PILLAR, Blocks.PURPUR_PILLAR, Blocks.PURPUR_BLOCK,
                    Blocks.PURPUR_SLAB, Blocks.PURPUR_STAIRS, Blocks.END_STONE_BRICK_WALL,
                    Blocks.END_STONE_BRICK_STAIRS, Blocks.CRAFTING_TABLE, Blocks.END_STONE_BRICK_STAIRS,
                    Blocks.END_ROD, Blocks.MAGENTA_STAINED_GLASS_PANE, Blocks.WARPED_DOOR, Blocks.END_STONE_BRICKS);
            default -> new MaterialPalette("plains",
                    Blocks.STONE_BRICKS, Blocks.OAK_PLANKS, Blocks.STONE_BRICKS, Blocks.BIRCH_PLANKS,
                    Blocks.COBBLESTONE, Blocks.STRIPPED_SPRUCE_LOG, Blocks.DEEPSLATE_TILES,
                    Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS, Blocks.SPRUCE_FENCE,
                    Blocks.DEEPSLATE_TILE_STAIRS, Blocks.CRAFTING_TABLE, Blocks.OAK_STAIRS,
                    Blocks.LANTERN, Blocks.GLASS_PANE, Blocks.OAK_DOOR, Blocks.STONE_BRICKS);
        };
    }

    @Nullable
    public static Block resolveBlockId(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw);
        if (rl == null || !isAllowedNamespace(rl)) return null;
        Block b = BuiltInRegistries.BLOCK.get(rl);
        return b == Blocks.AIR && !raw.equals("minecraft:air") ? null : b;
    }
}
