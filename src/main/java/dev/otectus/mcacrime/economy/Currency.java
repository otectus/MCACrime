package dev.otectus.mcacrime.economy;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;

/**
 * An abstract currency for fines/bail/ransom/theft (spec §11.5), so the emerald default can be swapped
 * for an economy mod without touching any of the logic that spends it. Charges must be <b>atomic</b>:
 * a failed charge leaves the player's balance untouched (no partial deduction).
 *
 * <p>0.5.1 widens the interface because theft needs something fines never did: the ability to take
 * <em>as much as is there</em> and be told how much that was. {@link #debit} is therefore the
 * primitive and {@link #tryCharge} is a default written on top of it, rather than the other way
 * round — a mugging that finds four emeralds where it wanted ten must take four and say so, while a
 * fine that cannot be paid in full must take nothing at all.
 *
 * <p>{@link #toStacks} exists for the one thing an abstract balance cannot do: fall on the ground.
 * A currency with no item form returns an empty list, and callers credit a player directly instead.
 */
public interface Currency {

    /** Registry-style identity, matched against {@code integrations.currencyId}. */
    ResourceLocation id();

    long balance(ServerPlayer player);

    /**
     * Removes up to {@code requested} and returns how much was actually removed (never negative,
     * never more than the balance). A non-positive request removes nothing and returns 0.
     */
    long debit(ServerPlayer player, long requested, TransactionReason reason);

    /** Gives {@code amount} to the player. A non-positive amount does nothing. */
    void credit(ServerPlayer player, long amount, TransactionReason reason);

    /** How this currency reads to a player: 12 emeralds, or whatever the implementation calls it. */
    Component format(long amount);

    /**
     * The item form of {@code amount}, for dropping it on the ground. Empty for a currency that has
     * no item form; callers must then credit a player directly rather than silently losing it.
     */
    List<ItemStack> toStacks(long amount);

    /** Whether {@link #toStacks} can produce anything. */
    default boolean hasItemForm() {
        return true;
    }

    /**
     * Whether this currency supports NPC-backed household savings and escrow settlement for NPC
     * kidnapping ransoms. Providers that cannot settle off-player accounts override this to false.
     */
    default boolean supportsNpcTransactions() {
        return true;
    }

    /**
     * How many stacks {@link #toStacks} would produce for {@code amount}, <b>without producing them</b>.
     *
     * <p>Asked by anything that has a slot budget to spend — a merchant offer has two cost slots and
     * one payout slot — so an amount too large to fit is refused before a list of a million stacks is
     * built for it. The default assumes a 64-stack item form, which is what an item currency almost
     * always has; anything that stacks differently, or does not stack at all, should say so here.
     */
    default long stacksNeeded(long amount) {
        return ItemCurrencyMath.stacksNeeded(amount, 64);
    }

    /**
     * Atomically removes {@code amount} if affordable; returns false (and changes nothing) otherwise.
     *
     * <p>Default rather than abstract so an implementer only has to get {@link #debit} right. The
     * balance check happens first, so the debit below it can never come up short.
     */
    default boolean tryCharge(ServerPlayer player, long amount) {
        return tryCharge(player, amount, TransactionReason.OTHER);
    }

    /**
     * Credits {@code amount} and says whether it arrived (0.6.0).
     *
     * <p>{@link #credit} returns nothing, so a caller that had already taken the money off somebody
     * else had no way to find out that it never landed. An implementation is third-party code — an
     * economy mod's bank, a bridge over a database — and third-party code throws. Catching that here
     * is what turns an exception mid-transfer into a receipt somebody can repair rather than a stack
     * trace and a quietly deleted balance.
     *
     * @return false when nothing arrived, in which case the caller still owes the amount
     */
    default boolean tryCredit(ServerPlayer player, long amount, TransactionReason reason) {
        if (amount <= 0L) {
            return true;
        }
        try {
            credit(player, amount, reason);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Credits {@code amount} without ever dropping anything on the ground, and reports the remainder.
     *
     * <p>Credit without ever dropping on the ground; returns the undelivered remainder, or -1 when the
     * outcome is unknown. A bounty payout needs this distinction and {@link #tryCredit} cannot express
     * it: a receipt can re-queue an exact remainder for next login, but a stack left on the floor of a
     * cave is money the ledger thinks was paid.
     *
     * <p>The default is the honest answer for a currency with no item form — an abstract balance
     * cannot overflow, so it either all arrived or the outcome is unknown.
     *
     * @return 0 when everything arrived, the amount still owed when some did not, -1 when unknown
     */
    default long creditBounded(ServerPlayer player, long amount, TransactionReason reason) {
        return tryCredit(player, amount, reason) ? 0L : -1L;
    }

    /**
     * The registry id of the item this currency is physically made of, when it is made of one.
     *
     * <p>Recorded on a queued receipt, so a payment earned while the server charged in gold nuggets is
     * still owed in gold nuggets after the operator switches to emeralds. Empty for a virtual balance.
     */
    default Optional<ResourceLocation> itemForm() {
        return Optional.empty();
    }

    /** {@link #tryCharge(ServerPlayer, long)} with a stated reason. */
    default boolean tryCharge(ServerPlayer player, long amount, TransactionReason reason) {
        if (amount <= 0L) {
            return true;
        }
        if (balance(player) < amount) {
            return false; // atomic: charge nothing on insufficient funds
        }
        return debit(player, amount, reason) >= amount;
    }
}
