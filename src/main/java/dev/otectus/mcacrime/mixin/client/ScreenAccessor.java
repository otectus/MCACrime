package dev.otectus.mcacrime.mixin.client;

import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Exposes vanilla {@link Screen} widget lists so {@code McaInteractionScreenBridge} can re-insert the
 * Crime button after MCA rebuilds its layout in {@code setLayout}. Targets vanilla {@code Screen} only.
 */
@Mixin(Screen.class)
public interface ScreenAccessor {

    @Accessor("renderables")
    List<Renderable> mcacrime$getRenderables();

    @Accessor("children")
    List<GuiEventListener> mcacrime$getChildren();

    @Accessor("narratables")
    List<NarratableEntry> mcacrime$getNarratables();
}
