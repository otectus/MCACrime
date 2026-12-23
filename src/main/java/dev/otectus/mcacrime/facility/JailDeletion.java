package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.JailRegistry;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;

/** Operator-only registry mutation. No block, lock, assignment or player-file writes. */
public final class JailDeletion {
    private JailDeletion() {}

    private record Evidence(PermanentJail jail, List<PermanentJail> local, List<CellOccupancy> holds,
                            List<SettlementRecord> links, JailProvisioning policy, int free,
                            List<PrisonRecords.Staff> staff, PrisonRecords.Rules rules,
                            PermanentJailStore.Retirement retirement) {}
    private record Pending(Evidence evidence, UUID token, long expires) {}
    public record Preview(UUID token, int links, int free, JailProvisioning policy) {}
    public record PreviewResult(@javax.annotation.Nullable Preview preview, FacilityActionResult status) {
        public boolean ok() { return preview != null && status.ok(); }
    }

    private static final Map<PermanentJailStore, Map<String, Pending>> pending = new WeakHashMap<>();

    private static String actor(CommandSourceStack source) {
        return source.getEntity() == null ? "console/" + source.getTextName()
                : source.getEntity().getUUID().toString();
    }

    public static Optional<Preview> preview(CommandSourceStack source, PermanentJail jail) {
        return Optional.ofNullable(previewDetailed(source, jail).preview());
    }

    public static PreviewResult previewDetailed(CommandSourceStack source, PermanentJail jail) {
        var server = source.getServer();
        if (!server.isSameThread() || !source.hasPermission(3)) {
            return new PreviewResult(null, FacilityActionResult.refuse(FacilityActionResult.Code.DENIED));
        }
        var store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return new PreviewResult(null, FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY));
        }
        var requests = pending.computeIfAbsent(store, unused -> new LinkedHashMap<>());
        long now = server.overworld().getGameTime();
        requests.values().removeIf(p -> p.expires() <= now);
        requests.remove(actor(source));
        if (jail != null) {
            PermanentJails.reconcileExpiredReferences(server, store, jail.id(), now);
        }
        var blocker = diagnoseBlocker(server, store, jail, now);
        if (blocker != null) {
            return new PreviewResult(null, blocker);
        }
        var state = evidence(server, store, jail);
        if (state == null || requests.size() >= 64) {
            return new PreviewResult(null, FacilityActionResult.refuse(FacilityActionResult.Code.STALE));
        }
        var token = UUID.randomUUID();
        requests.put(actor(source), new Pending(state, token, now + 1200));
        return new PreviewResult(new Preview(token, state.links().size(), state.free(), state.policy()),
                FacilityActionResult.ok(jail));
    }

    public static boolean confirm(CommandSourceStack source, String id, String token) {
        return confirmDetailed(source, id, token).ok();
    }

    public static FacilityActionResult confirmDetailed(CommandSourceStack source, String id, String token) {
        var server = source.getServer();
        if (!server.isSameThread() || !source.hasPermission(3)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DENIED);
        }
        var store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        var requests = pending.get(store);
        var request = requests == null ? null : requests.remove(actor(source));
        long now = server.overworld().getGameTime();
        if (request == null || now >= request.expires() || !request.token().toString().equals(token)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        var jail = request.evidence().jail();
        if (!jail.id().toString().equalsIgnoreCase(id)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        PermanentJails.reconcileExpiredReferences(server, store, jail.id(), now);
        var blocker = diagnoseBlocker(server, store, jail, now);
        if (blocker != null) {
            return blocker;
        }
        if (!request.evidence().equals(evidence(server, store, jail))) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        if (!store.deleteEmpty(jail, actor(source), now)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        PrisonKeys.revoke(server, jail.id());
        PrisonRecords.of(server).forget(jail.id());
        PrisonEvents.onJailChanged(server, jail.id());
        return FacilityActionResult.ok(jail);
    }

    public static void cancel(CommandSourceStack source) {
        var requests = pending.get(PermanentJails.store(source.getServer()));
        if (requests != null) requests.remove(actor(source));
    }

    @javax.annotation.Nullable
    private static FacilityActionResult diagnoseBlocker(MinecraftServer server, PermanentJailStore store,
                                                        @javax.annotation.Nullable PermanentJail jail, long now) {
        if (jail == null) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        PermanentJail live = store.jail(jail.id());
        if (live == null || !live.equals(jail)) return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        if (store.exclusionError()) return FacilityActionResult.refuse(FacilityActionResult.Code.DELETE_EXCLUSION_ERROR);
        if (live.state() != PermanentJail.State.RETIRED) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.NOT_RETIRED,
                    FacilityActionResult.jailLabel(live));
        }
        if (!live.journal().isEmpty()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.BUILDING_IN_PROGRESS,
                    FacilityActionResult.jailLabel(live));
        }
        var refBlocker = store.diagnoseReferences(live, now);
        if (refBlocker != null) return refBlocker;
        if (!JailBounds.bounded(live.min(), live.max(), 32768)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.TOO_BIG);
        }
        var pendingDoor = store.firstPendingDoorOpen(live);
        if (pendingDoor != null) {
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.DELETE_PENDING_DOOR,
                    pendingDoor, -1, pendingDoor.toShortString());
        }
        for (var other : store.jailsIn(live.dimension())) {
            if (!other.id().equals(live.id()) && JailBounds.conflicts(live.min(), live.max(), other.min(), other.max())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.OVERLAPS_JAIL,
                        other.entrance(), -1, FacilityActionResult.jailLabel(other), other.entrance().toShortString());
            }
        }
        var data = CrimeWorldData.get(server);
        if (data.quarantineCount() != 0) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DELETE_QUARANTINE,
                    Integer.toString(data.quarantineCount()));
        }
        var custodyBlocker = PermanentJails.diagnoseCustodyAt(server, live);
        if (custodyBlocker != null) return custodyBlocker;
        for (var anchor : JailRegistry.all(server)) {
            if (live.contains(anchor.dim(), anchor.pos())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CONFLICTING_ANCHOR,
                        anchor.pos(), -1, anchor.pos().toShortString());
            }
        }
        for (var assignment : data.facilities(FacilityRole.JAIL_CELL)) {
            if (live.contains(assignment.ref().dimension(), assignment.anchor())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CONFLICTING_ASSIGNMENT,
                        assignment.anchor(), -1,
                        assignment.id().toString().substring(0, 8), assignment.anchor().toShortString());
            }
        }
        for (var lock : data.locks()) {
            if (lock.keyInitialized() && lock.target().pos() != null
                    && live.contains(lock.target().dimension(), lock.target().pos())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.DELETE_KEYED_LOCK,
                        lock.target().pos(), -1, lock.target().pos().toShortString());
            }
        }
        return null;
    }

    private static Evidence evidence(MinecraftServer server, PermanentJailStore store, PermanentJail jail) {
        if (store == null || jail == null || !ServerMutationGate.allows(server) || !store.deletable(jail)) return null;
        var data = CrimeWorldData.get(server);
        if (data.quarantineCount() != 0 || PermanentJails.hasCustodyAt(server, jail)
                || JailRegistry.all(server).stream().anyMatch(a -> jail.contains(a.dim(), a.pos()))
                || data.facilities(FacilityRole.JAIL_CELL).stream()
                .anyMatch(a -> jail.contains(a.ref().dimension(), a.anchor()))) return null;
        // Legacy locks have no facility ownership field. Keep any key-bearing lock for explicit review.
        if (data.locks().stream().anyMatch(lock -> lock.keyInitialized() && lock.target().pos() != null
                && jail.contains(lock.target().dimension(), lock.target().pos()))) return null;
        var local = store.jailsIn(jail.dimension()).stream().filter(other -> !other.id().equals(jail.id())
                && (jail.villageId() >= 0 && other.villageId() == jail.villageId()
                || !jail.settlementId().isEmpty() && jail.settlementId().equals(other.settlementId()))).toList();
        var ids = local.stream().map(PermanentJail::id).collect(java.util.stream.Collectors.toSet());
        var holds = store.occupancy().stream().filter(row -> ids.contains(row.jailId())).toList();
        var links = store.settlements().stream().filter(s -> jail.id().equals(s.jailId())).toList();
        int free = local.stream().mapToInt(other -> PermanentJails.freeCells(server, other)).sum();
        var records = PrisonRecords.of(server);
        return new Evidence(jail, local, holds, links, store.policy(), free, records.staff(jail.id()),
                records.rules(jail.id()), store.retirement(jail.id()));
    }

    private static boolean clear(PermanentJail jail, JailState state) {
        return state == null || state.hasValidAnchor() && !jail.contains(state.getJailDim(), state.getJailAnchor());
    }

    /** Check both a serving sentence and the selected destination of an unfinished escort. */
    static boolean onlineClear(MinecraftServer server, PermanentJail jail) {
        for (var player : server.getPlayerList().getPlayers()) {
            var data = dev.otectus.mcacrime.state.CrimeCapabilities.get(player);
            if (data.isEmpty() || !clear(jail, data.get().getJail())) return false;
            var arrest = data.get().getArrest();
            if (arrest != null && dev.otectus.mcacrime.enforcement.ArrestPhases.inProgress(arrest.getPhase())) {
                var anchor = arrest.anchor();
                if (anchor == null ? dev.otectus.mcacrime.enforcement.ArrestPhases.escortRuns(arrest.getPhase())
                        : jail.contains(anchor.dim(), anchor.pos())) return false;
            }
        }
        return true;
    }

    private record FileStamp(long bytes, java.nio.file.attribute.FileTime modified, Object fileKey) {}
    private record FileEntry(FileStamp stamp, List<dev.otectus.mcacrime.jail.JailAnchor> anchors) {}
    private record Scan(java.util.concurrent.CompletableFuture<Map<Path, FileEntry>> future) {}
    private static final Map<MinecraftServer, Scan> scans = new WeakHashMap<>();

    public static boolean checking(MinecraftServer server) {
        return scans.containsKey(server);
    }

    /** A deletion or retirement never waits on decompression. Recheck file identities before using results. */
    static boolean offlineClear(MinecraftServer server, PermanentJail jail) {
        var dir = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var previous = scans.get(server);
        if (previous != null && !previous.future().isDone()) return false;
        scans.remove(server);
        try {
            var files = manifest(dir, server.getPlayerList().getPlayers().stream()
                    .map(player -> player.getUUID()).collect(java.util.stream.Collectors.toSet()));
            if (files.isEmpty()) return true;
            var records = previous == null ? scanned.getOrDefault(server, Map.of()) : previous.future().join();
            if (files.entrySet().stream().anyMatch(entry -> !records.containsKey(entry.getKey())
                    || !records.get(entry.getKey()).stamp().equals(entry.getValue()))) {
                scans.put(server, new Scan(java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> inspectFiles(files, records))));
                return false;
            }
            scanned.put(server, records);
            for (Path file : files.keySet()) {
                for (var anchor : records.get(file).anchors()) {
                    if (jail.contains(anchor.dim(), anchor.pos())) return false;
                }
            }
            return true;
        } catch (IOException | RuntimeException unavailable) {
            dev.otectus.mcacrime.McaCrime.LOGGER.warn("Prison change refused, offline player evidence unavailable: {}",
                    unavailable.toString());
            return false;
        }
    }

    private static final Map<MinecraftServer, Map<Path, FileEntry>> scanned = new WeakHashMap<>();

    static Map<Path, FileStamp> manifest(Path dir, java.util.Set<UUID> online) throws IOException {
        if (Files.notExists(dir)) return Map.of();
        if (Files.isSymbolicLink(dir)) throw new IOException("linked player directory");
        Map<Path, FileStamp> files = new LinkedHashMap<>();
        try (var paths = Files.newDirectoryStream(dir, "*.dat*")) {
            int count = 0;
            for (Path file : paths) {
                if (++count > 32768 || Files.isSymbolicLink(file)) throw new IOException("unsafe player directory");
                String name = file.getFileName().toString();
                if (name.endsWith(".dat_old") && Files.isRegularFile(dir.resolve(name.substring(0, name.length() - 4))))
                    continue;
                if (!name.endsWith(".dat")) throw new IOException("unresolved player backup " + name);
                var id = UUID.fromString(name.substring(0, name.length() - 4));
                if (!id.toString().concat(".dat").equalsIgnoreCase(name)) throw new IOException("invalid player filename");
                if (online.contains(id)) continue;
                files.put(file, stamp(file));
            }
        }
        return files;
    }

    private static FileStamp stamp(Path file) throws IOException {
        var stat = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (!stat.isRegularFile() || stat.size() > 8388608L) throw new IOException("unsafe player file " + file);
        return new FileStamp(stat.size(), stat.lastModifiedTime(), stat.fileKey());
    }

    private static Map<Path, FileEntry> inspectFiles(Map<Path, FileStamp> files, Map<Path, FileEntry> previous) {
        Map<Path, FileEntry> result = new LinkedHashMap<>();
        try {
            for (var entry : files.entrySet()) {
                var path = entry.getKey();
                var cached = previous.get(path);
                if (cached != null && cached.stamp().equals(entry.getValue())) {
                    result.put(path, cached);
                    continue;
                }
                var anchors = readAnchors(read(path));
                if (!entry.getValue().equals(stamp(path))) throw new IOException("player file changed during inspection");
                result.put(path, new FileEntry(entry.getValue(), anchors));
            }
            return Map.copyOf(result);
        } catch (IOException unavailable) {
            throw new java.io.UncheckedIOException(unavailable);
        }
    }

    static List<dev.otectus.mcacrime.jail.JailAnchor> readAnchors(CompoundTag root) throws IOException {
        var anchors = new java.util.ArrayList<dev.otectus.mcacrime.jail.JailAnchor>();
        for (String key : List.of("ForgeCaps", "neoforge:attachments")) {
            if (!root.contains(key)) continue;
            if (!root.contains(key, Tag.TAG_COMPOUND)) throw new IOException("invalid attachment root");
            var caps = root.getCompound(key);
            if (!caps.contains("mcacrime:player_crime")) continue;
            if (!caps.contains("mcacrime:player_crime", Tag.TAG_COMPOUND)) throw new IOException("invalid Crime data");
            var crime = caps.getCompound("mcacrime:player_crime");
            for (String type : List.of("jail", "arrest")) {
                if (!crime.contains(type)) continue;
                if (!crime.contains(type, Tag.TAG_COMPOUND)) throw new IOException("invalid " + type);
                var state = crime.getCompound(type);
                if (type.equals("arrest")) {
                    var phase = dev.otectus.mcacrime.enforcement.ArrestPhase.valueOf(state.getString("phase"));
                    if (!dev.otectus.mcacrime.enforcement.ArrestPhases.inProgress(phase)) continue;
                    if (!state.contains("ax") && !state.contains("ay") && !state.contains("az")
                            && !state.contains("adim") && !dev.otectus.mcacrime.enforcement.ArrestPhases.escortRuns(phase))
                        continue;
                }
                var dim = net.minecraft.resources.ResourceLocation.tryParse(state.getString(type.equals("jail") ? "dim" : "adim"));
                if (dim == null || !state.contains("ax", Tag.TAG_INT) || !state.contains("ay", Tag.TAG_INT)
                        || !state.contains("az", Tag.TAG_INT)) throw new IOException("invalid " + type + " anchor");
                anchors.add(new dev.otectus.mcacrime.jail.JailAnchor(new net.minecraft.core.BlockPos(
                        state.getInt("ax"), state.getInt("ay"), state.getInt("az")), dim, 1));
            }
        }
        return List.copyOf(anchors);
    }

    private static CompoundTag read(Path file) throws IOException {
        try (var input = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(Files.newInputStream(file)))) {
            return NbtIo.read(input, new NbtAccounter(8388608L));
        }
    }
}
