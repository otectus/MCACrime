package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CasePetitionTest {
    private final UUID owner = UUID.randomUUID(), victim = UUID.randomUUID(), reviewer = UUID.randomUUID();
    private final CrimeRecord row = new CrimeRecord(UUID.randomUUID(), owner, victim, ResourceLocation.tryParse("mcacrime:theft"),
            OptionalInt.of(0), true, 1, 5, 0, 10, 400, Resolution.UNRESOLVED).withSentence(UUID.randomUUID());
    private final CasePetition appeal = new CasePetition(UUID.randomUUID(), row.id(), owner, row.sentenceId(), 0, 5,
            Resolution.DISMISSED, "Mistaken identity");

    @Test void checksConflictsExpiryAndSentenceChange() {
        assertFalse(appeal.canReview(row, 5, owner));
        assertFalse(appeal.canReview(row, 5, victim));
        assertFalse(appeal.canReview(row, 4, reviewer));
        assertTrue(appeal.canReview(row, 24004, reviewer));
        assertFalse(appeal.canReview(row, 24005, reviewer));
        assertFalse(appeal.canReview(row.withSentence(UUID.randomUUID()), 6, reviewer));
        assertFalse(CasePetition.validText("a".repeat(81)));
        assertFalse(CasePetition.validText("hello\nworld"));
        var bad = appeal.save();
        bad.putString("relief", "SERVED");
        assertNull(CasePetition.load(bad));
    }

    @Test void decisionIsImmutableAndSurvivesReload() {
        var cases = new CaseManagementStore(() -> true, () -> {});
        assertTrue(cases.file(appeal, 5));
        assertFalse(cases.file(new CasePetition(UUID.randomUUID(), row.id(), owner, row.sentenceId(), 0, 6,
                Resolution.PARDONED, "Second attempt"), 6));
        var audit = cases.recordAudit(9, 1, reviewer.toString(), "Reviewer", "petition_deny", "local",
                List.of(row.id()), 1, 0, 0, 0, 0, "Confirmed by witness");
        assertTrue(cases.decide(appeal, audit));
        var root = new CompoundTag();
        cases.save(root);
        var restored = new CaseManagementStore(() -> true, () -> {});
        restored.load(root, (k, t) -> fail(k));
        assertEquals(List.of(appeal), restored.petitions());
        assertEquals(audit, restored.decision(appeal.id()));
        assertFalse(restored.decide(appeal, audit));
        assertFalse(new CaseManagementStore(() -> false, () -> {}).file(appeal, 5));
    }
}
