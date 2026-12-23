package dev.otectus.mcacrime.economy;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Count served terms, never charges, warrants, allegations or outstanding balances. */
public final class RepeatSentencing {
    private RepeatSentencing() {}

    private record Scope(CrimeCommunityKey community, ResourceLocation type) {}

    public static long apply(CrimeWorldData data, UUID offender, List<CrimeRecord> charges, long now, long base) {
        var config = McaCrimeConfig.COMMON;
        int increment = config.repeatSentenceTicks.get();
        if (increment <= 0 || base <= 0 || charges.isEmpty()) return base;
        int cap = config.repeatSentenceCapTicks.get();
        long room = Math.min(cap, (long) config.maxJailCommandTicks.get() - base);
        if (room <= 0) return base;
        return base + extra(offender, charges, data.recordsForOffender(offender), now,
                config.repeatSentenceWindowDays.get() * 24000L, increment, room);
    }

    static long extra(UUID offender, List<CrimeRecord> charges, List<CrimeRecord> history,
                      long now, long window, int increment, long cap) {
        if (increment <= 0 || cap <= 0 || window <= 0 || now < 0) return 0;
        var current = new HashMap<Scope, Long>();
        var excluded = new HashSet<UUID>();
        for (var charge : charges) {
            excluded.add(charge.id());
            if (charge.resolution() != Resolution.UNRESOLVED || !charge.witnessed() || charge.sentenceId() != null
                    || !offender.equals(charge.offender()) || charge.community() == null || charge.timeCommitted() > now)
                continue;
            current.merge(new Scope(charge.community(), charge.type()), charge.timeCommitted(), Math::max);
        }
        if (current.isEmpty()) return 0;
        var served = new HashSet<UUID>();
        long extra = 0;
        for (var prior : history) {
            var sentence = prior.settledSentence().orElse(null);
            if (!offender.equals(prior.offender()) || prior.resolution() != Resolution.SERVED
                    || sentence == null || !prior.witnessed() || prior.resolutionHistory().isEmpty()
                    || !excluded.add(prior.id())) continue;
            var entry = prior.resolutionHistory().get(prior.resolutionHistory().size() - 1);
            var committed = current.get(new Scope(prior.community(), prior.type()));
            if (committed == null || entry.gameTime() < 0 || entry.gameTime() >= committed
                    || entry.gameTime() < prior.timeCommitted() || now - entry.gameTime() > window
                    || entry.resolution() != Resolution.SERVED || entry.revision() != prior.resolutionRevision()
                    || !"mcacrime:sentence".equals(String.valueOf(entry.source()))
                    || !entry.dedupeKey().equals("served:" + sentence)
                    || !served.add(sentence)) continue;
            if (cap - extra <= increment) return cap;
            extra += increment;
        }
        return extra;
    }
}
