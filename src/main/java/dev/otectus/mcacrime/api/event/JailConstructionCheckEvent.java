package dev.otectus.mcacrime.api.event;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/** Server-side protection hook for every position an automatic jail plans to modify. */
public final class JailConstructionCheckEvent extends Event implements ICancellableEvent {
    private final ServerLevel level;
    private final List<BlockPos> footprint;

    public JailConstructionCheckEvent(ServerLevel level, List<BlockPos> footprint) {
        this.level = level;
        this.footprint = List.copyOf(footprint);
    }

    public ServerLevel level() { return level; }

    public List<BlockPos> footprint() { return footprint; }
}
