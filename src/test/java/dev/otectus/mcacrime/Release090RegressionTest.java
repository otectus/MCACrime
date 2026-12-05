package dev.otectus.mcacrime;

import dev.otectus.mcacrime.api.model.CapitalSentenceView;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.api.model.LockView;
import dev.otectus.mcacrime.api.model.TransportView;
import dev.otectus.mcacrime.client.hud.CrimeHudLayout;
import dev.otectus.mcacrime.client.hud.HudAnchor;
import dev.otectus.mcacrime.config.ConfigValidator;
import dev.otectus.mcacrime.decree.Decree;
import dev.otectus.mcacrime.decree.DecreeProvenance;
import dev.otectus.mcacrime.decree.DecreeReason;
import dev.otectus.mcacrime.decree.DecreeState;
import dev.otectus.mcacrime.decree.ExternalWarrantLedger;
import dev.otectus.mcacrime.frisk.FriskRefusal;
import dev.otectus.mcacrime.frisk.FriskValidation;
import dev.otectus.mcacrime.frisk.SeizureLedger;
import dev.otectus.mcacrime.item.weapon.WeaponClass;
import dev.otectus.mcacrime.item.weapon.WeaponPolicySnapshot;
import dev.otectus.mcacrime.item.weapon.WeaponProbe;
import dev.otectus.mcacrime.item.weapon.WeaponRules;
import dev.otectus.mcacrime.state.world.PropertyLot;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure unit regressions for fixes introduced in 0.9.0.
 */
class Release090RegressionTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    @Test
    void placeStackedOffsetsWithoutCrushingBottomLeft() {
        CrimeHudLayout.Placement base = CrimeHudLayout.place(HudAnchor.BOTTOM_LEFT, 427, 240, 100, 16, 4, 4);
        CrimeHudLayout.Placement same = CrimeHudLayout.placeStacked(HudAnchor.BOTTOM_LEFT, 427, 240, 100, 40, 4, 4, 0);
        assertEquals(CrimeHudLayout.place(HudAnchor.BOTTOM_LEFT, 427, 240, 100, 40, 4, 4), same);

        CrimeHudLayout.Placement stacked = CrimeHudLayout.placeStacked(
                HudAnchor.BOTTOM_LEFT, 427, 240, 100, 40, 4, 4, 20);
        assertTrue(stacked.y() < base.y(), "stacked restraint HUD must sit above the status pocket");
        assertTrue(stacked.y() >= 2, "stacked HUD stays inside the screen");

        CrimeHudLayout.Placement topRight = CrimeHudLayout.placeStacked(
                HudAnchor.TOP_RIGHT, 640, 360, 100, 30, 6, 6, 24);
        assertEquals(30, topRight.y(), "top-right stack advances downward by stackOffsetPx");
    }

    @Test
    void weaponRulesClassifyGunsAndCrossbowsAndRejectAmmoOrBlocks() {
        WeaponRules rules = WeaponRules.compile(List.of(), List.of(), true, 3.0D,
                List.of("pistol", "musket"), List.of("tacz"));

        WeaponProbe musket = new WeaponProbe(ResourceLocation.fromNamespaceAndPath("mod", "flintlock_musket"),
                t -> false, false, false, false, false, false, false, false, false, 1.0D, "NONE");
        assertEquals(WeaponClass.GUN, rules.classify(musket).weaponClass());

        WeaponProbe ammo = new WeaponProbe(ResourceLocation.fromNamespaceAndPath("tacz", "pistol_ammo"),
                t -> false, false, false, false, false, false, false, false, true, 1.0D, "NONE");
        assertFalse(rules.classify(ammo).isWeapon(), "stackable ammo must not count as a drawn weapon");

        WeaponProbe gunBlock = new WeaponProbe(ResourceLocation.fromNamespaceAndPath("tacz", "pistol_bench"),
                t -> false, false, false, false, false, false, false, true, false, 1.0D, "NONE");
        assertFalse(rules.classify(gunBlock).isWeapon(), "placeable block item must not count as a drawn weapon");

        WeaponProbe crossbow = new WeaponProbe(ResourceLocation.fromNamespaceAndPath("minecraft", "crossbow"),
                t -> false, false, false, false, false, true, false, false, false, 1.0D, "CROSSBOW");
        assertEquals(WeaponClass.RANGED, rules.classify(crossbow).weaponClass());
    }

    @Test
    void weaponPolicySnapshotRejectsNegativeAndOversizedLists() {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buf.writeBoolean(true);
            buf.writeVarInt(-1);
            assertThrows(DecoderException.class, () -> WeaponPolicySnapshot.STREAM_CODEC.decode(buf));
        } finally {
            buf.release();
        }

        RegistryFriendlyByteBuf oversized = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            oversized.writeBoolean(true);
            oversized.writeVarInt(2048);
            assertThrows(DecoderException.class, () -> WeaponPolicySnapshot.STREAM_CODEC.decode(oversized));
        } finally {
            oversized.release();
        }
    }

    @Test
    void apiViewsDefensivelyCloneLongArrays() {
        long[] transportSrc = {10L, 64L, -20L};
        TransportView transport = new TransportView(UUID.randomUUID(), UUID.randomUUID(), "anchor",
                Optional.empty(), Optional.of(transportSrc), Optional.of(OVERWORLD), 8.0D, true);
        transportSrc[0] = 999L;
        assertEquals(10L, transport.anchorPos().orElseThrow()[0]);
        transport.anchorPos().orElseThrow()[0] = 888L;
        assertEquals(10L, transport.anchorPos().orElseThrow()[0]);

        long[] deviceSrc = {1L, 70L, 2L};
        CapitalSentenceView capital = new CapitalSentenceView(UUID.randomUUID(), true, UUID.randomUUID(),
                100L, true, Optional.of(deviceSrc), 500L);
        deviceSrc[1] = 123L;
        assertEquals(70L, capital.device().orElseThrow()[1]);
        capital.device().orElseThrow()[1] = 456L;
        assertEquals(70L, capital.device().orElseThrow()[1]);

        long[] lockSrc = {5L, 65L, 5L};
        LockView lock = new LockView(UUID.randomUUID(), true, false, Optional.of(OVERWORLD), Optional.of(lockSrc));
        lockSrc[2] = 777L;
        assertEquals(5L, lock.pos().orElseThrow()[2]);
        lock.pos().orElseThrow()[2] = 999L;
        assertEquals(5L, lock.pos().orElseThrow()[2]);
    }

    @Test
    void corruptExternalDecreeTagReturnsNullAndReadOnlyLedgerRefusesWrites() {
        Decree broken = new Decree(UUID.randomUUID(), UUID.randomUUID(), "Offender",
                new CrimeCommunityKey(OVERWORLD, 1), UUID.randomUUID(), UUID.randomUUID(), "Authority",
                DecreeReason.OTHER, 10L, 100L, DecreeState.OPEN, 0L, null, "",
                DecreeProvenance.EXTERNAL, null, 1L);
        CompoundTag saved = broken.save();
        assertNull(Decree.load(saved), "external provenance without external payload must be quarantined");

        ExternalWarrantLedger readOnly = new ExternalWarrantLedger(() -> {}, () -> false);
        assertNull(readOnly.append("kingdoms", "ISSUED", UUID.randomUUID(), UUID.randomUUID(),
                null, UUID.randomUUID(), "1", 10L, ""));
        assertFalse(readOnly.acknowledge("kingdoms", 0L));
    }

    @Test
    void friskVisibilityCheckSeizureEpisodeIdAndPropertyHoldRoundTrip() {
        FriskValidation.Facts hidden = new FriskValidation.Facts(
                true, true, true, true, true, false, true, true, true, true, true, false);
        assertEquals(FriskRefusal.NOT_VISIBLE, FriskValidation.check(hidden));

        FriskValidation.Facts compat = new FriskValidation.Facts(
                true, true, true, true, true, true, true, true, true, true, false);
        assertEquals(FriskRefusal.NONE, FriskValidation.check(compat));

        UUID epA = UUID.randomUUID();
        UUID epB = UUID.randomUUID();
        assertNotEquals(
                SeizureLedger.transferId(epA, "vanilla", 0, 1, 16),
                SeizureLedger.transferId(epB, "vanilla", 0, 1, 16));

        UUID custodyId = UUID.randomUUID();
        PropertyLot held = PropertyLot.ofCurrency(UUID.randomUUID(), UUID.randomUUID(), 42L,
                "mcacrime:emerald", UUID.randomUUID(), 200L).withCustodyHold(custodyId);
        PropertyLot reloaded = PropertyLot.load(RegistryAccess.EMPTY, held.save());
        assertNotNull(reloaded);
        assertTrue(reloaded.heldForCustody());
        assertEquals(custodyId, reloaded.heldCustodyId());
        PropertyLot released = reloaded.releasedFromHold();
        assertFalse(released.heldForCustody());
        assertNull(released.heldCustodyId());
    }

    @Test
    void configValidatorDistinguishesUnboundFromDegradedTownstead() {
        Map<String, Boolean> switches = Map.of(
                "respectIncapacity", true,
                "autoProtectGeneratedProperty", true,
                "propertyLaw", false);
        assertTrue(ConfigValidator.validateTownstead(
                true, false, true, switches, cap -> false, 20, 40, 128, 32).isEmpty(),
                "pre-bind setup must not falsely report degraded Townstead capabilities");
        List<String> boundProblems = ConfigValidator.validateTownstead(
                true, true, true, switches, cap -> false, 20, 40, 128, 32);
        assertFalse(boundProblems.isEmpty(), "bound Townstead check must flag missing capabilities / switch mismatch");
        assertTrue(ConfigValidator.validateTownstead(
                true, true, true, Map.of("respectIncapacity", true), cap -> true,
                20, 40, 128, 32).isEmpty());
    }
}
