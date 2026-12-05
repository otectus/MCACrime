package dev.otectus.mcacrime.item.creative;

import dev.otectus.mcacrime.locks.LockInteractions;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/**
 * An operator key that opens any lock and any restraint family.
 *
 * <p>Gated by {@link CreativeAuthorization}, for the same reason the cutter is: a master key that
 * works for whoever picked it up is a master key for the server's safes.
 */
public class CreativeKeyItem extends Item {

    public CreativeKeyItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        InteractionResult result = LockInteractions.useOnBlock(context);
        return result == InteractionResult.PASS ? super.useOn(context) : result;
    }
}
