package dev.otectus.mcacrime;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import dev.otectus.mcacrime.dialogue.DialogueLineFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraftforge.common.ForgeConfigSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The spoken-line template matches MCA's native style ({@code %1$s: %2$s}, plain white name) and never loses the name or the line. */
class DialogueLineFormatTest {

    private static final Component NAME = Component.literal("Idajete");
    private static final Component LINE = Component.literal("I would rather not speak to you.");

    @Test
    void defaultMcaTemplateUsesColonWithoutBrackets() {
        assertEquals("Idajete: I would rather not speak to you.",
                DialogueLineFormat.render("%1$s: %2$s", NAME, LINE).getString());
        UnmodifiableConfig spec = McaCrimeConfig.COMMON_SPEC.getSpec();
        ForgeConfigSpec.ValueSpec formatSpec = assertInstanceOf(
                ForgeConfigSpec.ValueSpec.class, spec.get("dialogue.dialogueMessageFormat"));
        ForgeConfigSpec.ValueSpec colorSpec = assertInstanceOf(
                ForgeConfigSpec.ValueSpec.class, spec.get("dialogue.dialogueNameColor"));
        ForgeConfigSpec.ValueSpec boldSpec = assertInstanceOf(
                ForgeConfigSpec.ValueSpec.class, spec.get("dialogue.dialogueNameBold"));
        assertEquals("%1$s: %2$s", formatSpec.getDefault());
        assertEquals("", colorSpec.getDefault());
        assertEquals(Boolean.FALSE, boldSpec.getDefault());
    }

    @Test
    void bracketTemplateIsSupported() {
        assertEquals("<Idajete> I would rather not speak to you.",
                DialogueLineFormat.render("<%1$s> %2$s", NAME, LINE).getString());
    }

    @Test
    void placeholdersMayAppearInAnyOrderWithSurroundingText() {
        assertEquals("[I would rather not speak to you.] -- Idajete",
                DialogueLineFormat.render("[%2$s] -- %1$s", NAME, LINE).getString());
    }

    @Test
    void templateMissingAPlaceholderFallsBackToColonForm() {
        String expected = "Idajete: I would rather not speak to you.";
        assertEquals(expected, DialogueLineFormat.render("%1$s only", NAME, LINE).getString());
        assertEquals(expected, DialogueLineFormat.render("", NAME, LINE).getString());
        assertEquals(expected, DialogueLineFormat.render(null, NAME, LINE).getString());
    }

    @Test
    void nameKeepsItsOwnComponentRatherThanBeingFlattened() {
        MutableComponent out = DialogueLineFormat.render("<%1$s> %2$s", NAME, LINE);
        // literal "<", name, literal "> ", line
        assertEquals(4, out.getSiblings().size());
        assertSame(NAME, out.getSiblings().get(1));
        assertSame(LINE, out.getSiblings().get(3));
    }

    @Test
    void nameStyleFollowsConfig() {
        Component styled = DialogueLineFormat.styleName(NAME, "#FFC34D", true);
        assertTrue(styled.getStyle().isBold());
        assertNotNull(styled.getStyle().getColor());
        assertEquals(0xFFC34D, styled.getStyle().getColor().getValue());

        Component plain = DialogueLineFormat.styleName(NAME, "", false);
        assertFalse(plain.getStyle().isBold());
        assertNull(plain.getStyle().getColor());

        Component bad = DialogueLineFormat.styleName(NAME, "gold", true);
        assertNull(bad.getStyle().getColor(), "an unparseable colour leaves the name uncoloured");
        assertTrue(bad.getStyle().isBold());
    }

    @Test
    void colourParsingAcceptsWithAndWithoutHash() {
        assertEquals(0xFFC34D, DialogueLineFormat.parseRgb("#FFC34D"));
        assertEquals(0xFFC34D, DialogueLineFormat.parseRgb("ffc34d"));
        assertNull(DialogueLineFormat.parseRgb("#FFF"));
        assertNull(DialogueLineFormat.parseRgb("#GGGGGG"));
        assertNull(DialogueLineFormat.parseRgb(null));
    }

    @Test
    void spokenLineStyleUsesGrayAndPreservesExplicitColor() {
        Component styledLine = DialogueLineFormat.styleLine(LINE);
        assertEquals(LINE.getString(), styledLine.getString());
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), styledLine.getStyle().getColor());

        Component translatable = DialogueLineFormat.styleLine(Component.translatable("mcacrime.test.line"));
        assertInstanceOf(TranslatableContents.class, translatable.getContents());
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), translatable.getStyle().getColor());

        Component colored = DialogueLineFormat.styleLine(Component.literal("Alert").withStyle(ChatFormatting.RED));
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.RED), colored.getStyle().getColor());

        MutableComponent rendered = DialogueLineFormat.render("%1$s: %2$s",
                DialogueLineFormat.styleName(NAME, "", false),
                DialogueLineFormat.styleLine(LINE));
        assertEquals("Idajete: I would rather not speak to you.", rendered.getString());
        assertEquals(3, rendered.getSiblings().size());
        Component nameSibling = rendered.getSiblings().get(0);
        assertNull(nameSibling.getStyle().getColor());
        assertFalse(nameSibling.getStyle().isBold());
        assertNull(rendered.getSiblings().get(1).getStyle().getColor());
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY),
                rendered.getSiblings().get(2).getStyle().getColor());
    }
}
