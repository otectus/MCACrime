package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class PrisonScreen extends Screen {
    private final Screen parent;
    private PrisonPageS2CPacket page;
    private int x, y, wait, confirmation, age;
    private boolean denied;

    private record TooltipZone(int x0, int y0, int x1, int y1, List<Component> lines) {
        boolean contains(int mx, int my) {
            return mx >= x0 && mx <= x1 && my >= y0 && my <= y1;
        }
    }

    private final List<TooltipZone> tooltipZones = new ArrayList<>();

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

    private static final int PANEL_W = 288;
    private static final int PANEL_H = 222;

    @Override protected void init() {
        clearWidgets();
        x = Math.max(4, width / 2 - PANEL_W / 2);
        y = Math.max(4, height / 2 - PANEL_H / 2);
        add("back", 198, 194, 78, -1);
        if (page == null) {
            if (!denied) send(0);
            else add("refresh", 12, 194, 84, 0);
            return;
        }
        if (page.detail() != null) {
            var d = page.detail();
            String[] sections = {"prisoners", "staff", "history", "rules"};
            for (int i = 0; i < sections.length; i++) {
                boolean allowed = i == 0 ? (page.actions() & 8192) != 0 : i != 2 || (page.actions() & 16384) != 0;
                if (allowed) add(sections[i], 12 + i * 67, 28, 64, 26 + i).active = d.tab() != 26 + i;
            }
            if (confirmation >= 32 && confirmation <= 37) {
                add("confirm", 12, 146, 128, confirmation);
                add("cancel", 148, 146, 128, d.tab());
            } else if (d.tab() == 27 && (d.flags() & 1) != 0 && d.count() > 0) {
                if ((d.flags() & 4) == 0) add("appoint", 12, 146, 264, 32);
                else {
                    add("shift", 12, 146, 128, 33);
                    add("dismiss", 148, 146, 128, 34);
                }
            } else if (d.tab() == 29 && (d.flags() & 2) != 0) {
                add("visits", 12, 146, 86, 35);
                add("bail", 101, 146, 86, 36);
                add("hours", 190, 146, 86, 37);
            }
            if (d.tab() != 29) {
                add("previous", 12, 194, 44, 30).active = d.index() > 0;
                add("next", 60, 194, 44, 31).active = d.index() + 1 < d.count();
            }
            add("overview", 108, 194, 86, 24);
            return;
        }
        if (page.cell() != null) {
            var cell = page.cell();
            if (confirmation == 23) {
                add("confirm", 12, 160, 128, 23);
                add("cancel", 148, 160, 128, 20);
            } else {
                add("previous", 12, 160, 52, 21).active = cell.page() > 0;
                add("next", 67, 160, 52, 22).active = cell.page() + 1 < page.slots();
                add(cell.disabled() ? "enable" : "disable", 124, 160, 152, 23).active =
                        (page.actions() & 1) != 0 && cell.occupancy().equals("vacant");
            }
            add("overview", 12, 194, 120, 24);
            return;
        }
        if ((page.actions() & 64) != 0) {
            add("replace_drain", 12, 134, 131, 17);
            add("keep", 145, 134, 131, 18);
            add("replace_overflow", 12, 156, 131, 19);
            add("cancel", 145, 156, 131, 15);
            return;
        }
        if (confirmation != 0 || (page.actions() & 112) != 0) {
            int action = confirmation != 0 ? confirmation : (page.actions() & 16) != 0 ? 13 : 14;
            add("confirm", 12, 154, 128, action);
            add("cancel", 148, 154, 128, 15);
            return;
        }
        if ((page.actions() & 1536) != 0)
            add((page.actions() & 512) != 0 ? "world" : "local", 8, 6, 70, 25);
        if (page.slots() > 0) add("cells", 213, 6, 67, 20);
        String[] tabs = {"current", "retired", "all"};
        for (int i = 0; i < 3; i++) add(tabs[i], 12 + i * 89, 28, 86, 3 + i).active = i != page.filter();
        add("previous", 12, 194, 44, 1).active = page.page() > 0;
        add("next", 60, 194, 44, 2).active = page.page() + 1 < page.total();
        if (page.total() > 0) add("staff", 108, 194, 86, 27);
        else add("refresh", 108, 194, 86, 15);
        if ((page.actions() & 1) != 0) {
            addPriorityRow(true);
            add((page.actions() & 8) != 0 ? "stop" : "drain", 12, 133, 86, 10);
            add("retire", 101, 133, 86, 11);
            add("rescan", 190, 133, 86, 14);
            add(page.manualExit() != null ? "change_exit" : "set_exit", 12, 153, 130, 38);
            add("reset_exit", 146, 153, 130, 39).active = page.manualExit() != null;
        } else if ((page.actions() & 2) != 0) {
            addPriorityRow(false);
            add("restore", 12, 133, 94, 11);
            if ((page.actions() & 4) != 0) add("delete", 110, 133, 166, 12);
        }
    }

    private void addPriorityRow(boolean allowReview) {
        String[] priorities = {"primary", "secondary", "overflow", "inactive"};
        boolean review = allowReview && (page.actions() & 128) != 0;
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
    }

    private CinematicActionButton add(String key, int dx, int dy, int w, int action) {
        boolean tab = action >= 3 && action <= 5 || action >= 26 && action <= 29;
        boolean destructive = action == 12 || action == 13 || action == 34
                || action == 11 && page != null && (page.actions() & 1) != 0;
        var style = tab ? CinematicActionButton.Variant.TAB : destructive
                ? CinematicActionButton.Variant.DANGER : CinematicActionButton.Variant.STANDARD;
        var button = new CinematicActionButton(x + dx, y + dy, w, 18, label(key), style, null, b -> {
            if (action == -1) onClose();
            else if ((action >= 32 && action <= 37 || action == 39 || action == 23 || action >= 6 && action <= 11) && confirmation == 0) {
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
        } else if (page != null && confirmation == 0 && (page.actions() & 112) == 0) {
            int refreshAfter = page.notice() != null && page.notice().isError() ? 400 : 200;
            if (++age > refreshAfter) send(15);
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        tooltipZones.clear();
        if (CrimeGuiTheme.isCinematic()) {
            CrimeCinematicChrome.drawBackdropDim(g, width, height, 1);
            CrimeCinematicChrome.drawPanelFrame(g, x, y, PANEL_W, PANEL_H, 1);
        } else {
            super.renderBackground(g, mx, my, partial);
            g.fill(x, y, x + PANEL_W, y + PANEL_H, 0xff252322);
        }
        renderPanelContent(g);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        renderHoverTooltip(g, mx, my);
    }

    private void renderPanelContent(GuiGraphics g) {
        if (CrimeGuiTheme.isCinematic() && page != null) {
            int top = page.cell() != null ? 26 : 48;
            int bottom = page.cell() != null ? 156 : page.detail() != null ? 140 : 111;
            CrimeCinematicChrome.drawSectionWell(g, x + 8, y + top, 272, bottom - top, 1);
        }
        ScreenText.drawFittedCentered(g, font, title, x + 144, y + 12, 128, 0xffecc781, true);
        if (page == null) line(g, 74, label(denied ? "denied" : "loading"));
        else if (page.detail() != null) {
            var d = page.detail();
            line(g, 52, Component.literal(page.name()));
            if (d.tab() == 29) {
                line(g, 68, label("rule_state", label("visits"), label(d.visits() ? "enabled" : "disabled_rule")));
                line(g, 84, label("rule_state", label("bail"), label(d.bail() ? "enabled" : "disabled_rule")));
                line(g, 100, label("hours_range", (6 + d.opens() / 1000) % 24, (6 + d.closes() / 1000) % 24));
            } else if (d.count() == 0) line(g, 80, label("no_entries"));
            else {
                line(g, 68, Component.literal((d.index() + 1) + "/" + d.count() + " · " + d.title()));
                line(g, 84, d.tab() == 28 ? Component.translatableWithFallback(
                        "gui.mcacrime.prison.log." + d.state(), d.state()) : label(d.state()));
                line(g, 100, d.tab() == 26 ? label("remaining", d.note()) : d.tab() == 28
                        ? historyDetail(d.state(), d.note()) : Component.literal(d.note()));
            }
            if (confirmation >= 32 && confirmation <= 37) {
                line(g, 122, label("check", label(new String[]{
                        "appoint", "shift", "dismiss", "visits", "bail", "hours"}[confirmation - 32])));
            } else if (page.notice() != null && page.notice().hasSummary()) {
                drawNotice(g, 170, 21, page.notice());
            } else if (!page.feedback().isEmpty()) {
                line(g, 174, label(page.feedback()));
            }
        } else if (page.cell() != null) {
            var cell = page.cell();
            line(g, 29, label("cell", cell.index(), cell.stand().getY(), page.name()));
            Component stateLine = label(cell.occupancy()).copy().append(" · ").append(label(cell.health()));
            coloredLine(g, 41, stateLine, cellStateColor(cell));
            coloredLine(g, 53, availabilityLabel(cell.availability()), availabilityColor(cell.availability()));
            line(g, 65, label("stand", cell.stand().toShortString()));
            line(g, 76, label("bed", cell.bed() == null ? "?" : cell.bed().toShortString()));
            line(g, 87, label("door", cell.door() == null ? "?" : cell.door().toShortString()));
            line(g, 98, label("detected_exit", cell.exit().toShortString()));
            if (cell.manualExit() && !cell.exitFallback().isEmpty()) {
                coloredLine(g, 109, label("effective_exit_fallback", cell.effectiveExit().toShortString()), 0xffffb84d);
                coloredLine(g, 120, label("exit_fallback_reason", exitReasonLabel(cell.exitFallback())), 0xffff8f5c);
            } else if (cell.manualExit()) {
                coloredLine(g, 109, label("effective_exit_manual", cell.effectiveExit().toShortString()), 0xff7ce8c8);
            } else {
                line(g, 109, label("effective_exit_auto", cell.effectiveExit().toShortString()));
            }
            if (confirmation == 23) {
                line(g, 134, label("check", label(cell.disabled() ? "enable" : "disable")));
            } else if (page.notice() != null && page.notice().hasSummary()) {
                drawNotice(g, 133, 20, page.notice());
            } else if (page.feedback().equals("blocked")) {
                coloredLine(g, 136, label("blocked"), 0xffff8b80);
            }
        } else {
            if (page.total() == 0) {
                line(g, 74, label("empty"));
            } else {
                line(g, 50, Component.literal((page.page() + 1) + "/" + page.total() + " · "
                        + (page.village().isEmpty() ? label("manual").getString() : page.village())));
                line(g, 60, Component.literal(page.name()));
                line(g, 70, Component.literal(java.util.Arrays.stream(page.status().split(" · "))
                        .map(value -> label(value.toLowerCase(Locale.ROOT)).getString())
                        .collect(java.util.stream.Collectors.joining(" · "))));
                line(g, 80, label("capacity", page.free(), page.occupied(), page.reserved(), page.slots()));
                Component breakdown = cellBreakdownLine(page);
                if (breakdown != null) {
                    coloredLineWithTooltip(g, 90, breakdown, breakdownColor(page), cellBreakdownTooltip(page));
                }
                if (page.manualExit() != null && !page.exitFallback().isEmpty()) {
                    coloredLine(g, 100, label("release_manual_fallback", page.manualExit().toShortString(), page.entrance()), 0xffffb84d);
                } else if (page.manualExit() != null) {
                    coloredLine(g, 100, label("release_manual", page.manualExit().toShortString()), 0xff7ce8c8);
                } else {
                    line(g, 100, label("release_auto", page.entrance()));
                }
            }
            if ((page.actions() & 16) != 0) {
                var values = page.feedback().split("/");
                if (values.length == 5) {
                    line(g, 27, Component.literal(values[1]));
                    if (minecraft != null && minecraft.level != null) {
                        line(g, 40, Component.literal(minecraft.level.dimension().location().toString()));
                    }
                    line(g, 114, label("impact", values[2], values[3]));
                    line(g, 126, label(values[4].toLowerCase(Locale.ROOT)));
                }
                line(g, 139, label("irreversible"));
            } else if (confirmation != 0) {
                Component actionName = confirmation == 39 ? label("reset_exit") : label(new String[]{"primary", "secondary", "overflow",
                        "inactive", (page.actions() & 8) == 0 ? "drain" : "stop", (page.actions() & 1) != 0
                        ? "retire" : "restore"}[confirmation - 6]);
                drawWrappedWithTooltip(g, 124, 24, label("check", actionName), 0xfff8ead2, List.of());
            } else if (page.notice() != null && page.notice().hasSummary() && (page.actions() & 112) == 0) {
                boolean retiredLayout = (page.actions() & 2) != 0 && (page.actions() & 1) == 0;
                int top = retiredLayout ? 155 : 173;
                int heightBox = retiredLayout ? 36 : 19;
                drawNotice(g, top, heightBox, page.notice());
            } else if (!page.feedback().isEmpty() && !page.feedback().equals("desk")) {
                String[] fields = page.feedback().split("/");
                Component text = fields.length == 4 ? label("replace", fields[1], fields[2], fields[3])
                        : fields.length == 3 ? label("scan", fields[1], fields[2]) : label(fields[0]);
                int top = (page.actions() & 112) == 0 ? 174 : 118;
                int color = page.feedback().equals("blocked") ? 0xffff8b80
                        : page.feedback().equals("updated") || page.feedback().equals("exit_reset") ? 0xff7ce8a4 : 0xfff8ead2;
                drawWrappedWithTooltip(g, top, 19, text, color, List.of(text));
            } else if (page.manualExit() != null && !page.exitFallback().isEmpty() && (page.actions() & 112) == 0) {
                coloredLine(g, 176, label("exit_fallback_reason", exitReasonLabel(page.exitFallback())), 0xffffb84d);
            } else if ((page.actions() & 1) != 0 && (page.actions() & 112) == 0) {
                line(g, 176, label((page.actions() & 4096) != 0 ? "shortage"
                        : (page.actions() & 2048) != 0 ? "stocked" : (page.actions() & 256) != 0 ? "staffed" : "uncovered"));
            }
        }
    }

    private void drawNotice(GuiGraphics g, int dy, int maxHeight, PrisonPageS2CPacket.Feedback notice) {
        Component summary = notice.summary();
        int color = notice.isError() ? 0xffff8b80 : notice.isSuccess() ? 0xff7ce8a4 : 0xffffd878;
        List<Component> tip = new ArrayList<>();
        tip.add(summary.copy().withStyle(notice.isError() ? ChatFormatting.RED
                : notice.isSuccess() ? ChatFormatting.GREEN : ChatFormatting.GOLD));
        if (notice.hasHint()) {
            tip.add(notice.hint().copy().withStyle(ChatFormatting.GRAY));
        }
        drawWrappedWithTooltip(g, dy, maxHeight, summary, color, tip);
    }

    private void drawWrappedWithTooltip(GuiGraphics g, int dy, int maxHeight, Component text, int color,
                                        List<Component> tooltip) {
        int lineStep = 9;
        int maxWidth = 262;
        List<FormattedCharSequence> lines = font.split(text, maxWidth);
        int maxLines = Math.max(1, ScreenText.maxLinesThatFit(maxHeight, font.lineHeight, lineStep));
        int count = Math.min(lines.size(), maxLines);
        for (int i = 0; i < count; i++) {
            boolean lastTruncated = i == count - 1 && lines.size() > count;
            if (lastTruncated) {
                g.drawString(font, lines.get(i), x + 13, y + dy + i * lineStep, color, false);
                g.drawString(font, "...", Math.min(x + 13 + maxWidth - 10, x + 13 + font.width(lines.get(i))),
                        y + dy + i * lineStep, color, false);
            } else {
                g.drawString(font, lines.get(i), x + 13, y + dy + i * lineStep, color, false);
            }
        }
        if (!tooltip.isEmpty()) {
            int drawnHeight = Math.max(font.lineHeight, count * lineStep);
            tooltipZones.add(new TooltipZone(x + 11, y + dy - 1, x + 13 + maxWidth, y + dy + drawnHeight + 1, tooltip));
        }
    }

    @Nullable
    private static Component cellBreakdownLine(PrisonPageS2CPacket page) {
        List<Component> parts = new ArrayList<>();
        boolean retired = isRetiredStatus(page.status());
        if (retired && page.ready() > 0) {
            parts.add(label("breakdown.retired_ready", page.ready()));
        } else if (!retired && page.ready() > page.free()) {
            parts.add(label("breakdown.paused_ready", page.ready()));
        }
        if (page.damaged() > 0) parts.add(label("breakdown.damaged", page.damaged()));
        if (page.unloaded() > 0) parts.add(label("breakdown.unloaded", page.unloaded()));
        if (page.disabled() > 0) parts.add(label("breakdown.disabled", page.disabled()));
        if (parts.isEmpty()) return null;
        var combined = parts.get(0).copy();
        for (int i = 1; i < parts.size(); i++) {
            combined.append(" · ").append(parts.get(i));
        }
        return combined;
    }

    private static List<Component> cellBreakdownTooltip(PrisonPageS2CPacket page) {
        List<Component> tips = new ArrayList<>();
        boolean retired = isRetiredStatus(page.status());
        if (retired) {
            tips.add(label("breakdown.tip.retired", page.ready(), page.slots()).copy().withStyle(ChatFormatting.AQUA));
        } else if (page.ready() > page.free()) {
            tips.add(label("breakdown.tip.paused", page.ready()).copy().withStyle(ChatFormatting.YELLOW));
        }
        if (page.damaged() > 0) {
            tips.add(label("breakdown.tip.damaged", page.damaged()).copy().withStyle(ChatFormatting.RED));
        }
        if (page.unloaded() > 0) {
            tips.add(label("breakdown.tip.unloaded", page.unloaded()).copy().withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        if (page.disabled() > 0) {
            tips.add(label("breakdown.tip.disabled", page.disabled()).copy().withStyle(ChatFormatting.GRAY));
        }
        return tips;
    }

    private static boolean isRetiredStatus(String status) {
        for (String part : status.split(" · ")) {
            if ("RETIRED".equalsIgnoreCase(part.trim())) return true;
        }
        return false;
    }

    private static int breakdownColor(PrisonPageS2CPacket page) {
        if (page.damaged() > 0) return 0xffff984f;
        if (page.unloaded() > 0) return 0xffc4adff;
        if (isRetiredStatus(page.status()) && page.ready() > 0) return 0xff8dd4ff;
        if (page.disabled() > 0) return 0xffb8bcc4;
        return 0xfff0d9a8;
    }

    private static int cellStateColor(PrisonPageS2CPacket.Cell cell) {
        return switch (cell.health()) {
            case "unknown" -> 0xffc4adff;
            case "safe" -> switch (cell.occupancy()) {
                case "occupied" -> 0xff6eb2ff;
                case "reserved", "transfer" -> 0xffffde66;
                default -> 0xff7ce8a4;
            };
            case "invalid" -> 0xffff736b;
            default -> 0xffffa64d;
        };
    }

    private static Component availabilityLabel(String availability) {
        return switch (availability) {
            case "admitting" -> label("intake");
            case "retired" -> label("availability.retired");
            case "disabled" -> label("availability.disabled");
            case "draining" -> label("availability.draining");
            case "inactive" -> label("availability.inactive");
            case "deferred" -> label("availability.deferred");
            case "review" -> label("availability.review");
            case "building" -> label("building");
            default -> label("paused");
        };
    }

    private static int availabilityColor(String availability) {
        return switch (availability) {
            case "admitting" -> 0xff7ce8a4;
            case "retired" -> 0xff8dd4ff;
            case "disabled" -> 0xffb8bcc4;
            case "draining", "inactive", "deferred", "review" -> 0xffffd878;
            default -> 0xfff8ead2;
        };
    }

    private void renderHoverTooltip(GuiGraphics g, int mx, int my) {
        for (TooltipZone zone : tooltipZones) {
            if (!zone.contains(mx, my) || zone.lines().isEmpty()) continue;
            int wrapWidth = Math.min(220, Math.max(120, width - 24));
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            for (Component line : zone.lines()) {
                wrapped.addAll(font.split(line, wrapWidth));
            }
            if (!wrapped.isEmpty()) {
                g.renderTooltip(font, wrapped, mx, my);
            }
            return;
        }
    }

    public static Component exitReasonLabel(String code) {
        var reason = dev.otectus.mcacrime.facility.PrisonReleaseExit.Reason.fromCode(code);
        return reason == null ? Component.literal(code) : reason.shortLabel();
    }

    public PrisonPageS2CPacket.Cell overlay() {
        return page == null || age > 100 || wait != 0 || denied ? null : page.cell();
    }

    private static Component historyDetail(String action, String detail) {
        var values = detail.split(" → ", 2);
        if (values.length != 2) return Component.literal(detail);
        if (action.equals("priority") || action.equals("retired") || action.equals("restored"))
            return label(values[0].toLowerCase(Locale.ROOT)).copy().append(" → ")
                    .append(label(values[1].toLowerCase(Locale.ROOT)));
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
        if (action.equals("release_exit")) {
            Component from = values[0].equals("auto") ? label("mode_auto") : Component.literal(values[0]);
            Component to = values[1].equals("auto") ? label("mode_auto") : Component.literal(values[1]);
            return from.copy().append(" → ").append(to);
        }
        return Component.literal(detail);
    }

    private void line(GuiGraphics g, int dy, Component text) {
        coloredLine(g, dy, text, 0xfff8ead2);
    }

    private void coloredLine(GuiGraphics g, int dy, Component text, int color) {
        boolean truncated = ScreenText.drawFitted(g, font, text, x + 13, y + dy, 262, color);
        if (truncated) {
            tooltipZones.add(new TooltipZone(x + 11, y + dy - 1, x + 275, y + dy + font.lineHeight + 1, List.of(text)));
        }
    }

    private void coloredLineWithTooltip(GuiGraphics g, int dy, Component text, int color, List<Component> tooltip) {
        ScreenText.drawFitted(g, font, text, x + 13, y + dy, 262, color);
        if (!tooltip.isEmpty()) {
            tooltipZones.add(new TooltipZone(x + 11, y + dy - 1, x + 275, y + dy + font.lineHeight + 1, tooltip));
        }
    }

    @Override public void onClose() {
        if (page != null && (page.actions() & 112) != 0) send(15);
        if (minecraft != null) minecraft.setScreen(parent);
    }
    @Override public boolean isPauseScreen() { return false; }
}
