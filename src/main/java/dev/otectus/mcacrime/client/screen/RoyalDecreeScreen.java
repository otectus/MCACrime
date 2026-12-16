package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.decree.DecreeMenuService;
import dev.otectus.mcacrime.decree.DecreeReason;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.DecreeActionC2SPacket;
import dev.otectus.mcacrime.network.DecreeMenuS2CPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.UUID;

/**
 * Royal decree warrant screen: viewport-clamped two-column medieval court layout with wax seals.
 */
public final class RoyalDecreeScreen extends Screen {

    private static final int PAGE_SIZE = 4;

    private final DecreeMenuS2CPacket packet;
    private final Screen parent;
    private final long openedNanos = System.nanoTime();
    private int panelW = 320;
    private int panelH = 236;
    private int candidatePage;
    private int openPage;
    private int selected = -1;
    private DecreeReason reason = DecreeReason.TRESPASS;

    public RoyalDecreeScreen(DecreeMenuS2CPacket packet, Screen parent) {
        super(Component.translatable("gui.mcacrime.decree.title"));
        this.packet = packet;
        this.parent = parent;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    private DecreeMenuService.Menu menu() {
        return packet.menu();
    }

    @Override
    protected void init() {
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int topReserve = cinematic ? 28 : 12;
        panelW = Math.min(cinematic ? 364 : 320, Math.max(264, width - 24));
        panelH = Math.min(cinematic ? 260 : 236, Math.max(204, height - topReserve - 12));

        int left = (width - panelW) / 2;
        int top = Math.max(topReserve, (height - panelH) / 2 + (cinematic ? 6 : 0));
        int pad = cinematic ? 12 : 10;
        int colGap = 10;
        int colW = (panelW - pad * 2 - colGap) / 2;
        int colLeft = left + pad;
        int colRight = colLeft + colW + colGap;
        int listY = top + (cinematic ? 50 : 46);
        int rowStep = 21;

        List<DecreeMenuService.Candidate> rows = menu().candidates();
        int start = candidatePage * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE && start + slot < rows.size(); slot++) {
            int index = start + slot;
            DecreeMenuService.Candidate row = rows.get(index);
            Component label = index == selected
                    ? Component.literal("> ").append(row.name()).append(" <") : row.name();
            AbstractButton button = themedBtn(colLeft, listY + slot * rowStep, colW, 19, label,
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        selected = index;
                        rebuild();
                    });
            button.active = row.eligible();
            if (!row.eligible() && !row.reasonKey().isEmpty()) {
                button.setTooltip(Tooltip.create(Component.translatable(row.reasonKey())));
            }
            addRenderableWidget(button);
        }

        int navY = listY + PAGE_SIZE * rowStep + 2;
        if (candidatePage > 0) {
            addRenderableWidget(themedBtn(colLeft, navY, 20, 18, Component.literal("<"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        candidatePage--;
                        selected = -1;
                        rebuild();
                    }));
        }
        if ((candidatePage + 1) * PAGE_SIZE < rows.size()) {
            addRenderableWidget(themedBtn(colLeft + colW - 20, navY, 20, 18, Component.literal(">"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        candidatePage++;
                        selected = -1;
                        rebuild();
                    }));
        }

        addRenderableWidget(themedBtn(colLeft, navY + 21, colW, 19,
                Component.translatable("gui.mcacrime.decree.reason", Component.translatable(reason.labelKey())),
                CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.SCROLL, b -> {
                    DecreeReason[] values = DecreeReason.values();
                    reason = values[(reason.ordinal() + 1) % values.length];
                    rebuild();
                }));

        AbstractButton issue = themedBtn(colLeft, top + panelH - 28, colW, 19,
                Component.translatable("gui.mcacrime.decree.issue"),
                CinematicActionButton.Variant.DANGER, CrimeCinematicTextures.Icon.CROWN, b -> confirmIssue());
        issue.active = selected >= 0 && selected < rows.size() && rows.get(selected).eligible();
        addRenderableWidget(issue);

        List<DecreeMenuService.OpenRow> open = menu().open();
        int openStart = openPage * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE && openStart + slot < open.size(); slot++) {
            DecreeMenuService.OpenRow row = open.get(openStart + slot);
            AbstractButton b = themedBtn(colRight, listY + slot * rowStep, colW, 19,
                    Component.translatable("gui.mcacrime.decree.withdraw_row", row.name()),
                    CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.SEAL,
                    btn -> confirmWithdraw(row));
            b.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.decree.open_row",
                    Component.translatable("mcacrime.decree.reason." + row.reasonId()),
                    TickFormat.compact(row.remainingTicks()))));
            addRenderableWidget(b);
        }
        if (openPage > 0) {
            addRenderableWidget(themedBtn(colRight, navY, 20, 18, Component.literal("<"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        openPage--;
                        rebuild();
                    }));
        }
        if ((openPage + 1) * PAGE_SIZE < open.size()) {
            addRenderableWidget(themedBtn(colRight + colW - 20, navY, 20, 18, Component.literal(">"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        openPage++;
                        rebuild();
                    }));
        }

        addRenderableWidget(themedBtn(colRight, top + panelH - 28, colW, 19,
                Component.translatable("gui.cancel"),
                CinematicActionButton.Variant.STANDARD, null, b -> onClose()));
    }

    private AbstractButton themedBtn(int x, int y, int w, int h, Component msg,
                                     CinematicActionButton.Variant variant,
                                     CrimeCinematicTextures.Icon icon,
                                     java.util.function.Consumer<AbstractButton> onPress) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, w, h, msg, variant, icon, onPress::accept);
        }
        return Button.builder(msg, onPress::accept).bounds(x, y, w, h).build();
    }

    private void confirmIssue() {
        List<DecreeMenuService.Candidate> rows = menu().candidates();
        if (selected < 0 || selected >= rows.size() || minecraft == null) {
            return;
        }
        DecreeMenuService.Candidate row = rows.get(selected);
        DecreeReason chosen = reason;
        minecraft.setScreen(new CrimeConfirmationScreen(this, Component.translatable("gui.mcacrime.decree.issue"),
                row.name(), ActionLegality.CRIMINAL, () -> send(DecreeMenuService.Op.ISSUE, row.player(), chosen.id())));
    }

    private void confirmWithdraw(DecreeMenuService.OpenRow row) {
        if (minecraft == null) {
            return;
        }
        minecraft.setScreen(new CrimeConfirmationScreen(this, Component.translatable("gui.mcacrime.decree.withdraw"),
                row.name(), ActionLegality.LAWFUL, () -> send(DecreeMenuService.Op.WITHDRAW, row.decree(), "")));
    }

    private void send(DecreeMenuService.Op op, UUID subject, String reasonId) {
        CrimeNetwork.CHANNEL.sendToServer(new DecreeActionC2SPacket(UUID.randomUUID(), menu().id(), menu().revision(),
                op, subject, reasonId));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int left = (width - panelW) / 2;
        int top = Math.max(cinematic ? 28 : 12, (height - panelH) / 2 + (cinematic ? 6 : 0));
        int pad = cinematic ? 12 : 10;
        int colGap = 10;
        int colW = (panelW - pad * 2 - colGap) / 2;
        int colLeft = left + pad;
        int colRight = colLeft + colW + colGap;

        if (!cinematic) {
            renderBackground(graphics);
            CrimeSprites.panel(graphics, left, top, panelW, panelH);
            ScreenText.drawFittedCentered(graphics, font, title, left + panelW / 2, top + 8,
                    panelW - 20, PanelColours.TEXT, false);
            ScreenText.drawFittedCentered(graphics, font, menu().village(), left + panelW / 2, top + 20,
                    panelW - 20, PanelColours.TEXT_MUTED, false);
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.decree.present"),
                    colLeft, top + 34, colW, PanelColours.TEXT);
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.decree.open"),
                    colRight, top + 34, colW, PanelColours.TEXT);
            drawEmptyAndTerms(graphics, colLeft, colRight, colW, top, false, 1.0F);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 170.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, left, top, panelW, panelH, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, left + panelW / 2, top,
                panelW - 28, title, open);

        ScreenText.drawFittedCentered(graphics, font, menu().village(), left + panelW / 2, top + 19,
                panelW - 36, CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_SPEAKER, open), true);

        CrimeCinematicChrome.drawSectionWell(graphics, colLeft - 3, top + 32, colW + 6, 128, open);
        CrimeCinematicChrome.drawSectionWell(graphics, colRight - 3, top + 32, colW + 6, 128, open);
        CrimeCinematicChrome.drawSectionHeader(graphics, font, CrimeCinematicTextures.Icon.CROWN,
                Component.translatable("gui.mcacrime.decree.present"), colLeft - 2, top + 36, colW + 4, open);
        CrimeCinematicChrome.drawSectionHeader(graphics, font, CrimeCinematicTextures.Icon.SEAL,
                Component.translatable("gui.mcacrime.decree.open"), colRight - 2, top + 36, colW + 4, open);

        drawEmptyAndTerms(graphics, colLeft, colRight, colW, top, true, open);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawEmptyAndTerms(GuiGraphics graphics, int colLeft, int colRight, int colW, int top,
                                   boolean cinematic, float alpha) {
        int muted = cinematic
                ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_MUTED, alpha)
                : PanelColours.TEXT_MUTED;
        if (menu().candidates().isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.decree.nobody"),
                    colLeft + 4, top + 56, colW - 8, 76, font.lineHeight + 2, muted, false);
        }
        if (menu().open().isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.decree.none_open"),
                    colRight + 4, top + 56, colW - 8, 76, font.lineHeight + 2, muted, false);
        }

        int totalCandPages = Math.max(1, (menu().candidates().size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int totalOpenPages = Math.max(1, (menu().open().size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (totalCandPages > 1) {
            ScreenText.drawFittedCentered(graphics, font,
                    Component.literal((candidatePage + 1) + "/" + totalCandPages),
                    colLeft + colW / 2, top + 141, colW - 44, muted, false);
        }
        if (totalOpenPages > 1) {
            ScreenText.drawFittedCentered(graphics, font,
                    Component.literal((openPage + 1) + "/" + totalOpenPages),
                    colRight + colW / 2, top + 141, colW - 44, muted, false);
        }

        Component terms = menu().payable()
                ? Component.translatable("gui.mcacrime.decree.terms", TickFormat.compact(menu().durationTicks()),
                menu().fine())
                : Component.translatable("gui.mcacrime.decree.terms_unpayable", TickFormat.compact(menu().durationTicks()));
        int termsY = top + panelH - 50;
        if (cinematic) {
            CrimeCinematicChrome.drawParchmentCard(graphics, colLeft - 2, termsY - 4, panelW - 20, 22, alpha);
            ScreenText.drawFittedCentered(graphics, font, terms, leftEdgeCenter(colLeft, panelW - 20), termsY + 2,
                    panelW - 36, CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, alpha), false);
        } else {
            ScreenText.drawWrapped(graphics, font, terms, colLeft, termsY - 2, panelW - 20, 21,
                    font.lineHeight + 1, PanelColours.TEXT_MUTED, false);
        }
    }

    private static int leftEdgeCenter(int x, int w) {
        return x - 2 + w / 2;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
