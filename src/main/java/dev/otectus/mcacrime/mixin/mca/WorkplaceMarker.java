package dev.otectus.mcacrime.mixin.mca;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/**
 * Prevents MCA's {@code Residency#setWorkplace} from bypassing {@code MaskStationAcquisitionMixin}
 * when scanning {@code VillagerProfession.ALL_ACQUIRABLE_JOBS} directly (MCA 7.8.5+).
 * Target selected and descriptor-verified by {@link McaJusticeMixinPlugin}.
 */
@Pseudo
@Mixin(targets = {
        "forge.net.mca.entity.ai.Residency",
        "forge.net.conczin.mca.entity.ai.Residency",
        "net.mca.entity.ai.Residency",
        "net.conczin.mca.entity.ai.Residency"
}, remap = false)
public abstract class WorkplaceMarker {
}
