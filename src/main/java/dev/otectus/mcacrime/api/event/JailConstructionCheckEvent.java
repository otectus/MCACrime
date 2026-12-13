package dev.otectus.mcacrime.api.event;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.Cancelable;

/** Server-side protection hook for every position an automatic jail plans to modify. */
@Cancelable
public final class JailConstructionCheckEvent extends Event {
    private final ServerLevel level;
    private final List<BlockPos> footprint;

    public JailConstructionCheckEvent(ServerLevel level, List<BlockPos> footprint) {
        this.level = level;
        this.footprint = List.copyOf(footprint);
    }

    public ServerLevel level() { return level; }

    public List<BlockPos> footprint() { return footprint; }
}
