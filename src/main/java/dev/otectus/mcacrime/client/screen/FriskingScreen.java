package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientFriskData;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.frisk.SeizureKind;
import dev.otectus.mcacrime.frisk.StolenGoodsInventoryProvider;
import dev.otectus.mcacrime.menu.FriskingLayout;
import dev.otectus.mcacrime.menu.FriskingMenu;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.FriskTransferC2SPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * Character pocket search screen: CINEMATIC contraband inspection frame by default, with VANILLA
 * sprite fallback preserved cleanly.
 */
public class FriskingScreen extends AbstractContainerScreen<FriskingMenu> {

    private SeizureKind lastLegendKind;

    public FriskingScreen(FriskingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = FriskingLayout.WIDTH;
        this.imageHeight = FriskingLayout.height(menu.slotCount());
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        this.inventoryLabelY = Integer.MIN_VALUE;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    @Override
    protected void init() {
        updateLegendHeight();
        super.init();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (ClientFriskData.kind() != this.lastLegendKind) {
            updateLegendHeight();
            this.topPos = (this.height - this.imageHeight) / 2;
        }
    }

    private void updateLegendHeight() {
        SeizureKind kind = ClientFriskData.kind();
        this.lastLegendKind = kind;
        Component legend = Component.translatable(kind.messageKey() + ".legend");
        int legendLines = Math.max(1, this.font.split(legend, Math.max(40, this.imageWidth - 20)).size());
        int slotsHeight = FriskingLayout.height(menu.slotCount());
        int preferredHeight = slotsHeight + Math.max(0, (legendLines - 1) * (this.font.lineHeight + 1)) + 4;
        this.imageHeight = Math.max(slotsHeight, Math.min(height - 16, preferredHeight));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (CrimeGuiTheme.isCinematic()) {
            CrimeCinematicChrome.drawBackdropDim(graphics, width, height, 1.0F);
            this.renderBg(graphics, partialTick, mouseX, mouseY);
        } else {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        if (cinematic) {
            CrimeCinematicChrome.drawPanelFrame(graphics, leftPos - 6, topPos - 6,
                    imageWidth + 12, imageHeight + 12, 1.0F);
            CrimeCinematicChrome.drawParchmentCard(graphics, leftPos + 3, topPos + 2,
                    imageWidth - 6, 17, 1.0F);
            int rowsH = FriskingLayout.rows(menu.slotCount()) * FriskingLayout.SLOT;
            CrimeCinematicChrome.drawSectionWell(graphics, leftPos + 4, topPos + FriskingLayout.TOP - 4,
                    imageWidth - 8, rowsH + 6, 1.0F);
        } else {
            CrimeSprites.panel(graphics, leftPos, topPos, imageWidth, imageHeight);
        }

        for (Slot slot : this.menu.slots) {
            int sx = leftPos + slot.x - 1;
            int sy = topPos + slot.y - 1;
            if (cinematic) {
                CrimeNineSlice.draw(graphics, CrimeCinematicTextures.ROW_IDLE, 96, 28, 4, sx, sy, 18, 18);
            } else {
                CrimeSprites.well(graphics, sx, sy, 18, 18);
            }
            if (isStolenSlot(slot.getItem())) {
                int border = cinematic ? CrimeCinematicPalette.CYAN_BORDER : 0xDDFFB830;
                graphics.fill(sx, sy, sx + 18, sy + 1, border);
                graphics.fill(sx, sy + 17, sx + 18, sy + 18, border);
                graphics.fill(sx, sy + 1, sx + 1, sy + 17, border);
                graphics.fill(sx + 17, sy + 1, sx + 18, sy + 17, border);
            }
        }
    }

    private static boolean isStolenSlot(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        return customData != null && customData.contains(StolenGoodsInventoryProvider.MARKER);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        SeizureKind kind = ClientFriskData.kind();
        if (cinematic) {
            CrimeCinematicTextures.Icon badge = kind == SeizureKind.LAWFUL_SEARCH
                    ? CrimeCinematicTextures.Icon.SHIELD : CrimeCinematicTextures.Icon.MAGNIFIER;
            CrimeCinematicTextures.drawIcon(graphics, badge, this.titleLabelX, this.titleLabelY - 1, 10, 1.0F);
            ScreenText.drawFitted(graphics, this.font, this.title.copy().withStyle(s -> s.withBold(true)),
                    this.titleLabelX + 13, this.titleLabelY, this.imageWidth - 28,
                    CrimeCinematicPalette.PARCHMENT_INK);
        } else {
            ScreenText.drawFitted(graphics, this.font, this.title, this.titleLabelX, this.titleLabelY,
                    this.imageWidth - 16, PanelColours.TEXT);
        }
        Component legend = Component.translatable(kind.messageKey() + ".legend");
        int legendY = FriskingLayout.TOP + FriskingLayout.rows(menu.slotCount()) * FriskingLayout.SLOT + 5;
        int legendColor = cinematic
                ? (kind == SeizureKind.LAWFUL_SEARCH
                        ? CrimeCinematicPalette.DARK_GREEN : CrimeCinematicPalette.DARK_AMBER)
                : PanelColours.TEXT_MUTED;
        ScreenText.drawWrapped(graphics, this.font, legend, 8, legendY, this.imageWidth - 16,
                Math.max(0, this.imageHeight - legendY - 4),
                this.font.lineHeight + 1, legendColor, cinematic);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        int legendTop = topPos + FriskingLayout.TOP + FriskingLayout.rows(menu.slotCount()) * FriskingLayout.SLOT + 5;
        if (mouseX >= leftPos + 8 && mouseX < leftPos + imageWidth - 8
                && mouseY >= legendTop && mouseY < topPos + imageHeight) {
            Component legend = Component.translatable(ClientFriskData.kind().messageKey() + ".legend");
            graphics.renderTooltip(font, font.split(legend, 180), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Slot slot = findSlot(mouseX, mouseY);
        if (slot != null) {
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty()) {
                int count = button == 1 ? Math.max(1, stack.getCount() / 2) : stack.getCount();
                if (CrimeGuiTheme.isCinematic()) {
                    CinematicUiSounds.playSelect();
                }
                CrimeNetwork.sendToServer(new FriskTransferC2SPacket(
                        ClientFriskData.sessionId(), slot.index, ClientFriskData.revision(slot.index), count));
                return true;
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private Slot findSlot(double mouseX, double mouseY) {
        for (Slot slot : this.menu.slots) {
            if (isHovering(slot.x, slot.y, 16, 16, mouseX, mouseY) && slot.isActive()) {
                return slot;
            }
        }
        return null;
    }

    @Override
    public void onClose() {
        ClientFriskData.clear();
        super.onClose();
    }

    @Override
    public void removed() {
        ClientFriskData.clear();
        super.removed();
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop, int button) {
        return mouseX < guiLeft || mouseY < guiTop
                || mouseX >= guiLeft + this.imageWidth || mouseY >= guiTop + this.imageHeight;
    }
}
