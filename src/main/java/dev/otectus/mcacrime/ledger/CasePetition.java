package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

/** Immutable request for one revision of one custodial case. Decisions use the existing case audit. */
record CasePetition(UUID id, UUID caseId, UUID petitioner, UUID sentence, long revision, long filed,
                    Resolution relief, String grounds) {
    static final long WINDOW = 24000;
    static final int LIMIT = 512;

    boolean current(CrimeRecord row, long now) {
        return now >= filed && now - filed < WINDOW && row != null && caseId.equals(row.id())
                && petitioner.equals(row.offender()) && row.resolutionRevision() == revision
                && row.resolution() == Resolution.UNRESOLVED && sentence.equals(row.sentenceId());
    }

    boolean canReview(CrimeRecord row, long now, UUID actor) {
        return current(row, now) && actor != null && !actor.equals(petitioner)
                && !actor.equals(row.victim()) && !row.witnessIds().contains(actor);
    }

    static boolean validText(String text) {
        return text != null && !text.isBlank() && text.length() <= 80 && text.codePoints().noneMatch(
                c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 167);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("case", caseId);
        tag.putUUID("petitioner", petitioner);
        tag.putUUID("sentence", sentence);
        tag.putLong("revision", revision);
        tag.putLong("filed", filed);
        tag.putString("relief", relief.name());
        tag.putString("grounds", grounds);
        return tag;
    }

    static CasePetition load(CompoundTag tag) {
        if (!tag.hasUUID("id") || !tag.hasUUID("case") || !tag.hasUUID("petitioner") || !tag.hasUUID("sentence")
                || !tag.contains("revision", 4) || !tag.contains("filed", 4) || tag.getLong("revision") < 0
                || tag.getLong("filed") < 0 || !validText(tag.getString("grounds"))) return null;
        var relief = Resolution.parse(tag.getString("relief"));
        if (relief != Resolution.DISMISSED && relief != Resolution.PARDONED) return null;
        return new CasePetition(tag.getUUID("id"), tag.getUUID("case"), tag.getUUID("petitioner"),
                tag.getUUID("sentence"), tag.getLong("revision"), tag.getLong("filed"), relief, tag.getString("grounds"));
    }
}
