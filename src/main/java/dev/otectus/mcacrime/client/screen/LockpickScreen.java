package dev.otectus.mcacrime.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.lockpick.LockpickOutcome;
import dev.otectus.mcacrime.lockpick.LockpickProfile;
import dev.otectus.mcacrime.lockpick.LockpickSession;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.LockpickAttemptC2SPacket;
import dev.otectus.mcacrime.network.LockpickBeginS2CPacket;
import dev.otectus.mcacrime.network.LockpickCancelC2SPacket;
import dev.otectus.mcacrime.network.LockpickPhaseS2CPacket;
import dev.otectus.mcacrime.network.LockpickResultS2CPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The lockpicking dial: brass & dark bronze cylinder mechanism in CINEMATIC mode, with VANILLA
 * fallback and full mouse + keyboard rotation support.
 */
public final class LockpickScreen extends Screen {

    private static final int DIAL_RADIUS = 50;
    private static final int BAR_WIDTH = 128;
    private static final int BAR_HEIGHT = 7;
    private static final float TARGET_HINT_DEGREES = 7.5F;

    private final long sessionId;
    private final int progressIncrease;
    private final int speedIncrease;
    private final int drainDivisor;
    private int phase;
    private int targetMilliDegrees;
    private float meter;
    private float aimDegrees;
    private boolean rotateLeftHeld;
    private boolean rotateRightHeld;
    private long lastDrainNanos = System.nanoTime();
    private boolean ended;
    private final Component message = Component.translatable("mcacrime.lockpick.hint");

    public LockpickScreen(LockpickBeginS2CPacket begin) {
        super(Component.translatable("mcacrime.lockpick.title"));
        this.sessionId = begin.sessionId();
        this.progressIncrease = begin.progressIncrease();
        this.speedIncrease = begin.speedIncrease();
        this.drainDivisor = Math.max(1, begin.drainDivisor());
        this.phase = begin.phase();
        this.targetMilliDegrees = begin.targetMilliDegrees();
        this.meter = begin.meter();
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    public void acceptPhase(LockpickPhaseS2CPacket msg) {
        if (msg.sessionId() != sessionId) {
            return;
        }
        this.phase = msg.phase();
        this.targetMilliDegrees = msg.targetMilliDegrees();
        this.meter = msg.meter();
        this.lastDrainNanos = System.nanoTime();
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playSelect();
        }
    }

    public void acceptResult(LockpickResultS2CPacket msg) {
        if (msg.sessionId() != sessionId) {
            return;
        }
        ended = true;
        if (msg.outcome() == LockpickOutcome.SUCCESS && minecraft != null && minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable("mcacrime.lockpick.opened"), true);
            if (CrimeGuiTheme.isCinematic()) {
                CinematicUiSounds.playNotice();
            }
        }
        onCloseWithoutCancel();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (rotateLeftHeld && !rotateRightHeld) {
            aimDegrees = wrapDegrees(aimDegrees - 7.5F);
        } else if (rotateRightHeld && !rotateLeftHeld) {
            aimDegrees = wrapDegrees(aimDegrees + 7.5F);
        }
    }

    private void advanceDrain() {
        long now = System.nanoTime();
        float seconds = Math.min(0.25F, Math.max(0F, (now - lastDrainNanos) / 1_000_000_000F));
        lastDrainNanos = now;
        float perTick = (phase + 1) * (float) speedIncrease / drainDivisor;
        meter = Math.max(0F, meter - perTick * seconds * 20F);
    }

    private int dialCenterY() {
        int cy = height / 2;
        if (CrimeGuiTheme.isCinematic()) {
            int ph = 200;
            int py = Math.max(24, cy - ph / 2 + 4);
            return py + 86;
        }
        return cy;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        aimDegrees = angleTo(mouseX, mouseY);
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        aimDegrees = angleTo(mouseX, mouseY);
        sendAttempt();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == InputConstants.KEY_A || key == InputConstants.KEY_LEFT) {
            rotateLeftHeld = true;
            aimDegrees = wrapDegrees(aimDegrees - 6.0F);
            return true;
        }
        if (key == InputConstants.KEY_D || key == InputConstants.KEY_RIGHT) {
            rotateRightHeld = true;
            aimDegrees = wrapDegrees(aimDegrees + 6.0F);
            return true;
        }
        if (key == InputConstants.KEY_SPACE || key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            sendAttempt();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (key == InputConstants.KEY_A || key == InputConstants.KEY_LEFT) {
            rotateLeftHeld = false;
        } else if (key == InputConstants.KEY_D || key == InputConstants.KEY_RIGHT) {
            rotateRightHeld = false;
        }
        return super.keyReleased(key, scan, modifiers);
    }

    private void sendAttempt() {
        CrimeNetwork.sendLockpickAttempt(new LockpickAttemptC2SPacket(sessionId, phase,
                Math.round(aimDegrees * 1000F)));
    }

    private float angleTo(double mouseX, double mouseY) {
        double dx = mouseX - width / 2.0D;
        double dy = mouseY - dialCenterY();
        double degrees = Math.toDegrees(Math.atan2(-dx, -dy));
        return wrapDegrees((float) degrees);
    }

    private static float wrapDegrees(float degrees) {
        return (degrees % 360.0F + 360.0F) % 360.0F;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int cx = width / 2;
        int cy = dialCenterY();

        if (cinematic) {
            CrimeCinematicChrome.drawBackdropDim(graphics, width, height, 1.0F);
            int pw = 196;
            int ph = 200;
            int px = cx - pw / 2;
            int py = Math.max(24, height / 2 - ph / 2 + 4);
            CrimeCinematicChrome.drawPanelFrame(graphics, px, py, pw, ph, 1.0F);
            CrimeCinematicChrome.drawHeaderBanner(graphics, font, cx, py, pw - 20, title, 1.0F);
            CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.LOCKPICK,
                    cx - 7, cy - 7, 14, 0.9F);
            drawRing(graphics, cx, cy, DIAL_RADIUS + 4, CrimeCinematicPalette.GOLD_MID);
            drawRing(graphics, cx, cy, DIAL_RADIUS - 2, CrimeCinematicPalette.BRONZE_DARK);
            drawRing(graphics, cx, cy, 12, CrimeCinematicPalette.GOLD_BRIGHT);
        } else {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            ScreenText.drawFittedCentered(graphics, font, title, cx, cy - DIAL_RADIUS - 26,
                    Math.max(80, width - 24), 0xFFFFFF, true);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        advanceDrain();
        if (!rotateLeftHeld && !rotateRightHeld) {
            aimDegrees = angleTo(mouseX, mouseY);
        }
        super.render(graphics, mouseX, mouseY, partial);

        boolean cinematic = CrimeGuiTheme.isCinematic();
        int cx = width / 2;
        int cy = dialCenterY();

        drawSpoke(graphics, cx, cy, targetMilliDegrees / 1000F,
                cinematic ? CrimeCinematicPalette.GOLD_HIGHLIGHT : 0x80FFD24A, DIAL_RADIUS);
        drawSpoke(graphics, cx, cy, targetMilliDegrees / 1000F - TARGET_HINT_DEGREES,
                cinematic ? CrimeCinematicPalette.GOLD_DIVIDER : 0x40FFD24A, DIAL_RADIUS - 8);
        drawSpoke(graphics, cx, cy, targetMilliDegrees / 1000F + TARGET_HINT_DEGREES,
                cinematic ? CrimeCinematicPalette.GOLD_DIVIDER : 0x40FFD24A, DIAL_RADIUS - 8);
        drawSpoke(graphics, cx, cy, aimDegrees,
                cinematic ? CrimeCinematicPalette.CYAN_BORDER : 0xFFE8E8E8, DIAL_RADIUS);

        int barX = cx - BAR_WIDTH / 2;
        int barY = cy + DIAL_RADIUS + 14;
        graphics.fill(barX - 1, barY - 1, barX + BAR_WIDTH + 1, barY + BAR_HEIGHT + 1,
                cinematic ? CrimeCinematicPalette.BRONZE_MID : 0xFF202020);
        graphics.fill(barX, barY, barX + BAR_WIDTH, barY + BAR_HEIGHT,
                cinematic ? CrimeCinematicPalette.PROGRESS_TRACK_BG : 0xFF141414);
        int filled = Math.round(BAR_WIDTH * Math.min(1F, meter / LockpickProfile.WIN_METER));
        graphics.fill(barX, barY, barX + filled, barY + BAR_HEIGHT,
                cinematic ? CrimeCinematicPalette.PROGRESS_FILL_GOLD : 0xFF4FA64F);

        int msgTop = barY + BAR_HEIGHT + 6;
        int msgH = Math.min(34, Math.max(font.lineHeight, height - msgTop - 6));
        ScreenText.drawWrappedCentered(graphics, font, message, cx, msgTop, msgH,
                Math.max(100, cinematic ? 174 : width - 24), font.lineHeight + 2,
                cinematic ? CrimeCinematicPalette.TEXT_SECONDARY : 0xA0A0A0, true);
    }

    private void drawRing(GuiGraphics graphics, int cx, int cy, int radius, int color) {
        for (int deg = 0; deg < 360; deg += 4) {
            double rad = Math.toRadians(deg);
            int x = cx + (int) Math.round(Math.sin(rad) * radius);
            int y = cy + (int) Math.round(Math.cos(rad) * radius);
            graphics.fill(x, y, x + 2, y + 2, color);
        }
    }

    private void drawSpoke(GuiGraphics graphics, int cx, int cy, float degrees, int colour, int radius) {
        double radians = Math.toRadians(degrees);
        for (int r = 10; r < radius; r += 2) {
            int x = cx - (int) Math.round(Math.sin(radians) * r);
            int y = cy - (int) Math.round(Math.cos(radians) * r);
            graphics.fill(x, y, x + 2, y + 2, colour);
        }
    }

    @Override
    public void onClose() {
        sendCancelOnce();
        onCloseWithoutCancel();
    }

    @Override
    public void removed() {
        sendCancelOnce();
        super.removed();
    }

    private void sendCancelOnce() {
        if (!ended) {
            ended = true;
            CrimeNetwork.sendLockpickCancel(new LockpickCancelC2SPacket(sessionId));
        }
    }

    private void onCloseWithoutCancel() {
        ended = true;
        if (minecraft != null) {
            minecraft.setScreen(null);
        }
    }

    public int progressIncrease() {
        return progressIncrease;
    }

    public int targetMilliDegrees() {
        return LockpickSession.wrap(targetMilliDegrees);
    }
}
