package dev.otectus.mcacrime;

import dev.otectus.mcacrime.ai.ReactionFactors;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.DetainedMarker;
import dev.otectus.mcacrime.compat.CanonicalActorIds;
import dev.otectus.mcacrime.compat.TownsteadDialogueState;
import dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge;
import dev.otectus.mcacrime.enforcement.GuardEnforcement;
import dev.otectus.mcacrime.enforcement.RestraintHandlers;
import dev.otectus.mcacrime.facility.PrisonVisits;
import dev.otectus.mcacrime.locks.BlockLockAwareItemHandler;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.mixin.townstead.TownsteadMixinPlugin;
import dev.otectus.mcacrime.property.PropertyActor;
import dev.otectus.mcacrime.property.PropertyOwnerKind;
import dev.otectus.mcacrime.property.PropertyReceipt;
import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure-JVM regression tests covering the compatibility audit fixes on NeoForge 1.21.1
 * (CR-002, CR-006, CR-008, CR-012, CR-021, XM-006, XM-007, XM-010, XM-011, XM-014, XM-015, XM-016).
 */
class CompatibilityAuditFixesTest {

    @AfterEach
    void cleanup() {
        TownsteadDialogueState.clear();
        LockService.invalidate();
    }

    @Test
    void cr002GuardEnforcementRestCutoffAndUnreachableTargetApproach() {
        assertTrue(GuardEnforcement.shouldApproachInsteadOfAttack(true, 25.0D * 25.0D, false),
                "During REST beyond 23 blocks, guard must approach rather than thrash 7.8.5 attack cutoff");
        assertFalse(GuardEnforcement.shouldApproachInsteadOfAttack(true, 10.0D * 10.0D, false),
                "During REST inside 23 blocks, guard can engage directly");
        assertFalse(GuardEnforcement.shouldApproachInsteadOfAttack(false, 40.0D * 40.0D, false),
                "Outside REST, guard engages at normal distance");
        assertTrue(GuardEnforcement.shouldApproachInsteadOfAttack(false, 8.0D * 8.0D, true),
                "When marked in MCA 7.8.5 UnreachableCombatTargets, guard approaches instead of thrashing");
    }

    @Test
    void cr006PersonalityNormalizationAndAthleticTrait() {
        assertEquals("strong", ReactionFactors.normalizePersonality("mca:strong"));
        assertEquals("shy", ReactionFactors.normalizePersonality(" SHY "));
        assertNull(ReactionFactors.normalizePersonality("   "));
        assertNull(ReactionFactors.normalizePersonality("mca:"));

        ReactionFactors base = ReactionFactors.unknown();
        assertTrue(base.withPersonality("mca:strong").bravery() >= 0.8F);
        assertTrue(base.withPersonality("mca:stubborn").bravery() >= 0.8F);
        assertTrue(base.withPersonality("mca:introverted").bravery() <= 0.3F);
        assertTrue(base.withPersonality("mca:friendly").sociability() >= 0.75F);
        assertTrue(base.withPersonality("mca:greedy").greed() >= 0.75F);

        ReactionFactors athletic = base.withAthleticTrait(true);
        assertTrue(athletic.bravery() >= 0.65F);
        assertTrue(athletic.combatConfidence() >= 0.6F);
        assertEquals(base, base.withAthleticTrait(false));

        assertEquals(100, PrisonVisits.friendHeartThreshold("mca:shy"));
        assertEquals(100, PrisonVisits.friendHeartThreshold("INTROVERTED"));
        assertEquals(75, PrisonVisits.friendHeartThreshold("mca:friendly"));
        assertEquals(75, PrisonVisits.friendHeartThreshold(null));
    }

    @Test
    void cr008RestoredPropertyReceiptPruningAndHasLocks() {
        CrimeWorldData data = new CrimeWorldData();
        ResourceLocation dim = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        UUID actor = UUID.randomUUID();
        UUID policy = UUID.randomUUID();
        PropertyReceipt oldRestored = new PropertyReceipt(
                UUID.randomUUID(), "k1", policy, 1, actor, PropertyActor.Kind.PLAYER,
                PropertyOwnerKind.VILLAGER, UUID.randomUUID(), dim, BlockPos.ZERO,
                "items", "fp1", 1, 100L, PropertyReceipt.Outcome.RESTORED, null, 100L);
        PropertyReceipt recentRestored = new PropertyReceipt(
                UUID.randomUUID(), "k2", policy, 1, actor, PropertyActor.Kind.PLAYER,
                PropertyOwnerKind.VILLAGER, UUID.randomUUID(), dim, BlockPos.ZERO,
                "items", "fp2", 1, 90_000L, PropertyReceipt.Outcome.RESTORED, null, 90_000L);
        data.putPropertyReceipt(oldRestored);
        data.putPropertyReceipt(recentRestored);

        int pruned = data.pruneRestoredPropertyReceipts(100_000L, 72_000L);
        assertEquals(1, pruned);
        assertNull(data.propertyReceipt(oldRestored.transferId()));
        assertNotNull(data.propertyReceipt(recentRestored.transferId()));
    }

    @Test
    void cr012ChunkIndexFastPathAndModifiablePreservation() {
        CrimeWorldData data = new CrimeWorldData();
        ResourceLocation dim = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        BlockPos lockPos = new BlockPos(15, 64, 15);
        assertFalse(data.hasLocks());
        assertFalse(LockService.mayHaveLockInChunk(data, dim, lockPos));

        var created = LockService.create(data, LockTarget.block(dim, lockPos), UUID.randomUUID());
        assertTrue(created.isPresent());
        assertTrue(data.hasLocks());
        assertTrue(LockService.mayHaveLockInChunk(data, dim, lockPos));
        assertTrue(LockService.mayHaveLockInChunk(data, dim, new BlockPos(16, 64, 15)),
                "east border chunk indexed for double-chest partners");
        assertFalse(LockService.mayHaveLockInChunk(data, dim, new BlockPos(160, 64, 160)),
                "distant chunk short-circuits cleanly");

        IItemHandler plain = new StubItemHandler();
        IItemHandler wrappedPlain = BlockLockAwareItemHandler.wrap(null, BlockPos.ZERO, null, null, plain);
        assertInstanceOf(BlockLockAwareItemHandler.class, wrappedPlain);
        assertFalse(wrappedPlain instanceof IItemHandlerModifiable,
                "plain IItemHandler must not be falsely exposed as IItemHandlerModifiable");

        IItemHandlerModifiable modifiable = new StubModifiableItemHandler();
        IItemHandler wrappedMod = BlockLockAwareItemHandler.wrap(null, BlockPos.ZERO, null, null, modifiable);
        assertInstanceOf(BlockLockAwareItemHandler.Modifiable.class, wrappedMod);
        assertInstanceOf(IItemHandlerModifiable.class, wrappedMod);
    }

    @Test
    void cr021AndXm007PhysicalRestraintsFastPathAndDetainedMarker() {
        CrimeWorldData data = new CrimeWorldData();
        UUID npcId = UUID.randomUUID();
        assertFalse(data.hasPhysicalRestraints());
        assertFalse(DetainedMarker.isDetained(data, npcId));

        data.putCustody(new CustodyRecord(npcId, false, true, CustodyOwner.guard(UUID.randomUUID()),
                0L, BlockPos.ZERO, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld")));
        assertTrue(DetainedMarker.isDetained(data, npcId));

        data.removeCustody(npcId);
        assertFalse(DetainedMarker.isDetained(data, npcId));

        PhysicalRestraintState detained = PhysicalRestraintState.empty(npcId, false,
                        ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"))
                .withDetention(UUID.randomUUID());
        assertTrue(data.putPhysicalRestraint(detained));
        assertTrue(data.hasPhysicalRestraints());
        assertTrue(DetainedMarker.isDetained(data, npcId));
    }

    @Test
    void xm006NeoForgeRestraintInteractHandlersRunAtHighestPriority() throws Exception {
        Method interact = RestraintHandlers.class.getMethod("onEntityInteract", PlayerInteractEvent.EntityInteract.class);
        Method specific = RestraintHandlers.class.getMethod("onEntityInteractSpecific", PlayerInteractEvent.EntityInteractSpecific.class);
        assertEquals(EventPriority.HIGHEST, interact.getAnnotation(SubscribeEvent.class).priority());
        assertEquals(EventPriority.HIGHEST, specific.getAnnotation(SubscribeEvent.class).priority());
    }

    @Test
    void xm010PrisonButtonStacksAboveReputationStandingButtonWithoutOverlap() {
        int w = 427;
        int h = 240;
        McaInteractionScreenBridge.Bounds standing = new McaInteractionScreenBridge.Bounds(4, h - 22, 70, 18, true);
        McaInteractionScreenBridge.Slot prison = McaInteractionScreenBridge.computePrisonButtonSlot(
                w, h, 108, 18, List.of(standing));
        assertEquals(4, prison.x());
        assertEquals(h - 22 - 20, prison.y(), "Prison button stacks cleanly 2px above Standing button");
        assertFalse(standing.x() < prison.x() + prison.width()
                && standing.x() + standing.width() > prison.x()
                && standing.y() < prison.y() + prison.height()
                && standing.y() + standing.height() > prison.y(), "Zero overlap");
    }

    @Test
    void xm011RestraintContainerClickMixinHasPriority1200() throws Exception {
        var node = new org.objectweb.asm.tree.ClassNode();
        try (var in = CompatibilityAuditFixesTest.class.getClassLoader()
                .getResourceAsStream("dev/otectus/mcacrime/mixin/RestraintContainerClickMixin.class")) {
            assertNotNull(in);
            new org.objectweb.asm.ClassReader(in).accept(node, org.objectweb.asm.ClassReader.SKIP_CODE);
        }
        Integer priority = null;
        if (node.invisibleAnnotations != null) {
            for (var ann : node.invisibleAnnotations) {
                if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(ann.desc) && ann.values != null) {
                    for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                        if ("priority".equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof Integer p) {
                            priority = p;
                        }
                    }
                }
            }
        }
        assertEquals(Integer.valueOf(1200), priority);
    }

    @Test
    void xm014CanonicalActorIdsPrecedenceAndFallbacks() {
        UUID api = UUID.randomUUID();
        UUID proxy = UUID.randomUUID();
        UUID raw = UUID.randomUUID();
        assertEquals(api, CanonicalActorIds.resolve(api, proxy, raw));
        assertEquals(proxy, CanonicalActorIds.resolve(null, proxy, raw));
        assertEquals(raw, CanonicalActorIds.resolve(null, null, raw));
        assertEquals(new UUID(0L, 0L), CanonicalActorIds.of(null));
        assertTrue(CanonicalActorIds.candidateUuids(null).isEmpty());
    }

    @Test
    void xm015NestedDialogueInheritsOriginalHudBaselineAndClearsOnOrdinaryClose() {
        Object first = new Object();
        Object second = new Object();

        TownsteadDialogueState.rememberHud(first, false);
        TownsteadDialogueState.rememberHud(first, true);
        TownsteadDialogueState.rememberHud(second, true);

        assertTrue(TownsteadDialogueState.hasOtherActiveDialogue(first));
        assertEquals(Boolean.FALSE, TownsteadDialogueState.takeOriginalHud(first).orElseThrow());
        assertFalse(TownsteadDialogueState.hasOtherActiveDialogue(second));
        assertEquals(Boolean.FALSE, TownsteadDialogueState.takeOriginalHud(second).orElseThrow(),
                "nested dialogue must restore original pre-dialogue baseline rather than stranded hidden HUD");

        Object third = new Object();
        TownsteadDialogueState.rememberHud(third, true);
        TownsteadDialogueState.forgetHud(third);
        assertTrue(TownsteadDialogueState.takeOriginalHud(third).isEmpty(),
                "ordinary close clears remembered HUD state cleanly");
    }

    @Test
    void xm016TownsteadMixinPluginHandPropsGateConstantIsDotted() {
        assertEquals("com.aetherianartificer.townstead.villager.HandProps",
                TownsteadMixinPlugin.TOWNSTEAD_HAND_PROPS);
        assertFalse(TownsteadMixinPlugin.TOWNSTEAD_HAND_PROPS.contains("/"));
    }

    private static class StubItemHandler implements IItemHandler {
        @Override public int getSlots() { return 1; }
        @Override @Nonnull public ItemStack getStackInSlot(int slot) { return ItemStack.EMPTY; }
        @Override @Nonnull public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) { return stack; }
        @Override @Nonnull public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int slot) { return 64; }
        @Override public boolean isItemValid(int slot, @Nonnull ItemStack stack) { return true; }
    }

    private static final class StubModifiableItemHandler extends StubItemHandler implements IItemHandlerModifiable {
        @Override public void setStackInSlot(int slot, @Nonnull ItemStack stack) {}
    }
}
