package dev.otectus.mcacrime.mixin.mca;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
/** 1.0.1: building edits, reported to BlueprintChanges. Target selected and descriptor-verified by McaJusticeMixinPlugin. */
@Pseudo
@Mixin(targets = {"forge.net.mca.server.world.data.VillageManager", "forge.net.mca.server.world.data.Village", "forge.net.conczin.mca.server.world.data.VillageManager", "forge.net.conczin.mca.server.world.data.Village", "net.mca.server.world.data.VillageManager", "net.mca.server.world.data.Village", "net.conczin.mca.server.world.data.VillageManager", "net.conczin.mca.server.world.data.Village"}, remap = false)
public abstract class BlueprintMarker {}
