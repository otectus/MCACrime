package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.BunkBlock;
import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Builds a village's small permanent jail (0.8.0 review E3): two cells, a corridor, an entrance, light and bunks.
 *
 * <h2>The layout</h2>
 * Seven by six blocks and four high, entrance facing the village's centre. In local coordinates (x across, z deep,
 * the entrance at z = 0):
 * <pre>
 *   z=0  W W W E W W W     E an oak door, the way a guard and a prisoner come and go
 *   z=1  W . . . . . W     the corridor
 *   z=2  W G R W G R W     G a cell door set in bars, R bars
 *   z=3  W s . W s . W     s where the prisoner stands
 *   z=4  W K K W K K W     K a bunk, foot then head
 *   z=5  W W W W W W W
 * </pre>
 * The floor course replaces the ground under the footprint with reinforced stone; walls are three high; the roof
 * carries a lamp over the corridor and over each cell.
 *
 * <h2>Safety</h2>
 * Everything the temporary cell builder checks: loaded chunks, build height, world border, no fluids, no block
 * entities, nothing standing in the footprint, only plain terrain under the floor course. And more, because this
 * stays: no MCA building's box may be touched, a Townstead building or an unanswerable Townstead read rules a site
 * out, and the ground must be level across the whole footprint with room to stand at the door.
 *
 * <h2>The transaction</h2>
 * The jail's row, in state BUILDING with a journal of every original and every placed block, is stored before the
 * first block goes in. The build runs in one tick; each placement is verified; any failure rolls back what was
 * placed. On success the row becomes ACTIVE and the journal is discarded: from then on the building is permanent.
 * A row still BUILDING on a later load (a crash mid-build) is rolled back, restoring only blocks that still hold
 * exactly what was placed, so later edits by players are never overwritten.
 */
public final class JailCommissioning {

    static final int WIDTH = 7;
    static final int DEPTH = 6;
    static final int HEIGHT = 4;

    /** What one local position becomes. */
    enum Role { FLOOR, WALL, ROOF, LAMP, AIR, ENTRANCE_LOWER, ENTRANCE_UPPER, CELL_DOOR_LOWER, CELL_DOOR_UPPER, BARS,
        BUNK_FOOT, BUNK_HEAD }

    record Placement(int x, int y, int z, Role role) {
    }

    /** Why commissioning did not build. */
    public enum Refusal { NONE, UNAVAILABLE, NO_VILLAGE, NO_SITE, UNANSWERABLE, ALREADY, READ_ONLY, FAILED, FULL }

    public record Outcome(@Nullable PermanentJail jail, Refusal refusal) {
    }

    private JailCommissioning() {
    }

    // --- the plan --------------------------------------------------------------------------------------------

    /** Every placement of the layout, in build order: floor, then walls up, then fittings, then the roof. */
    static List<Placement> plan() {
        List<Placement> out = new ArrayList<>();
        for (int x = 0; x < WIDTH; x++) {
            for (int z = 0; z < DEPTH; z++) {
                out.add(new Placement(x, -1, z, Role.FLOOR));
            }
        }
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < WIDTH; x++) {
                for (int z = 0; z < DEPTH; z++) {
                    out.add(new Placement(x, y, z, roleAt(x, y, z)));
                }
            }
        }
        for (int x = 0; x < WIDTH; x++) {
            for (int z = 0; z < DEPTH; z++) {
                boolean lamp = z == 1 && (x == 1 || x == 5) || z == 3 && (x == 2 || x == 5);
                out.add(new Placement(x, 3, z, lamp ? Role.LAMP : Role.ROOF));
            }
        }
        return out;
    }

    static Role roleAt(int x, int y, int z) {
        boolean edge = x == 0 || x == WIDTH - 1 || z == 0 || z == DEPTH - 1;
        if (z == 0 && x == 3) {
            return y == 0 ? Role.ENTRANCE_LOWER : y == 1 ? Role.ENTRANCE_UPPER : Role.WALL;
        }
        if (edge) {
            return Role.WALL;
        }
        if (z == 1) {
            return Role.AIR;
        }
        if (x == 3) {
            return Role.WALL; // between the two cells
        }
        if (z == 2) {
            if (x == 1 || x == 4) {
                return y == 0 ? Role.CELL_DOOR_LOWER : y == 1 ? Role.CELL_DOOR_UPPER : Role.BARS;
            }
            return Role.BARS;
        }
        if (z == 4 && y == 0) {
            return x == 1 || x == 4 ? Role.BUNK_FOOT : Role.BUNK_HEAD;
        }
        return Role.AIR;
    }

    /** Local (x, z) to world, for an entrance facing {@code facing}. */
    static BlockPos world(BlockPos origin, Direction facing, int x, int y, int z) {
        // Local +z runs away from the entrance (into the jail), local +x across it.
        Direction back = facing.getOpposite();
        Direction across = facing.getClockWise();
        return origin.relative(back, z).relative(across, x).above(y);
    }

    static BlockState stateFor(Role role, Direction facing) {
        Direction across = facing.getClockWise();
        return switch (role) {
            case FLOOR -> CrimeBlocks.REINFORCED_SMOOTH_STONE.get().defaultBlockState();
            case WALL, ROOF -> CrimeBlocks.REINFORCED_STONE.get().defaultBlockState();
            case LAMP -> CrimeBlocks.REINFORCED_LAMP.get().defaultBlockState();
            case AIR -> Blocks.AIR.defaultBlockState();
            case ENTRANCE_LOWER -> Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER).setValue(DoorBlock.HINGE, DoorHingeSide.LEFT);
            case ENTRANCE_UPPER -> Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER).setValue(DoorBlock.HINGE, DoorHingeSide.LEFT);
            case CELL_DOOR_LOWER -> CrimeBlocks.CELL_DOOR.get().defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            case CELL_DOOR_UPPER -> CrimeBlocks.CELL_DOOR.get().defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            case BARS -> CrimeBlocks.REINFORCED_BARS.get().defaultBlockState();
            case BUNK_FOOT -> CrimeBlocks.BUNK.get().defaultBlockState().setValue(BunkBlock.FACING, across)
                    .setValue(BunkBlock.PART, BedPart.FOOT);
            case BUNK_HEAD -> CrimeBlocks.BUNK.get().defaultBlockState().setValue(BunkBlock.FACING, across)
                    .setValue(BunkBlock.PART, BedPart.HEAD);
        };
    }

    // --- the settlement pass ------------------------------------------------------------------------------------

    private static int levelCursor;
    private static final Map<String, Long> NEXT_TRY = new LinkedHashMap<>();
    /** How long a village whose site search failed waits before it is tried again. */
    private static final long RETRY_TICKS = 24_000L;

    /**
     * One bounded commissioning pass (0.8.0 review E3): at most one village considered, in one loaded level, when
     * the world's policy prefers permanent jails, its automatic commissioning is on, and generated structures are
     * allowed at all. A village is commissioned at most once, ever: the marker stays even if the jail is later
     * destroyed, so there is no free-building loop.
     */
    public static void tick(MinecraftServer server) {
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || store.policy() == JailProvisioning.LEGACY_TEMPORARY || !store.autoCommission()
                || !autoCommissionAllowed() || !McaHandles.villageGeometryAvailable()) {
            return;
        }
        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        if (levels.isEmpty()) {
            return;
        }
        ServerLevel level = levels.get(Math.floorMod(levelCursor++, levels.size()));
        long now = level.getGameTime();
        for (Object village : McaHandles.villagesIn(level)) {
            if (!McaHandles.isRealVillage(village) || McaHandles.villagePopulation(village) < 3) {
                continue;
            }
            int id = McaHandles.villageIdOf(village);
            String key = PermanentJails.villageKey(level.dimension().location(), id);
            Long next = NEXT_TRY.get(key);
            if (store.provisioned(key) || next != null && now < next || hasJail(store, level, id)) {
                continue;
            }
            BlockPos center = McaHandles.villageCenter(village).orElse(null);
            if (center == null || !level.isLoaded(center)) {
                continue;
            }
            Outcome outcome = commission(level, id, center, "");
            if (outcome.jail() != null) {
                McaCrime.LOGGER.info("MCA: Crime commissioned a jail for village {} in {} at {}", id,
                        level.dimension().location(), outcome.jail().entrance());
            } else {
                NEXT_TRY.put(key, now + RETRY_TICKS);
                if (NEXT_TRY.size() > 4096) {
                    NEXT_TRY.remove(NEXT_TRY.keySet().iterator().next());
                }
            }
            return; // one village per pass
        }
    }

    static boolean hasJail(PermanentJailStore store, ServerLevel level, int villageId) {
        for (PermanentJail jail : store.jails()) {
            if (jail.villageId() == villageId && jail.dimension().equals(level.dimension().location())
                    && jail.state() != PermanentJail.State.RETIRED) {
                return true;
            }
        }
        return false;
    }

    static boolean autoCommissionAllowed() {
        try {
            return McaCrimeConfig.COMMON.autoCommissionVillageJails.get() && McaCrimeConfig.COMMON.buildHoldingCell.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    static int searchRadius() {
        try {
            return McaCrimeConfig.COMMON.commissionSearchRadius.get();
        } catch (IllegalStateException notLoaded) {
            return 40;
        }
    }

    // --- commissioning one village ------------------------------------------------------------------------------

    /**
     * Builds a jail for {@code villageId} near {@code center}: an MCA prison building the village already has is
     * adopted instead, as it stands. Marks the village provisioned whenever a jail results.
     */
    public static Outcome commission(ServerLevel level, int villageId, BlockPos center, String name) {
        PermanentJailStore store = PermanentJails.store(level.getServer());
        if (store == null || !dev.otectus.mcacrime.state.world.ServerMutationGate.allows(level.getServer())) {
            return new Outcome(null, Refusal.READ_ONLY);
        }
        if (villageId >= 0 && hasJail(store, level, villageId)) {
            return new Outcome(null, Refusal.ALREADY);
        }
        Object village = villageId < 0 ? null : McaHandles.village(level, villageId);
        List<McaHandles.BuildingView> buildings = village == null ? List.of() : McaHandles.villageBuildings(village);
        String villageKey = villageId < 0 ? null : PermanentJails.villageKey(level.dimension().location(), villageId);
        // An existing MCA prison is the village's jail already: adopt it rather than build a second one.
        for (McaHandles.BuildingView building : buildings) {
            if (!"prison".equals(building.type())) {
                continue;
            }
            PermanentJails.Registration adopted = PermanentJails.register(level, building.min(), building.max(),
                    name.isEmpty() ? "prison" : name, PermanentJail.Origin.MCA_PRISON);
            if (adopted.jail() != null) {
                if (villageKey != null) {
                    store.markProvisioned(villageKey);
                }
                return new Outcome(adopted.jail(), Refusal.NONE);
            }
        }
        Site site = findSite(level, center, buildings);
        if (site.origin() == null) {
            return new Outcome(null, site.refusal());
        }
        Outcome built = build(level, store, villageId, site.origin(), site.facing(), name);
        if (built.jail() != null && villageKey != null) {
            store.markProvisioned(villageKey);
        }
        return built;
    }

    record Site(@Nullable BlockPos origin, Direction facing, Refusal refusal) {
    }

    /**
     * The nearest clear, level site to {@code center} within the commissioning radius whose entrance faces the
     * centre. Bounded: rings out from the centre, at most {@link #MAX_PROBES} candidates.
     */
    static Site findSite(ServerLevel level, BlockPos center, List<McaHandles.BuildingView> buildings) {
        int radius = searchRadius();
        int probes = 0;
        Refusal worst = Refusal.NO_SITE;
        for (int ring = 6; ring <= radius; ring += 2) {
            for (int dx = -ring; dx <= ring; dx += 2) {
                for (int dz = -ring; dz <= ring; dz += 2) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring || ++probes > MAX_PROBES) {
                        continue;
                    }
                    BlockPos column = new BlockPos(center.getX() + dx, center.getY(), center.getZ() + dz);
                    if (!level.isLoaded(column)) {
                        continue;
                    }
                    Integer y = findGroundY(level, column.getX(), column.getZ(), center.getY());
                    if (y == null) {
                        continue;
                    }
                    BlockPos origin = new BlockPos(column.getX(), y, column.getZ());
                    Direction facing = facingToward(origin, center);
                    Refusal refusal = check(level, origin, facing, buildings);
                    if (refusal == Refusal.NONE) {
                        return new Site(origin, facing, Refusal.NONE);
                    }
                    if (refusal == Refusal.UNANSWERABLE) {
                        return new Site(null, facing, Refusal.UNANSWERABLE);
                    }
                }
            }
        }
        return new Site(null, Direction.NORTH, worst);
    }

    @Nullable
    private static Integer findGroundY(ServerLevel level, int x, int z, int referenceY) {
        for (int groundY = referenceY + 6; groundY >= referenceY - 8; groundY--) {
            BlockPos ground = new BlockPos(x, groundY, z);
            BlockPos above = ground.above();
            if (level.isOutsideBuildHeight(ground) || level.isOutsideBuildHeight(above)) {
                continue;
            }
            if (level.dimensionType().hasCeiling() && above.getY() >= level.dimensionType().logicalHeight() - 1) {
                continue;
            }
            BlockState groundState = level.getBlockState(ground);
            BlockState aboveState = level.getBlockState(above);
            if (groundState.isSolidRender(level, ground) && plainTerrain(groundState)
                    && (aboveState.isAir() || aboveState.canBeReplaced())) {
                return above.getY();
            }
        }
        if (!level.dimensionType().hasCeiling()) {
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (Math.abs(y - referenceY) <= 16) {
                return y;
            }
        }
        return null;
    }

    static final int MAX_PROBES = 256;

    static Direction facingToward(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        if (Math.abs(dx) > Math.abs(dz)) {
            return dx > 0 ? Direction.EAST : Direction.WEST;
        }
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /** Whether the layout can stand at {@code origin} facing {@code facing}. */
    static Refusal check(ServerLevel level, BlockPos origin, Direction facing, List<McaHandles.BuildingView> buildings) {
        int ground = origin.getY() - 1;
        BlockPos min = null;
        BlockPos max = null;
        for (Placement placement : plan()) {
            BlockPos pos = world(origin, facing, placement.x(), placement.y(), placement.z());
            min = min == null ? pos : new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()),
                    Math.min(min.getZ(), pos.getZ()));
            max = max == null ? pos : new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()),
                    Math.max(max.getZ(), pos.getZ()));
            if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                return Refusal.NO_SITE;
            }
            if (level.dimensionType().hasCeiling() && pos.getY() >= level.dimensionType().logicalHeight() - 1) {
                return Refusal.NO_SITE;
            }
            BlockState state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty() || level.getBlockEntity(pos) != null) {
                return Refusal.NO_SITE;
            }
            if (placement.role() == Role.FLOOR) {
                // Level ground: the floor course replaces only plain, solid terrain, all at one height.
                if (pos.getY() != ground || !state.isSolidRender(level, pos) || !plainTerrain(state)) {
                    return Refusal.NO_SITE;
                }
                continue;
            }
            if (!state.isAir() && !state.canBeReplaced()) {
                return Refusal.NO_SITE;
            }
        }
        // Room to stand at the entrance, on the ground, outside.
        BlockPos outside = world(origin, facing, 3, 0, -1);
        if (dev.otectus.mcacrime.jail.SafeCustodyDestination.validate(level, outside, 0).isEmpty()) {
            return Refusal.NO_SITE;
        }
        AABB box = AABB.encapsulatingFullBlocks(min, max).inflate(1.0D);
        for (McaHandles.BuildingView building : buildings) {
            if (box.intersects(AABB.encapsulatingFullBlocks(building.min(), building.max()))) {
                return Refusal.NO_SITE; // never touch, or crowd, a building the village has registered
            }
        }
        if (!level.getEntitiesOfClass(LivingEntity.class, box, Entity::isAlive).isEmpty()) {
            return Refusal.NO_SITE;
        }
        for (PermanentJail other : PermanentJails.store(level.getServer()).jails()) {
            if (other.dimension().equals(level.dimension().location())
                    && PermanentJails.overlaps(other.min(), other.max(), min, max)) {
                return Refusal.NO_SITE;
            }
        }
        return townstead(level, min, max);
    }

    /** A Townstead building rules a site out; an unanswerable Townstead read rules the village out. */
    static Refusal townstead(ServerLevel level, BlockPos min, BlockPos max) {
        if (!TownsteadBridge.installed()) {
            return Refusal.NONE;
        }
        boolean enumeration = TownsteadBridge.has(TownsteadCapability.BUILDING_ENUMERATION);
        boolean facade = TownsteadBridge.has(TownsteadCapability.READ_BUILDING);
        if (!enumeration && !facade) {
            return Refusal.NONE;
        }
        for (BlockPos probe : List.of(min, max, new BlockPos(min.getX(), min.getY(), max.getZ()),
                new BlockPos(max.getX(), min.getY(), min.getZ()))) {
            if (enumeration) {
                TownsteadQueryResult<List<TownsteadBuildingView>> result = TownsteadBridge.buildingsAt(level, probe);
                List<TownsteadBuildingView> here = result.orElse(null);
                if (here == null) {
                    return Refusal.UNANSWERABLE; // unreadable is not empty land
                }
                for (TownsteadBuildingView building : here) {
                    if (building != null && building.intersects(min.getX(), min.getY(), min.getZ(), max.getX(),
                            max.getY(), max.getZ())) {
                        return Refusal.NO_SITE;
                    }
                }
                continue;
            }
            TownsteadQueryResult<TownsteadBuildingView> single = TownsteadBridge.buildingAt(level, probe);
            if (single.isFailed()) {
                return Refusal.UNANSWERABLE;
            }
            if (single.isAvailable()) {
                return Refusal.NO_SITE;
            }
        }
        return Refusal.NONE;
    }

    static boolean plainTerrain(BlockState state) {
        return state.is(BlockTags.DIRT)
                || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(BlockTags.SAND)
                || state.is(BlockTags.TERRACOTTA)
                || state.is(BlockTags.NYLIUM)
                || state.is(BlockTags.SOUL_SPEED_BLOCKS)
                || state.is(Blocks.END_STONE)
                || state.is(Blocks.PACKED_MUD)
                || state.is(Blocks.MUD)
                || state.is(Blocks.CLAY)
                || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.PODZOL)
                || state.is(Blocks.MOSS_BLOCK)
                || state.is(Blocks.CALCITE)
                || state.is(Blocks.DRIPSTONE_BLOCK)
                || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.DIRT_PATH)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.COBBLESTONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.END_STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.NETHERRACKS)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.SANDSTONE_BLOCKS);
    }

    // --- the build ----------------------------------------------------------------------------------------------

    static Outcome build(ServerLevel level, PermanentJailStore store, int villageId, BlockPos origin, Direction facing,
                         String name) {
        List<Placement> plan = plan();
        List<PermanentJail.Placement> journal = new ArrayList<>(plan.size());
        BlockPos min = null;
        BlockPos max = null;
        for (Placement placement : plan) {
            BlockPos pos = world(origin, facing, placement.x(), placement.y(), placement.z());
            BlockState target = stateFor(placement.role(), facing);
            journal.add(new PermanentJail.Placement(pos, NbtUtils.writeBlockState(level.getBlockState(pos)),
                    NbtUtils.writeBlockState(target)));
            min = min == null ? pos : new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()),
                    Math.min(min.getZ(), pos.getZ()));
            max = max == null ? pos : new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()),
                    Math.max(max.getZ(), pos.getZ()));
        }
        List<PermanentJail.Slot> slots = new ArrayList<>();
        int cells = cellsPerJail();
        int[][] cellAt = {{1, 3, 1}, {4, 3, 4}}; // stand x, stand z, door x (door at z = 2)
        for (int i = 0; i < cells; i++) {
            slots.add(new PermanentJail.Slot(i, world(origin, facing, cellAt[i][0], 0, cellAt[i][1]),
                    world(origin, facing, cellAt[i][2], 0, 2), true));
        }
        BlockPos entrance = world(origin, facing, 3, 0, -1);
        PermanentJail jail = new PermanentJail(UUID.randomUUID(), level.dimension().location(), villageId,
                PermanentJail.Origin.COMMISSIONED, min, max, entrance, slots, 0, PermanentJail.State.BUILDING,
                name.isEmpty() ? "jail" : name, level.getGameTime(), journal);
        // The transaction is written down before the first block moves.
        if (!store.put(jail)) {
            return new Outcome(null, Refusal.FULL);
        }
        List<BlockPos> placed = new ArrayList<>();
        try {
            for (Placement placement : plan) {
                // Doors are placed as pairs by their lower half; the upper half follows in the same call.
                if (placement.role() == Role.ENTRANCE_UPPER || placement.role() == Role.CELL_DOOR_UPPER
                        || placement.role() == Role.BUNK_HEAD) {
                    continue;
                }
                BlockPos pos = world(origin, facing, placement.x(), placement.y(), placement.z());
                BlockState target = stateFor(placement.role(), facing);
                level.setBlock(pos, target, Block.UPDATE_CLIENTS);
                placed.add(pos);
                if (placement.role() == Role.ENTRANCE_LOWER || placement.role() == Role.CELL_DOOR_LOWER) {
                    Role upper = placement.role() == Role.ENTRANCE_LOWER ? Role.ENTRANCE_UPPER : Role.CELL_DOOR_UPPER;
                    level.setBlock(pos.above(), stateFor(upper, facing), Block.UPDATE_CLIENTS);
                    placed.add(pos.above());
                }
                if (placement.role() == Role.BUNK_FOOT) {
                    BlockPos head = pos.relative(facing.getClockWise());
                    level.setBlock(head, stateFor(Role.BUNK_HEAD, facing), Block.UPDATE_CLIENTS);
                    placed.add(head);
                }
            }
            // Everything went in with default connections; settle each block against the finished structure so
            // bars join their neighbours, exactly as the temporary cell builder does.
            for (BlockPos pos : placed) {
                BlockState state = level.getBlockState(pos);
                BlockState settled = state;
                for (Direction direction : Direction.values()) {
                    BlockPos neighbour = pos.relative(direction);
                    settled = settled.updateShape(direction, level.getBlockState(neighbour), level, pos, neighbour);
                }
                if (settled != state && !settled.isAir()) {
                    level.setBlock(pos, settled, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
            // Verify every placement against the plan before the jail exists.
            for (PermanentJail.Placement entry : journal) {
                BlockState expected = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.placed());
                if (level.getBlockState(entry.pos()).getBlock() != expected.getBlock()) {
                    throw new IllegalStateException("placement at " + entry.pos() + " did not hold");
                }
            }
            for (BlockPos pos : placed) {
                level.blockUpdated(pos, level.getBlockState(pos).getBlock());
            }
        } catch (RuntimeException failed) {
            McaCrime.LOGGER.warn("MCA: Crime could not finish a jail at {}; rolling it back", origin, failed);
            rollback(level, journal);
            store.remove(jail.id());
            return new Outcome(null, Refusal.FAILED);
        }
        PermanentJail active = jail.withState(PermanentJail.State.ACTIVE);
        store.put(active);
        PermanentJails.ensureLocks(level, active);
        return new Outcome(active, Refusal.NONE);
    }

    /** Restores what the build placed, where the world still holds exactly what was placed. */
    static int rollback(ServerLevel level, List<PermanentJail.Placement> journal) {
        int restored = 0;
        for (int i = journal.size() - 1; i >= 0; i--) {
            PermanentJail.Placement entry = journal.get(i);
            if (!level.isLoaded(entry.pos())) {
                continue;
            }
            BlockState placed = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.placed());
            BlockState current = level.getBlockState(entry.pos());
            if (current.getBlock() != placed.getBlock()) {
                continue; // somebody changed it since: their edit stands
            }
            BlockState original = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.original());
            level.setBlock(entry.pos(), original, Block.UPDATE_ALL);
            restored++;
        }
        return restored;
    }

    /** A jail still BUILDING on load: an interrupted build, rolled back and forgotten. */
    static void recover(ServerLevel level, PermanentJailStore store, PermanentJail jail) {
        for (PermanentJail.Placement entry : jail.journal()) {
            if (!level.isLoaded(entry.pos())) {
                return; // try again once every block of it is loaded
            }
        }
        int restored = rollback(level, jail.journal());
        store.remove(jail.id());
        McaCrime.LOGGER.info("MCA: Crime rolled back an interrupted jail construction at {} ({} blocks restored)",
                jail.entrance(), restored);
    }

    static int cellsPerJail() {
        try {
            return McaCrimeConfig.COMMON.permanentCellsPerJail.get();
        } catch (IllegalStateException notLoaded) {
            return 2;
        }
    }

    /** The village a position belongs to, for the operator command. */
    public static OptionalInt villageAt(ServerLevel level, BlockPos pos) {
        OptionalInt village = McaHandles.villageAt(level, pos);
        return village.isPresent() ? village : McaHandles.nearestVillageId(level, pos, 64);
    }

    /** The centre of the village with this id, or the given position when MCA cannot say. */
    public static BlockPos centerOf(ServerLevel level, int villageId, BlockPos fallback) {
        Object village = McaHandles.village(level, villageId);
        Optional<BlockPos> center = village == null ? Optional.empty() : McaHandles.villageCenter(village);
        return center.orElse(fallback);
    }

}
