package dev.otectus.mcacrime.justice;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.enforcement.LegalTarget;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.memory.ReportService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Shared evidence selection for challenge, review, settlement and arrest assessment. */
public final class JusticeService {
    public record Settings(boolean observations, boolean globalPropagation, double confidence) {
        public static Settings resolve(MinecraftServer server) {
            var c = McaCrimeConfig.COMMON;
            return new Settings(dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(server).observations(),
                    c.globalCrimePropagation.get(),
                    c.reportConfidenceThreshold.get());
        }
    }

    private JusticeService() {}

    public static LegalDecision forGuard(ServerLevel level, LivingEntity guard, ServerPlayer player) {
        return forJurisdiction(level, player, jurisdiction(level, guard));
    }

    public static CrimeCommunityKey jurisdiction(ServerLevel level, LivingEntity guard) {
        return ReportService.jurisdictionOf(level, guard);
    }

    public static boolean questionsMask(ServerPlayer player) {
        var c = McaCrimeConfig.COMMON;
        return c.maskEnabled.get() && c.guardsChallengeMaskWearers.get()
                && dev.otectus.mcacrime.mask.Masks.isMasked(player);
    }

    public static LegalDecision forJurisdiction(ServerLevel level, ServerPlayer player,
                                                @Nullable CrimeCommunityKey jurisdiction) {
        boolean maskWorn = questionsMask(player);
        var evidence = dev.otectus.mcacrime.api.jurisdiction.JurisdictionPolicies.resolve(
                level.getServer(), jurisdiction, player.getUUID());
        Settings settings = Settings.resolve(level.getServer());
        if (!dev.otectus.mcacrime.api.jurisdiction.JurisdictionPolicies.allowsSharedReports(evidence))
            settings = new Settings(settings.observations(), false, settings.confidence());
        boolean wanted = LegalTarget.isWanted(player)
                && dev.otectus.mcacrime.api.jurisdiction.JurisdictionPolicies.allowsStandaloneWanted(evidence);
        // A royal decree is local by construction: it names one village, and only that village's guards
        // act on it (0.7.8). Read through the decree service, which asks MCA Capitals whether it still
        // stands; nothing about it widens to any other jurisdiction.
        UUID decree = dev.otectus.mcacrime.decree.DecreeService.enforceableHere(player,
                jurisdiction).map(dev.otectus.mcacrime.decree.Decree::id).orElse(null);
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        LegalDecision decision = evaluate(data, player.getUUID(),
                jurisdiction, level.getGameTime(), settings,
                LegalTarget.isEscapedPrisoner(player), LegalTarget.isHoldingCaptive(player),
                wanted, LegalTarget.isResistingArrest(player), maskWorn, decree);
        if (data.isReadOnlyFutureData() || data.isLoadFailed()) return decision;
        boolean red = LegalTarget.redTargetingAllowed(player)
                && CrimeState.getBand(player) == dev.otectus.mcacrime.crime.Band.RED;
        boolean masked = LegalTarget.isMaskedPursuit(player);
        if (!red && !masked) return decision;
        var reasons = EnumSet.noneOf(LegalDecision.Basis.class);
        reasons.addAll(decision.basis());
        if (red) reasons.add(LegalDecision.Basis.RED_BAND);
        if (masked) reasons.add(LegalDecision.Basis.MASKED_PURSUIT);
        return new LegalDecision(decision.offender(), jurisdiction, decision.cases(), reasons, decision.decree());
    }

    public static LegalDecision evaluate(MinecraftServer server, UUID offender,
                                         @Nullable CrimeCommunityKey jurisdiction, long now) {
        return evaluate(server == null ? null : CrimeWorldData.get(server), offender, jurisdiction,
                now, Settings.resolve(server), false, false);
    }

    /** Reads the offender's indexed reports once, independent of their number of private cases. */
    public static LegalDecision evaluate(CrimeWorldData data, UUID offender,
                                         @Nullable CrimeCommunityKey jurisdiction, long now,
                                         Settings settings, boolean escaped, boolean holdingCaptive) {
        return evaluate(data, offender, jurisdiction, now, settings, escaped, holdingCaptive, false, false);
    }

    /** Wanted/refusal authorize interception independently of local knowledge of particular cases. */
    public static LegalDecision evaluate(CrimeWorldData data, UUID offender,
                                         @Nullable CrimeCommunityKey jurisdiction, long now,
                                         Settings settings, boolean escaped, boolean holdingCaptive,
                                         boolean wanted, boolean resistingArrest) {
        return evaluate(data, offender, jurisdiction, now, settings, escaped, holdingCaptive, wanted,
                resistingArrest, false);
    }

    /** A covered face is grounds to ask, when the server has said it is (0.7.0). */
    public static LegalDecision evaluate(CrimeWorldData data, UUID offender,
                                         @Nullable CrimeCommunityKey jurisdiction, long now,
                                         Settings settings, boolean escaped, boolean holdingCaptive,
                                         boolean wanted, boolean resistingArrest, boolean maskWorn) {
        return evaluate(data, offender, jurisdiction, now, settings, escaped, holdingCaptive, wanted,
                resistingArrest, maskWorn, null);
    }

    /**
     * The same decision with a royal decree in force (0.7.8). {@code decree} is honoured only with a
     * jurisdiction: a decree is an order of one village, and a question asked for no village in particular
     * -- {@code GuardEnforcement}'s public-scope gate -- never sees one.
     */
    public static LegalDecision evaluate(CrimeWorldData data, UUID offender,
                                         @Nullable CrimeCommunityKey jurisdiction, long now,
                                         Settings settings, boolean escaped, boolean holdingCaptive,
                                         boolean wanted, boolean resistingArrest, boolean maskWorn,
                                         @Nullable UUID decree) {
        if (data == null || offender == null || data.isReadOnlyFutureData() || data.isLoadFailed())
            return new LegalDecision(offender, jurisdiction, List.of(), Set.of());
        Set<UUID> reported = new HashSet<>();
        for (CrimeReport report : data.reportsAgainst(offender)) {
            if (!report.expired(now) && ReportService.hasActionableCase(data, report)
                    && report.supportsArrest(settings.confidence())
                    && (settings.globalPropagation()
                        || jurisdiction != null && jurisdiction.equals(report.jurisdiction()))) {
                reported.add(report.incidentId());
            }
        }
        List<CrimeRecord> cases = new ArrayList<>();
        EnumSet<LegalDecision.Basis> basis = EnumSet.noneOf(LegalDecision.Basis.class);
        // Out on bail: the charges of that term wait for the hearing. Anything new does not.
        var bail = data.store(dev.otectus.mcacrime.facility.PrisonRecords.class).released(offender);
        for (CrimeRecord record : data.actionableFor(offender)) {
            if (bail != null && bail.covers(record.id())) continue;
            if (!dev.otectus.mcacrime.config.LawOverrides.flag(record.type(), "guard", true)) continue;
            // Count-only evidence mode cannot turn a concealed identity into a public one.
            if ("true".equals(record.context().get(dev.otectus.mcacrime.ledger.CrimeContext.MASKED))) {
                var metadata = data.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class).metadata(record.id());
                if (metadata == null || !metadata.publiclyIdentified()) continue;
            }
            String detection = record.context().get("detection");
            LegalDecision.Basis reason = !settings.observations() ? LegalDecision.Basis.LEGACY_CASE
                    : "command".equals(detection) || "jailbreak".equals(detection)
                    ? LegalDecision.Basis.EXPLICIT_CASE
                    : reported.contains(record.id()) ? LegalDecision.Basis.REPORTED_CASE : null;
            if (reason != null) {
                cases.add(record);
                basis.add(reason);
            }
        }
        if (escaped) basis.add(LegalDecision.Basis.ESCAPED_PRISONER);
        if (holdingCaptive) basis.add(LegalDecision.Basis.HOLDING_CAPTIVE);
        if (wanted) basis.add(LegalDecision.Basis.WANTED);
        if (resistingArrest) basis.add(LegalDecision.Basis.RESISTING_ARREST);
        if (maskWorn) basis.add(LegalDecision.Basis.MASK_WORN);
        UUID localDecree = jurisdiction == null ? null : decree;
        if (localDecree != null) basis.add(LegalDecision.Basis.ROYAL_DECREE);
        return new LegalDecision(offender, jurisdiction, cases, basis, localDecree);
    }
}
