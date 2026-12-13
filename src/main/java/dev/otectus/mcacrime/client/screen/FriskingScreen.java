package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientFriskData;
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
 * Looking through somebody's pockets (M5.2).
 *
 * <p>Drawn with this mod's own sprite sheet rather than a container background, and written without
 * any of the upstream screen's library helpers — the whole of it is vanilla
 * {@link AbstractContainerScreen} plus {@link CrimeSprites}.
 *
 * <p>It is a viewer with one verb. Clicking a slot sends a transfer request and nothing else: the
 * menu itself rejects every vanilla click type server-side, so there is no drag, no shift-move, no
 * double-click collect and no cursor stack to lose. Left-click asks for the whole stack, right-click
 * for half, and both are only ever requests — what actually moves is decided on the server.
 */
public class FriskingScreen extends AbstractContainerScreen<FriskingMenu> {

    private SeizureKind lastLegendKind;

    public FriskingScreen(FriskingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = FriskingLayout.WIDTH;
        this.imageHeight = FriskingLayout.height(menu.slotCount());
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        // There is no player inventory on this screen, so vanilla's inventory label would name a
        // section that is not drawn.
        this.inventoryLabelY = Integer.MIN_VALUE;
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
        int legendLines = Math.max(1, this.font.split(legend, Math.max(40, this.imageWidth - 16)).size());
        int slotsHeight = FriskingLayout.height(menu.slotCount());
        int preferredHeight = slotsHeight + Math.max(0, (legendLines - 1) * (this.font.lineHeight + 1));
        this.imageHeight = Math.max(slotsHeight, Math.min(height - 8, preferredHeight));
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        CrimeSprites.panel(graphics, leftPos, topPos, imageWidth, imageHeight);
        for (Slot slot : this.menu.slots) {
            int sx = leftPos + slot.x - 1;
            int sy = topPos + slot.y - 1;
            CrimeSprites.well(graphics, sx, sy, 18, 18);
            if (isStolenSlot(slot.getItem())) {
                int border = 0xDDFFB830;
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
        ScreenText.drawFitted(graphics, this.font, this.title, this.titleLabelX, this.titleLabelY,
                this.imageWidth - 16, PanelColours.TEXT);
        Component legend = Component.translatable(ClientFriskData.kind().messageKey() + ".legend");
        int legendY = FriskingLayout.TOP + FriskingLayout.rows(menu.slotCount()) * FriskingLayout.SLOT + 4;
        ScreenText.drawWrapped(graphics, this.font, legend, 8, legendY, this.imageWidth - 16,
                Math.max(0, this.imageHeight - legendY - 4),
                this.font.lineHeight + 1, PanelColours.TEXT_MUTED, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 1.21.1's AbstractContainerScreen.render draws the background itself, so unlike the 1.20.1
        // original this does not call renderBackground.
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        int legendTop = topPos + FriskingLayout.TOP + FriskingLayout.rows(menu.slotCount()) * FriskingLayout.SLOT + 4;
        if (mouseX >= leftPos + 8 && mouseX < leftPos + imageWidth - 8
                && mouseY >= legendTop && mouseY < topPos + imageHeight) {
            Component legend = Component.translatable(ClientFriskData.kind().messageKey() + ".legend");
            graphics.renderTooltip(font, font.split(legend, 180), mouseX, mouseY);
        }
    }

    /**
     * One click, one request.
     *
     * <p>Deliberately not routed through {@code super.mouseClicked}: that would feed the click into
     * the vanilla menu click pipeline, which this menu rejects wholesale. Sending the intent directly
     * is both the only thing that works and the only thing that should.
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Slot slot = findSlot(mouseX, mouseY);
        if (slot != null) {
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty()) {
                int count = button == 1 ? Math.max(1, stack.getCount() / 2) : stack.getCount();
                CrimeNetwork.sendToServer(new FriskTransferC2SPacket(
                        ClientFriskData.sessionId(), slot.index, ClientFriskData.revision(slot.index),
                        count));
                return true;
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** The slot under the cursor, or null. */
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
}
