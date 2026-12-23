package dev.otectus.mcacrime.facility;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.activity.CrimeActivityRegistry;
import dev.otectus.mcacrime.ai.CrimeNavigation;
import dev.otectus.mcacrime.ai.NpcAwareness;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Visits grant conversation at an outside meeting point. No visitor is given a door key or custody. */
public final class PrisonVisits {
    private PrisonVisits() {}
    private static final Map<ServerPlayer, Long> cooldowns = new WeakHashMap<>();
    private static final Map<Villager, net.minecraft.world.level.pathfinder.Path> routes = new WeakHashMap<>();

    private static MutableComponent text(String key, Object... args) {
        return Component.translatable("mcacrime.visit." + key, args);
    }

    private static MutableComponent link(String action, UUID id) {
        return text(action).withStyle(style -> style.withUnderlined(true).withColor(net.minecraft.ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/crime visit " + action + " " + id)));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var tree = Commands.literal("visit").executes(ctx -> menu(ctx.getSource().getPlayerOrException()))
                .then(Commands.literal("request").then(Commands.argument("player", EntityArgument.player())
                        .executes(ctx -> request(ctx.getSource().getPlayerOrException(), EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("resident").then(Commands.argument("id", UuidArgument.uuid())
                        .executes(ctx -> resident(ctx.getSource().getPlayerOrException(), UuidArgument.getUuid(ctx, "id")))))
                .then(Commands.literal("family").executes(ctx -> request(ctx.getSource().getPlayerOrException(), null)));
        for (String action : java.util.List.of("accept", "approve", "deny", "cancel")) {
            tree.then(Commands.literal(action).then(Commands.argument("id", UuidArgument.uuid())
                    .executes(ctx -> decide(ctx.getSource().getPlayerOrException(), UuidArgument.getUuid(ctx, "id"), action))));
        }
        return tree;
    }

    private static boolean staff(ServerPlayer actor, PermanentJail jail) {
        if (jail == null || !actor.isAlive() || actor.isSpectator() || !actor.level().dimension().location().equals(jail.dimension())
                || !actor.blockPosition().closerThan(jail.entrance(), 24)
                || CrimeWorldData.get(actor.serverLevel().getServer()).isCaptive(actor.getUUID())) return false;
        return PrisonAuthority.may(actor, jail, PrisonAuthority.Power.VISITS);
    }

    private static PrisonRecords.Rules hours(MinecraftServer server, PermanentJail jail) {
        return PrisonRecords.of(server).rules(jail.id());
    }

    private static boolean valid(MinecraftServer server, PermanentJailStore store, PrisonVisit visit) {
        var jail = store.jail(visit.jail());
        var data = CrimeWorldData.get(server);
        var record = data.getCustody(visit.inmate());
        var row = store.forPrisoner(visit.inmate(), server.overworld().getGameTime()).orElse(null);
        return jail != null && jail.active() && record != null && record.isLawful() && !record.isInRecovery()
                && record.getOwner().type() == CustodyOwnerType.JAIL && visit.sentence().equals(record.getSentenceId())
                && row != null && row.occupied() && row.jailId().equals(jail.id()) && visit.sentence().equals(row.sentenceId())
                && store.transfer(visit.inmate()) == null && !data.isCaptive(visit.guest());
    }

    private static int refuse(ServerPlayer player, String reason) {
        player.sendSystemMessage(text(reason));
        return 0;
    }

    public static int menu(ServerPlayer actor) {
        if (!McaCrimeConfig.COMMON.prisonVisits.get()) return refuse(actor, "disabled");
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (store == null) return refuse(actor, "unavailable");
        actor.sendSystemMessage(text("help"));
        int shown = 0;
        for (var visit : store.visits()) {
            if (!visit.live(server.overworld().getGameTime()) || !valid(server, store, visit)) continue;
            if (visit.stage() == PrisonVisit.Stage.CONSENT && visit.requester().equals(visit.guest())
                    && actor.getUUID().equals(visit.guest())) continue;
            if (visit.party(actor.getUUID()) || visit.stage() == PrisonVisit.Stage.REVIEW && staff(actor, store.jail(visit.jail()))) {
                show(actor, visit, store.jail(visit.jail()));
                if (++shown >= 8) break;
            }
        }
        if (shown < 8 && actor.isAlive() && !actor.isSpectator() && !CrimeWorldData.get(server).isCaptive(actor.getUUID())) {
            for (var candidate : actor.serverLevel().getEntitiesOfClass(Villager.class,
                    actor.getBoundingBox().inflate(16, 20, 16), v -> store.forPrisoner(v.getUUID(),
                            server.overworld().getGameTime()).isPresent())) {
                if (residentRequest(actor, candidate, store, server.overworld().getGameTime()) == null) continue;
                actor.sendSystemMessage(text("resident", candidate.getDisplayName()).withStyle(style ->
                        style.withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                "/crime visit resident " + candidate.getUUID()))));
                if (++shown >= 8) break;
            }
        }
        if (shown == 0) actor.sendSystemMessage(text("empty"));
        return shown;
    }

    private static void show(ServerPlayer actor, PrisonVisit visit, PermanentJail jail) {
        if (visit.stage() == PrisonVisit.Stage.CONSENT && actor.getUUID().equals(visit.guest())
                && visit.requester().equals(visit.guest())) return;
        var level = actor.serverLevel();
        var guest = level.getEntity(visit.guest());
        var inmate = level.getEntity(visit.inmate());
        var line = text(visit.stage().name().toLowerCase(java.util.Locale.ROOT),
                guest == null ? text("away") : guest.getDisplayName(),
                inmate == null ? text("away") : inmate.getDisplayName(), jail.name(), jail.entrance().toShortString());
        if (visit.party(actor.getUUID())) {
            if (visit.stage() == PrisonVisit.Stage.CONSENT && !visit.requester().equals(actor.getUUID()))
                line.append(" ").append(link("accept", visit.id()));
            line.append(" ").append(link("cancel", visit.id()));
        } else if (visit.stage() == PrisonVisit.Stage.REVIEW && staff(actor, jail)) {
            line.append(" ").append(link("approve", visit.id())).append(" ").append(link("deny", visit.id()));
        } else return;
        actor.sendSystemMessage(line);
    }

    public static boolean canHelp(ServerPlayer player, Villager resident) {
        return relationship(player, resident) != null;
    }

    private static PrisonVisit.Kind relationship(ServerPlayer prisoner, Villager visitor) {
        if (!dev.otectus.mcacrime.compat.MobCompatibilityBridge.availableResident(visitor)
                || !McaCompat.isAdultVillager(visitor) || visitor.isNoAi() || visitor.isTrading() || visitor.isPassenger()
                || !visitor.isAlive() || McaCompat.getActiveAttackTarget(visitor).isPresent() || !NpcAwareness.canNavigate(visitor)
                || CrimeActivityRegistry.isClaimed(visitor.getUUID()) || !McaCompat.isMcaVillager(visitor)) return null;
        return bond(prisoner, visitor);
    }

    public static int friendHeartThreshold(@org.jetbrains.annotations.Nullable String personality) {
        String key = dev.otectus.mcacrime.ai.ReactionFactors.normalizePersonality(personality);
        if (key == null) return 75;
        return switch (key) {
            case "shy", "introverted", "anxious", "timid" -> 100;
            default -> 75;
        };
    }

    private static PrisonVisit.Kind bond(ServerPlayer prisoner, Villager visitor) {
        var id = visitor.getUUID();
        if (McaHandles.partnerUuid(prisoner).filter(id::equals).isPresent()
                || McaHandles.partnerUuid(visitor).filter(prisoner.getUUID()::equals).isPresent()) return PrisonVisit.Kind.SPOUSE;
        if (McaHandles.closeRelativeUuids(visitor, 2).contains(prisoner.getUUID())
                || McaHandles.familyTreeRelatives(prisoner.serverLevel(), prisoner.getUUID(), 2).contains(id))
            return PrisonVisit.Kind.RELATIVE;
        int hearts = McaHandles.hearts(visitor, prisoner);
        return hearts >= friendHeartThreshold(McaHandles.personalityName(visitor)) ? PrisonVisit.Kind.FRIEND : null;
    }

    private static boolean welcomes(Villager inmate, ServerPlayer guest) {
        return inmate.isAlive() && McaCompat.isMcaVillager(inmate) && McaCompat.isAdultVillager(inmate)
                && dev.otectus.mcacrime.compat.MobCompatibilityBridge.availableResident(inmate)
                && !McaCompat.isVillagerSleeping(inmate) && McaCompat.getActiveAttackTarget(inmate).isEmpty()
                && McaHandles.hearts(inmate, guest) >= 0 && bond(guest, inmate) != null;
    }

    private static PrisonVisit residentRequest(ServerPlayer guest, Villager inmate, PermanentJailStore store, long now) {
        var row = store.forPrisoner(inmate.getUUID(), now).orElse(null);
        var jail = row == null ? null : store.jail(row.jailId());
        var server = guest.serverLevel().getServer();
        if (jail == null || !row.occupied() || row.sentenceId() == null || !hours(server, jail).visits()
                || !guest.blockPosition().closerThan(jail.entrance(), 8)
                || !guest.level().dimension().location().equals(jail.dimension())
                || PermanentJails.isInsideOperationalPrison(jail, guest.blockPosition())
                || !PermanentJails.isInsideOperationalPrison(jail, inmate.blockPosition())
                || !welcomes(inmate, guest)) return null;
        var visit = new PrisonVisit(UUID.randomUUID(), jail.id(), row.sentenceId(), inmate.getUUID(), guest.getUUID(),
                guest.getUUID(), PrisonVisit.Kind.RESIDENT, PrisonVisit.Stage.REVIEW, now, now + PrisonVisit.REQUEST, null);
        return valid(server, store, visit) ? visit : null;
    }

    private static int resident(ServerPlayer actor, UUID id) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (!McaCrimeConfig.COMMON.prisonVisits.get()) return refuse(actor, "disabled");
        long now = server.overworld().getGameTime();
        if (store == null || !ServerMutationGate.allows(server) || !actor.isAlive() || actor.isSpectator()
                || !(actor.serverLevel().getEntity(id) instanceof Villager inmate)) return refuse(actor, "unavailable");
        if (now < cooldowns.getOrDefault(actor, 0L)) return refuse(actor, "wait");
        var visit = residentRequest(actor, inmate, store, now);
        if (visit == null || !store.changeVisit(null, visit)) return refuse(actor, "unavailable");
        cooldowns.put(actor, now + 100);
        announce(server, visit, store.jail(visit.jail()));
        return 1;
    }

    private static int request(ServerPlayer actor, ServerPlayer other) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (!McaCrimeConfig.COMMON.prisonVisits.get()) return refuse(actor, "disabled");
        if (store == null || actor == other || !actor.isAlive() || actor.isSpectator() || !ServerMutationGate.allows(server))
            return refuse(actor, "unavailable");
        long now = server.overworld().getGameTime();
        if (now < cooldowns.getOrDefault(actor, 0L)) return refuse(actor, "wait");
        cooldowns.put(actor, now + 100);
        boolean prisoner = store.forPrisoner(actor.getUUID(), now).isPresent();
        if (!prisoner && other != null) {
            // Never confirm the target's custody or location to a requester without consent.
            actor.sendSystemMessage(text("sent"));
            requestAtSite(actor, other, server, store, now, false);
            return 1;
        }
        return requestAtSite(actor, other, server, store, now, true);
    }

    private static int requestAtSite(ServerPlayer actor, ServerPlayer other, MinecraftServer server,
                                     PermanentJailStore store, long now, boolean prisoner) {
        var inmate = prisoner ? actor : other;
        if (inmate == null || inmate.level() != actor.level()) return prisoner ? refuse(actor, "unavailable") : 0;
        var row = store.forPrisoner(inmate.getUUID(), now).orElse(null);
        var jail = row == null ? null : store.jail(row.jailId());
        if (jail == null || !row.occupied() || row.sentenceId() == null
                || !actor.level().dimension().location().equals(jail.dimension())) return prisoner ? refuse(actor, "unavailable") : 0;
        if (!hours(server, jail).visits()) return prisoner ? refuse(actor, "closed") : 0;
        LivingEntity guest = inmate == actor ? other : actor;
        PrisonVisit.Kind kind = PrisonVisit.Kind.PLAYER;
        if (guest == null) {
            var candidates = actor.serverLevel().getEntitiesOfClass(Villager.class, new AABB(jail.entrance()).inflate(32));
            candidates.sort(Comparator.comparingDouble(actor::distanceToSqr));
            for (int i = 0; i < Math.min(16, candidates.size()); i++) {
                var candidate = candidates.get(i);
                var relation = relationship(actor, candidate);
                if (relation != null && !CrimeWorldData.get(server).isCaptive(candidate.getUUID())
                        && !PermanentJails.isInsideOperationalPrison(jail, candidate.blockPosition())
                        && (kind == PrisonVisit.Kind.PLAYER || relation.ordinal() < kind.ordinal())) {
                    guest = candidate;
                    kind = relation;
                }
            }
        }
        if (guest == null) return prisoner ? refuse(actor, "family_absent") : 0;
        if (guest.isSpectator() || !guest.isAlive() || guest.level() != actor.level()
                || !guest.blockPosition().closerThan(jail.entrance(), 32)
                || PermanentJails.isInsideOperationalPrison(jail, guest.blockPosition())) return prisoner ? refuse(actor, "unavailable") : 0;
        var visit = new PrisonVisit(UUID.randomUUID(), jail.id(), row.sentenceId(), inmate.getUUID(), guest.getUUID(),
                actor.getUUID(), kind, kind == PrisonVisit.Kind.PLAYER ? PrisonVisit.Stage.CONSENT : PrisonVisit.Stage.REVIEW,
                now, now + PrisonVisit.REQUEST, null);
        if (!valid(server, store, visit) || !store.changeVisit(null, visit)) return prisoner ? refuse(actor, "unavailable") : 0;
        announce(server, visit, jail);
        return 1;
    }

    private static void notifyParties(MinecraftServer server, PrisonVisit visit, String event, long deadline) {
        if (visit.kind() == PrisonVisit.Kind.RESIDENT) {
            dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, visit.guest(), visit.id(), event, deadline, true);
            return;
        }
        dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, visit.inmate(), visit.id(), event, deadline, true);
        if (visit.kind() == PrisonVisit.Kind.PLAYER
                && !(visit.stage() == PrisonVisit.Stage.CONSENT && visit.requester().equals(visit.guest())))
            dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, visit.guest(), visit.id(), event, deadline, true);
    }

    private static void announce(MinecraftServer server, PrisonVisit visit, PermanentJail jail) {
        if (visit.stage() == PrisonVisit.Stage.APPROVED) notifyParties(server, visit, "authorized", visit.expires());
        for (var actor : server.getPlayerList().getPlayers()) {
            if (visit.party(actor.getUUID()) || visit.stage() == PrisonVisit.Stage.REVIEW && staff(actor, jail))
                show(actor, visit, jail);
        }
    }

    private static int decide(ServerPlayer actor, UUID id, String action) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var visit = store == null ? null : store.visit(id);
        long now = server.overworld().getGameTime();
        if (visit == null || !actor.isAlive() || actor.isSpectator() || !ServerMutationGate.allows(server)
                || !visit.live(now) || !McaCrimeConfig.COMMON.prisonVisits.get() || !valid(server, store, visit))
            return refuse(actor, "unavailable");
        var jail = store.jail(visit.jail());
        boolean reviewer = !visit.party(actor.getUUID()) && visit.stage() == PrisonVisit.Stage.REVIEW && staff(actor, jail);
        if (reviewer && action.equals("approve")) {
            if (!hours(server, jail).visits()) return refuse(actor, "closed");
            if (store.visits().stream().anyMatch(v -> v.jail().equals(jail.id()) && v.approved() && v.live(now)))
                return refuse(actor, "busy");
            if (!ready(actor.serverLevel(), jail, visit)) return refuse(actor, "unsafe");
        }
        if (action.equals("cancel") && visit.party(actor.getUUID()) || action.equals("deny") && reviewer) {
            end(server, store, visit, action.equals("deny") ? "denied" : "ended");
        } else {
            var next = switch (action) {
                case "accept" -> visit.accept(actor.getUUID(), now);
                case "approve" -> reviewer ? visit.approve(actor.getUUID(), now) : null;
                default -> null;
            };
            if (next == null || !store.changeVisit(visit, next)) return refuse(actor, "unavailable");
            announce(server, next, jail);
        }
        McaCrime.LOGGER.info("Prison visit {} actor={} village={} operation={} from={} tick={}", action,
                actor.getUUID(), jail.villageId(), id, visit.stage(), now);
        return 1;
    }

    static void reviewOnRounds(ServerLevel level, Villager staff, PermanentJail jail, PermanentJail.Slot slot) {
        if (!McaCrimeConfig.COMMON.prisonVisits.get() || !hours(level.getServer(), jail).visiting(level.getDayTime())) return;
        var server = level.getServer();
        var store = PermanentJails.store(server);
        long now = server.overworld().getGameTime();
        var row = store == null ? null : store.at(jail.id(), slot.index(), now);
        if (row == null || !row.occupied()) return;
        for (var visit : store.visits()) {
            if (!visit.jail().equals(jail.id()) || !visit.inmate().equals(row.prisoner())
                    || visit.stage() != PrisonVisit.Stage.REVIEW || !valid(server, store, visit)) continue;
            var approved = visit.approve(staff.getUUID(), now);
            if (approved == null || !ready(level, jail, visit) || !store.changeVisit(visit, approved)) return;
            announce(server, approved, jail);
            McaCrime.LOGGER.info("Jailer approved visit actor={} village={} jail={} operation={} REVIEW -> APPROVED reason=rounds tick={}",
                    staff.getUUID(), jail.villageId(), jail.id(), visit.id(), now);
            return;
        }
    }

    private static boolean ready(ServerLevel level, PermanentJail jail, PrisonVisit visit) {
        if (!level.dimension().location().equals(jail.dimension()) || !level.isLoaded(jail.entrance())
                || PermanentJails.isInsideOperationalPrison(jail, jail.entrance())
                || !SafeCustodyDestination.isStructurallySafeStand(level, jail.entrance())
                || !(level.getEntity(visit.inmate()) instanceof LivingEntity prisoner)
                || !prisoner.isAlive() || prisoner.isSpectator()
                || !PermanentJails.isInsideOperationalPrison(jail, prisoner.blockPosition())
                || !(level.getEntity(visit.guest()) instanceof LivingEntity visitor)
                || !visitor.isAlive() || visitor.isSpectator()
                || PermanentJails.isInsideOperationalPrison(jail, visitor.blockPosition())
                || !visitor.blockPosition().closerThan(jail.entrance(), 40)) return false;
        if (visit.kind() == PrisonVisit.Kind.RESIDENT)
            return prisoner instanceof Villager inmate && visitor instanceof ServerPlayer guest && welcomes(inmate, guest);
        if (!(prisoner instanceof ServerPlayer player)) return false;
        return visit.kind() == PrisonVisit.Kind.PLAYER ? visitor instanceof ServerPlayer
                : visitor instanceof Villager relative && relationship(player, relative) == visit.kind();
    }

    private static void releaseRoute(Villager guest) {
        var path = routes.remove(guest);
        if (path != null && guest.getNavigation().getPath() == path) McaCompat.stopModNavigation(guest);
    }

    private static void end(MinecraftServer server, PermanentJailStore store, PrisonVisit visit, String reason) {
        if (!store.endVisit(visit)) return;
        notifyParties(server, visit, reason, server.overworld().getGameTime() + 7L * 24000);
        var jail = store.jail(visit.jail());
        var level = jail == null ? null : JailService.resolveLevel(server, jail.dimension());
        if (level != null && level.getEntity(visit.guest()) instanceof Villager guest) releaseRoute(guest);
        for (var actor : server.getPlayerList().getPlayers())
            if (visit.party(actor.getUUID()) && !(visit.stage() == PrisonVisit.Stage.CONSENT
                    && visit.requester().equals(visit.guest()) && visit.guest().equals(actor.getUUID())))
                actor.sendSystemMessage(text(reason));
    }

    static void release(MinecraftServer server, PermanentJailStore store, UUID prisoner) {
        for (var visit : store.visits()) if (visit.party(prisoner)) end(server, store, visit, "ended");
    }

    static void tick(MinecraftServer server, PermanentJailStore store, long now) {
        int paths = 0;
        for (var visit : store.visits()) {
            if (!McaCrimeConfig.COMMON.prisonVisits.get() || !visit.live(now) || !valid(server, store, visit)) {
                end(server, store, visit, "ended");
                continue;
            }
            var jail = store.jail(visit.jail());
            if (!hours(server, jail).visits()) {
                end(server, store, visit, "closed");
                continue;
            }
            if (!visit.approved()) continue;
            var level = JailService.resolveLevel(server, jail.dimension());
            if (level == null || !hours(server, jail).visiting(level.getDayTime()) || !ready(level, jail, visit)) {
                if (level != null && level.getEntity(visit.guest()) instanceof Villager guest) releaseRoute(guest);
                if (visit.stage() == PrisonVisit.Stage.VISITING) end(server, store, visit, "ended");
                continue;
            }
            var prisoner = (LivingEntity) level.getEntity(visit.inmate());
            var visitor = (LivingEntity) level.getEntity(visit.guest());
            boolean arrived = visitor.blockPosition().closerThan(jail.entrance(), 3);
            if (visitor instanceof Villager relative) {
                if (arrived) {
                    releaseRoute(relative);
                    if (Math.abs(prisoner.getY() - relative.getY()) <= 2.5D) {
                        relative.getLookControl().setLookAt(prisoner);
                    }
                } else if (visit.stage() == PrisonVisit.Stage.APPROVED && paths < 2 && relative.getNavigation().isDone()
                        && Math.floorMod(now / 20 + visit.id().hashCode(), 5) == 0) {
                    paths++;
                    var path = relative.getNavigation().createPath(jail.entrance(), 0);
                    if (path == null || !path.canReach() || path.getNodeCount() > 80) continue;
                    boolean safe = true;
                    for (int i = 0; i < path.getNodeCount(); i++) {
                        var pos = path.getNodePos(i);
                        if (!level.isLoaded(pos) || PermanentJails.isInsideOperationalPrison(jail, pos)) { safe = false; break; }
                    }
                    if (safe && CrimeNavigation.start(relative, path, jail.entrance(), 0.8, true))
                        routes.put(relative, path);
                }
            }
            if (visit.stage() == PrisonVisit.Stage.VISITING && !arrived) end(server, store, visit, "ended");
            if (visit.stage() == PrisonVisit.Stage.APPROVED && arrived) {
                var next = visit.begin(now);
                if (store.changeVisit(visit, next)) {
                    announce(server, next, jail);
                    if (prisoner instanceof Villager inmate && visitor instanceof ServerPlayer guest) {
                        if (Math.abs(inmate.getY() - guest.getY()) <= 2.5D) {
                            inmate.getLookControl().setLookAt(guest);
                        }
                        guest.sendSystemMessage(text("welcome_resident", inmate.getDisplayName()));
                    } else prisoner.sendSystemMessage(text("welcome_" + visit.kind().name().toLowerCase(java.util.Locale.ROOT),
                            visitor.getDisplayName()));
                }
            }
        }
    }
}
