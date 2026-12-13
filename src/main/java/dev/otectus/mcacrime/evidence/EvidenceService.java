package dev.otectus.mcacrime.evidence;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.guard.GuardCommission;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.memory.CrimeObservation;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.state.world.StolenGoodsRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Evidence attachments (0.8.0 review I1): what can be inspected and submitted to a case.
 *
 * <h2>What an attachment is not</h2>
 *
 * <p>Nothing in the legal pipeline reads an attachment. Arrests, warrants, Heat, Karma and sentences are decided from
 * observations, reports and cases exactly as before; an attachment supports an investigation and authorises nothing.
 * That is what lets a note or an item handed in be kept at all: it is shown as a claim, beside the server's own
 * facts, and never becomes an identity or a crime.
 *
 * <h2>Server facts and claims</h2>
 *
 * <ul>
 *   <li><b>Witness account</b> (admissible): an interviewed witness's server-recorded observation, exactly as it was
 *       recorded: what they saw or heard, how sure they were, and whether they could name the offender.</li>
 *   <li><b>Recovered goods</b> (admissible): stolen goods the server returned to their owner, linked to the theft
 *       case they came from.</li>
 *   <li><b>Scene</b> (admissible): a rescue, capture or handover the server saw an officer perform.</li>
 *   <li><b>Photograph</b> (admissible only from a verified capture): see {@code compat/exposure}.</li>
 *   <li><b>Note</b> and <b>item</b> (claims): free text, or a description of a held item. Never admissible.</li>
 * </ul>
 *
 * <p>Copies are not corroboration: one piece of material (one observation, one goods transaction, one photograph's
 * frame, one item's contents) can be on a case once, however many copies of it exist.
 */
public final class EvidenceService {

    public static final int MAX_NOTE = 160;
    /** The provider id of everything this mod records itself. */
    static final String NATIVE = "native";

    /** What an attempt came to, as a translation key suffix. */
    public enum Outcome {
        ADDED, DUPLICATE, NO_CASE, DISABLED, CASE_FULL, STORE_FULL, READ_ONLY, NOT_PERMITTED, NOTHING_HELD, EMPTY;

        public boolean ok() {
            return this == ADDED;
        }

        public String key() {
            return "mcacrime.evidence.outcome." + name().toLowerCase(Locale.ROOT);
        }

        static Outcome of(EvidenceStore.Added added) {
            return switch (added) {
                case ADDED -> ADDED;
                case DUPLICATE -> DUPLICATE;
                case CASE_FULL -> CASE_FULL;
                case STORE_FULL -> STORE_FULL;
                case READ_ONLY -> READ_ONLY;
            };
        }
    }

    /** How a player stands towards one case. */
    public enum Access {
        OPERATOR, OFFICER, VICTIM, REPORTER, NONE;

        public boolean viewsAll() {
            return this == OPERATOR || this == OFFICER;
        }

        public boolean attaches() {
            return this != NONE;
        }
    }

    private EvidenceService() {
    }

    // --- server facts ---------------------------------------------------------------------------------------------

    /** An interviewed witness's statement, attached to the case it concerns. */
    public static Outcome attachWitnessAccount(ServerLevel level, CrimeObservation statement, UUID collector) {
        if (level == null || statement == null) {
            return Outcome.NO_CASE;
        }
        CrimeRecord record = record(level.getServer(), statement.incidentId());
        if (record == null) {
            return Outcome.NO_CASE;
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("witness", name(level.getServer(), statement.observerId()));
        facts.put("role", statement.role().name().toLowerCase(Locale.ROOT));
        facts.put("saw_act", Boolean.toString(statement.sawAct()));
        facts.put("heard_act", Boolean.toString(statement.heardAct()));
        facts.put("saw_actor", Boolean.toString(statement.sawActor()));
        facts.put("confidence", Math.round(statement.confidence() * 100.0F) + "%");
        boolean named = statement.suspectedActorId() != null && statement.suspectedActorId().equals(record.offender());
        facts.put("named_offender", Boolean.toString(named));
        return add(level.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(),
                EvidenceAttachment.Kind.WITNESS_ACCOUNT, NATIVE, statement.observationId().toString(), collector,
                level.getGameTime(), statement.dimension(), statement.location(), true,
                named ? record.offender() : null, facts));
    }

    /**
     * Stolen goods returned to their owner, linked to the theft case they came from: the thief's case against that
     * owner committed closest to when the goods were taken. No such case, no attachment.
     */
    public static Outcome attachRecoveredGoods(ServerLevel level, StolenGoodsRecord goods, @Nullable UUID collector) {
        if (level == null || goods == null) {
            return Outcome.NO_CASE;
        }
        CrimeRecord record = theftCaseFor(CrimeWorldData.get(level.getServer()), goods);
        if (record == null) {
            return Outcome.NO_CASE;
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("owner", name(level.getServer(), goods.owner()));
        if (goods.stackTag() != null) {
            ItemStack stack = ItemStack.of(goods.stackTag());
            if (!stack.isEmpty()) {
                facts.put("goods", stack.getCount() + " x " + stack.getHoverName().getString());
            }
        }
        if (goods.currency() > 0L) {
            facts.put("currency", Long.toString(goods.currency()));
        }
        Outcome outcome = add(level.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(),
                EvidenceAttachment.Kind.RECOVERED_GOODS, NATIVE, goods.transactionId().toString(), collector,
                level.getGameTime(), level.dimension().location(), BlockPos.ZERO, true, record.offender(), facts));
        if (outcome == Outcome.ADDED && record.actionable()) {
            dev.otectus.mcacrime.ledger.CaseAttributionService.promote(
                    level.getServer(), record.id(),
                    dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.PUBLICLY_IDENTIFIED,
                    null, level.getGameTime());
        }
        return outcome;
    }

    /** The case a stolen-goods entry came from, or null. Pure; see {@link #attachRecoveredGoods}. */
    @Nullable
    static CrimeRecord theftCaseFor(CrimeWorldData data, StolenGoodsRecord goods) {
        CrimeRecord best = null;
        long bestGap = Long.MAX_VALUE;
        for (CrimeRecord record : data.recordsForOffender(goods.thief())) {
            if (!goods.owner().equals(record.victim())) {
                continue;
            }
            long gap = Math.abs(record.timeCommitted() - goods.stolenAt());
            if (gap <= THEFT_LINK_TICKS && gap < bestGap) {
                best = record;
                bestGap = gap;
            }
        }
        return best;
    }

    /** How far apart a theft case and its goods entry may be committed and still be one act: ten seconds. */
    static final long THEFT_LINK_TICKS = 200L;

    /** A rescue, capture or handover an officer performed, attached to the case it served. */
    public static Outcome attachScene(ServerLevel level, UUID caseId, String scene, BlockPos at, UUID collector,
                                      @Nullable Entity subject) {
        if (level == null || caseId == null) {
            return Outcome.NO_CASE;
        }
        CrimeRecord record = record(level.getServer(), caseId);
        if (record == null) {
            return Outcome.NO_CASE;
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("scene", scene);
        facts.put("officer", name(level.getServer(), collector));
        if (subject != null) {
            facts.put("subject", subject.getDisplayName().getString());
        }
        facts.put("at", at.getX() + ", " + at.getY() + ", " + at.getZ());
        String reference = scene + ":" + (subject == null ? "none" : subject.getUUID()) + ":" + level.getGameTime();
        return add(level.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(),
                EvidenceAttachment.Kind.SCENE, NATIVE, reference, collector, level.getGameTime(),
                level.dimension().location(), at, true, subject == null ? null : subject.getUUID(), facts));
    }

    /**
     * A photograph whose capture the server verified (the Exposure adapter): the photographer, and a subject the
     * server itself confirmed was in range, in line of sight and in front of the camera, shortly after the act.
     */
    public static Outcome attachVerifiedCapture(ServerLevel level, UUID caseId, String reference, UUID photographer,
                                                Entity subject, BlockPos at, Map<String, String> facts) {
        if (level == null || caseId == null) {
            return Outcome.NO_CASE;
        }
        CrimeRecord record = record(level.getServer(), caseId);
        if (record == null) {
            return Outcome.NO_CASE;
        }
        return add(level.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(),
                EvidenceAttachment.Kind.PHOTOGRAPH, "exposure", reference, photographer, level.getGameTime(),
                level.dimension().location(), at, true, subject.getUUID(), facts));
    }

    // --- claims ---------------------------------------------------------------------------------------------------

    /** A free-text note: an unverified claim, kept and shown as one. */
    public static Outcome attachNote(ServerPlayer author, CrimeRecord record, String text) {
        String note = text == null ? "" : EvidenceAttachment.clip(text, MAX_NOTE);
        if (note.isEmpty()) {
            return Outcome.EMPTY;
        }
        if (!access(author, record).attaches()) {
            return Outcome.NOT_PERMITTED;
        }
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("author", author.getGameProfile().getName());
        facts.put("text", note);
        String reference = author.getUUID() + ":" + Integer.toHexString(note.toLowerCase(Locale.ROOT).hashCode());
        return add(author.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(),
                EvidenceAttachment.Kind.NOTE, NATIVE, reference, author.getUUID(), author.serverLevel().getGameTime(),
                author.level().dimension().location(), author.blockPosition(), false, null, facts));
    }

    /**
     * A description of the held item. The item stays with the player; what is attached is what it is and what it
     * says, as a claim. A photograph is identified by its frame, so a copy of a photograph already on the case is a
     * duplicate; any other item by its contents, so splitting a stack is too.
     */
    public static Outcome attachHeldItem(ServerPlayer submitter, CrimeRecord record) {
        ItemStack stack = submitter.getMainHandItem();
        if (stack.isEmpty()) {
            return Outcome.NOTHING_HELD;
        }
        if (!access(submitter, record).attaches()) {
            return Outcome.NOT_PERMITTED;
        }
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String itemId = item == null ? "unknown" : item.toString();
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("submitted_by", submitter.getGameProfile().getName());
        facts.put("item", stack.getHoverName().getString());
        facts.put("item_id", itemId);
        String photo = photographReference(stack);
        EvidenceAttachment.Kind kind = photo != null ? EvidenceAttachment.Kind.PHOTOGRAPH : EvidenceAttachment.Kind.ITEM;
        String reference;
        String provider;
        if (photo != null) {
            reference = photo;
            provider = "exposure";
            CompoundTag tag = stack.getTag();
            if (tag != null && !tag.getString("Photographer").isEmpty()) {
                facts.put("photographer_claimed", tag.getString("Photographer"));
            }
            facts.put("content", "not verified");
        } else {
            CompoundTag tag = stack.getTag();
            String contents = itemId + (tag == null ? "" : tag.toString());
            reference = itemId + "#" + UUID.nameUUIDFromBytes(contents.getBytes(StandardCharsets.UTF_8));
            provider = item == null ? NATIVE : item.getNamespace();
        }
        return add(submitter.getServer(), new EvidenceAttachment(UUID.randomUUID(), record.id(), kind, provider,
                reference, submitter.getUUID(), submitter.serverLevel().getGameTime(),
                submitter.level().dimension().location(), submitter.blockPosition(), false, null, facts));
    }

    /**
     * The reference an Exposure photograph is identified by, from its own frame tag, or null for anything else. The
     * same reference the capture adapter records, so a print of a verified capture is a duplicate of it.
     */
    @Nullable
    public static String photographReference(ItemStack stack) {
        ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
        CompoundTag tag = stack.getTag();
        if (item == null || !"exposure".equals(item.getNamespace()) || tag == null) {
            return null;
        }
        return frameReference(tag);
    }

    /** {@code frame:<photographer>/<frame id>}, from a frame tag; null when either is missing. */
    @Nullable
    public static String frameReference(CompoundTag frame) {
        String id = frame.getString("Id");
        if (id.isEmpty() || !frame.hasUUID("PhotographerId")) {
            return null;
        }
        return "frame:" + frame.getUUID("PhotographerId") + "/" + EvidenceAttachment.clip(id, 48);
    }

    // --- access ---------------------------------------------------------------------------------------------------

    /**
     * Who may see and add to a case: an operator; an on-duty officer of the village the case belongs to; the victim.
     * The offender never may, and nobody else.
     */
    public static Access access(@Nullable ServerPlayer player, @Nullable CrimeRecord record) {
        if (player == null || record == null) {
            return Access.NONE;
        }
        if (player.hasPermissions(2)) {
            return Access.OPERATOR;
        }
        if (player.getUUID().equals(record.offender())) {
            return Access.NONE;
        }
        GuardCommission commission = GuardService.onDuty(player);
        Optional<CrimeCommunityKey> community = record.communityKey();
        if (commission != null && community.isPresent() && community.get().villageId() == commission.villageId()
                && community.get().dimension().equals(commission.dimension())) {
            return Access.OFFICER;
        }
        if (player.getUUID().equals(record.victim())) {
            return Access.VICTIM;
        }
        for (dev.otectus.mcacrime.memory.CrimeReport report : CrimeWorldData.get(player.getServer())
                .reportsForIncident(record.id())) {
            if (player.getUUID().equals(report.reporterId())) {
                return Access.REPORTER;
            }
        }
        return Access.NONE;
    }

    /** The cases this player may see, newest first, bounded. */
    public static List<CrimeRecord> casesFor(ServerPlayer player, int limit) {
        CrimeWorldData data = CrimeWorldData.get(player.getServer());
        return data.recordsMatching(record -> access(player, record) != Access.NONE, limit);
    }

    /** A case by id prefix (at least six characters), among the cases this player may see; empty when ambiguous. */
    public static Optional<CrimeRecord> resolve(ServerPlayer player, String prefix) {
        String wanted = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        if (wanted.length() < 6) {
            return Optional.empty();
        }
        CrimeWorldData data = CrimeWorldData.get(player.getServer());
        List<CrimeRecord> found = data.recordsMatching(record -> record.id().toString().startsWith(wanted)
                && access(player, record) != Access.NONE, 2);
        return found.size() == 1 ? Optional.of(found.get(0)) : Optional.empty();
    }

    // --- presentation ---------------------------------------------------------------------------------------------

    /**
     * One case's attachments as chat lines. An operator or officer sees everything; a victim sees what they
     * submitted themselves and how much else there is, but not who witnessed what.
     */
    public static List<Component> caseLines(ServerPlayer viewer, CrimeRecord record) {
        Access access = access(viewer, record);
        List<Component> lines = new ArrayList<>();
        if (access == Access.NONE) {
            lines.add(Component.translatable("mcacrime.evidence.outcome.not_permitted", shortId(record.id())));
            return lines;
        }
        List<EvidenceAttachment> all = store(viewer.getServer()).forCase(record.id());
        lines.add(Component.translatable("mcacrime.evidence.case.header", shortId(record.id()),
                record.type().getPath(), all.size()).withStyle(ChatFormatting.GOLD));
        int hidden = 0;
        for (EvidenceAttachment attachment : all) {
            if (!access.viewsAll() && !viewer.getUUID().equals(attachment.collector())) {
                hidden++;
                continue;
            }
            lines.add(Component.translatable("mcacrime.evidence.line",
                    Component.translatable("mcacrime.evidence.kind." + attachment.kind().id()),
                    Component.translatable(attachment.admissible() ? "mcacrime.evidence.admissible"
                            : "mcacrime.evidence.claim").withStyle(attachment.admissible()
                            ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                    describe(attachment)));
        }
        if (hidden > 0) {
            lines.add(Component.translatable("mcacrime.evidence.case.hidden", hidden).withStyle(ChatFormatting.GRAY));
        }
        if (all.isEmpty()) {
            lines.add(Component.translatable("mcacrime.evidence.case.empty").withStyle(ChatFormatting.GRAY));
        }
        return lines;
    }

    static String describe(EvidenceAttachment attachment) {
        StringBuilder out = new StringBuilder();
        attachment.facts().forEach((key, value) -> {
            if (out.length() > 0) {
                out.append("; ");
            }
            out.append(key.replace('_', ' ')).append(": ").append(value);
        });
        return out.toString();
    }

    public static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    // --- retention --------------------------------------------------------------------------------------------------

    /**
     * Removes attachments whose case is gone, or settled and older than the retention period. Never changes a case:
     * a settled case's disposition does not depend on what is attached to it.
     */
    public static int prune(MinecraftServer server) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return 0;
        }
        return pruneData(CrimeWorldData.get(server), server.overworld().getGameTime(), retentionDays() * 24_000L);
    }

    /** Pure SavedData-level pruning helper preserving UNRESOLVED and ESCAPED cases (DEF-07). */
    public static int pruneData(CrimeWorldData data, long now, long retentionTicks) {
        if (data == null || !ServerMutationGate.allows(data)) {
            return 0;
        }
        return data.store(EvidenceStore.class).prune(attachment -> {
            Optional<CrimeRecord> record = data.recordById(attachment.caseId());
            boolean settled = record.isEmpty() || !record.get().actionable();
            return settled && now - attachment.createdAt() > retentionTicks;
        });
    }

    // --- plumbing ---------------------------------------------------------------------------------------------------

    private static Outcome add(MinecraftServer server, EvidenceAttachment attachment) {
        if (!enabled()) {
            return Outcome.DISABLED;
        }
        if (server == null || !ServerMutationGate.allows(server)) {
            return Outcome.READ_ONLY;
        }
        EvidenceStore.Added added = store(server).add(attachment, maxPerCase(), maxTotal());
        if (added == EvidenceStore.Added.ADDED) {
            CrimeWorldData data = CrimeWorldData.get(server);
            CrimeRecord record = data.recordById(attachment.caseId()).orElse(null);
            if (record != null && !record.actionable()) {
                dev.otectus.mcacrime.ledger.CaseManagementStore cases =
                        data.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class);
                dev.otectus.mcacrime.ledger.CaseMetadata meta = cases.metadata(record.id());
                if (meta != null && !meta.postClosureEvidenceFlag()) {
                    cases.putMetadata(meta.withPostClosureEvidence(true));
                }
            }
        }
        return Outcome.of(added);
    }

    public static EvidenceStore store(MinecraftServer server) {
        return CrimeWorldData.get(server).store(EvidenceStore.class);
    }

    @Nullable
    private static CrimeRecord record(MinecraftServer server, UUID id) {
        return server == null || id == null ? null : CrimeWorldData.get(server).recordById(id).orElse(null);
    }

    /** A display name for a player or a loaded entity; never a raw UUID beyond its first eight characters. */
    static String name(MinecraftServer server, @Nullable UUID id) {
        if (id == null) {
            return "unknown";
        }
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return player.getGameProfile().getName();
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity.getDisplayName().getString();
            }
        }
        if (server.getProfileCache() != null) {
            var profile = server.getProfileCache().get(id);
            if (profile.isPresent()) {
                return profile.get().getName();
            }
        }
        return shortId(id);
    }

    /** The incident position recorded on a case, or null. */
    @Nullable
    public static BlockPos incidentPosition(CrimeRecord record) {
        String raw = record.context().get(CrimeContext.INCIDENT_POSITION);
        if (raw == null) {
            return null;
        }
        String[] parts = raw.split(",");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new BlockPos(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    public static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.evidenceEnabled.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    static int maxPerCase() {
        try {
            return McaCrimeConfig.COMMON.evidenceMaxPerCase.get();
        } catch (IllegalStateException notLoaded) {
            return 16;
        }
    }

    static int maxTotal() {
        try {
            return McaCrimeConfig.COMMON.evidenceMaxTotal.get();
        } catch (IllegalStateException notLoaded) {
            return 2048;
        }
    }

    static long retentionDays() {
        try {
            return McaCrimeConfig.COMMON.evidenceRetentionDays.get();
        } catch (IllegalStateException notLoaded) {
            return 60L;
        }
    }
}
