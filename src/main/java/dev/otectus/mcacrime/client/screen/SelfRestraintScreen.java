package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.SelfRestraintC2SPacket;
import dev.otectus.mcacrime.restraint.ApplicationTransaction;
import dev.otectus.mcacrime.restraint.RestraintFamily;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * Self-restraint slot selector: CINEMATIC styled panel with live carried/worn state sync.
 */
public final class SelfRestraintScreen extends Screen {

    private static final int PANEL_W = 198;
    private static final int PANEL_H = 148;
    private static final int ROW_H = 22;

    private final Screen parent;
    private final long openedNanos = System.nanoTime();
    private long lastRevision = -1L;
    private String lastFamilyId = "";

    public SelfRestraintScreen(Screen parent) {
        super(Component.translatable("gui.mcacrime.self_restraint.title"));
        this.parent = parent;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    public static boolean available(LocalPlayer player) {
        return player != null && heldFamily(player).isPresent();
    }

    private static Optional<RestraintFamily> heldFamily(LocalPlayer player) {
        Optional<RestraintFamily> main = CrimeItems.familyFor(player.getMainHandItem());
        return main.isPresent() ? main : CrimeItems.familyFor(player.getOffhandItem());
    }

    private static boolean usesOffHand(LocalPlayer player) {
        return CrimeItems.familyFor(player.getMainHandItem()).isEmpty()
                && CrimeItems.familyFor(player.getOffhandItem()).isPresent();
    }

    @Override
    protected void init() {
        clearWidgets();
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        if (player == null) {
            onClose();
            return;
        }
        RestraintFamily family = heldFamily(player).orElse(null);
        lastFamilyId = family == null ? "" : family.id();
        lastRevision = ClientPhysicalRestraintData.get(player.getUUID()).map(v -> v.revision()).orElse(-1L);

        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = cinematic ? PANEL_W : 176;
        int ph = cinematic ? PANEL_H : 118;
        boolean offHand = usesOffHand(player);
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 10, (height - ph) / 2 + (cinematic ? 6 : 0));
        int y = top + (cinematic ? 50 : 28);

        for (RestraintSlot slot : RestraintSlot.values()) {
            boolean supported = family != null
                    && ApplicationTransaction.definitionFor(family, slot).isPresent();
            boolean worn = ClientPhysicalRestraintData.slot(player.getUUID(), slot).isPresent();
            Component label = Component.translatable("gui.mcacrime.self_restraint.slot." + slot.id());
            AbstractButton button;
            if (cinematic) {
                button = new CinematicActionButton(left + 12, y, pw - 24, 20, label,
                        CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.SHACKLES,
                        b -> send(slot, offHand));
            } else {
                button = Button.builder(label, b -> send(slot, offHand))
                        .bounds(left + 8, y, pw - 16, 20).build();
            }
            button.active = supported && !worn;
            button.setTooltip(Tooltip.create(Component.translatable(
                    !supported ? "gui.mcacrime.self_restraint.unsupported"
                            : worn ? "gui.mcacrime.self_restraint.occupied"
                            : "gui.mcacrime.self_restraint.hint")));
            addRenderableWidget(button);
            y += ROW_H;
        }

        if (cinematic) {
            addRenderableWidget(new CinematicActionButton(left + 12, top + ph - 26, pw - 24, 18,
                    CommonComponents.GUI_BACK, b -> onClose()));
        } else {
            addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                    .bounds(left + 8, top + ph - 26, pw - 16, 20).build());
        }
    }

    @Override
    public void tick() {
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        if (player == null) {
            onClose();
            return;
        }
        String nowFamily = heldFamily(player).map(RestraintFamily::id).orElse("");
        long nowRev = ClientPhysicalRestraintData.get(player.getUUID()).map(v -> v.revision()).orElse(-1L);
        if (!nowFamily.equals(lastFamilyId) || nowRev != lastRevision) {
            init();
        }
    }

    private void send(RestraintSlot slot, boolean offHand) {
        CrimeNetwork.sendSelfRestraint(new SelfRestraintC2SPacket(slot, offHand));
        // Close directly rather than returning to a stale action menu whose button state is obsolete.
        if (minecraft != null) {
            minecraft.setScreen(null);
            KeyMapping.releaseAll();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = cinematic ? PANEL_W : 176;
        int ph = cinematic ? PANEL_H : 118;
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 10, (height - ph) / 2 + (cinematic ? 6 : 0));

        LocalPlayer player = minecraft == null ? null : minecraft.player;
        ItemStack held = player == null ? ItemStack.EMPTY
                : usesOffHand(player) ? player.getOffhandItem() : player.getMainHandItem();

        if (!cinematic) {
            renderBackground(graphics);
            CrimeSprites.panel(graphics, left, top, pw, ph);
            ScreenText.drawFitted(graphics, font, title, left + 8, top + 8, pw - 16, PanelColours.TEXT);
            if (!held.isEmpty()) {
                ScreenText.drawFitted(graphics, font, held.getHoverName(), left + 8, top + 18,
                        pw - 16, PanelColours.TEXT_MUTED);
            }
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 150.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, left, top, pw, ph, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, left + pw / 2, top, pw - 18, title, open);

        CrimeCinematicChrome.drawParchmentCard(graphics, left + 12, top + 19, pw - 24, 24, open);
        if (!held.isEmpty()) {
            ScreenText.drawFittedCentered(graphics, font, held.getHoverName(), left + pw / 2, top + 27,
                    pw - 36, CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, open), false);
        } else {
            ScreenText.drawFittedCentered(graphics, font,
                    Component.translatable("gui.mcacrime.self_restraint.none"), left + pw / 2, top + 27,
                    pw - 36, CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, open), false);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
