# MCA: Crime - NeoForge 1.21.1 Mod

## Orientation

This is the NeoForge 1.21.1 port of MCA: Crime. It is a separate project from the Forge 1.20.1 baseline. The source layout is documented in the **Structure** block below (`.mcmod-tools/modmap.py` does not work on NeoForge).

## Quick Reference

- **Mod ID**: `mcacrime` (display name `MCA: Crime`)
- **Package**: `dev.otectus.mcacrime` - main class `McaCrime.java`
- **MC / NeoForge / Java / mappings**: see `gradle.properties` (mappings are `official`)
- **Baseline**: NeoForge 1.21.1 / ModDevGradle (plugin version pinned in build.gradle) / Java 21

Version numbers live only in `gradle.properties`; `processResources` expands them into `neoforge.mods.toml` (NeoForge synthesizes pack metadata). Never hard-code one elsewhere, this file included.

## Build

Use `C:\Projects\.mcmod-tools\gradlew-quiet.ps1 -Project "<project-dir>" -Task <task>` rather than a bare `./gradlew`.

- `compileJava` - the normal iteration loop
- `test` - the JUnit 5 suite (runs under ModDevGradle's NeoForge runner from `build/minecraft-junit`)
- `build` - also runs `checkJarContents`, which fails if an MCA, Reputation, Architectury, or Forge class was shaded into the jar

## Structure

```
McaCrime / McaCrimeConfig  mod entrypoint and the whole config spec, at the package root
api        public facade, events, and model records for companion mods - keep it stable;
           api/jurisdiction and JurisdictionPolicyApi / InstitutionalServiceApi serve MCA: Kingdoms
crime engine state ledger memory   core value types, decay, cases, villager memory
detect     classification, witness selection, community resolution
enforcement jail captivity ransom  arrest, guards, restraints, cells, custody, kidnapping
action ai dialogue economy mug relationship loot  gameplay behaviour and outcomes
job        criminal occupation system (Thief, Fence); Thief is a native profession with a worksite
block      the Mask Station block and its registry; a village point of interest, no block entity
menu       the Mask Station container menu, its layout, selection policy and denied click routes
recipe     the mcacrime:mask_making recipe type, its JSON contract, craft plan and catalogue
mask       mask concealment, deferred Heat, restyling and data-component transfer; the worn GeckoLib
           model is client/render/mask
effect     sand blindness, exposure policy, recovery ledger and the sand incident path
entity     the thrown Sand Bottle projectile and its registry
bounty     warrant tracking, bounty payouts, claim ledgers, contract board
ai/thief   autonomous thief controller, target selection, guard evasion
mug/npc    NPC mugging sessions, theft planning, stolen-goods recovery
economy/fence  contraband pricing, goods registry, trading UI
compat integration locksreforged mcaquests numismatic mana inventory revive  optional companions; degrade at runtime
compat/townstead  the reflective Townstead adapter (0.7.6–0.8.1); nothing outside it may name a Townstead type
compat/capitals  the reflective MCA Capitals adapter (0.7.8); nothing outside it may name a Capitals type
decree     royal decrees and external fiscal warrants (`ExternalWarrant*` / `api/FiscalEnforcementApi`)
activity   enforcement claims over a villager and which operations they yield (work start, navigation)
facility   civic facilities: building refs, roles, assignments, cell reservations, custody care
civic      read-only village security projection, plus civic work: tasks, service contracts,
           service-refusal rules (opt-in, townstead.communityService / serviceRestrictions),
           InstitutionalWorkshopPolicy
report     player crime reports: threat and report receipts (own SavedData mcacrime_player_reports),
           responder dispatch
news       village news: the bounded crimeNews projection and digests delivered through MCA's mailbox
           (compat/McaMailBridge)
property   explicit property law (opt-in, townstead.propertyLaw): policies, pure access table,
           per-tick matched-pair transfer attribution, loss receipts, bounded auto-protection
client mixin/client  client-only; common code must never import these
mixin      thirteen common vanilla-only mixins: equipment capture, Thief worksite and brain, sand sight,
           Thief-fight gossip, hopper lock gate, restraint container-click / jump / player-action gates,
           the game-rule type accessor
mixin/townstead  five plugin-gated Townstead mixins in a second, optional mixin config
mixin/mca  MCA's native heart sites (hurt, killing penalty), its guard-alert friend test and its mailbox
           (news receipts), plugin-gated, in a third optional config
mixin/locks  the Locks Reforged pick hook (0.8.0 review D4): one @Pseudo marker and its plugin, in a fourth
           optional config; the probe and the ASM instrumentation live in locks/LocksPickInstrumentation
help       the field guide: chapters, blocks, text (0.8.0); `/crime guide`, the craftable Field Guide
locks      lock tampering law (`LockTamperingService`, pure `decide` table), the pick hook target
           (`ForeignPickHook`) and its instrumentation
justice    lawful-execution provenance (`ExecutionScope`) beside the thief-combat judgement
guard      the player guard service: commissions, boards, tasks, rewards, lawful authority (0.8.0)
npccrime   serious NPC crime: hidden profiles, episodes, the director, escrow delivery (0.8.0, off by default)
evidence   case attachments: server facts vs. claims, bounded store. No Exposure adapter on this platform:
           no NeoForge 1.21.1 Exposure build is verified, so `compat/ExposureBridge` only reports `unverified`
network item audio command config util  plumbing
```

## Key Dependencies

- **GeckoLib** - mandatory (0.7.9), the shaped mask models; `implementation` in Gradle, version and
  range in `gradle.properties`. The only third-party type `src/main/java` names: `item/MaskItem` is a
  `GeoItem`, and its renderer lives in `client/render/mask`, installed from `client/McaCrimeClient`.
- **MCA Reborn** - mandatory at runtime, but `localRuntime` and `testRuntimeOnly` in Gradle; no MCA type may appear anywhere in `src/main/java` (enforced by `NoMcaStaticLinkTest`). Every MCA class and member is resolved by name at runtime by `compat/mca/McaBinding`, so one jar works across MCA's package-root migrations.
- **MCA: Reputation** - optional companion, resolved by name at runtime. Compiles only when `../MCAReputation_1.21.1/build/classes/java/main` exists; override that path with `-PmcaReputationClasses=<dir>` to build against a snapshot instead of a sibling checkout. Pass `-PrequireReputation=true` to force the build to fail if it is absent.
- **MCA: Quests** - optional integration, resolved by name at runtime. Publishes bounties as guard-given contracts. Compiles only when `../MCAQuests_1.21.1/build/classes/java/main` exists; override that path with `-PmcaQuestsClasses=<dir>`. Pass `-PrequireQuests=true` to force the build to fail if it is absent.
- **Locks Reforged** - optional fence pricing and native cuff lockpicking. The isolated cuff menu compiles against `../Locks_Reforged_1.21.1/build/classes/java/main` (override with `-PlocksClasses=...`); release builds must set `-PrequireLocks=true`. Runtime presence is checked before loading the adapter. `-PlocksRuntimeJar=...` enables real-mod integration runs without bundling it.
- **Townstead** - optional settlement companion, resolved entirely by reflection through
  `compat/TownsteadBridge`; absent is the silent, normal path. Never on the compile classpath: the
  mixins name their targets as dotted strings, and `townsteadProbeTest` takes supplied jars
  (`-Ptownstead076Jar`, `-Ptownstead081Jar`, or `-PtownsteadJar` with `-PtownsteadMca`).
- **Architectury** - MCA's own runtime requirement; deliberately not declared in `neoforge.mods.toml`.

## Conventions

- Registration is imperative on the MOD bus in the `McaCrime` constructor. DeferredRegisters for items and creative tabs are attached in `item/CrimeItems.register`; villager professions are registered in `job/CriminalProfessions.register`. Gameplay handlers are `@EventBusSubscriber` (inherits FORGE bus) or on the mod bus. NeoForge uses a different annotation system; check the imports (`net.neoforged.*`).
- Config is hand-written `ModConfigSpec`, **COMMON + CLIENT only, no SERVER spec**: common is server-authoritative, client is presentation only. `config/ConfigValidator` runs at setup and on every reload. 0.7.2 adds the common `[maskStation]` (`enableMaskStationCrafting`, `enableMaskRestyling`) and `[sandBottle]` sections, `memory.emptyHandApologyMode`, and client `sandParticles`. Seventeen COMMON settings can be owned by the world's game rules (0.7.9): read them through `config/CrimeWorldSettings.resolve(server)`, never straight from `McaCrimeConfig`, and call `CrimeWorldSettings.invalidate()` after changing one in a test, because the answer is memoized per tick.
- Four mixin configs, all declared by `[[mixins]]` blocks in
  `src/main/resources/META-INF/neoforge.mods.toml` (NeoForge does not honour the Forge-era
  `MixinConfigs` manifest attribute), and `checkJarContents` asserts exactly those four and no refmap
  in any. `mcacrime.locks.mixins.json` (0.8.0 review) is `required: false`: a `@Pseudo` marker on Locks
  Reforged's lock-picking menu and `mixin/locks/LocksPickMixinPlugin`, which verifies the menu's layout
  (every NeoForge build commits in `commitUnlock`) before `locks/LocksPickInstrumentation` inserts three
  static calls into `locks/ForeignPickHook`. Nothing but the marker and the plugin may live in
  `mixin/locks`: Mixin refuses to load any other class of a declared mixin package, which
  `MixinConfigTest.theLocksMixinPackageHoldsOnlyTheMarkerAndThePlugin` enforces.
  `LocksPickMixinTargetTest` replays the probe and instrumentation against the sibling
  `../Locks_Reforged_1.21.1/build/libs` jars, or `-PlocksProbeJars=<a.jar>,<b.jar>`. `mcacrime.mixins.json` is required and targets **vanilla classes only**.
  `mcacrime.mca.mixins.json` (0.7.7) is `required: false`, gated by `mixin/mca/McaJusticeMixinPlugin`,
  which matches MCA's `VillagerEntityMCA.hurt`/`die`, `Relationship.onTragedy` and (0.7.9)
  `PlayerSaveData`'s inbox, constructor, `save`, `sendMail` and `getMail` by name and exact descriptor
  before rewriting them for `compat/mca/NativeCombatContext` and `compat/McaMailBridge`; its three
  `@Pseudo` markers (`VillagerPenaltyMarker`, `TragedyPenaltyMarker`, `MailboxMarker`) name MCA only as
  dotted strings. It is Forge's native justice layer: the heart hooks, the `isFriend` call in `hurt`
  that gates MCA's guard alert (optional: a build without exactly one such call keeps MCA's own
  answer), and the news-receipt hooks on MCA's mailbox,
  checked by `McaJusticeTargetTest` against every jar in `mca_probe_versions`.
  `mcacrime.townstead.mixins.json` is `required: false` with `defaultRequire 0`, gated by
  `mixin/townstead/TownsteadMixinPlugin` on Townstead being loaded *and* the target class existing;
  its five mixins - `GuardRestYieldMixin`, `ReactionLockGateMixin`, `WorkToolProvenanceMixin`,
  `StoragePolicyMixin` and client `RpgDialogueEntryMixin` - name Townstead only as dotted `targets=`
  strings and never name a Townstead or MCA type. Nothing here carries a refmap - NeoForge 1.21.1 runs on Mojang names, so every `@Mixin`,
  `@Inject` and `@Redirect` is `remap = false`, as is every `@At` that names a vanilla descriptor.
  `NoTownsteadStaticLinkTest`, `NoMcaStaticLinkTest`, `MixinConfigTest` and
  `TownsteadMixinTargetTest` enforce that. Fourteen vanilla-targeting mixins, thirteen common:
  `MobDeathEquipmentMixin` (`Mob.setItemSlot`, HEAD) observes equipment before MCA clears a dying
  villager's; `MaskStationAcquisitionMixin` (`VillagerProfession.acquirableJobSite`, RETURN) hides the
  Mask Station from every profession except Thief; `NativeJobAssignmentMixin`
  (`AssignProfessionFromJobSite.create`, RETURN) routes Mask Station assignment through Crime;
  `ThiefPoiValidationMixin` (`ValidateNearbyPoi.create`, RETURN) defers validation on uninspectable
  chunks; `ThiefBrainMixin` (`Brain.tick`, HEAD) wraps this brain's `Activity.WORK` entries for
  employed Thieves; `MerchantOffersAccessor` (`AbstractVillager.offers`) is a field accessor with no
  behaviour; `SandSensingMixin` (`Sensing.hasLineOfSight`, HEAD) enforces sand blindness before the
  cached-positive return; `ThiefGossipMixin` (`Villager.setLastHurtByMob`, redirecting
  `ServerLevel.onReputationEvent`, and `Villager.tellWitnessesThatIWasMurdered`, HEAD, cancellable)
  spares the actor an exempt Thief fight protects from vanilla gossip and murder-witness blame (0.7.7);
  and four added in 0.7.5 - `HopperLockMixin`
  (`HopperBlockEntity.suckInItems` and `ejectItems`, HEAD, cancellable) applies the locked-container
  automation policy where 1.21.1 performs the transfer, `RestraintContainerClickMixin`
  (`AbstractContainerMenu.clicked`, HEAD), `RestraintJumpMixin` (`LivingEntity.jumpFromGround`, HEAD)
  and `RestraintPlayerActionMixin` (`ServerGamePacketListenerImpl.handlePlayerAction`, HEAD) enforce
  the restriction policy of what a subject is wearing; and `GameRuleTypeAccessor` (`GameRules.Type.argument`,
  0.7.9) bounds the integer world rules' command argument. One client-only: `mixin/client/RestraintPoseMixin`
  (`LivingEntityRenderer.render`) poses restrained arms. `MixinConfigTest` verifies side separation and
  registration. No MixinExtras.
- All MCA access is `MethodHandle` lookups in `compat/mca/McaBinding` behind the `compat/McaCompat` facade, because MCA's package root has moved between releases; missing members degrade to stubs. `NoMcaStaticLinkTest` fails the build if static linkage returns, and `McaBindingProbeTest` replays the binding against every jar in `mca_probe_versions`.
- Optional integrations must degrade at runtime - `ModList.isLoaded` plus `Class.forName` into an isolated adapter (`compat/ReputationBridge` -> `compat/reputation/`) with an API-version handshake, never a `neoforge.mods.toml` range that would gate the game load.
- `compat/EpicFightCompat` detects Epic Fight and its three MCA bridges - "MC-Epicly-A" (`mcea`), "EpicFight-MCA Patch" (`efmca`) and "MCA Skin x Epic Fight Compatibility" (`mcaefcompat`) - by id only; no type of any of them is named anywhere in the mod. `mcea` and `efmca` each set the blocked-damage verdict, `mcaefcompat` is reported only. Client-only `client/EpicFightInteractShim` forwards an interaction Epic Fight's battle mode cancelled at the use key, so MCA: Crime's menu (armed or restraint right-click) still opens; MCA's own screen is left to Epic Fight; `mcea`'s unconditional damage block on MCA villagers has no config that lifts it and is only reported, not worked around.
- MCA is on `localRuntime` and `testRuntimeOnly` (build.gradle ~123-133) because ModDevGradle's unit-test runner must boot the mod loader with MCA present; MCA is absent only from `compileClasspath` and `testCompileClasspath`; `NoMcaStaticLinkTest` and `OptionalClassloadTest` verify bytecode references, not runtime absence, and `McaBindingProbeTest` uses a child-first classloader so each probe jar is genuinely the version tested.

## Testing

- Unit tests run under ModDevGradle's NeoForge JUnit runner from `build/minecraft-junit`, so tests resolve project paths through the `mcacrime.projectRoot` system property (set in `build.gradle`).
- `NoMcaStaticLinkTest` ensures no compiled class references an MCA package root (checks bytecode constant pool).
- `DedicatedServerIsolationTest` ensures `CrimeNetwork` and `CrimeClientPayloadRouter` do not name a client class (prevents client-class resolution on dedicated servers).
- GameTests (when present) live in `src/main/java/dev/otectus/mcacrime/gametest/` and are excluded from the production jar by `build.gradle`.

## Compatibility Invariants

From spec §2.1, these must never change:

- Mod ID: `mcacrime`
- Data attachment ID: `mcacrime:player_crime`
- SavedData name: `mcacrime` (world-level data file key)
- World schema is defined by `CrimeDataMigrations.CURRENT_SCHEMA`; preserve every older migration and unknown-data quarantine.
- Config keys: common and client sections, exact keys stable across patches
- Packet protocol is defined by `CrimeNetwork.PROTOCOL_VERSION`; clients and server must match. Forge clients cannot join this NeoForge port.

## Tooling Notes

- `.mcmod-tools/check_mod.py` and `.mcmod-tools/modmap.py` are Forge-1.20.1-only and will report NeoForge idioms as errors. **Do not run them on this project.**
- `.mcmod-tools/find_api.py --project "<project-dir>" --class <Class> --symbol <method>` works and queries the cached NeoForge 1.21.1 sources.
- `gradlew-quiet.ps1` wraps `./gradlew` with error-only output and a result line.

## Packaging

- Production JAR is checked by `checkJarContents` task in build.gradle. Fails if MCA, Reputation, Architectury, Forge, test, or generated cache classes are bundled.
- Client code stays under `client/` and common code must never import it (enforced by `DedicatedServerIsolationTest`).
- Every payload and S2C handler uses NeoForge's common-side `CustomPacketPayload` API; client routing happens through `CrimeClientPayloadRouter`, which is named only from common code (not imported).

## Terminology

- `Band.BLUE / GREY / RED` are shown to players as Lawful / Neutral / Outlaw.
- `CrimeCommunityKey` (`minecraft:overworld/0`) is never shown; `enforcement/Jurisdictions` turns it into a place name.
