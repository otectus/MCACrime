package dev.otectus.mcacrime.block.entity;

import net.minecraft.core.HolderLookup;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.audio.CrimeSounds;
import dev.otectus.mcacrime.block.CordSnareBlock;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.detention.DetentionService;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.restraint.ApplicationTransaction;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import dev.otectus.mcacrime.restraint.RestraintFamily;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.restraint.RigProfile;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * A cord snare's state (0.8.0 review H4): its payload, the player who armed it, and whether it is armed, empty or
 * spent.
 *
 * <h2>The rules</h2>
 * <ul>
 *   <li>One real restraint item is the payload. Loading moves it from the player's hand into the snare; springing
 *       moves it onto the victim's legs (or arms) through the ordinary application, which records the snare as the
 *       applier and its owner as the accountable actor. A refused application consumes nothing. Breaking the snare
 *       gives the payload back only if it has not been spent, so the same item can never come back twice.</li>
 *   <li>A snare springs only while the player who armed it is online. It never catches its owner, a spectator, a
 *       child, a guard or somebody already held in a device; the ordinary restraint rules, including the server's
 *       vulnerability gates, decide everybody else. There is no trap-specific exemption from them.</li>
 *   <li>Catching somebody is a capture: lawful only when the owner is an on-duty officer whose current task names
 *       that exact person; otherwise the ordinary capture rules make it a kidnapping by the owner.</li>
 *   <li>Every load, disarm and spring bumps the generation, so nothing pinned to an older arming can act.</li>
 * </ul>
 */
public class CordSnareBlockEntity extends BlockEntity {

    /** What the snare is doing. */
    public enum State {
        EMPTY, ARMED, SPENT;

        static State parse(String raw) {
            for (State state : values()) {
                if (state.name().equalsIgnoreCase(raw)) {
                    return state;
                }
            }
            return EMPTY;
        }
    }

    /** How long a subject the snare refused is left alone before it tries again. */
    private static final long REFUSAL_COOLDOWN_TICKS = 40L;
    /** How close to the snare's middle somebody's feet must be. */
    private static final double TRIGGER_RADIUS = 0.45D;

    private ItemStack payload = ItemStack.EMPTY;
    @Nullable
    private UUID owner;
    private String ownerName = "";
    private State state = State.EMPTY;
    private long generation;
    @Nullable
    private UUID lastRefused;
    private long lastRefusedAt = Long.MIN_VALUE;

    public CordSnareBlockEntity(BlockPos pos, BlockState state) {
        super(CrimeBlockEntities.CORD_SNARE.get(), pos, state);
    }

    public State state() {
        return state;
    }

    public long generation() {
        return generation;
    }

    // --- the player ------------------------------------------------------------------------------------------

    public InteractionResult use(ServerPlayer actor, InteractionHand hand, BlockPos pos, BlockState blockState) {
        ItemStack held = actor.getItemInHand(hand);
        if (held.isEmpty() && actor.isCrouching()) {
            return disarm(actor, pos, blockState);
        }
        if (held.isEmpty()) {
            inspect(actor);
            return InteractionResult.CONSUME;
        }
        if (slotFor(held, null).isPresent()) {
            return load(actor, hand, held, pos, blockState);
        }
        return InteractionResult.PASS;
    }

    private InteractionResult load(ServerPlayer actor, InteractionHand hand, ItemStack held, BlockPos pos,
                                   BlockState blockState) {
        if (!enabled()) {
            actor.displayClientMessage(Component.translatable("mcacrime.snare.disabled"), true);
            return InteractionResult.CONSUME;
        }
        if (!payload.isEmpty()) {
            actor.displayClientMessage(Component.translatable("mcacrime.snare.full", payload.getHoverName()), true);
            return InteractionResult.CONSUME;
        }
        if (!ServerMutationGate.allows(actor.getServer())) {
            return InteractionResult.FAIL;
        }
        payload = held.copyWithCount(1);
        if (!actor.getAbilities().instabuild) {
            held.shrink(1);
        }
        owner = actor.getUUID();
        ownerName = actor.getGameProfile().getName();
        state = State.ARMED;
        generation++;
        setArmed(blockState, pos, true);
        CrimeSounds.snareSet(level, pos);
        actor.displayClientMessage(Component.translatable("mcacrime.snare.armed", payload.getHoverName()), true);
        return InteractionResult.CONSUME;
    }

    private InteractionResult disarm(ServerPlayer actor, BlockPos pos, BlockState blockState) {
        if (payload.isEmpty()) {
            state = State.EMPTY;
            setArmed(blockState, pos, false);
            actor.displayClientMessage(Component.translatable("mcacrime.snare.empty"), true);
            return InteractionResult.CONSUME;
        }
        ItemStack back = payload;
        payload = ItemStack.EMPTY;
        state = State.EMPTY;
        generation++;
        setArmed(blockState, pos, false);
        boolean mine = actor.getUUID().equals(owner);
        // The owner takes their restraint back. Anybody else springs it harmlessly: the item drops where it is,
        // so disarming a stranger's trap is not a way to take their gear into your own inventory.
        if (!mine || !actor.getInventory().add(back)) {
            Containers.dropItemStack(level, pos.getX() + 0.5D, pos.getY() + 0.2D, pos.getZ() + 0.5D, back);
        }
        owner = null;
        ownerName = "";
        CrimeSounds.snareSet(level, pos);
        actor.displayClientMessage(Component.translatable("mcacrime.snare.disarmed"), true);
        return InteractionResult.CONSUME;
    }

    private void inspect(ServerPlayer actor) {
        Component who = owner == null ? Component.translatable("mcacrime.snare.nobody")
                : actor.getUUID().equals(owner) ? Component.translatable("mcacrime.snare.you")
                : Component.literal(ownerName.isEmpty() ? "?" : ownerName);
        Component line = switch (state) {
            case ARMED -> Component.translatable("mcacrime.snare.inspect.armed", payload.getHoverName(), who);
            case SPENT -> Component.translatable("mcacrime.snare.inspect.spent");
            case EMPTY -> Component.translatable("mcacrime.snare.inspect.empty");
        };
        actor.displayClientMessage(line, true);
    }

    // --- springing ---------------------------------------------------------------------------------------------

    /** Somebody is inside the snare's block. Springs at most once, on an eligible subject in its middle. */
    public void stepped(ServerLevel level, BlockPos pos, BlockState blockState, LivingEntity subject) {
        if (state != State.ARMED || payload.isEmpty() || owner == null || !enabled()) {
            return;
        }
        ServerPlayer armedBy = level.getServer().getPlayerList().getPlayer(owner);
        if (armedBy == null) {
            return; // the owner is away: the snare holds its payload and does not spring
        }
        if (subject == armedBy || subject.isSpectator() || !subject.isAlive() || subject.isBaby()
                || dev.otectus.mcacrime.detect.EntitySelectors.isResponder(subject)
                || McaCompat.isMcaVillager(subject) && !McaCompat.isAdult(subject)
                || !RestraintService.restrainable(subject)) {
            return;
        }
        double dx = subject.getX() - (pos.getX() + 0.5D);
        double dz = subject.getZ() - (pos.getZ() + 0.5D);
        if (dx * dx + dz * dz > TRIGGER_RADIUS * TRIGGER_RADIUS || subject.getY() > pos.getY() + 0.5D) {
            return;
        }
        long now = level.getGameTime();
        if (subject.getUUID().equals(lastRefused) && now - lastRefusedAt < REFUSAL_COOLDOWN_TICKS) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        if (!ServerMutationGate.allows(level.getServer())
                || DetentionService.forSubject(data, subject.getUUID()).isPresent()) {
            return;
        }
        RestraintSlot slot = slotFor(payload, subject).orElse(null);
        if (slot == null) {
            refuse(subject, now);
            return;
        }
        boolean lawful = dev.otectus.mcacrime.guard.GuardAuthority.mayDetain(armedBy, subject);
        ApplicationTransaction.Result result = RestraintService.applyFromTrap(level, pos, subject, payload, slot,
                armedBy.getUUID(), lawful);
        if (!result.applied()) {
            refuse(subject, now);
            return;
        }
        // The payload is now what the victim wears; the snare has nothing left to give back.
        payload = ItemStack.EMPTY;
        state = State.SPENT;
        generation++;
        setArmed(blockState, pos, false);
        CrimeSounds.snareSprung(level, pos);
        CustodyTransitionService.onTrapSprung(armedBy, subject, lawful);
        armedBy.sendSystemMessage(Component.translatable("mcacrime.snare.caught", subject.getDisplayName()));
    }

    private void refuse(LivingEntity subject, long now) {
        lastRefused = subject.getUUID();
        lastRefusedAt = now;
    }

    /** The slot a payload goes on: legs first, the arms where the item has no leg form. */
    static Optional<RestraintSlot> slotFor(ItemStack stack, @Nullable LivingEntity subject) {
        RestraintFamily family = CrimeItems.familyFor(stack).orElse(null);
        if (family == null) {
            return Optional.empty();
        }
        RigProfile rig = subject == null ? null : RestraintService.rig(subject);
        var state = subject == null ? null : RestraintService.state(subject);
        for (RestraintSlot slot : new RestraintSlot[]{RestraintSlot.LEGS, RestraintSlot.ARMS}) {
            if (ApplicationTransaction.definitionFor(family, slot).isEmpty()) {
                continue;
            }
            if (rig != null && !rig.supports(slot) || state != null && state.occupied(slot)) {
                continue;
            }
            return Optional.of(slot);
        }
        return Optional.empty();
    }

    /** Gives the payload back, exactly once, when the snare is broken. */
    public void dropPayload(Level at, BlockPos pos) {
        if (payload.isEmpty()) {
            return;
        }
        ItemStack back = payload;
        payload = ItemStack.EMPTY;
        state = State.EMPTY;
        generation++;
        Containers.dropItemStack(at, pos.getX() + 0.5D, pos.getY() + 0.2D, pos.getZ() + 0.5D, back);
    }

    private void setArmed(BlockState blockState, BlockPos pos, boolean armed) {
        setChanged();
        if (level != null && blockState.getValue(CordSnareBlock.ARMED) != armed) {
            level.setBlock(pos, blockState.setValue(CordSnareBlock.ARMED, armed), Block.UPDATE_ALL);
        }
    }

    static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.snareEnabled.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    // --- persistence -----------------------------------------------------------------------------------------------

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (!payload.isEmpty()) {
            tag.put("Payload", payload.save(registries));
        }
        if (owner != null) {
            tag.putUUID("Owner", owner);
            tag.putString("OwnerName", ownerName);
        }
        tag.putString("State", state.name().toLowerCase(Locale.ROOT));
        tag.putLong("Generation", generation);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        payload = tag.contains("Payload") ? ItemStack.parseOptional(registries, tag.getCompound("Payload")) : ItemStack.EMPTY;
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        ownerName = tag.getString("OwnerName");
        state = State.parse(tag.getString("State"));
        if (state == State.ARMED && (payload.isEmpty() || owner == null)) {
            state = payload.isEmpty() ? State.EMPTY : State.ARMED;
        }
        generation = tag.getLong("Generation");
    }
}
