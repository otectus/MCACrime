package dev.otectus.mcacrime;

import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.hud.CrimeNotificationFeed;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure unit checks for CINEMATIC theme geometry, WCAG readability, reduced motion, and toast
 * consolidation.
 */
class CrimeCinematicThemeTest {

    @Test
    void nineSliceCoversTargetRectWithoutNegativesOrOverflow() {
        List<CrimeNineSlice.Patch> full = CrimeNineSlice.computePatches(10, 20, 200, 120, 64, 64, 10, 10, 10, 10);
        assertEquals(9, full.size());
        for (CrimeNineSlice.Patch p : full) {
            assertTrue(p.dw() > 0 && p.dh() > 0);
            assertTrue(p.uw() > 0 && p.vh() > 0);
            assertTrue(p.dx() >= 10 && p.dx() + p.dw() <= 210);
            assertTrue(p.dy() >= 20 && p.dy() + p.dh() <= 140);
        }

        List<CrimeNineSlice.Patch> tiny = CrimeNineSlice.computePatches(0, 0, 12, 8, 64, 64, 10, 10, 10, 10);
        assertFalse(tiny.isEmpty());
        for (CrimeNineSlice.Patch p : tiny) {
            assertTrue(p.dw() > 0 && p.dh() > 0);
            assertTrue(p.dx() + p.dw() <= 12 && p.dy() + p.dh() <= 8);
        }

        assertTrue(CrimeNineSlice.computePatches(0, 0, 0, 10, 64, 64, 6, 6, 6, 6).isEmpty());
    }

    @Test
    void darkAndParchmentTextColorsMeetWcagReadabilityThreshold() {
        int charcoal = CrimeCinematicPalette.CHARCOAL_PANEL | 0xFF000000;
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.TEXT_PRIMARY, charcoal) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.TEXT_SECONDARY, charcoal) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.TEXT_DISABLED, charcoal) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.CYAN_TEXT, charcoal) >= 4.5D);

        int parchment = CrimeCinematicPalette.PARCHMENT_BASE;
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.PARCHMENT_INK, parchment) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.PARCHMENT_INK_MUTED, parchment) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.PARCHMENT_GREEN, parchment) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.PARCHMENT_AMBER, parchment) >= 4.5D);
        assertTrue(CrimeCinematicPalette.contrastRatio(CrimeCinematicPalette.PARCHMENT_RED, parchment) >= 4.5D);
    }

    @Test
    void reducedMotionSnapsImmediatelyWhileAnimatedEasesGradually() {
        assertEquals(1.0F, CrimeCinematicMotion.openProgress(1000L, 1001L, 180.0F, true, true), 1e-6F);
        assertEquals(1.0F, CrimeCinematicMotion.openProgress(1000L, 1001L, 180.0F, false, false), 1e-6F);
        float mid = CrimeCinematicMotion.openProgress(0L, 90_000_000L, 180.0F, true, false);
        assertTrue(mid > 0.5F && mid < 1.0F, "expected eased midpoint in (0.5, 1), got " + mid);
    }

    @Test
    void notificationFeedConsolidatesDuplicatesAndEnforcesMaxCap() {
        CrimeNotificationFeed.clear();
        CrimeNotificationFeed.push("k1", Component.literal("A"), Component.literal("1"),
                CrimeNotificationFeed.Severity.INFO, 1000L, 4000L);
        CrimeNotificationFeed.push("k1", Component.literal("A2"), Component.literal("2"),
                CrimeNotificationFeed.Severity.WARNING, 1500L, 4000L);
        var active = CrimeNotificationFeed.active(1600L);
        assertEquals(1, active.size(), "duplicate dedupeKey must merge rather than stack");
        assertEquals(2, active.get(0).repeatCount());
        assertEquals("A2", active.get(0).title().getString());

        CrimeNotificationFeed.push("k2", Component.literal("B"), Component.empty(),
                CrimeNotificationFeed.Severity.INFO, 1700L, 2000L);
        CrimeNotificationFeed.push("k3", Component.literal("C"), Component.empty(),
                CrimeNotificationFeed.Severity.SUCCESS, 1800L, 4000L);
        CrimeNotificationFeed.push("k4", Component.literal("D"), Component.empty(),
                CrimeNotificationFeed.Severity.DANGER, 1900L, 4000L);
        active = CrimeNotificationFeed.active(2000L);
        assertEquals(CrimeNotificationFeed.MAX_ACTIVE, active.size(), "queue must cap at 3 active toasts");
        assertEquals("k4", active.get(active.size() - 1).dedupeKey());

        assertTrue(CrimeNotificationFeed.active(20_000L).isEmpty(), "expired toasts must prune cleanly");
        CrimeNotificationFeed.clear();
    }

    @Test
    void stonebornTexturesHave32pxIconsAndNoBlueDominantPixels() throws IOException {
        assertEquals(256, CrimeCinematicTextures.ICONS_W);
        assertEquals(256, CrimeCinematicTextures.ICONS_H);
        assertEquals(32, CrimeCinematicTextures.ICON_SIZE);

        Path dir = TestPaths.resources("assets", "mcacrime", "textures", "gui", "cinematic");
        assertTrue(Files.isDirectory(dir), "missing cinematic texture dir: " + dir);
        List<Path> pngs;
        try (Stream<Path> walk = Files.list(dir)) {
            pngs = walk.filter(p -> p.getFileName().toString().endsWith(".png")).toList();
        }
        assertEquals(23, pngs.size(), "expected 23 cinematic PNGs");
        for (Path png : pngs) {
            BufferedImage img = ImageIO.read(png.toFile());
            assertNotNull(img, "unreadable png: " + png);
            if ("icons.png".equals(png.getFileName().toString())) {
                assertEquals(256, img.getWidth());
                assertEquals(256, img.getHeight());
            }
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    int argb = img.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    boolean blueDominant = a > 16 && b > r + 10 && b > g + 6;
                    if (blueDominant) {
                        fail(png.getFileName() + " has blue pixel at (" + x + "," + y + ") argb="
                                + Integer.toHexString(argb));
                    }
                }
            }
        }
    }
}
