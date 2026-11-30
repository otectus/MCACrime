package dev.otectus.mcacrime.usability;

import dev.otectus.mcacrime.compat.ExposureBridge;
import dev.otectus.mcacrime.compat.LocksPickHookStatus;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.evidence.EvidenceAttachment;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.guard.GuardCommission;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.guard.GuardStore;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.locks.LockTamperingService;
import dev.otectus.mcacrime.network.ServerRules;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fml.ModList;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The 0.8.0 comprehensive review on a production server: the optional hooks as they were applied at load, the lock
 * tampering law through the real incident pipeline, guard misconduct through the real crime event, case evidence
 * through the real store and command, and the world's jail policy. Phase 1 reads back what phase 0 attached.
 */
final class ReviewChecks {

    private static final int Y = 100;
    private static final Path STATE = Path.of("usability-review.properties");

    private final Fixtures f;
    private final UsabilityRuntimeChecks out;
    private final CrimeWorldData data;

    ReviewChecks(Fixtures fixtures, UsabilityRuntimeChecks out) {
        this.f = fixtures;
        this.out = out;
        this.data = CrimeWorldData.get(fixtures.server);
    }

    void run() {
        if (UsabilityRuntimeChecks.phase() == 1) {
            out.check("review: case attachments survive a restart unchanged", this::evidenceAfterRestart);
            return;
        }
        f.arena(16, 60, 116, 140, Y);
        out.check("review: the Locks Reforged pick hook is applied exactly when Locks Reforged is installed",
                this::locksHook);
        out.check("review: the Exposure adapter is ready exactly when Exposure is installed", this::exposure);
        out.check("review: a world created by this build prefers permanent jails", this::jailPolicy);
        out.check("review: picking somebody else's lock is one lock_tampering case per operation; own and "
                + "unattributable locks are none", this::lockTampering);
        out.check("review: an appointed guard's own crime suspends the commission through the real crime event",
                this::guardMisconduct);
        out.check("review: notes and items are claims, copies are duplicates, the offender and strangers may not "
                + "add, and nothing touches the case", this::evidence);
        out.check("review: the guide's live rules carry the review's switches, each within the packet bound",
                this::guideRules);
    }

    private void locksHook() throws Exception {
        boolean installed = ModList.get().isLoaded("locks");
        if (installed) {
            // The menu class is loaded by Locks Reforged's own menu registration; loading it here as well is a no-op
            // then, and otherwise is what hands it to the mixin plugin.
            Class.forName("melonslise.locks.common.container.LockPickingContainer", false,
                    ReviewChecks.class.getClassLoader());
        }
        String line = LocksPickHookStatus.describe(installed);
        out.info("review locks hook: " + line);
        if (installed) {
            UsabilityRuntimeChecks.require(LocksPickHookStatus.applied(), "installed but not applied: " + line);
        } else {
            UsabilityRuntimeChecks.require(!LocksPickHookStatus.applied(), "applied without Locks Reforged");
        }
    }

    private void exposure() {
        boolean installed = ModList.get().isLoaded("exposure");
        String status = ExposureBridge.status();
        out.info("review exposure: " + status);
        UsabilityRuntimeChecks.require(installed ? status.startsWith("ready") : "absent".equals(status),
                "installed=" + installed + " status=" + status);
    }

    private void jailPolicy() {
        PermanentJailStore store = data.store(PermanentJailStore.class);
        UsabilityRuntimeChecks.require(store.policy() == JailProvisioning.PREFER_PERMANENT,
                "policy=" + store.policy());
    }

    private static LockTamperingService.Act act(UUID operation, UUID owner, boolean known, BlockPos at) {
        return new LockTamperingService.Act(operation, "locks", null, 0L,
                new ResourceLocation("minecraft", "overworld"), at, owner, known, LockTamperingService.Stage.BYPASS,
                false, false);
    }

    private long tamperingCases(UUID offender) {
        return data.recordsForOffender(offender).stream()
                .filter(record -> CrimeIds.LOCK_TAMPERING.equals(record.type())).count();
    }

    private void lockTampering() {
        ServerPlayer owner = f.player("ReviewLockOwner", 20.5, Y, 120.5);
        ServerPlayer picker = f.player("ReviewPicker", 22.5, Y, 120.5);
        try {
            BlockPos lock = new BlockPos(21, Y, 122);
            UUID operation = UUID.randomUUID();
            LockTamperingService.Authorization first = LockTamperingService.observe(picker,
                    act(operation, owner.getUUID(), true, lock), null);
            UsabilityRuntimeChecks.require(first == LockTamperingService.Authorization.UNAUTHORISED, "first=" + first);
            UsabilityRuntimeChecks.require(tamperingCases(picker.getUUID()) == 1,
                    "cases after one act: " + tamperingCases(picker.getUUID()));
            CrimeRecord record = data.recordsForOffender(picker.getUUID()).stream()
                    .filter(r -> CrimeIds.LOCK_TAMPERING.equals(r.type())).findFirst().orElseThrow();
            UsabilityRuntimeChecks.require(operation.toString().equals(record.context().get("lock_operation")),
                    "provenance " + record.context());
            UsabilityRuntimeChecks.require("bypass".equals(record.context().get("lock_stage")),
                    "stage " + record.context().get("lock_stage"));
            UsabilityRuntimeChecks.require((21 + "," + Y + "," + 122).equals(record.context().get("incident_pos")),
                    "the act is placed at the lock: " + record.context().get("incident_pos"));

            LockTamperingService.Authorization again = LockTamperingService.observe(picker,
                    act(operation, owner.getUUID(), true, lock), null);
            UsabilityRuntimeChecks.require(again == LockTamperingService.Authorization.DISABLED, "again=" + again);
            UsabilityRuntimeChecks.require(tamperingCases(picker.getUUID()) == 1, "one act charged twice");

            LockTamperingService.Authorization own = LockTamperingService.observe(owner,
                    act(UUID.randomUUID(), owner.getUUID(), true, lock), null);
            UsabilityRuntimeChecks.require(own == LockTamperingService.Authorization.OWNER, "own=" + own);
            UsabilityRuntimeChecks.require(tamperingCases(owner.getUUID()) == 0, "the owner was charged");

            LockTamperingService.Authorization unknown = LockTamperingService.observe(picker,
                    act(UUID.randomUUID(), null, false, lock), null);
            UsabilityRuntimeChecks.require(unknown == LockTamperingService.Authorization.OWNERSHIP_UNKNOWN,
                    "unknown=" + unknown);
            UsabilityRuntimeChecks.require(tamperingCases(picker.getUUID()) == 1, "an unknown owner was charged");
        } finally {
            f.remove(owner);
            f.remove(picker);
        }
    }

    private void guardMisconduct() {
        ServerPlayer officer = f.player("ReviewOfficer", 24.5, Y, 124.5);
        try {
            ResourceLocation overworld = new ResourceLocation("minecraft", "overworld");
            GuardService.Result appointed = GuardService.appoint(officer, overworld, 90210);
            UsabilityRuntimeChecks.require(appointed.ok(), "appoint: " + appointed.key());
            UsabilityRuntimeChecks.require(GuardService.duty(officer, true).ok(), "duty refused");
            UsabilityRuntimeChecks.require(GuardService.onDuty(officer) != null, "not on duty");
            boolean badge = false;
            for (int i = 0; i < officer.getInventory().getContainerSize(); i++) {
                badge |= officer.getInventory().getItem(i).is(CrimeItems.GUARD_BADGE.get());
            }
            UsabilityRuntimeChecks.require(badge, "no badge issued");

            LockTamperingService.observe(officer, act(UUID.randomUUID(), UUID.randomUUID(), true,
                    new BlockPos(25, Y, 126)), null);
            GuardCommission after = data.store(GuardStore.class).commission(officer.getUUID());
            UsabilityRuntimeChecks.require(after != null && after.status() == GuardCommission.Status.SUSPENDED,
                    "after the officer's crime: " + (after == null ? "no commission" : after.status()));
            UsabilityRuntimeChecks.require(GuardService.onDuty(officer) == null, "still on duty");
            GuardService.Result duty = GuardService.duty(officer, true);
            UsabilityRuntimeChecks.require(!duty.ok() && "mcacrime.guard.duty.suspended".equals(duty.key()),
                    "duty while suspended: " + duty.key());
        } finally {
            f.remove(officer);
        }
    }

    private void evidence() throws Exception {
        ServerPlayer victim = f.player("ReviewVictim", 30.5, Y, 130.5);
        ServerPlayer offender = f.player("ReviewOffender", 32.5, Y, 130.5);
        ServerPlayer stranger = f.player("ReviewStranger", 34.5, Y, 130.5);
        try {
            CrimeRecord record = new CrimeRecord(UUID.randomUUID(), offender.getUUID(), victim.getUUID(),
                    CrimeIds.THEFT, OptionalInt.empty(), true, f.level.getGameTime(), 12L, -8L, 0L, 0L,
                    Resolution.UNRESOLVED);
            data.addRecord(record);
            require(EvidenceService.attachNote(victim, record, "He wore a red hood."), EvidenceService.Outcome.ADDED);
            require(EvidenceService.attachNote(victim, record, "He wore a red hood."), EvidenceService.Outcome.DUPLICATE);
            require(EvidenceService.attachNote(offender, record, "I was elsewhere."),
                    EvidenceService.Outcome.NOT_PERMITTED);
            require(EvidenceService.attachNote(stranger, record, "I heard a rumour."),
                    EvidenceService.Outcome.NOT_PERMITTED);

            ItemStack letter = new ItemStack(Items.PAPER, 4);
            letter.setHoverName(Component.literal("Ransom letter"));
            victim.setItemInHand(InteractionHand.MAIN_HAND, letter);
            require(EvidenceService.attachHeldItem(victim, record), EvidenceService.Outcome.ADDED);
            victim.setItemInHand(InteractionHand.MAIN_HAND, letter.copyWithCount(1));
            require(EvidenceService.attachHeldItem(victim, record), EvidenceService.Outcome.DUPLICATE);

            List<EvidenceAttachment> attached = data.store(EvidenceStore.class).forCase(record.id());
            UsabilityRuntimeChecks.require(attached.size() == 2, "attached " + attached.size());
            UsabilityRuntimeChecks.require(attached.stream().noneMatch(EvidenceAttachment::admissible),
                    "a claim was stored as a server fact");
            UsabilityRuntimeChecks.require(data.recordById(record.id()).orElseThrow().equals(record),
                    "attaching evidence changed the case");

            int lines = f.run(victim, 0, "crime evidence view " + EvidenceService.shortId(record.id()));
            UsabilityRuntimeChecks.require(lines > 0 && f.wasTold(victim, "mcacrime.evidence.case.header"),
                    "view as the victim told: " + f.toldTo(victim));
            f.forget(offender);
            int refused = f.run(offender, 0, "crime evidence view " + EvidenceService.shortId(record.id()));
            UsabilityRuntimeChecks.require(refused == 0 && f.wasTold(offender, "mcacrime.evidence.outcome.no_case"),
                    "view as the offender told: " + f.toldTo(offender));
            Files.writeString(STATE, "case=" + record.id() + "\n");
        } finally {
            f.remove(victim);
            f.remove(offender);
            f.remove(stranger);
        }
    }

    private static void require(EvidenceService.Outcome actual, EvidenceService.Outcome expected) {
        UsabilityRuntimeChecks.require(actual == expected, "expected " + expected + ", got " + actual);
    }

    private void evidenceAfterRestart() throws Exception {
        String line = Files.readAllLines(STATE).stream().filter(l -> l.startsWith("case=")).findFirst().orElseThrow();
        UUID caseId = UUID.fromString(line.substring("case=".length()).trim());
        List<EvidenceAttachment> attached = data.store(EvidenceStore.class).forCase(caseId);
        UsabilityRuntimeChecks.require(attached.size() == 2, "after restart: " + attached.size());
        UsabilityRuntimeChecks.require(attached.get(0).kind() == EvidenceAttachment.Kind.NOTE
                && attached.get(1).kind() == EvidenceAttachment.Kind.ITEM, "order or kind changed: " + attached);
        UsabilityRuntimeChecks.require("He wore a red hood.".equals(attached.get(0).facts().get("text")),
                "note text " + attached.get(0).facts());
    }

    private void guideRules() {
        Map<String, String> rules = ServerRules.build(f.server);
        for (String key : List.of("locks.tampering_law", "evidence.enabled", "compat.evidence", "compat.exposure",
                "jail.provisioning", "guard.enabled", "npc.serious", "detention.gallows")) {
            UsabilityRuntimeChecks.require(rules.containsKey(key), "no " + key + " in " + rules.keySet());
            UsabilityRuntimeChecks.require(rules.get(key).length() <= ServerRules.MAX_LENGTH, key + " too long");
        }
        out.info("review rules: compat.evidence=" + rules.get("compat.evidence") + " compat.exposure="
                + rules.get("compat.exposure") + " jail.provisioning=" + rules.get("jail.provisioning"));
    }
}
