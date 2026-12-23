package dev.otectus.mcacrime.state.world;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.civic.ServiceContract;
import dev.otectus.mcacrime.detention.DetentionRecord;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.tether.TetherRecord;
import dev.otectus.mcacrime.economy.account.TransactionReceipt;
import dev.otectus.mcacrime.economy.account.ReconciliationDecision;
import dev.otectus.mcacrime.economy.fence.FenceStockRecord;
import dev.otectus.mcacrime.facility.CellReservation;
import dev.otectus.mcacrime.facility.FacilityAssignment;
import dev.otectus.mcacrime.facility.FacilityRole;
import dev.otectus.mcacrime.property.PropertyPolicy;
import dev.otectus.mcacrime.property.PropertyReceipt;
import dev.otectus.mcacrime.property.PropertyScope;
import dev.otectus.mcacrime.integration.CrimeIntegrationOperation;
import dev.otectus.mcacrime.integration.DedupeEntry;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.memory.CrimeObservation;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.memory.ReportState;
import dev.otectus.mcacrime.memory.VillagerCrimeProfile;
import dev.otectus.mcacrime.ransom.RansomState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The single world-level store for cross-player / world-scoped crime data (spec §2.2–§2.5). Pinned to
 * the overworld's {@code DimensionDataStorage} so one store holds everything regardless of where
 * players currently are, and persists to {@code <world>/data/mcacrime.dat} on autosave/shutdown — the
 * same mechanism MCA's own village/family data uses, so its lifetime matches data the player already
 * trusts. {@link #setDirty()} is called after every mutation.
 *
 * <h2>Three compatibility mechanisms, doing three different jobs</h2>
 *
 * <ul>
 *   <li><b>{@code schema}</b> — backward compatibility. An older file is stepped up in memory by
 *       {@link CrimeDataMigrations} before anything is parsed. A missing key reads as 0, so every
 *       pre-existing world migrates with no special case.</li>
 *   <li><b>{@code reserved}</b> — forward compatibility. A tag this build does not recognise (the
 *       {@code bounties} slot, or a {@code custody} shape written by a newer jar) is kept verbatim
 *       and re-emitted untouched, so downgrading does not destroy data.</li>
 *   <li><b>Skip-malformed</b> — one bad entry is dropped, never the whole store. A single corrupt
 *       ledger row must not cost a player their entire criminal history.</li>
 * </ul>
 *
 * <p>The ledger is a {@code LinkedHashMap} keyed by record id but still serialises as the same
 * {@code ListTag} in the same insertion order, so the on-disk form is unchanged while lookup and
 * replace stop being linear scans.
 */
public final class CrimeWorldData extends SavedData {

    public static final String DATA_NAME = "mcacrime";

    /** NBT keys reserved for later-phase structures; preserved verbatim across save/load. */
    private static final String[] RESERVED_KEYS = {"bounties", "archives"};

    /** Where a whole from-the-future store is parked rather than parsed. */
    private static final String FUTURE_KEY = "__future";

    /** Global ceiling on pending integration work, so a permanently broken bridge cannot grow forever. */
    private static final int MAX_PENDING_OPERATIONS = 2000;
    /** Ceiling on retained dead letters. */
    private static final int MAX_DEAD_LETTERS = 200;
    /** Ceiling on remembered dedupe keys per player. */
    private static final int MAX_DEDUPE_PER_PLAYER = 64;
    /**
     * Pending observations one NPC may be carrying at once (spec §11.1). Eight is not an arbitrary
     * round number: it is the point past which a villager is no longer a witness to anything in
     * particular, and letting the list grow would turn one busy village into an unbounded per-entity
     * store that has to be walked every time anybody looks at them.
     */
    private static final int MAX_PENDING_OBSERVATIONS_PER_OBSERVER = 8;
    /** Player accounts are selected in a bounded UI and retain more history without enlarging NPC AI memory. */
    private static final int MAX_PENDING_PLAYER_OBSERVATIONS = 32;
    /** Global ceiling on stored observations, oldest-resolved-first evicted. */
    private static final int MAX_OBSERVATIONS = 4096;
    /** Global ceiling on stored reports. */
    private static final int MAX_REPORTS = 2048;
    /** Ceilings on the 0.5.1 collections. A malformed or hostile file must not allocate without bound. */
    private static final int MAX_CRIMINAL_VILLAGERS = 4096;
    /** Ceiling on the 0.7.0 accomplice table, sized like the criminal one it mirrors. */
    private static final int MAX_ACCOMPLICES = 4096;
    private static final int MAX_STOLEN_GOODS = 4096;
    private static final int MAX_WARRANTS = 4096;
    private static final int MAX_BOUNTY_CLAIMS = 8192;
    private static final int MAX_BOUNTY_CONTRACTS = 1024;
    private static final int MAX_FENCE_RESTOCK_DAYS = 4096;
    private static final int MAX_FENCE_STOCK = 4096;
    /** Ceilings on the 0.6.0 collections. */
    private static final int MAX_CUSTODY = 4096;
    private static final int MAX_HOLDING_CELLS = 1024;
    private static final int MAX_TRANSACTIONS = 4096;
    private static final int MAX_PROPERTY_ESCROW = 4096;
    private static final int MAX_RECONCILIATION_DECISIONS = 4096;
    /**
     * Ceilings on the 0.7.5 (schema 15) physical-restraint collections.
     *
     * <p>Sized like {@code MAX_CUSTODY} and {@code MAX_STOLEN_GOODS}: one row per restrained subject,
     * per hold, per occupied device, per lock and per named subject. Locks get the larger ceiling
     * because a lock outlives the prisoner who was behind it -- a settlement accumulates doors.
     */
    private static final int MAX_PHYSICAL_RESTRAINTS = 4096;
    private static final int MAX_TETHERS = 4096;
    private static final int MAX_DETENTIONS = 1024;
    private static final int MAX_LOCKS = 8192;
    /** One row per capital sentence ever handed down. Custodial sentences write no row at all. */
    private static final int MAX_SENTENCE_KINDS = 4096;
    /** One immutable eligibility decision per sentence, including custodial decisions. */
    private static final int MAX_SENTENCE_DECISIONS = 4096;
    /** Rows kept in one archive section. Bounded: the archive is written by migration, not gameplay. */
    private static final int MAX_ARCHIVE_ENTRIES = 4096;
    private final Map<UUID, ReconciliationDecision> reconciliationDecisions = new LinkedHashMap<>();
    /**
     * How many unreadable rows are kept for an operator to look at. Small on purpose: quarantine is a
     * diagnostic, not a second copy of the store, and a systematically corrupt file would otherwise
     * make the save file grow every time it was loaded.
     */
    private static final int MAX_FACILITIES = 512;
    private static final int MAX_CELL_RESERVATIONS = 512;
    /**
     * How many property policies and loss receipts one world may hold (0.7.4, schema 14).
     *
     * <p>512 each, refusing the insert rather than evicting. A property table that quietly dropped its
     * oldest entry would unprotect a village's granary without telling anybody, and a receipt table
     * that did would erase the only record of a loss somebody is still owed restitution for.
     */
    private static final int MAX_PROPERTY_POLICIES = 512;
    private static final int MAX_PROPERTY_RECEIPTS = 512;
    /**
     * How many civic service contracts one world may hold (0.7.4, schema 14).
     *
     * <p>512, refusing the insert rather than evicting, for the same reason the property tables do: a
     * contract is an obligation somebody accepted instead of paying a fine, and dropping the oldest
     * one would quietly forgive a case while leaving the offender believing they still owed the work.
     */
    private static final int MAX_SERVICE_CONTRACTS = 512;
    /** Royal decrees (0.7.8): open ones plus the recently ended, kept for the cooldown and history. */
    private static final int MAX_DECREES = 1024;
    /** How long an ended decree is kept: thirty in-game days, the transaction receipts' window. */
    private static final long DECREE_RETENTION_TICKS = 30L * 24000L;
    private static final int MAX_QUARANTINE = 256;
    /** Global ceiling on stored crime ledger records; oldest archived/terminal rows evict first. */
    private static final int MAX_LEDGER_RECORDS = 4096;
    /** Ticks in a Minecraft day, the unit terminal-receipt retention is expressed in. */
    private static final long TICKS_PER_DAY = 24000L;
    /** How long a finished receipt is kept before the maintenance sweep forgets it. */
    private static final long TRANSACTION_RETENTION_DAYS = 30L;

    /** community -> (playerUuid -> standing delta). LinkedHashMap for stable save ordering. */
    private final Map<CrimeCommunityKey, Map<UUID, Integer>> villageReputation = new LinkedHashMap<>();
    /** The crime ledger (§2.2), keyed by record id; iteration order is append order. */
    private final Map<UUID, CrimeRecord> ledger = new LinkedHashMap<>();
    /** offender -> record ids, rebuilt on load. Not serialised: it is derivable from the ledger. */
    private final Map<UUID, List<UUID>> byOffender = new LinkedHashMap<>();
    /** sentenceId -> caseIds, rebuilt on load. Derived from {@code ledger}. */
    private final Map<UUID, List<UUID>> casesBySentenceId = new LinkedHashMap<>();
    /** scopeKey -> active caseIds, rebuilt on load. Derived from {@code ledger}. */
    private final Map<String, List<UUID>> activeCaseIdsByScope = new LinkedHashMap<>();
    /** Assigned jail anchors (§7.4 command-based assignment). */
    private final List<JailAnchor> jailAnchors = new ArrayList<>();
    /** Cells this mod built, by prisoner. A player can only be held in one place at a time. */
    private final Map<UUID, HoldingCell> holdingCells = new LinkedHashMap<>();
    /** The custody table (§2.3): captive UUID -> record. LinkedHashMap for stable save ordering. */
    private final Map<UUID, CustodyRecord> custody = new LinkedHashMap<>();
    /** Active ransom demands (§8.5), keyed by victim UUID (one open demand per victim). */
    private final Map<UUID, RansomState> ransoms = new LinkedHashMap<>();
    /** Ransom anti-farm stamps: key ("victim:uuid" / "payer:uuid" / "village:id") -> last demand game-time. */
    private final Map<String, Long> ransomCooldowns = new LinkedHashMap<>();
    /** Villager purse, recovery, and offender memory, independent of chunk loading. */
    private final Map<UUID, VillagerCrimeProfile> villagerProfiles = new LinkedHashMap<>();
    /** Who saw what (§12.1), keyed by observation id; insertion order is observation order. */
    private final Map<UUID, CrimeObservation> observations = new LinkedHashMap<>();
    /** observer -> observation ids. Rebuilt on load; derivable, so never serialised. */
    private final Map<UUID, List<UUID>> observationsByObserver = new LinkedHashMap<>();
    /** Filed reports (§12.3), keyed by report id. */
    private final Map<UUID, CrimeReport> reports = new LinkedHashMap<>();
    /** suspect -> report ids. Rebuilt on load. */
    private final Map<UUID, List<UUID>> reportsBySuspect = new LinkedHashMap<>();
    /** incidentId -> report ids. Rebuilt on load. */
    private final Map<UUID, List<UUID>> reportsByIncident = new LinkedHashMap<>();
    /** Day-window counters used by profitable hostile actions. */
    private final Map<String, Long> actionCounters = new LinkedHashMap<>();
    /** Finite village authority balances, keyed by dimension-aware community. */
    private final Map<String, Long> villageTreasuries = new LinkedHashMap<>();
    /** Tracked NPC captor ransom escrow balances, keyed by captor villager UUID (0.9.7). */
    private final Map<UUID, Long> npcRansomEscrow = new LinkedHashMap<>();
    /** Completed economic transaction ids; bounds replay in the persisted world. */
    private final Set<UUID> transactionReceipts = new LinkedHashSet<>();
    /** Pending cross-mod writes, keyed by operation id. */
    private final Map<UUID, CrimeIntegrationOperation> outbox = new LinkedHashMap<>();
    /** Operations given up on, kept bounded for an operator to inspect. */
    private final List<CrimeIntegrationOperation> deadLetters = new ArrayList<>();
    /** player -> (dedupe key -> remembered outcome). */
    private final Map<UUID, Map<String, DedupeEntry>> dedupe = new LinkedHashMap<>();
    /** Criminal occupations (§"criminal jobs"), keyed by villager. Authoritative over MCA's profession. */
    private final Map<UUID, CriminalVillagerRecord> criminalVillagers = new LinkedHashMap<>();
    private final Map<UUID, AccompliceRecord> accomplices = new LinkedHashMap<>();
    /** Stolen goods awaiting recovery, keyed by transaction id. */
    private final Map<UUID, StolenGoodsRecord> stolenGoods = new LinkedHashMap<>();
    /** thief -> transaction ids. Rebuilt on load; derivable, so never serialised. */
    private final Map<UUID, List<UUID>> stolenByThief = new LinkedHashMap<>();
    /** Open and recently-closed warrants, keyed by offender. One warrant per offender at a time. */
    private final Map<UUID, Warrant> warrants = new LinkedHashMap<>();
    /** Paid bounties, keyed by {@code target/warrantId/revision}. Append-only within the retention window. */
    private final Map<String, BountyClaimRecord> bountyClaims = new LinkedHashMap<>();
    /** Posted contracts, keyed by contract id. Survives the quest mod being uninstalled. */
    private final Map<UUID, BountyContractRecord> bountyContracts = new LinkedHashMap<>();
    /** fence -> the day its stock was last rolled. */
    private final Map<UUID, Long> fenceRestockDay = new LinkedHashMap<>();
    /** fence -> how much of its current stocking it has already sold (0.6.0). */
    private final Map<UUID, FenceStockRecord> fenceStock = new LinkedHashMap<>();
    /** Tables that have already said they are full. One line per table per session, not per refusal. */
    private final Set<String> capacityReported = new LinkedHashSet<>();
    private final Set<UUID> reservedThefts = new LinkedHashSet<>();
    /** Money that moved, and how far it got (0.6.0, spec §4.5). Keyed by transaction id. */
    private final Map<UUID, TransactionReceipt> transactions = new LinkedHashMap<>();
    /** Property owed to a player who could not take delivery of it (0.6.0). Keyed by lot id. */
    private final Map<UUID, PropertyLot> propertyEscrow = new LinkedHashMap<>();
    /**
     * Cells whose blocks were not all put back, keyed by prisoner (0.6.0).
     *
     * <p>Each entry is the original cell narrowed to the positions still standing, so the retry needs
     * nothing but the entry itself. A cell only lands here when demolition ran and part of it was out
     * of reach — an unloaded chunk, almost always — and it leaves again the moment a retry restores
     * the rest.
     */
    private final Map<HoldingCell.RestorationKey, HoldingCell> pendingCellRestorations = new LinkedHashMap<>();
    /**
     * Civic facilities an operator has assigned, keyed by assignment id (0.7.3, schema 13).
     *
     * <p>Persisted rather than derived because it is a decision somebody made, not a reading: the
     * building it points at can be re-read every session, but "this is the village's jail" cannot be
     * inferred from anything in the world.
     */
    private final Map<UUID, FacilityAssignment> facilities = new LinkedHashMap<>();
    /**
     * Live cell reservations, keyed by their token (0.7.3, schema 13).
     *
     * <p>Persisted, and deliberately so: an escort that is walking across a village when the server
     * stops still has a cell held for it, and a memory-only reservation would hand that cell to the
     * next arrest on restart while the original prisoner was still on their way to it. Every entry
     * carries a deadline, so the worst a lost escort can cost is one lease.
     */
    private final Map<UUID, CellReservation> cellReservations = new LinkedHashMap<>();
    /**
     * Explicit property policies, keyed by policy id (0.7.4, schema 14).
     *
     * <p>Persisted because ownership is a claim somebody made, never a reading of the world: §10.1 is
     * explicit that a recognised building does not create ownership and that an existing container
     * stays unclaimed until it is claimed. Nothing here can be re-derived at load.
     */
    private final Map<UUID, PropertyPolicy> propertyPolicies = new LinkedHashMap<>();
    /**
     * Container policies by dimension and position, rebuilt from {@link #propertyPolicies}.
     *
     * <p>Derived, never saved. It exists because the settlement storage hook asks "is this block
     * protected" inside another mod's per-search method, where walking 512 policies would be a cost
     * every worker pays on every sourcing scan. Building-scope policies are deliberately absent from
     * it: answering those needs the settlement mod, which that hot path cannot afford to ask.
     */
    private final Map<String, UUID> propertyByContainer = new LinkedHashMap<>();
    /**
     * Property loss receipts, keyed by transfer id (0.7.4, schema 14).
     *
     * <p>The transfer id is the idempotency key, which is the whole point of persisting them: §10.2
     * requires a crash or a reconnect mid-transfer to retain uncertainty rather than repeat a debit,
     * and §10.6 requires a returned lot to settle exactly once.
     */
    private final Map<UUID, PropertyReceipt> propertyReceipts = new LinkedHashMap<>();
    /**
     * Civic service contracts, keyed by contract id (0.7.4, schema 14).
     *
     * <p>Persisted because reference §12.1 point 7 asks for "task regeneration after reconnect" to be
     * prevented, and the only way to prevent it is for the obligation to survive the reconnect. A
     * contract also records that a fine was <em>not</em> paid because work was done instead, which is
     * a fact about a case's history and cannot be re-derived from anything else in the store.
     */
    private final Map<UUID, ServiceContract> serviceContracts = new LinkedHashMap<>();
    /**
     * The 0.8.0 review's persisted subsystems (schema 19), each a self-contained, bounded store hosted here: it
     * is written only while this store may be written, and marks it dirty itself.
     */
    private final dev.otectus.mcacrime.facility.PermanentJailStore permanentJailStore =
            new dev.otectus.mcacrime.facility.PermanentJailStore(() -> !frozen(), this::setDirty);

    /** Staff, local rules, bail and the change history of each jail (1.0.1). */
    private final dev.otectus.mcacrime.facility.PrisonRecords prisonRecords =
            new dev.otectus.mcacrime.facility.PrisonRecords(() -> !frozen(), this::setDirty);

    private final dev.otectus.mcacrime.guard.GuardStore guardStore =
            new dev.otectus.mcacrime.guard.GuardStore(() -> !frozen(), this::setDirty);

    private final dev.otectus.mcacrime.npccrime.NpcCrimeStore npcCrimeStore =
            new dev.otectus.mcacrime.npccrime.NpcCrimeStore(() -> !frozen(), this::setDirty);
    /** Case attachments (0.8.0 review I1). */
    private final dev.otectus.mcacrime.evidence.EvidenceStore evidenceStore =
            new dev.otectus.mcacrime.evidence.EvidenceStore(() -> !frozen(), this::setDirty);
    /** Case metadata, audits, offline reconciliations and sentence shares (0.9.7). */
    private final dev.otectus.mcacrime.ledger.CaseManagementStore caseManagementStore =
            new dev.otectus.mcacrime.ledger.CaseManagementStore(() -> !frozen(), this::setDirty);
    /** Elite bounty-guard pursuit, pre-intake rescue escorts and cooldowns (1.0.1). */
    private final dev.otectus.mcacrime.bounty.pursuit.BountyPursuitStore bountyPursuitStore =
            new dev.otectus.mcacrime.bounty.pursuit.BountyPursuitStore(() -> !frozen(), this::setDirty);

    /** How old a world may be when MCA: Crime first sees it and still count as new: one in-game day. */
    public static final long NEW_WORLD_TICKS = 24_000L;

    /** External fiscal warrants' receipt outbox, consumer cursors and pending releases (0.8.2). */
    private final dev.otectus.mcacrime.decree.ExternalWarrantLedger externalWarrants =
            new dev.otectus.mcacrime.decree.ExternalWarrantLedger(this::setDirty, () -> !frozen());

    public dev.otectus.mcacrime.decree.ExternalWarrantLedger externalWarrants() {
        return externalWarrants;
    }

    /** Royal decrees by id (0.7.8, schema 17). Never a crime record: see {@code decree/Decree}. */
    private final Map<UUID, dev.otectus.mcacrime.decree.Decree> decrees = new LinkedHashMap<>();
    // --- 0.7.5 (schema 15): the physical-restraint half of the model (§1.5) -----------------------

    /**
     * What is physically on each subject, keyed by subject UUID, for players and villagers alike.
     *
     * <p>Here rather than on an attachment because exactly one durable owner per fact is the rule
     * (§3.2): MCA villagers are not ours and may be unloaded or despawned by MCA, world data survives
     * that, and a player attachment would be player-only and {@code copyOnDeath()} -- which would
     * duplicate every restraint the player was wearing.
     */
    private final Map<UUID, PhysicalRestraintState> physicalRestraints = new LinkedHashMap<>();
    /** Every physical hold, keyed by tether id: escorts, chains, anchors and migrated legacy holds. */
    private final Map<UUID, TetherRecord> tethers = new LinkedHashMap<>();
    /** Device occupancy, keyed by detention id. The block entity keeps only enough to draw itself. */
    private final Map<UUID, DetentionRecord> detentions = new LinkedHashMap<>();
    /** Lock identities, keyed by lock id. A block or padlock stores the id and nothing else (§3.7). */
    private final Map<UUID, LockRecord> locks = new LinkedHashMap<>();
    /**
     * What each sentence <em>is</em>, keyed by sentence id (0.7.5 §3.19).
     *
     * <p>Beside the binding rather than on it, because a sentence binding is a field on each charged
     * {@code CrimeRecord} and the kind belongs to the sentence as a whole -- one answer, not one per
     * case. Absent means {@link dev.otectus.mcacrime.ledger.SentenceKind#CUSTODIAL}, which is what
     * every sentence in a world written before this release was.
     */
    private final Map<UUID, dev.otectus.mcacrime.ledger.SentenceKind> sentenceKinds =
            new LinkedHashMap<>();
    /** Immutable first-bind decisions; custodial results are retained to block replay upgrades. */
    private final Map<UUID, dev.otectus.mcacrime.ledger.CapitalPolicy.Decision> sentenceDecisions =
            new LinkedHashMap<>();
    /**
     * The schema whose one-time reconciliation has already run against this store.
     *
     * <p>Separate from {@code schema} because the two answer different questions: the schema says what
     * shape the file is in, this says whether the impure first-load pass that reads old custody rows
     * and writes physical gear has happened. Without it that pass would run on every load, and the
     * failure mode is the one §3.18 names -- a free extra pair of cuffs every login.
     */
    private int reconciledSchema;

    /**
     * True once {@link #reconcilePhysicalState} has been attempted in this session.
     *
     * <p>Transient and never saved: the durable answer is {@code reconciledSchema}, and a flag that
     * survived a reload would be a second source of truth for the same fact.
     */
    private transient boolean reconciliationAttempted;

    private transient boolean legacyStolenGoodsCustody;

    /**
     * Rows that could not be read, kept verbatim beside the reason (0.6.0).
     *
     * <p>"Skip the malformed entry" was always half a policy: it kept the store loadable and threw the
     * evidence away, so a player whose case vanished had nothing to appeal to and nobody could tell a
     * corrupt file from a bug in the loader. The row is now written back out untouched.
     */
    private final List<CompoundTag> quarantine = new ArrayList<>();
    /** Quarantine rows dropped because the list was full. Reported once per load. */
    private int quarantineDropped;
    /** Verbatim copy of any reserved later-phase tags found on disk, re-emitted untouched on save. */
    private final CompoundTag reserved = new CompoundTag();
    private dev.otectus.mcacrime.news.CrimeNewsData news = new dev.otectus.mcacrime.news.CrimeNewsData();
    public dev.otectus.mcacrime.news.CrimeNewsData news() { return news; }


    /** True when the file came from a newer jar and nothing was parsed. */
    private boolean fromTheFuture;

    /**
     * True when reading the file threw and what is in memory is not what is on disk.
     *
     * <p>Treated exactly like a from-the-future store, because the consequence is the same: saving
     * would replace a file whose contents this build failed to understand with a partial reading of
     * it. The difference is only in what to tell the operator.
     */
    private boolean loadFailed;

    /** The 1.21.1 constructor/deserialiser pair the data storage builds this store from. */
    public static final SavedData.Factory<CrimeWorldData> FACTORY =
            new SavedData.Factory<>(CrimeWorldData::new, CrimeWorldData::load);

    public CrimeWorldData() {
    }

    /**
     * This server's crime store, loading it on first use.
     *
     * <p>The schema 15 reconciliation runs here, and only here. {@link #load} is pure tag work with no
     * clock and no server, while this is the first moment the store exists <em>and</em> a game time is
     * available to stamp on converted gear; {@code computeIfAbsent} means the load happens exactly
     * once per session, and the {@code reconciledSchema} marker means the conversion happens exactly
     * once per store ever. The marker test is one integer comparison, which is what makes it safe on
     * a call this hot.
     *
     * <p>{@code RestraintMigrationReconciler} refuses a frozen store itself, so a world from a newer
     * jar is carried through untouched here as everywhere else.
     */
    public static CrimeWorldData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        CrimeWorldData data = overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
        data.reconcilePhysicalState(overworld.getGameTime());
        data.reconcileStolenGoodsCustody(server);
        if (!data.permanentJailStore.initialised()) {
            // Once per world: a world MCA: Crime first meets when it is already old keeps the legacy jail
            // behaviour; a new one prefers permanent village jails (0.8.0 review E2).
            data.permanentJailStore.initialiseFor(overworld.getGameTime(), NEW_WORLD_TICKS);
        }
        return data;
    }


    /** Every observation, read-only and in insertion order: for bounded scans that stop early. */
    public Collection<CrimeObservation> observationsView() {
        return java.util.Collections.unmodifiableCollection(observations.values());
    }

    /**
     * One of the 0.8.0 review's stores, by type: {@code PermanentJailStore} (permanent jails, slot occupancy, jail
     * provisioning policy), {@code GuardStore} (guard commissions, tasks, rewards), {@code NpcCrimeStore} (serious
     * NPC crime) and {@code EvidenceStore} (case attachments). Keyed by class rather than one accessor each so that
     * no exported signature of this class names a type outside the sibling API jar's read model.
     *
     * @throws IllegalArgumentException for a type this store does not host
     */
    public <T> T store(Class<T> type) {
        for (Object store : reviewStores()) {
            if (type.isInstance(store)) {
                return type.cast(store);
            }
        }
        throw new IllegalArgumentException("CrimeWorldData hosts no store of type " + type.getName());
    }

    private List<Object> reviewStores() {
        return List.of(permanentJailStore, prisonRecords, guardStore, npcCrimeStore, evidenceStore,
                caseManagementStore, bountyPursuitStore);
    }

    private void reconcileStolenGoodsCustody(MinecraftServer server) {
        if (!legacyStolenGoodsCustody || !ServerMutationGate.allows(this)) return;
        legacyStolenGoodsCustody = false; // retry after reload on I/O failure, not on every world-data read
        // Include offline players: absence from the loaded entity list is not evidence of an NPC.
        Set<UUID> players = new java.util.HashSet<>();
        server.getPlayerList().getPlayers().forEach(player -> players.add(player.getUUID()));
        java.nio.file.Path directory = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
        try {
            if (!java.nio.file.Files.notExists(directory)) {
                try (var files = java.nio.file.Files.list(directory)) {
                    files.forEach(path -> {
                        String name = path.getFileName().toString();
                        if (name.endsWith(".dat") || name.endsWith(".dat_old")) {
                            try { players.add(UUID.fromString(name.substring(0, name.indexOf('.')))); }
                            catch (IllegalArgumentException ignored) { /* Not a player save. */ }
                        }
                    });
                }
            }
            dev.otectus.mcacrime.mug.npc.StolenGoodsLedger.reconcileLegacyCustody(this, players);
        } catch (java.io.IOException | java.io.UncheckedIOException | SecurityException failure) {
            // Leave legacy property unclaimable and intact until its custody can be determined.
            McaCrime.LOGGER.error("MCA: Crime could not classify legacy stolen property from player saves", failure);
        }
    }

    /**
     * Runs the schema 14 to 15 physical reconciliation the first time this store is handed out
     * (0.7.5 §3.18 part 2).
     *
     * <p>The durable answer is {@code reconciledSchema}; the transient
     * {@link #reconciliationAttempted} flag only avoids re-entering the loop over every custody row
     * in the same session, which is what makes this safe on a call this hot.
     *
     * <p>Public and instance-scoped so the once-only property can be asserted without a server: a
     * reconciliation that ran twice would put a second set of cuffs on every converted prisoner, which
     * is the specific failure the specification names.
     *
     * <p>A frozen or future-schema store never reaches the conversion: {@code ServerMutationGate}
     * refuses it inside the reconciler, which then does not stamp the marker either, so the work is
     * still pending if a later build can do it.
     */
    public void reconcilePhysicalState(long gameTime) {
        if (reconciliationAttempted || reconciledSchema >= CrimeDataMigrations.SCHEMA_CUFFED_PHYSICAL) {
            return;
        }
        reconciliationAttempted = true;
        dev.otectus.mcacrime.restraint.RestraintMigrationReconciler.Result result =
                dev.otectus.mcacrime.restraint.RestraintMigrationReconciler.reconcile(this, gameTime);
        if (result.ran() && (result.restraintsConverted() > 0 || result.tethersCreated() > 0
                || result.combinationsArchived() > 0 || result.escapesCancelled() > 0)) {
            McaCrime.LOGGER.info("MCA: Crime converted legacy restraint state to the 0.7.5 physical "
                            + "engine: {} restraints, {} legacy holds, {} cuff combinations archived, "
                            + "{} escape attempts cancelled.",
                    result.restraintsConverted(), result.tethersCreated(),
                    result.combinationsArchived(), result.escapesCancelled());
        }
    }

    /**
     * True when this store was written by a newer version and is being carried through untouched.
     * Every mutation is refused in that state — writing a downgraded file over a newer one would
     * destroy data that this build simply does not understand.
     */
    public boolean isReadOnlyFutureData() {
        return fromTheFuture;
    }

    /** True when this store could not be read and is being carried through untouched. */
    public boolean isLoadFailed() {
        return loadFailed;
    }

    /**
     * Whether this store refuses every write. The backstop under {@link ServerMutationGate}: callers
     * are expected to ask the gate before they begin, and this is what makes forgetting to harmless.
     */
    private boolean frozen() {
        return fromTheFuture || loadFailed;
    }

    /**
     * Whether one more entry would put {@code table} over its ceiling.
     *
     * <p>Replacing a key already present is always allowed: a full table has to stop new entries
     * arriving, not stop the ones already in it from being updated. Evicting to make room is
     * deliberately not an option — the entries here are custody records, cells and stock counts, and
     * silently forgetting one is how a prisoner ends up held by nothing or a fence ends up with
     * infinite goods.
     */
    private <K, V> boolean atCapacity(Map<K, V> table, K key, int max, String noun) {
        if (table.containsKey(key) || table.size() < max) {
            return false;
        }
        if (capacityReported.add(noun)) {
            McaCrime.LOGGER.warn("MCA: Crime is holding the maximum of {} {} record(s); further ones are "
                    + "being refused rather than evicting an existing entry.", max, noun);
        }
        return true;
    }

    // --- per-community standing (§2.5) ---

    public int reputation(CrimeCommunityKey community, UUID player) {
        Map<UUID, Integer> village = villageReputation.get(community);
        return village == null ? 0 : village.getOrDefault(player, 0);
    }

    public void addReputation(CrimeCommunityKey community, UUID player, int delta) {
        if (community == null || delta == 0 || frozen()) {
            return;
        }
        villageReputation.computeIfAbsent(community, k -> new LinkedHashMap<>())
                .merge(player, delta, Integer::sum);
        setDirty();
    }

    /**
     * Every community this world has ever recorded standing for. Used by global crime propagation,
     * which by definition needs the set of villages that already know the player — propagating to a
     * village nobody has ever met would create standing out of nothing.
     */
    public Collection<CrimeCommunityKey> communities() {
        return List.copyOf(villageReputation.keySet());
    }

    /** Overwrites rather than accumulates — used to mirror a companion mod's canonical score. */
    public void setReputation(CrimeCommunityKey community, UUID player, int value) {
        if (community == null || frozen()) {
            return;
        }
        villageReputation.computeIfAbsent(community, k -> new LinkedHashMap<>()).put(player, value);
        setDirty();
    }

    /**
     * @deprecated a bare village id is ambiguous across dimensions. Resolves to the overworld so
     *         existing callers keep working; use {@link #reputation(CrimeCommunityKey, UUID)}.
     */
    @Deprecated
    public int reputation(int villageId, UUID player) {
        return CrimeCommunityKey.of(ResourceLocation.parse(CrimeDataMigrations.ASSUMED_DIMENSION), villageId)
                .map(key -> reputation(key, player)).orElse(0);
    }

    /**
     * @deprecated see {@link #reputation(int, UUID)}; use
     *         {@link #addReputation(CrimeCommunityKey, UUID, int)}.
     */
    @Deprecated
    public void addReputation(int villageId, UUID player, int delta) {
        CrimeCommunityKey.of(ResourceLocation.parse(CrimeDataMigrations.ASSUMED_DIMENSION), villageId)
                .ifPresent(key -> addReputation(key, player, delta));
    }

    // --- crime ledger (§2.2) ---

    /** Appends a record. Idempotent: a record whose id is already present is ignored (replay-safe). */
    public void addRecord(CrimeRecord record) {
        tryAddRecord(record);
    }

    /** Checked insertion used before an incident applies any consequences. */
    public boolean tryAddRecord(CrimeRecord record) {
        if (record == null || frozen() || ledger.containsKey(record.id())) {
            return false;
        }
        if (ledger.size() >= MAX_LEDGER_RECORDS) {
            evictOneTerminalLedgerRecord();
        }
        ledger.put(record.id(), record);
        byOffender.computeIfAbsent(record.offender(), k -> new ArrayList<>()).add(record.id());
        indexCaseDerived(record);
        setDirty();
        return true;
    }

    /**
     * Replaces an existing record in place, keeping its position in the ledger. Does nothing for an
     * unknown id — a lifecycle change must never silently create the case it thought it was updating.
     */
    public boolean replaceRecord(CrimeRecord record) {
        if (record == null || frozen() || !ledger.containsKey(record.id())) {
            return false;
        }
        CrimeRecord previous = ledger.put(record.id(), record);
        unindexCaseDerived(previous);
        indexCaseDerived(record);
        caseManagementStore.bumpWorldRevision();
        setDirty();
        return true;
    }

    public List<CrimeRecord> recordsForSentence(@Nullable UUID sentenceId) {
        if (sentenceId == null) {
            return List.of();
        }
        List<UUID> ids = casesBySentenceId.get(sentenceId);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<CrimeRecord> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            CrimeRecord rec = ledger.get(id);
            if (rec != null) {
                out.add(rec);
            }
        }
        return out;
    }

    public List<CrimeRecord> activeRecordsInScope(@Nullable String scopeKey) {
        if (scopeKey == null || scopeKey.isBlank()) {
            return List.of();
        }
        List<UUID> ids = activeCaseIdsByScope.get(scopeKey);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<CrimeRecord> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            CrimeRecord rec = ledger.get(id);
            if (rec != null && rec.actionable()) {
                out.add(rec);
            }
        }
        return out;
    }

    public List<CrimeRecord> allActiveRecords() {
        List<CrimeRecord> out = new ArrayList<>();
        for (CrimeRecord rec : ledger.values()) {
            if (rec != null && rec.actionable()) {
                out.add(rec);
            }
        }
        return out;
    }

    public List<CrimeRecord> allRecords() {
        return List.copyOf(ledger.values());
    }

    /** Explicit administrative permanent purge of one case row (distinct from dismissal). */
    public boolean purgeCaseRecord(@Nullable UUID caseId) {
        if (caseId == null || frozen()) {
            return false;
        }
        CrimeRecord removed = ledger.remove(caseId);
        if (removed == null) {
            return false;
        }
        List<UUID> offList = byOffender.get(removed.offender());
        if (offList != null) {
            offList.remove(caseId);
            if (offList.isEmpty()) {
                byOffender.remove(removed.offender());
            }
        }
        unindexCaseDerived(removed);
        caseManagementStore.removeMetadata(caseId);
        if (reports.values().removeIf(r -> caseId.equals(r.incidentId()))) {
            rebuildReportIndex();
        }
        setDirty();
        return true;
    }

    private static String scopeKeyOf(@Nullable CrimeCommunityKey community) {
        return community == null ? "wilderness" : community.asString();
    }

    private void indexCaseDerived(@Nullable CrimeRecord record) {
        if (record == null) {
            return;
        }
        if (record.sentenceId() != null) {
            List<UUID> list = casesBySentenceId.computeIfAbsent(record.sentenceId(), k -> new ArrayList<>());
            if (!list.contains(record.id())) {
                list.add(record.id());
            }
        }
        if (record.actionable()) {
            String scope = scopeKeyOf(record.community());
            List<UUID> active = activeCaseIdsByScope.computeIfAbsent(scope, k -> new ArrayList<>());
            if (!active.contains(record.id())) {
                active.add(record.id());
            }
        }
    }

    private void unindexCaseDerived(@Nullable CrimeRecord previous) {
        if (previous == null) {
            return;
        }
        if (previous.sentenceId() != null) {
            List<UUID> bySentence = casesBySentenceId.get(previous.sentenceId());
            if (bySentence != null) {
                bySentence.remove(previous.id());
                if (bySentence.isEmpty()) {
                    casesBySentenceId.remove(previous.sentenceId());
                }
            }
        }
        String scope = scopeKeyOf(previous.community());
        List<UUID> active = activeCaseIdsByScope.get(scope);
        if (active != null) {
            active.remove(previous.id());
            if (active.isEmpty()) {
                activeCaseIdsByScope.remove(scope);
            }
        }
    }

    private void evictOneTerminalLedgerRecord() {
        UUID victimId = null;
        for (CrimeRecord candidate : ledger.values()) {
            if (candidate != null && !candidate.actionable()) {
                var meta = caseManagementStore.metadata(candidate.id());
                if (meta != null && meta.archived()) {
                    victimId = candidate.id();
                    break;
                }
                if (victimId == null) {
                    victimId = candidate.id();
                }
            }
        }
        if (victimId == null) {
            return;
        }
        CrimeRecord removed = ledger.remove(victimId);
        if (removed == null) {
            return;
        }
        List<UUID> offList = byOffender.get(removed.offender());
        if (offList != null) {
            offList.remove(victimId);
            if (offList.isEmpty()) {
                byOffender.remove(removed.offender());
            }
        }
        unindexCaseDerived(removed);
        caseManagementStore.removeMetadata(victimId);
    }

    public boolean containsRecord(UUID id) {
        return ledger.containsKey(id);
    }

    public Optional<CrimeRecord> recordById(UUID id) {
        return Optional.ofNullable(ledger.get(id));
    }

    /** Records committed by {@code offender}, newest first. */
    public List<CrimeRecord> recordsForOffender(UUID offender) {
        List<UUID> ids = byOffender.get(offender);
        if (ids == null || ids.isEmpty()) {
            return new ArrayList<>();
        }
        List<CrimeRecord> out = new ArrayList<>(ids.size());
        for (int i = ids.size() - 1; i >= 0; i--) {
            CrimeRecord record = ledger.get(ids.get(i));
            if (record != null) {
                out.add(record);
            }
        }
        return out;
    }

    /**
     * Records matching {@code filter}, newest first, at most {@code limit} (0.8.0 review I1: resolving a case by id
     * prefix among the cases a player may see). A bounded scan; never a copy of the whole ledger.
     */
    public List<CrimeRecord> recordsMatching(java.util.function.Predicate<CrimeRecord> filter, int limit) {
        List<CrimeRecord> matching = new ArrayList<>();
        for (CrimeRecord record : ledger.values()) {
            if (filter.test(record)) {
                matching.add(record);
            }
        }
        List<CrimeRecord> out = new ArrayList<>();
        for (int i = matching.size() - 1; i >= 0 && out.size() < Math.max(0, limit); i--) {
            out.add(matching.get(i));
        }
        return out;
    }

    /**
     * The most recent records committed in one community, newest first, capped.
     *
     * <p>There is no index by community and deliberately so: the one that exists — by offender — is
     * what every legal question asks, and a second index would have to be rebuilt on load, kept in step
     * on every write, and would exist for one derived read. So this is a walk, bounded at both ends: the
     * ledger itself is capped, and the answer is capped by {@code limit}.
     *
     * <p>Newest first because the callers are derived views with a decay window — the oldest rows are
     * the ones that stop mattering, so truncating the tail loses nothing they would have used. Iteration
     * order is append order, which is commit order.
     */
    public List<CrimeRecord> recordsInCommunity(CrimeCommunityKey community, int limit) {
        if (community == null || limit <= 0) {
            return new ArrayList<>();
        }
        List<CrimeRecord> matching = new ArrayList<>();
        for (CrimeRecord record : ledger.values()) {
            if (record != null && record.communityKey().filter(community::equals).isPresent()) {
                matching.add(record);
            }
        }
        List<CrimeRecord> out = new ArrayList<>(Math.min(limit, matching.size()));
        for (int i = matching.size() - 1; i >= 0 && out.size() < limit; i--) {
            out.add(matching.get(i));
        }
        return out;
    }

    /**
     * Still-actionable records for {@code offender}, oldest first — the order a fine settles them in,
     * so the longest-standing debt is always paid before the freshest.
     */
    public List<CrimeRecord> actionableFor(UUID offender) {
        List<CrimeRecord> out = new ArrayList<>();
        for (CrimeRecord record : recordsForOffender(offender)) {
            if (record.actionable()) {
                out.add(record);
            }
        }
        out.sort(Comparator.comparingLong(CrimeRecord::timeCommitted)
                .thenComparing(record -> record.id().toString()));
        return out;
    }

    /**
     * The still-actionable cases charged under {@code sentenceId}, oldest first.
     *
     * <p>This is the selection a release settles. It is deliberately narrower than
     * {@link #actionableFor(UUID)}: a case committed after the sentence began — by an escapee, or by
     * a prisoner released and re-arrested — was never part of what was being served, and closing it
     * with the term would hand out an amnesty nobody sentenced.
     */
    public List<CrimeRecord> casesForSentence(UUID offender, UUID sentenceId) {
        if (offender == null || sentenceId == null) {
            return new ArrayList<>();
        }
        List<CrimeRecord> out = new ArrayList<>();
        for (CrimeRecord record : recordsForSentence(sentenceId)) {
            if (record.actionable() && offender.equals(record.offender())) {
                out.add(record);
            }
        }
        return out;
    }

    /**
     * Charges every currently actionable, unbound case against {@code offender} under
     * {@code sentenceId}. Cases already bound to a sentence — including this one — are left alone,
     * so a re-jailing cannot steal another sentence's charges.
     *
     * @return the ids actually bound
     */
    public List<UUID> bindSentence(UUID offender, UUID sentenceId, long now) {
        return bind(offender, sentenceId, now, false);
    }

    /** Binds an explicit assessment. An empty selection means no charges, never every charge. */
    public List<UUID> bindSentence(UUID offender, UUID sentenceId, long now, Collection<UUID> caseIds) {
        if (caseIds == null || caseIds.isEmpty()) return List.of();
        return bind(offender, sentenceId, now, false, new HashSet<>(caseIds));
    }

    /**
     * The same binding, marked as an inference rather than a fact (0.6.0).
     *
     * <p>A sentence handed down before cases could name one has no record of what it was for, and
     * nothing in a saved world can reconstruct it. Assuming it covers the charges standing against the
     * prisoner is the only reading that lets an in-flight sentence still mean something on release;
     * {@link CrimeContext#LEGACY_SENTENCE_INFERRED} is how the ledger admits that is what happened.
     */
    public List<UUID> bindLegacySentence(UUID offender, UUID sentenceId, long now) {
        return bind(offender, sentenceId, now, true);
    }

    private List<UUID> bind(UUID offender, UUID sentenceId, long now, boolean inferred) {
        return bind(offender, sentenceId, now, inferred, null);
    }

    private List<UUID> bind(UUID offender, UUID sentenceId, long now, boolean inferred,
                            @Nullable Set<UUID> selected) {
        if (offender == null || sentenceId == null || frozen()) {
            return new ArrayList<>();
        }
        List<UUID> bound = new ArrayList<>();
        for (CrimeRecord record : actionableFor(offender)) {
            if (record.sentenceId() != null || (selected != null && !selected.contains(record.id()))) {
                continue;
            }
            CrimeRecord charged = record.withSentence(sentenceId);
            if (inferred) {
                charged = charged.withContext(CrimeContext.LEGACY_SENTENCE_INFERRED, Long.toString(now));
            }
            if (replaceRecord(charged)) {
                bound.add(record.id());
            }
        }
        return bound;
    }

    public int ledgerSize() {
        return ledger.size();
    }

    // --- jail anchors (§7.4) ---

    public void addJailAnchor(JailAnchor anchor) {
        if (frozen()) {
            return;
        }
        jailAnchors.add(anchor);
        setDirty();
    }

    public List<JailAnchor> jailAnchors() {
        return new ArrayList<>(jailAnchors);
    }

    // --- holding cells (§7.4, built rather than assigned) ---

    /**
     * Records a cell this mod built. Keyed by prisoner, so re-arresting somebody who already has a
     * cell standing replaces the record rather than accumulating cages.
     */
    public CapacityResult putHoldingCell(HoldingCell cell) {
        if (cell == null || cell.prisoner() == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(holdingCells, cell.prisoner(), MAX_HOLDING_CELLS, "holding cell")) {
            return CapacityResult.FULL;
        }
        holdingCells.put(cell.prisoner(), cell);
        setDirty();
        return CapacityResult.OK;
    }

    @Nullable
    public HoldingCell holdingCellFor(UUID prisoner) {
        return prisoner == null ? null : holdingCells.get(prisoner);
    }

    @Nullable
    public HoldingCell removeHoldingCell(UUID prisoner) {
        if (prisoner == null || frozen()) {
            return null;
        }
        HoldingCell removed = holdingCells.remove(prisoner);
        if (removed != null) {
            setDirty();
        }
        return removed;
    }

    /** Every standing cell, for the expiry sweep and for {@code /crime debug}. */
    public List<HoldingCell> holdingCells() {
        return new ArrayList<>(holdingCells.values());
    }

    // --- custody table (§2.3) ---

    /** Inserts/replaces the record for its captive. Idempotent by captive UUID (replay-safe). */
    public CapacityResult putCustody(CustodyRecord record) {
        if (record == null || record.getCaptive() == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(custody, record.getCaptive(), MAX_CUSTODY, "custody")) {
            return CapacityResult.FULL;
        }
        custody.put(record.getCaptive(), record);
        setDirty();
        return CapacityResult.OK;
    }

    /** The active custody for {@code captive}, or null if not held. */
    public CustodyRecord getCustody(UUID captive) {
        return custody.get(captive);
    }

    public boolean isCaptive(UUID captive) {
        return custody.containsKey(captive);
    }

    public void removeCustody(UUID captive) {
        if (frozen()) {
            return;
        }
        if (custody.remove(captive) != null) {
            setDirty();
        }
    }

    public Collection<CustodyRecord> custodyRecords() {
        return new ArrayList<>(custody.values());
    }

    // --- ransom demands + cooldowns (§8.5) ---

    /** Inserts/replaces the demand for its victim. Idempotent by victim UUID (one open demand per victim). */
    public void putRansom(RansomState state) {
        if (state == null || state.getVictim() == null || frozen()) {
            return;
        }
        ransoms.put(state.getVictim(), state);
        setDirty();
    }

    public RansomState getRansomForVictim(UUID victim) {
        return ransoms.get(victim);
    }

    public void removeRansom(UUID victim) {
        if (frozen()) {
            return;
        }
        if (ransoms.remove(victim) != null) {
            setDirty();
        }
    }

    public Collection<RansomState> ransoms() {
        return new ArrayList<>(ransoms.values());
    }

    public long ransomCooldown(String key) {
        return ransomCooldowns.getOrDefault(key, 0L);
    }

    public void stampRansomCooldown(String key, long gameTime) {
        if (frozen()) {
            return;
        }
        ransomCooldowns.put(key, gameTime);
        setDirty();
    }

    // --- action economy + villager memory (0.3.0) ---

    public VillagerCrimeProfile villagerProfile(UUID villager, Supplier<VillagerCrimeProfile> factory) {
        VillagerCrimeProfile profile = villagerProfiles.get(villager);
        if (profile == null && !frozen()) {
            profile = factory.get();
            villagerProfiles.put(villager, profile);
            setDirty();
        }
        return profile;
    }

    public Optional<VillagerCrimeProfile> villagerProfile(UUID villager) {
        return Optional.ofNullable(villagerProfiles.get(villager));
    }

    public long actionCounter(String key) { return Math.max(0L, actionCounters.getOrDefault(key, 0L)); }

    /**
     * Overwrites a counter rather than adding to it.
     *
     * <p>The counters started life as daily totals, which only ever grow. The criminal-job sweep
     * stores a <em>day number</em> per village under the same map, and a day that only ever increased
     * by addition would put a village on a cooldown that never ended.
     */
    public void setActionCounter(String key, long value) {
        if (frozen() || key == null) return;
        actionCounters.put(key, Math.max(0L, value));
        setDirty();
    }

    public void addActionCounter(String key, long amount) {
        if (frozen() || amount <= 0L) return;
        actionCounters.merge(key, amount, (a, b) -> Math.max(0L, a + b));
        setDirty();
    }

    public long treasuryBalance(String key, long initialBalance) {
        if (!villageTreasuries.containsKey(key) && !frozen()) {
            villageTreasuries.put(key, Math.max(0L, initialBalance));
            setDirty();
        }
        return Math.max(0L, villageTreasuries.getOrDefault(key, 0L));
    }

    public boolean withdrawTreasury(String key, long amount, long initialBalance) {
        if (frozen() || amount < 0L) return false;
        long balance = treasuryBalance(key, initialBalance);
        if (balance < amount) return false;
        villageTreasuries.put(key, balance - amount);
        setDirty();
        return true;
    }

    public long npcRansomEscrowBalance(@org.jetbrains.annotations.Nullable UUID captorId) {
        return captorId == null ? 0L : Math.max(0L, npcRansomEscrow.getOrDefault(captorId, 0L));
    }

    public boolean creditNpcRansomEscrow(@org.jetbrains.annotations.Nullable UUID captorId, long amount) {
        if (frozen() || captorId == null || amount <= 0L) {
            return false;
        }
        npcRansomEscrow.merge(captorId, amount, (a, b) -> {
            try {
                return Math.addExact(Math.max(0L, a), b);
            } catch (ArithmeticException overflow) {
                return Long.MAX_VALUE;
            }
        });
        setDirty();
        return true;
    }

    public long debitNpcRansomEscrow(@org.jetbrains.annotations.Nullable UUID captorId, long amount) {
        if (frozen() || captorId == null || amount <= 0L) {
            return 0L;
        }
        long current = npcRansomEscrowBalance(captorId);
        long moved = Math.min(current, amount);
        if (moved <= 0L) {
            return 0L;
        }
        long remaining = current - moved;
        if (remaining == 0L) {
            npcRansomEscrow.remove(captorId);
        } else {
            npcRansomEscrow.put(captorId, remaining);
        }
        setDirty();
        return moved;
    }

    public Map<UUID, Long> npcRansomEscrowView() {
        return Map.copyOf(npcRansomEscrow);
    }

    public boolean hasTransactionReceipt(UUID id) { return transactionReceipts.contains(id); }

    public boolean recordTransactionReceipt(UUID id) {
        if (id == null || frozen() || !transactionReceipts.add(id)) return false;
        while (transactionReceipts.size() > 4096) {
            transactionReceipts.remove(transactionReceipts.iterator().next());
        }
        setDirty();
        return true;
    }

    public void pruneActionCounters(long currentDay) {
        int before = actionCounters.size();
        actionCounters.keySet().removeIf(key -> {
            String[] parts = key.split(":", 4);
            if (parts.length < 3 || !"mug".equals(parts[0])) return false;
            try { return Long.parseLong(parts[2]) < currentDay - 7L; }
            catch (NumberFormatException ignored) { return false; }
        });
        if (actionCounters.size() != before) setDirty();
    }

    // --- observations and reports (§12) ---

    /**
     * Stores one observation. Idempotent by observation id, so a replayed detection cannot make a
     * villager remember the same crime twice.
     *
     * @return false when the observer is already carrying the maximum number of pending observations,
     *         in which case nothing is stored. Refusing the ninth is deliberate: the alternative is
     *         either an unbounded per-entity list or silently discarding an older observation the
     *         villager may still be walking to a guard about.
     */
    public boolean addObservation(CrimeObservation observation) {
        return addObservation(observation, MAX_PENDING_OBSERVATIONS_PER_OBSERVER);
    }

    /** Player-aware observation insertion with its own retention ceiling (§8). */
    public boolean addPlayerObservation(CrimeObservation observation) {
        return addObservation(observation, MAX_PENDING_PLAYER_OBSERVATIONS);
    }

    private boolean addObservation(CrimeObservation observation, int pendingLimit) {
        if (observation == null || frozen() || observations.containsKey(observation.observationId())) {
            return false;
        }
        if (observation.pending() && pendingObservationCount(observation.observerId())
                >= pendingLimit) {
            return false;
        }
        observations.put(observation.observationId(), observation);
        observationsByObserver.computeIfAbsent(observation.observerId(), k -> new ArrayList<>())
                .add(observation.observationId());
        evictOldestSettledObservations();
        setDirty();
        return true;
    }

    /** Replaces an observation in place. Does nothing for an unknown id. */
    public boolean replaceObservation(CrimeObservation observation) {
        if (observation == null || frozen() || !observations.containsKey(observation.observationId())) {
            return false;
        }
        observations.put(observation.observationId(), observation);
        setDirty();
        return true;
    }

    public Optional<CrimeObservation> observation(UUID observationId) {
        return Optional.ofNullable(observations.get(observationId));
    }

    /** Everything this observer knows, oldest first — the order they would report it in. */
    public List<CrimeObservation> observationsBy(UUID observer) {
        List<UUID> ids = observationsByObserver.get(observer);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<CrimeObservation> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            CrimeObservation observation = observations.get(id);
            if (observation != null) {
                out.add(observation);
            }
        }
        return out;
    }

    /** This observer's undelivered observations, oldest first. */
    public List<CrimeObservation> pendingObservationsBy(UUID observer) {
        List<CrimeObservation> out = new ArrayList<>();
        for (CrimeObservation observation : observationsBy(observer)) {
            if (observation.pending()) {
                out.add(observation);
            }
        }
        return out;
    }

    public int pendingObservationCount(UUID observer) {
        return pendingObservationsBy(observer).size();
    }

    public int observationCount() {
        return observations.size();
    }

    /** Files a report. Idempotent by report id. */
    public boolean addReport(CrimeReport report) {
        if (report == null || frozen() || reports.containsKey(report.reportId())) {
            return false;
        }
        reports.put(report.reportId(), report);
        if (report.suspectId() != null) {
            reportsBySuspect.computeIfAbsent(report.suspectId(), k -> new ArrayList<>()).add(report.reportId());
        }
        reportsByIncident.computeIfAbsent(report.incidentId(), k -> new ArrayList<>()).add(report.reportId());
        while (reports.size() > MAX_REPORTS) {
            UUID oldest = reports.keySet().iterator().next();
            CrimeReport dropped = reports.remove(oldest);
            if (dropped != null) {
                if (dropped.suspectId() != null) {
                    List<UUID> bySuspect = reportsBySuspect.get(dropped.suspectId());
                    if (bySuspect != null) {
                        bySuspect.remove(oldest);
                        if (bySuspect.isEmpty()) {
                            reportsBySuspect.remove(dropped.suspectId());
                        }
                    }
                }
                List<UUID> byIncident = reportsByIncident.get(dropped.incidentId());
                if (byIncident != null) {
                    byIncident.remove(oldest);
                    if (byIncident.isEmpty()) {
                        reportsByIncident.remove(dropped.incidentId());
                    }
                }
            }
        }
        setDirty();
        return true;
    }

    /** Reports naming this suspect, oldest first. */
    public List<CrimeReport> reportsAgainst(@Nullable UUID suspect) {
        if (suspect == null) {
            return List.of();
        }
        List<UUID> ids = reportsBySuspect.get(suspect);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<CrimeReport> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            CrimeReport report = reports.get(id);
            if (report != null) {
                out.add(report);
            }
        }
        return out;
    }

    public List<CrimeReport> reportsForIncident(@Nullable UUID incidentId) {
        if (incidentId == null) {
            return List.of();
        }
        List<UUID> ids = reportsByIncident.get(incidentId);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<CrimeReport> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            CrimeReport report = reports.get(id);
            if (report != null) {
                out.add(report);
            }
        }
        return out;
    }

    public List<CrimeReport> allReports() {
        return List.copyOf(reports.values());
    }

    public int removeReportsForIncident(@Nullable UUID incidentId) {
        return incidentId == null ? 0 : removeReportsForIncidents(java.util.Set.of(incidentId));
    }

    /** Removes every report about any of these cases, rebuilding the index once however many there are. */
    public int removeReportsForIncidents(java.util.Set<UUID> incidentIds) {
        if (incidentIds.isEmpty() || frozen()) {
            return 0;
        }
        int before = reports.size();
        reports.values().removeIf(r -> incidentIds.contains(r.incidentId()));
        int removed = before - reports.size();
        if (removed > 0) {
            rebuildReportIndex();
            setDirty();
        }
        return removed;
    }

    public int reportCount() {
        return reports.size();
    }

    /**
     * Ages out observations and reports whose statute has run. Called on a bounded interval, never per
     * tick. Expiry marks rather than deletes: "this villager saw it and never told anybody in time" is
     * a different fact from "nobody saw it", and dialogue and the case file both need the difference.
     */
    public int pruneObservations(long gameTime) {
        return pruneObservations(gameTime, 30L * TICKS_PER_DAY);
    }

    /** Same as {@link #pruneObservations(long)}, retaining reports linked to actionable cases up to {@code reportMaxRetentionTicks}. */
    public int pruneObservations(long gameTime, long reportMaxRetentionTicks) {
        int changed = 0;
        for (Map.Entry<UUID, CrimeObservation> entry : observations.entrySet()) {
            CrimeObservation observation = entry.getValue();
            if (observation.pending() && observation.expired(gameTime)) {
                entry.setValue(observation.withReportState(ReportState.EXPIRED));
                changed++;
            }
        }
        int before = reports.size();
        reports.values().removeIf(report -> {
            CrimeRecord linked = ledger.get(report.incidentId());
            if (linked != null && linked.actionable()) {
                return reportMaxRetentionTicks > 0L && (gameTime - report.filedAt()) >= reportMaxRetentionTicks;
            }
            return report.expired(gameTime);
        });
        if (reports.size() != before) {
            rebuildReportIndex();
            changed += before - reports.size();
        }
        if (changed > 0) {
            setDirty();
        }
        return changed;
    }

    /**
     * Drops the oldest observations that are no longer pending once the global ceiling is passed. Only
     * settled rows are evicted: a pending observation is somebody currently walking to a guard, and
     * deleting it would make the crime quietly unreportable.
     */
    private void evictOldestSettledObservations() {
        if (observations.size() <= MAX_OBSERVATIONS) {
            return;
        }
        var iterator = observations.entrySet().iterator();
        while (iterator.hasNext() && observations.size() > MAX_OBSERVATIONS) {
            Map.Entry<UUID, CrimeObservation> entry = iterator.next();
            if (entry.getValue().pending()) {
                continue;
            }
            List<UUID> byObserver = observationsByObserver.get(entry.getValue().observerId());
            if (byObserver != null) {
                byObserver.remove(entry.getKey());
                if (byObserver.isEmpty()) {
                    observationsByObserver.remove(entry.getValue().observerId());
                }
            }
            iterator.remove();
        }
    }

    private void rebuildReportIndex() {
        reportsBySuspect.clear();
        reportsByIncident.clear();
        reports.forEach((id, report) -> {
            if (report.suspectId() != null) {
                reportsBySuspect.computeIfAbsent(report.suspectId(), k -> new ArrayList<>()).add(id);
            }
            reportsByIncident.computeIfAbsent(report.incidentId(), k -> new ArrayList<>()).add(id);
        });
    }

    // --- integration outbox ---

    /**
     * Queues one cross-mod write. Call this in the <b>same dirty cycle</b> as the authoritative Crime
     * change it describes: that is the whole guarantee — the two either both survive a crash, or
     * neither does.
     *
     * @return false when the queue is full, in which case the caller has still committed its own
     *         change. Refusing the queue entry is always preferable to refusing the crime.
     */
    public boolean enqueueOperation(CrimeIntegrationOperation operation) {
        if (operation == null || frozen() || outbox.containsKey(operation.operationId())) {
            return operation != null && outbox.containsKey(operation.operationId());
        }
        if (outbox.size() >= MAX_PENDING_OPERATIONS) {
            return false;
        }
        outbox.put(operation.operationId(), operation);
        setDirty();
        return true;
    }

    public void updateOperation(CrimeIntegrationOperation operation) {
        if (operation == null || frozen()) {
            return;
        }
        if (operation.status() == CrimeIntegrationOperation.Status.DEAD_LETTER) {
            outbox.remove(operation.operationId());
            deadLetters.add(operation);
            while (deadLetters.size() > MAX_DEAD_LETTERS) {
                deadLetters.remove(0);
            }
        } else if (operation.status() == CrimeIntegrationOperation.Status.COMPLETE) {
            outbox.remove(operation.operationId());
        } else {
            outbox.put(operation.operationId(), operation);
        }
        setDirty();
    }

    /** Pending operations whose backoff has elapsed, oldest first, capped at {@code budget}. */
    public List<CrimeIntegrationOperation> dueOperations(long gameTime, int budget) {
        List<CrimeIntegrationOperation> due = new ArrayList<>();
        for (CrimeIntegrationOperation operation : outbox.values()) {
            if (operation.dueAt(gameTime)) {
                due.add(operation);
            }
        }
        due.sort(Comparator.comparingLong(CrimeIntegrationOperation::createdGameTime));
        return due.size() <= budget ? due : new ArrayList<>(due.subList(0, Math.max(0, budget)));
    }

    public int pendingOperationCount() {
        return outbox.size();
    }

    /**
     * Whether one action is still queued for a case.
     *
     * <p>What a resolution asks before queueing itself against a case with no companion-side link yet:
     * if the create is still in this queue then the link is coming, and waiting for it is honest. If it
     * is not, nothing will ever link the case and a resolution would wait for an incident that was
     * never filed. The outbox is capped, so this is a short scan over a bounded map.
     */
    public boolean hasPendingOperation(UUID crimeRecordId, ResourceLocation action) {
        if (crimeRecordId == null || action == null) {
            return false;
        }
        for (CrimeIntegrationOperation operation : outbox.values()) {
            if (crimeRecordId.equals(operation.crimeRecordId()) && action.equals(operation.action())) {
                return true;
            }
        }
        return false;
    }

    public int deadLetterCount() {
        return deadLetters.size();
    }

    public List<CrimeIntegrationOperation> deadLetters() {
        return new ArrayList<>(deadLetters);
    }

    /** Moves a dead letter back to pending, for {@code /crime outbox retry}. */
    public boolean reviveDeadLetter(UUID operationId, long gameTime) {
        if (frozen()) {
            return false;
        }
        for (int i = 0; i < deadLetters.size(); i++) {
            CrimeIntegrationOperation operation = deadLetters.get(i);
            if (operation.operationId().equals(operationId)) {
                deadLetters.remove(i);
                outbox.put(operationId, CrimeIntegrationOperation.create(operationId, operation.target(),
                        operation.playerId(), operation.crimeRecordId(), operation.action(),
                        operation.payload(), operation.createdGameTime()));
                setDirty();
                return true;
            }
        }
        return false;
    }

    /**
     * Removes a pending operation without recording it as delivered or as given up on.
     *
     * <p>For work that is worth attempting and not worth keeping. The outbox's whole shape assumes the
     * opposite — a queued cross-mod write is owed, and a failure is a delay — which is right for a civic
     * record and wrong for a one-shot social reaction: replaying it an hour later would have a village
     * react to an arrest that has since been served. Dead-lettering would be worse still, because the
     * dead-letter list is an operator's queue of things that still need doing, and an animation that did
     * not play is not one of them.
     */
    public boolean discardOperation(UUID operationId) {
        if (operationId == null || frozen()) {
            return false;
        }
        if (outbox.remove(operationId) == null) {
            return false;
        }
        setDirty();
        return true;
    }

    /**
     * Whether a one-shot effect with this id has already been applied.
     *
     * <p>Shares the bounded receipt set with the economy's transaction receipts, which is what it is:
     * a capped, least-recently-written ledger of "this exact thing has happened once". Ids are derived
     * from a namespaced string, so the two uses cannot collide.
     */
    public boolean hasOneShotReceipt(UUID id) {
        return hasTransactionReceipt(id);
    }

    /** Records a one-shot effect as applied. See {@link #hasOneShotReceipt}. */
    public boolean recordOneShotReceipt(UUID id) {
        return recordTransactionReceipt(id);
    }

    public boolean dropDeadLetter(UUID operationId) {
        if (frozen()) {
            return false;
        }
        if (deadLetters.removeIf(operation -> operation.operationId().equals(operationId))) {
            setDirty();
            return true;
        }
        return false;
    }

    // --- dedupe store ---

    public Optional<DedupeEntry> dedupe(UUID player, String key) {
        Map<String, DedupeEntry> perPlayer = dedupe.get(player);
        return perPlayer == null ? Optional.empty() : Optional.ofNullable(perPlayer.get(key));
    }

    /** Remembers an applied mutation so a replay returns this answer instead of applying it again. */
    public void rememberDedupe(UUID player, DedupeEntry entry) {
        if (player == null || entry == null || entry.key().isEmpty() || frozen()) {
            return;
        }
        Map<String, DedupeEntry> perPlayer = dedupe.computeIfAbsent(player, k -> new LinkedHashMap<>());
        perPlayer.remove(entry.key()); // re-insert so eviction order is genuinely least-recently-written
        perPlayer.put(entry.key(), entry);
        while (perPlayer.size() > MAX_DEDUPE_PER_PLAYER) {
            perPlayer.remove(perPlayer.keySet().iterator().next());
        }
        setDirty();
    }

    /** Drops expired entries. Called on a bounded interval, never per tick. */
    public int pruneDedupe(long gameTime) {
        int removed = 0;
        for (Map<String, DedupeEntry> perPlayer : dedupe.values()) {
            var iterator = perPlayer.entrySet().iterator();
            while (iterator.hasNext()) {
                if (iterator.next().getValue().expired(gameTime)) {
                    iterator.remove();
                    removed++;
                }
            }
        }
        dedupe.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    // --- criminal jobs, stolen goods, warrants and bounties (0.5.1) ---

    @Nullable
    public CriminalVillagerRecord criminalVillager(UUID villager) {
        return villager == null ? null : criminalVillagers.get(villager);
    }

    public CapacityResult putCriminalVillager(CriminalVillagerRecord record) {
        if (record == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(criminalVillagers, record.villager(), MAX_CRIMINAL_VILLAGERS, "criminal villager")) {
            return CapacityResult.FULL;
        }
        criminalVillagers.put(record.villager(), record);
        setDirty();
        return CapacityResult.OK;
    }

    /**
     * Whether a record for this villager could be stored right now (0.7.2).
     *
     * <p>Asked <em>before</em> an occupation transition rather than after: committing a profession
     * change and then discovering the record store is full would leave a visible Thief with no Crime
     * role, which is exactly the disagreement spec §10.1 forbids in both directions.
     */
    public boolean hasCriminalCapacityFor(UUID villager) {
        return villager != null && !frozen()
                && (criminalVillagers.containsKey(villager) || criminalVillagers.size() < MAX_CRIMINAL_VILLAGERS);
    }

    public void removeCriminalVillager(UUID villager) {
        if (villager == null || frozen()) {
            return;
        }
        if (criminalVillagers.remove(villager) != null) {
            setDirty();
        }
    }

    /** Every criminal this world knows about. A copy: the sweep iterates it while assigning. */
    public Collection<CriminalVillagerRecord> criminalVillagers() {
        return List.copyOf(criminalVillagers.values());
    }

    // --- family accomplices (0.7.0) ---

    @Nullable
    public AccompliceRecord accomplice(UUID villager) {
        return villager == null ? null : accomplices.get(villager);
    }

    public CapacityResult putAccomplice(AccompliceRecord record) {
        if (record == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(accomplices, record.villager(), MAX_ACCOMPLICES, "accomplice")) {
            return CapacityResult.FULL;
        }
        accomplices.put(record.villager(), record);
        setDirty();
        return CapacityResult.OK;
    }

    public void removeAccomplice(UUID villager) {
        if (villager == null || frozen()) {
            return;
        }
        if (accomplices.remove(villager) != null) {
            setDirty();
        }
    }

    /** Every accomplice agreement this world knows about. A copy: the sweep iterates it while pruning. */
    public Collection<AccompliceRecord> accomplices() {
        return List.copyOf(accomplices.values());
    }

    /**
     * Forgets agreements that have run out and that nobody is looking for.
     *
     * <p>A wanted record is kept regardless of its expiry: the help finished, the warrant did not, and
     * dropping it here would be an amnesty granted by the housekeeping pass. It is cleared when the
     * accomplice is arrested, not when their shift ends.
     */
    public int pruneExpiredAccomplices(long now) {
        int removed = 0;
        for (AccompliceRecord record : List.copyOf(accomplices.values())) {
            if (record.wanted() || record.active(now)) {
                continue;
            }
            accomplices.remove(record.villager());
            removed++;
        }
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    @Nullable
    public StolenGoodsRecord stolenGoods(UUID transactionId) {
        return transactionId == null ? null : stolenGoods.get(transactionId);
    }

    public CapacityResult putStolenGoods(StolenGoodsRecord record) {
        if (record == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (!stolenGoods.containsKey(record.transactionId()) && !reservedThefts.contains(record.transactionId())
                && stolenGoods.size() + reservedThefts.size() >= MAX_STOLEN_GOODS) {
            return CapacityResult.FULL;
        }
        stolenGoods.put(record.transactionId(), record);
        indexStolen(record);
        setDirty();
        return CapacityResult.OK;
    }

    /** Removes one record and keeps the by-thief index in step; returns what was removed. */
    @Nullable
    public StolenGoodsRecord removeStolenGoods(UUID transactionId) {
        if (transactionId == null || frozen()) {
            return null;
        }
        StolenGoodsRecord removed = stolenGoods.remove(transactionId);
        if (removed == null) {
            return null;
        }
        List<UUID> ids = stolenByThief.get(removed.thief());
        if (ids != null) {
            ids.remove(transactionId);
            if (ids.isEmpty()) {
                stolenByThief.remove(removed.thief());
            }
        }
        setDirty();
        return removed;
    }

    /** Everything this thief is currently carrying the provenance of. Never null. */
    public List<StolenGoodsRecord> stolenGoodsByThief(UUID thief) {
        List<UUID> ids = thief == null ? null : stolenByThief.get(thief);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<StolenGoodsRecord> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            StolenGoodsRecord record = stolenGoods.get(id);
            if (record != null) {
                out.add(record);
            }
        }
        return out;
    }

    /** Every stolen-goods record in the world. A copy: expiry iterates it while removing from it. */
    public Collection<StolenGoodsRecord> stolenGoods() {
        return List.copyOf(stolenGoods.values());
    }

    @Nullable
    public Warrant warrant(UUID offender) {
        return offender == null ? null : warrants.get(offender);
    }

    public List<Warrant> allWarrants() {
        return List.copyOf(warrants.values());
    }

    public CapacityResult putWarrant(Warrant warrant) {
        if (warrant == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(warrants, warrant.offender(), MAX_WARRANTS, "warrant")) {
            return CapacityResult.FULL;
        }
        warrants.put(warrant.offender(), warrant);
        setDirty();
        return CapacityResult.OK;
    }

    @Nullable
    public BountyClaimRecord bountyClaim(String claimKey) {
        return claimKey == null ? null : bountyClaims.get(claimKey);
    }

    /**
     * Records a claim only if that key has never been claimed. Returns whether it was recorded.
     *
     * <p>This is the whole anti-double-pay mechanism, so it is one operation rather than a
     * check-then-put a caller could interleave: two kills resolving in the same tick must not both
     * see an absent key and both pay.
     */
    public boolean putBountyClaimIfAbsent(String claimKey, BountyClaimRecord record) {
        if (claimKey == null || record == null || frozen() || bountyClaims.containsKey(claimKey)) {
            return false;
        }
        if (atCapacity(bountyClaims, claimKey, MAX_BOUNTY_CLAIMS, "bounty claim")) {
            return false; // refusing to record the claim is refusing to pay it, which is the safe half
        }
        bountyClaims.put(claimKey, record);
        setDirty();
        return true;
    }

    /** Every claim ever paid. A copy: retention expiry iterates it while removing from it. */
    public Map<String, BountyClaimRecord> bountyClaims() {
        return Map.copyOf(bountyClaims);
    }

    /** Forgets one claim. Only retention expiry does this; nothing else may un-pay a bounty. */
    public void removeBountyClaim(String claimKey) {
        if (claimKey == null || frozen()) {
            return;
        }
        if (bountyClaims.remove(claimKey) != null) {
            setDirty();
        }
    }

    /** Every posted contract. A copy: the board iterates it while invalidating. */
    public Collection<BountyContractRecord> bountyContracts() {
        return List.copyOf(bountyContracts.values());
    }

    public CapacityResult putBountyContract(BountyContractRecord contract) {
        if (contract == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(bountyContracts, contract.contractId(), MAX_BOUNTY_CONTRACTS, "bounty contract")) {
            return CapacityResult.FULL;
        }
        bountyContracts.put(contract.contractId(), contract);
        setDirty();
        return CapacityResult.OK;
    }

    public void removeBountyContract(UUID contractId) {
        if (contractId == null || frozen()) {
            return;
        }
        if (bountyContracts.remove(contractId) != null) {
            setDirty();
        }
    }

    /** The day this fence last restocked, or 0 for one that never has. */
    public long fenceRestockDay(UUID fence) {
        return fence == null ? 0L : fenceRestockDay.getOrDefault(fence, 0L);
    }

    /** Every fence restock day. A copy: the maintenance sweep iterates it while removing from it. */
    public Map<UUID, Long> fenceRestockDays() {
        return Map.copyOf(fenceRestockDay);
    }

    /** Forgets one restock day. Only the maintenance sweep does this, for a villager who is no fence. */
    public void removeFenceRestockDay(UUID fence) {
        if (fence == null || frozen()) {
            return;
        }
        if (fenceRestockDay.remove(fence) != null) {
            setDirty();
        }
    }

    public void setFenceRestockDay(UUID fence, long day) {
        if (fence == null || frozen()) {
            return;
        }
        fenceRestockDay.put(fence, day);
        setDirty();
    }

    /** This fence's persisted stock for the current stocking, or null for one that has never opened. */
    @Nullable
    public FenceStockRecord getFenceStock(UUID fence) {
        return fence == null ? null : fenceStock.get(fence);
    }

    /**
     * Inserts or replaces one fence's stock, and says whether it was kept.
     *
     * <p>Bounded at {@value #MAX_FENCE_STOCK} fences, refusing the insert rather than evicting an
     * existing one: a fence whose counts were dropped would be a fence with infinite stock again,
     * which is the bug this table exists to close. Updating a fence already in the table is always
     * allowed, so a full table stops new fences from opening rather than breaking the ones trading.
     *
     * @return {@link CapacityResult#FULL} when the table is full and this fence is not already in it
     */
    public CapacityResult putFenceStock(FenceStockRecord record) {
        if (record == null || record.fence() == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(fenceStock, record.fence(), MAX_FENCE_STOCK, "fence stock")) {
            return CapacityResult.FULL;
        }
        fenceStock.put(record.fence(), record);
        setDirty();
        return CapacityResult.OK;
    }

    /** Every fence being tracked. A copy: the maintenance sweep iterates it while removing from it. */
    public Set<UUID> fenceStockIds() {
        return Set.copyOf(fenceStock.keySet());
    }

    /** Forgets one fence's stock. The maintenance sweep does this for a villager who is no fence. */
    public void removeFenceStock(UUID fence) {
        if (fence == null || frozen()) {
            return;
        }
        if (fenceStock.remove(fence) != null) {
            setDirty();
        }
    }

    private void indexStolen(StolenGoodsRecord record) {
        List<UUID> ids = stolenByThief.computeIfAbsent(record.thief(), k -> new ArrayList<>());
        if (!ids.contains(record.transactionId())) {
            ids.add(record.transactionId());
        }
    }

    // --- transactions, property escrow, cell journal and quarantine (0.6.0) ---

    /** The receipt for {@code transactionId}, or null when this transfer has never been attempted. */
    @Nullable
    public TransactionReceipt transaction(UUID transactionId) {
        return transactionId == null ? null : transactions.get(transactionId);
    }

    /**
     * Inserts or replaces one receipt.
     *
     * <p>Replacing is the normal case rather than the exception: a transfer writes itself twice, once
     * when the source is debited and once when the outcome is known, and the second write is the whole
     * point of the first.
     */
    public CapacityResult putTransaction(TransactionReceipt receipt) {
        if (receipt == null || receipt.id() == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(transactions, receipt.id(), MAX_TRANSACTIONS, "transaction receipt")) {
            return CapacityResult.FULL;
        }
        transactions.put(receipt.id(), receipt);
        setDirty();
        return CapacityResult.OK;
    }

    /** Reserve capacity across a synchronous inventory/provider call without evicting existing goods. */
    public boolean reserveTheft(UUID id) {
        return !frozen() && id != null && !stolenGoods.containsKey(id)
                && stolenGoods.size() + reservedThefts.size() < MAX_STOLEN_GOODS && reservedThefts.add(id);
    }

    public void finishTheftReservation(UUID id) { reservedThefts.remove(id); }

    /** Forget a reservation only when its caller proved no money moved. */
    public boolean cancelPreparedTransaction(TransactionReceipt expected) {
        if (frozen() || expected == null || expected.state() != TransactionReceipt.State.PREPARED
                || !transactions.remove(expected.id(), expected)) return false;
        setDirty();
        return true;
    }

    /** Every receipt, oldest first. A copy: pruning iterates it while removing from it. */
    public List<TransactionReceipt> transactions() {
        return new ArrayList<>(transactions.values());
    }

    public List<ReconciliationDecision> reconciliationDecisions() { return List.copyOf(reconciliationDecisions.values()); }

    public boolean appendReconciliation(ReconciliationDecision decision) {
        if (frozen() || decision == null || reconciliationDecisions.containsKey(decision.id())
                || reconciliationDecisions.size() >= MAX_RECONCILIATION_DECISIONS) return false;
        reconciliationDecisions.put(decision.id(), decision);
        setDirty();
        return true;
    }

    /**
     * Forgets finished receipts older than the retention window.
     *
     * <p>Only {@link TransactionReceipt.State#terminal()} receipts are eligible. A
     * {@code NEEDS_RECONCILIATION} row is money this mod took and did not deliver, and pruning it
     * would turn a repairable debt into a silent theft however old it got.
     *
     * @return how many were dropped
     */
    public int pruneTransactions(long gameTime) {
        if (frozen()) {
            return 0;
        }
        long horizon = TRANSACTION_RETENTION_DAYS * TICKS_PER_DAY;
        int before = transactions.size();
        var deposits = prisonRecords.bails().stream().filter(b -> b.payer() != null && !b.closed())
                .map(dev.otectus.mcacrime.facility.PrisonBailService::depositId).collect(java.util.stream.Collectors.toSet());
        transactions.values().removeIf(receipt -> receipt.state().terminal()
                && gameTime - receipt.stamp() >= horizon && !deposits.contains(receipt.id()));
        int removed = before - transactions.size();
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    /**
     * Every escrow lot, read-only, for bounded passes that stop early (0.8.0 review F4).
     *
     * <p>A live view: it must not be iterated across anything that closes or adds a lot (delivery,
     * {@link #removePropertyLot}, {@link #putPropertyLot} of a new id). Snapshot what you need first.
     */
    public Collection<PropertyLot> propertyLotsView() {
        return java.util.Collections.unmodifiableCollection(propertyEscrow.values());
    }

    /** Everything still owed to {@code owner}, oldest first. Never null. */

    public List<PropertyLot> propertyEscrowFor(UUID owner) {
        List<PropertyLot> out = new ArrayList<>();
        if (owner == null) {
            return out;
        }
        for (PropertyLot lot : propertyEscrow.values()) {
            if (owner.equals(lot.owner())) {
                out.add(lot);
            }
        }
        return out;
    }

    /** Every lot in the world. A copy: delivery iterates it while removing from it. */
    public List<PropertyLot> propertyEscrow() {
        return new ArrayList<>(propertyEscrow.values());
    }

    public PropertyLot propertyLot(UUID id) { return propertyEscrow.get(id); }

    /** Inserts or replaces one lot. A full escrow refuses, so the caller keeps the ledger row instead. */
    public CapacityResult putPropertyLot(PropertyLot lot) {
        if (lot == null || lot.lotId() == null || frozen()) {
            return CapacityResult.FULL;
        }
        if (atCapacity(propertyEscrow, lot.lotId(), MAX_PROPERTY_ESCROW, "property escrow")) {
            return CapacityResult.FULL;
        }
        propertyEscrow.put(lot.lotId(), lot);
        setDirty();
        return CapacityResult.OK;
    }

    /** Forgets one lot. Only a completed delivery does this. */
    public boolean removePropertyLot(UUID lotId) {
        if (lotId == null || frozen()) {
            return false;
        }
        if (propertyEscrow.remove(lotId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** Cells with blocks still standing, in the order they failed. A copy: the retry removes from it. */
    public List<HoldingCell> pendingCellRestorations() {
        return new ArrayList<>(pendingCellRestorations.values());
    }

    /** The oldest unfinished restoration for this prisoner, when present. */
    @Nullable
    public HoldingCell pendingCellRestoration(UUID prisoner) {
        return pendingCellRestorations.values().stream()
                .filter(cell -> cell.prisoner().equals(prisoner)).findFirst().orElse(null);
    }

    /** Active cells reserve enough journal space to finish restoring after an unload. */
    public boolean hasHoldingCellSpace() {
        return !frozen() && holdingCells.size() + pendingCellRestorations.size() < 2 * MAX_HOLDING_CELLS
                && holdingCells.size() < MAX_HOLDING_CELLS;
    }

    public void putPendingCellRestoration(HoldingCell remains) {
        if (remains == null || remains.prisoner() == null || frozen()) {
            return;
        }
        pendingCellRestorations.put(remains.restorationKey(), remains);
        setDirty();
    }

    public void removePendingCellRestoration(HoldingCell.RestorationKey key) {
        if (key != null && !frozen() && pendingCellRestorations.remove(key) != null) {
            setDirty();
        }
    }

    // --- civic facilities and cell reservations (0.7.3, schema 13) ---

    /**
     * Records or replaces one facility assignment.
     *
     * @return false when the table is full; an existing id may always be replaced
     */
    public boolean putFacility(FacilityAssignment facility) {
        if (facility == null || frozen()
                || atCapacity(facilities, facility.id(), MAX_FACILITIES, "facility assignment")) {
            return false;
        }
        facilities.put(facility.id(), facility);
        setDirty();
        return true;
    }

    /** One assignment by id, or null. */
    @Nullable
    public FacilityAssignment facility(UUID id) {
        return id == null ? null : facilities.get(id);
    }

    /** Every assignment, in the order they were made. A copy. */
    public List<FacilityAssignment> facilities() {
        return new ArrayList<>(facilities.values());
    }

    /** Every assignment with this role. A copy. */
    public List<FacilityAssignment> facilities(@Nullable FacilityRole role) {
        List<FacilityAssignment> out = new ArrayList<>();
        for (FacilityAssignment facility : facilities.values()) {
            if (role == null || facility.role() == role) {
                out.add(facility);
            }
        }
        return out;
    }

    /**
     * Forgets an assignment and every reservation that belonged to it.
     *
     * <p>Both together, always. A reservation whose facility is gone can never be consumed and can
     * never be released by whoever holds its token, so leaving one behind would occupy a slot in a
     * facility that no longer exists for the rest of the save.
     */
    public boolean removeFacility(UUID id) {
        if (id == null || frozen()) {
            return false;
        }
        if (facilities.remove(id) == null) {
            return false;
        }
        cellReservations.values().removeIf(reservation -> reservation.facilityId().equals(id));
        setDirty();
        return true;
    }

    /** Records a reservation. False when the table is full. */
    public boolean putCellReservation(CellReservation reservation) {
        if (reservation == null || frozen()
                || atCapacity(cellReservations, reservation.token(), MAX_CELL_RESERVATIONS,
                        "cell reservation")) {
            return false;
        }
        cellReservations.put(reservation.token(), reservation);
        setDirty();
        return true;
    }

    /** One reservation by token, or null. */
    @Nullable
    public CellReservation cellReservation(UUID token) {
        return token == null ? null : cellReservations.get(token);
    }

    /** Every reservation. A copy. */
    public List<CellReservation> cellReservations() {
        return new ArrayList<>(cellReservations.values());
    }

    /** The live reservations against one facility at {@code now}. A copy. */
    public List<CellReservation> cellReservationsFor(UUID facilityId, long now) {
        List<CellReservation> out = new ArrayList<>();
        if (facilityId == null) {
            return out;
        }
        for (CellReservation reservation : cellReservations.values()) {
            if (reservation.facilityId().equals(facilityId) && reservation.live(now)) {
                out.add(reservation);
            }
        }
        return out;
    }

    /** The live reservation held for one prisoner, or null. */
    @Nullable
    public CellReservation cellReservationForPrisoner(UUID prisoner, long now) {
        if (prisoner == null) {
            return null;
        }
        for (CellReservation reservation : cellReservations.values()) {
            if (reservation.prisoner().equals(prisoner) && reservation.live(now)) {
                return reservation;
            }
        }
        return null;
    }

    /** Drops one reservation by token. */
    public boolean removeCellReservation(UUID token) {
        if (token == null || frozen()) {
            return false;
        }
        if (cellReservations.remove(token) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /**
     * Drops reservations whose lease has run out.
     *
     * @return how many were dropped
     */
    public int pruneCellReservations(long now) {
        if (frozen()) {
            return 0;
        }
        int before = cellReservations.size();
        cellReservations.values().removeIf(reservation -> !reservation.live(now));
        int removed = before - cellReservations.size();
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    // --- explicit property law (0.7.4, schema 14) -------------------------------------------------

    /**
     * Records or replaces one property policy.
     *
     * <p>Replacing by id is how a rule change and the automatic sweep both work: a generated policy
     * carries a derived id, so re-running the sweep rewrites the same row instead of laying a second
     * one beside it.
     *
     * @return false when the table is full; an existing id may always be replaced
     */
    public boolean putPropertyPolicy(PropertyPolicy policy) {
        if (policy == null || frozen()
                || atCapacity(propertyPolicies, policy.id(), MAX_PROPERTY_POLICIES, "property policy")) {
            return false;
        }
        PropertyPolicy previous = propertyPolicies.put(policy.id(), policy);
        if (previous != null) {
            dropContainerIndex(previous);
        }
        indexContainer(policy);
        setDirty();
        return true;
    }

    /** One policy by id, or null. */
    @Nullable
    public PropertyPolicy propertyPolicy(UUID id) {
        return id == null ? null : propertyPolicies.get(id);
    }

    /** Every policy, in the order they were declared. A copy. */
    public List<PropertyPolicy> propertyPolicies() {
        return new ArrayList<>(propertyPolicies.values());
    }

    /**
     * The container policy at one position, or null.
     *
     * <p>A map lookup, deliberately: this is the question the settlement storage hook asks inside
     * another mod's sourcing scan, and it has to cost the same whether a world has one policy or five
     * hundred.
     */
    @Nullable
    public PropertyPolicy propertyPolicyAt(@Nullable ResourceLocation dimension, @Nullable BlockPos pos) {
        if (dimension == null || pos == null) {
            return null;
        }
        UUID id = propertyByContainer.get(containerKey(dimension, pos));
        return id == null ? null : propertyPolicies.get(id);
    }

    /** Every building-scope policy naming this village and building. A copy. */
    public List<PropertyPolicy> propertyPoliciesForBuilding(@Nullable ResourceLocation dimension,
                                                            int villageId, int buildingId) {
        List<PropertyPolicy> out = new ArrayList<>();
        if (dimension == null || villageId < 0 || buildingId < 0) {
            return out;
        }
        for (PropertyPolicy policy : propertyPolicies.values()) {
            if (policy.scope() == PropertyScope.BUILDING && dimension.equals(policy.dimension())
                    && policy.building().villageId() == villageId
                    && policy.building().buildingId() == buildingId) {
                out.add(policy);
            }
        }
        return out;
    }

    /** Forgets a policy. Receipts already written against it are untouched -- they are history. */
    public boolean removePropertyPolicy(UUID id) {
        if (id == null || frozen()) {
            return false;
        }
        PropertyPolicy removed = propertyPolicies.remove(id);
        if (removed == null) {
            return false;
        }
        dropContainerIndex(removed);
        setDirty();
        return true;
    }

    /**
     * Records a loss receipt, keyed by its transfer id.
     *
     * <p>The insert is idempotent by construction: the same committed transfer always derives the same
     * id, so replaying one after a reconnect replaces the row rather than adding a second charge.
     *
     * @return false when the table is full
     */
    public boolean putPropertyReceipt(PropertyReceipt receipt) {
        if (receipt == null || frozen()) {
            return false;
        }
        if (!propertyReceipts.containsKey(receipt.transferId())
                && propertyReceipts.size() >= MAX_PROPERTY_RECEIPTS) {
            evictOldestRestoredPropertyReceipt();
        }
        if (atCapacity(propertyReceipts, receipt.transferId(), MAX_PROPERTY_RECEIPTS,
                "property receipt")) {
            return false;
        }
        propertyReceipts.put(receipt.transferId(), receipt);
        setDirty();
        return true;
    }

    private boolean evictOldestRestoredPropertyReceipt() {
        PropertyReceipt oldest = null;
        for (PropertyReceipt candidate : propertyReceipts.values()) {
            if (candidate.outcome() == dev.otectus.mcacrime.property.PropertyReceipt.Outcome.RESTORED
                    && (oldest == null || candidate.resolvedAt() < oldest.resolvedAt())) {
                oldest = candidate;
            }
        }
        if (oldest != null && propertyReceipts.remove(oldest.transferId()) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** Prunes resolved RESTORED property receipts older than {@code maxAgeTicks}. */
    public int pruneRestoredPropertyReceipts(long now, long maxAgeTicks) {
        if (frozen() || maxAgeTicks < 0L || propertyReceipts.isEmpty()) {
            return 0;
        }
        int removed = 0;
        var it = propertyReceipts.values().iterator();
        while (it.hasNext()) {
            PropertyReceipt candidate = it.next();
            if (candidate.outcome() == dev.otectus.mcacrime.property.PropertyReceipt.Outcome.RESTORED
                    && now >= candidate.resolvedAt()
                    && now - candidate.resolvedAt() >= maxAgeTicks) {
                it.remove();
                removed++;
            }
        }
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    /** Whether a receipt for this transfer already exists. The replay check. */
    public boolean hasPropertyReceipt(@Nullable UUID transferId) {
        return transferId != null && propertyReceipts.containsKey(transferId);
    }

    /** One receipt by transfer id, or null. */
    @Nullable
    public PropertyReceipt propertyReceipt(UUID transferId) {
        return transferId == null ? null : propertyReceipts.get(transferId);
    }

    /** Every receipt. A copy. */
    public List<PropertyReceipt> propertyReceipts() {
        return new ArrayList<>(propertyReceipts.values());
    }

    /** Every outstanding receipt against one actor at one container. A copy. */
    public List<PropertyReceipt> outstandingPropertyReceipts(@Nullable UUID actor,
                                                             @Nullable ResourceLocation dimension,
                                                             @Nullable BlockPos container) {
        List<PropertyReceipt> out = new ArrayList<>();
        if (actor == null) {
            return out;
        }
        for (PropertyReceipt receipt : propertyReceipts.values()) {
            if (!receipt.outstanding() || !actor.equals(receipt.actor())) {
                continue;
            }
            if (dimension != null && !dimension.equals(receipt.dimension())) {
                continue;
            }
            if (container != null && !container.equals(receipt.container())) {
                continue;
            }
            out.add(receipt);
        }
        return out;
    }

    /** Drops one receipt. Only an operator tool and the maintenance sweep ever do. */
    public boolean removePropertyReceipt(UUID transferId) {
        if (transferId == null || frozen()) {
            return false;
        }
        if (propertyReceipts.remove(transferId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    private static String containerKey(ResourceLocation dimension, BlockPos pos) {
        return dimension + "@" + pos.asLong();
    }

    private void indexContainer(PropertyPolicy policy) {
        if (policy.scope() == PropertyScope.CONTAINER && policy.position() != null) {
            propertyByContainer.put(containerKey(policy.dimension(), policy.position()), policy.id());
        }
    }

    private void dropContainerIndex(PropertyPolicy policy) {
        if (policy.scope() == PropertyScope.CONTAINER && policy.position() != null) {
            propertyByContainer.remove(containerKey(policy.dimension(), policy.position()), policy.id());
        }
    }

    // --- civic service contracts (0.7.4, schema 14) -----------------------------------------------

    /**
     * Records or replaces one service contract.
     *
     * <p>Replacing by id is the whole lifecycle: accepting, crediting a unit and completing all write
     * the same contract id back, so a world holds exactly one row per contract however many times it
     * changes state.
     *
     * @return false when the table is full; an existing id may always be replaced
     */
    public boolean putServiceContract(ServiceContract contract) {
        if (contract == null || frozen()
                || atCapacity(serviceContracts, contract.contractId(), MAX_SERVICE_CONTRACTS,
                        "service contract")) {
            return false;
        }
        serviceContracts.put(contract.contractId(), contract);
        setDirty();
        return true;
    }

    /** One contract by id, or null. */
    @Nullable
    public ServiceContract serviceContract(@Nullable UUID contractId) {
        return contractId == null ? null : serviceContracts.get(contractId);
    }

    /** Every contract, in the order they were issued. A copy. */
    public List<ServiceContract> serviceContracts() {
        return new ArrayList<>(serviceContracts.values());
    }

    /** Every contract belonging to one offender, newest last. A copy. */
    public List<ServiceContract> serviceContractsFor(@Nullable UUID offender) {
        List<ServiceContract> out = new ArrayList<>();
        if (offender == null) {
            return out;
        }
        for (ServiceContract contract : serviceContracts.values()) {
            if (offender.equals(contract.offender())) {
                out.add(contract);
            }
        }
        return out;
    }

    /**
     * The one contract this offender still owes work on, or null.
     *
     * <p>One at a time, deliberately. §12.1's anti-farming rules are much easier to hold when an
     * offender cannot hold four contracts crediting each other's outputs, and a settlement offering a
     * second alternative before the first is answered is not offering an alternative at all.
     */
    @Nullable
    public ServiceContract openServiceContractFor(@Nullable UUID offender) {
        if (offender == null) {
            return null;
        }
        for (ServiceContract contract : serviceContracts.values()) {
            if (offender.equals(contract.offender()) && contract.open()) {
                return contract;
            }
        }
        return null;
    }

    /** Forgets a contract. Only an operator tool and the retention sweep ever do. */
    public boolean removeServiceContract(@Nullable UUID contractId) {
        if (contractId == null || frozen()) {
            return false;
        }
        if (serviceContracts.remove(contractId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    // --- royal decrees (0.7.8) ---

    /**
     * Stores a decree, replacing the row with the same id. A new id is refused once the table is full;
     * an existing one may always be updated, so a full table can still end the decrees it holds.
     */
    public boolean putDecree(dev.otectus.mcacrime.decree.Decree decree) {
        if (decree == null || frozen() || atCapacity(decrees, decree.id(), MAX_DECREES, "decree")) {
            return false;
        }
        decrees.put(decree.id(), decree);
        setDirty();
        return true;
    }

    @Nullable
    public dev.otectus.mcacrime.decree.Decree decree(@Nullable UUID id) {
        return id == null ? null : decrees.get(id);
    }

    /** Every decree, open and ended, in issue order. A copy. */
    public List<dev.otectus.mcacrime.decree.Decree> decrees() {
        return new ArrayList<>(decrees.values());
    }

    /** Every decree naming {@code offender}, in issue order. A copy. */
    public List<dev.otectus.mcacrime.decree.Decree> decreesOf(@Nullable UUID offender) {
        List<dev.otectus.mcacrime.decree.Decree> out = new ArrayList<>();
        if (offender == null) {
            return out;
        }
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (offender.equals(decree.offender())) {
                out.add(decree);
            }
        }
        return out;
    }

    /** Whether {@code offender} has any open decree anywhere; the cheap first question a guard scan asks. */
    public boolean hasOpenDecree(@Nullable UUID offender) {
        if (offender == null || decrees.isEmpty()) {
            return false;
        }
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (decree.open() && offender.equals(decree.offender())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The one open royal decree against {@code offender} in {@code community}, if any. External fiscal warrants (0.8.2)
     * are not royal decrees: a ruler's menu, withdrawal and payment never see them; see {@link #openDecrees}.
     */
    public Optional<dev.otectus.mcacrime.decree.Decree> openDecree(@Nullable UUID offender,
                                                                   @Nullable CrimeCommunityKey community) {
        if (offender == null || community == null) {
            return Optional.empty();
        }
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (decree.open() && !decree.isExternal() && offender.equals(decree.offender()) && community.equals(decree.community())) {
                return Optional.of(decree);
            }
        }
        return Optional.empty();
    }

    /** Every open decree, royal first then external, against {@code offender} in {@code community} (guards' view). */
    public List<dev.otectus.mcacrime.decree.Decree> openDecrees(@Nullable UUID offender, @Nullable CrimeCommunityKey community) {
        List<dev.otectus.mcacrime.decree.Decree> royal = new ArrayList<>();
        List<dev.otectus.mcacrime.decree.Decree> external = new ArrayList<>();
        if (offender == null || community == null) {
            return royal;
        }
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (decree.open() && offender.equals(decree.offender()) && community.equals(decree.community())) {
                (decree.isExternal() ? external : royal).add(decree);
            }
        }
        royal.addAll(external);
        return royal;
    }

    /** How many decrees one capital holds open. */
    public int openDecreeCount(@Nullable UUID capitalId) {
        int count = 0;
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (decree.open() && !decree.isExternal() && decree.capitalId().equals(capitalId)) {
                count++;
            }
        }
        return count;
    }

    /** When the most recent ended decree against {@code offender} in {@code community} ended; MIN_VALUE if none. */
    public long lastDecreeEndedAt(@Nullable UUID offender, @Nullable CrimeCommunityKey community) {
        long last = Long.MIN_VALUE;
        if (offender == null || community == null) {
            return last;
        }
        for (dev.otectus.mcacrime.decree.Decree decree : decrees.values()) {
            if (!decree.open() && !decree.isExternal() && offender.equals(decree.offender()) && community.equals(decree.community())) {
                last = Math.max(last, decree.resolvedAt());
            }
        }
        return last;
    }

    /** Whether a new decree id would be refused. */
    public boolean decreeTableFull() {
        return frozen() || decrees.size() >= MAX_DECREES;
    }

    /** Drops ended decrees past the retention window; returns how many went. Open ones are never pruned. */
    public int pruneDecrees(long gameTime) {
        if (frozen() || decrees.isEmpty()) {
            return 0;
        }
        int before = decrees.size();
        decrees.values().removeIf(decree -> !decree.open()
                && gameTime - decree.resolvedAt() > DECREE_RETENTION_TICKS);
        int removed = before - decrees.size();
        if (removed > 0) {
            setDirty();
        }
        return removed;
    }

    /**
     * Sets a row aside instead of discarding it.
     *
     * <p>Called from the load path, before {@code frozen()} could mean anything, so it deliberately
     * does not consult it. Oldest-first eviction past the ceiling: the first bad rows in a file are
     * the ones that say most about how it went wrong.
     */
    public void quarantine(String reason, @Nullable CompoundTag original) {
        CompoundTag entry = new CompoundTag();
        entry.putString("reason", reason == null ? "unknown" : reason);
        if (original != null) {
            entry.put("tag", original.copy());
        }
        quarantine.add(entry);
        while (quarantine.size() > MAX_QUARANTINE) {
            quarantine.remove(0);
            quarantineDropped++;
        }
    }

    /** Every quarantined row, each a {@code {reason, tag}} compound. A copy. */
    public List<CompoundTag> quarantined() {
        List<CompoundTag> out = new ArrayList<>(quarantine.size());
        quarantine.forEach(entry -> out.add(entry.copy()));
        return out;
    }

    public int quarantineCount() {
        return quarantine.size();
    }


    // --- 0.7.5 (schema 15): physical restraints, tethers, detentions, locks ------------------------

    /**
     * Records or replaces what is physically on one subject.
     *
     * <p>Replacing by subject is the whole contract: a subject has exactly one physical state, the
     * state carries its own revision, and an application that lost a race simply loses -- it never
     * lays a second row beside the first.
     *
     * @return false when the store is read-only or the table is full; an existing subject may always
     *         be replaced
     */
    public boolean putPhysicalRestraint(PhysicalRestraintState state) {
        if (state == null || state.subject() == null || frozen()
                || atCapacity(physicalRestraints, state.subject(), MAX_PHYSICAL_RESTRAINTS,
                        "physical restraint")) {
            return false;
        }
        physicalRestraints.put(state.subject(), state);
        setDirty();
        return true;
    }

    /** What is physically on {@code subject}, or null when nothing is. */
    @Nullable
    public PhysicalRestraintState physicalRestraint(@Nullable UUID subject) {
        return subject == null ? null : physicalRestraints.get(subject);
    }

    /** O(1) check used on hot paths (e.g. jump mixin) to avoid lookups when nobody is restrained. */
    public boolean hasPhysicalRestraints() {
        return !physicalRestraints.isEmpty();
    }

    /** Every restrained subject. A copy. */
    public List<PhysicalRestraintState> physicalRestraints() {
        return new ArrayList<>(physicalRestraints.values());
    }

    /** Forgets one subject's physical state entirely. Not a release: the caller decides that. */
    public boolean removePhysicalRestraint(@Nullable UUID subject) {
        if (subject == null || frozen()) {
            return false;
        }
        if (physicalRestraints.remove(subject) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** Records or replaces one tether. */
    public boolean putTether(TetherRecord tether) {
        if (tether == null || tether.id() == null || frozen()
                || atCapacity(tethers, tether.id(), MAX_TETHERS, "tether")) {
            return false;
        }
        tethers.put(tether.id(), tether);
        setDirty();
        return true;
    }

    @Nullable
    public TetherRecord tether(@Nullable UUID id) {
        return id == null ? null : tethers.get(id);
    }

    public List<TetherRecord> tethers() {
        return new ArrayList<>(tethers.values());
    }

    /** Every hold on one subject. A subject may be chained and escorted at once (§3.6 arbitrates). */
    public List<TetherRecord> tethersForSubject(@Nullable UUID subject) {
        List<TetherRecord> out = new ArrayList<>();
        if (subject == null) {
            return out;
        }
        for (TetherRecord tether : tethers.values()) {
            if (subject.equals(tether.subject())) {
                out.add(tether);
            }
        }
        return out;
    }

    public boolean removeTether(@Nullable UUID id) {
        if (id == null || frozen()) {
            return false;
        }
        if (tethers.remove(id) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** Records or replaces one device occupancy. */
    public boolean putDetention(DetentionRecord detention) {
        if (detention == null || detention.id() == null || frozen()
                || atCapacity(detentions, detention.id(), MAX_DETENTIONS, "detention")) {
            return false;
        }
        detentions.put(detention.id(), detention);
        setDirty();
        return true;
    }

    @Nullable
    public DetentionRecord detention(@Nullable UUID id) {
        return id == null ? null : detentions.get(id);
    }

    public List<DetentionRecord> detentions() {
        return new ArrayList<>(detentions.values());
    }

    /** The device holding {@code subject}, or null. One device at a time, by arbitration. */
    @Nullable
    public DetentionRecord detentionForSubject(@Nullable UUID subject) {
        if (subject == null) {
            return null;
        }
        for (DetentionRecord detention : detentions.values()) {
            if (subject.equals(detention.subject())) {
                return detention;
            }
        }
        return null;
    }

    public boolean removeDetention(@Nullable UUID id) {
        if (id == null || frozen()) {
            return false;
        }
        if (detentions.remove(id) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** Records or replaces one lock identity. */
    public boolean putLock(LockRecord lock) {
        if (lock == null || lock.lockId() == null || frozen()
                || atCapacity(locks, lock.lockId(), MAX_LOCKS, "lock")) {
            return false;
        }
        locks.put(lock.lockId(), lock);
        setDirty();
        return true;
    }

    @Nullable
    public LockRecord lock(@Nullable UUID lockId) {
        return lockId == null ? null : locks.get(lockId);
    }

    public List<LockRecord> locks() {
        return new ArrayList<>(locks.values());
    }

    public boolean hasLocks() {
        return !locks.isEmpty();
    }

    /**
     * Forgets a lock.
     *
     * <p>Rare and deliberate: a lock whose block is gone keeps its row, because keys are still bound
     * to it and an operator has to be able to see what they open.
     */
    public boolean removeLock(@Nullable UUID lockId) {
        if (lockId == null || frozen()) {
            return false;
        }
        if (locks.remove(lockId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    // --- sentence kinds (0.7.5 §3.19) --------------------------------------------------------------

    /**
     * What one sentence is. {@code CUSTODIAL} for anything that has never been marked, which is every
     * sentence handed down before this release and nearly every one since.
     */
    public dev.otectus.mcacrime.ledger.SentenceKind sentenceKind(@Nullable UUID sentenceId) {
        dev.otectus.mcacrime.ledger.SentenceKind kind =
                sentenceId == null ? null : sentenceKinds.get(sentenceId);
        return kind == null ? dev.otectus.mcacrime.ledger.SentenceKind.CUSTODIAL : kind;
    }

    /**
     * Records what a sentence is.
     *
     * <p>Only a capital sentence stores a row: {@code CUSTODIAL} removes one instead of writing the
     * default, so a commutation genuinely clears the fact rather than leaving a row that says
     * "custodial" beside one that used to say otherwise.
     *
     * @return false when the store is read-only or the table is full
     */
    public boolean setSentenceKind(@Nullable UUID sentenceId,
                                   @Nullable dev.otectus.mcacrime.ledger.SentenceKind kind) {
        if (sentenceId == null || frozen()) {
            return false;
        }
        if (kind == null || kind == dev.otectus.mcacrime.ledger.SentenceKind.CUSTODIAL) {
            if (sentenceKinds.remove(sentenceId) != null) {
                setDirty();
            }
            return true;
        }
        if (atCapacity(sentenceKinds, sentenceId, MAX_SENTENCE_KINDS, "sentence kind")) {
            return false;
        }
        sentenceKinds.put(sentenceId, kind);
        setDirty();
        return true;
    }

    /** Every sentence with a kind other than custodial. Diagnostics and the capital commands. */
    public Map<UUID, dev.otectus.mcacrime.ledger.SentenceKind> sentenceKinds() {
        return Map.copyOf(sentenceKinds);
    }

    @Nullable
    public dev.otectus.mcacrime.ledger.CapitalPolicy.Decision sentenceDecision(@Nullable UUID sentenceId) {
        return sentenceId == null ? null : sentenceDecisions.get(sentenceId);
    }

    /** Records the one immutable first-bind decision and, when applicable, the executable kind. */
    public boolean recordSentenceDecision(@Nullable UUID sentenceId,
                                          @Nullable dev.otectus.mcacrime.ledger.CapitalPolicy.Decision decision) {
        if (sentenceId == null || decision == null || frozen()) return false;
        dev.otectus.mcacrime.ledger.CapitalPolicy.Decision existing = sentenceDecisions.get(sentenceId);
        if (existing != null) return existing.equals(decision);
        trimOrphanedSentenceDecisions();
        if (atCapacity(sentenceDecisions, sentenceId, MAX_SENTENCE_DECISIONS, "sentence decision")) return false;
        if (decision.capital() && atCapacity(sentenceKinds, sentenceId, MAX_SENTENCE_KINDS, "sentence kind")) return false;
        sentenceDecisions.put(sentenceId, decision);
        if (decision.capital()) sentenceKinds.put(sentenceId, dev.otectus.mcacrime.ledger.SentenceKind.CAPITAL);
        setDirty();
        return true;
    }

    /** Retain auditable decisions while their cases or custody survive; reclaim only true orphans. */
    private void trimOrphanedSentenceDecisions() {
        if (sentenceDecisions.size() < MAX_SENTENCE_DECISIONS) return;
        Set<UUID> live = new HashSet<>();
        custody.values().forEach(held -> live.add(held.getSentenceId()));
        if (sentenceDecisions.keySet().removeIf(id -> !casesBySentenceId.containsKey(id) && !live.contains(id))) {
            setDirty();
            return;
        }
        var rows = sentenceDecisions.keySet().iterator();
        while (rows.hasNext() && sentenceDecisions.size() > MAX_SENTENCE_DECISIONS - 128) {
            UUID id = rows.next();
            if (!live.contains(id) && recordsForSentence(id).stream().noneMatch(CrimeRecord::actionable)) {
                rows.remove();
                setDirty();
            }
        }
    }

    /**
     * The schema whose one-time reconciliation has already run here. 0 means none has.
     *
     * @see #markReconciled(int)
     */
    public int reconciledSchema() {
        return reconciledSchema;
    }

    /** Stamps that the reconciliation for {@code schema} has run. Never goes backwards. */
    public boolean markReconciled(int schema) {
        if (frozen() || schema <= reconciledSchema) {
            return false;
        }
        reconciledSchema = schema;
        setDirty();
        return true;
    }

    /**
     * Files one row under the existing {@code archives} reserved slot.
     *
     * <p>{@code archives} is already carried verbatim across save and load, which is exactly what an
     * archive needs: the data is kept because somebody may need to look at it, not because this build
     * knows what to do with it. The schema 15 reconciliation uses it for retired cuff combinations --
     * they are preserved, and they unlock nothing (§3.18).
     *
     * @return false when the store is read-only or that section is full
     */
    public boolean archive(String section, String key, @Nullable Tag value) {
        if (section == null || section.isBlank() || key == null || key.isBlank() || value == null
                || frozen()) {
            return false;
        }
        CompoundTag archives = reserved.contains("archives", Tag.TAG_COMPOUND)
                ? reserved.getCompound("archives")
                : new CompoundTag();
        CompoundTag bucket = archives.contains(section, Tag.TAG_COMPOUND)
                ? archives.getCompound(section)
                : new CompoundTag();
        if (!bucket.contains(key) && bucket.size() >= MAX_ARCHIVE_ENTRIES) {
            return false;
        }
        bucket.put(key, value.copy());
        archives.put(section, bucket);
        reserved.put("archives", archives);
        setDirty();
        return true;
    }

    /** One archive section, as a copy. Empty when nothing was ever filed there. */
    public CompoundTag archived(String section) {
        if (section == null || !reserved.contains("archives", Tag.TAG_COMPOUND)) {
            return new CompoundTag();
        }
        CompoundTag archives = reserved.getCompound("archives");
        return archives.contains(section, Tag.TAG_COMPOUND) ? archives.getCompound(section).copy()
                : new CompoundTag();
    }

    // --- persistence ---

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        // A store from a newer jar was never parsed; hand it back exactly as found rather than
        // overwriting it with what this build happens to understand.
        if (frozen() && reserved.contains(FUTURE_KEY, Tag.TAG_COMPOUND)) {
            return reserved.getCompound(FUTURE_KEY).copy();
        }

        tag.putInt(CrimeDataMigrations.TAG_SCHEMA, CrimeDataMigrations.CURRENT_SCHEMA);

        CompoundTag villages = new CompoundTag();
        villageReputation.forEach((community, players) -> {
            CompoundTag perPlayer = new CompoundTag();
            players.forEach((uuid, delta) -> perPlayer.putInt(uuid.toString(), delta));
            villages.put(community.asString(), perPlayer);
        });
        tag.put("villageReputation", villages);

        ListTag ledgerList = new ListTag();
        for (CrimeRecord record : ledger.values()) {
            ledgerList.add(record.save());
        }
        tag.put("ledger", ledgerList);

        ListTag anchorList = new ListTag();
        for (JailAnchor anchor : jailAnchors) {
            anchorList.add(anchor.save());
        }
        tag.put("jailRoster", anchorList);

        ListTag cellList = new ListTag();
        for (HoldingCell cell : holdingCells.values()) {
            cellList.add(cell.save());
        }
        tag.put("holdingCells", cellList);

        // Custody table (§2.3): a compound of captiveUuid -> record. Skipped if a newer jar's unrecognised
        // custody shape was stashed into `reserved` (it is re-emitted untouched below instead).
        if (!reserved.contains("custody")) {
            CompoundTag custodyTag = new CompoundTag();
            custody.forEach((uuid, record) -> custodyTag.put(uuid.toString(), record.save()));
            tag.put("custody", custodyTag);
        }

        // Ransom demands (§8.5): victimUuid -> demand; plus the anti-farm cooldown stamps.
        CompoundTag ransomTag = new CompoundTag();
        ransoms.forEach((victim, state) -> ransomTag.put(victim.toString(), state.save()));
        tag.put("ransoms", ransomTag);
        CompoundTag cooldownTag = new CompoundTag();
        ransomCooldowns.forEach(cooldownTag::putLong);
        tag.put("ransomCooldowns", cooldownTag);

        // Capital sentences only (§3.19): a custodial sentence is the default and writes nothing, so
        // an ordinary world's file is byte-for-byte what it was before this feature existed.
        CompoundTag kindTag = new CompoundTag();
        sentenceKinds.forEach((sentenceId, kind) -> kindTag.putString(sentenceId.toString(), kind.name()));
        if (!kindTag.isEmpty()) {
            tag.put("sentenceKinds", kindTag);
        }
        CompoundTag decisionTag = new CompoundTag();
        sentenceDecisions.forEach((sentenceId, decision) -> decisionTag.put(sentenceId.toString(), saveSentenceDecision(decision)));
        if (!decisionTag.isEmpty()) tag.put("sentenceDecisions", decisionTag);

        CompoundTag profileTag = new CompoundTag();
        villagerProfiles.forEach((uuid, profile) -> profileTag.put(uuid.toString(), profile.save()));
        tag.put("villagerProfiles", profileTag);
        CompoundTag counterTag = new CompoundTag();
        actionCounters.forEach(counterTag::putLong);
        tag.put("actionCounters", counterTag);
        CompoundTag treasuryTag = new CompoundTag();
        villageTreasuries.forEach(treasuryTag::putLong);
        tag.put("villageTreasuries", treasuryTag);
        if (!npcRansomEscrow.isEmpty()) {
            CompoundTag escrowTag = new CompoundTag();
            npcRansomEscrow.forEach((uuid, balance) -> escrowTag.putLong(uuid.toString(), balance));
            tag.put("npcRansomEscrow", escrowTag);
        }
        ListTag receiptTag = new ListTag();
        transactionReceipts.forEach(id -> {
            CompoundTag receipt = new CompoundTag();
            receipt.putUUID("id", id);
            receiptTag.add(receipt);
        });
        tag.put("transactionReceipts", receiptTag);

        ListTag observationList = new ListTag();
        observations.values().forEach(observation -> observationList.add(observation.save()));
        tag.put("observations", observationList);
        ListTag reportList = new ListTag();
        reports.values().forEach(report -> reportList.add(report.save()));
        tag.put("reports", reportList);

        ListTag outboxList = new ListTag();
        outbox.values().forEach(operation -> outboxList.add(operation.save()));
        tag.put("outbox", outboxList);
        ListTag deadList = new ListTag();
        deadLetters.forEach(operation -> deadList.add(operation.save()));
        tag.put("deadLetters", deadList);

        CompoundTag dedupeTag = new CompoundTag();
        dedupe.forEach((player, entries) -> {
            CompoundTag perPlayer = new CompoundTag();
            entries.forEach((key, entry) -> perPlayer.put(key, entry.save()));
            dedupeTag.put(player.toString(), perPlayer);
        });
        tag.put("dedupe", dedupeTag);

        ListTag criminalList = new ListTag();
        criminalVillagers.values().forEach(record -> criminalList.add(record.save()));
        tag.put("criminalVillagers", criminalList);
        // Optional: a world with no accomplices writes an empty list, and an older jar that does not
        // know the key keeps it verbatim through the reserved-tag path rather than dropping it.
        ListTag accompliceList = new ListTag();
        accomplices.values().forEach(record -> accompliceList.add(record.save()));
        tag.put("accomplices", accompliceList);
        ListTag stolenList = new ListTag();
        // The only collection whose entries need the registry provider: an item's components hold
        // registry references, so the stack tag cannot be written without one.
        stolenGoods.values().forEach(record -> stolenList.add(record.save(provider)));
        tag.put("stolenGoods", stolenList);
        ListTag warrantList = new ListTag();
        warrants.values().forEach(warrant -> warrantList.add(warrant.save()));
        tag.put("warrants", warrantList);
        ListTag claimList = new ListTag();
        bountyClaims.forEach((key, record) -> {
            CompoundTag entry = record.save();
            entry.putString("claimKey", key);
            claimList.add(entry);
        });
        tag.put("bountyClaims", claimList);
        ListTag contractList = new ListTag();
        bountyContracts.values().forEach(contract -> contractList.add(contract.save()));
        tag.put("bountyContracts", contractList);
        CompoundTag restockTag = new CompoundTag();
        fenceRestockDay.forEach((fence, day) -> restockTag.putLong(fence.toString(), day));
        tag.put("fenceRestockDay", restockTag);
        ListTag stockList = new ListTag();
        fenceStock.values().forEach(record -> stockList.add(record.save()));
        tag.put("fenceStock", stockList);

        // 0.6.0 collections. Each is absent rather than empty in a world that has never needed one.
        ListTag transactionList = new ListTag();
        transactions.values().forEach(receipt -> transactionList.add(receipt.save()));
        tag.put("transactions", transactionList);
        ListTag decisions = new ListTag();
        reconciliationDecisions.values().forEach(decision -> decisions.add(decision.save()));
        tag.put("reconciliationDecisions", decisions);
        ListTag escrowList = new ListTag();
        propertyEscrow.values().forEach(lot -> escrowList.add(lot.save(provider)));
        tag.put("propertyEscrow", escrowList);
        ListTag pendingCellList = new ListTag();
        pendingCellRestorations.values().forEach(cell -> pendingCellList.add(cell.save()));
        tag.put("pendingCellRestorations", pendingCellList);

        // 0.7.3 (schema 13) collections. Both are empty in every world that has never had a facility
        // assigned, which is why the v12 -> v13 migration writes nothing: absent already reads as empty.
        ListTag facilityList = new ListTag();
        facilities.values().forEach(facility -> facilityList.add(facility.save()));
        tag.put("facilities", facilityList);
        ListTag reservationList = new ListTag();
        cellReservations.values().forEach(reservation -> reservationList.add(reservation.save()));
        tag.put("cellReservations", reservationList);

        // 0.7.4 (schema 14) collections. Both are empty in every world where nobody has claimed a
        // container, which is why the v13 -> v14 migration writes nothing: absent already reads as empty.
        ListTag policyList = new ListTag();
        propertyPolicies.values().forEach(policy -> policyList.add(policy.save()));
        tag.put("propertyPolicies", policyList);
        ListTag receiptList = new ListTag();
        propertyReceipts.values().forEach(receipt -> receiptList.add(receipt.save()));
        tag.put("propertyReceipts", receiptList);
        ListTag serviceContractList = new ListTag();
        serviceContracts.values().forEach(contract -> serviceContractList.add(contract.save()));
        tag.put("serviceContracts", serviceContractList);
        // 0.7.8 (schema 17). Absent in every world written before this release, and absent reads as empty.
        ListTag decreeList = new ListTag();
        ListTag externalList = new ListTag();
        // External fiscal warrants (0.8.2) are kept apart, so an older MCA: Crime never reads one as a royal decree.
        decrees.values().forEach(decree -> (decree.isExternal() ? externalList : decreeList).add(decree.save()));
        tag.put("decrees", decreeList);
        tag.put("externalDecrees", externalList);
        tag.put("externalWarrantState", externalWarrants.save());
        // 0.8.0 review (schema 19). Absent in every older world; the 18->19 step writes the legacy policy.
        permanentJailStore.save(tag);
        prisonRecords.save(tag);
        guardStore.save(tag);
        npcCrimeStore.save(tag);
        evidenceStore.save(tag);
        caseManagementStore.save(tag);
        bountyPursuitStore.save(tag);

        // 0.7.5 (schema 15) physical state. Each list is skipped when a newer jar's unrecognised shape
        // for it was stashed into `reserved` on load -- that copy is re-emitted verbatim below instead,
        // exactly as the custody table has done since 0.6.0.
        //
        // No HolderLookup.Provider is threaded into these rows: an applied restraint's item snapshot is
        // held as the tag ItemStack.saveOptional already produced, exactly as StolenGoodsRecord holds a
        // stolen stack, so the persistence path copies bytes and only AppliedRestraint.stack(provider)
        // needs a registry.
        if (!reserved.contains("physicalRestraints")) {
            ListTag physicalList = new ListTag();
            physicalRestraints.values().forEach(state -> physicalList.add(state.save()));
            tag.put("physicalRestraints", physicalList);
        }
        if (!reserved.contains("tethers")) {
            ListTag tetherList = new ListTag();
            tethers.values().forEach(tether -> tetherList.add(tether.save()));
            tag.put("tethers", tetherList);
        }
        if (!reserved.contains("detentions")) {
            ListTag detentionList = new ListTag();
            detentions.values().forEach(detention -> detentionList.add(detention.save()));
            tag.put("detentions", detentionList);
        }
        if (!reserved.contains("locks")) {
            ListTag lockList = new ListTag();
            locks.values().forEach(lock -> lockList.add(lock.save()));
            tag.put("locks", lockList);
        }
        // Written only once it has happened: absent reads as "the reconciliation has not run", which
        // is the truth for every world written before 0.7.5.
        if (reconciledSchema > 0) {
            tag.putInt("reconciledSchema", reconciledSchema);
        }
        // Written back exactly as it was read. A row nobody can parse is still a row somebody's
        // history is in, and the one thing worse than not loading it is losing it.
        ListTag quarantineList = new ListTag();
        quarantine.forEach(entry -> quarantineList.add(entry.copy()));
        tag.put("quarantine", quarantineList);

        tag.put("crimeNews", news.save());
        // Re-emit reserved later-phase slots untouched (bounties, plus any stashed-for-forward-compat tag).
        for (String key : reserved.getAllKeys()) {
            tag.put(key, reserved.get(key).copy());
        }
        // Everything above is now what goes to disk. Anything an at-most-once delivery claimed before
        // this point is therefore durable once this save completes (integration/TownsteadChronicles).
        saveEpoch++;
        return tag;
    }

    /** How many times this data has been serialised in this session. Never persisted. */
    private transient long saveEpoch;

    /**
     * Incremented each time this data is written. A claim recorded at epoch {@code n} is on disk once the
     * epoch has moved past {@code n}, which is how a delivery that must happen at most once knows it may
     * now act without risking a replay after a crash.
     */
    public long saveEpoch() {
        return saveEpoch;
    }

    /** Pending operations bound for one target, in no particular order. A short scan over a bounded map. */
    public List<CrimeIntegrationOperation> pendingOperations(net.minecraft.resources.ResourceLocation target) {
        List<CrimeIntegrationOperation> out = new ArrayList<>();
        for (CrimeIntegrationOperation operation : outbox.values()) {
            if (operation.status() == CrimeIntegrationOperation.Status.PENDING && operation.target().equals(target)) {
                out.add(operation);
            }
        }
        return out;
    }

    public static CrimeWorldData load(CompoundTag raw, HolderLookup.Provider provider) {
        CrimeWorldData data = new CrimeWorldData();

        int schema = CrimeDataMigrations.schemaOf(raw);
        if (schema > CrimeDataMigrations.CURRENT_SCHEMA) {
            // Written by a newer jar. Parsing it would mean guessing at structures we do not know,
            // and saving what we guessed would destroy them. Park the whole thing and refuse writes.
            data.fromTheFuture = true;
            data.reserved.put(FUTURE_KEY, raw.copy());
            McaCrime.LOGGER.warn("MCA: Crime data is schema {} but this build understands {}. The store has been "
                            + "left completely untouched and no crime state will be written this session. "
                            + "Update MCA: Crime, or restore a backup taken before the newer version ran.",
                    schema, CrimeDataMigrations.CURRENT_SCHEMA);
            return data;
        }

        try {
            readInto(data, CrimeDataMigrations.migrate(raw), provider);
        } catch (Throwable t) {
            // Not the per-row skip below: this is the migration or the outer shape failing, which
            // means what is in memory bears no relation to what is on disk. Park the file verbatim and
            // run the session read-only rather than saving a partial reading over the real thing.
            data.loadFailed = true;
            data.reserved.put(FUTURE_KEY, raw.copy());
            McaCrime.LOGGER.error("MCA: Crime could not read its world data. The file has been left "
                    + "untouched and no crime state will be written this session.", t);
        }
        return data;
    }

    /** Everything that can be read row by row. Throwing here fails the whole load; skipping does not. */
    private static void readInto(CrimeWorldData data, CompoundTag tag, HolderLookup.Provider provider) {
        CompoundTag villages = tag.getCompound("villageReputation");
        for (String communityKey : villages.getAllKeys()) {
            Optional<CrimeCommunityKey> community = CrimeCommunityKey.tryParse(communityKey);
            if (community.isEmpty()) {
                continue; // skip a malformed community key
            }
            CompoundTag perPlayer = villages.getCompound(communityKey);
            Map<UUID, Integer> players = new LinkedHashMap<>();
            for (String uuidKey : perPlayer.getAllKeys()) {
                try {
                    players.put(UUID.fromString(uuidKey), perPlayer.getInt(uuidKey));
                } catch (IllegalArgumentException e) {
                    // skip a malformed UUID key
                }
            }
            if (!players.isEmpty()) {
                data.villageReputation.put(community.get(), players);
            }
        }

        ListTag ledgerList = tag.getList("ledger", Tag.TAG_COMPOUND);
        int repairedDuplicates = 0;
        for (int i = 0; i < ledgerList.size(); i++) {
            CrimeRecord record;
            try {
                record = CrimeRecord.load(ledgerList.getCompound(i));
            } catch (RuntimeException e) {
                // Set aside rather than dropped: a case nobody can parse is still a case.
                data.quarantine("ledger: " + e.getMessage(), ledgerList.getCompound(i));
                continue;
            }
            if (data.ledger.containsKey(record.id())) {
                // Two rows claiming one id: keep the first as canonical and give the later one a
                // derived id, so both survive and the ledger stays addressable. Derived rather than
                // random so the same file always repairs to the same ids.
                record = record
                        .withId(deriveRepairId(record.id(), ++repairedDuplicates))
                        .withContext(CrimeContext.DUPLICATE_ID_REPAIRED, record.id().toString());
            }
            data.ledger.put(record.id(), record);
            data.byOffender.computeIfAbsent(record.offender(), k -> new ArrayList<>()).add(record.id());
            data.indexCaseDerived(record);
        }
        if (repairedDuplicates > 0) {
            McaCrime.LOGGER.warn("MCA: Crime found {} crime record(s) sharing an id with an earlier record. "
                    + "The first of each was kept as-is and the later ones re-identified deterministically; "
                    + "their original id is recorded in each record's context.", repairedDuplicates);
        }

        ListTag anchorList = tag.getList("jailRoster", Tag.TAG_COMPOUND);
        for (int i = 0; i < anchorList.size(); i++) {
            JailAnchor anchor = JailAnchor.load(anchorList.getCompound(i));
            if (anchor != null) {
                data.jailAnchors.add(anchor);
            }
        }

        ListTag cellList = tag.getList("holdingCells", Tag.TAG_COMPOUND);
        for (int i = 0; i < cellList.size(); i++) {
            HoldingCell cell = HoldingCell.load(cellList.getCompound(i));
            if (cell != null) {
                data.holdingCells.put(cell.prisoner(), cell);
            }
        }

        // Custody table. Forward-compat: parse the expected compound-of-records shape (skipping malformed
        // entries); an unrecognised shape (a newer jar) is preserved verbatim in `reserved` and re-emitted.
        if (tag.contains("custody", Tag.TAG_COMPOUND)) {
            CompoundTag custodyTag = tag.getCompound("custody");
            for (String key : custodyTag.getAllKeys()) {
                try {
                    data.custody.put(UUID.fromString(key), CustodyRecord.load(custodyTag.getCompound(key)));
                } catch (RuntimeException e) {
                    data.quarantine("custody: " + e.getMessage(), custodyTag.getCompound(key));
                }
            }
        } else if (tag.contains("custody")) {
            data.reserved.put("custody", tag.get("custody").copy());
        }

        CompoundTag ransomTag = tag.getCompound("ransoms");
        for (String key : ransomTag.getAllKeys()) {
            try {
                data.ransoms.put(UUID.fromString(key), RansomState.load(ransomTag.getCompound(key)));
            } catch (RuntimeException e) {
                data.quarantine("ransom: " + e.getMessage(), ransomTag.getCompound(key));
            }
        }
        CompoundTag cooldownTag = tag.getCompound("ransomCooldowns");
        for (String key : cooldownTag.getAllKeys()) {
            data.ransomCooldowns.put(key, cooldownTag.getLong(key));
        }
        CompoundTag kindTag = tag.getCompound("sentenceKinds");
        for (String key : kindTag.getAllKeys()) {
            try {
                dev.otectus.mcacrime.ledger.SentenceKind kind =
                        dev.otectus.mcacrime.ledger.SentenceKind.parseOr(kindTag.getString(key),
                                dev.otectus.mcacrime.ledger.SentenceKind.CUSTODIAL);
                if (kind != dev.otectus.mcacrime.ledger.SentenceKind.CUSTODIAL) {
                    data.sentenceKinds.put(UUID.fromString(key), kind);
                }
            } catch (RuntimeException e) {
                data.quarantine("sentence kind: " + e.getMessage(), kindTag);
            }
        }
        CompoundTag decisionTag = tag.getCompound("sentenceDecisions");
        for (String key : decisionTag.getAllKeys()) {
            try {
                dev.otectus.mcacrime.ledger.CapitalPolicy.Decision decision = loadSentenceDecision(decisionTag.getCompound(key));
                if (decision != null && data.sentenceDecisions.size() < MAX_SENTENCE_DECISIONS) {
                    data.sentenceDecisions.put(UUID.fromString(key), decision);
                }
            } catch (RuntimeException e) {
                data.quarantine("sentence decision: " + e.getMessage(), decisionTag.getCompound(key));
            }
        }

        CompoundTag profileTag = tag.getCompound("villagerProfiles");
        for (String key : profileTag.getAllKeys()) {
            try {
                VillagerCrimeProfile profile = VillagerCrimeProfile.load(profileTag.getCompound(key));
                if (profile != null) data.villagerProfiles.put(UUID.fromString(key), profile);
            } catch (RuntimeException e) {
                data.quarantine("villager profile: " + e.getMessage(), profileTag.getCompound(key));
            }
        }
        CompoundTag counterTag = tag.getCompound("actionCounters");
        counterTag.getAllKeys().forEach(key -> data.actionCounters.put(key, Math.max(0L, counterTag.getLong(key))));
        CompoundTag treasuryTag = tag.getCompound("villageTreasuries");
        treasuryTag.getAllKeys().forEach(key -> data.villageTreasuries.put(key, Math.max(0L, treasuryTag.getLong(key))));
        if (tag.contains("npcRansomEscrow", Tag.TAG_COMPOUND)) {
            CompoundTag escrowTag = tag.getCompound("npcRansomEscrow");
            for (String key : escrowTag.getAllKeys()) {
                try {
                    long bal = Math.max(0L, escrowTag.getLong(key));
                    if (bal > 0L) {
                        data.npcRansomEscrow.put(UUID.fromString(key), bal);
                    }
                } catch (IllegalArgumentException ignored) {
                    data.quarantine("npc ransom escrow: " + key, escrowTag);
                }
            }
        }
        ListTag receiptTag = tag.getList("transactionReceipts", Tag.TAG_COMPOUND);
        for (int i = 0; i < receiptTag.size(); i++) {
            CompoundTag receipt = receiptTag.getCompound(i);
            if (receipt.hasUUID("id")) data.transactionReceipts.add(receipt.getUUID("id"));
        }

        ListTag observationList = tag.getList("observations", Tag.TAG_COMPOUND);
        for (int i = 0; i < observationList.size(); i++) {
            try {
                CrimeObservation observation = CrimeObservation.load(observationList.getCompound(i));
                if (!data.observations.containsKey(observation.observationId())) {
                    data.observations.put(observation.observationId(), observation);
                    data.observationsByObserver
                            .computeIfAbsent(observation.observerId(), k -> new ArrayList<>())
                            .add(observation.observationId());
                }
            } catch (RuntimeException e) {
                data.quarantine("observation: " + e.getMessage(), observationList.getCompound(i));
            }
        }
        ListTag reportList = tag.getList("reports", Tag.TAG_COMPOUND);
        for (int i = 0; i < reportList.size(); i++) {
            try {
                CrimeReport report = CrimeReport.load(reportList.getCompound(i));
                if (!data.reports.containsKey(report.reportId())) {
                    data.reports.put(report.reportId(), report);
                    if (report.suspectId() != null) {
                        data.reportsBySuspect.computeIfAbsent(report.suspectId(), k -> new ArrayList<>())
                                .add(report.reportId());
                    }
                    data.reportsByIncident.computeIfAbsent(report.incidentId(), k -> new ArrayList<>())
                            .add(report.reportId());
                }
            } catch (RuntimeException e) {
                data.quarantine("report: " + e.getMessage(), reportList.getCompound(i));
            }
        }

        ListTag outboxList = tag.getList("outbox", Tag.TAG_COMPOUND);
        for (int i = 0; i < outboxList.size(); i++) {
            CrimeIntegrationOperation operation = CrimeIntegrationOperation.load(outboxList.getCompound(i));
            if (operation != null) {
                data.outbox.put(operation.operationId(), operation);
            }
        }
        ListTag deadList = tag.getList("deadLetters", Tag.TAG_COMPOUND);
        for (int i = 0; i < deadList.size(); i++) {
            CrimeIntegrationOperation operation = CrimeIntegrationOperation.load(deadList.getCompound(i));
            if (operation != null) {
                data.deadLetters.add(operation);
            }
        }

        CompoundTag dedupeTag = tag.getCompound("dedupe");
        for (String playerKey : dedupeTag.getAllKeys()) {
            UUID player;
            try {
                player = UUID.fromString(playerKey);
            } catch (IllegalArgumentException e) {
                continue;
            }
            CompoundTag perPlayer = dedupeTag.getCompound(playerKey);
            Map<String, DedupeEntry> entries = new LinkedHashMap<>();
            for (String key : perPlayer.getAllKeys()) {
                try {
                    entries.put(key, DedupeEntry.load(perPlayer.getCompound(key)));
                } catch (RuntimeException e) {
                    data.quarantine("dedupe: " + e.getMessage(), perPlayer.getCompound(key));
                }
            }
            if (!entries.isEmpty()) {
                data.dedupe.put(player, entries);
            }
        }

        // 0.5.1 collections. Every one of them defaults to empty when absent -- a schema-6 world simply
        // has no criminals, no warrants and no stolen goods, which is the truthful answer rather than
        // something to synthesise. Each is capped, and each reports at most one line however many
        // entries are bad: a corrupt file must not be able to write thousands of lines into a log.
        ListTag criminalList = tag.getList("criminalVillagers", Tag.TAG_COMPOUND);
        int badCriminals = 0;
        for (int i = 0; i < criminalList.size(); i++) {
            try {
                CriminalVillagerRecord record = CriminalVillagerRecord.load(criminalList.getCompound(i));
                data.criminalVillagers.put(record.villager(), record);
            } catch (RuntimeException e) {
                badCriminals++;
                data.quarantine("criminal villager: " + e.getMessage(), criminalList.getCompound(i));
            }
        }
        warnSkipped("criminal villager record", badCriminals);
        warnOverflow("criminal villager", data.criminalVillagers.size(), MAX_CRIMINAL_VILLAGERS);

        // Absent on every world written before 0.7.0, which reads as "nobody has ever been an
        // accomplice" -- the truthful answer rather than something to synthesise.
        ListTag accompliceList = tag.getList("accomplices", Tag.TAG_COMPOUND);
        int badAccomplices = 0;
        for (int i = 0; i < accompliceList.size(); i++) {
            try {
                AccompliceRecord record = AccompliceRecord.load(accompliceList.getCompound(i));
                data.accomplices.put(record.villager(), record);
            } catch (RuntimeException e) {
                badAccomplices++;
                data.quarantine("accomplice: " + e.getMessage(), accompliceList.getCompound(i));
            }
        }
        warnSkipped("accomplice record", badAccomplices);
        warnOverflow("accomplice", data.accomplices.size(), MAX_ACCOMPLICES);

        ListTag stolenList = tag.getList("stolenGoods", Tag.TAG_COMPOUND);
        int badStolen = 0;
        for (int i = 0; i < stolenList.size(); i++) {
            try {
                StolenGoodsRecord record = StolenGoodsRecord.load(provider, stolenList.getCompound(i));
                data.legacyStolenGoodsCustody |= record.custody() == StolenGoodsRecord.Custody.LEGACY;
                data.stolenGoods.put(record.transactionId(), record);
                data.indexStolen(record);
            } catch (RuntimeException e) {
                badStolen++;
                data.quarantine("stolen goods: " + e.getMessage(), stolenList.getCompound(i));
            }
        }
        warnSkipped("stolen goods record", badStolen);
        warnOverflow("stolen goods", data.stolenGoods.size(), MAX_STOLEN_GOODS);

        ListTag warrantList = tag.getList("warrants", Tag.TAG_COMPOUND);
        int badWarrants = 0;
        for (int i = 0; i < warrantList.size(); i++) {
            try {
                Warrant warrant = Warrant.load(warrantList.getCompound(i));
                data.warrants.put(warrant.offender(), warrant);
            } catch (RuntimeException e) {
                badWarrants++;
                data.quarantine("warrant: " + e.getMessage(), warrantList.getCompound(i));
            }
        }
        warnSkipped("warrant", badWarrants);
        warnOverflow("warrant", data.warrants.size(), MAX_WARRANTS);

        ListTag claimList = tag.getList("bountyClaims", Tag.TAG_COMPOUND);
        int badClaims = 0;
        for (int i = 0; i < claimList.size(); i++) {
            try {
                CompoundTag entry = claimList.getCompound(i);
                BountyClaimRecord record = BountyClaimRecord.load(entry);
                String key = entry.contains("claimKey")
                        ? entry.getString("claimKey")
                        : record.target() + "/" + record.warrantId() + "/" + record.revision();
                data.bountyClaims.put(key, record);
            } catch (RuntimeException e) {
                badClaims++;
                data.quarantine("bounty claim: " + e.getMessage(), claimList.getCompound(i));
            }
        }
        warnSkipped("bounty claim", badClaims);
        warnOverflow("bounty claim", data.bountyClaims.size(), MAX_BOUNTY_CLAIMS);

        ListTag contractList = tag.getList("bountyContracts", Tag.TAG_COMPOUND);
        int badContracts = 0;
        for (int i = 0; i < contractList.size(); i++) {
            try {
                BountyContractRecord contract = BountyContractRecord.load(contractList.getCompound(i));
                data.bountyContracts.put(contract.contractId(), contract);
            } catch (RuntimeException e) {
                badContracts++;
                data.quarantine("bounty contract: " + e.getMessage(), contractList.getCompound(i));
            }
        }
        warnSkipped("bounty contract", badContracts);
        warnOverflow("bounty contract", data.bountyContracts.size(), MAX_BOUNTY_CONTRACTS);

        CompoundTag restockTag = tag.getCompound("fenceRestockDay");
        int badRestocks = 0;
        for (String key : restockTag.getAllKeys()) {
            try {
                data.fenceRestockDay.put(UUID.fromString(key), Math.max(0L, restockTag.getLong(key)));
            } catch (IllegalArgumentException e) {
                badRestocks++; // a bare key with no compound behind it; there is nothing to set aside
            }
        }
        warnSkipped("fence restock stamp", badRestocks);
        warnOverflow("fence restock stamp", data.fenceRestockDay.size(), MAX_FENCE_RESTOCK_DAYS);

        ListTag stockList = tag.getList("fenceStock", Tag.TAG_COMPOUND);
        int badStock = 0;
        for (int i = 0; i < stockList.size(); i++) {
            try {
                FenceStockRecord record = FenceStockRecord.load(stockList.getCompound(i));
                data.fenceStock.put(record.fence(), record);
            } catch (RuntimeException e) {
                badStock++;
                data.quarantine("fence stock: " + e.getMessage(), stockList.getCompound(i));
            }
        }
        warnSkipped("fence stock record", badStock);
        warnOverflow("fence stock", data.fenceStock.size(), MAX_FENCE_STOCK);

        // 0.6.0 collections. Absent reads as empty on every world written before this release.
        ListTag transactionList = tag.getList("transactions", Tag.TAG_COMPOUND);
        int badTransactions = 0;
        for (int i = 0; i < transactionList.size(); i++) {
            try {
                TransactionReceipt receipt = TransactionReceipt.load(transactionList.getCompound(i));
                data.transactions.put(receipt.id(), receipt);
            } catch (RuntimeException e) {
                badTransactions++;
                data.quarantine("transaction receipt: " + e.getMessage(), transactionList.getCompound(i));
            }
        }
        warnSkipped("transaction receipt", badTransactions);
        warnOverflow("transaction receipt", data.transactions.size(), MAX_TRANSACTIONS);
        ListTag decisions = tag.getList("reconciliationDecisions", Tag.TAG_COMPOUND);
        for (int i = 0; i < decisions.size(); i++) {
            try {
                var decision = ReconciliationDecision.load(decisions.getCompound(i));
                data.reconciliationDecisions.put(decision.id(), decision);
            } catch (RuntimeException failure) {
                data.quarantine("reconciliation decision: " + failure.getMessage(), decisions.getCompound(i));
            }
        }
        warnOverflow("reconciliation decision", data.reconciliationDecisions.size(), MAX_RECONCILIATION_DECISIONS);

        ListTag escrowList = tag.getList("propertyEscrow", Tag.TAG_COMPOUND);
        int badLots = 0;
        for (int i = 0; i < escrowList.size(); i++) {
            try {
                PropertyLot lot = PropertyLot.load(provider, escrowList.getCompound(i));
                data.propertyEscrow.put(lot.lotId(), lot);
            } catch (RuntimeException e) {
                badLots++;
                data.quarantine("property lot: " + e.getMessage(), escrowList.getCompound(i));
            }
        }
        warnSkipped("property lot", badLots);
        warnOverflow("property escrow", data.propertyEscrow.size(), MAX_PROPERTY_ESCROW);

        ListTag pendingCellList = tag.getList("pendingCellRestorations", Tag.TAG_COMPOUND);
        for (int i = 0; i < pendingCellList.size(); i++) {
            HoldingCell remains = HoldingCell.load(pendingCellList.getCompound(i));
            if (remains != null) {
                data.pendingCellRestorations.put(remains.restorationKey(), remains);
            } else {
                data.quarantine("pending cell restoration", pendingCellList.getCompound(i));
            }
        }

        ListTag facilityList = tag.getList("facilities", Tag.TAG_COMPOUND);
        for (int i = 0; i < facilityList.size(); i++) {
            FacilityAssignment facility = FacilityAssignment.load(facilityList.getCompound(i));
            if (facility != null) {
                data.facilities.put(facility.id(), facility);
            } else {
                data.quarantine("facility assignment", facilityList.getCompound(i));
            }
        }
        warnOverflow("facility assignment", data.facilities.size(), MAX_FACILITIES);

        ListTag reservationList = tag.getList("cellReservations", Tag.TAG_COMPOUND);
        for (int i = 0; i < reservationList.size(); i++) {
            CellReservation reservation = CellReservation.load(reservationList.getCompound(i));
            // A reservation whose facility did not survive the load is dropped rather than quarantined:
            // it is a lease on a slot that no longer exists, and keeping it would hold that slot for a
            // facility nothing can reach.
            if (reservation != null && data.facilities.containsKey(reservation.facilityId())) {
                data.cellReservations.put(reservation.token(), reservation);
            } else if (reservation == null) {
                data.quarantine("cell reservation", reservationList.getCompound(i));
            }
        }
        warnOverflow("cell reservation", data.cellReservations.size(), MAX_CELL_RESERVATIONS);

        ListTag policyList = tag.getList("propertyPolicies", Tag.TAG_COMPOUND);
        for (int i = 0; i < policyList.size(); i++) {
            PropertyPolicy policy = PropertyPolicy.load(policyList.getCompound(i));
            if (policy != null) {
                data.propertyPolicies.put(policy.id(), policy);
                data.indexContainer(policy);
            } else {
                // Quarantined rather than dropped: a policy nobody can parse is still the reason a
                // container was protected, and an operator has to be able to see that it was there.
                data.quarantine("property policy", policyList.getCompound(i));
            }
        }
        warnOverflow("property policy", data.propertyPolicies.size(), MAX_PROPERTY_POLICIES);

        ListTag receiptList = tag.getList("propertyReceipts", Tag.TAG_COMPOUND);
        for (int i = 0; i < receiptList.size(); i++) {
            PropertyReceipt receipt = PropertyReceipt.load(receiptList.getCompound(i));
            if (receipt != null) {
                data.propertyReceipts.put(receipt.transferId(), receipt);
            } else {
                data.quarantine("property receipt", receiptList.getCompound(i));
            }
        }
        warnOverflow("property receipt", data.propertyReceipts.size(), MAX_PROPERTY_RECEIPTS);

        ListTag serviceContractList = tag.getList("serviceContracts", Tag.TAG_COMPOUND);
        for (int i = 0; i < serviceContractList.size(); i++) {
            ServiceContract contract = ServiceContract.load(serviceContractList.getCompound(i));
            if (contract != null) {
                data.serviceContracts.put(contract.contractId(), contract);
            } else {
                // Quarantined rather than dropped: an unreadable contract is still the reason an
                // offender was not charged a fine, and an operator has to be able to see it existed.
                data.quarantine("service contract", serviceContractList.getCompound(i));
            }
        }
        warnOverflow("service contract", data.serviceContracts.size(), MAX_SERVICE_CONTRACTS);

        ListTag decreeList = tag.getList("decrees", Tag.TAG_COMPOUND).copy();
        decreeList.addAll(tag.getList("externalDecrees", Tag.TAG_COMPOUND));
        data.externalWarrants.load(tag.getCompound("externalWarrantState"));
        for (int i = 0; i < decreeList.size(); i++) {
            dev.otectus.mcacrime.decree.Decree decree = dev.otectus.mcacrime.decree.Decree.load(decreeList.getCompound(i));
            if (decree != null) {
                data.decrees.put(decree.id(), decree);
            } else {
                // Quarantined, not dropped: an unreadable decree may still be why a guard stopped someone,
                // and an operator has to be able to see that it existed.
                data.quarantine("decree", decreeList.getCompound(i));
            }
        }
        warnOverflow("decree", data.decrees.size(), MAX_DECREES);
        data.permanentJailStore.load(tag, data::quarantine);
        data.prisonRecords.load(tag, data::quarantine, bail -> bail.closed() || bail.payer() == null
                || bail.deposit() == 0 || dev.otectus.mcacrime.facility.PrisonBailService.funded(bail,
                data.transaction(dev.otectus.mcacrime.facility.PrisonBailService.depositId(bail))));
        data.guardStore.load(tag, data::quarantine);
        data.npcCrimeStore.load(tag, data::quarantine);
        data.evidenceStore.load(tag, data::quarantine);
        data.caseManagementStore.load(tag, data::quarantine);
        data.bountyPursuitStore.load(tag, data::quarantine);
        if (!data.ledger.isEmpty()) {
            data.backfillMissingCaseMetadataOnLoad();
        }

        // 0.7.5 (schema 15). Absent reads as empty in every world written before this release.
        readPhysicalTable(data, tag, "physicalRestraints", PhysicalRestraintState::load,
                state -> data.physicalRestraints.put(state.subject(), state));
        readPhysicalTable(data, tag, "tethers", TetherRecord::load,
                tether -> data.tethers.put(tether.id(), tether));
        readPhysicalTable(data, tag, "detentions", DetentionRecord::load,
                detention -> data.detentions.put(detention.id(), detention));
        readPhysicalTable(data, tag, "locks", LockRecord::load,
                lock -> data.locks.put(lock.lockId(), lock));
        warnOverflow("physical restraint", data.physicalRestraints.size(), MAX_PHYSICAL_RESTRAINTS);
        warnOverflow("tether", data.tethers.size(), MAX_TETHERS);
        warnOverflow("detention", data.detentions.size(), MAX_DETENTIONS);
        warnOverflow("lock", data.locks.size(), MAX_LOCKS);
        data.reconciledSchema = Math.max(0, tag.getInt("reconciledSchema"));

        // Read straight back in, unexamined. Parsing a quarantined row is exactly what failed.
        ListTag quarantineList = tag.getList("quarantine", Tag.TAG_COMPOUND);
        for (int i = 0; i < quarantineList.size() && data.quarantine.size() < MAX_QUARANTINE; i++) {
            data.quarantine.add(quarantineList.getCompound(i).copy());
        }

        data.news = dev.otectus.mcacrime.news.CrimeNewsData.load(tag.getCompound("crimeNews"));
        // Capture reserved later-phase slots verbatim for forward compatibility.
        for (String key : RESERVED_KEYS) {
            if (tag.contains(key)) {
                data.reserved.put(key, tag.get(key).copy());
            }
        }
        if (data.quarantineDropped > 0) {
            McaCrime.LOGGER.warn("MCA: Crime quarantined the first {} unreadable row(s) and dropped {} "
                    + "further one(s); the file is systematically damaged.", MAX_QUARANTINE,
                    data.quarantineDropped);
        }
    }

    /**
     * Reads one of the schema 15 physical tables, row by row.
     *
     * <p>Three outcomes, and each is a rule this store already follows elsewhere: a list is parsed
     * row by row and an unreadable row is quarantined rather than dropped; a tag that is present but
     * is <em>not</em> a list was written by something this build does not understand, so it is parked
     * in {@code reserved} and re-emitted verbatim rather than guessed at; and an absent tag is simply
     * an empty table.
     */
    private static <T> void readPhysicalTable(CrimeWorldData data, CompoundTag tag, String key,
                                              java.util.function.Function<CompoundTag, Optional<T>> reader,
                                              java.util.function.Consumer<T> sink) {
        if (!tag.contains(key)) {
            return;
        }
        if (!tag.contains(key, Tag.TAG_LIST)) {
            data.reserved.put(key, tag.get(key).copy());
            return;
        }
        ListTag rows = tag.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            Optional<T> parsed;
            try {
                parsed = reader.apply(row);
            } catch (RuntimeException e) {
                data.quarantine(key + ": " + e.getMessage(), row);
                continue;
            }
            if (parsed.isPresent()) {
                sink.accept(parsed.get());
            } else {
                data.quarantine(key, row);
            }
        }
    }

    /**
     * One line when a collection came back over its ceiling. Nothing is dropped: the load loops used to
     * stop at the cap, which meant an oversized file silently lost its tail every time it was opened.
     * Everything is read, and the insertion cap is what stops it growing any further.
     */
    private static void warnOverflow(String noun, int loaded, int max) {
        if (loaded > max) {
            McaCrime.LOGGER.warn("MCA: Crime loaded {} {} record(s), over the {} ceiling. All of them were "
                    + "kept, but no further one can be added until the table shrinks.", loaded, noun, max);
        }
    }

    /** One aggregate line per collection, however many entries were bad. Silent when none were. */
    private static void warnSkipped(String noun, int skipped) {
        if (skipped > 0) {
            McaCrime.LOGGER.warn("MCA: Crime skipped {} malformed {} entr(ies) while loading; the rest of the "
                    + "store was read normally.", skipped, noun);
        }
    }

    /**
     * A stable replacement id for a duplicated record. Derived from the original plus its ordinal, so
     * loading the same file twice always produces the same repair.
     */
    private static UUID deriveRepairId(UUID original, int ordinal) {
        return UUID.nameUUIDFromBytes((original + ":dup:" + ordinal).getBytes(StandardCharsets.UTF_8));
    }

    private void backfillMissingCaseMetadataOnLoad() {
        boolean anyMissing = false;
        for (UUID id : ledger.keySet()) {
            if (caseManagementStore.metadata(id) == null) {
                anyMissing = true;
                break;
            }
        }
        if (!anyMissing) {
            return;
        }
        Set<UUID> warranted = new java.util.HashSet<>();
        for (Warrant warrant : warrants.values()) {
            if (warrant != null) {
                warranted.addAll(warrant.recordIds());
            }
        }
        List<CrimeRecord> ordered = new ArrayList<>(ledger.values());
        ordered.sort(java.util.Comparator.comparingLong(CrimeRecord::timeCommitted)
                .thenComparing(r -> r.id().toString()));
        for (CrimeRecord record : ordered) {
            if (caseManagementStore.metadata(record.id()) != null) {
                continue;
            }
            String scope = scopeKeyOf(record.community());
            int num = caseManagementStore.nextCaseNumber(scope);
            boolean publicId = record.sentenceId() != null || record.settledSentence().isPresent()
                    || warranted.contains(record.id())
                    || record.resolution() == dev.otectus.mcacrime.ledger.Resolution.SERVED
                    || record.resolution() == dev.otectus.mcacrime.ledger.Resolution.FINED
                    || record.resolution() == dev.otectus.mcacrime.ledger.Resolution.PARDONED
                    || record.resolution() == dev.otectus.mcacrime.ledger.Resolution.DISMISSED;
            String detection = record.context().getOrDefault(CrimeContext.DETECTION, "");
            if ("jailbreak".equals(detection) || "cuff_escape".equals(detection) || "command".equals(detection)
                    || "custody".equals(detection) || "guard_arrest".equals(detection)
                    || "npc_snapshot".equals(detection)) {
                publicId = true;
            }
            boolean hasLead = false;
            if (!publicId) {
                for (CrimeReport rep : reportsForIncident(record.id())) {
                    if (rep.suspectId() != null) {
                        if (record.offender().equals(rep.suspectId()) && rep.confidence() >= 0.6F) {
                            publicId = true;
                            break;
                        }
                        if (rep.confidence() > 0.0F) {
                            hasLead = true;
                        }
                    }
                }
            }
            var attr = publicId ? dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.PUBLICLY_IDENTIFIED
                    : (hasLead ? dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.LEAD_ONLY
                            : dev.otectus.mcacrime.ledger.CaseMetadata.Attribution.UNIDENTIFIED);
            String victimName = record.context().getOrDefault(CrimeContext.VICTIM_NAME, "");
            var meta = new dev.otectus.mcacrime.ledger.CaseMetadata(
                    record.id(), num, scope, attr, publicId ? Math.max(0L, record.timeCommitted()) : 0L,
                    "", victimName, "", false, false, 0L, 0L, 0L, false, 0);
            caseManagementStore.backfillMetadataOnLoad(meta);
        }
    }

    private static CompoundTag saveSentenceDecision(dev.otectus.mcacrime.ledger.CapitalPolicy.Decision decision) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("capital", decision.capital());
        tag.putString("reason", decision.reason());
        ListTag cases = new ListTag();
        for (UUID id : decision.cases()) cases.add(net.minecraft.nbt.StringTag.valueOf(id.toString()));
        tag.put("cases", cases);
        if (decision.heat() != null) tag.putLong("heat", decision.heat());
        tag.putBoolean("hasHeat", decision.heat() != null);
        tag.putLong("threshold", decision.threshold());
        tag.putString("mode", decision.mode());
        tag.putString("basis", decision.basis());
        tag.putInt("revision", decision.revision());
        tag.putString("crime", decision.crime());
        return tag;
    }

    @Nullable
    private static dev.otectus.mcacrime.ledger.CapitalPolicy.Decision loadSentenceDecision(CompoundTag tag) {
        if (tag == null || !tag.contains("reason")) return null;
        List<UUID> cases = new ArrayList<>();
        for (Tag entry : tag.getList("cases", Tag.TAG_STRING)) {
            try { cases.add(UUID.fromString(entry.getAsString())); } catch (IllegalArgumentException ignored) { }
        }
        Long heat = tag.getBoolean("hasHeat") ? tag.getLong("heat") : null;
        return new dev.otectus.mcacrime.ledger.CapitalPolicy.Decision(tag.getBoolean("capital"),
                tag.getString("reason"), List.copyOf(cases), heat, tag.getLong("threshold"),
                tag.getString("mode"), tag.getString("basis"), tag.getInt("revision"), tag.getString("crime"));
    }
}
