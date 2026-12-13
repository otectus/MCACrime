package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.client.screen.ScreenText;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure layout and bytecode regression tests for {@link ScreenText} and screen text-fitting contracts. */
class ScreenTextLayoutTest {

    private static final String SCREENS = "dev/otectus/mcacrime/client/screen/";
    private static final String GUI_GRAPHICS = "net/minecraft/client/gui/GuiGraphics";

    @Test
    void maxLinesThatFitHandlesInvalidAndBoundaryHeights() {
        assertEquals(0, ScreenText.maxLinesThatFit(0, 9, 11));
        assertEquals(0, ScreenText.maxLinesThatFit(-10, 9, 11));
        assertEquals(0, ScreenText.maxLinesThatFit(8, 9, 11));
        assertEquals(0, ScreenText.maxLinesThatFit(20, 0, 11));
        assertEquals(0, ScreenText.maxLinesThatFit(20, 9, 0));

        assertEquals(1, ScreenText.maxLinesThatFit(9, 9, 11));
        assertEquals(1, ScreenText.maxLinesThatFit(19, 9, 11));
        assertEquals(2, ScreenText.maxLinesThatFit(20, 9, 11));
        assertEquals(3, ScreenText.maxLinesThatFit(31, 9, 11));
    }

    @Test
    void wrappedBlockHeightHandlesZeroSingleAndMultiLine() {
        assertEquals(0, ScreenText.wrappedBlockHeight(0, 9, 11));
        assertEquals(0, ScreenText.wrappedBlockHeight(-1, 9, 11));
        assertEquals(0, ScreenText.wrappedBlockHeight(2, 0, 11));
        assertEquals(9, ScreenText.wrappedBlockHeight(1, 9, 11));
        assertEquals(20, ScreenText.wrappedBlockHeight(2, 9, 11));
        assertEquals(31, ScreenText.wrappedBlockHeight(3, 9, 11));
    }

    @Test
    void centeredBlockTopCentersWithinBoundsAndCapsOverflow() {
        // Area 28..158 (height 130): 1 line of height 9 -> 28 + (130 - 9) / 2 = 88
        assertEquals(88, ScreenText.centeredBlockTop(28, 130, 1, 9, 11));
        // 3 lines (height 31): 28 + (130 - 31) / 2 = 77
        assertEquals(77, ScreenText.centeredBlockTop(28, 130, 3, 9, 11));
        // More lines than fit in height 25 (max 2 lines -> height 20): 10 + (25 - 20) / 2 = 12
        assertEquals(12, ScreenText.centeredBlockTop(10, 25, 10, 9, 11));
        // Area exactly one line tall caps 2 lines to 1 and stays at areaTop
        assertEquals(10, ScreenText.centeredBlockTop(10, 9, 2, 9, 11));
        // Area shorter than one line fits 0 lines (textH = 0), centering at midpoint
        assertEquals(13, ScreenText.centeredBlockTop(10, 6, 2, 9, 11));
    }

    @Test
    void noScreenUsesUnboundedDrawCenteredString() throws IOException {
        Path directory = Path.of(System.getProperty("mcacrime.projectRoot", "."),
                "build/classes/java/main", SCREENS);
        assertTrue(Files.isDirectory(directory), "Compiled screens must exist before this test runs");

        List<String> offenders = new ArrayList<>();
        try (var files = Files.list(directory)) {
            List<Path> screens = files.filter(p -> {
                String name = p.getFileName().toString();
                return name.endsWith("Screen.class") || (name.contains("Screen$") && name.endsWith(".class"));
            }).toList();
            assertTrue(screens.size() >= 10, "Expected compiled screen classes to check, found " + screens.size());

            for (Path file : screens) {
                new ClassReader(Files.readAllBytes(file)).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                     String signature, String[] exceptions) {
                        return new MethodVisitor(Opcodes.ASM9) {
                            @Override
                            public void visitMethodInsn(int opcode, String owner, String target,
                                                        String desc, boolean isInterface) {
                                if (GUI_GRAPHICS.equals(owner) && "drawCenteredString".equals(target)) {
                                    offenders.add(file.getFileName() + "#" + name);
                                }
                            }
                        };
                    }
                }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        }
        assertTrue(offenders.isEmpty(),
                "Screens must use ScreenText.drawFittedCentered/drawWrappedCentered instead of "
                        + "unbounded GuiGraphics#drawCenteredString: " + offenders);
    }
}
