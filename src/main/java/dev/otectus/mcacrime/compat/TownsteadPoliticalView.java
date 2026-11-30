package dev.otectus.mcacrime.compat;

import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The faction holding one settlement and how it is governed, read through Townstead's v1
 * {@code PoliticsApi} (API revision 2).
 *
 * <p>Read-only context for display and for explicitly mapped authority. Holding an office here is
 * never, by itself, permission to do anything in MCA: Crime: a Townstead capability id grants a Crime
 * permission only through an operator-written mapping, and Crime's own case requirements still apply.
 * {@code provider} names the outside mod that governs the faction instead (for example MCA Capitals),
 * which is what the external-government precedence rule consults.
 */
public record TownsteadPoliticalView(
        ResourceLocation faction,
        String factionName,
        String status,
        Optional<ResourceLocation> form,
        Optional<UUID> head,
        Map<ResourceLocation, List<UUID>> offices,
        Optional<String> provider) {

    public TownsteadPoliticalView {
        factionName = factionName == null ? "" : factionName;
        status = status == null ? "" : status;
        form = form == null ? Optional.empty() : form;
        head = head == null ? Optional.empty() : head;
        offices = offices == null ? Map.of() : Map.copyOf(offices);
        provider = provider == null ? Optional.empty() : provider.filter(p -> !p.isBlank());
    }

    /** Whether another mod governs this faction in Townstead's own account. */
    public boolean externallyGoverned() {
        return provider.isPresent();
    }

    public String describe() {
        return "faction: " + (factionName.isEmpty() ? faction.toString() : factionName + " (" + faction + ")")
                + (status.isEmpty() ? "" : ", " + status)
                + form.map(f -> ", governed as " + f).orElse("")
                + head.map(h -> ", head " + h).orElse("")
                + ", offices " + offices.size()
                + provider.map(p -> ", governed by " + p).orElse("");
    }
}
