package dev.otectus.mcacrime.docket;

import com.mojang.brigadier.Command;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.ledger.CaseAttributionService;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.CrimeResolutionEntry;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.ledger.SentenceAssignmentService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Opt-in fixture for the packaged server and client: a village with a backlog of old closed cases, a four-cell jail,
 * a jailed villager with several open kidnappings, and two holds that have nothing to do with it. The server writes
 * down every sentence clock each tick, and {@link DocketClient} writes down what the open Docket shows.
 */
@Mod("crime_docket_checks")
public final class DocketChecks {
    static final int VILLAGE = 1;
    static final int BACKLOG = 884;
    static final String[] SUSPECTS = {"first", "second", "away", "other"};
    private static final Path CLOCKS = Path.of("docket-server.csv");

    public DocketChecks() {
        MinecraftForge.EVENT_BUS.register(this);
        if (FMLEnvironment.dist == Dist.CLIENT) DocketClient.start();
    }

    static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("docket-" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static CrimeRecord charge(UUID row, UUID who, ServerLevel level, UUID sentence, String kind) {
        return new CrimeRecord(row, who, null, CrimeIds.KIDNAP, OptionalInt.of(VILLAGE),
                new CrimeCommunityKey(level.dimension().location(), VILLAGE), true, Set.of(UUID.randomUUID()),
                level.getGameTime(), 35L, -40L, 50L, 2300L, Resolution.UNRESOLVED, 0L, List.of(), null, sentence,
                Map.of(CrimeContext.OFFENDER_KIND, kind), false);
    }

    private static void hold(ServerLevel level, PermanentJail jail, int cell, String name, boolean player, long ticks) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        BlockPos stand = jail.slots().get(cell).stand();
        UUID who = id(name);
        if (!player && !name.equals("other")) {
            Mob mob = (Mob) BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse("mca:male_villager"))
                    .orElseThrow().create(level);
            mob.setUUID(who);
            mob.setPos(stand.getX() + .5, stand.getY(), stand.getZ() + .5);
            mob.setNoAi(true);
            mob.setInvulnerable(true);
            mob.setPersistenceRequired();
            mob.setCustomName(Component.literal(name.equals("first") ? "Predag" : "Goran"));
            level.addFreshEntity(mob);
        }
        CrimeRecord row = charge(id(name + "-case"), who, level, null, player ? "player" : "npc");
        add(level, data, row);
        for (int i = 0; name.equals("first") && i < 2; i++) add(level, data, charge(id("open-" + i), who, level, null, "npc"));
        UUID sentence = id(name + "-sentence");
        var dim = level.dimension().location();
        if (!CustodyService.captureLawful(data, who, player, CustodyOwner.jail(VILLAGE, stand, dim), 0L, stand, dim).ok()
                || !SentenceAssignmentService.assignResult(data, who, sentence, List.of(row.id()), level.getGameTime()).successful()) {
            throw new IllegalStateException("fixture custody refused for " + name);
        }
        data.getCustody(who).setRemainingJailTicks(ticks);
        long now = level.getGameTime();
        if (!data.store(PermanentJailStore.class).claim(new CellOccupancy(jail.id(), cell, who, sentence, true, now, now), now)) {
            throw new IllegalStateException("cell refused for " + name);
        }
    }

    private static void add(ServerLevel level, CrimeWorldData data, CrimeRecord row) {
        data.addRecord(row);
        CaseAttributionService.ensureOnCommit(level.getServer(), row, null, null, null, null);
    }

    private static int setup(ServerLevel level, BlockPos near) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        for (int i = 0; i < BACKLOG; i++) {
            UUID term = UUID.randomUUID();
            add(level, data, charge(UUID.randomUUID(), UUID.randomUUID(), level, term, "npc").withResolution(Resolution.SERVED,
                    new CrimeResolutionEntry(1L, Resolution.SERVED, McaCrime.id("sentence"), "served:" + term,
                            level.getGameTime(), null, Map.of(CrimeContext.SENTENCE_ID, term.toString()))));
        }
        BlockPos at = near.offset(3, 0, 3);
        List<PermanentJail.Slot> slots = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            BlockPos stand = at.offset(1 + 2 * i, 0, 1);
            slots.add(new PermanentJail.Slot(i, stand, null, true, stand, stand.above()));
        }
        PermanentJail jail = new PermanentJail(id("jail"), level.dimension().location(), VILLAGE,
                PermanentJail.Origin.PLAYER_BUILT, at, at.offset(8, 3, 3), at, slots, 0,
                PermanentJail.State.ACTIVE, "Helios jail", level.getGameTime(), List.of());
        if (!data.store(PermanentJailStore.class).put(jail)) throw new IllegalStateException("jail refused");
        hold(level, jail, 0, "first", false, 4600L);
        hold(level, jail, 1, "away", true, 5000L);
        hold(level, jail, 2, "other", false, 60_000L);
        return Command.SINGLE_SUCCESS;
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("docketqa").requires(src -> src.hasPermission(4))
                .then(Commands.literal("setup").executes(ctx -> setup(ctx.getSource().getLevel(),
                        BlockPos.containing(ctx.getSource().getPosition()))))
                .then(Commands.literal("second").executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    hold(level, CrimeWorldData.get(level.getServer()).store(PermanentJailStore.class).jail(id("jail")), 3,
                            "second", false, 2300L);
                    return Command.SINGLE_SUCCESS;
                })));
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) throws java.io.IOException {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.recordById(id("first-case")).isEmpty()) return;
        StringBuilder line = new StringBuilder().append(level.getGameTime());
        for (String name : SUSPECTS) {
            CustodyRecord held = data.getCustody(id(name));
            CrimeRecord row = data.recordById(id(name + "-case")).orElse(null);
            line.append(',').append(name).append(',').append(held == null ? "-" : held.getRemainingJailTicks())
                    .append(',').append(level.getEntity(id(name)) != null)
                    .append(',').append(row == null ? "-" : row.resolution() + "/" + row.resolutionHistory().size()
                            + "/" + (row.sentenceId() == null ? "unlinked" : "linked"))
                    .append(',').append(data.store(PermanentJailStore.class).forPrisoner(id(name), level.getGameTime()).isPresent());
        }
        Files.writeString(CLOCKS, line.append('\n'), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
