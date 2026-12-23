package dev.otectus.mcacrime.help;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The field guide's chapters (0.8.0 review B): one content registry for the guide screen, {@code /crime guide},
 * {@code /crime help}, tooltip hints and contextual help buttons.
 *
 * <p>Each chapter is a list of {@link GuideBlock}s whose words are translation keys under
 * {@code mcacrime.guide.<id>.}. The seven older {@code /crime help} topics are folded in rather than kept as a
 * second manual: each maps to the chapter that now explains it ({@link CrimeHelpTopic#chapter()}), and its
 * live, server-resolved lines appear in that chapter's live block. Common code: nothing here names a client
 * class, so the server can render a chapter to chat with exactly the same structure the screen draws.
 */
public enum GuideChapter {

    FIRST_STEPS("first_steps", "mcacrime:field_guide", "start", "first", "basics"),
    LAW("law", "minecraft:writable_book", "karma", "heat", "identity"),
    CRIME("crime", "minecraft:iron_sword", "defense", "defence", "combat", "mugging"),
    RESTRAINTS("restraints", "mcacrime:restraint_locked_cuffs", "restraint", "cuffs", "handcuffs"),
    TRANSPORT("transport", "minecraft:chain", "chain", "lead", "moving", "escort"),
    PILLORY("pillory", "mcacrime:pillory", "boards"),
    JAIL("jail", "mcacrime:cell_door", "surrender", "prison", "cells"),
    DEVICES("devices", "mcacrime:guillotine", "device", "guillotine", "gallows", "snare", "execution"),
    LOCKS("locks", "mcacrime:padlock", "lock", "keys", "lockpicking", "lockpick"),
    MASKS("masks", "mcacrime:clay_mask", "mask", "dye"),
    PROPERTY("property", "minecraft:chest", "report", "reporting", "reports", "escrow"),
    KIDNAPPING("kidnapping", "minecraft:lead", "kidnap", "ransom", "rescue"),
    GUARD("guard", "mcacrime:guard_badge", "guards", "officer", "duty"),
    INTEGRATIONS("integrations", "minecraft:comparator", "compat", "mods", "evidence", "exposure"),
    ADMIN("admin", "minecraft:command_block", "operator", "server", "administration");

    /** Translation key prefix of every chapter string. */
    public static final String PREFIX = "mcacrime.guide.";

    private final String id;
    private final String icon;
    private final List<String> aliases;

    GuideChapter(String id, String icon, String... aliases) {
        this.id = id;
        this.icon = icon;
        this.aliases = List.of(aliases);
    }

    public String id() {
        return id;
    }

    /** The item drawn beside the chapter's name. */
    public String icon() {
        return icon;
    }

    public List<String> aliases() {
        return aliases;
    }

    public String titleKey() {
        return PREFIX + id + ".title";
    }

    public String summaryKey() {
        return PREFIX + id + ".summary";
    }

    /** {@code mcacrime.guide.<id>.<name>}. */
    public String key(String name) {
        return PREFIX + id + "." + name;
    }

    public String command() {
        return "/crime guide " + id;
    }

    /** The chapter to read next: the guide is a sequence as well as a reference. */
    public GuideChapter next() {
        GuideChapter[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    /** Chapters a reader of this one most often wants next. */
    public List<GuideChapter> related() {
        return switch (this) {
            case FIRST_STEPS -> List.of(LAW, CRIME, RESTRAINTS);
            case LAW -> List.of(CRIME, PROPERTY, MASKS);
            case CRIME -> List.of(LAW, KIDNAPPING, GUARD);
            case RESTRAINTS -> List.of(TRANSPORT, LOCKS, KIDNAPPING);
            case TRANSPORT -> List.of(RESTRAINTS, PILLORY, JAIL);
            case PILLORY -> List.of(TRANSPORT, DEVICES, JAIL);
            case JAIL -> List.of(LAW, PILLORY, GUARD);
            case DEVICES -> List.of(PILLORY, JAIL, ADMIN);
            case LOCKS -> List.of(RESTRAINTS, PROPERTY, INTEGRATIONS);
            case MASKS -> List.of(LAW, CRIME);
            case PROPERTY -> List.of(LAW, LOCKS, GUARD);
            case KIDNAPPING -> List.of(RESTRAINTS, TRANSPORT, GUARD);
            case GUARD -> List.of(JAIL, PROPERTY, TRANSPORT);
            case INTEGRATIONS -> List.of(LOCKS, ADMIN);
            case ADMIN -> List.of(JAIL, INTEGRATIONS, DEVICES);
        };
    }

    /** The older {@code /crime help} topics this chapter now carries. */
    public List<CrimeHelpTopic> helpTopics() {
        List<CrimeHelpTopic> out = new ArrayList<>();
        for (CrimeHelpTopic topic : CrimeHelpTopic.values()) {
            if (topic.chapter() == this) {
                out.add(topic);
            }
        }
        return out;
    }

    // --- content ------------------------------------------------------------------------------------------

    private static final String USE = "key.use";
    private static final String ATTACK = "key.attack";
    private static final String SNEAK = "key.sneak";
    private static final String MENU = "key.mcacrime.crime_menu";
    private static final String SELF = "key.mcacrime.self_panel";
    private static final String RECORD = "key.mcacrime.dossier";
    private static final String INVENTORY = "key.inventory";

    /** The chapter's content, in reading order. */
    public List<GuideBlock> blocks() {
        String c = id;
        return switch (this) {
            case FIRST_STEPS -> List.of(
                    t(c, "intro"),
                    h(c, "villagers"), t(c, "villagers.text"),
                    h(c, "menu"),
                    step(c, 1, MENU, USE, SNEAK),
                    t(c, "menu.routes", MENU, SNEAK, USE),
                    h(c, "disabled"), t(c, "disabled.text"),
                    h(c, "where"), t(c, "where.text", RECORD, SELF, INVENTORY),
                    h(c, "help"), t(c, "help.text"),
                    recipe("mcacrime:field_guide"),
                    live());
            case LAW -> List.of(
                    t(c, "intro"),
                    h(c, "karma"), t(c, "karma.text"),
                    h(c, "heat"), t(c, "heat.text"),
                    h(c, "witnesses"), t(c, "witnesses.text"),
                    h(c, "reports"), t(c, "reports.text"),
                    h(c, "private"), t(c, "private.text"),
                    h(c, "masks"), t(c, "masks.text"),
                    live());
            case CRIME -> List.of(
                    t(c, "intro"),
                    h(c, "mugging"), step(c, 1, MENU, USE), t(c, "mugging.text"),
                    h(c, "theft"), t(c, "theft.text"),
                    h(c, "aggression"), t(c, "aggression.text"),
                    h(c, "defense"), t(c, "defense.text"),
                    h(c, "npc"), t(c, "npc.text"),
                    live());
            case RESTRAINTS -> List.of(
                    t(c, "intro"),
                    items("mcacrime:restraint_locked_cuffs", "mcacrime:restraint_cuffs",
                            "mcacrime:duck_tape", "minecraft:bundle"),
                    h(c, "apply"), step(c, 1, USE, SELF),
                    h(c, "slots"), t(c, "slots.text", SELF),
                    h(c, "remove"), step(c, 2, USE),
                    items("mcacrime:handcuffs_key", "mcacrime:shackles_key", "mcacrime:lockpick"),
                    h(c, "struggle"), step(c, 3, SELF),
                    recipe("mcacrime:restraint_locked_cuffs"), recipe("mcacrime:restraint_cuffs"),
                    recipe("mcacrime:handcuffs_key"),
                    live());
            case TRANSPORT -> List.of(
                    t(c, "intro"),
                    diagram(cell("mcacrime:restraint_locked_cuffs", c, "diagram.restrain"),
                            cell("minecraft:chain", c, "diagram.chain"),
                            cell("minecraft:oak_fence", c, "diagram.anchor"),
                            cell("mcacrime:pillory", c, "diagram.device")),
                    h(c, "attach"), step(c, 1, USE),
                    h(c, "walk"), step(c, 2),
                    h(c, "anchor"), step(c, 3, USE),
                    h(c, "seat"), step(c, 4, USE),
                    h(c, "release"), step(c, 5, SNEAK, USE),
                    h(c, "broken"), t(c, "broken.text"),
                    live());
            case PILLORY -> List.of(
                    t(c, "intro"),
                    diagram(cell("mcacrime:restraint_locked_cuffs", c, "diagram.restrain"),
                            cell("minecraft:chain", c, "diagram.lead"),
                            cell("mcacrime:pillory", c, "diagram.boards")),
                    h(c, "place"), step(c, 1, USE, SNEAK),
                    h(c, "load"), step(c, 2, USE),
                    h(c, "several"), t(c, "several.text"),
                    h(c, "release"), step(c, 3, USE),
                    h(c, "law"), t(c, "law.text"),
                    recipe("mcacrime:pillory"),
                    live());
            case JAIL -> List.of(
                    t(c, "intro"),
                    h(c, "surrender"), step(c, 1),
                    h(c, "serving"), t(c, "serving.text"),
                    h(c, "bounty_escort"), t(c, "bounty_escort.text", ATTACK, USE, SNEAK),
                    h(c, "facilities"), t(c, "facilities.text"),
                    h(c, "release_exit"), t(c, "release_exit.text"),
                    h(c, "escape"), t(c, "escape.text"),
                    h(c, "recovery"), t(c, "recovery.text"),
                    items("mcacrime:cell_door", "mcacrime:reinforced_bars", "mcacrime:bunk",
                            "mcacrime:reinforced_lamp", "mcacrime:wardens_desk"),
                    live());
            case DEVICES -> List.of(
                    t(c, "intro"),
                    h(c, "guillotine"), step(c, 1, USE, SNEAK),
                    h(c, "gallows"), step(c, 2, USE),
                    h(c, "lawful"), t(c, "lawful.text"),
                    h(c, "cancel"), t(c, "cancel.text"),
                    h(c, "unlawful"), t(c, "unlawful.text"),
                    h(c, "snare"), step(c, 3, USE, SNEAK),
                    recipe("mcacrime:guillotine"), recipe("mcacrime:gallows"), recipe("mcacrime:cord_snare"),
                    live());
            case LOCKS -> List.of(
                    t(c, "intro"),
                    items("mcacrime:padlock", "mcacrime:key", "mcacrime:key_ring", "mcacrime:key_mold",
                            "mcacrime:lockpick", "mcacrime:safe", "mcacrime:cell_door"),
                    h(c, "place"), step(c, 1, USE),
                    h(c, "bind"), step(c, 2, USE),
                    h(c, "copies"), t(c, "copies.text"),
                    h(c, "pick"), step(c, 3, USE),
                    h(c, "law"), t(c, "law.text"),
                    recipe("mcacrime:padlock"), recipe("mcacrime:key"), recipe("mcacrime:lockpick"),
                    live());
            case MASKS -> List.of(
                    t(c, "intro"),
                    h(c, "make"), step(c, 1, USE),
                    h(c, "colour"), t(c, "colour.text"),
                    h(c, "heat"), t(c, "heat.text"),
                    h(c, "exposure"), t(c, "exposure.text"),
                    recipe("mcacrime:mask_station"),
                    live());
            case PROPERTY -> List.of(
                    t(c, "intro"),
                    h(c, "report"), step(c, 1, MENU, USE),
                    h(c, "unknown"), t(c, "unknown.text"),
                    h(c, "cases"), t(c, "cases.text"),
                    cmd("/crime evidence cases", c, "cmd.evidence_cases", 0),
                    cmd("/crime evidence view", c, "cmd.evidence_view", 0),
                    cmd("/crime evidence note", c, "cmd.evidence_note", 0),
                    cmd("/crime evidence attach", c, "cmd.evidence_attach", 0),
                    h(c, "goods"), t(c, "goods.text"),
                    h(c, "rewards"), t(c, "rewards.text"),
                    live());
            case KIDNAPPING -> List.of(
                    t(c, "intro"),
                    h(c, "lawful"), t(c, "lawful.text"),
                    h(c, "ransom"), t(c, "ransom.text"),
                    cmd("/crime payransom", c, "cmd.payransom", 0),
                    cmd("/crime declineransom", c, "cmd.declineransom", 0),
                    h(c, "escape"), step(c, 1, SELF),
                    cmd("/crime escape", c, "cmd.escape", 0),
                    cmd("/crime callhelp", c, "cmd.callhelp", 0),
                    h(c, "rescue"), step(c, 2, USE),
                    h(c, "restitution"), t(c, "restitution.text"),
                    live());
            case GUARD -> List.of(
                    t(c, "intro"),
                    h(c, "join"), step(c, 1),
                    h(c, "duty"), step(c, 2),
                    h(c, "tasks"), step(c, 3),
                    h(c, "force"), t(c, "force.text"),
                    h(c, "handover"), step(c, 4, USE),
                    h(c, "reward"), step(c, 5),
                    h(c, "leave"), t(c, "leave.text"),
                    h(c, "evidence"), t(c, "evidence.text"),
                    live());
            case INTEGRATIONS -> List.of(
                    t(c, "intro"),
                    h(c, "locks"), t(c, "locks.text"),
                    h(c, "townstead"), t(c, "townstead.text"),
                    h(c, "reputation"), t(c, "reputation.text"),
                    h(c, "quests"), t(c, "quests.text"),
                    h(c, "capitals"), t(c, "capitals.text"),
                    h(c, "evidence"), t(c, "evidence.text"),
                    live());
            case ADMIN -> List.of(
                    t(c, "intro"),
                    h(c, "rules"), t(c, "rules.text"),
                    cmd("/crime rules status", c, "cmd.rules", 0),
                    cmd("/crime validate", c, "cmd.validate", 3),
                    h(c, "facilities"), t(c, "facilities.text"),
                    cmd("/crime facility policy", c, "cmd.policy", 3),
                    cmd("/crime facility autocommission off", c, "cmd.autocommission", 3),
                    cmd("/crime facility settlements", c, "cmd.settlements", 2),
                    cmd("/crime facility inspect", c, "cmd.inspect", 2),
                    cmd("/crime facility retry", c, "cmd.retry", 3),
                    cmd("/crime facility backfill preview", c, "cmd.backfill", 2),
                    cmd("/crime facility commission", c, "cmd.commission", 3),
                    cmd("/crime facility register", c, "cmd.register", 3),
                    cmd("/crime facility exit", c, "cmd.exit", 2),
                    cmd("/crime assignjail", c, "cmd.assignjail", 3),
                    h(c, "diagnostics"),
                    cmd("/crime debug integrations", c, "cmd.integrations", 2),
                    cmd("/crime debug villager", c, "cmd.villager", 2),
                    cmd("/crime repair", c, "cmd.repair", 3),
                    cmd("/crime recovery", c, "cmd.recovery", 3),
                    cmd("/crime guard appoint", c, "cmd.appoint", 3),
                    h(c, "migration"), t(c, "migration.text"),
                    live());
        };
    }

    // --- builders ------------------------------------------------------------------------------------------

    private static GuideBlock h(String chapter, String name) {
        return new GuideBlock.Heading(PREFIX + chapter + "." + name);
    }

    private static GuideBlock t(String chapter, String name, String... keybinds) {
        return new GuideBlock.Text(PREFIX + chapter + "." + name, List.of(keybinds));
    }

    private static GuideBlock step(String chapter, int number, String... keybinds) {
        return new GuideBlock.Step(number, PREFIX + chapter + ".step" + number, List.of(keybinds));
    }

    private static GuideBlock items(String... ids) {
        return new GuideBlock.Items(List.of(ids));
    }

    private static GuideBlock recipe(String id) {
        return new GuideBlock.Recipe(id);
    }

    private static GuideBlock.Diagram.Cell cell(String item, String chapter, String caption) {
        return new GuideBlock.Diagram.Cell(item, PREFIX + chapter + "." + caption);
    }

    private static GuideBlock diagram(GuideBlock.Diagram.Cell... cells) {
        return new GuideBlock.Diagram(List.of(cells));
    }

    private static GuideBlock live() {
        return new GuideBlock.Live();
    }

    private static GuideBlock cmd(String command, String chapter, String name, int permission) {
        return new GuideBlock.Command(command, PREFIX + chapter + "." + name, permission);
    }

    // --- links ------------------------------------------------------------------------------------------------

    /** A clickable "/crime guide <id>" that opens this chapter. Read-only, so the click runs it. */
    public MutableComponent link() {
        return Component.translatable(titleKey()).withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command()))));
    }

    /** The tooltip line an item uses to point here: "Field guide: Locks (/crime guide locks)". */
    public MutableComponent tooltipHint() {
        return Component.translatable("mcacrime.guide.tooltip_hint", Component.translatable(titleKey()), command())
                .withStyle(ChatFormatting.DARK_GRAY);
    }

    /** The chapter with this id or alias, ignoring case. */
    public static Optional<GuideChapter> byName(@Nullable String name) {
        if (name == null) {
            return Optional.empty();
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        for (GuideChapter chapter : values()) {
            if (chapter.id.equals(wanted) || chapter.aliases.contains(wanted)) {
                return Optional.of(chapter);
            }
        }
        return Optional.empty();
    }

    /** Every id and alias, for command suggestions. */
    public static List<String> allNames() {
        List<String> names = new ArrayList<>();
        for (GuideChapter chapter : values()) {
            names.add(chapter.id);
            names.addAll(chapter.aliases);
        }
        return names;
    }

    /** Every translation key this chapter's static content uses, for the coverage test. */
    public List<String> contentKeys() {
        List<String> keys = new ArrayList<>(List.of(titleKey(), summaryKey()));
        for (GuideBlock block : blocks()) {
            if (block instanceof GuideBlock.Heading heading) {
                keys.add(heading.key());
            } else if (block instanceof GuideBlock.Text text) {
                keys.add(text.key());
            } else if (block instanceof GuideBlock.Step step) {
                GuideBlock.Step.PARTS.forEach(part -> keys.add(step.key() + "." + part));
            } else if (block instanceof GuideBlock.Diagram diagram) {
                diagram.cells().forEach(cell -> keys.add(cell.captionKey()));
            } else if (block instanceof GuideBlock.Command command) {
                keys.add(command.key());
            }
        }
        return keys;
    }
}
