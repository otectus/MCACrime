package dev.otectus.mcacrime.crime.type;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

/**
 * A data-driven crime definition (spec §5.1), loaded from {@code data/<ns>/mcacrime/crimes/*.json}. The
 * numbers here are the single source of truth for what a crime costs; the detector decides <em>which</em>
 * crime an event is, then looks up these values.
 *
 * <ul>
 *   <li>{@code karmaDelta} — signed; a penalty is <b>negative</b>.</li>
 *   <li>{@code heatDelta} — non-negative law-enforcement pressure added when the crime generates Heat.</li>
 *   <li>{@code witnessedMultiplier} — scales karma + heat when the crime is witnessed (default 1.0).</li>
 *   <li>{@code victimTag} — informational classification hint ("villager"/"guard"); the detector resolves
 *       the actual victim via {@code McaCompat}, so a missing tag is harmless.</li>
 * </ul>
 */
public record CrimeType(ResourceLocation id, long karmaDelta, long heatDelta,
                        double witnessedMultiplier, String victimTag, CrimeAwareness awareness,
                        boolean enabled, String translationKey, String display,
                        double fineMultiplier, double jailMultiplier, boolean mandatoryCustody,
                        boolean settleable, java.util.List<String> groups,
                        String description, java.util.Map<String, String> responses) {
    public CrimeType {
        groups = java.util.List.copyOf(groups);
        responses = java.util.Map.copyOf(responses);
    }


    public CrimeType(ResourceLocation id, long karmaDelta, long heatDelta,
                     double witnessedMultiplier, String victimTag) {
        this(id, karmaDelta, heatDelta, witnessedMultiplier, victimTag, CrimeAwareness.defaults(id),
                true, defaultTranslationKey(id), "", 1.0D, 1.0D, false, true, java.util.List.of(), "", java.util.Map.of());
    }

    public CrimeType(ResourceLocation id, long karmaDelta, long heatDelta,
                     double witnessedMultiplier, String victimTag, CrimeAwareness awareness) {
        this(id, karmaDelta, heatDelta, witnessedMultiplier, victimTag, awareness,
                true, defaultTranslationKey(id), "", 1.0D, 1.0D, false, true, java.util.List.of(), "", java.util.Map.of());
    }

    private static String defaultTranslationKey(ResourceLocation id) {
        return "crime." + id.getNamespace() + "." + id.getPath().replace('/', '.');
    }

    public static final Codec<CrimeType> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("id").forGetter(CrimeType::id),
            Codec.LONG.fieldOf("karmaDelta").forGetter(CrimeType::karmaDelta),
            Codec.LONG.fieldOf("heatDelta").forGetter(CrimeType::heatDelta),
            Codec.DOUBLE.optionalFieldOf("witnessedMultiplier", 1.0).forGetter(CrimeType::witnessedMultiplier),
            Codec.STRING.optionalFieldOf("victimTag", "").forGetter(CrimeType::victimTag),
            CrimeAwareness.optional(CrimeAwareness.CODEC, "awareness").forGetter(t -> java.util.Optional.of(t.awareness())),
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(CrimeType::enabled),
            Codec.STRING.optionalFieldOf("translationKey", "").forGetter(CrimeType::translationKey),
            Codec.STRING.optionalFieldOf("display", "").forGetter(CrimeType::display),
            Codec.DOUBLE.optionalFieldOf("fineMultiplier", 1.0D).forGetter(CrimeType::fineMultiplier),
            Codec.DOUBLE.optionalFieldOf("jailMultiplier", 1.0D).forGetter(CrimeType::jailMultiplier),
            Codec.BOOL.optionalFieldOf("mandatoryCustody", false).forGetter(CrimeType::mandatoryCustody),
            Codec.BOOL.optionalFieldOf("settleable", true).forGetter(CrimeType::settleable),
            Codec.STRING.listOf().optionalFieldOf("groups", java.util.List.of()).forGetter(CrimeType::groups),
            Codec.STRING.optionalFieldOf("description", "").forGetter(CrimeType::description),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("responses", java.util.Map.of())
                    .forGetter(CrimeType::responses)
    ).apply(instance, (id, karma, heat, multiplier, tag, awareness, enabled, key, display, fine, jail,
                        custody, settleable, groups, description, responses) -> new CrimeType(id, karma, heat, multiplier, tag,
            awareness.orElseGet(() -> CrimeAwareness.defaults(id)), enabled,
            key.isBlank() ? defaultTranslationKey(id) : key, display, fine, jail, custody, settleable,
            groups, description, responses)));
}
