package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Server-authoritative village structure whitelist/blacklist compiler and evaluator (1.0.1 §2.2).
 *
 * <p>Matches canonical source village structure registry IDs ({@code namespace:path} or {@code namespace:*}, plus
 * explicit {@code mca:structureless} for pure player-founded MCA settlements without a worldgen structure). Never
 * keys selection to localized names, coordinates, transient MCA IDs or loose substring searches, and never turns
 * an invalid nonempty whitelist into unrestricted access.
 */
public final class VillageSelectionFilter {

    public enum Layer {
        NONE,
        CONTROLS,
        DATAPACK_RULE,
        BLACKLIST,
        WHITELIST,
        PHYSICAL_SAFETY
    }

    public record Pattern(String raw, String namespace, @Nullable String path, boolean wildcardNamespace) {
        public boolean matches(@Nullable ResourceLocation structureId) {
            if (structureId == null) {
                return !wildcardNamespace && "mca".equals(namespace) && "structureless".equals(path);
            }
            if (!namespace.equals(structureId.getNamespace())) {
                return false;
            }
            return wildcardNamespace || Objects.equals(path, structureId.getPath());
        }

        @Nullable
        public static Pattern parse(@Nullable String entry) {
            if (entry == null) {
                return null;
            }
            String trimmed = entry.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                return null;
            }
            int colon = trimmed.indexOf(':');
            if (colon <= 0 || trimmed.indexOf(':', colon + 1) >= 0) {
                return null;
            }
            String ns = trimmed.substring(0, colon);
            String path = trimmed.substring(colon + 1);
            if ("*".equals(path)) {
                return ResourceLocation.tryParse(ns + ":wildcard_probe") != null
                        ? new Pattern(ns + ":*", ns, null, true)
                        : null;
            }
            if (path.indexOf('*') >= 0) {
                return null;
            }
            ResourceLocation rl = ResourceLocation.tryParse(trimmed);
            return rl == null ? null : new Pattern(rl.toString(), rl.getNamespace(), rl.getPath(), false);
        }
    }

    public record Decision(boolean allowed, Layer denyingLayer, String reason, @Nullable ResourceLocation winningRule) {
        public static Decision allow(@Nullable ResourceLocation winningRule) {
            return new Decision(true, Layer.NONE, "allowed", winningRule);
        }

        public static Decision deny(Layer layer, String reason, @Nullable ResourceLocation winningRule) {
            return new Decision(false, layer, reason, winningRule);
        }
    }

    public record Compiled(
            List<Pattern> whitelist,
            List<Pattern> blacklist,
            boolean whitelistNonEmptyInConfig,
            boolean whitelistBlockedByInvalidEntry,
            List<String> diagnostics) {

        public static Compiled empty() {
            return new Compiled(List.of(), List.of(), false, false, List.of());
        }

        public Decision evaluate(@Nullable ResourceLocation structureId,
                                 @Nullable VillageJailRules.Resolution ruleResolution) {
            ResourceLocation ruleId = ruleResolution != null ? ruleResolution.ruleId() : null;
            // 1. Winning datapack rule exclusion or targeted construction denial wins over user lists.
            if (ruleResolution != null && ruleResolution.matched()) {
                if (ruleResolution.excluded()) {
                    return Decision.deny(Layer.DATAPACK_RULE,
                            "excluded_by_rule" + (ruleId != null ? ":" + ruleId : ""), ruleId);
                }
                if (ruleResolution.denyConstruction()) {
                    return Decision.deny(Layer.DATAPACK_RULE,
                            "construction_denied_by_rule" + (ruleId != null ? ":" + ruleId : ""), ruleId);
                }
            }
            // 2. Blacklist wins even if also whitelisted.
            for (Pattern p : blacklist) {
                if (p.matches(structureId)) {
                    return Decision.deny(Layer.BLACKLIST, "blacklisted:" + p.raw(), ruleId);
                }
            }
            // 3. Fail-closed on invalid nonempty whitelist on first load.
            if (whitelistBlockedByInvalidEntry) {
                return Decision.deny(Layer.WHITELIST, "invalid_whitelist_config", ruleId);
            }
            // 4. Nonempty whitelist requires a verified matching source (unknown/structureless denied unless explicit).
            if (whitelistNonEmptyInConfig || !whitelist.isEmpty()) {
                for (Pattern p : whitelist) {
                    if (p.matches(structureId)) {
                        return Decision.allow(ruleId);
                    }
                }
                return Decision.deny(Layer.WHITELIST,
                        structureId == null ? "whitelist_unverified_source" : "not_whitelisted:" + structureId,
                        ruleId);
            }
            return Decision.allow(ruleId);
        }
    }

    private static volatile Compiled active = Compiled.empty();
    private static volatile boolean loadedOnce;

    private VillageSelectionFilter() {
    }

    public static Compiled active() {
        if (!loadedOnce) {
            reloadFromConfig(false);
        }
        return active;
    }

    /** Compiles pure lists without touching live config; keeps {@code previous} on bad reload of nonempty whitelist. */
    public static Compiled compile(@Nullable List<? extends String> rawWhitelist,
                                   @Nullable List<? extends String> rawBlacklist,
                                   @Nullable Compiled previous,
                                   boolean isReload) {
        List<String> errors = new ArrayList<>();
        Set<String> seenWhite = new LinkedHashSet<>();
        List<Pattern> white = new ArrayList<>();
        boolean rawWhiteHadEntries = false;
        boolean rawWhiteHadInvalid = false;
        if (rawWhitelist != null) {
            for (String raw : rawWhitelist) {
                rawWhiteHadEntries = true;
                Pattern p = Pattern.parse(raw);
                if (p == null) {
                    rawWhiteHadInvalid = true;
                    errors.add("Invalid jail.villageWhitelist entry: '" + raw + "'");
                } else if (seenWhite.add(p.raw())) {
                    white.add(p);
                }
            }
        }

        Set<String> seenBlack = new LinkedHashSet<>();
        List<Pattern> black = new ArrayList<>();
        boolean rawBlackHadInvalid = false;
        if (rawBlacklist != null) {
            for (String raw : rawBlacklist) {
                Pattern p = Pattern.parse(raw);
                if (p == null) {
                    rawBlackHadInvalid = true;
                    errors.add("Invalid jail.villageBlacklist entry: '" + raw + "'");
                } else if (seenBlack.add(p.raw())) {
                    black.add(p);
                }
            }
        }

        if ((rawWhiteHadInvalid || rawBlackHadInvalid) && isReload && previous != null) {
            List<String> merged = new ArrayList<>(errors);
            merged.add("Retaining previous valid village selection lists after invalid reload.");
            return new Compiled(previous.whitelist(), previous.blacklist(),
                    previous.whitelistNonEmptyInConfig(), previous.whitelistBlockedByInvalidEntry(),
                    List.copyOf(merged));
        }

        boolean blockWhitelist = rawWhiteHadEntries && rawWhiteHadInvalid;
        return new Compiled(List.copyOf(white), List.copyOf(black), rawWhiteHadEntries,
                blockWhitelist, List.copyOf(errors));
    }

    public static synchronized void reloadFromConfig(boolean isReload) {
        try {
            List<? extends String> rawWhite = McaCrimeConfig.COMMON.villageWhitelist.get();
            List<? extends String> rawBlack = McaCrimeConfig.COMMON.villageBlacklist.get();
            Compiled next = compile(rawWhite, rawBlack, loadedOnce ? active : null, isReload);
            active = next;
            loadedOnce = true;
            for (String diag : next.diagnostics()) {
                McaCrime.LOGGER.warn("MCA: Crime village selection filter: {}", diag);
            }
        } catch (IllegalStateException notLoaded) {
            if (!loadedOnce) {
                active = Compiled.empty();
            }
        }
    }

    /** Test hook to install an explicit compiled filter and reset cleanly afterward. */
    public static void setForTesting(@Nullable Compiled override) {
        if (override == null) {
            active = Compiled.empty();
            loadedOnce = false;
        } else {
            active = override;
            loadedOnce = true;
        }
    }
}
