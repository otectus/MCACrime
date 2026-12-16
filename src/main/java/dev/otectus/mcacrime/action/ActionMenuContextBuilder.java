package dev.otectus.mcacrime.action;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.ActionMenuContext.RiskLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.ScrutinyLevel;
import dev.otectus.mcacrime.action.ActionMenuContext.WitnessVisibility;
import dev.otectus.mcacrime.ai.NpcAwareness;
import dev.otectus.mcacrime.api.McaCrimeApi;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.civic.VillageSecurityService;
import dev.otectus.mcacrime.civic.VillageSecurityView;
import dev.otectus.mcacrime.compat.CapitalsBridge;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.MobCompatibilityBridge;
import dev.otectus.mcacrime.compat.ReputationBridge;
import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.crime.type.CrimeAwareness;
import dev.otectus.mcacrime.detect.CrimeCommunityResolver;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.detect.WitnessModifiers;
import dev.otectus.mcacrime.enforcement.Jurisdictions;
import dev.otectus.mcacrime.enforcement.LegalTarget;
import dev.otectus.mcacrime.enforcement.OutlawResolver;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.item.weapon.WeaponDetector;
import dev.otectus.mcacrime.mask.Masks;
import dev.otectus.mcacrime.restraint.RestraintService;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Derives authoritative, non-leaking {@link ActionMenuContext} for the crime interaction UI.
 *
 * <p>Strictly excludes hidden NPC secrets (purse balances, loyalty gates, thief profiles,
 * unreported crimes, watch-tick timers, and out-of-sight onlookers).
 */
public final class ActionMenuContextBuilder {

    private ActionMenuContextBuilder() {
    }

    public static ActionMenuContext build(ServerPlayer actor, @Nullable LivingEntity target,
                                          ServerLevel level, ActionMenuKind kind) {
        if (actor == null || level == null) {
            return ActionMenuContext.EMPTY;
        }
        MinecraftServer server = level.getServer();
        CrimeCommunityKey community = resolveCommunity(actor, target, level);
        String jurisdiction = Jurisdictions.label(level, community).getString();
        if (community != null && CapitalsBridge.installed()) {
            var cap = CapitalsBridge.capitalAt(level, community.villageId()).asOptional();
            if (cap.isPresent()) {
                jurisdiction = jurisdiction + " (@capital)";
            }
        }

        boolean masked = Masks.isMasked(actor);
        boolean requireWitnessForHeat = true;
        try {
            requireWitnessForHeat = CrimeWorldSettings.resolve(server).requireWitnessForHeat();
        } catch (Throwable ignored) {
        }

        ScrutinyLevel scrutiny = computeScrutiny(actor, masked);
        WitnessVisibility witnesses = kind == ActionMenuKind.VILLAGER
                ? visibleObservers(actor, target, level)
                : WitnessVisibility.CLEAR;
        int securityRating = community == null ? 0
                : VillageSecurityService.of(level, community).map(VillageSecurityView::score).orElse(0);
        RiskLevel baseRisk = computeBaseRisk(witnesses, scrutiny, securityRating, masked);

        String subtitle = buildSubtitle(actor, target, level, kind, community);
        String legalStatusKey = resolveLegalStatusKey(actor, target, server, kind);
        String relationSummary = buildRelationSummary(actor, target, level, community);

        return new ActionMenuContext(
                subtitle, jurisdiction, legalStatusKey, relationSummary,
                baseRisk, scrutiny, witnesses, masked, requireWitnessForHeat);
    }

    @Nullable
    private static CrimeCommunityKey resolveCommunity(ServerPlayer actor, @Nullable LivingEntity target,
                                                      ServerLevel level) {
        if (target != null && target != actor) {
            Optional<CrimeCommunityKey> targetKey = CrimeCommunityResolver.resolve(target, level);
            if (targetKey.isPresent()) {
                return targetKey.get();
            }
        }
        return VillageSecurityService.communityNear(level, actor.blockPosition()).orElse(null);
    }

    private static ScrutinyLevel computeScrutiny(ServerPlayer actor, boolean masked) {
        if (CrimeState.isWanted(actor)) {
            return ScrutinyLevel.WANTED;
        }
        if (OutlawResolver.resolve(actor).lawfulCombatTarget() || LegalTarget.isMaskedPursuit(actor)) {
            return ScrutinyLevel.HIGH;
        }
        if (CrimeState.getHeat(actor) > 0L || CrimeState.getBand(actor) == Band.RED) {
            return ScrutinyLevel.ELEVATED;
        }
        if (masked || WeaponDetector.isArmed(actor)) {
            return ScrutinyLevel.LOW;
        }
        return ScrutinyLevel.CLEAR;
    }

    /**
     * Counts only awake entities the player has direct line-of-sight to within visual crime radius.
     * Never exposes hidden onlookers behind walls or family loyalty outcomes.
     */
    private static WitnessVisibility visibleObservers(ServerPlayer actor, @Nullable LivingEntity target,
                                                      ServerLevel level) {
        double mult = 1.0D;
        try {
            mult = McaCrimeConfig.COMMON.visualWitnessRadiusMultiplier.get();
        } catch (Throwable ignored) {
        }
        double radius = Math.min(32.0D, Math.max(8.0D,
                CrimeAwareness.robbery().visualRadius() * mult
                        * WitnessModifiers.witnessRadiusMultiplier(actor.getUUID(), level.getGameTime())));
        AABB box = actor.getBoundingBox().inflate(radius);
        double radiusSqr = radius * radius;
        boolean sawBystander = false;
        for (LivingEntity observer : level.getEntitiesOfClass(LivingEntity.class, box)) {
            if (observer == actor || observer == target || !observer.isAlive()
                    || observer.distanceToSqr(actor) > radiusSqr) {
                continue;
            }
            if (!NpcAwareness.canObserveAct(observer)) {
                continue;
            }
            boolean responder = EntitySelectors.isResponder(observer);
            boolean civilian = responder || EntitySelectors.isCivicWitness(observer)
                    || (observer instanceof ServerPlayer sp && !sp.isSpectator());
            if (!civilian || !actor.hasLineOfSight(observer)) {
                continue;
            }
            if (responder) {
                return WitnessVisibility.GUARD_VISIBLE;
            }
            sawBystander = true;
        }
        return sawBystander ? WitnessVisibility.BYSTANDERS_VISIBLE : WitnessVisibility.CLEAR;
    }

    private static RiskLevel computeBaseRisk(WitnessVisibility witnesses, ScrutinyLevel scrutiny,
                                             int securityRating, boolean masked) {
        if (witnesses == WitnessVisibility.GUARD_VISIBLE
                || scrutiny == ScrutinyLevel.WANTED
                || scrutiny == ScrutinyLevel.HIGH) {
            return RiskLevel.HIGH;
        }
        if (witnesses == WitnessVisibility.BYSTANDERS_VISIBLE
                || scrutiny == ScrutinyLevel.ELEVATED
                || (!masked && securityRating >= 60)) {
            return RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }

    private static String resolveLegalStatusKey(ServerPlayer actor, @Nullable LivingEntity target,
                                                MinecraftServer server, ActionMenuKind kind) {
        if (kind == ActionMenuKind.CAPTIVE) {
            return CustodyRegistry.get(server, actor.getUUID())
                    .map(c -> c.isLawful()
                            ? "gui.mcacrime.context.status.lawful_custody"
                            : "gui.mcacrime.context.status.captive")
                    .orElse("gui.mcacrime.context.status.restrained");
        }
        if (kind == ActionMenuKind.SELF) {
            if (CrimeState.isWanted(actor)) {
                return "gui.mcacrime.context.status.wanted";
            }
            if (GuardService.onDuty(actor) != null) {
                return "gui.mcacrime.context.status.officer";
            }
            return "gui.mcacrime.context.status.citizen";
        }
        if (target == null) {
            return "gui.mcacrime.context.status.neutral";
        }
        if (CustodyRegistry.isCaptive(server, target.getUUID())) {
            return CustodyRegistry.get(server, target.getUUID())
                    .map(c -> c.isLawful()
                            ? "gui.mcacrime.context.status.detained"
                            : "gui.mcacrime.context.status.captive")
                    .orElse("gui.mcacrime.context.status.captive");
        }
        var physical = RestraintService.state(target);
        if (physical != null && physical.restrained()) {
            return "gui.mcacrime.context.status.restrained";
        }
        if (EntitySelectors.isResponder(target)) {
            return "gui.mcacrime.context.status.guard";
        }
        if (McaCompat.isOutlaw(target)) {
            return "gui.mcacrime.context.status.outlaw";
        }
        return "gui.mcacrime.context.status.civilian";
    }

    private static String buildSubtitle(ServerPlayer actor, @Nullable LivingEntity target,
                                        ServerLevel level, ActionMenuKind kind,
                                        @Nullable CrimeCommunityKey community) {
        if (kind != ActionMenuKind.VILLAGER || target == null || target == actor) {
            return "";
        }
        List<String> parts = new ArrayList<>(3);
        Optional<ResourceLocation> prof = McaCompat.getProfessionId(target);
        if (prof.isPresent()) {
            ResourceLocation id = prof.get();
            // Never expose secret mcacrime:thief profession as a subtitle tag.
            if (!("mcacrime".equals(id.getNamespace()) && ("thief".equals(id.getPath()) || "fence".equals(id.getPath())))
                    && !"none".equals(id.getPath())) {
                parts.add("@profession:" + id + ":" + formatIdentifier(id.getPath()));
            }
        } else {
            var mobChar = MobCompatibilityBridge.character(target);
            if (mobChar.isPresent() && mobChar.get().activeBody(target)) {
                parts.add(mobChar.get().lawEnforcement() ? "@guard" : "@npc");
            }
        }
        if (TownsteadBridge.isAvailable()) {
            TownsteadBridge.lifeStage(target).asOptional().ifPresent(stage -> {
                if (stage.label() != null && !stage.label().isBlank()
                        && !"adult".equalsIgnoreCase(stage.id())) {
                    parts.add(stage.label());
                }
            });
        }
        if (community != null) {
            String villageName = Jurisdictions.label(level, community).getString();
            if (!villageName.isBlank() && parts.size() < 2) {
                parts.add(villageName);
            }
        }
        return String.join(" \u2022 ", parts);
    }

    private static String buildRelationSummary(ServerPlayer actor, @Nullable LivingEntity target,
                                              ServerLevel level, @Nullable CrimeCommunityKey community) {
        List<String> tags = new ArrayList<>(3);
        if (target != null && target != actor) {
            UUID actorId = actor.getUUID();
            if (McaCompat.getSpouseUuid(target).filter(actorId::equals).isPresent()) {
                tags.add("@spouse");
            } else if (McaCompat.getParentUuids(target).contains(actorId)) {
                tags.add("@child");
            } else if (McaCompat.getChildUuids(target).contains(actorId)) {
                tags.add("@parent");
            } else if (McaCompat.getSiblingUuids(target).contains(actorId)) {
                tags.add("@sibling");
            }
        }
        if (community != null && CapitalsBridge.installed()) {
            CapitalsBridge.capitalAt(level, community.villageId()).asOptional().ifPresent(cap ->
                    CapitalsBridge.standing(level, community.villageId(), cap.capitalId(), actor.getUUID())
                            .asOptional()
                            .ifPresent(standing -> {
                                String title = standing.displayName();
                                if (title != null && !title.isBlank()) {
                                    tags.add(title);
                                }
                            }));
        }
        if (community != null && ReputationBridge.isAvailable()) {
            int score = McaCrimeApi.effectiveStanding(level.getServer(), actor.getUUID(), community);
            if (score != 0) {
                tags.add("@standing:" + (score > 0 ? "+" : "") + score);
            }
        }
        if (GuardService.onDuty(actor) != null) {
            tags.add("@on_duty");
        }
        return String.join(" | ", tags);
    }

    private static String formatIdentifier(String path) {
        String[] words = path.replace('_', ' ').replace('-', ' ').trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(w.charAt(0)));
            if (w.length() > 1) {
                out.append(w.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return out.toString();
    }
}
