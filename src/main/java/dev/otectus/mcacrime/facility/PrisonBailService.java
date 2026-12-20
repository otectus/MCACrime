package dev.otectus.mcacrime.facility;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.economy.account.PurseAccess;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.ledger.CapitalSentenceService;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.news.CrimeNewsService;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Release on a deposit until a hearing. Asked for in the cell, agreed by somebody with authority or by the jailer on
 * rounds, paid by whoever stands at the prison, and handed back when the prisoner returns. Missing the hearing keeps
 * the deposit and puts the charges back in the hands of the guards.
 */
public final class PrisonBailService {
    private static final long DAY = 24000;

    private PrisonBailService() {}

    private static MutableComponent text(String key, Object... args) {
        return Component.translatable("mcacrime.bail." + key, args);
    }

    private static MutableComponent link(String verb, @Nullable UUID sentence) {
        return text("button." + verb).withStyle(style -> style.withUnderlined(true)
                .withColor(net.minecraft.ChatFormatting.GOLD).withClickEvent(new ClickEvent(
                        ClickEvent.Action.RUN_COMMAND, "/crime bail " + verb + (sentence == null ? "" : " " + sentence))));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var tree = Commands.literal("bail").executes(ctx -> menu(ctx.getSource().getPlayerOrException()));
        tree.then(Commands.literal("request").executes(ctx -> request(ctx.getSource().getPlayerOrException())));
        tree.then(Commands.literal("appear").executes(ctx -> appear(ctx.getSource().getPlayerOrException())));
        for (String verb : List.of("approve", "deny", "pay"))
            tree.then(Commands.literal(verb).then(Commands.argument("id", UuidArgument.uuid()).executes(ctx -> {
                var actor = ctx.getSource().getPlayerOrException();
                var id = UuidArgument.getUuid(ctx, "id");
                return verb.equals("pay") ? pay(actor, id) : decide(actor, id, verb.equals("approve"));
            })));
        return tree;
    }

    public static boolean enabled() {
        return McaCrimeConfig.COMMON.depositBail.get();
    }

    /** Whether guards have to leave this player alone until the hearing. Heat gained since then is a new matter. */
    public static boolean shelters(ServerPlayer player) {
        var server = player.getServer();
        var bail = server == null ? null : PrisonRecords.of(server).released(player.getUUID());
        return bail != null && CrimeState.getHeat(player) <= bail.heat();
    }

    static long deposit(long remaining, double multiplier, long perMinute, long min, long max) {
        long minutes = remaining <= 0 ? 0 : 1 + (remaining - 1) / 1200;
        double raw = minutes * (double) Math.max(0, perMinute) * multiplier;
        return Math.max(min, Math.min(Math.max(min, max), (long) Math.ceil(raw)));
    }

    /** Why this person cannot have bail, as a message key suffix, or null when they can. */
    @Nullable
    private static String obstacle(ServerPlayer player, PermanentJail jail, JailState term, CellOccupancy row) {
        var server = player.serverLevel().getServer();
        var data = CrimeWorldData.get(server);
        var records = data.store(PrisonRecords.class);
        if (!enabled() || jail != null && !records.rules(jail.id()).bail()) return "disabled";
        if (jail == null || term == null || term.isEscaped() || row == null || !row.occupied()
                || term.getSentenceId() == null || !term.getSentenceId().equals(row.sentenceId())) return "not_held";
        if (CapitalSentenceService.condemned(server, player.getUUID())) return "capital";
        if (CrimeState.getBand(player) == dev.otectus.mcacrime.crime.Band.RED) return "outlaw";
        if (data.casesForSentence(player.getUUID(), term.getSentenceId()).isEmpty()) return "no_case";
        var known = records.bail(term.getSentenceId());
        if (known != null && !known.closed()) return "pending";
        long now = server.overworld().getGameTime();
        for (var old : records.bails()) {
            if (!old.prisoner().equals(player.getUUID())) continue;
            if (old.stage() == PrisonBail.Stage.FORFEITED
                    && now - old.due() < McaCrimeConfig.COMMON.bailBreachDays.get() * DAY) return "breached";
            if (old.sentence().equals(term.getSentenceId()) && old.stage() != PrisonBail.Stage.LAPSED) return "used";
        }
        return null;
    }

    private static JailState term(ServerPlayer player) {
        return CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
    }

    private static int refuse(ServerPlayer player, String key) {
        player.sendSystemMessage(text(key));
        return 0;
    }

    public static int request(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) return refuse(player, "unavailable");
        long now = server.overworld().getGameTime();
        var row = store.forPrisoner(player.getUUID(), now).orElse(null);
        var jail = row == null ? null : store.jail(row.jailId());
        var term = term(player);
        var problem = obstacle(player, jail, term, row);
        if (problem != null) return refuse(player, problem);
        var config = McaCrimeConfig.COMMON;
        long amount = deposit(term.getRemainingOnlineTicks(), config.bailDepositMultiplier.get(),
                config.bailCostPerMinute.get(), config.bailMin.get(), config.bailMax.get());
        var records = PrisonRecords.of(server);
        var bail = new PrisonBail(term.getSentenceId(), player.getUUID(), player.getGameProfile().getName(), jail.id(),
                CrimeWorldData.get(server).casesForSentence(player.getUUID(), term.getSentenceId()).stream()
                        .map(CrimeRecord::id).toList(), 0, term.getRemainingOnlineTicks(), amount, null, Currencies.active().id().toString(),
                PrisonBail.Stage.REQUESTED, now, now + DAY);
        if (!records.changeBail(records.bail(bail.sentence()), bail)) return refuse(player, "unavailable");
        player.sendSystemMessage(text("requested", Currencies.active().format(amount)));
        for (var other : server.getPlayerList().getPlayers()) {
            if (other != player && PrisonAuthority.may(other, jail, PrisonAuthority.Power.BAIL)) show(other, bail, jail);
        }
        return 1;
    }

    private static void show(ServerPlayer viewer, PrisonBail bail, PermanentJail jail) {
        var line = text(bail.stage() == PrisonBail.Stage.REQUESTED ? "review"
                : bail.stage().name().toLowerCase(java.util.Locale.ROOT), bail.name(), jail == null ? "" : jail.name(),
                Currencies.active().format(bail.deposit()),
                Math.max(0, (bail.due() - viewer.serverLevel().getServer().overworld().getGameTime()) / 1200));
        if (bail.stage() == PrisonBail.Stage.REQUESTED && !viewer.getUUID().equals(bail.prisoner()))
            line.append(" ").append(link("approve", bail.sentence())).append(" ").append(link("deny", bail.sentence()));
        if (bail.stage() == PrisonBail.Stage.OFFERED) line.append(" ").append(link("pay", bail.sentence()));
        if (bail.stage() == PrisonBail.Stage.RELEASED && viewer.getUUID().equals(bail.prisoner()))
            line.append(" ").append(link("appear", null));
        viewer.sendSystemMessage(line);
    }

    public static int menu(ServerPlayer actor) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var records = PrisonRecords.of(server);
        int shown = 0;
        if (enabled() && JailService.isJailed(actor)) {
            var term = term(actor);
            var prior = term == null ? null : records.bail(term.getSentenceId());
            if (prior == null || prior.stage() == PrisonBail.Stage.LAPSED) {
                actor.sendSystemMessage(link("request", null));
                shown++;
            }
        }
        var rows = new java.util.ArrayList<>(records.bails());
        rows.sort(java.util.Comparator.comparing(PrisonBail::closed)
                .thenComparing(b -> !actor.getUUID().equals(b.prisoner()))
                .thenComparing(java.util.Comparator.comparingLong(PrisonBail::created).reversed()));
        for (var bail : rows) {
            if (!enabled() && bail.payer() == null) continue;
            var jail = store == null ? null : store.jail(bail.jail());
            boolean own = bail.prisoner().equals(actor.getUUID()) || actor.getUUID().equals(bail.payer());
            boolean near = jail != null && actor.level().dimension().location().equals(jail.dimension())
                    && actor.blockPosition().closerThan(jail.entrance(), 32);
            if (!own && (bail.closed() || !PrisonAuthority.may(actor, jail, PrisonAuthority.Power.BAIL)
                    && !(near && bail.stage() == PrisonBail.Stage.OFFERED))) continue;
            show(actor, bail, jail);
            if (++shown >= 8) break;
        }
        if (shown == 0) actor.sendSystemMessage(text("none"));
        return shown;
    }

    public static int decide(ServerPlayer actor, UUID sentence, boolean grant) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var records = PrisonRecords.of(server);
        var bail = records.bail(sentence);
        var jail = bail == null || store == null ? null : store.jail(bail.jail());
        if (bail == null || bail.stage() != PrisonBail.Stage.REQUESTED || bail.prisoner().equals(actor.getUUID())
                || !ServerMutationGate.allows(server) || !PrisonAuthority.may(actor, jail, PrisonAuthority.Power.BAIL)
                || involved(CrimeWorldData.get(server), bail, actor.getUUID())) return refuse(actor, "unavailable");
        if (!settle(server, records, bail, jail, actor, grant)) return refuse(actor, "unavailable");
        actor.sendSystemMessage(text(grant ? "granted" : "refused", bail.name()));
        return 1;
    }

    /** A victim or witness does not decide whether the accused goes free. */
    private static boolean involved(CrimeWorldData data, PrisonBail bail, UUID who) {
        return data.casesForSentence(bail.prisoner(), bail.sentence()).stream()
                .anyMatch(row -> who.equals(row.victim()) || row.witnessIds().contains(who));
    }

    private static boolean settle(MinecraftServer server, PrisonRecords records, PrisonBail bail, PermanentJail jail,
                                  net.minecraft.world.entity.LivingEntity actor, boolean grant) {
        long now = server.overworld().getGameTime();
        var next = bail.to(grant ? PrisonBail.Stage.OFFERED : PrisonBail.Stage.DENIED, now + DAY);
        if (!enabled() || jail == null || !jail.active() || !records.rules(jail.id()).bail()
                || now >= bail.due() || !records.changeBail(bail, next)) return false;
        records.log(jail.id(), new PrisonRecords.Entry(now, actor.getUUID(), actor.getName().getString(),
                grant ? "bail_offered" : "bail_denied", bail.name()));
        tell(server, bail.prisoner(), next, jail, grant ? "offer" : "refusal");
        return true;
    }

    /** The jailer agrees to minor cases on rounds, so a village without an attending mayor still has working bail. */
    static void onRounds(net.minecraft.server.level.ServerLevel level, net.minecraft.world.entity.npc.Villager resident,
                         PermanentJail jail, PermanentJail.Slot slot) {
        if (!enabled() || !McaCrimeConfig.COMMON.jailerGrantsBail.get()) return;
        var server = level.getServer();
        var store = PermanentJails.store(server);
        var row = store == null ? null : store.at(jail.id(), slot.index(), server.overworld().getGameTime());
        var records = PrisonRecords.of(server);
        var bail = row == null || row.sentenceId() == null ? null : records.bail(row.sentenceId());
        if (bail != null && bail.stage() == PrisonBail.Stage.REQUESTED && bail.jail().equals(jail.id())
                && !involved(CrimeWorldData.get(server), bail, resident.getUUID()))
            settle(server, records, bail, jail, resident, true);
    }

    /** Anyone at the prison may pay: the prisoner, or somebody who came for them. The payer gets it back. */
    public static int pay(ServerPlayer payer, UUID sentence) {
        var server = payer.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var records = PrisonRecords.of(server);
        var bail = records.bail(sentence);
        long now = server.overworld().getGameTime();
        var jail = bail == null || store == null ? null : store.jail(bail.jail());
        var prisoner = bail == null ? null : server.getPlayerList().getPlayer(bail.prisoner());
        if (!enabled() || bail == null || jail == null || bail.stage() != PrisonBail.Stage.OFFERED || now >= bail.due()
                || prisoner == null || !ServerMutationGate.allows(server) || payer.isSpectator() || !payer.isAlive()
                || !payer.level().dimension().location().equals(jail.dimension())
                || !payer.blockPosition().closerThan(jail.entrance(), 32)
                || payer != prisoner && CrimeWorldData.get(server).isCaptive(payer.getUUID())
                || store.transfer(prisoner.getUUID()) != null) return refuse(payer, "unavailable");
        var currency = Currencies.active();
        var term = term(prisoner);
        if (term == null || term.isEscaped() || !sentence.equals(term.getSentenceId())
                || CapitalSentenceService.condemned(server, prisoner.getUUID())) return refuse(payer, "unavailable");
        if (!currency.id().toString().equals(bail.currency()) || currency.balance(payer) < bail.deposit())
            return refuse(payer, "cannot_afford");
        var data = CrimeWorldData.get(server);
        var charges = data.casesForSentence(prisoner.getUUID(), sentence).stream().map(CrimeRecord::id).toList();
        var row = store.forPrisoner(prisoner.getUUID(), now).orElse(null);
        var custody = data.getCustody(prisoner.getUUID());
        if (!jail.active() || !records.rules(jail.id()).bail() || row == null || !row.occupied()
                || !row.jailId().equals(jail.id()) || !sentence.equals(row.sentenceId())
                || custody == null || custody.getOwner() == null || !custody.isLawful() || custody.isInRecovery()
                || custody.getOwner().type() != dev.otectus.mcacrime.captivity.CustodyOwnerType.JAIL
                || !sentence.equals(custody.getSentenceId()) || term.getRemainingOnlineTicks() <= 0
                || !prisoner.isAlive() || prisoner.isSpectator() || !jail.dimension().equals(prisoner.level().dimension().location())
                || !jail.contains(jail.dimension(), prisoner.blockPosition())
                || CrimeState.getBand(prisoner) == dev.otectus.mcacrime.crime.Band.RED
                || charges.isEmpty() || !charges.equals(bail.cases())
                || data.transaction(id("deposit", sentence, bail.created())) != null) return refuse(payer, "unavailable");
        var out = bail.paid(payer.getUUID(), bail.currency(), now + McaCrimeConfig.COMMON.bailHearingDays.get() * DAY,
                CrimeState.getHeat(prisoner), term.getRemainingOnlineTicks(), charges);
        // The promise is written first, so a deposit can never be taken without a record of who to pay back.
        if (!records.changeBail(bail, out)) return refuse(payer, "unavailable");
        boolean paid = bail.deposit() == 0 || EconomicTransactionService.transfer(data, id("deposit", sentence, bail.created()),
                TransactionReason.BAIL, bail.currency(), new PurseAccess() {
                    public long available() { return currency.balance(payer); }
                    public long debit(long amount, TransactionReason reason) {
                        return currency.tryCharge(payer, amount, reason) ? amount : 0;
                    }
                    public boolean credit(long amount, TransactionReason reason) { return true; }
                }, bail.deposit(), false, payer.getUUID(), null, now).delivered();
        if (!paid) {
            records.changeBail(out, bail);
            return refuse(payer, "cannot_afford");
        }
        JailService.release(prisoner, ReleaseReason.BAIL_HEARING);
        PrisonRecords.log(server, jail.id(), payer, "bail_paid", bail.name());
        tell(server, prisoner.getUUID(), out, jail, "terms");
        if (payer != prisoner) payer.sendSystemMessage(text("terms", jail.name(), jail.entrance().toShortString(),
                currency.format(bail.deposit()), McaCrimeConfig.COMMON.bailHearingDays.get()));
        McaCrime.LOGGER.info("Bail paid sentence={} prisoner={} payer={} deposit={} due={}", sentence, prisoner.getUUID(),
                payer.getUUID(), bail.deposit(), out.due());
        return 1;
    }

    /** The hearing: back at the entrance before the deadline. */
    public static int appear(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var records = PrisonRecords.of(server);
        var bail = records.released(player.getUUID());
        var jail = bail == null || store == null ? null : store.jail(bail.jail());
        if (bail == null || !ServerMutationGate.allows(server) || !player.isAlive() || player.isSpectator()
                || JailService.isJailed(player) || CrimeWorldData.get(server).isCaptive(player.getUUID()))
            return refuse(player, "none");
        // A prison that has closed since cannot hold anybody to a promise to come back to it.
        boolean closed = jail == null || !jail.active();
        if (!closed && (!player.level().dimension().location().equals(jail.dimension())
                || !player.blockPosition().closerThan(jail.entrance(), 8))) {
            player.sendSystemMessage(text("where", jail.name(), jail.entrance().toShortString()));
            return 0;
        }
        if (open(CrimeWorldData.get(server), bail).isEmpty()) {
            finish(server, records, bail, jail, "cleared");
            return 1;
        }
        if (!closed && server.overworld().getGameTime() >= bail.due()) {
            forfeit(server, records, bail, jail);
            return 0;
        }
        // Refund and term change together: the deposit is only due once the prisoner is back inside.
        if (!closed && !JailService.jail(player, Math.max(1, bail.remaining()), null, bail.sentence(), true)) {
            long now = server.overworld().getGameTime();
            records.changeBail(bail, bail.to(PrisonBail.Stage.RELEASED, Math.max(bail.due(), now + DAY)));
            return refuse(player, "no_cell");
        }
        finish(server, records, bail, jail, closed ? "closed" : "returned");
        return 1;
    }

    private static List<CrimeRecord> open(CrimeWorldData data, PrisonBail bail) {
        return bail.cases().stream().map(id -> data.recordById(id).orElse(null))
                .filter(row -> row != null && row.resolution() == Resolution.UNRESOLVED).toList();
    }

    private static void finish(MinecraftServer server, PrisonRecords records, PrisonBail bail,
                               @Nullable PermanentJail jail, String outcome) {
        var next = bail.to(PrisonBail.Stage.REFUND_DUE, Math.max(server.overworld().getGameTime(), bail.created()));
        if (!records.changeBail(bail, next)) return;
        PrisonRecords.log(server, bail.jail(), null, "bail_" + outcome, bail.name());
        tell(server, bail.prisoner(), next, jail, outcome);
        refund(server, records, next);
    }

    private static void refund(MinecraftServer server, PrisonRecords records, PrisonBail bail) {
        var payer = bail.payer() == null ? null : server.getPlayerList().getPlayer(bail.payer());
        if (payer == null || !payer.isAlive()) return;
        var currency = Currencies.active();
        // A pack that changed its currency settles by hand rather than paying out something else.
        if (!currency.id().toString().equals(bail.currency())) return;
        if (bail.deposit() > 0 && !funded(bail, CrimeWorldData.get(server).transaction(depositId(bail)))) return;
        boolean done = bail.deposit() == 0 || EconomicTransactionService.transfer(CrimeWorldData.get(server),
                id("refund", bail.sentence(), bail.created()), TransactionReason.BAIL, bail.currency(), new PurseAccess() {
                    public long available() { return bail.deposit(); }
                    public long debit(long amount, TransactionReason reason) { return amount; }
                    public boolean credit(long amount, TransactionReason reason) {
                        return currency.tryCredit(payer, amount, reason);
                    }
                }, bail.deposit(), false, null, payer.getUUID(), bail.due()).delivered();
        if (done && records.changeBail(bail, bail.to(PrisonBail.Stage.REFUNDED, bail.due())))
            payer.sendSystemMessage(text("refund", currency.format(bail.deposit())));
    }

    public static boolean funded(PrisonBail bail, dev.otectus.mcacrime.economy.account.TransactionReceipt receipt) {
        return receipt != null && receipt.delivered() && receipt.id().equals(depositId(bail))
                && receipt.reason() == TransactionReason.BAIL && bail.currency().equals(receipt.providerId())
                && receipt.amount() == bail.deposit() && bail.payer() != null && bail.payer().equals(receipt.from())
                && receipt.to() == null;
    }

    public static UUID depositId(PrisonBail bail) {
        return id("deposit", bail.sentence(), bail.created());
    }

    private static UUID id(String what, UUID sentence, long created) {
        return UUID.nameUUIDFromBytes(("mcacrime:bail_" + what + "/" + sentence + "/" + created).getBytes(StandardCharsets.UTF_8));
    }

    private static void tell(MinecraftServer server, UUID who, PrisonBail bail, @Nullable PermanentJail jail, String event) {
        var config = McaCrimeConfig.COMMON;
        Object[] args = {jail == null ? "" : jail.name(), jail == null ? "" : jail.entrance().toShortString(),
                Currencies.active().format(bail.deposit()), config.bailHearingDays.get()};
        tellExact(server, who, bail, event, args);
    }

    private static void tellExact(MinecraftServer server, UUID who, PrisonBail bail, String event, Object... args) {
        var online = server.getPlayerList().getPlayer(who);
        if (online != null) online.sendSystemMessage(text(event, args));
        else CrimeNewsService.justiceNotice(server, who, bail.sentence(), "bail", event,
                server.overworld().getGameTime() + 7 * DAY, true, args);
    }

    /** Delivers any pending deposit refund owed to {@code player} immediately upon login. */
    public static void onLogin(ServerPlayer player) {
        var server = player == null ? null : player.getServer();
        if (server == null || !ServerMutationGate.allows(server)) return;
        var records = PrisonRecords.of(server);
        for (var bail : records.bails()) {
            if (bail.stage() == PrisonBail.Stage.REFUND_DUE && player.getUUID().equals(bail.payer()))
                refund(server, records, bail);
        }
    }

    /** Preserves the offline hearing grace window even if the server stops immediately after disconnect. */
    public static void onLogout(ServerPlayer player) {
        var server = player == null ? null : player.getServer();
        if (server == null || server.overworld() == null || !ServerMutationGate.allows(server)) return;
        long now = server.overworld().getGameTime();
        var records = PrisonRecords.of(server);
        var bail = records.released(player.getUUID());
        if (bail != null && bail.due() - now < DAY / 2)
            records.changeBail(bail, bail.to(PrisonBail.Stage.RELEASED, Math.max(bail.due(), now + DAY)));
    }

    /** Resolves offline bail deadlines and pending reviews before any player connects after restart. */
    public static void onServerStarted(MinecraftServer server) {
        if (server == null || server.overworld() == null || !ServerMutationGate.allows(server)) return;
        tick(server, server.overworld().getGameTime());
    }

    static void tick(MinecraftServer server, long now) {
        var data = CrimeWorldData.get(server);
        var records = data.store(PrisonRecords.class);
        for (var bail : records.bails()) {
            switch (bail.stage()) {
                case REQUESTED, OFFERED -> {
                    var store = PermanentJails.store(server);
                    var row = store == null ? null : store.forPrisoner(bail.prisoner(), now).orElse(null);
                    if (!enabled() || now >= bail.due() || row == null || !row.occupied()
                            || !bail.sentence().equals(row.sentenceId()) || !bail.jail().equals(row.jailId())
                            || !records.rules(bail.jail()).bail() || bail.cases().isEmpty()) {
                        var lapsed = bail.to(PrisonBail.Stage.LAPSED, Math.max(now, bail.created()));
                        if (records.changeBail(bail, lapsed)) {
                            var jail = store == null ? null : store.jail(bail.jail());
                            PrisonRecords.log(server, bail.jail(), null, "bail_lapsed", bail.name());
                            tellExact(server, bail.prisoner(), lapsed, "lapsed",
                                    bail.name(), jail == null ? "" : jail.name());
                        }
                    }
                }
                case RELEASED -> {
                    var store = PermanentJails.store(server);
                    var jail = store == null ? null : store.jail(bail.jail());
                    if (jail == null || !jail.active()) {
                        finish(server, records, bail, jail, "closed");
                        continue;
                    }
                    var online = server.getPlayerList().getPlayer(bail.prisoner());
                    var term = online == null ? null : term(online);
                    if (term != null && bail.sentence().equals(term.getSentenceId())) {
                        // The player file is older than the world: the release did not reach it.
                        JailService.release(online, ReleaseReason.BAIL_HEARING);
                    } else if (open(data, bail).isEmpty()) {
                        finish(server, records, bail, jail, "cleared");
                    } else if (online == null) {
                        // Nobody misses a hearing by being offline. They come back to at least half a day.
                        if (bail.due() - now < DAY / 2)
                            records.changeBail(bail, bail.to(PrisonBail.Stage.RELEASED, Math.max(bail.due(), now + DAY)));
                    } else if (JailService.isJailed(online)) {
                        finish(server, records, bail, jail, "rearrested");
                    } else if (now >= bail.due()) {
                        forfeit(server, records, bail, jail);
                    }
                }
                case REFUND_DUE -> refund(server, records, bail);
                default -> { }
            }
        }
    }

    private static void forfeit(MinecraftServer server, PrisonRecords records, PrisonBail bail, @Nullable PermanentJail jail) {
        var next = bail.to(PrisonBail.Stage.FORFEITED, Math.max(server.overworld().getGameTime(), bail.created()));
        if (!records.changeBail(bail, next)) return;
        PrisonRecords.log(server, bail.jail(), null, "bail_forfeited", bail.name());
        tell(server, bail.prisoner(), next, jail, "forfeit");
        if (bail.payer() != null && !bail.payer().equals(bail.prisoner())) {
            tellExact(server, bail.payer(), next, "forfeited",
                    bail.name(), jail == null ? "" : jail.name(), Currencies.active().format(bail.deposit()));
        }
        McaCrime.LOGGER.info("Bail forfeited sentence={} prisoner={} deposit={}", bail.sentence(), bail.prisoner(), bail.deposit());
    }
}
