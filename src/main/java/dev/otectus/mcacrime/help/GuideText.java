package dev.otectus.mcacrime.help;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntPredicate;

/**
 * The field guide as lines of text (0.8.0 review B1): the same chapter structure the screen draws, for chat,
 * the console and narration. Common code; the caller supplies how a rule value and a recipe are read, so the
 * server reads its own live values and the client reads what the server sent.
 */
public final class GuideText {

    /** Lines per chat page. */
    public static final int PAGE_LINES = 12;

    /** The rule ids a chapter's live block quotes, in display order. */
    public static List<String> rules(GuideChapter chapter) {
        return switch (chapter) {
            case FIRST_STEPS -> List.of("crime.detection", "crime.reports", "npc.thieves", "npc.serious", "guard.enabled");
            case LAW -> List.of("crime.detection", "crime.observations", "crime.witness_for_heat", "mask.enabled",
                    "mask.defers_heat");
            case CRIME -> List.of("crime.pvp", "combat.thief_policy", "combat.outlaw_legal", "npc.mugging", "npc.serious",
                    "npc.theft", "npc.violence", "npc.lethal", "npc.kidnapping", "npc.kidnap_players");
            case RESTRAINTS -> List.of("restraints.self_application", "restraints.channel_ticks",
                    "restraints.vulnerability_gates");
            case TRANSPORT -> List.of("transport.chain_length", "transport.break_length", "transport.fence_anchors",
                    "transport.hook_anchors", "detention.load_radius");
            case PILLORY -> List.of("detention.load_radius", "detention.breakout");
            case JAIL -> List.of("jail.provisioning", "jail.build_cells");
            case DEVICES -> List.of("detention.capital", "capital.heat", "capital.threshold", "capital.mode", "capital.basis", "detention.guillotine", "detention.gallows", "detention.snare",
                    "detention.unlawful_use");
            case LOCKS -> List.of("locks.ring_capacity", "locks.foreign_policy", "locks.tampering_law",
                    "lockpicking.enabled", "lockpicking.destructive");
            case MASKS -> List.of("mask.enabled", "mask.defers_heat");
            case PROPERTY -> List.of("crime.reports", "evidence.enabled");
            case KIDNAPPING -> List.of("npc.kidnapping", "npc.kidnap_players", "restraints.vulnerability_gates");
            case GUARD -> List.of("guard.enabled", "guard.standing");
            case INTEGRATIONS -> List.of("compat.locks_reforged", "compat.townstead", "compat.reputation",
                    "compat.quests", "compat.capitals", "compat.evidence", "compat.exposure");
            case ADMIN -> List.of("jail.provisioning", "jail.build_cells", "npc.serious", "detention.unlawful_use");
        };
    }

    /** The translation key of one rule's label: {@code mcacrime.guide.rule.<id>}. */
    public static String ruleKey(String rule) {
        return GuideChapter.PREFIX + "rule." + rule.replace('.', '_');
    }

    /** A rule value as words: on/off for booleans, the value itself otherwise. */
    public static Component ruleValue(@Nullable String value) {
        if (value == null) {
            return Component.translatable("mcacrime.guide.rules.unavailable").withStyle(ChatFormatting.DARK_GRAY);
        }
        if ("true".equals(value)) {
            return Component.translatable("mcacrime.help.state.on").withStyle(ChatFormatting.GREEN);
        }
        if ("false".equals(value)) {
            return Component.translatable("mcacrime.help.state.off").withStyle(ChatFormatting.RED);
        }
        return Component.literal(value).withStyle(ChatFormatting.WHITE);
    }

    /**
     * Every line of a chapter.
     *
     * @param rules      reads one rule value, or null when unavailable; null itself means no rules at all
     * @param permission whether the reader holds a permission level (commands above it are hidden)
     * @param recipe     describes a recipe id as text, or null when it is not loaded
     * @param live       extra live lines (the older help topic's server-resolved lines), may be empty
     */
    public static List<Component> lines(GuideChapter chapter, @Nullable Function<String, String> rules,
                                        IntPredicate permission, Function<String, Component> recipe,
                                        List<Component> live) {
        List<Component> out = new ArrayList<>();
        for (GuideBlock block : chapter.blocks()) {
            if (block instanceof GuideBlock.Heading heading) {
                out.add(Component.translatable(heading.key()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            } else if (block instanceof GuideBlock.Text text) {
                out.add(Component.translatable(text.key(), keybinds(text.keybinds())).withStyle(ChatFormatting.GRAY));
            } else if (block instanceof GuideBlock.Step step) {
                out.addAll(step(step));
            } else if (block instanceof GuideBlock.Items items) {
                out.add(items(items.itemIds()));
            } else if (block instanceof GuideBlock.Recipe r) {
                out.add(Component.translatable("mcacrime.guide.recipe", recipe.apply(r.recipeId()))
                        .withStyle(ChatFormatting.DARK_AQUA));
            } else if (block instanceof GuideBlock.Diagram diagram) {
                out.add(diagram(diagram));
            } else if (block instanceof GuideBlock.Command command) {
                if (command.permission() <= 0 || permission.test(command.permission())) {
                    out.add(CrimeHelpTopic.suggest(command.command()).copy().append(Component.literal(" "))
                            .append(Component.translatable(command.key()).withStyle(ChatFormatting.GRAY)));
                }
            } else if (block instanceof GuideBlock.Live) {
                out.add(Component.translatable("mcacrime.guide.rules.header").withStyle(ChatFormatting.YELLOW));
                if (rules == null) {
                    out.add(Component.translatable("mcacrime.guide.rules.unavailable").withStyle(ChatFormatting.DARK_GRAY));
                } else {
                    for (String rule : rules(chapter)) {
                        out.add(Component.literal(" ").append(Component.translatable(ruleKey(rule),
                                ruleValue(rules.apply(rule))).withStyle(ChatFormatting.GRAY)));
                    }
                }
                out.addAll(live);
            }
        }
        MutableComponent related = Component.translatable("mcacrime.guide.related").withStyle(ChatFormatting.DARK_GRAY);
        for (GuideChapter other : chapter.related()) {
            related.append(Component.literal(" ")).append(other.link());
        }
        related.append(Component.literal("  ")).append(Component.translatable("mcacrime.guide.next",
                chapter.next().link()).withStyle(ChatFormatting.DARK_GRAY));
        out.add(related);
        return out;
    }

    /** One step as its five labelled parts. */
    public static List<Component> step(GuideBlock.Step step) {
        List<Component> out = new ArrayList<>();
        Object[] keys = keybinds(step.keybinds());
        out.add(Component.translatable("mcacrime.guide.step", step.number(),
                Component.translatable(step.key() + ".do", keys)).withStyle(ChatFormatting.WHITE));
        for (String part : GuideBlock.Step.PARTS.subList(1, GuideBlock.Step.PARTS.size())) {
            out.add(Component.literal("   ").append(Component.translatable("mcacrime.guide.part." + part,
                    Component.translatable(step.key() + "." + part, keys)).withStyle(ChatFormatting.GRAY)));
        }
        return out;
    }

    /** Key-mapping names as live key components, substituted into a translation in order. */
    public static Object[] keybinds(List<String> names) {
        Object[] out = new Object[names.size()];
        for (int i = 0; i < names.size(); i++) {
            out[i] = Component.keybind(names.get(i)).withStyle(ChatFormatting.AQUA);
        }
        return out;
    }

    private static Component items(List<String> ids) {
        MutableComponent line = Component.translatable("mcacrime.guide.items").withStyle(ChatFormatting.DARK_AQUA);
        boolean first = true;
        for (String id : ids) {
            ItemStack stack = stack(id);
            if (stack.isEmpty()) {
                continue;
            }
            line.append(Component.literal(first ? " " : ", ")).append(stack.getHoverName().copy()
                    .withStyle(ChatFormatting.WHITE));
            first = false;
        }
        return line;
    }

    private static Component diagram(GuideBlock.Diagram diagram) {
        MutableComponent line = Component.empty();
        for (int i = 0; i < diagram.cells().size(); i++) {
            if (i > 0) {
                line.append(Component.literal(" → ").withStyle(ChatFormatting.DARK_GRAY));
            }
            line.append(Component.translatable(diagram.cells().get(i).captionKey()).withStyle(ChatFormatting.WHITE));
        }
        return line;
    }

    /** An item by registry id, or empty when nothing is registered under it. */
    public static ItemStack stack(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        Item item = key == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.get(key);
        return item == null || item == net.minecraft.world.item.Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    /** One page of {@code lines}, with a header; {@code page} is 1-based and clamped. */
    public static List<Component> page(GuideChapter chapter, List<Component> lines, int page) {
        int pages = Math.max(1, (lines.size() + PAGE_LINES - 1) / PAGE_LINES);
        int shown = Math.min(Math.max(1, page), pages);
        List<Component> out = new ArrayList<>();
        out.add(Component.translatable("mcacrime.guide.chat_header", Component.translatable(chapter.titleKey()),
                shown, pages).withStyle(ChatFormatting.GOLD));
        int from = (shown - 1) * PAGE_LINES;
        out.addAll(lines.subList(from, Math.min(lines.size(), from + PAGE_LINES)));
        if (shown < pages) {
            String next = chapter.command() + " chat " + (shown + 1);
            out.add(Component.translatable("mcacrime.help.next").withStyle(net.minecraft.network.chat.Style.EMPTY
                    .withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                            net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, next))));
        }
        return out;
    }

    /** The contents: every chapter with its summary. */
    public static List<Component> contents() {
        List<Component> out = new ArrayList<>();
        out.add(Component.translatable("mcacrime.guide.contents").withStyle(ChatFormatting.GOLD));
        for (GuideChapter chapter : GuideChapter.values()) {
            out.add(chapter.link().append(Component.literal(" ").withStyle(ChatFormatting.RESET))
                    .append(Component.translatable(chapter.summaryKey()).withStyle(ChatFormatting.GRAY)));
        }
        return out;
    }

    /** A rule map's lookup, for callers holding a map. */
    public static Function<String, String> from(@Nullable Map<String, String> rules) {
        return rules == null ? null : rules::get;
    }

    private GuideText() {
    }
}
