package dev.otectus.mcacrime.economy.account;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.Currency;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.level.ServerPlayer;

import org.jetbrains.annotations.Nullable;
import java.util.UUID;

/**
 * Sole writer for finite purse/treasury transfers, and the only place a {@link TransactionReceipt} is
 * minted.
 *
 * <p>The order below is the whole class, and it is the reverse of what the code used to do. A
 * transfer used to claim its id, debit, and then credit blind: the claim said "this will happen", the
 * credit was unchecked, and a credit that failed left an id marked as spent with the money nowhere.
 * A PREPARED receipt now reserves capacity before any provider call. SOURCE_DEBITED is written
 * before credit, and the outcome of the credit is what closes the
 * receipt. A credit that fails or throws leaves {@link TransactionReceipt.State#NEEDS_RECONCILIATION}
 * and is never retried automatically — replaying a non-idempotent credit is how money is minted.
 *
 * <p>This is not exactly-once and the receipt's javadoc says where the remaining window is.
 */
public final class EconomicTransactionService {

    private EconomicTransactionService() {
    }

    /**
     * The core transfer, over a {@link PurseAccess} and nothing else.
     *
     * @param requested    the amount to move
     * @param allowPartial true when moving less than asked is a success (a mugging takes what is
     *                     there); false when the transfer is all-or-nothing (a fine, a ransom)
     * @return the receipt. Never null; {@link TransactionReceipt#delivered()} is the only success test
     */
    public static synchronized TransactionReceipt transfer(CrimeWorldData world, UUID transactionId,
                                                           TransactionReason reason, String providerId,
                                                           PurseAccess access, long requested,
                                                           boolean allowPartial, @Nullable UUID from,
                                                           @Nullable UUID to, long now) {
        TransactionReceipt prepared = new TransactionReceipt(transactionId,
                TransactionReceipt.State.PREPARED, providerId, Math.max(0L, requested), reason, from, to,
                payloadHash(transactionId, requested, from, to) ^ (allowPartial ? Long.MIN_VALUE : 0L), now);
        if (!ServerMutationGate.allows(world) || transactionId == null || access == null || requested <= 0L
                || providerId == null || reason == null) {
            return prepared.withState(TransactionReceipt.State.REJECTED, now);
        }

        // A transfer that has already been attempted is answered from its receipt, whatever that
        // receipt says. That includes NEEDS_RECONCILIATION: an ambiguous credit is precisely the one
        // that must not be run a second time.
        TransactionReceipt existing = world.transaction(transactionId);
        if (existing != null) {
            return existing.payloadHash() == prepared.payloadHash() && existing.reason() == reason
                    && java.util.Objects.equals(existing.providerId(), providerId)
                    && java.util.Objects.equals(existing.from(), from) && java.util.Objects.equals(existing.to(), to)
                    ? existing : prepared.withState(TransactionReceipt.State.REJECTED, now);
        }
        if (world.hasTransactionReceipt(transactionId)) {
            // A pre-0.6.0 id, recorded when only "used" could be expressed. Nothing more is knowable.
            return prepared.withState(TransactionReceipt.State.REJECTED, now);
        }
        if (!world.putTransaction(prepared).stored()) return prepared.withState(TransactionReceipt.State.REJECTED, now);
        long debited;
        try {
            if (!allowPartial && access.available() < requested) {
                world.cancelPreparedTransaction(prepared);
                return prepared.withState(TransactionReceipt.State.REJECTED, now);
            }
            if (!prepared.equals(world.transaction(transactionId)))
                return prepared.withState(TransactionReceipt.State.REJECTED, now);
            debited = access.debit(requested, reason);
        } catch (RuntimeException failure) {
            var unknown = prepared.withState(TransactionReceipt.State.NEEDS_RECONCILIATION, now);
            world.putTransaction(unknown);
            McaCrime.LOGGER.error("Transfer {} failed before the debit returned; retaining its reservation", transactionId, failure);
            return unknown;
        }
        if (debited <= 0L) {
            // Nothing moved, so nothing is persisted: the id stays free and the caller may re-quote.
            world.cancelPreparedTransaction(prepared);
            return prepared.withState(TransactionReceipt.State.REJECTED, now);
        }

        TransactionReceipt debitedReceipt = new TransactionReceipt(transactionId,
                TransactionReceipt.State.SOURCE_DEBITED, providerId, debited, reason, from, to,
                prepared.payloadHash(), now);
        world.putTransaction(debitedReceipt);
        world.recordTransactionReceipt(transactionId);
        world.setDirty(); // schedules saving; this is not an atomic commit with the provider
        if (debited > requested || !allowPartial && debited != requested) {
            var unknown = debitedReceipt.withState(TransactionReceipt.State.NEEDS_RECONCILIATION, now);
            world.putTransaction(unknown);
            return unknown;
        }

        boolean credited;
        try {
            credited = access.credit(debited, reason);
        } catch (RuntimeException e) {
            McaCrime.LOGGER.error("MCA: Crime debited {} for transaction {} and the credit threw. The "
                    + "receipt is held for reconciliation and will not be retried.", debited, transactionId, e);
            credited = false;
        }
        TransactionReceipt closed = debitedReceipt.withState(credited
                ? TransactionReceipt.State.DELIVERED
                : TransactionReceipt.State.NEEDS_RECONCILIATION, now);
        world.putTransaction(closed);
        if (!credited) {
            McaCrime.LOGGER.warn("MCA: Crime holds an undelivered transfer of {} (transaction {}); it is "
                    + "recorded as needing reconciliation and no retry will be attempted.", debited, transactionId);
        }
        return closed;
    }

    /**
     * A villager's purse paying a player.
     *
     * <p>Partial by design: a mugging that finds four emeralds where it wanted ten takes four.
     *
     * @return how much actually reached the player, which is zero on any failure
     */
    public static int transferPurseToPlayer(CrimeWorldData world, UUID transactionId,
                                            TransactionReason reason, VillagerPurse purse,
                                            ServerPlayer player, int requested, long now) {
        if (purse == null || player == null) {
            return 0;
        }
        Currency currency = Currencies.active();
        TransactionReceipt receipt = transfer(world, transactionId, reason, currency.id().toString(), purseAccess(purse, player, currency),
                requested, true, null, player.getUUID(), now);
        return receipt.delivered() ? (int) Math.min(Integer.MAX_VALUE, receipt.amount()) : 0;
    }

    /** A village treasury paying a player. All-or-nothing: a partial ransom refund is not a refund. */
    public static boolean transferTreasuryToPlayer(CrimeWorldData world, UUID transactionId,
                                                   TransactionReason reason, String treasury,
                                                   long initialBalance, ServerPlayer player, long amount,
                                                   long now) {
        if (player == null || world == null) {
            return false;
        }
        Currency currency = Currencies.active();
        return transfer(world, transactionId, reason, currency.id().toString(),
                treasuryAccess(world, treasury, initialBalance, player, currency), amount, false, null,
                player.getUUID(), now).delivered();
    }

    /** One player paying another. All-or-nothing. */
    public static boolean transferPlayerToPlayer(CrimeWorldData world, UUID transactionId,
                                                 TransactionReason reason, ServerPlayer payer,
                                                 ServerPlayer recipient, long amount, long now) {
        if (payer == null || recipient == null) {
            return false;
        }
        Currency currency = Currencies.active();
        return transfer(world, transactionId, reason, currency.id().toString(), playerAccess(payer, recipient, currency), amount,
                false, payer.getUUID(), recipient.getUUID(), now).delivered();
    }

    /** A villager's funded household savings purse paying into an NPC captor's escrow account. All-or-nothing. */
    public static TransactionReceipt transferVillagerSavingsToNpcEscrow(
            CrimeWorldData world, UUID transactionId, TransactionReason reason,
            UUID payerVillager, VillagerPurse savings, UUID npcCaptor, long amount, long now) {
        Currency currency = Currencies.active();
        String provider = currency.id().toString();
        if (world == null || payerVillager == null || savings == null || npcCaptor == null || amount <= 0L) {
            return new TransactionReceipt(transactionId, TransactionReceipt.State.REJECTED, provider,
                    Math.max(0L, amount), reason, payerVillager, npcCaptor, 0L, now);
        }
        return transfer(world, transactionId, reason, provider,
                savingsToEscrowAccess(world, savings, npcCaptor),
                amount, false, payerVillager, npcCaptor, now);
    }

    /** A human player paying into an NPC captor's escrow account. All-or-nothing. */
    public static TransactionReceipt transferPlayerToNpcEscrow(
            CrimeWorldData world, UUID transactionId, TransactionReason reason,
            ServerPlayer payer, UUID npcCaptor, long amount, long now) {
        Currency currency = Currencies.active();
        String provider = currency.id().toString();
        if (world == null || payer == null || npcCaptor == null || amount <= 0L) {
            return new TransactionReceipt(transactionId, TransactionReceipt.State.REJECTED, provider,
                    Math.max(0L, amount), reason, payer == null ? null : payer.getUUID(), npcCaptor, 0L, now);
        }
        return transfer(world, transactionId, reason, provider,
                playerToEscrowAccess(world, payer, npcCaptor, currency),
                amount, false, payer.getUUID(), npcCaptor, now);
    }

    /** A village treasury paying into an NPC captor's escrow account. All-or-nothing. */
    public static TransactionReceipt transferTreasuryToNpcEscrow(
            CrimeWorldData world, UUID transactionId, TransactionReason reason,
            String treasury, long initialBalance, UUID npcCaptor, long amount, long now) {
        Currency currency = Currencies.active();
        String provider = currency.id().toString();
        if (world == null || treasury == null || npcCaptor == null || amount <= 0L) {
            return new TransactionReceipt(transactionId, TransactionReceipt.State.REJECTED, provider,
                    Math.max(0L, amount), reason, null, npcCaptor, 0L, now);
        }
        return transfer(world, transactionId, reason, provider,
                treasuryToEscrowAccess(world, treasury, initialBalance, npcCaptor),
                amount, false, null, npcCaptor, now);
    }

    // ------------------------------------------------------------------ bindings

    private static PurseAccess savingsToEscrowAccess(CrimeWorldData world, VillagerPurse savings, UUID npcCaptor) {
        return new PurseAccess() {
            @Override
            public long available() {
                return Math.max(0L, savings.balance());
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                if (amount > Integer.MAX_VALUE || savings.balance() < amount) {
                    return 0L;
                }
                int withdrawn = savings.withdraw((int) amount);
                if (withdrawn > 0) {
                    world.setDirty();
                }
                return withdrawn;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return world.creditNpcRansomEscrow(npcCaptor, amount);
            }
        };
    }

    private static PurseAccess playerToEscrowAccess(CrimeWorldData world, ServerPlayer payer,
                                                     UUID npcCaptor, Currency currency) {
        return new PurseAccess() {
            @Override
            public long available() {
                return currency.balance(payer);
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return currency.tryCharge(payer, amount, reason) ? amount : 0L;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return world.creditNpcRansomEscrow(npcCaptor, amount);
            }
        };
    }

    private static PurseAccess treasuryToEscrowAccess(CrimeWorldData world, String treasury,
                                                       long initialBalance, UUID npcCaptor) {
        return new PurseAccess() {
            @Override
            public long available() {
                return world.treasuryBalance(treasury, initialBalance);
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return world.withdrawTreasury(treasury, amount, initialBalance) ? amount : 0L;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return world.creditNpcRansomEscrow(npcCaptor, amount);
            }
        };
    }

    private static PurseAccess purseAccess(VillagerPurse purse, ServerPlayer player, Currency currency) {
        return new PurseAccess() {
            @Override
            public long available() {
                return Math.max(0L, purse.balance());
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return purse.withdraw((int) Math.min(Integer.MAX_VALUE, Math.max(0L, amount)));
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return currency.tryCredit(player, amount, reason);
            }
        };
    }

    private static PurseAccess treasuryAccess(CrimeWorldData world, String treasury, long initialBalance,
                                              ServerPlayer player, Currency currency) {
        return new PurseAccess() {
            @Override
            public long available() {
                return world.treasuryBalance(treasury, initialBalance);
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return world.withdrawTreasury(treasury, amount, initialBalance) ? amount : 0L;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return currency.tryCredit(player, amount, reason);
            }
        };
    }

    private static PurseAccess playerAccess(ServerPlayer payer, ServerPlayer recipient, Currency currency) {
        return new PurseAccess() {
            @Override
            public long available() {
                return currency.balance(payer);
            }

            @Override
            public long debit(long amount, TransactionReason reason) {
                return currency.tryCharge(payer, amount, reason) ? amount : 0L;
            }

            @Override
            public boolean credit(long amount, TransactionReason reason) {
                return currency.tryCredit(recipient, amount, reason);
            }
        };
    }

    /**
     * A cheap identity for what this transfer was supposed to move, stored on the receipt.
     *
     * <p>Not a cryptographic digest and not trying to be: its only job is to let an operator reading a
     * reconciliation queue tell two receipts that look alike apart, and to catch a receipt whose
     * amount or parties were edited underneath it.
     */
    private static long payloadHash(@Nullable UUID transactionId, long amount, @Nullable UUID from,
                                    @Nullable UUID to) {
        long hash = amount * 31L;
        hash = hash * 31L + (transactionId == null ? 0L : transactionId.hashCode());
        hash = hash * 31L + (from == null ? 0L : from.hashCode());
        hash = hash * 31L + (to == null ? 0L : to.hashCode());
        return hash;
    }
}
