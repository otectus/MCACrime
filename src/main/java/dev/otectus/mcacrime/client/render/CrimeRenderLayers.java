package dev.otectus.mcacrime.client.render;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.client.render.restraint.RestraintModels;
import dev.otectus.mcacrime.client.render.restraint.RestraintSlotLayer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Registers the mod's render layers.
 *
 * <p>Players are covered by iterating {@code getSkins()} rather than naming {@code "default"} and
 * {@code "slim"}, so both arm models are handled without hardcoding either and a future skin type is
 * picked up for free.
 *
 * <p>MCA villagers are covered by walking {@link ForgeRegistries#ENTITY_TYPES} and taking every type
 * whose registry key is in the {@code mca} namespace. This is deliberate on two counts. It names no
 * MCA class, which is the rule the whole mod is built around — a registry key is a string. And it is
 * a namespace sweep rather than a list of ids, because MCA registers separate male and female types
 * for villagers and zombie villagers and has changed that set between releases; a hardcoded list
 * silently stops covering whatever was added. The {@code HumanoidModel} check is what keeps the sweep
 * honest: MCA's grim reaper is in the same namespace and has no arms to cuff, so it falls out here
 * rather than needing to be excluded by name.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CrimeRenderLayers {

    private static final String MCA_NAMESPACE = "mca";

    private CrimeRenderLayers() {
    }

    @SubscribeEvent
    public static void onRegisterLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        // Eight worn models, registered from the same table the layer draws from, so a definition
        // cannot be drawable without being registered or registered without being drawable.
        RestraintModels.all().forEach((definitionId, worn) -> {
            event.registerLayerDefinition(worn.layer(), () -> RestraintModels.create(definitionId));
            if (worn.slimLayer() != null) {
                event.registerLayerDefinition(worn.slimLayer(), () -> RestraintModels.createSlim(definitionId));
            }
        });
    }

    @SubscribeEvent
    public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
        for (String skin : event.getSkins()) {
            LivingEntityRenderer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> renderer =
                    event.getSkin(skin);
            if (renderer instanceof PlayerRenderer player) {
                player.addLayer(new RestraintSlotLayer<>(player, event.getEntityModels()));
            }
        }
        for (EntityType<?> type : ForgeRegistries.ENTITY_TYPES) {
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(type);
            if (key != null && MCA_NAMESPACE.equals(key.getNamespace())) {
                attach(event, type);
            }
        }
    }

    /**
     * Attaches the restraint layer to one entity type's renderer, if that renderer can wear it.
     *
     * <p>The casts are unavoidable: the registry hands out {@code EntityType<?>} and the event's
     * lookup wants a bound on {@code LivingEntity}, so the generic identity is lost at the boundary
     * either way. Older Forge versions cast the registered renderer inside the lookup itself.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void attach(EntityRenderersEvent.AddLayers event, EntityType<?> type) {
        Object found;
        try {
            found = event.getRenderer((EntityType<? extends LivingEntity>) type);
        } catch (ClassCastException nonLivingRenderer) {
            // Forge 47.3 and earlier cast the lookup result before returning it, including MCA cribs.
            return;
        }
        if (!(found instanceof LivingEntityRenderer<?, ?> renderer)
                || !(renderer.getModel() instanceof HumanoidModel<?>)) {
            return;
        }
        // A fresh bake per renderer, done inside the layer's own constructor: the layer copies the
        // body transforms into its own parts every frame, so two renderers sharing one ModelPart
        // would fight over it.
        ((LivingEntityRenderer) renderer).addLayer(
                new RestraintSlotLayer((RenderLayerParent) renderer, event.getEntityModels()));
    }
}
