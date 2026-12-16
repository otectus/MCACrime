package dev.otectus.mcacrime;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enum settings across {@link McaCrimeConfig#COMMON_SPEC} and {@link McaCrimeConfig#CLIENT_SPEC} must
 * be held as canonical constant names in the live config data so config editors (such as Jupiter) do
 * not reject loader-inserted {@code Enum} instances or case variants.
 */
class ConfigEnumCanonicalizationTest {

    private static final String GUI_STYLE = "client.guiStyle";
    private static final String HUD_ANCHOR = "client.hudAnchor";

    @Test
    void freshCommonConfigNormalisesEveryEnumToItsConstantName() {
        CommentedConfig data = CommentedConfig.inMemory();
        McaCrimeConfig.COMMON_SPEC.correct(data);

        int rewritten = McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.COMMON_SPEC.getSpec(), data);
        assertTrue(rewritten > 0, "fresh common config has enum defaults inserted by correct()");
        assertTrue(findEnumInstances(data, "").isEmpty(),
                "no live Enum instances should remain after canonicalization");
        assertTrue(McaCrimeConfig.COMMON_SPEC.isCorrect(data));
        assertEquals(0, McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.COMMON_SPEC.getSpec(), data));
    }

    @Test
    void freshClientConfigNormalisesGuiStyleAndEveryEnumToItsConstantName() {
        CommentedConfig data = CommentedConfig.inMemory();
        McaCrimeConfig.CLIENT_SPEC.correct(data);
        assertInstanceOf(McaCrimeConfig.GuiStyle.class, data.get(GUI_STYLE));

        int rewritten = McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.CLIENT_SPEC.getSpec(), data);
        assertTrue(rewritten > 0);
        assertEquals("CINEMATIC", data.get(GUI_STYLE));
        assertEquals("BOTTOM_LEFT", data.get(HUD_ANCHOR));
        assertTrue(findEnumInstances(data, "").isEmpty());
        assertTrue(McaCrimeConfig.CLIENT_SPEC.isCorrect(data));
        assertEquals(0, McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.CLIENT_SPEC.getSpec(), data));
    }

    @Test
    void enumInstanceAndCaseVariantRewriteWhileInvalidAndOtherKeysStayUntouched() {
        CommentedConfig data = CommentedConfig.inMemory();
        McaCrimeConfig.CLIENT_SPEC.correct(data);
        McaCrimeConfig.canonicalizeEnumValues(McaCrimeConfig.CLIENT_SPEC.getSpec(), data);
        data.set(GUI_STYLE, "vanilla");
        data.set(HUD_ANCHOR, dev.otectus.mcacrime.client.hud.HudAnchor.TOP_RIGHT);
        data.set("client.hudOffsetX", 18);

        assertEquals(2, McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.CLIENT_SPEC.getSpec(), data));
        assertEquals("VANILLA", data.get(GUI_STYLE));
        assertEquals("TOP_RIGHT", data.get(HUD_ANCHOR));
        assertEquals(18, (int) data.get("client.hudOffsetX"));

        data.set(GUI_STYLE, "NOT_A_REAL_STYLE");
        assertEquals(0, McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.CLIENT_SPEC.getSpec(), data));
        assertEquals("NOT_A_REAL_STYLE", data.get(GUI_STYLE));

        McaCrimeConfig.CLIENT_SPEC.correct(data);
        assertEquals(1, McaCrimeConfig.canonicalizeEnumValues(
                McaCrimeConfig.CLIENT_SPEC.getSpec(), data));
        assertEquals("CINEMATIC", data.get(GUI_STYLE));
    }

    private static List<String> findEnumInstances(Config config, String prefix) {
        List<String> found = new ArrayList<>();
        for (Config.Entry entry : config.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Config child) {
                found.addAll(findEnumInstances(child, path));
            } else if (value instanceof Enum<?>) {
                found.add(path);
            }
        }
        return found;
    }
}
