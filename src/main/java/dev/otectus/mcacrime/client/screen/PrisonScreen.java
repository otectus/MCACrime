package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.UUID;

public final class PrisonScreen extends Screen {
    private final Screen parent;
    private PrisonPageS2CPacket page;
    private int x, y, wait, confirmation, age;
    private boolean denied;

    public PrisonScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    public static Component label(String key, Object... args) {
        return Component.translatable("gui.mcacrime.prison." + key, args);
    }

    public static void accept(PrisonPageS2CPacket msg) {
        var mc = Minecraft.getInstance();
        if (mc.screen == null && mc.player != null && mc.level != null && msg.feedback().equals("desk")) {
            var desk = new PrisonScreen(null);
            desk.denied = msg.actions() < 0;
            desk.page = desk.denied ? null : msg;
            mc.setScreen(desk);
            return;
        }
        if (mc.screen instanceof PrisonScreen screen) {
            screen.wait = screen.confirmation = screen.age = 0;
            screen.denied = msg.actions() < 0;
            screen.page = screen.denied ? null : msg;
            screen.init();
        }
    }

    private void send(int action) {
        if (wait != 0) return;
        wait = 1;
        CrimeNetwork.sendToServer(new PrisonRequestC2SPacket(page == null ? new UUID(0, 0) : page.context(), action));
    }

    @Override protected void init() {
        clearWidgets();
        x = Math.max(4, width / 2 - 144);
        y = Math.max(4, height / 2 - 104);
        add("back", 198, 178, 78, -1);
        if (page == null) {
            if (!denied) send(0);
            else add("refresh", 12, 178, 84, 0);
            return;
        }
        if (page.detail() != null) {
            var d = page.detail();
            String[] sections = {"prisoners", "staff", "history", "rules"};
            for (int i = 0; i < sections.length; i++) {
                boolean allowed = i == 0 ? (page.actions() & 8192) != 0 : i != 2 || (page.actions() & 16384) != 0;
                if (allowed) add(sections[i], 12 + i * 67, 28, 64, 26 + i).active = d.tab() != 26 + i;
            }
            if (confirmation >= 32) {
                add("confirm", 12, 132, 128, confirmation);
                add("cancel", 148, 132, 128, d.tab());
            } else if (d.tab() == 27 && (d.flags() & 1) != 0 && d.count() > 0) {
                if ((d.flags() & 4) == 0) add("appoint", 12, 132, 264, 32);
                else {
                    add("shift", 12, 132, 128, 33);
                    add("dismiss", 148, 132, 128, 34);
                }
            } else if (d.tab() == 29 && (d.flags() & 2) != 0) {
                add("visits", 12, 132, 86, 35);
                add("bail", 101, 132, 86, 36);
                add("hours", 190, 132, 86, 37);
            }
            if (d.tab() != 29) {
                add("previous", 12, 178, 44, 30).active = d.index() > 0;
                add("next", 60, 178, 44, 31).active = d.index() + 1 < d.count();
            }
            add("overview", 108, 178, 86, 24);
            return;
        }
        if (page.cell() != null) {
            var cell = page.cell();
            if (confirmation == 23) {
                add("confirm", 12, 145, 128, 23);
                add("cancel", 148, 145, 128, 20);
            } else {
                add("previous", 12, 145, 52, 21).active = cell.page() > 0;
                add("next", 67, 145, 52, 22).active = cell.page() + 1 < page.slots();
                add(cell.disabled() ? "enable" : "disable", 124, 145, 152, 23).active =
                        (page.actions() & 1) != 0 && cell.occupancy().equals("vacant");
            }
            add("overview", 12, 178, 120, 24);
            return;
        }
        if ((page.actions() & 64) != 0) {
            add("replace_drain", 12, 128, 131, 17);
            add("keep", 145, 128, 131, 18);
            add("replace_overflow", 12, 149, 131, 19);
            add("cancel", 145, 149, 131, 15);
            return;
        }
        if (confirmation != 0 || (page.actions() & 112) != 0) {
            int action = confirmation != 0 ? confirmation : (page.actions() & 16) != 0 ? 13 : 14;
            add("confirm", 12, 145, 128, action);
            add("cancel", 148, 145, 128, 15);
            return;
        }
        if ((page.actions() & 1536) != 0)
            add((page.actions() & 512) != 0 ? "world" : "local", 8, 6, 70, 25);
        if (page.slots() > 0) add("cells", 213, 6, 67, 20);
        String[] tabs = {"current", "retired", "all"};
        for (int i = 0; i < 3; i++) add(tabs[i], 12 + i * 89, 28, 86, 3 + i).active = i != page.filter();
        add("previous", 12, 178, 44, 1).active = page.page() > 0;
        add("next", 60, 178, 44, 2).active = page.page() + 1 < page.total();
        if (page.total() > 0) add("staff", 108, 178, 86, 27);
        else add("refresh", 108, 178, 86, 15);
        if ((page.actions() & 1) != 0) {
            String[] priorities = {"primary", "secondary", "overflow", "inactive"};
            boolean review = (page.actions() & 128) != 0;
            if (review) priorities[0] = "review";
            int total = 0;
            for (String key : priorities) total += font.width(label(key)) + 12;
            int left = 12;
            for (int i = 0; i < priorities.length; i++) {
                int available = 276 - left - 3 * (3 - i);
                int desired = font.width(label(priorities[i])) + 12;
                int size = i == 3 ? available : Math.round((float) available * desired / total);
                add(priorities[i], left, 113, size, i == 0 && review ? 16 : 6 + i)
                        .active = (page.actions() & 8) == 0;
                left += size + 3;
                total -= desired;
            }
            add((page.actions() & 8) != 0 ? "stop" : "drain", 12, 135, 86, 10);
            add("retire", 101, 135, 86, 11);
            add("rescan", 190, 135, 86, 14);
        } else if ((page.actions() & 2) != 0) {
            add("restore", 12, 135, 84, 11);
            if ((page.actions() & 4) != 0) add("delete", 100, 135, 176, 12);
        }
    }

    private CinematicActionButton add(String key, int dx, int dy, int w, int action) {
        boolean tab = action >= 3 && action <= 5 || action >= 26 && action <= 29;
        boolean destructive = action == 12 || action == 13 || action == 34
                || action == 11 && page != null && (page.actions() & 1) != 0;
        var style = tab ? CinematicActionButton.Variant.TAB : destructive
                ? CinematicActionButton.Variant.DANGER : CinematicActionButton.Variant.STANDARD;
        var button = new CinematicActionButton(x + dx, y + dy, w, 18, label(key), style, null, b -> {
            if (action == -1) onClose();
            else if ((action >= 32 || action == 23 || action >= 6 && action <= 11) && confirmation == 0) {
                confirmation = action;
                init();
            } else send(action);
        });
        if (tab && page != null) button.setTabSelected(action < 6 ? page.filter() == action - 3
                : page.detail() != null && page.detail().tab() == action);
        if (font.width(button.getMessage()) > w - 12)
            button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(button.getMessage()));
        return addRenderableWidget(button);
    }

    @Override public void tick() {
        if (page != null && (minecraft == null || minecraft.level == null || age >= 1190)) {
            page = null;
            confirmation = wait = 0;
            denied = true;
            init();
            return;
        }
        if (wait != 0 && ++wait > 80) {
            wait = 0;
            denied = true;
            page = null;
            init();
        } else if (page != null && page.cell() != null) {
            if (++age > 100 && confirmation == 0) send(20);
        } else if (page != null && ++age > 200 && confirmation == 0 && (page.actions() & 112) == 0) send(15);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        if (CrimeGuiTheme.isCinematic()) {
            CrimeCinematicChrome.drawBackdropDim(g, width, height, 1);
            CrimeCinematicChrome.drawPanelFrame(g, x, y, 288, 208, 1);
        } else {
            super.renderBackground(g, mx, my, partial);
            g.fill(x, y, x + 288, y + 208, 0xff252322);
        }
        renderPanelContent(g);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
    }

    private void renderPanelContent(GuiGraphics g) {
        if (CrimeGuiTheme.isCinematic() && page != null) {
            int top = page.cell() != null ? 26 : 48;
            int bottom = page.cell() != null ? 137 : page.detail() != null ? 127 : 109;
            CrimeCinematicChrome.drawSectionWell(g, x + 8, y + top, 272, bottom - top, 1);
        }
        ScreenText.drawFittedCentered(g, font, title, x + 144, y + 12, 128, 0xffecc781, true);
        if (page == null) line(g, 70, label(denied ? "denied" : "loading"));
        else if (page.detail() != null) {
            var d = page.detail();
            line(g, 52, Component.literal(page.name()));
            if (d.tab() == 29) {
                line(g, 68, label("rule_state", label("visits"), label(d.visits() ? "enabled" : "disabled_rule")));
                line(g, 83, label("rule_state", label("bail"), label(d.bail() ? "enabled" : "disabled_rule")));
                line(g, 98, label("hours_range", (6 + d.opens() / 1000) % 24, (6 + d.closes() / 1000) % 24));
            } else if (d.count() == 0) line(g, 78, label("no_entries"));
            else {
                line(g, 68, Component.literal((d.index() + 1) + "/" + d.count() + " · " + d.title()));
                line(g, 83, d.tab() == 28 ? Component.translatableWithFallback(
                        "gui.mcacrime.prison.log." + d.state(), d.state()) : label(d.state()));
                line(g, 98, d.tab() == 26 ? label("remaining", d.note()) : d.tab() == 28
                        ? historyDetail(d.state(), d.note()) : Component.literal(d.note()));
            }
            if (confirmation >= 32) line(g, 114, label("check", label(new String[]{
                    "appoint", "shift", "dismiss", "visits", "bail", "hours"}[confirmation - 32])));
            else if (!page.feedback().isEmpty()) line(g, 157, label(page.feedback()));
        } else if (page.cell() != null) {
            var cell = page.cell();
            line(g, 30, label("cell", cell.index(), cell.stand().getY(), page.name()));
            line(g, 45, label(cell.occupancy()).copy().append(" · ").append(label(cell.health())));
            line(g, 60, label("stand", cell.stand().toShortString()));
            line(g, 74, label("bed", cell.bed() == null ? "?" : cell.bed().toShortString()));
            line(g, 88, label("door", cell.door() == null ? "?" : cell.door().toShortString()));
            line(g, 102, label("exit", cell.exit().toShortString()));
            line(g, 118, confirmation == 23 ? label("check", label(cell.disabled() ? "enable" : "disable"))
                    : page.feedback().equals("blocked") ? label("blocked")
                    : label(cell.disabled() || !cell.admitting() ? "paused" : "intake"));
        } else {
            if (page.total() == 0) line(g, 72, label("empty"));
            else {
                line(g, 53, Component.literal((page.page() + 1) + "/" + page.total() + " · " + (page.village().isEmpty() ? label("manual").getString() : page.village())));
                line(g, 67, Component.literal(page.name() + " · " + page.entrance()));
                line(g, 81, Component.literal(java.util.Arrays.stream(page.status().split(" · "))
                        .map(value -> label(value.toLowerCase(java.util.Locale.ROOT)).getString())
                        .collect(java.util.stream.Collectors.joining(" · "))));
                line(g, 95, label("capacity", page.free(), page.occupied(), page.reserved(), page.slots()));
            }
            if ((page.actions() & 1) != 0 && confirmation == 0
                    && (page.feedback().isEmpty() || page.feedback().equals("desk"))) {
                line(g, 160, label((page.actions() & 4096) != 0 ? "shortage"
                        : (page.actions() & 2048) != 0 ? "stocked" : (page.actions() & 256) != 0 ? "staffed" : "uncovered"));
            }
            if ((page.actions() & 16) != 0) {
                var values = page.feedback().split("/");
                if (values.length == 5) {
                    line(g, 27, Component.literal(values[1]));
                    if (minecraft != null && minecraft.level != null) {
                        line(g, 40, Component.literal(minecraft.level.dimension().location().toString()));
                    }
                    line(g, 112, label("impact", values[2], values[3]));
                    line(g, 123, label(values[4].toLowerCase(java.util.Locale.ROOT)));
                }
                line(g, 134, label("irreversible"));
            } else if (confirmation != 0) line(g, 119, label("check", label(new String[]{"primary", "secondary", "overflow",
                    "inactive", (page.actions() & 8) == 0 ? "drain" : "stop", (page.actions() & 1) != 0
                    ? "retire" : "restore"}[confirmation - 6])));
            else if (!page.feedback().isEmpty() && !page.feedback().equals("desk")) {
                String[] fields = page.feedback().split("/");
                line(g, (page.actions() & 112) == 0 ? 160 : 112,
                        fields.length == 4 ? label("replace", fields[1], fields[2], fields[3]) :
                        fields.length == 3 ? label("scan", fields[1], fields[2]) : label(fields[0]));
            }
        }
    }

    public PrisonPageS2CPacket.Cell overlay() {
        return page == null || age > 100 || wait != 0 || denied ? null : page.cell();
    }

    private static Component historyDetail(String action, String detail) {
        var values = detail.split(" → ", 2);
        if (values.length != 2) return Component.literal(detail);
        if (action.equals("priority") || action.equals("retired") || action.equals("restored"))
            return label(values[0].toLowerCase(java.util.Locale.ROOT)).copy().append(" → ")
                    .append(label(values[1].toLowerCase(java.util.Locale.ROOT)));
        if (action.equals("cell") && values[0].matches("#[0-9]+ disabled (true|false)"))
            return Component.literal(values[0].split(" ")[0] + " · ")
                    .append(label(values[0].endsWith("true") ? "paused" : "intake")).append(" → ")
                    .append(label(values[1].equals("true") ? "paused" : "intake"));
        if (action.equals("drain")) return label(values[0].equals("true") ? "draining" : "active")
                .copy().append(" → ").append(label(values[1].equals("true") ? "draining" : "active"));
        if (action.equals("rules") && values[0].matches("(visits|bail)=(true|false)"))
            return label(values[0].split("=")[0]).copy().append(" · ")
                    .append(label(values[0].endsWith("true") ? "enabled" : "disabled_rule")).append(" → ")
                    .append(label(values[1].equals("true") ? "enabled" : "disabled_rule"));
        if (action.equals("rules") && values[0].startsWith("hours="))
            return label("hours").copy().append(" · " + detail.substring(6));
        return Component.literal(detail);
    }

    private void line(GuiGraphics g, int dy, Component text) {
        ScreenText.drawFitted(g, font, text, x + 13, y + dy, 262, 0xfff8ead2);
    }

    @Override public void onClose() {
        if (page != null && (page.actions() & 112) != 0) send(15);
        if (minecraft != null) minecraft.setScreen(parent);
    }
    @Override public boolean isPauseScreen() { return false; }
}
