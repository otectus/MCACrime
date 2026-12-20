package dev.otectus.mcacrime.economy;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.economy.account.PurseAccess;
import dev.otectus.mcacrime.enforcement.GuardChallengeService;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.memory.CrimeMemoryService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** A request is a short-lived quote, never a debit or an escrow. Disconnect invalidates consent. */
public final class FineHelp {
    private FineHelp() {}
    private record Offer(UUID id, UUID source, UUID debtor, java.lang.ref.WeakReference<ServerPlayer> session, SettlementQuote quote, Currency currency) {}
    private static final Map<ServerPlayer, Offer> offers = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> cooldowns = new WeakHashMap<>();

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("helpfine")
                .then(Commands.literal("request").then(Commands.argument("helper", EntityArgument.player())
                        .executes(ctx -> request(ctx.getSource().getPlayerOrException(), EntityArgument.getPlayer(ctx, "helper"), null))))
                .then(Commands.literal("family").executes(ctx -> request(ctx.getSource().getPlayerOrException(), null, null))
                        .then(Commands.argument("resident", UuidArgument.uuid()).executes(ctx ->
                                request(ctx.getSource().getPlayerOrException(), null, UuidArgument.getUuid(ctx, "resident")))))
                .then(Commands.literal("pay").then(Commands.argument("id", UuidArgument.uuid())
                        .executes(ctx -> pay(ctx.getSource().getPlayerOrException(), UuidArgument.getUuid(ctx, "id")))))
                .then(Commands.literal("cancel").then(Commands.argument("id", UuidArgument.uuid())
                        .executes(ctx -> cancel(ctx.getSource().getPlayerOrException(), UuidArgument.getUuid(ctx, "id")))));
    }

    private static MutableComponent text(String key, Object... args) {
        return Component.translatable("mcacrime.helpfine." + key, args);
    }

    private static MutableComponent action(String verb, UUID id) {
        return text(verb).withStyle(s -> s.withColor(net.minecraft.ChatFormatting.GOLD).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/crime helpfine " + verb + " " + id)));
    }

    private static int refuse(ServerPlayer actor) {
        actor.sendSystemMessage(text("unavailable"));
        return 0;
    }

    private static boolean close(ServerPlayer debtor, LivingEntity source) {
        return debtor != null && source != null && debtor != source && debtor.isAlive() && source.isAlive()
                && !debtor.isSpectator() && !source.isSpectator() && debtor.level() == source.level()
                && debtor.distanceToSqr(source) <= 64 && debtor.hasLineOfSight(source);
    }

    private static SettlementQuote quote(ServerPlayer debtor, long now) {
        var server = debtor.serverLevel().getServer();
        var data = CrimeWorldData.get(server);
        if (!McaCrimeConfig.COMMON.fineHelp.get() || !ServerMutationGate.allows(server)
                || GuardChallengeService.open(debtor.getUUID()) != null || data.isCaptive(debtor.getUUID())) return null;
        var quote = SettlementPolicy.quote(data, debtor.getUUID(), CrimeState.getHeat(debtor),
                CrimeState.getBand(debtor), List.of(), false, now);
        return quote.ok() && quote.amount() > 0 && !quote.cases().isEmpty() ? quote : null;
    }

    static boolean matches(SettlementQuote offered, SettlementQuote current, long now) {
        return offered != null && current != null && !offered.expired(now) && offered.ok() && current.ok()
                && offered.offender().equals(current.offender()) && offered.cases().equals(current.cases())
                && offered.amount() == current.amount() && offered.heat() == current.heat()
                && offered.heatCleared() == current.heatCleared();
    }

    private static UUID dailyId(UUID villager, long now) {
        return UUID.nameUUIDFromBytes(("mcacrime:fine_help/" + villager + "/" + now / 24000L).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean willing(ServerPlayer debtor, Villager resident, long amount, long now) {
        var server = debtor.serverLevel().getServer();
        var data = CrimeWorldData.get(server);
        if (amount > McaCrimeConfig.COMMON.familyFineLimit.get() || !close(debtor, resident)
                || data.isCaptive(resident.getUUID()) || data.transaction(dailyId(resident.getUUID(), now)) != null
                || !dev.otectus.mcacrime.facility.PrisonVisits.canHelp(debtor, resident)
                || McaHandles.hearts(resident, debtor) < 30) return false;
        var savings = CrimeMemoryService.householdSavings(server, resident.getUUID(), now / 24000L);
        return savings != null && amount <= savings.balance() / 2;
    }

    private static int request(ServerPlayer debtor, ServerPlayer helper, UUID resident) {
        var level = debtor.serverLevel();
        long now = level.getServer().overworld().getGameTime();
        if (now < cooldowns.getOrDefault(debtor, 0L)) return refuse(debtor);
        cooldowns.put(debtor, now + 100);
        var quote = quote(debtor, now);
        if (quote == null) return refuse(debtor);
        LivingEntity source = helper;
        if (source == null && McaCrimeConfig.COMMON.familyFineLimit.get() > 0)
            source = level.getEntitiesOfClass(Villager.class, debtor.getBoundingBox().inflate(8)).stream()
                    .filter(v -> resident == null || resident.equals(v.getUUID())).limit(16).filter(v -> willing(debtor, v, quote.amount(), now)).findFirst().orElse(null);
        if (!close(debtor, source)) return refuse(debtor);
        var signer = helper == null ? debtor : helper;
        var existing = offers.get(signer);
        if (existing != null && !existing.quote().expired(now)) return refuse(debtor);
        var offer = new Offer(UUID.randomUUID(), source.getUUID(), debtor.getUUID(), new java.lang.ref.WeakReference<>(debtor), quote, Currencies.active());
        offers.put(signer, offer);
        var message = text("offer", source.getDisplayName(), debtor.getDisplayName(), offer.currency().format(quote.amount()));
        if (signer != debtor) debtor.sendSystemMessage(message.copy().append(" ").append(action("cancel", offer.id())));
        signer.sendSystemMessage(message.append(" ").append(action("pay", offer.id())).append(" ").append(action("cancel", offer.id())));
        return 1;
    }

    private static int cancel(ServerPlayer actor, UUID id) {
        boolean removed = offers.entrySet().removeIf(entry -> entry.getValue().id().equals(id)
                && (entry.getKey() == actor || actor.getUUID().equals(entry.getValue().debtor())));
        if (!removed) return refuse(actor);
        actor.sendSystemMessage(text("cancelled"));
        return 1;
    }

    private static int pay(ServerPlayer signer, UUID id) {
        var offer = offers.get(signer);
        if (offer == null || !offer.id().equals(id)) return refuse(signer);
        offers.remove(signer);
        var level = signer.serverLevel();
        var server = level.getServer();
        long now = server.overworld().getGameTime();
        var debtor = server.getPlayerList().getPlayer(offer.debtor());
        if (!(level.getEntity(offer.source()) instanceof LivingEntity source) || debtor != offer.session().get() || !close(debtor, source)
                || Currencies.active() != offer.currency() || !matches(offer.quote(), quote(debtor, now), now))
            return refuse(signer);
        var data = CrimeWorldData.get(server);
        UUID receipt = id;
        FineService.Purse purse;
        if (source == signer) {
            if (data.isCaptive(signer.getUUID())) return refuse(signer);
            purse = amount -> FineService.charge(data, id, signer, amount, now);
        } else if (signer == debtor && source instanceof Villager resident && willing(debtor, resident, offer.quote().amount(), now)) {
            var savings = CrimeMemoryService.householdSavings(server, resident.getUUID(), now / 24000L);
            UUID daily = dailyId(resident.getUUID(), now);
            receipt = daily;
            purse = amount -> EconomicTransactionService.transfer(data, daily, TransactionReason.FINE,
                    offer.currency().id().toString(), new PurseAccess() {
                        public long available() { return savings.balance(); }
                        public long debit(long amount, TransactionReason reason) {
                            return amount > savings.balance() / 2 ? 0 : savings.withdraw((int) amount);
                        }
                        public boolean credit(long amount, TransactionReason reason) { return true; }
                    }, amount, false, resident.getUUID(), null, now).delivered();
        } else return refuse(signer);
        var payment = FineService.settle(debtor, offer.quote(), receipt, purse);
        if (!payment.paid()) return refuse(signer);
        var message = text("receipt", source.getDisplayName(), debtor.getDisplayName(),
                offer.currency().format(payment.amount()), receipt.toString());
        debtor.sendSystemMessage(message);
        if (signer != debtor) signer.sendSystemMessage(message);
        UUID settled = receipt;
        dev.otectus.mcacrime.incident.IncidentNotifications.safely(() -> {
            // Keep hover metadata and click events out of persistent mail.
            Object[] details = {source.getName().getString(), debtor.getName().getString(),
                    offer.currency().format(payment.amount()), settled.toString()};
            dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, debtor.getUUID(), settled,
                    "helpfine", "receipt", now + 168000L, false, details);
            if (signer != debtor) dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server,
                    signer.getUUID(), settled, "helpfine", "receipt", now + 168000L, false, details);
        });
        return 1;
    }
}
