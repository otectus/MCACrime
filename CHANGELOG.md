# Changelog

All notable changes to MCA: Crime.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); this project uses
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.6] - 2026-12-23

**World schema 20** (unchanged) · **Network protocol 34** (unchanged; matching client and server builds required) · **Minecraft 1.21.1 / NeoForge** (full behavioral and functional parity with **1.20.1 / Forge**).

### Fixed
- **MCA Reborn `7.8.5+1.21.1` workplace, guard-combat & village compatibility (`mixin/mca/WorkplaceMarker`, `mixin/mca/McaJusticeMixinPlugin`, `job/ThiefOccupationLifecycle`, `ai/CrimeReactionTicker`, `enforcement/GuardEnforcement`, `compat/McaCompat`, `compat/mca/McaBinding`, `compat/mca/McaHandles`, `facility/PrisonWatch`, `facility/JailerDuty`, `facility/PrisonStaffing`, `facility/PrisonVisits`, `facility/JusticeDialogue`, `ai/ReactionFactors`, `ai/ThreatContexts`):**
  - Added descriptor-verified `WorkplaceMarker` wrapping `Residency#setWorkplace` job-site predicates through `NativeOccupationPolicy.excludingMaskStation` so ordinary villagers cannot bypass Mask Station exclusivity, backed by periodic `ThiefOccupationLifecycle.reconcileUnregisteredThief` recovery reverting unregistered `mcacrime:thief` villagers and releasing their POI tickets.
  - Updated `GuardEnforcement` (`shouldApproachInsteadOfAttack`) to navigate guards toward targets instead of writing `ATTACK_TARGET` when on `Activity.REST` at `>= 23` blocks or when MCA 7.8.5+'s `UnreachableCombatTargets.contains` flags the target, preventing attack-target thrashing.
  - Unified `McaCompat.getMcaTarget`, `RansomService.isHostileTo`, and facility/dialogue/visit/staffing checks (`JailerDuty`, `PrisonStaffing`, `PrisonVisits`, `JusticeDialogue`) on `McaCompat.getActiveAttackTarget` so brain-driven `MemoryModuleType.ATTACK_TARGET` hostilities are always observed.
  - Normalized MCA 7.6–7.8.5 personality identifiers (`ReactionFactors.normalizePersonality`), added expanded personality mappings (`strong`, `stubborn`, `introverted`, `greedy`, etc.) and MCA `Traits.ATHLETIC` support in `ThreatContexts`, and unified `PrisonVisits.friendHeartThreshold` (`100` hearts for `shy`/`introverted`/`anxious`/`timid`, `75` otherwise).
  - Guarded `PrisonWatch.reconcile` with `McaHandles.villageManagerReadable` (checking optional `VillageManager.hasUnreadableSavedData()`) while still reconciling existing `MCA_PRISON` entries when a readable village has no buildings.
- **Padlock automation fast path & capability invalidation (`locks/LockService`, `mixin/neoforge/BlockItemCapabilityLockMixin`, `locks/BlockLockAwareItemHandler`, `mixin/HopperLockMixin`, `compat/LocksReforgedBridge`, `locks/LockInteractions`, `mixin/townstead/StoragePolicyMixin`):**
  - Added an O(1) chunk-level lock index (`LockService.mayHaveLockInChunk`, marking chunk-border neighbors for double chests) and `CrimeWorldData.hasLocks()` short-circuiting in `BlockItemCapabilityLockMixin`, invalidated block (and double-chest partner) capabilities on lock creation/mutation/removal, and split `BlockLockAwareItemHandler.wrap` into plain `IItemHandler` vs `BlockLockAwareItemHandler.Modifiable`.
  - Ported Forge-parity lock hardening: `HopperLockMixin.addItem` direct container-to-container lock blocking, double-chest partner ownership probing in `LocksReforgedBridge`, foreign-lock checks when re-locking in `LockInteractions`, and unconditional padlock protection in Townstead's `StoragePolicyMixin` even when `propertyLaw` is disabled.
- **Restraint, custody, escrow & lockpicking lifecycle (`detect/CrimeDetectionHandlers`, `mixin/RestraintJumpMixin`, `enforcement/RestraintHandlers`, `mixin/RestraintContainerClickMixin`, `captivity/CustodyService`, `jail/JailService`, `action/CrimeActionService`, `action/handler/RansomActionHandler`, `ransom/RansomService`, `state/world/PropertyEscrow`, `state/world/CrimeWorldData`, `npccrime/NpcEscrowDelivery`, `lockpick/LockpickService`, `network/CrimeNetwork`):**
  - Added `LivingConversionEvent.Post` cleanup releasing active sessions, custody, detentions, tethers, physical restraints, holding cells, ransoms, prison staffing, jailer duties, thief claims, and `mcacrime:detained` tags when an entity converts (such as villager ↔ zombie villager) without firing `LivingDeathEvent`.
  - Extended `RestraintJumpMixin` (`RestraintHandlers.permitsLivingJump`, guarded by `CrimeWorldData.hasPhysicalRestraints()`) to enforce jump restrictions on restrained non-player entities while still letting tethered/escorted entities climb slopes.
  - Raised `RestraintHandlers` entity-interact denial listeners to `EventPriority.HIGHEST` (preserving self-escape) and `RestraintContainerClickMixin` to priority `1200`; released surplus legacy non-lawful custody records during login reconciliation.
  - Ported Forge-parity custody, escrow, action, and lockpick hardening: `PropertyEscrow.releaseAllCustodyHolds`, periodic pruning/eviction of aged `RESTORED` property receipts (`CrimeWorldData.pruneRestoredPropertyReceipts`), online-player escrow delivery & villager purse currency payouts in `NpcEscrowDelivery`, lawful gear adoption and player detention-device release in `CustodyService`, `CondemnedEscortService.escorting` breakout suppression in `JailService`, restrained-interaction & multi-point LOS checks in `CrimeActionService` / `RansomActionHandler` / `RansomService`, off-hand & non-damageable pick handling + session expiry/replacement in `LockpickService`, and `ServerPacketGuard` dispatch in `CrimeNetwork`.
- **Cross-mod companion & UI interoperability (`compat/CanonicalActorIds`, `compat/MobCompatibilityBridge`, `memory/VictimMemoryService`, `memory/MemoryInteractionHandler`, `action/handler/ApologizeActionHandler`, `incident/IncidentService`, `loot/VillagerDeathLoot`, `loot/ProfessionDeathDrops`, `compat/TownsteadProps`, `mixin/townstead/TownsteadMixinPlugin`, `compat/TownsteadDialogueState`, `compat/townstead/client/TownsteadDialogueBridge`, `compat/mca/client/McaInteractionScreenBridge`, `compat/mcaquests/McaQuestsBountyCompat`):**
  - Resolved canonical MCA: Mob Compatibility character UUIDs (`CanonicalActorIds`) across victim memories, conversation gating, apologies, sentence settlement reconciliation, and incident character metadata while remaining backward-compatible with legacy raw UUID records, and excluded `mcamobcompat_proxy` entities from villager death-drop handlers.
  - Recognized the shared `mca_suite:temporary_prop` custom-data flag in `TownsteadProps`, skipped legacy `WorkToolProvenanceMixin` when Townstead 0.8.2+ `HandProps` is present, and preserved the pre-dialogue `hideGui` baseline across nested/replacement Townstead dialogue screens while clearing HUD state on ordinary closes.
  - Stacked the MCA interaction screen's Prison button dynamically above existing bottom-left companion widgets (such as MCA: Reputation's Standing button), cached unchanged widget layout passes, and added defensive exception guards in `McaQuestsBountyCompat`.

### Added
- **Cross-mod `mcacrime:detained` NPC marker (`captivity/DetainedMarker`, `captivity/CustodyService`, `restraint/RestraintService`, `restraint/RestraintSyncService`):** maintains the `mcacrime:detained` persistent-data flag on captive, restrained, tethered, or device-detained NPCs (and clears it on release, death, or conversion) so companion mods can skip detained NPCs without static linkage.
- **Compatibility & build updates:** extended the MCA probe fleet to `7.8.5+1.21.1`, updated the vendored `MCA: Reputation` (`0.7.3`) and `MCA: Quests` (`2.0.6`) compile-only APIs, removed the unused `locksClasses` compile-only block from `build.gradle`, and added `CompatibilityAuditFixesTest`. See [docs/CHANGELOG_1.0.6.md](docs/CHANGELOG_1.0.6.md).

## [1.0.5] - 2026-12-22

**World schema 20** (unchanged; legacy retired registrations reconcile in place on restore) · **Network protocol 34** (matching client and server builds required) · **Minecraft 1.21.1 / NeoForge** (full behavioral and functional parity with **1.20.1 / Forge**).

### Fixed
- **Retired prison restoration deadlocks (`facility/PermanentJails`, `facility/PermanentJail`, `facility/PermanentJailStore`, `facility/JailRescan`, `jail/JailConstructionPolicy`):**
  - Removed the circular `slot.valid == false` deadlock by verifying live cell health directly and atomically committing repaired/upgraded slot records via `PermanentJail.withStateAndSlots` without changing the prison's UUID, cell indices, disabled flags, settlement metadata, release settings, rules, or history.
  - Fixed brittle player-built and legacy slot matching in `restoreDetailed` (passing known bed/stand hints, adjacent taken fixtures, and MCA neighbor rooms, reconciling 1-to-1 while rejecting breached dividing walls, validating egress strictly against reconciled slots with `outdoors = true` for pinned automatic exits, and skipping self-exclusions in `survey`).
  - Added conservative expiry cleanup (`reconcileExpiredReferences`) pruning lapsed reservations and timed-out transfers before restore, retire, and delete checks while preserving all legitimate custody records.
  - Removed the retired-`PRIMARY` priority deadlock so retired prisons can be demoted to Secondary, Overflow, or Inactive at the Warden's Desk or via `/crime facility priority` before restoring.
  - Extended pre-scan loadedness checks across `min.offset(-1, 0, -1)..max.offset(1, 1, 1)`, the entrance column, and every slot neighborhood without force-loading chunks.
  - Added missing post-restore `ensureLocks`, stale MCA Blueprint review clearing, `"restored"` audit logging, `PrisonEvents.onJailChanged` broadcast, and outer-ring retired mayor authority fallback in `PrisonAuthority.localVillageId`.
  - Standardized `/crime facility` command audit logging, live multiplayer desk refresh across all viewers in the affected scope, session cleanup on server stop, shared `PermanentJails.diagnoseSlotHealth` reporting in `inspect` and `validate`, and fixed NeoForge 1.21.1 `JailDeletion.onlineClear` treating clean players with no lazy `PLAYER_CRIME` attachment as active online custody.

### Added
- **Structured, localized facility refusals (`facility/FacilityActionResult`, `jail/JailConstructionPolicy`, `network/PrisonPageS2CPacket`):** replaced generic `"Refused. Check holds, site and primary priority."` errors in both the Warden's Desk and `/crime facility` commands with 60 localized reason + actionable hint pairs identifying the exact cell index, coordinates, conflicting prison/primary, hold type, or protection source (`SPAWN_PROTECTION`, `FTB_CHUNKS`, `OPEN_PAC`, or mod protection).
- **Warden's Desk UX (`client/screen/PrisonScreen`, `client/render/PrisonCellRenderer`, `facility/PrisonManagement`):** added color-coded Overview cell-state breakdowns (`retired-ready`, `intake-paused`, `damaged`, `unloaded`, `disabled`) with hover tooltips, priority buttons on retired prisons, wrapped multi-line feedback with viewport-clamped hover tooltips, automatic switch from **Retired** to **Current** focused on the restored prison, and distinct `retired`/`disabled`/`draining`/`inactive`/`deferred`/`review`/`door_locked`/`broken_route` cell indicators.
- Added `139` translation keys across `en_us`, `es_es`, `pt_br`, and `zh_cn` (`2,924` keys each). See [docs/CHANGELOG_1.0.5.md](docs/CHANGELOG_1.0.5.md).

## [1.0.4] - 2026-12-21

**World schema 20** (unchanged) · **Network protocol 33** (matching client and server builds required) · **Minecraft 1.21.1 / NeoForge** (same behaviour as **1.20.1 / Forge**).

### Fixed
- **Frozen Docket timer (`client/ClientCaseRegistryData`, `client/screen/CaseRegistryScreen`, `network/CaseViewSync`):** the Docket drew the time left once, when a case was selected, and never moved it. It now counts down on the client, asks the server again every 5 seconds while a running case is open (every second once the time is up), refreshes when it is reopened, and is told when custody changes. Closed cases are not polled, and nothing is sent per tick.
- **Sentences that never resumed (`captivity/CustodyCareService`, `facility/CustodyCarePolicy`):** a resident whose sentence was paused by custody care stayed paused while unloaded even when nothing tracked their needs any more, and otherwise had to be completely fed before it resumed. The sentence now resumes as soon as the prisoner is out of danger, keeping the time already served.
- **Stale sentence links (`ledger/CrimeRecord`, `ledger/CrimeCaseService`):** a jailed case that ended by time served, a fine, bail, a capital pardon or a death kept its sentence link, which `/crime cases repair diagnose` reported as `stale_sentence_link` once per closed case. Closing a case now moves the sentence into that step of its history. Repeat sentencing, credit for time served on reopening, attribution and news read it from there.
- **`/crime cases repair apply` (`ledger/CaseRepairService`, `command/CaseCommand`):** it ignored `scope=`, dropped the chosen category from the command it told you to confirm, and treated unknown words as "repair everything". It now honours the scope, prints the full confirmation command, refuses words it does not know, checks each record again before changing it, and changes nothing on a second run. A closed case whose sentence may still be running is listed for manual review. Repairs no longer erase the history that repeat sentencing counts.
- **Large ledgers:** diagnosis and repair now work from one pass over the ledger.
- **Cells 0 (`civic/VillageSecurityService`):** the village security view now counts usable cells of registered prisons, not only Townstead cell assignments.

### Added
- The Docket says **clock stopped** and gives the reason when a sentence is really paused: no usable supplies, supplies that cannot be handed over, cold, heat, player offline, or a missing or damaged cell.
- `/crime cases inspect` shows the ended sentence, who holds the suspect, the ticks left and any pause. `/crime cases repair diagnose` prints a count per category and lists manual findings first.
- 8 localization keys in each of `en_us`, `pt_br`, `es_es` and `zh_cn` (`2,785` each).

### Upgrading
- Existing stale links stay until an operator repairs them. Back up, diagnose, preview, confirm and recheck: see [Clearing Old Sentence Links](docs/MIGRATION.md#clearing-old-sentence-links-crime-cases-repair).

## [1.0.3] - 2026-12-21

**World schema 20** (unchanged; additive `"releaseOverride"` NBT tag on `PermanentJail`, legacy saves default cleanly to Automatic) · **Network protocol 32** (matching client and server builds required for Warden's Desk exit selection & overview/cell sync) · **Minecraft 1.21.1 / NeoForge** (full behavioral and functional parity with **1.20.1 / Forge**).

### Added
- **Manual prison release point (`facility/PrisonReleaseExit`, `facility/PermanentJail`, `facility/PermanentJailStore`, `facility/PermanentJails`):**
  - Added one optional per-prison `releaseOverride` (`BlockPos`) tied to the permanent prison's UUID and dimension, preserved across server restarts, rescans, repairs, and retirement + restoration of the same registration while never inheriting a deleted prison's override on fresh registration.
  - Added shared server-side validation (`PrisonReleaseExit`) checking same dimension, loaded terrain without force-loading chunks, world border and build height, `48`-block maximum distance from operational prison bounds, outside confinement areas (allowing spots just outside the prison boundary), solid non-hazardous footing, 2-block hazard/fluid-free clearance, and unoccupied space.
  - Wired live release resolution into `PermanentJails.release` / `moveOut` covering all lawful player and MCA resident release paths (time served, captivity cap, bail/deposit bail/family bail, pardons, dismissals, decree lifts, and administrative `/crime release`)—including active sentences already underway—without moving prisoners immediately, resetting sentences, or altering escapes, deaths, intake, cell assignments, escorts, visits, or temporary jails. If a saved manual exit becomes unsafe or unavailable at release, the override is retained, the fallback reason is reported, and safe automatic release is used.
- **Warden's Desk exit workflow & world preview (`facility/PrisonExitSelection`, `facility/PrisonExitSelectionEvents`, `facility/PrisonManagement`, `network/PrisonPageS2CPacket`, `network/PrisonExitSelectS2CPacket`, `network/PrisonExitSelectC2SPacket`, `client/ClientPrisonExitSelection`, `client/PrisonExitSelectClientEvents`, `client/screen/PrisonScreen`, `client/render/PrisonCellRenderer`, `client/hud/CrimeHudOverlays`):**
  - Updated **Manage Prison → Overview** to display release mode (`Automatic`, `Manual`, or `Manual fallback` with reason), destination coordinates, and **Set/Change Exit** and **Reset to Automatic** actions; updated **Manage Prison → Cells** to clearly separate **Detected exit** from **Effective release** (and highlight the effective release point in the world overlay).
  - Added isolated world floor-block selection: clicking **Set/Change Exit** closes the desk, shows a HUD banner and 3D preview of the standing position above the clicked floor block (`floor Y + 1`) with prison name, coordinates, and live validation, requires re-clicking the same floor block after a brief debounce to confirm, supports Sneak + Right-Click cancellation and 60-second (`1,200`-tick) expiry, stays strictly isolated from corner selection and normal block/item use, and rechecks prison identity, authority, and safety on confirmation.
- **Equivalent `/crime facility exit` commands & inspection (`command/CrimeCommand`, `command/JailFacilityCommand`):**
  - Added `/crime facility exit <id> show`, `/crime facility exit <id> set here`, `/crime facility exit <id> set <x> <y> <z>` (feet coordinates with relative `~` support), and `/crime facility exit <id> reset`, sharing `PrisonReleaseExit` with the desk, supporting both operators and authorized local mayors in jurisdiction, and rejecting ambiguous ID prefixes.
  - Extended `/crime facility inspect` to report release mode, coordinates, and any fallback reason.
- **Documentation, In-Game Guide & Localization (`help/GuideChapter`, `help/CrimeHelpPages`, `docs/CUSTODY_JAIL_AND_DEVICES.md`, `docs/COMMANDS.md`, `lang/*.json`):**
  - Added in-game Field Guide and `/crime help commands` documentation, a beginner-friendly four-cell walkthrough contrasting floor-block selection versus command feet coordinates, and `70` new translation keys across all four locales (`2,777` total keys in `en_us`, `pt_br`, `es_es`, and `zh_cn`).

## [1.0.2] - 2026-12-20

**World schema 20** (unchanged) · **Network protocol 31** (unchanged) · **Minecraft 1.21.1 / NeoForge** (full behavioral and functional parity with **1.20.1 / Forge**). Existing `1.0.1` worlds, configurations, and APIs upgrade cleanly without migration.

### Fixed
- **Blurry Warden's Desk (`client/screen/PrisonScreen`) & GUI audit (`client/screen/CaseRegistryScreen`, `ScreenRenderLifecycleTest`):**
  - Overrode `renderBackground(GuiGraphics, int, int, float)` in `PrisonScreen` so Minecraft 1.21.1's menu background blur runs *before* foreground panel/text drawing (vanilla theme blurs only the 3D world backdrop behind crisp foreground UI; cinematic theme draws its backdrop dim + sharp panel directly). Fixed screen-edge clamping, title centering, delete-confirmation spacing (`112/123/134`), null `minecraft.level` guards, and vanilla-theme scrollbar rendering in `CaseRegistryScreen`, locked in by bytecode assertions across all 14 direct `Screen` subclasses and container screens.
- **Elite bounty hunter AI persistence, zero-drop equipment & panic prevention (`bounty/pursuit/BountyGuardSpawner`, `mixin/mca/McaJusticeMixinPlugin`, `compat/mca/NativeCombatContext`, `detect/DamageIncidentService`):**
  - Wrapped `VillagerEntityMCA.refreshBrain` (clearing `DespawnDelay` across brain rebuilds and restoring `>= 24,000` afterward so MCA installs `getGuardCorePackage()` instead of civilian panic goals), blocked MCA's small-bounty `pardonPlayers` overloads for dispatched bounty guards, installed a 24/7 active-duty `WORK` schedule (respecting legitimate `< 25%` HP low-health retreat), and enabled `setArmorWear(true)` + `friendlyToMca` guard exemption so elite hunters never revert to ordinary villagers, flee/panic on barehanded hits, or emit accidental-hit warnings.
  - Seeded carrier inventories with the exact `ItemStack` instances handed to `setItemSlot` (using MCA's `getDominantSlot()`), eliminating equipment-overflow drops on spawn/reload while keeping zero residential POI claims, zero droppable loot/XP, and intact ordinary villager panic.
- **Escort defense & prisoner safety (`bounty/pursuit/BountyEscortDefense`, `bounty/pursuit/BountyPursuitService`, `bounty/pursuit/BountyPursuitEvents`, `tether/EscortTransport`, `enforcement/ArrestService`):**
  - Replaced narrow 9-block monster checks with a 28-block (32-block leash) lexicographic threat-prioritization coordinator defending restrained prisoners and escorts against Vindicators, ranged Pillagers, blocked-sight attackers, and multi-attacker ambushes; pauses lead escort tether pull (`Step.SLACK`) while defending so captives are never dragged into hostile fire, evicts stale targets to resume escort cleanly, and adds bounded single-blow fatal-hit emergency breakout (`1.0F` HP clamp with pre-absorption parity, zero blanket invulnerability, preserving open warrants and struggle/rescue/escape/intake mechanics).
  - Prevented `ArrestService.reconcileOnLogin` from prematurely releasing lawful `GUARD` custody on active pre-intake bounty escorts across disconnects and restarts.
- **Cross-system audit & Forge↔NeoForge parity fixes (`facility/JailSiteValidator`, `guard/GuardService`, `detect/DamageIncidentService`, `detect/CrimeDetectionHandlers`, `detect/CombatExemptions`, `tether/TetherServerEvents`, `engine/CrimeReconciler`, `compat/LocksReforgedBridge`, `locks/LockProtectionHandlers`, `action/CrimeTargetResolver`):**
  - Changed `JailSiteValidator` build-height pre-check from `min.below(MAX_WATERFRONT_PILING)` to `min.below(1)` (with per-column depth checks preserved in `measureDropToBearingGround`) so superflat worlds (`Y = -60`) and deep subterranean villages (`Y < -48`) commission permanent jails properly.
  - Updated `GuardService.eligibility` to ignore concealed masked open cases whose attribution remains `UNIDENTIFIED`, preventing identity leaks and matching `GuardEvents.onCrime`.
  - Ported Forge 1.20.1 parity improvements to NeoForge 1.21.1: `AttackEntityEvent` swing-coalescing & melee sweep-clip bystander forgiveness, `NativeCombatContext.friendlyToMca` responsible-actor/provider-exemption/minor-harm alignment & `CombatExemptions.exempts` lethal-coverage fix, dimension-transfer tether cleanup + respawn restraint sync + login stale-detention release, Locks Reforged foreign-lock/double-chest/door-base explosion protection, and multi-point `CrimeTargetResolver` line-of-sight & forgiving crosshair targeting.

### Compatibility & Localization
- Extended probe fleet and verified live integrated-client, dedicated-server, and `runGameTestServer` compatibility with MCA Reborn `7.8.4+1.21.1`, Townstead `0.8.2+1.21.1`, MCA: Quests `2.0.3`, MCA: Reputation `0.7.2`, and MCA: Mob Compatibility `0.4.3+1.21.1`.
- Added `mcacrime.bounty.escort.hostile_breakout` across all four locales (`2,707` keys in `en_us`, `pt_br`, `es_es`, and `zh_cn`).

## [1.0.1] - 2026-12-19

- Added player-aware lock, automation-lock, and property-law query methods to `McaCrimeApi` (`isLockedAgainst`, `blocksAutomatedTransfer`, `isPropertyAccessDenied`) so companion workstation and storage bridges respect lock ownership, operator exemptions, and carried keys/key rings without linking internal classes.
- Fixed `CrimeRuleEventAdapters.blockPlace` ignoring synthetic no-op `EntityPlaceEvent` permission probes where the placed state matches the replaced state, preventing false `mcacrime:block_place` law triggers during in-place block edits.
- Updated `TownsteadBuildingRoles.recognise` with namespace/bare-path fallback for unnamespaced MCA building type IDs and added `mca:guard_barracks` (`guard_post`) and `mca:bounty_office` (`public_notice`) to `data/mcacrime/townstead/building_roles/default.json`.
- Place the Warden’s Desk facing any horizontal direction. Preserve existing MCA employment when ending a staff appointment.
- Enable `jail.prisonKeys` for short key-ring loans at the Warden’s Desk. Patrols no longer authorize tampering with private locks inside prisons.
- Registered iron cell doors support the lockpick dial. Tune the gain with `jail.prisonPickProgress`.
- Check the guard board for maintenance requests and use `jail.prisonRepairService` to enable repair deliveries independently.
- Use the visits menu at the prison entrance to request staff approval for a visit with a jailed MCA relative or close friend.
- Re-register a deleted site through a desk preview with a fresh prison ID. Retirement revokes borrowed keys.
- Cancel interrupted transfers after confirmed death. Preserve an active player sentence through respawn.
- Resolve a granted appeal against its linked civic incident. Send local maintenance bulletins and personal fine assistance and release receipts through MCA mail.

- Use matching client and server builds with network protocol 31 (`BountyEscortStatusS2CPacket` live escort HUD sync). Review prisoners, staff, local rules and history at the Warden’s Desk.
- Group linked jail records in the facility directory and preview intake routes and migration details without changing custody.
- Enable refundable deposits with `jail.depositBail`. Request a hearing, pay at the prison and return before the deadline. Charges stay open during release. Offline payers receive queued refunds once immediately on login (including across restarts), offline hearing deadlines extend across logout and server restart without forfeiting, lapsed bail requests log and notify the prisoner, and third-party payers are notified if a deposit is forfeited.
- Retain offline prison visit expiry and cancellation mail notices for up to seven game days (`CrimeNewsData.RETENTION`).
- Record who retired a prison and why. Dismiss staff on retirement and recheck pending custody before removal.

- Open visits and petitions from the case registry. Receive private updates through subscribed MCA mail.
- Request voluntary payment of eligible fines from nearby players or willing MCA relatives and friends. Both options default to off.
- Add optional visits at the prison entrance, with player consent, MCA relationship checks and staff approval.
- Add optional appeals and pardon requests for non-capital custodial cases. Operators can review, grant or deny them with a reason.
- Add opt-in jailer meals from designated barrels and capped repeat sentencing for prior completed terms.
- Check offline sentences and escort destinations before retirement and deletion. Read changed player data in the background.
- Queue escorted transfers between permanent prisons. Reserve the destination without giving a prisoner two occupied cells.
- Check configured fallback anchors against the active intake policy and reject mismatched arrivals.
- Add five optional MCA: Quests objectives covering construction, repair, guard escort, fugitive recovery and desk service.

- Review a second inactive prison against one admitting village jail. Keep both, drain the old jail or use it for overflow without moving existing prisoners.
- Track prisoner beds separately from staff homes, verify MCA building links, and let working jailers inspect nearby cells.
- Select custom sites with the desk, review cell condition and intake, and deliver eight iron bars for an eligible civic contract when community service is enabled.

### Permanent jails & architectural overhaul

- Redesigned all 16 built-in permanent village jail templates (`plains_watchhouse`, `plains_compact`, `desert_gatehouse`, `desert_compact`, `savanna_veranda`, `savanna_compact`, `taiga_gable`, `taiga_compact`, `snowy_lodge`, `snowy_compact`, `cherry_watchhouse`, `jungle_stilts`, `swamp_boardwalk`, `cave_bastion`, `sky_watchplatform`, `end_watchtower`) and the example custom watchpost datapack into distinct two-story regional civic buildings (`17×15` standard and `13×13` compact) using exclusively `minecraft:*` and `mcacrime:*` blocks.
- Every built-in permanent jail now features a ground-floor booking hall with a functional `mcacrime:wardens_desk` workstation (with clear `Y=-1` floor clearance below for `jail.jailerMeals` barrel designation), records/archive workspace, a walkable 2-wide interior staircase with continuous upstairs guardrails, an upper watch/briefing floor, stacked reinforced cells (`A` on ground floor, `B` on upper floor), and `one_cell_layers` conversion that turns Cell B into an unlocked furnished archive office when `permanentCellsPerJail = 1`.
- Separated construction/protection bounds (`protectionMin..protectionMax`), operational prison bounds (`min..max`, excluding the public visitor/release landing), 3D cell bounds (`Slot`), and public street entrances (`entrance`), while preserving conservative legacy landing recognition for pre-1.0.1 commissioned jails.
- Unified automatic permanent jail commissioning gating across `buildHoldingCell`, `autoCommissionVillageJails`, per-world `/crime facility autocommission`, and provisioning policy, with snapshot-scoped `/crime facility backfill` batches and `/crime facility retry reevaluate`.
- Added `[jail].villageWhitelist` and `[jail].villageBlacklist` (`namespace:path`, `namespace:*`, and `mca:structureless`, with blacklist precedence and fail-closed invalid non-empty whitelist handling).
- Added targeted default `"deny_construction": true` for `integrated_villages:airship_village` in `village_rules/overhauls.json` (preserving its `sky` style and `SKY` elevation classification) and hardened `JailSiteValidator` and `CellBuilder` to require 2-block-thick natural load-bearing substrate across `SURFACE`, `WATERFRONT` (shoreline and shallow marsh), `CAVE`, `SKY`, and `END`, rejecting wooden decks, plank hulls, wool balloons, roofs, canopies, and deep open water.
- Upgraded interrupted-construction journal recovery (`JailCommissioning`) to roll back incrementally across loaded chunks while preserving intervening player block edits, reconciling POIs, forgetting unowned generated cell locks, and preventing neighbor-cascade breakage on two-block doors and bunks.
- Hide retired jails from ordinary lists. Use `/crime facility jails all` for the previous complete registry.
- Require a separate operator preview and single-use confirmation for permanent registry deletion. Record the removed site to block automatic adoption and construction there.
- Distinguish Townstead assignments from permanent jails, inspect a specific ID and restore verified retired sites.
- Add priority and draining controls, preview and confirm additive cell repairs, and protect registered sites against overlapping commissioning.
- Apply permanent intake policy before fallback assignments for new player arrests and NPC escorts.

### Elite bounty guards, live capture escort & masked rescues

- Added temporary elite MCA bounty hunting parties (`bounty.enableBountyGuards`, `bountyGuardsPerParty`, `bountyMaxActiveParties`, `bountyDispatchIntervalTicks`, `bountySearchDurationTicks`, `bountyPursuitCooldownTicks`, `bountyGuardHealth`) wearing full Netherite armor (`Protection III` + `Curse of Vanishing`) and `Sharpness III` Netherite swords, bound strictly to the issuing warrant jurisdiction without causing villager panic, bed/population drift, or equipment/loot/XP farming drops.
- Added the `mcacrime:kill_bounty_guard` crime (`-60` Karma, `+45` Heat, `"guard"` victim tag; non-capital by default, configurable via `crimeWhitelist` and `lawOverrides`).
- Added server-authoritative nonlethal subdual at `<= bountyCaptureHealthFraction` (`0.25` max health, handling absorption identically across Forge and NeoForge) transitioning into a visible pre-intake **`ESCORT`** rescue window (`bountyEscortDurationTicks = 6000` online ticks minimum, paused while offline) with synced countdown/destination/struggle HUD (`BountyEscortStatusS2CPacket`) and optional `[client].showBountyEscortHints`.
- Added solo alternating-input cuff struggle escape (`bountyStruggleRequiredInputs = 76`, doubled progress while escort guards are distracted fighting hostile monsters, `bountyEscapeGraceTicks = 2400` recapture grace without spurious pre-sentence `jailbreak` charges), single tether transfer to a surviving partner guard on lead guard death, and close-range rescue by friends or on-duty Town Guards with stage-sampled mask/witness recognition (`mcacrime:aiding_a_criminal` and automatic guard duty suspension when recognized; deferred Heat when concealed behind an active mask; zero rescue or self-dealing bounty payout farming).

### Localization

- Added complete, natural Brazilian Portuguese localization (`assets/mcacrime/lang/pt_br.json`, 2,706 keys) aligned with MCA Reborn's `pt_br` terminology, and maintained 100% 4-locale key and placeholder parity across `en_us`, `pt_br`, `es_es`, and `zh_cn` (`LangParityTest`).


### New law and sentencing options

- Murder of a villager, killing a guard, lethal mugging and unlawful player murder now qualify by default. PvP law remains optional.
- Choose charges or groups, exclude exceptions, or enable a minimum Heat requirement. Heat starts off.
- Review the law with `/crime capital show`. Operators can preview mixed cases and surrender, and inspect the reason behind a sentence.
- Add offenses through server datapacks, tune their consequences and give players readable names without requiring a resource pack.
- Existing sentences retain their decisions. Servers that switched off the old guard rule keep an empty eligibility list.

### Fixed
- **MCA: Reputation integration write-probe NPE (`compat/reputation/CrimeReputationCompat`):** Replaced `McaReputationApi.resolve(null, ...)` inside `writesAccepted()` with a cached reflective `McaReputationApi.isIntegrationEnabled(SOURCE)` probe that falls back cleanly to `McaReputationConfig.crimeIntegrationEnabled()` (and then `McaReputationApi.isEnabled()` on older Reputation builds), eliminating `[MCA: Reputation] resolve() failed for player null incident null` `NullPointerException` log spam when running alongside `MCA: Reputation 0.7.0`.
- **Config enum canonicalization (`McaCrimeConfig`, `McaCrime`):** Canonicalizes enum values in live `COMMON` and `CLIENT` `CommentedConfig` data to their exact constant names on load and reload (including `client.guiStyle` and `client.hudAnchor`), preventing Jupiter config-editor warnings about raw `Enum` instances or case variants.

## [1.0.0]

**World schema 20** (unchanged) · **Network protocol 27** (`ActionMenuS2CPacket` context & expanded `ActionCategory` set; client and server must both run this build) · **Minecraft 1.21.1 / NeoForge** (full cross-version feature parity with **1.20.1 / Forge**). Existing `0.9.8` worlds and configs load cleanly without migration; legacy permanent-jail slots automatically upgrade with interior cell bounds on load/tick.

### Added
- **Cinematic Medieval-Fantasy UI & HUD Theme (`client/gui/cinematic/*`, `textures/gui/cinematic/*`):**
  - Introduced the default `CINEMATIC` presentation theme across all 16 mod screens, custom list/row widgets (`CrimeHeaderWidget`, `CrimeRowList`, `CrimeRowWidget`), the inventory Player Card (`PlayerCardButton`, `PlayerCardPanel`), and HUD overlays, powered by 23 deterministic Stoneborn-harmonized nine-slice, 32×32 icon atlas (`256×256`, zero-blue), and crest PNG textures (`tools/gui/generate_cinematic_crime_textures.py`) with dark charcoal/bronze frames, warm parchment header/dossier cards, wax seals, gilded highlights and scrollbars, smooth open/hover animations (`CrimeCinematicMotion`), and restrained UI audio cues (`CinematicUiSounds`). Classic `VANILLA` styling remains available live at any time via `guiStyle`.
  - Added clipped live 3D entity bust portrait rendering (`CrimePortraitRenderer`) in `CrimeInteractionScreen` and `CaptiveActionScreen` (with automatic nearby-captor lookup, `crosshairPickEntity` nameplate suppression, and a crest fallback when no live entity is loaded), plus a lightweight client extension registry (`CrimeGuiExtensions`) for optional header badges and action icon overrides.
  - Added 10 new client configuration keys (`guiStyle`, `guiBackgroundOpacity`, `guiAnimations`, `guiReducedMotion`, `guiSounds`, `guiSoundVolume`, `hudScale`, `hudOpacity`, `notificationsEnabled`, `notificationDurationSeconds`), documented in `CONFIG.md` and `docs/CONFIGURATION.md`, and exposed all 34 client settings in `CrimeConfigScreen` with live theme switching, click/Shift-click stepped int/double controls, and a draggable scrollbar.
- **Consolidated Legal Notification Toasts (`CrimeNotificationFeed`, `CrimeNotificationHud`):**
  - Added the `crime_notifications` HUD layer displaying up to 3 non-intrusive, deduplicated toasts with repeat counters, severity accents/icons, and slide/fade animations (honouring `guiReducedMotion`, `hudScale`, `hudOpacity`, and `notificationDurationSeconds`; hidden while chat is open and cleared on disconnect).
  - Automatically surfaces toasts on wanted/cleared/legal-target status transitions, arrest/capture/release transitions, guard challenges, and case ledger updates.
- **Non-Leaking Action Menu Context & Expanded Categories (`ActionMenuContext`, `ActionMenuContextBuilder`, `ActionCategory`):**
  - Extended `ActionMenuS2CPacket` (protocol `27`, NeoForge `CustomPacketPayload` / `StreamCodec`) with server-derived, non-leaking interaction context: target subtitle (profession, Townstead life stage, and village—strictly hiding secret `mcacrime:thief` jobs), jurisdiction (with optional MCA Capitals capital tag), legal status badge, relationship/standing/on-duty summary, base risk, player scrutiny, direct line-of-sight witness visibility, and masked/witness-heat rule hints without ever exposing hidden NPC loyalty, purses, or unseen observers.
  - Expanded `ActionCategory` with `REPORT`, `INVESTIGATE`, and `ENFORCE` in canonical `displayOrder()`, regrouping crime reporting, case inspection, witness interviewing, guard enlistment/handover, and royal decrees into dedicated sections.
  - Added dynamic `descriptorFor(...)` legality classification on `FriskActionHandler` (via public `FriskingService.classify`), `CallForHelpActionHandler`, and `EscapeActionHandler` so lawful vs. criminal indicators reflect live custody and search authority.
- **Optional MCA: Conversations Client Screen Bridge (`ConversationsClientBridge`):**
  - Added a reflection-only client bridge that recognizes MCA: Conversations dialogue screens when opening Crime action menus and safely restores the parent `InteractScreen`/dialogue screen on close (re-notifying `ClientChoiceMessages.screenOpened`, or closing cleanly if the villager moved out of reach or died).

### Improved
- **Restraint Poses, 3D Worn Gear, Dynamic Connectors & Escort Tether (`client/render/*`):**
  - Overhauled `RestraintAnimations` poses: fixed inverted arm/leg rotation signs, kept behind-the-back bound arms angled cleanly behind the lower torso with flush shoulders (`BEHIND_Z_OFFSET` reduced from `2.0F` to `0.5F`), brought front-bound wrists together naturally, aligned seated knees, froze leg swing for movement-blocking leg restraints and the gallows (`legsLocked`), and clamped walking stride angles in leg shackles.
  - Added 3px slim-arm detection (`RigAdapter.slimArms`) with matching wide/slim worn model variants (`RestraintModels`, `CrimeRenderLayers`), MCA villager head-scale inspection (`RigAdapter.headScale`) and `breastTransform` non-limb filtering, tighter `CubeDeformation` fitting for cuffs and tape, and dynamic multi-segment catenary chain/tape connectors (`ConnectorKind`) rendered between paired wrist and ankle bands in `RestraintSlotLayer`.
  - Regenerated worn `handcuffs.png` (forged dark steel with brass lockplates, keyholes, and interlocking chain links) and `shackles.png` (paler iron with steel rivets and lighter links) via `tools/art/generate_restraint_art.py`.
  - Updated `EscortRopeRenderer` to anchor to `guard.getRopeHoldPosition` and the prisoner's bound wrist offset (front/behind) with distance-proportional rope sag, and guarded `EscortRopeRenderer` and `RestraintPoseMixin` against uninitialized client config (`McaCrimeConfig.clientLoaded()`).
- **Screen UX, Keyboard Accessibility & Localization:**
  - Added keyboard navigation and scrolling to `CrimeInteractionScreen` and `CaseRegistryScreen`, full keyboard dial rotation and attempt confirmation to `LockpickScreen`, live village security summary headers (`RequestVillageSecurityC2SPacket` / `ClientVillageSecurityData`), Stoneborn search well styling, and `Witness Lead` attribution labels (`gui.mcacrime.cases.attr.lead_only`) to `CaseRegistryScreen`, response tooltips to `GuardChallengeScreen`, Stoneborn framed layout and parchment-safe text contrast (`parchmentSafe`) to `FieldGuideScreen`, dynamic header resizing for family ransom updates in `CaptiveActionScreen`, recipe-book-aware side-switching and wax seals in `PlayerCardPanel`, and live inventory/restraint revision refresh + stale-menu dismissal in `SelfRestraintScreen` and `FriskingScreen`.
  - Applied `hudScale` and `hudOpacity` consistently across `CrimeHudOverlays` and `RestraintHudSection` (with dynamic width sizing for restraint row labels).
  - Added 82 new localization keys (`2,218 -> 2,300` keys) in full 3-locale parity (`en_us.json`, `es_es.json`, `zh_cn.json`) and added 5 new unit/regression test suites (`ActionMenuContextPacketTest`, `CrimeCinematicThemeTest`, `RestraintAnimationsTest`, `PermanentJailCell100Test`, `JailCell100OverhaulTest`).

### Fixed & Overhauled
- **Spacious Jail Cells & Bounds-Based Roaming:** Overhauled all 16 built-in village jail templates (and the example custom watchpost datapack) into spacious `11×11` standard (`4×4×3` cell interiors) and `9×9` compact (`3×4×3` cell interiors) layouts with enclosed cell partitions, clear 2-block-deep guard corridors, and unobstructed desks/lanterns. Added normalized interior `min`/`max` bounds to `PermanentJail.Slot` (serialized via `BlockPosNbt` for cross-version save compatibility), dynamic `anchorRadius()` sizing, thin-bar containment tolerance (`0.45` blocks horizontally) across `JailConfine`, `ContainmentHandler`, and `CondemnedEscortService`, and BFS interior flood-fill cell scanning (`CellInteriorScanner` / `PermanentJails.discoverCellInterior`) so prisoners can roam their entire cell freely without being snapped back to the doorway.
- **Rehoming Chat Spam & Timer Reset Loop:** Separated structural custody-site validation (`SafeCustodyDestination.validateStructural` / `isStructurallySafeStand`) from `Check.UNOCCUPIED` occupancy checks across `PermanentJails`, `JailService`, `NpcCustodyService`, `CrimeFacilityService`, `/crime facility inspect`, and `/crime validate`. A prisoner standing inside their own cell no longer fails `isPlayerSlotDamaged`, preventing `JailService` from freezing the server sentence timer, teleporting the prisoner every 100 ticks, resetting the client HUD timer, and spamming `mcacrime.jail.rehomed`. Also added a self-slot no-op guard in `PermanentJails.rehome` and resolved permanent holding anchors to real interior `Slot.stand()`.
- **Bunk Wall Attachment:** Fixed bunk orientation across built-in templates and `BunkBlock.getStateForPlacement` / `BunkPlacement` (`wallSide` = `facing.getClockWise()`) so suspended diagonal chains always attach to solid walls at `y` and `y+1` instead of protruding into open air or barred windows.
- **Unobstructed Cell Doors:** Fixed `CellBuilder.isDoorwayClear` / `chooseFacing` for temporary holding cells so doors require 2-block headroom and solid/1-step footing outside and never pick obstructed walls. Hardened `JailTemplateValidator` to reject overlapping/cramped (`< 3×3×3`) cells, missing floors/ceilings, obstructed doors, disconnected corridors, unattached bunks, and lanterns lacking ceiling support.

## [0.9.8]

**World schema 20** (unchanged) · **Network protocol 25** (unchanged) · **Minecraft 1.21.1 / NeoForge** (cross-version feature parity with **1.20.1 / Forge**). Existing `0.9.7` worlds and configs load cleanly without migration.

### Fixed
- **Stolen-goods recovery (`RECOVER`) board loop, item duplication & premature completion:**
  - Opening a lawful frisk screen no longer completes a `RECOVER` task immediately before confiscation (`GuardService.onLawfulSearchOpened` replaces `onLawfulSearch`). Tasks now complete only once every recoverable, displayable stolen ledger item has been seized (`GuardService.onStolenGoodsSeized`, `StolenGoodsInventoryProvider.countRecoverableDisplayable`), attach recovered-goods evidence, emit Village News recovery entries, immediately deliver NPC/player escrow (`StolenGoodsTransfer`), and cleanly release officer custody + return cuffs when the frisk screen closes (`FriskingService.closeFromMenu` -> `GuardService.onFriskMenuClosed`). `GuardService.refresh` now filters `goods.recoverable()` so resolved recoveries cannot immediately repost.
  - **1.21.1 stolen-item duplication & frisk validation parity:** Removed the leftover `insert(into, taken.copy())` copy into the thief's MCA inventory inside `NpcCrimeDirector.steal` (which duplicated stolen items across both MCA inventory and `StolenGoodsInventoryProvider`), and added missing `ActionValidation.actionable` and `RestraintHandlers.permits(..., INTERACT_ENTITY)` checks to `FriskingService.open` and `facts`.
- **Witness interview (`INTERVIEW`) infinite regeneration:** `GuardService.interview` now files witness statements directly as the witness via `ReportService.fileFromInterview` (with `ReportService.canInterviewWitness`), properly transitioning matching pending observations out of `PENDING`, dispatching nearby guards (`ReportService.pursueCriminalSuspect`), and reporting a concise statement summary to the officer.
- **Guard task staleness, off-duty cleanup, and custody lifecycle:** Added `GuardService.isTaskValid`, `retireTask`, `validateAcceptedTasks`, and `sweepOrphanedOfficerCustody` so stale, dead, jailed, or expired tasks and orphaned `OFFICER` custodies clean up reliably; going off duty (`duty(false)`) now releases held suspects (`releaseHeld = true`); `GuardService.join` preserves `completedTasks`; `GuardService.handover` pre-checks `NpcArrestService.canArrestFor` before releasing custody, distinguishes out-of-range subjects (`mcacrime.guard.handover.subject_too_far`), and supports `RECOVER` handovers cleanly; `GuardService.recruits` skips sleeping or blinded NPC guards.
- **Physical `RESCUE` completion & lawful officer uncuffing:** `CustodyTransitionService.onRestraintRemoved` and `onDetentionEnded` now propagate the acting `ServerPlayer` and notify `GuardService.onRescued` when unlawful custody is broken by lockpick, key, cutter, or device release. Scoped `isLawfulCustodySteward` for `CustodyOwnerType.OFFICER` holds and updated `RemovalService` so an officer uncuffing a finished recovery subject releases custody quietly without filing a jailbreak.
- **Lawful officer detention & command feedback:** Right-clicking a task suspect with restraints (`RestraintInteractHandler`) now applies `ApplicationContext.LAWFUL` when `GuardAuthority.mayDetain` holds; `RestrainActionHandler` and `CrimeActionService` (`coerciveFor` / `descriptorFor`, `LAWFUL_DESCRIPTOR`, `heldLawfullyBy`) allow unarmed on-duty officers to detain task suspects from the Crime Menu without criminal tagging or spurious kidnapping messages. Fixed duplicate self-appoint chat messages in `/crime guard appoint`.
- **Case Registry request throttling:** Added a dedicated `RequestBudget.Category.CASE_REGISTRY(0.25D, 4)` bucket for `RequestCaseRegistryPageC2SPacket` and `RequestCaseDetailC2SPacket` (preserving `DOSSIER(0.1D, 1)`), and coalesced tab/filter/search/detail/invalidation refreshes inside `CaseRegistryScreen.tick()` to eliminate duplicate packet bursts.
- **1.21.1 client guard waypoint parity:** Ported `celebrationDimension`, `RENDER_RANGE_SQR`, `clampColumnHeight`, horizontal distance calculation, upright floating marker orientation (`pose.scale(-0.028F, -0.028F, 0.028F)`), and `buffers.endBatch()` to `ClientGuardData` and `GuardPatrolWaypointRenderer`.

### Improved
- **Player guard workflow & HUD/UI polish:**
  - `FriskingScreen` now highlights marked stolen-goods slots with a gold border (`0xDDFFB830`), resolves villager owner display names in stolen-item lore (`StolenGoodsInventoryProvider.ownerName`), and resizes dynamically if the search kind packet arrives after `init()`.
  - `GuardService.ping` now guides all active task kinds (`ARREST`, `RECOVER`, `INTERVIEW`, `RESCUE`, and nearest handover guard when holding a suspect); `GuardService.boardLines` and `statusLines` add clickable `[locate]`, `[abandon]`, `[Go on duty]`, `[Open guard board]`, and `[Collect pay]` actions; sneaking off-duty with a `GuardBadgeItem` displays status with `[Go on duty]`.
  - `CrimeHudOverlays` wraps multi-line guard task HUD summaries (`mc.font.split(..., 220)`) to prevent horizontal overflow, and `GuardService.hudSummary` reflects live holding/remaining-items state.
  - Added 25 new `mcacrime.guard.*` localization keys in full 3-locale parity (`en_us.json`, `es_es.json`, `zh_cn.json`, 2,218 keys total) and `Guard098RegressionTest` regression coverage.

## [0.9.7]

**World schema 20** · **Network protocol 25** · **Minecraft 1.21.1 / NeoForge** (cross-version feature parity with **1.20.1 / Forge**).

### Added
- **Permanent village jail commissioning & settlement compatibility architecture (`facility/*`):**
  - Added multi-biome and modded jail templates (`plains_watchhouse`, `plains_compact`, `desert_gatehouse`, `desert_compact`, `savanna_veranda`, `savanna_compact`, `taiga_gable`, `taiga_compact`, `snowy_lodge`, `snowy_compact`, `jungle_stilts`, `swamp_boardwalk`, `cherry_watchhouse`, `cave_bastion`, `sky_watchplatform`, `end_watchtower`) with explicit cell bounds, doors, hinges, stand coordinates, release points, and approach paths (`permanentCellsPerJail` = `1..2`, default `2`).
  - Added structure-start + MCA settlement discovery and identity reconciliation (`VillageDiscoveryHandler`, `SettlementIdentityResolver`) with durable per-dimension records, deferred abandoned-village intake (`DEFERRED_ABANDONED`, overridden safely for living cities with optional abandoned wings), and server-tick-bounded deterministic multi-pass search (`JailSiteFinder`) honoring slopes, waterfront piers, cantilevered sky docking, cave floors, claims, Townstead buildings, and protected blocks/entities.
  - Added data-driven `data/<ns>/mcacrime/village_rules/*.json` and `jail_templates/*.json` plus sample datapack under `docs/examples/custom-village-jail-datapack/`.
  - Added `/crime facility settlements [filter]`, `/crime facility retry [here|<target>]`, and opt-in `/crime facility backfill <preview|status|start|stop>`, plus `[jail].emergencyTemporaryFallback` and scaled storage/indexing beyond `512` jails (`MAX_JOURNAL = 4096`).
- **Complete NPC kidnapping & MCA family ransom (`npccrime/*`, `ransom/*`):**
  - Opted-in NPC kidnappings (`enableNpcCrime` + `kidnappers` + `kidnapPlayers`) preserve surprise capture while trading or browsing inventory (safe `ContainerReconciler` reconciliation with `sendAllDataToRemote()`), apply system-issued `mcacrime:duck_tape_head` (`npcKidnapApplyHeadTape = true`) and `mcacrime:duck_tape_arms` (+ optional leg tape), escort to a reachable destination, visibly watch/react during holding, and enforce a capture-anchored hard deadline (`playerCaptivityMaxTicks` / `villagerCaptivityMaxTicks`).
  - Unified captive escape in strict `head -> arms -> legs` order across key input, Captive Panel, and `/crime escape`, immediately unlocking `/crime callhelp` upon mouth-tape removal (`captiveCallForHelpCooldownTicks`, `captiveCallForHelpRadius`, `headTapeMufflesTextChat = false` default).
  - Added tracked single-demand NPC kidnapping ransoms (`enableNpcKidnapRansom`, `enableNpcFamilyAutoPay`, `npcFamilyRansomResponseTicks`, `npcRansomLoyaltyThreshold`), `VillagerPurse` finite household savings for autonomous loyal MCA NPC relative payouts, human `/crime declineransom`, and atomic receipt/race-protected settlement.
- **Case management & Village News v2 (`cases/*`, `news/*`):**
  - Added Schema `20` `CaseManagement` side-store (`Resolution.DISMISSED`, `/crime cases` admin command suite, `/crime cases repair`, `CaseRegistryScreen`, `K` keybind, `/crime reports`), contextual Village News v2 (`/crime news category`, escape superseding, `news.publicNameAnonymization`), `cases.postSceneNpcGuardArrests`, and `18` per-world game rules (`mcaCrimeCaseExpiryDays`).

### Fixed
- Fixed `NpcCrimeDirector.validateActiveCaptivity` mistakenly matching the captor's own `NPC_CRIME` activity claim (`isPreemptedByOtherActivity`), which previously aborted live captivities immediately on `ESCORTING`/`HOLDING`.
- Fixed `JailSiteFinder` stopping early inside inner rings and skipping outer odd/even plots; replaced with full-coverage 3-pass stride iteration and transient `WAITING_FOR_CHUNKS` fast retry instead of `24,000`-tick delays.
- Fixed superflat/low-altitude preflight checks, `WATERFRONT` ocean-floor slope rejection, `SKY` bridge/gangplank docking, and non-surface template selection priority.

## [0.9.6]

### Fixed

- Kept each temporary cell’s terrain restoration queued until its own blocks can be restored, even if the prisoner is booked again, restoration is interrupted, or its dimension is temporarily unavailable.
- Checked occupancy and lawful custody before resuming a paused jail sentence. Automatic jail construction now checks spawn protection, FTB Chunks, Open Parties and Claims, and other protections registered through the jail construction event.
- Fixed serious NPC crime scheduling so loaded villages and active episodes receive turns, and each eligible crime type has an equal chance when another type is unavailable. The nonlethal damage limit follows the director’s hit through the loader’s damage event.
- Restored configured Red-band targeting and the masked pursuit triggered by an eyewitness guard. An ordinary mask can prompt a question without creating grounds for combat on its own.
- Recognized active MCA: Mob Compat residents and law enforcement through the optional companion API, with the native actor handling physical interactions and its character identity available in the case record.
- Improved report pagination and text layout in smaller windows.
- Guard refusals now show a single chat notice. MCA: Reputation falls back to local standing when it declines Crime writes, and NeoForge block inventory handlers respect padlocks after they have been cached.
- Brought guard patrol cooldowns, handover checks, and downed-subject detention handling in line with Forge.

## [0.9.5]

**World schema 19** (unchanged) · **Network protocol 24** (unchanged) · **Minecraft 1.21.1 / NeoForge**. No setting was added,
renamed or given a new default; existing worlds and configs load cleanly.

### Fixed
- **Fixed a server tick crash (`ConcurrentModificationException` in `NpcEscrowDelivery.tick`).** Returning stolen goods
  to villagers walked the live escrow table while delivering, and a delivery that gave a villager everything back
  removed its lot mid-walk, crashing the server. It typically struck in the evening, when robbed villagers came home
  into loaded chunks, and could repeat after every reload until the lot was delivered. The pass now snapshots the
  owners first; covered by `NpcEscrowDeliveryConcurrencyTest`. The property-transfer watcher tick
  (`PropertyLawHandlers`) was hardened against the same pattern.
- **Prevented GUI text from overflowing off panels and HUD frames across locales and custom resource-pack fonts.**
  - Added the shared `ScreenText` helper for bounded single-line truncation (`fit`, `drawFitted`, `drawFittedCentered`)
    and bounded multi-line wrapping (`drawWrapped`, `drawWrappedCentered`).
  - **Report screens (`PlayerReportScreen`, `PlayerReportsScreen`):** Wrapped and centred the empty-state notice inside the
    panel bounds (fixing long messages such as `mcacrime.report.empty` running past both edges of the "Report a crime"
    window), fitted titles, columns, and pagination text, and added truncated footer/row hover tooltips rendered after
    widgets.
  - **Frisking, Bail, Royal Decree, Player Card, and Field Guide:** Dynamically sized `FriskingScreen` height for wrapped
    legend text, aligned and sized `FamilyBailScreen` columns and panel height with hover tooltips for truncated values,
    expanded `RoyalDecreeScreen` for wrapped decree terms and empty-column messages, dynamically widened `PlayerCardPanel`
    within available screen space while fitting every line, and updated `FieldGuideScreen` to fit chapter titles and wrap
    related-chapter link rows, empty-search text, and recipe labels.
  - **Hardened remaining screens, widgets, and HUD:** Bounded and wrapped text in `CrimeConfirmationScreen`,
    `GuardChallengeScreen`, `CrimeInteractionScreen`, `CaptiveActionScreen`, `CaseDossierScreen`,
    `SelfRestraintScreen`, `CrimeConfigScreen`, `LockpickScreen`, `MaskStationScreen`, `CrimeHeaderWidget`, and
    `RestraintHudSection`.
- **Regression coverage:** Added `ScreenTextLayoutTest` covering `ScreenText` layout math and verifying via bytecode
  inspection that no screen calls unbounded `GuiGraphics#drawCenteredString`.

## [0.9.4]

**World schema 19** (unchanged) · **Network protocol 24** (unchanged) · **Minecraft 1.21.1 / NeoForge**. No setting was added,
renamed or given a new default; existing worlds and configs load cleanly with automatic custody recovery.

### Fixed
- **Recapturing an escaped prisoner no longer sends them back to their dismantled cell while raising a new one.**
  After breaking out of a `PHYSICAL` jail (by lockpick or digging out), guard recapture generated a fresh holding cell at
  the capture site while the second guard scan saw a mismatched `JailState` anchor and teleported the prisoner back to
  the old coordinates—or left them standing outside the new cell with an active escort and stale `JAIL` custody row.
  Recapture now commits a single authoritative destination across active escorts, world structures, saved jail state,
  custody ownership, and subsequent containment ticks:
  - Active recapture escorts (`SURRENDERED`, `RESTRAINED`, `ESCORTING`) remain owned until arrival so a follow-up guard
    scan or second nearby guard cannot interrupt, double-sentence, or generate a duplicate cell.
  - Confinement ticks yield while restrained/escorted so crossing an old anchor never fires a false return or breakout,
    and temporary holding cells only match the sentence whose exact anchor and dimension they belong to.
  - Permanent-cell escapes release the slot without teleporting the escapee back to the entrance, reuse eligible nearby
    permanent cells when permitted, and close and lock the cell door on re-arrival.
- **Safe interior footing, full collision-box bounds, terrain shifts, and door orientation.** Holding-cell site
  selection now accepts replaceable surface cover (such as snow and tall grass), keeps a one-block horizontal exclusion
  buffer from adjacent standing cells, rotates the door away from blocked cliff or building faces toward clear exterior
  ground, and pre-validates that the prisoner's full `0.6 × 1.8` bounding box fits inside the finished interior.
  Teleport resolution for both temporary cells (`HoldingCell`) and permanent/manual cells (`PermanentJail`) clamps
  strictly inside the usable interior instead of searching onto roofs (`radius = 1` slots) or adjacent exterior tiles,
  fixing the matching roof/outside fallback for NPC prisoners (`NpcCustodyService`) as well.
- **Cuff escapes, interrupted handoffs, unavailable chunks, and legacy world recovery.** Defeating handcuffs during an
  escort preserves the sentence, tears down any pre-built cell or permanent slot reservation, and files one jailbreak
  charge instead of unbinding cases or double-filing. Escort arrivals bind an active booking token so stale tasks cannot
  pull prisoners back, and recover cleanly to a loaded fallback if a cell vanished or moved across dimensions mid-walk.
  Reconnection (`reconcileOnLogin` and `JailRecovery`) distinguishes paused escaped sentences from active confinement and
  automatically clears split bookings, orphaned holding cells, and stale `JAIL` custody carried over from 0.8.x–0.9.3 saves.

## [0.9.3] — unreleased

**World schema 19** (unchanged) · **Network protocol 24** (unchanged) · **Minecraft 1.21.1 / NeoForge**. No setting was added,
renamed or given a new default; existing worlds and configs load as they are.

### Fixed
- **Guards who cuffed a mugger now walk them into the jail instead of standing around with them.** Since 0.9.0 a guard
  walks an arrested villager to the village's permanent jail, but at the jail the two would stand still for up to 30
  seconds until the prisoner was teleported inside. The guard was aiming for the cell's own floor, behind an iron cell
  door it cannot open, and the arrival check wanted the prisoner closer than the lead ever pulls them. The guard now
  delivers the prisoner from outside the cell door, the prisoner walks after the guard (through doorways and round
  corners) instead of being dragged in a straight line, and the hand-over happens as soon as both are at the door.
  The same applies when a guard walks an arrested player to a permanent cell. If the jail really cannot be reached,
  the prisoner is still placed in it when the escort times out, as before.
- **Serious NPC crime never started, even with `npccrime.enableNpcCrime` turned on.** A village that had never had
  an episode was treated as permanently "too soon" for its first one, so thefts, violent offenders and kidnappers
  never appeared. Villages now get their first episode as configured and later ones after
  `minTimeBetweenNpcCrimes`.
- **NPC crime in packs with many dimensions was far rarer than configured.** Each check looked at one dimension in
  turn, so dungeon and pocket dimensions without villages used up most of the checks. Checks now go straight to a
  dimension that has a village. When the chosen kind of crime has nobody who could commit it, the other enabled kinds
  are tried instead of skipping the whole check; the odds between kinds that can happen are unchanged.
- **A jail cell stayed locked and occupied after its villager prisoner died, was bailed out, rescued or released.** Only
  a finished sentence freed the cell, so a village could lose its jail cells for the rest of the save, and a temporary
  cage could stand for 72 in-game days. Every way a villager's custody ends now frees the cell, opens the door, and
  takes down a temporary cage. Worlds that already have such a cell or cage are repaired on load.
- **Villagers freed while their area was unloaded kept the "Restrained" effect forever.** The effect is now cleared when
  the villager loads again if nothing is worn.

### Diagnostics
- With `debug.debugLogging` on, the NPC crime director logs why each village was skipped (cooling down, no
  residents, no eligible offender or victim for each kind) and when each episode starts and ends, and every NPC
  escort logs how it ended (delivered at the cell, stuck, timed out, orphaned, or held where arrested because there
  is no jail).

### Behaviour that has not changed
- Serious NPC crime (villager thefts, violent offenders, kidnappers) is still **off by default**; only thieves mugging
  players run by default. A kidnapper only ever takes a player with `npccrime.kidnapPlayers` on as well. Guards
  arresting a Wanted player is law enforcement and works as before.

## [0.9.2]

Minecraft 1.21.1 · NeoForge

### Fixed

- The guillotine’s wooden uprights now meet the pillory in every blade and board position. The fix applies to existing devices.

## [0.9.1]

**World schema 19** (unchanged) · **Network protocol 24** (unchanged) · **Minecraft 1.21.1 / NeoForge**.

### Textures & Models
- **Zero-Cuffed Texture Overhaul (`tools/art/generate_prison_and_lock_art.py`):** Replaced all 35 remaining textures originally derived from Cuffed with deterministic original MCA: Crime artwork — 12 reinforced masonry, bar, and cell-door block textures; 5 multi-UV equipment sheets (`safe_closed`, `safe_open`, `bunk`, `pillory`, `guillotine`); 2 worn restraint sheets (`entity/restraint/bundle`, `entity/restraint/duck_tape`); the native `18x18` `mob_effect/restrained` HUD icon; and 15 item sprites (`cell_door`, `key`, `handcuffs_key`, `shackles_key`, `key_ring` / `key_ring_0..4`, `key_mold`, `baked_key_mold`, `lockpick`, `creative_key`, `creative_bind_breaker`, `creative_restraint_cutter`).
- **Aged-Oak Wood Harmony (`tools/art/generate_review_art.py`):** Replaced the Cuffed-sampled wood palette constants with an original aged-oak palette across `field_guide`, `guard_badge`, `cord_snare`, and `gallows`.
- **Guillotine Model Cutout & Blade UV Alignment:** Added `"render_type": "minecraft:cutout"` and mirrored `south`/`west`/`down` oblique blade UVs across `models/block/guillotine_{open,closed,open_bloody,closed_bloody}.json` and `models/item/guillotine.json`.
- **Provenance & Regression Verification:** Added `CuffedTextureAbsenceTest` verifying that all 152 resource PNGs decode cleanly and match zero of 523 raw, RGBA, and canonical-RGBA SHA-256 digests from Cuffed 1.20.1 and 1.21.1, while `ProtectedTextureHashTest` preserves `restraint_cuffs.png` and `restraint_locked_cuffs.png` byte-for-byte. Updated `CREDITS.md`, `docs/COMPATIBILITY.md`, and `RestraintModels` comments accordingly.

## [0.9.0]

**World schema 19** (unchanged) · **Network protocol 24** (`CaseLedgerS2CPacket`, `BailQuoteS2CPacket`, `RequestSelfMenuC2SPacket`) · **Minecraft 1.21.1 / NeoForge**.

### Added
- **Full `0.9.0` parity across Minecraft `1.20.1` (Forge) & `1.21.1` (NeoForge).**
- **Runecraft RPG & companion mod compatibility bridges.**
  - **Iron's Spells 'n Spellbooks** (`irons_spellbooks`): optional reflective mana drain (`ManaDrainAdapters` / `ManaCompat`) for silenced casters using NeoForge 1.21.1 attribute holders, payloads, and entity attachments/capabilities without static linkage.
  - **Curios**, **Cosmetic Armor Reworked** & **Sophisticated Storage** (`ExternalInventoryAdapters` / `InventoryCompat`): inspected safely via optional adapters alongside vanilla inventories during frisking and property protection.
  - **PlayerRevive** (`PlayerReviveAdapter` / `ReviveCompat`): recognizes downed/incapacitated states cleanly without false premature kill credits.
  - **Locks Reforged `1.8.3`** & **Townstead `0.8.1`**: pinned probe parity (`townstead081Jar` paired against MCA `7.8.0-beta.1+1.21.1`), live config gating for `locksReforgedFenceTrades`, storage-sourcing mixin hardening (`StoragePolicyMixin`), non-lockable block tags (`data/mcacrime/tags/block/non_lockable_blocks.json`), and Townstead diagnostic/capability reporting.
  - **Numismatic Overhaul `2.0.2+`:** exact gold/silver/bronze `Component` currency formatting and `CurrencyConverter.getAsValidStacks(long)` stack breakdown via `MethodHandle`, plus singular `mcacrime.currency.emerald.one` formatting.
- **Nether, End & underground village support.** Improved surface/interior settlement awareness across `CellBuilder`, `JailCommissioning`, `PatrolPointFinder`, `CrimeReactionService`, `GuardService`, and `RansomService` (`!hasCeiling()`, vertical interior clamping, dimension-scoped cooldowns) so extra-dimensional and roofed villages locate safe cells, jails, and patrol waypoints cleanly.
- **Guide Tome, bookshelf & RunicSkills pack integration tags (1.21.1 singular layout).** Added `data/c/tags/item/books.json`, `data/guidetome/tags/item/guide_books.json`, `data/minecraft/tags/item/bookshelf_books.json`, and `data/runicskills/tags/item/auto_gate/excluded.json`; updated `cutting_tools`, `illicit_goods` (`mcacrime:duck_tape`), `weapons`, `needs_iron_tool` (`mcacrime:bunk`), `recipe/bunk.json` (`#minecraft:beds`), and explosion-resistant block loot tables (`copy_components` for `safe.json`).
- **HUD & Guide improvements.** Added `CrimeHudLayout.placeStacked` (clean vertical stacking at `BOTTOM_LEFT` and `TOP_RIGHT`), keyless peel-off hint on `RestraintHudSection` (`mcacrime.hud.restraint.keyless`), scrollable chapter sidebar & dynamically fitted footer buttons in `FieldGuideScreen`, and scrollable categories + 7 additional client toggles (`hudRestraintPanel`, `renderRestraintPose`, `renderWornRestraints`, `renderTether`, `showNpcMuggingHud`, `maskHidesNameTag`, `sandParticles`) in `CrimeConfigScreen`.
- **Full 3-locale translation parity (`2,036` keys).** Synchronized `en_us.json`, `es_es.json`, and `zh_cn.json` with `0` missing keys, `0` orphans, and `0` format specifier mismatches, guarded by `LangParityTest`.

### Fixed
- **Networking & API security.** Bumped `PROTOCOL_VERSION` to `"24"`, added server-formatted `ComponentSerialization` currency `Component`s to `CaseLedgerS2CPacket` and `BailQuoteS2CPacket`, restricted `RequestSelfMenuC2SPacket` to `SELF`/`CAPTIVE` menus, enforced client reception direction checks on `FriskSnapshotS2CPacket`, bounded `GuardStatusS2CPacket` `ResourceLocation` reads and `WeaponPolicySnapshot` list lengths, and defensively cloned `long[]` coordinates inside `TransportView`, `CapitalSentenceView`, and `LockView`.
- **Economy, fences, decrees & property.** Added single-trader concurrency locking and result-slot out-of-stock sync on Fence trading, preserved per-reward currency IDs on `GuardReward`, refused payment on external debtor decrees (`DecreeRefusal.NOT_PAYABLE`) and quarantined corrupt external decree NBT on load, guarded `ExternalWarrantLedger` / `CrimeWorldData` writes on frozen/server-thread checks, checked double-chest partners under Property Law, and enforced `hostileTargetPermitted`, vision-obscured / voice-gagged witness rules, read-only `MugActionHandler.evaluate`, offhand lock keys, cutting-tool restraint removal on right-click, teleport blocking when restrained (`EntityTeleportEvent`), and `hideGui` checks in `GuardPatrolWaypointRenderer` / `DeviceSpotRenderer`.
- **Client shims, screens & commands.** Forwarded keys, lockpicks, cutting tools, chains, and operator tools through `EpicFightInteractShim`, detached hidden buttons and synced button height in `McaInteractionScreenBridge`, fixed `RoyalDecreeScreen` / `CaptiveActionScreen` / `PlayerReportScreen` / `PlayerReportsScreen` contrast and layout, moved `LockpickScreen` drain smoothing to per-frame rendering with `removed()` cancel cleanup and single-pass `renderBackground` blur safety on `1.21.1`, fixed `/crime job assign fence` transition from Thief, filtered `/crime property inspect` receipts by dimension, fixed `/crime service offer` `Component` concatenation, raised `/crime evidence status` to permission `2`, and disambiguated prefix matches in `/crime facility retire`.

## [0.8.2] *(integrated into `0.9.0` on 1.21.1 NeoForge)*

**World schema 19** (unchanged: additive `externalDecrees` & `externalWarrants` keys) · **Minecraft 1.21.1 / NeoForge**.

### Added
- **Fiscal-enforcement contract** (`api/FiscalEnforcementApi`, contract version 1) for a civil authority such as MCA: Kingdoms. Authorities register namespaces and answer whether a warrant is lawful in a village; `request` creates one external decree per named village (at most 16), `lookup` lists them, and `cancel` / `release` end them idempotently by operation ID via `ExternalWarrantLedger` receipts (`ISSUED`, `CUSTODY_STARTED`, `CUSTODY_INTERRUPTED`, `SERVED`, `RELEASED`, `WITHDRAWN`, `EXPIRED`, `VOIDED`, `SETTLED`).
- Config `capitals.decrees.externalWarrants` (default `true`), independent of `[capitals].enabled` and royal decrees.

## [0.8.1]

**World schema 19** (unchanged) · **Network protocol 23** (`GuardStatusS2CPacket`) · **Minecraft 1.21.1 / NeoForge**.

### Fixed
- **First guard patrol and prisoner handover paying 0 emeralds.** Eliminated the `Long.MIN_VALUE` signed 64-bit overflow in `GuardService.tick()` and `GuardService.handover()`, and gated `notePatrol()` so cooled-down checks are recorded accurately.
- **Unreachable / roof-level / invisible patrol waypoints.** Added `PatrolPointFinder` walkable exterior surface validation with small-village perimeter fallbacks, unloaded-chunk resnapping, Y-axis tolerance (`4.0D`), private officer check-in feedback, and fixed the off-by-one progress display on `/crime guard` & actionbars.
- **Persistence, lifecycle & C2S hardening.** Deferred login escrow delivery until after jail/custody/arrest reconciliation (and skip while jailed or captive); decoupled `SeizureLedger` persisted `PropertyLot`/`StolenGoodsRecord` UUIDs from session transfer IDs; enforced `CapacityResult` in `CustodyService.captureLawful`, entity-spawn checks in `PadlockItem`, key re-checks in `RescueActionHandler`, actor/LOS checks across C2S action, frisk, decree, mask station, and struggle handlers; preserved `maskedPursuitUntilTick` only on non-death clones; cleared `DecreeMenuService` on logout and `CrimeMaintenanceSweep` on server stop; supplied missing `%s` format args to `mcacrime.command.restraint.refused` and fixed `/crime guard collect` & challenge copy in the Field Guide.

### Added
- **Guard patrol discovery UX & progression.** Client-synced `GuardStatusS2CPacket`, top-right patrol HUD tracker (progress, relative bearing arrow, cardinal direction, block distance), world-space beacon rings + particles (`patrolWaypointStyle`: `FULL`, `MINIMAL`, `HUD_ONLY`, `OFF`), Guard Badge right-click ping & board shortcut, `GuardRank` progression (`RECRUIT` to `CAPTAIN`), `/crime status` active duty integration, and `/crime guard ping|reroll|reinstate`.
- **MCA screen `"Crime"` button lifecycle & layout.** Replaced right-click weapon interception with a native `"Crime"` button on MCA's `InteractScreen` (`ScreenAccessor` widget re-insertion after `setLayout`, collision-free column/left-column placement, clean `InteractScreen.onClose()` release before opening the Crime menu, and refusal-fallback menu opening).

### Changed
- **Weapon trigger retired (`weaponTrigger.enabled` defaults to `false`).** Right-clicking an MCA villager while holding a weapon opens MCA's native interaction screen instead of hijacking the click into the Crime menu; restraints and Sand Bottle claims keep their existing behavior.
- **Lockpick durability (`3 -> 48`) & enchantability (`10`).** Matches Locks Reforged's pick-wear scale and tool enchanting rules.

### Compatibility
- **MCA Reborn `7.8.0-beta.1+1.21.1`.** Updated `McaJusticeMixinPlugin` to hook `notifyNearbyGuards` -> `isVillageFriendly` alongside legacy `hurt` -> `isFriend`, updated `BlueprintPrisonGameTests` for `RoomWorkflow#addBuilding`, and skipped duplicate death-equipment capture in `VillagerDeathLoot` where MCA 7.8.0+ moves cleared non-borrowed equipment into `inventory` and drops it itself.
- **Locks Reforged.** Tagged `mcacrime:lockpick` into `locks:lock_picks` and `minecraft:enchantable/durability`, added optional `#locks:lock_picks` to `mcacrime:lockpicks`, and reflectively registered `LockPickStats` into `LockTypeRegistry`.

## [Unreleased] — 0.8.0 comprehensive review

Implements `docs/0.8.0/MCA_Crime_0.8.0_Comprehensive_Review_and_Implementation.md`: the thirteen findings R01–R13, a
craftable field guide, exact device loading, a shared lock-tampering crime with a verified Locks Reforged hook,
permanent village jails, opt-in serious NPC crime, a player guard service, a gallows and a cord snare, and case
evidence. The version stays 0.8.0. **World schema 19** (`SCHEMA_REVIEW_080`; an older world is stamped with the
legacy jail policy on load, so nothing it already has changes) and **network protocol 22** (client and server must
both run this build). Every new setting is in `CONFIG.md`. Saved positions in the new stores keep the 1.20.1 compound
`X/Y/Z` shape, as observations do, so a store means the same thing in both trees.

### Fixed
- **Restraint poses on MCA villagers (R01–R03).** Arms bound behind, ankles, hoods and device poses (pillory,
  guillotine, gallows) now pose MCA's own sleeves and trouser overlays as well as vanilla's, offset from the animated
  pose instead of overwriting it, and every touched part is restored after the frame, so the next model drawn with the
  same parts is not left bent. An unrecognised custom rig is left alone and logged once.
- **Restraint sync was the whole world (R04, R05).** A client is now sent only the subjects it is tracking, in bounded
  batches, plus its own state; a subject leaving view is removed by generation, so a late packet cannot resurrect it.
  A Townstead life-stage change refreshes the rig other clients draw.
- **The pillory took the nearest person (R06).** It now loads the prisoner you are leading, after checking reach, the
  floor, a clear path and who else is at the spot; see *Added*.
- **A holding cell could be demolished under a live sentence (R07).** Age never takes down a cell somebody is serving.
  An offline prisoner's cell is kept for `jail.holdingCellOfflineRetentionTicks`, then their sentence goes to
  administrative recovery: released at their next login with their cases still open, never charged with an escape the
  server caused. A sentence whose cell is missing pauses its clock and is repaired, not silently served.
- **A lawful execution could be charged as a crime (R08).** The blow is bound to its exact damage source, victim and
  order, so the thief combat policy, crime detection and MCA's own blame see an execution for what it is, and only
  that blow.
- **Lockpicking (R09, R10).** A pick is revalidated to the end: the lock still in reach and in sight, the picker's
  hands still free (picking your own cuffs follows the restraint removal rules rather than a blanket refusal), the
  same lock and revision. Statistics and the tampering record are awarded only once the target really opened, and a
  destructive pick checks protection before anything leaves a safe.
- **A failed ownership query read as "not owned" (R11).** Locks Reforged ownership is now OWNED, NOT_OWNED or
  UNAVAILABLE; under `REFUSE`, an unavailable answer refuses a new native lock with a reason and never disables an
  existing one.
- **Serious NPC crime was a switch that did nothing (R12).** It is implemented; see *Added*. `/crime validate` no longer
  says it is unimplemented, and warns instead when it is on but no episode can start.
- **Documentation drift (R13).** The README counts sixteen built-in crimes (it said fourteen while fifteen shipped) and
  no longer says villagers never commit crimes; DATAPACK.md lists all sixteen crimes, nine incidents and eight profiles;
  stale comments in `DetentionService` and `LocksReforgedBridge` are corrected.

### Added
- **The field guide.** A Field Guide (a book and an iron nugget), `/crime guide [chapter]` and
  `/crime guide <chapter> chat`: fifteen chapters of numbered steps, each ending with the rules this server is using,
  sent live from the server. A new player is told once where to find it (`guide.discoveryNotice`).
- **Loading a device.** Lead a restrained prisoner on a chain and use a pillory's, guillotine's or gallows' boards: a
  villager walks onto the standing spot, a player must be brought to it, and nothing is spent until the boards close.
  Leading several people, you choose one from a list; putting somebody nobody lawfully holds into a device is a
  capture, and asks you to confirm first.
- **Lock tampering** (`mcacrime:lock_tampering`, −6 Karma, 10 Heat): picking somebody else's lock without their key or
  a lawful reason, charged once per session and seen and heard at the lock. Owners, key holders, an officer whose task
  names the lock and an escaping captive are authorised; a prisoner breaking out is charged by the jailbreak rules
  only. `locks.tamperingLaw`, `locks.wildernessTamperingIsCrime`, `locks.villageOwnsUnownedLocks`.
- **The Locks Reforged pick hook** (`mcacrime.locks.mixins.json`, optional): a pick is observed at Locks Reforged's own
  server-side unlock, never inferred from a screen or a packet. Verified against the NeoForge 1.21.1 builds 1.7.5,
  1.8.0, 1.8.1 and 1.8.2; any other
  layout is refused and reported by `/crime debug integrations`. Locks Reforged records no owner, so picking its locks
  is charged only where property law names one.
- **Permanent village jails.** A world created by this version prefers permanent jails: a village gets one small
  two-cell jail in a bounded commissioning pass, cells are reserved per prisoner, and a temporary cell is the
  fallback. An upgraded world keeps its temporary cells until an operator changes the policy. `/crime facility
  jails|policy|autocommission|commission|register|retire`.
- **Serious NPC crime** (off by default, `npccrime.enableNpcCrime`): villagers with a hidden propensity steal from other
  villagers, threaten and attack (non-lethal unless `lethalAttacks`), or abduct (players only with `kidnapPlayers`),
  through the same incidents, witnesses, reports and cases as a player's crime. Bounded per village, cooled down per
  actor and victim, never replayed after an unload; stolen goods go back to their villager owners. `/crime npccrime`.
- **The guard service.** Enlist in a village (`/crime guard join`, or the Crime menu on one of its guards), go on duty,
  take a task from its board (patrol, arrest, interview, recovery, rescue) and act within it: lawful capture, search,
  escort and handover, paid once per verified outcome. A guard's own crime suspends or revokes the commission. A Guard
  Badge is presentation only.
- **The gallows** (three parts: the post loads and releases, the crossbeam is the lever; an execution order is always
  kept long enough for its wind-up, as for the guillotine's blade) and the **cord snare**, which
  restrains whoever springs it, only while its owner is online, and never harms anybody. Devices can optionally be used
  unlawfully, with a two-step confirmation (`detention.allowUnlawfulDeviceUse`, off), which is then an ordinary attack.
- **Case evidence.** `/crime evidence cases|view|note|attach`: witness accounts from interviews, goods returned at an
  arrest, capture, handover and rescue scenes, and photographs are attached to their cases, marked as server facts or
  as claims. A note or an item handed in is always a claim and never names or charges anybody; a copy of a photograph
  is not a second piece of evidence. No Exposure build for NeoForge 1.21.1 has been verified, so a photograph is attached
  as an item (a claim) like any other; there is no Evidence-mod adapter.

### Changed
- `npccrime.enableNpcCrime`, `maxActiveNpcCrimesPerVillage` and `minTimeBetweenNpcCrimes` now do what they say.
- Tooltip hints name the field guide chapter that explains an item.

### Known limits
- The Evidence mod could not be verified (no build was available), so its samples are attachable only as items, which
  are claims. No Exposure build for NeoForge 1.21.1 has been verified: Exposure reports `unverified` and photographs
  are items (the Forge 1.20.1 build verifies Exposure 1.7.7 captures).
- Locks Reforged picks are charged only where property law (`townstead.propertyLaw`) names the protected block's
  owner; elsewhere they are reported as unattributable.

## [Unreleased] — Townstead 0.8.0 compatibility

The NeoForge 1.21.1 port of the same work on the Forge tree. Adopts Townstead 0.8.0's versioned API while keeping every older Townstead working, repairs the equipment, needs
and facility paths 0.8.0 changed underneath MCA: Crime, and reports precisely what still depends on upstream work.
No world-schema step, no network-protocol change; two new `[townstead]` keys, both off by default. The support matrix
is `docs/townstead-0.8.0/TOWNSTEAD.md`; the runtime evidence is `docs/townstead-0.8.0/VALIDATION.md`.

### Added
- A Townstead **v1 API adapter** (`api.v1`, generation 1, revision 2): bound by exact descriptor, negotiated at server
  start, members added by a later revision gated on it, an unknown generation degraded explicitly. Each capability now
  has exactly one source — v1, the legacy facade, a named internal, a mixin or MCA: Crime — and
  `/crime debug townstead` prints it, with the API generation and revision, the MCA version, the world's Townstead
  system switches, the open event subscriptions and the Chronicle routing table.
- Townstead **event subscriptions** that invalidate cached readings for exactly the villager, village or building they
  name; opened once a server exists, closed at stop and before every reload, never duplicated.
- `townstead.chronicleConsequences` (off): MCA: Crime records completed restitution, completed civic service and
  custody care in Townstead's Chronicles, and fills the one player-deed gap Townstead's own bridge leaves (MCA:
  Reputation installed but not receiving MCA: Crime's deeds) for public, witnessed, unmasked deeds only. Delivered at
  most once through a durable claim; four `external` templates ship in `data/mcacrime/chronicle_event/`.
- `townstead.politicalContext` (off): the faction holding a settlement, its form, its head and how many
  offices it fills, in `/crime debug townstead village`; display only.
- `McaCrimeApi.registerCombatExemptionProvider`: a structured, scoped combat-exemption decision per act, the proposed
  replacement for Townstead's capture-amnesty mixin. Honoured only within its dimension, window, act kinds and listed
  participants; never for a player victim or for theft or kidnapping.
- `townsteadProbeTest` takes explicit Townstead/MCA pairs (`-Ptownstead076Jar`, `-PtownsteadJar` with
  `-PtownsteadMca`, or `-Ptownstead080Jar`, which pairs with the MCA 7.7.37 Townstead's build names and which has not
  been published yet) and `-PrequireTownsteadProbe=true`, which fails a run with no jar or with every test skipped.

### Fixed
- **Townstead 0.8.0 display props became real items.** A work-tool or serving prop could be dropped as death loot (in
  addition to the real tool, which MCA drops), seized by a search, or count as a drawn weapon. Props are now never
  transferred, whatever the switches say, and the obsolete copy-ordinal work-tool mixin is refused by structure on 0.8.0
  (it matched nothing there while reporting itself installed). On 1.21.1 a prop carries a `townstead:prop` custom-data
  key, plus MCA's `mca:temporary` component on MCA builds that register it (7.7.36-beta.3 does not); MCA's own
  generated equipment carries that component too (uniforms and mourning flowers, by Townstead's account), and is
  likewise never dropped, seized or counted as a weapon by MCA: Crime.
- **Every facility assigned to a recognised building read as missing on Townstead 0.8.0**, which migrates its old
  building overlays back into MCA and clears them. Buildings are now enumerated through v1; with no upstream revision, stored references are revalidated
  by a geometry signature, an empty answer is only ever "unverified", and an id Townstead removed and re-established is
  stale rather than silently re-attached.
- **Disabled needs counted against villagers.** A prisoner whose thirst was not being simulated (a thirst mod removed
  after thirst had drained, for instance) still read as "parched" and could be sent into custody recovery. Needs are now read on Townstead's own scales; disabled and missing needs decide nothing, energy is no
  longer inverted, and temperature asks for shelter rather than food.
- Custody feeding offers what Townstead would let the prisoner eat or drink (datapack drinks, diet foods, consumer
  restrictions), never a multi-serving item.
- Closing a Townstead conversation for a Crime menu restores the player's own HUD setting instead of always showing
  the HUD, and a refused menu request no longer turns the next ordinary close into a second cleanup.
- A world with Townstead's `reactions` system switched off is no longer sent reactions.

### Changed
- `townstead.equipmentProvenance` now governs only the pre-0.8.0 work-tool record; prop recognition is unconditional.
- A recognised building is suggested for a facility role only when Townstead reports it complete.

### Known limits
- No Townstead 0.8.0 NeoForge jar has been published, so this build is verified against the v1 API compiled from the
  reviewed source, by unit tests over a generated v1 surface, and at runtime only against the published Townstead 0.7.6.
- Work suspension stays start-gate only, Townstead's capture amnesty stays broad and native, and storage receipts and
  building revisions do not exist upstream; `docs/TOWNSTEAD_API_REQUESTS.md` lists what would close each.

## [0.8.0] — 2026-10-21

The NeoForge 1.21.1 port of Forge 0.8.0: commands find the villager you mean, the guillotine says what it is
doing, key copying is teachable, and every mask takes every dye. **Network protocol `"21"`** (from `"20"`):
one new payload, `mcacrime:server_rules`, carries the server's effective key-ring capacity, so client and
server must update together. **0.7.9 was never published on its own**, so coming from 0.7.8, the last
published release, this release also carries everything in 0.7.9 below: the protocol moves from this port's
`"18"`, GeckoLib becomes required, four COMMON keys are added, and the world migrates to **schema 18**, so
back up the world first and roll back to 0.7.8 only from that backup. 0.8.0 adds no schema step of its own;
worlds saved by 0.7.8 and by 0.7.9 were both reopened on 0.8.0 (`docs/0.8.0/VALIDATION.md`). **One new item
data component**, `mcacrime:key_ring_labels`, optional and written only on a ring holding a renamed key: an older
jar does not know it, so roll back with the pre-upgrade backup rather than by swapping jars. 0.8.0 itself
adds or removes no config key; two descriptions are corrected and one validation warning is new. New recipe
serializer `mcacrime:key_mold_imprint`, new creative tab `mcacrime:masks`, and new dyed-mask art that
resource packs retexturing masks should also cover. See `docs/MIGRATION.md`.

From Forge 0.8.0:

### Fixed

- **`/crime mug` and `/crime report` could not select anybody.** The gameplay ray passed the squared reach
  to `ProjectileUtil` as a box inflation, which put the player's eyes inside every hitbox, so an aimed
  villager was never hit and the commands answered "no target" or "no guard available" (reproduced on
  Forge 0.7.9 with a villager three blocks away; the NeoForge 0.7.9 jar makes the same call). Both now
  take the entity under the crosshair within the 4-block gameplay reach, clipped against blocks, and the
  action re-checks the same reach before it commits.
- **Operator villager commands changed the wrong villager.** `/crime job assign`, `/crime job clear` and
  `/crime debug villager` picked the nearest MCA villager in an 8-block box: a closer bystander beat the
  one being looked at, a box corner 10.6 blocks away counted as in range, and a villager behind a wall was
  chosen. They now use the villager under the crosshair, or, when nothing is aimed at, the only visible
  candidate within a true 8-block sphere; with several, they ask you to look at one or name it.
- **"No villager nearby" covered every failure.** Aiming at a vanilla villager, an MCA zombie villager or
  another mob, a target behind a wall, several candidates, a console sender and a missing MCA binding now
  each get their own message, and an ineligible villager (a child, say) gets the job service's own reason.
- **A guillotine whose blade fall was not shorter than the order window never executed.** With
  `detention.guillotineActivationDelayTicks` at or above `sentencing.capitalPunishment.executionDelayTicks`
  the order expired before the blade landed, for the lever and for guard-led executions alike. An order
  now lasts at least the blade's fall plus 3 ticks, and `/crime validate` says when it had to be stretched.
- **A blade could use the wrong order.** A fall persisted from an earlier order could land under a newer
  order for the same subject and device. Each release now carries the order it was armed with, and the
  blow lands only if that exact order, device, occupant, actor and live capital sentence still hold.
- **Breaking a pillory's lower half left its upper half floating**; both halves and any frame now go.
- **Two players could secure the same pillory in the same moment.** A second toggle inside half a second
  of another player's is refused as busy.
- **Comments and config descriptions described execution behaviour that does not exist**: an
  unauthorised drop opening the device, an unload keeping an execution alive, and a no-device shortcut in
  `/crime capital execute`. They now describe what the code does: an unload or restart cancels the order,
  and a cancelled order harms nobody and frees nobody.
- **Key rings showed the client's own capacity setting.** The tooltip now shows the server's value, or says
  the capacity is unknown before the server has sent it.
- **Binding a key could fail silently.** A full ring, a lock whose first key was already issued and a lock
  that is not yours now each say so, and a wrong key, a key from before a rekey and a ring holding no key
  for the lock are told apart.
- **A key renamed at an anvil lost its name on a ring.** The name now travels with the ring, in the new
  optional `mcacrime:key_ring_labels` component, and comes back when the key is taken off.
- **Dyeing an undyed mask white counted as no change** (an undyed mask also reads as white). Whether a mask
  carries a `minecraft:dyed_color` component now counts, not only the number.
- **Most dyes barely showed on dark or strongly coloured masks, and dye flooded lenses, eyes and straps.**
  A dyed mask now draws a neutral dyeable base under its original details (see Added).

### Added

- **`/crime help [topic]`**: `commands`, `targeting`, `guillotine`, `keys`, `keyring`, `keymold` and
  `masks` (with aliases such as `key_ring`, `mold`, `pillory` and `dye`), read-only, for every player and
  from the console. `/crime` alone opens the overview. Links to mutating commands suggest the command
  instead of running it, and operator lines are shown only to players allowed to use them.
- **Explicit targets**: `/crime job assign thief [target]`, `/crime job assign fence [target]`,
  `/crime job clear [target]` (level 3) and `/crime debug villager [target]` (level 2) take one entity and
  work from the console. **`/crime debug target [target]`** (level 2) reports how a target was chosen, its
  registry id, distance, sight line, MCA recognition and binding state, and the rejection.
  **`/crime debug mca`** (level 2) reports the MCA binding.
- **The pillory and guillotine say what happened** on the action bar, once per change: an empty pillory and
  where the subject stands, who was secured or released, an occupied device, a blade armed (with its delay),
  an order that became void and why, a disabled feature, and why a placement was refused (place the
  guillotine on a pillory, blocked, too high, no room, no ground). Holding a block still places it.
- **Tooltips that teach**, with Shift for details and a pointer to the matching help topic, on the pillory,
  guillotine, keys, key rings, key molds, baked key molds, handcuffs and shackles keys, and masks. A blank
  baked mold says it cannot cast; a ring lists its keys by name.
- **Blank-mold impression**: a blank Key Mold and a bound Key in a crafting grid make a recorded Key Mold
  and return the key. The clay-ball impression is unchanged.
- **Every mask in every dye.** All 16 styles take all 16 dyes at the Mask Station, and a style recolours
  itself through its own restyle recipe. A standard colour names the mask ("Blue Plague Doctor Mask"); a
  blend or custom colour shows "Custom colour", with its hex code in advanced tooltips. A **Masks** creative
  tab holds each style's original followed by its 16 colours (272 stacks), and creative search finds them
  by colour. A dyed mask washes clean in a water cauldron, which removes only the colour and uses one level
  of water. The Mask Station has a help button and its preview names the colour and whether a restyle keeps
  the mask's wear and name.
- **Dyed mask art**: each style's dyed look is a neutral base the dye tints with its original details drawn
  untinted on top, in the inventory, in the hand, on the ground and worn. Undyed masks draw exactly the
  art they always did. Generated by `tools/art/build_mask_dye_layers.py` (author tool, `--check`).
- **Recipe-book unlocks** for the 32 fixed recipes: picking up an ingredient (an iron nugget, say) adds the
  recipes that use it to the vanilla recipe book. Key copies, molds, rings and Mask Station recipes depend
  on the item's data and are taught by `/crime help` instead.

### For pack authors

- A dyed mask's item model is `models/item/<style>_dyed.json` (layer 0 tinted base, layer 1 untinted
  detail; the Highwayman's Domino keeps its hand-built model with a matching element pair), selected by the
  `mcacrime:dyed` predicate added to each `models/item/<style>.json`. Its textures are
  `textures/item/<style>_dyed.png`, `textures/item/<style>_dyed_detail.png`,
  `textures/models/armor/<style>_dyed.png` and `textures/models/armor/<style>_dyed_detail.png`. A pack that
  retextures a mask's original art should retexture these too, or dyed copies keep the shipped look.
- New recipe type `mcacrime:key_mold_imprint` (see `DATAPACK.md`) and 32 recipe-unlock advancements under
  `data/mcacrime/advancement/recipes/` (1.21.1's folder name).

### Port notes

- The washing interaction is vanilla's `CauldronInteraction.DYED_ITEM`, registered for every mask in
  `CauldronInteraction.WATER`; masks were already in `minecraft:dyeable`, which 1.21.1's dye blend and
  washing both require.
- New GameTests: `gametest/MaskMatrixGameTests` (the 16 x 16 matrix, recolouring, blending, no-ops, washing,
  restyling, unsupported data, legal state, two players, preview, shift-click, a recipe-generation change and
  the creative tab) and the recipe-book unlock in `gametest/UsabilityGameTests`. New
  `tools/usability` production-server harness carrying the upgrade test the GameTests cannot run.

## [0.7.9] — unreleased

Prepared on 2026-10-11 and never published on its own: these changes first ship in 0.8.0.

The NeoForge 1.21.1 port of Forge 0.7.9, and the release that closes the port's parity ledger: every
feature the Forge build has is now here, and `docs/PORT_PARITY.md` lists only loader adaptations and
build tooling. **Network protocol `"20"`** (from this port's `"18"`): client and server must update
together. **World schema 18** adds explicit custody to stolen-goods records; schema 16 now carries the
village-news table. Back up the world before upgrading. A 0.7.8 jar treats schema 18 as a save from the
future and holds Crime state read-only; rolling back requires the pre-upgrade backup. **GeckoLib is now a
required dependency.** Four new COMMON keys under `[villageJustice]`. See `docs/MIGRATION.md`.

From Forge 0.7.9:

- **Items taken from a thief no longer become a second copy in owner escrow.** Both taking another
  victim's loot from a thief (`frisk/StolenGoodsTransfer`) and an ordinary criminal search
  (`frisk/SeizureLedger`) now file provenance for the item handed to the player, not another recoverable
  item. The default seven-day expiry retires that trail without recreating the goods; claims, arrest
  and death recovery cannot cash it out either. NPC-held property still recovers once, including the
  remainder of a partly taken stack. Legacy records whose custody cannot yet be determined stay intact
  and unclaimable until migration can complete.
- **Royal decrees stop at their village's boundary.** A guard's home village alone no longer authorises
  enforcement wherever the player goes. Guard challenges, arrest and the public `McaCrimeApi.mayEnforce`
  query check the player's current community. Leaving closes a decree-only challenge without counting
  as a refusal; returning restores the decree's local authority. Independent grounds for enforcement
  keep their existing rules.
- **Paying a decree in prison releases a sentence held solely by that decree.** Successful payment now
  runs the same sentence cleanup as withdrawal and voiding, clearing its custody and restraints. An
  independent case or another decree bound to the sentence still keeps the prisoner in custody. The
  fine changes neither Heat nor Karma, and a failed or repeated payment grants no release or extra debit.
- **Restrained players receive their own state changes immediately.** Physical-state updates, removals
  and restraint rig updates now reach the wearer as well as the players tracking them
  (`PacketDistributor.sendToPlayersTrackingEntityAndSelf`), fixing stale local restraint state until
  reconnect, the defect recorded in `docs/0.7.7/VALIDATION.md`. Distant players receive no additional
  broadcast, and the packet format is unchanged.

Forge features this port had not taken, now ported:

- **Player crime reports.** After a robbery or a witnessed attempt, a player can approach a guard
  peacefully and choose **Report a crime**, or use `/crime report`; `/crime reports` lists accepted
  reports. The server supplies the accounts, an unknown suspect stays unknown, and acceptance either
  dispatches a guard or waits for one. Threat and report receipts live in their own saved data
  (`mcacrime_player_reports`). Four payloads, two screens, `action/handler/ReportCrimeActionHandler`,
  `report/*`.
- **Village news through MCA's mailbox.** Relevant public outcomes and personal report and recovery
  updates arrive as digests through `/mca mail`; `/crime news on|off|status` manages a subscription. On
  1.21.1 MCA's inbox holds `PlayerSaveData$Letter` records rather than NBT, so a Crime letter is marked
  by its title (`mcacrime:news/<edition>`), which MCA saves and never shows, and its pages are parsed
  against the server's registries only at delivery. Delivery receipts are saved with MCA's own mailbox
  through `MailboxMarker`, a third marker in the optional, plugin-gated `mcacrime.mca.mixins.json`,
  matched by exact descriptor on every build in `mca_probe_versions`.
- **Per-world game rules.** Seventeen settings can be owned by the world: `mcaCrimeUseWorldRules` and the
  `mcaCrime*` rules, edited in Create World or with `/gamerule`, plus `/crime rules status|import|defaults`
  (`config/CrimeGameRules`, `CrimeWorldSettings`, `CrimeSettingsTransitions`, and the accessor mixin
  `GameRuleTypeAccessor`, the thirteenth common mixin). Overrides default off, so an upgraded world keeps
  its COMMON config.
- **Jurisdiction and institutional-service APIs** for MCA: Kingdoms: `api/JurisdictionPolicyApi`,
  `api/jurisdiction/*`, `api/InstitutionalServiceApi`, `civic/InstitutionalWorkshopPolicy`, and
  `McaCrimeApi.mayEnforce` with the decree basis. `neoforge.mods.toml` orders `mcakingdoms` and
  `ultima_kingdoms` BEFORE, as on Forge.
- **GeckoLib mask models.** Every mask style is worn as its shaped GeckoLib model with the Forge build's
  art, tinted by its dye (`client/render/mask`). GeckoLib for NeoForge reads the worn model from the
  item's `GeoRenderProvider`, installed from the client entrypoint so common code names no client class.
  New item art for all sixteen masks, the padlock (drawn on a diagonal and turned upright where it
  hangs, as on Forge), duct tape and the Sand Bottle; the Highwayman's Domino has a 3D item model. The
  Raven Mask is now the **Plague Doctor Mask** and the Iron Skull Mask the **Balaclava**; ids are unchanged.
- **Deceased case resolution.** The confirmed death of an MCA villager suspect closes their open cases
  as `DECEASED`, shown in the case ledger.

Port fixes that bring behaviour back in line with Forge:

- **Real right-clicks reach Crime before MCA's screen.** Every MCA 1.21.1 build opens its interaction
  screen from `interactAt` and answers SUCCESS on both sides, so a real client's click on an MCA villager
  arrived only as `EntityInteractSpecific` and the plain `EntityInteract` never followed. The victim-memory
  refusal gate and empty-hand apology, the armed Crime-menu trigger, Sand Bottle throws and chain tethers
  all listened to the plain event only, so on this port MCA's screen opened instead. They now also take
  the precise event for an MCA villager, at their usual priorities, and `action/McaVillagerClicks`
  remembers each decision so a click whose plain half also arrives is decided once.
- **A newly placed lock issues its first key.** The owner (or an operator) binds the first blank key
  exactly once; rekeying reopens that window; a lock saved before this release counts as already issued.
  This was the "newly placed padlock refuses its first blank key" defect. Two-block doors and chests
  resolve to one canonical lock.
- **Bunks are real beds and remember the right home.** The bunk answers NeoForge's `isBed`, so a sleeper
  is no longer woken the next tick, and answers a respawn there with vanilla's safe stand-up search. The home it
  displaces is kept on the player for the whole custody episode (`bunkRespawn` in player data), repeated
  bunk sleeps keep that home, and it comes back with its angle and forced flag when the episode ends,
  also at the next login after an offline release. A newer spawn the prisoner chose is left alone.
- Struggle clocks belong to the worn restraint, so switching slots cannot reset them; a forced chain
  mount or dismount is no longer refused as the subject's own action; an escort's tether moves with the
  custody and is renewed rather than stacked; Imbue damage is never treated as the captor's own attack;
  a restricted subject's actions are checked against the full restraint policy, including the profile of
  a pillory or guillotine holding them; guards pursue an NPC criminal only while it is an arrestable suspect; a village's
  security view counts only identified reports accepted in that village; an identified accepted report
  makes its case public to the receiving authority, including a wilderness case; and the arrest-phase
  restraint pass no longer touches a custody row that may be absent.
- Language: 80 keys added and four corrected, matching Forge (`Leg Handcuffs`, the locked-restraint
  rescue message, and the two renamed masks). The Safe's loot table has no explosion-survival roll, as
  on Forge, so an explosion that breaks a Safe drops it like any other qualifying break.

Tests: `StolenGoodsCustodyTest` and every other Forge-only suite (world settings and `/crime rules`,
jurisdiction and workshop policy, reports, news, first-key initialization, bunk persistence, the 15→16
and 16→17 steps, `ModsTomlOrderingTest`), plus GameTests for real right-clicks, the armed trigger, restraint
recipients, legacy property custody, the re-theft and seizure custody checks, and a news letter through
MCA's real mailbox; `McaJusticeTargetTest` now checks the mailbox hooks on all five fleet jars.

## [0.7.8] — 2026-10-10

The NeoForge 1.21.1 port of Forge 0.7.8. Network protocol `"18"` on this port: client and server must
update together. World schema 17, through two stamp-only steps (16 is the Forge build's village-justice
schema, taken here as a stamp so both trees agree on what 16 and 17 mean): nothing is rewritten, and a
0.7.7 save loads with an empty decree table. New COMMON keys in `[capitals]` and `[capitals.decrees]`,
all documented in `CONFIG.md`.

- **The Blueprint counts Crime's cell blocks toward MCA's prison.** `mcacrime:reinforced_bars` and
  `mcacrime:reinforced_bars_gap` join `#mca:iron_bars`, and `mcacrime:cell_door` joins `#mca:iron_doors`
  (`data/mca/tags/block/`, `"replace": false`). MCA's prison definition is unchanged in every build in
  `mca_probe_versions`, and no other MCA building type reads either tag. Crime's blocks count wherever iron
  bars and an iron door count: on MCA 7.7.36 a room counts the blocks standing inside it rather than its
  walls, so eight bars and a door inside the room, with a vanilla bed, make a prison, for iron and for
  Crime's blocks alike. The Blueprint then asks prison or house; choose prison.
- **Royal decrees (MCA Capitals).** As on Forge: the player who rules an active capital may declare a
  player below Noble status in that capital wanted in that village alone, from the Crime menu on one of
  its guards or court officers or with `/crime decree`, with no operator level. Every fact is read from
  Capitals on the server for every action; anything it cannot confirm is refused. The village's guards
  challenge for the fine or surrender; a decree-only arrest carries at least `sentenceTicks`; paying or
  serving it ends the decree. No Heat, Karma, band, Wanted flag, bounty, case, reputation or hearts move.
  Lifecycle, commands and limits are in `docs/0.7.8/CAPITALS.md`. Bound against NeoForge Capitals 1.3.5
  (`capitalsProbeTest`, paired with MCA 7.7.36-beta.3).
- API: `McaCrimeApi.decrees(server, player)`, `api/model/DecreeView`, `api/event/DecreeChangedEvent`. The
  Forge build's `mayEnforce` change has no counterpart here, since that method belongs to the jurisdiction
  API this port does not carry.

## [0.7.7] — 2026-10-10

The NeoForge 1.21.1 port of Forge 0.7.7, at behavioural parity. No network protocol change. One
additive save field: a jail sentence now records the Heat it answers for (`sentenceHeat` in the player's
jail state); a sentence saved by an earlier version loads without it and settles an amount derived from
its bound cases instead, so existing saves load unchanged. Eleven new COMMON keys, all documented in
`CONFIG.md`; their defaults are listed below.

- **Established villagers are no longer recruited as criminals.** Only the settlement thief route used
  to ask whether a candidate was employed; the wild route (any villager with no MCA home village, which
  is exactly a player's trading hall) and the fence route asked nothing, and no route looked at trading
  history, so a master librarian could become a Thief and the occupation transaction cleared its trades.
  Every automatic route (settlement sweep, Mask Station walk, wild route, fence roll) now recruits only an
  adult with a readable `none` profession, zero trading XP, level one and no used offer
  (`job/RecruitmentEligibility`); anybody else is skipped before any random roll and is never walked to a
  Mask Station. Profession, offers, XP and workstation are left exactly as they were. Existing thieves
  keep their bypass, and `/crime job` and the API keep their behaviour. **Trades that were already lost
  to an earlier conversion cannot be restored:** the transaction's snapshot lived only in memory.
- **Villager speech has a range, and an accepted apology is honoured.** A line now reaches only a
  listener in the same dimension within the new `dialogue.speechRadius` (16 blocks), checked before the
  pair cooldown is stamped, so a villager whose chunk another player keeps loaded no longer tells
  somebody across the map or in another dimension that it would rather not speak to them. A click is
  routed only for a villager within the player's entity interaction range. The refusal gate now reads
  the apology flag (`memory/ConversationGate`): once every blocking memory has been apologized for,
  conversation resumes at once unless one is grave (severity 0.8 or more, or more than two repeats); a
  grave one says so and how many days remain (`mcacrime.apologize.still_wary`). Memories stay scoped to
  the villager and the offender, so a second player is never refused, blamed or messaged for somebody
  else's crime. One constant now defines "grave" (`VictimCrimeMemory.GRAVE_SEVERITY`), so an apology for a
  single punch (severity 0.7) softens fifteen percent of the anger instead of three. The refusal line
  says the true reason, and the how-to hint appears only when the click was not the apology gesture.
- **Murder no longer costs hearts with villagers who never saw it.** MCA itself docks 20 hearts from
  every villager within 32 blocks and from the victim's loaded family, with no sight check, and this port
  had no hook into that at all. It now has MCA's two heart sites, and the friend test in MCA's hurt handler (see
  the mugging-defence entry below), in a third, optional, plugin-gated mixin config,
  `mcacrime.mca.mixins.json` (Forge's mailbox hooks belong to village news, which is not ported), verified
  against all five builds in `mca_probe_versions` and applied in the GameTest server. Each mourner goes through `relationship/NativeHeartPolicy`:
  `relationship.murderHeartPenalty=false` costs nothing, `murderHeartsRequireWitness=false` restores
  MCA's value, a masked killer whose mask hides identity costs nothing, and a mourner who did not identify
  the killer keeps their hearts. An exempt Thief fight costs nothing, now that the Thief combat policy is ported (below). MCA: Crime's own heart loss no longer stacks: it skips
  every mourner MCA already charged, skips all personal hearts for a hidden masked offender, skips
  killing loss with the penalty key off, and, if the native hooks did not apply, skips its own killing
  loss and says so once in the log; `/crime validate` now reports whether the hooks applied. Hearts and
  community standing are separate controls: neither new key changes standing.
- **Minor friendly fire is forgiven once.** One light hit (final damage at most
  `detection.minorHarm.minorHarmMaxDamage`, 2.0) on a protected villager, by the attacker's own blow or
  projectile, with no mugging in progress and no existing memory of the attacker, is forgiven with a
  warning and a `minor_harm_warned` line, at most once per attacker and victim per
  `minorHarmWindowTicks` (6000) and for at most `minorHarmMaxVictimsPerWindow` (3) victims per attacker.
  It creates no case, Karma, Heat, memory, observation or reaction, and MCA's own hurt hearts for it are
  held back and then dropped; every later hit in the window is charged normally, and a lethal hit never
  qualifies. Self-defence, lawful force and `raidGrace` are decided first and are unchanged. With MCA: Reputation
  0.6.1 or newer recording villager assault itself, the same hit is answered as exempt through its
  per-incident exemption query (ported in this release, below). The grace ledger is in memory: a relog keeps it, a server restart
  clears it. The validator reports a window shorter than `harmCooldownTicks`.
- **Startup with Dramatic Doors fixed.** Dramatic Doors adds a `waterlogged` property to every
  `DoorBlock` from mixins on the door's constructor and state definition. The cell door and the
  reinforced bars restated their vanilla parents' properties instead of inheriting them, so the injected
  property was missing and the constructor hook threw during block registration (`Cannot set property
  ... waterlogged ... as it does not exist`); every MCA: Crime registry object was then absent and the
  load failed. `CellDoorBlock` and `ReinforcedBarsBlock` now extend their parents' state definitions and
  default states, so whatever another mod adds to every door or pane is carried, with its default.
  Reproduced on a real Forge 47.4.23 client with the shipped 0.7.5 jar and Dramatic Doors 3.3.3; the fixed
  jars launch with Dramatic Doors 3.3.3 on Forge and 3.3.2 on NeoForge 21.1.250, and the cell door then
  carries `waterlogged`. Placed doors and bars keep their state.
- **A loading error is no longer hidden behind a second crash.** When any mod fails to load, NeoForge
  keeps firing client screen and tick events on its error screen while MCA: Crime's CLIENT config was
  never loaded, and the MCA screen button read it and threw `Cannot get config value before config is
  loaded`, replacing the real error. `McaCrimeConfig.clientLoaded()` now gates that button, the player-card
  hooks, the name-tag renderer and the HUD overlays, so the error screen shows the actual failure.
- **Stolen property can be searched for and taken back.** A thief's stolen-goods ledger now appears in the
  existing search screen (`frisk/StolenGoodsInventoryProvider`), one slot per theft, each labelled with
  whose it is, the searcher's own property first. Who searches decides what a take is
  (`frisk/StolenGoodsTransfer`): the owner recovers it, with no theft filed; a lawful search seals it for
  its owner, not for the thief; anybody else steals it again, filed as a new theft that still names the
  original owner. Recovered and sealed property goes through the same receipt-backed escrow as recovery on
  arrest and death: what cannot be handed over at once (the owner is offline or has no room, or the purse's
  currency provider is unavailable) is held and paid at login, never twice; the owner's own take needs room
  in their inventory first. A stolen purse moves only as the currency it was taken in, and only the
  owner or a lawful search can take one (`mcacrime.msg.frisk.not_your_purse`). Every take is checked
  against the live session, reach, line of sight, restraint, custody and the slot's revision, and is
  keyed by a transfer id, so a replayed packet or a second searcher moves nothing. A record whose item
  can no longer be decoded stays in the ledger instead of being shown.
- **A player thief's death no longer duplicates what they took.** Confirmed death escrowed every ledger
  record naming the dead entity as thief. That is right for an NPC thief, who holds stolen goods only in the
  ledger, but a player who took something through a criminal search carries the item itself, so their
  death handed the owner a second copy while the first dropped. Death recovery now applies to non-player
  thieves only; a player's record stays as provenance until it expires.
- **Fighting off a mugger is lawful.** Under every `thiefCombatPolicy`, the victim of a mugging may hit
  the mugger from the moment the hold-up starts. The threat is recorded when the session opens
  (`mug/npc/MuggingThreats`) instead of being read from the session, so the punch, drawn weapon, sand or
  death that ends the session is still self-defence when it is classified, and the right lasts
  `villageJustice.thiefDefenseGraceTicks` after the session ends (a mugger running off with the purse);
  `0` now ends it with the session. The victim's own blow, arrow or pet interrupts the mugging at once
  (`victim_resisted`). Melee, projectiles, tamed animals, non-damaging acts and killing blows share one
  decision. An exempt act files no case, Heat, Karma, memory or observation; the native hooks suppress
  MCA's own hearts, gossip, murder-witness blame and guard alert (its bounty on the villager and the
  guards' warning and attack); MCA: Reputation 0.6.1 or newer is told the incident is exempt. Killing
  the mugger stays exempt under `ALL_THIEVES` and `EVIDENCE_REQUIRED`; under `NORMAL_LAW` it is charged,
  as excessive defensive force. Children, guards, unresolved roles and a mugger already restrained or in
  custody are never fair game, and none of this pays a reward.
- **Only a canonical adult Thief may mug.** Nothing on 0.7.6 lets a real nitwit act, and 0.7.7's
  recruitment rule (above) admits only a `none` profession. Two gaps remained around a Thief record: age
  was asked only of a recruitment candidate, so a record on a child (from a migration, an edited save or
  the API) could act; and when another mod or a player changed a Thief's profession, the lifecycle ran the
  full retirement, which zeroed the new profession's trading experience and erased its work memories. Age
  is now part of the actor test at every step of a mugging; a profession change mid-mugging ends the
  session before anything is taken; and an external change retires only the Thief record, leaving the new
  profession, its experience and its workstation alone. `/crime debug thief [villager]` reports MCA's
  native profession and label, the clothing, the Crime record, the eligibility facts and why the villager
  may or may not act now.
- **Guards keep their fights.** Ending any of this mod's reactions cleared the villager's attack target,
  whoever had set it, so a guard MCA had sent after a monster, or one this mod had just ordered to use
  force, could lose the fight on the next reaction exit. A release now clears only a target this mod
  assigned, so MCA's own fights survive; a sleeping villager still drops every order, whoever gave it.
  Challenges, the response window and arrest rules are unchanged.
- **A sentence ends without leaving the prisoner a target or stuck.** Every way a sentence ends now has
  one defined effect (`jail/SentenceDisposition`): serving it, or the captivity cap, marks its cases served
  and settles its Heat; bail and a pardon settle its Heat; an operator's `/crime release` or a jail that no
  longer exists ends the custody and forgives nothing, releasing the cases for a later arrest and holding
  guards off for `jail.adminReleaseRecoveryTicks`. A sentence records the Heat it answers for and settles
  exactly that once, net of decay while serving, so a released prisoner is no longer Wanted for the crimes
  they served time for, while Heat from crimes committed in the cell survives. A sentence whose every case
  has been pardoned or paid ends on the jail clock's next second. Release cleanup (holding cell, custody,
  escort, cell reservation, the guards' stand-down and the arrest phase) is called directly rather than
  from the release event and each step runs even if another throws, so one failing listener no longer
  leaves a cell or a custody behind. A holding cell whose door side is blocked still lets its prisoner
  out, through the ring around the cell or, for a player, the world spawn. A prisoner who slipped their
  cuffs but is back inside the jail and still in lawful custody resumes serving. `/crime status` shows
  the charges, the time left, why the sentence is paused, the Heat it will settle and the options (bail
  when it is offered).
- **Operators can inspect and repair a stuck prisoner.** `/crime repair <player> [inspect]` (permission 3)
  names each problem it finds (an unreachable jail, a stale escape, a sentence resolved elsewhere, an
  overdue release, an orphaned holding cell, custody, arrest phase or restraint, or an escape awaiting
  recapture) and repairs what it can; none of its repairs forgives a crime. The safe subset also runs at
  login, after arrest reconciliation, which is how a record orphaned by a crash or an interrupted escort is
  put right without anybody asking.
- **The Thief combat policy is ported.** This port gains Forge's `[villageJustice]`
  `thiefCombatPolicy` (`ALL_THIEVES`) and `thiefDefenseGraceTicks` (1200) as COMMON keys; Forge's per-world
  game-rule override has no equivalent here. With it come the mugging-defence rules above, the MCA:
  Reputation per-incident exemption bridge (`compat/ReputationExemptionBridge`, registered with
  Reputation 0.6.1 at runtime), the vanilla gossip and murder-witness hook (`mixin/ThiefGossipMixin`) and
  the MCA guard-alert hook. `/crime validate` reports the policy and the bridge's status.
- **Prisoners can break out of a `PHYSICAL` jail, and the setting reaches everybody serving.**
  `jailContainmentMode` was read from a snapshot taken at jailing, so switching a server to `PHYSICAL`
  changed nothing for anybody already inside, while the villager side read the live value. Every sentence
  now follows the live setting. Under `PHYSICAL` a prisoner may break any block of their jail region,
  assigned jail or built holding cell alike, and walking out is a jailbreak: one charge with its Karma and
  Heat, the escaped flag (guards pursue), the sentence's cases marked escaped, the clock and the captivity
  cap paused, a built cell taken down, and no teleport back. The jail never pulls an escaped prisoner back
  afterwards, whatever the mode becomes; only a recapture or a surrender returns them. Restraints that forbid mining, locks,
  `prison.reinforcedAuthorisedRemovalOnly` and `HARD_CONTAINMENT` still refuse a break in every mode;
  `CONFIG.md` lists the order, and the validator warns when `PHYSICAL` meets a reinforced-block setting
  that leaves a built cell's padlock as the only way out. A built cell's blocks no longer drop when broken,
  by anybody or anything, and taking the cell down puts the terrain back where a wall was dug out instead
  of leaving the hole. `CONFIG.md` said an escaped sentence keeps running; it pauses, and now says so.
- **A paid ransom frees the captive's body too.** The restraint that begins a kidnapping goes on a moment
  before the custody record exists, so it named no custody, and a custody's end takes off only the gear
  that names it: a villager whose ransom had been paid walked home in the kidnapper's cuffs. A kidnapping
  now adopts every involuntary restraint on its captive when it begins, and gear put on a captive while a
  kidnapper holds them belongs to the kidnapping. Its end -- a ransom paid by family or by the village
  fallback, a rescue, the captor going, the captivity cap, an operator -- takes all of it off through the
  ordinary removal path (a supplied item drops at the captive's feet once, or not at all with
  `restraints.escape.returnsWornItem` off) and ends any escort; and for a villager that is loaded, as a
  ransomed one always is, it cuts the chains and anchors, opens any pillory it is locked in, and hands the
  villager back to MCA. The captive's own voluntary gear stays on;
  lawful custody keeps its own rules. The release no longer rides inside the ransom's audit record, so a
  refused record cannot leave a paid captive held, and a payment whose demand names a captor who no longer
  holds the victim fails instead of paying the wrong person. Released while the captive's chunk is
  unloaded, an owed item goes to the player who applied it if they are online, and is otherwise lost, as an
  untied chain is. A full custody table now refuses a kidnapping instead of reporting a capture it never
  wrote.
- **Fighting an outlaw is legal.** New `enforcement.outlawCombatLegal` (on): attacking or killing an outlaw
  is never a crime, with no Wanted status or bounty needed. An outlaw is a Red-band player, or an adult MCA
  Outlaw villager (the `outlaw` profession every supported MCA build registers) who is not restrained or
  held. Against a player it widens only whether a private fight is charged (`pvpCountsAsCrime` still
  decides whether any fight between players is), never whether guards pursue (`redIsLegalTarget`) or
  whether a bounty stands (`bounty.redBandEligible`); `allowKillingRed` keeps deciding the law's own lethal
  force. Against MCA's Outlaw it is a reason every `thiefCombatPolicy` honours, so a blow, an arrow, a
  pet's bite or a kill files no case, moves no Karma or Heat and leaves no memory or witness reaction; the
  native hooks hold back MCA's hearts, gossip, murder witnesses and guard alert; and MCA: Reputation 0.6.1
  or newer is told the assault or killing is exempt. Children, guards and an outlaw in restraints or
  custody stay protected, and `maskSuppressesRedBandTargeting` hides a masked Red player from it. Off
  restores the previous rules. **Limitation:** MCA: Reputation's own in-village player-kill record (its PvP
  setting, off by default) has no exemption to ask, so with it on an outlaw's death at a player's hands is
  still recorded there.
- **Known limitation (pre-existing, found while validating this release, not changed by it):** every
  MCA 1.21.1 build in `mca_probe_versions` opens its interaction screen from `interactAt`, which a real
  right-click sends before the plain interaction, so on this port the conversation refusal and the
  empty-hand apology gesture are bypassed for real clicks (the Crime menu, its keybind and MCA's Crime
  button still offer the apology).
  The Forge build shares the gap with MCA 7.6.x, whose `interactAt` opens the screen too; with Forge MCA
  7.7.x the screen opens from `mobInteract`, behind the gate. Tracked in `docs/PORT_PARITY.md`.
- New keys: `dialogue.speechRadius` (16.0), `relationship.murderHeartPenalty` (true),
  `relationship.murderHeartsRequireWitness` (true), `detection.minorHarm.enableMinorHarmForgiveness`
  (true), `minorHarmMaxDamage` (2.0), `minorHarmWindowTicks` (6000), `minorHarmMaxVictimsPerWindow` (3),
  `jail.adminReleaseRecoveryTicks` (2400), `villageJustice.thiefDefenseGraceTicks` (1200),
  `villageJustice.thiefCombatPolicy` (`ALL_THIEVES`), `enforcement.outlawCombatLegal` (true).
- New lang keys: `mcacrime.job.rejected.established_profession`, `mcacrime.apologize.still_wary`,
  `mcacrime.apologize.still_wary_indefinite`, `mcacrime.minor_harm.warned`, and the `memory_apologized`
  and `minor_harm_warned` dialogue lines; `gui.mcacrime.outcome.npc_mug.victim_resisted`; the
  `mcacrime.stolen.*` slot labels; `mcacrime.msg.frisk.not_visible`, `not_your_purse`, `recovered`,
  `recovered_held` and `sealed_for_owner`; `mcacrime.jail.release_blocked`, `resumed` and `status_hint`;
  the `mcacrime.command.status.sentence.*` lines; and `mcacrime.repair.*` with one
  `mcacrime.repair.finding.*` per finding.
- Runtime checks: new GameTests for the established librarian under a forced sweep, the reopened
  conversation after an apology, a bystander never refused, a listener forty blocks away, a walled-off
  neighbour's hearts, the one-punch grace and every cell door combination; the one-punch apology GameTest
  turns the grace off for its own duration. The gameplay harness now runs two concurrent clients and a
  restart, plus a Crime-alone smoke role, and its single-client flow punches twice. For the corrections,
  `CorrectionsGameTests` adds twelve GameTests on real MCA villagers and guards: the door and bars against
  their parents, the actor matrix and a stale record's retirement, a child Thief, fighting off a mugger
  under `NORMAL_LAW`, a mugger in custody, stolen-property recovery, death escrow for player and NPC
  thieves, a guard keeping and winning its fight with a husk, a guard hurting a Wanted player who refused
  arrest, sentence Heat, the cap, operator release and pardon, and a walled-off cell's exit. The existing
  taut-tether GameTest now puts its subject back before detaching, so its chain no longer lands in the
  neighbouring test. The gameplay smoke role reports the cell door's properties and, when MCA:
  Reputation is loaded, the exemption bridge's status. `MuggingThreatsTest` pins the half-open grace
  window. `OutlawRansomJailbreakGameTests` adds six GameTests on real MCA villagers for outlaws, ransom
  and breakouts: hitting, shooting and killing MCA's Outlaw in front of a witness, with an outlaw in cuffs,
  an ordinary villager and the setting off still charged; a Red player fought with PvP crime on; a
  village-paid ransom taking off the kidnapping's cuffs and gag and paying the chain back once; an
  unaffordable ransom freeing nobody; and digging out of an assigned jail and a built holding cell under
  `PHYSICAL`.

## [0.7.6] — 2026-10-03

- Refresh the client crime status after respawn from the copied server state.

- Fix overflow when calculating currency stack counts near `Long.MAX_VALUE`; extreme balances
  now retain a positive, accurate count for both item currencies and the shared currency API.
  Add boundary regression coverage.
- Allow jail intake when the prisoner is already standing at the assigned jail anchor;
  keep other players blocking occupied destinations. Reproduced through a real multiplayer client.
- Restore the Townstead dedicated-server fixtures after the custody constructor changed.
- Add opt-in real-client gameplay checks for commands, fine refusal/payment/retry, death and
  respawn, jail/release synchronization and expiry, witnessed assault, masked crime/unmasking,
  guard confrontation/surrender, forged response rejection, thief recruitment/retirement,
  multiplayer permissions, and save/restart/reconnect.
- Include the existing MCA: Kingdoms load-order compatibility declaration for `mcakingdoms`,
  while retaining the legacy `ultima_kingdoms` ordering.
- Use the NeoForge server run directory when reusing existing EULA acceptance for runtime checks.

## [0.7.5] — unreleased

MCA: Crime absorbs the working core of the Cuffed feature set as native code on the NeoForge 1.21.1
line, mirroring the Forge 0.7.5 release. One physical-restraint engine replaces the single-slot
restraint enum, the capture channel, the cuff-escape path, the kidnapping teleport tether, the NPC
leash and the wrist-only rendering. Everything legal — cases, sentences, witnesses, bounties,
ransom, property, facilities, occupations, masks and the companion integrations — is kept and
extended. One feature here is **not** from Cuffed: a capital sentence for killing a guard, scoped in
by the user and behind its own config group.

Compatibility: Minecraft 1.21.1 · NeoForge `[21.1.248,21.2)` (see `gradle.properties`; the version
ranges live there and nowhere else) · MCA Reborn mandatory at runtime · world schema **15** ·
network protocol **17**. Neither Cuffed nor Locks Reforged is required for anything in this release:
restraints, locks and lockpicking are all native. Cuffed installed alongside is detected by mod id
and handled by `compatibility.cuffedCoexistence` (`WARN` by default). Locks Reforged remains an
optional companion for its own locks and for fence stock; on a block it already owns, MCA: Crime
refuses to be the second lock (`locks.foreignLockPolicy = REFUSE`). The protocol bump means an old
client fails its handshake cleanly instead of decoding a multi-slot payload as the old one. The
protocol number is this line's own -- the Forge line carries a different packet set and numbers its
protocol separately -- and a Forge 1.20.1 client cannot join this port either way.

### MCA: Kingdoms rename (2026-10-01, mirrored from Forge)

- `neoforge.mods.toml` declares `mcakingdoms` and, for one release, the pre-rename `ultima_kingdoms`, both
  `BEFORE` as on Forge (this branch had `ultima_kingdoms` `AFTER`; Kingdoms consumes this mod, so `AFTER` would
  be a sorting cycle once Kingdoms exists for NeoForge).

### Cell doors, bars and padlocks (2026-09-30)

Mirrored from the Forge 1.20.1 line.

- **Bars join the cell door.** Reinforced bars now reach into a barred cell door and the gapped window
  along their plane (`ReinforcedBarsBlock.joinsPanel`); vanilla's final connection rule joins neither,
  so each stood in its run with a bare post and a half-block gap on either side.
- **The cell door lines up with its bars**: barred with bars on one side and bars or a solid face on the
  other, both halves always agreeing, the gapped window counting as bars. A door against a pillar used to
  stand behind the bar line as a plain door.
- **An open barred door is solid where it is drawn** (`CellDoorShapes.openInBars`): vanilla's open shape
  blocked the other side of the doorway.
- **The padlock hangs on what it locks.** `calculateBoundingBox` took the entity's block to be the air in
  front of the support, as an item frame's is, so every padlock hung half a block back from the block it
  locks. It now hangs just in front of the block's closed surface (`entity/PadlockPlacement`): on a door,
  on the lock plate across the seam and on the broad face the player stood before; on a chest, on the
  chest's own face rather than the block's edge. The box stays centred inside the locked block, because `setPos` turns a position back into a
  block, and is grown to hold the padlock where it is drawn. This line's icon is already upright, so it is
  not turned. A placed padlock rechecks its place every second, so one already in a world moves on its
  own; bars and doors already built take the new joins at their next neighbour update.
- **Padlocks keep their facing**: saved now, and recovered from the stored yaw for an older save, where a
  reload used to turn every padlock south.
- The prison lamp (`reinforced_lamp`) is redrawn in a medieval style: a dark, riveted iron frame around
  four warm amber panes.

### Audit remediation (2026-09-30)

Mirrored from the Forge 1.20.1 audit of the same date, where the files exist on this line.

- **Restraints respect reach and sight.** `restraints.application.maxRangeBlocks` and
  `requireLineOfSight` were read by nothing but the validator and the preset writer, and the crime menu
  checks reach only when it opens, so a Restrain click could cuff somebody across the village while the
  menu stayed open. `RestraintService.evaluate` now refuses an application by somebody else beyond the
  range or out of sight (`ApplicationTransaction.Refusal.OUT_OF_REACH`).
- **`restraints.application.channelTicks` works.** Above 0, restraining somebody else -- from the menu
  or by right-click -- is a channel with a progress bar that breaks off if the applier gets out of
  reach, loses sight or stops holding the restraint; the item is spent only when it completes. 0, the
  shipped default, stays instant; self-application and dispensers never channel.
- **A restrained player cannot restrain somebody else.** The interaction router committed a restraint
  application before the LOW-priority restriction backstop cancelled the interaction, so a player in
  handcuffs could still cuff another. The router now asks `RestraintHandlers.permits` first
  (`actorMayUseHands`), the guard the Forge 0.7.5 line already has.
- **The bundle hood can be put on.** `CrimeItems.familyFor`, which every application route asks, now
  recognises an empty vanilla bundle as the hood and refuses a filled one. The bundle is experimental
  in 1.21.1: without the Bundle experiment vanilla neither crafts it nor lets it be used on an entity.
- **Rescues and witnesses move relationships as specified** (spec §10.1): family gratitude reads
  `familyHeartGain`, a rescue raises local village standing by `villageRepRise` (skipped while MCA:
  Reputation keeps standing), and villagers who watched an assault lose `witnessTrustLoss` hearts.
- **Guards finish the chases they start.** `guardThiefResponseRadius` defaults to 16 to match the
  16-block chase leash; at 24 a guard noticing a mugging from beyond the leash gave up on the next tick.
- **An escaped prisoner's sentence stops on screen too.** The self status carries `jailPaused` (seven
  fields, so `NeoForgeStreamCodecs.composite`), the HUD and player card say the sentence is paused, and
  the jail resync rests while escaped. **Network protocol 17**: update client and server together.
- **`restraints.definitions.headTapeMufflesTextChat` does something**: a gagged player's typed chat
  arrives as "mmph" (`restraint/RestraintChatMuffle`).
- A double reinforced stone slab drops two slabs; the Mask Station recipe type registers a recipe-book
  category finder, removing an "Unknown recipe category" warning per mask recipe on every world join.
- The five restraint enchantments no longer name the missing `#mcacrime:exclusive_set/anchor` tag,
  which logged a warning at every datapack load; they stay mutually compatible, as on Forge.
- Config: `presentThiefAsMcaProfession` defaults to `true`; `hearingWitnessRadius` is marked deprecated
  and its incorrect validator rule is gone; the reserved karma reward, anti-farm, NPC-crime throttle
  and dedupe keys say in their comments that they have no effect.

### Family audit remediation (2026-09-28)

- **Launches beside any MCA 7.7 build.** The MCA range was an exact pin to `7.7.36-beta.3+1.21.1`,
  which refused to launch with every other MCA release. `mca_probe_versions` now spans the 1.21.1 line
  (7.7.0, 7.7.13, 7.7.22, 7.7.33 and 7.7.36-beta.3; the oldest comes from Modrinth, the rest from the
  Conczin Maven), the binding probe passes on all five, and the range is `[7.7,8)` like the other ports.
- **Bounty contracts fail again after a restart** (mirrored from Forge). Holders of the MCA: Quests
  "Bounty" contract are read from each player's saved quest data instead of a set that a restart
  emptied, a player who logs in to an empty board has their copy failed, and a copy owed a turn-in
  (credited, already satisfied, or with a bounty payment still pending) is never failed.
- **The MCA: Reputation handshake follows the companion** (mirrored from Forge): asked again after a
  `/reload`, before a batch of deliveries once it is stale, and by `/crime debug integrations`.
- `docs/PORT_PARITY.md` lists every Forge 0.7.5 feature this port does not have yet, and why.

### Family integration pass (2026-09-27, mirrored from Forge)

- **A missing sibling compile surface is a build failure** (`-PskipReputationCompat` / `-PskipQuestsCompat` keep a
  local compile loop possible and refuse to package). The build used to silently exclude `compat/reputation` and
  `compat/mcaquests` when the sibling port's class output was absent, so a clean clone shipped a jar with no
  Reputation or bounty-contract integration while still carrying the `bounty_board` quest JSON that needs it.
- **`apiJar`**: a compile-only API artifact (`api/**` plus the read model its signatures name,
  `ApiJarClosureTest`-checked) so MCA: Quests, MCA: Conversations and Ultima Kingdoms can compile against
  this mod's published surface instead of its class output. The `apiJar` task is reproducible (no entry timestamps, fixed entry order), so a rebuild from unchanged sources yields the same hash and consumers' pins survive it.
- **`CrimeDialogueHooks` / `CrimeDialogueResolver`** (`api/`): an add-on may speak this mod's dialogue
  events in its own voice — MCA: Conversations voices a guard's challenge in the guard's personality —
  with the datapack line as the fallback and a throwing resolver handing over to the next.
- **A victim with no home village is charged to the nearest one** (`detection.communitySearchRadius`,
  default 64, 0 restores the old rule). An assault on a Guard Villagers guard bridged by MCA: Mob
  Compatibility named no community, and MCA: Reputation refused the case as invalid.
- `ReputationCapabilitySnapshot` reports `incident_exemptions_v1`, the capability MCA: Reputation 0.6.1
  adds for the thief-combat exemption `ReputationExemptionBridge` has probed for since 0.7.5; the log
  line now names that version instead of a generic "requires the capability".
- The refused-authority log no longer tells operators to look for a Reputation switch that did not
  exist; it names `coreAuthorityUndeclaredKinds`, and Reputation's new `enableCrimeIntegration`.
- `neoforge.mods.toml` declares `mcaquests`, `townstead` and `ultima_kingdoms` as optional `AFTER` companions with
  range `[0,)` (ordering only, never a launch blocker), the convention MCA: Mob Compatibility documents.

- Added peaceful player reporting from server-authored victim/eyewitness evidence, persistent attempted
  robbery receipts, local responder dispatch and report status screens.
- Added configurable Thief combat exemptions with protected-prisoner exceptions and precisely scoped
  native MCA heart/gossip hooks. Optional Reputation handback coverage uses the separate capability patch.
- Added bounded factual village news through MCA's native mailbox, same-object mail receipts,
  collection dirty marking, personal subscriptions and retained delivery reconciliation.
- Added 17 mapped gameplay rules plus the opt-in selector, Create World controls and operator import/default commands.
- Redesigned the generated temporary holding cell around the prison set: a reinforced-stone floor,
  roof and corner pillars, reinforced bars, and a cell door in the wall facing the arrest, held shut
  by a padlock the mod hangs itself. The padlock can be picked from outside, or through the door from
  inside by a prisoner who kept a lockpick; picking it swings the door open. A player who then walks
  out has **escaped**: the cell comes down as it would on release, the sentence is kept and marked
  escaped, a jailbreak is filed, and nothing that a release means happens; re-arresting them raises
  a fresh cell for the same term. A villager who walks out leaves custody as escaped, its cases stay
  open and marked escaped, and the next guard that recognises it arrests it again.
- A padlock picked off any cell door now swings that door open, and a padlock hanging on a cell door
  holds it shut and answers key and pick interactions on the door until a key is cut for the door
  itself. Previously a padlock on an unbound cell door did not lock it.
- Leaving a jail region is now an escape in every containment mode once a generated cell's door has
  been breached (padlock picked, detached or unlocked); PHYSICAL mode is unchanged, and other exits in
  CONTAINMENT/REINFORCED still teleport the prisoner back. A generated cell that has come down is not
  a jail: walking back onto its ground does not resume the sentence, only recapture or surrender does.
- Fixed the holding-cell journal recording each block before its neighbours had updated it, which
  left bars without arms toward earlier-placed neighbours and made demolition skip them as "changed";
  blocks are now settled against the finished structure before the journal is written, and demolition
  compares by block rather than by exact state so an opened door is still the mod's door.
- Removed `prison.generatedCellPalette` (unreleased): the reinforced cell is the only generated cell.
  Cells already standing restore from their own journal.
- Advanced world schema to 16 (additive news; no invented historical evidence) and protocol to 18.
- Added `InstitutionalServiceApi`, an authenticated workshop-legality read for paid institutional
  services, and `JurisdictionPolicyApi` with the `api.jurisdiction` provider extension, so a
  political mod can supply sovereignty and safe-conduct evidence that Crime interprets. Guard
  challenges consult that evidence, and `McaCrimeApi` gains the matching jurisdiction methods. Both are
  additive, so the API version stays 2. They are the provider half of Ultima Kingdoms' R2 workshop
  commissions and R3 jurisdiction; see API.md.

MCA: Crime absorbs the working core of the Cuffed feature set as native code. One physical-restraint
engine replaces the single-slot restraint enum, the capture channel, the cuff-escape path, the
kidnapping teleport tether, the NPC leash and the wrist-only rendering. Everything legal — cases,
sentences, witnesses, bounties, ransom, property, facilities, occupations, masks and the companion
integrations — is kept and extended. One feature here is **not** from Cuffed: a capital sentence for
killing a guard, scoped in by the user and behind its own config group.

Compatibility: Minecraft 1.20.1 · Forge 47.4.10 · MCA Reborn mandatory at runtime · world schema
**16** · network protocol **18**. Neither Cuffed nor Locks Reforged is required for anything in this
release: restraints, locks and lockpicking are all native. Cuffed installed alongside is detected by
mod id and handled by `compatibility.cuffedCoexistence` (`WARN` by default). Locks Reforged remains
an optional companion for its own locks and for fence stock; on a block it already owns, MCA: Crime
refuses to be the second lock (`locks.foreignLockPolicy = REFUSE`). The protocol bump means an old
client fails its handshake cleanly instead of decoding a multi-slot snapshot as the old packet.

### Added

- **The generated holding cell, rebuilt around the prison set.** An arrest with no assigned jail now
  raises a reinforced-stone floor, roof and corner pillars, reinforced bars, and a cell door in the
  wall facing the arrest, held shut by a padlock the mod hangs itself. The padlock can be picked from
  outside, or through the door from inside by a prisoner who kept a lockpick; picking it swings the
  door open. A player who then walks out has **escaped**: the cell comes down as it would on release,
  the sentence is kept and marked escaped, a jailbreak is filed, and nothing that a release means
  happens; re-arresting them raises a fresh cell for the same term. A villager who walks out leaves
  custody as escaped, its cases stay open and marked escaped, and the next guard that recognises it
  arrests it again. Mirrors the Forge baseline; `prison.generatedCellPalette` (unreleased) is gone
  with it, and cells already standing restore from their own journal.
- **Restraints and slots.** A subject has three independent slots — head, arms and legs — each
  holding an `AppliedRestraint` with its own item snapshot, durability, applier and provenance.
  Durability is struggle work the *worn instance* withstands, so two prisoners never share one
  counter, and it is persisted. Restriction is composed per action from the slots that are filled,
  rather than "any restraint blocks everything".
- **Keys and struggling.** `restraint/EscapeService` owns struggle work server-side: no client
  payload carries a durability delta, inputs are rate-limited per player, and a restraint somebody
  supplied is returned on removal while system-issued gear returns nothing. Handcuff and shackle
  keys, a generic key, key rings, key molds and baked molds, and a bind breaker that performs a real
  rekey and invalidates old keys.
- **Native lockpicking.** `lockpick/LockpickService` is a server-owned mini-game: the server
  computes the outcome and takes the actor's identity from the connection. It needs neither Cuffed
  nor Locks Reforged. The alignment window is asymmetric and both halves are configurable as an
  accessibility setting, and the per-tick meter drain runs on the tick rate rather than on the
  picker's frame rate.
- **Locks, keys and safes.** `locks/LockService` owns lock identity, binding revision and
  reinforcement; a `LockableBlockEntity` stores only a lock id and a `PadlockEntity` only a lock id.
  Padlocks protect vanilla containers, and a lockable cell door and a safe ship with them. The
  safe's inventory is exposed through NeoForge block capabilities and invalidated explicitly, rather
  than through a Forge `LazyOptional`. Automation is policed on every operation
  (`locks.lockAutomationPolicy`), and locked blocks can be protected from breaking, explosions and
  pistons.
- **Escort, chains and anchors.** `tether/TetherService` replaces the teleport tether and the NPC
  leash with one tether engine: chains, fence and tripwire-hook knots, and a collision-aware escort
  with validity checked before any correction. The chain knot is a
  `BlockAttachedEntity`, which is what 1.21.1 calls the behaviour the baseline gets from
  `HangingEntity`. Overextension hurts through `mcacrime:hang` and is attributed to whoever holds
  the other end, never to the victim; a lawful escort can be made harmless outright.
- **Pillory, guillotine and bunks.** Three detention devices with persisted occupancy and pose.
  The guillotine's activation delay is persisted, so an unload inside the window neither cancels nor
  repeats a blow. Bunks optionally set a respawn point and restore the previous one on release.
- **Frisking.** A search opens from the crime menu on a restrained subject. A frisk session is a
  read-only projection plus explicit transfers, not a vanilla container: range and timing are
  re-checked every tick, only the authorised searcher ever receives searchable contents, a lawful
  seizure is recorded in the property escrow so it comes back when custody ends, and anything else
  goes into the searcher's own inventory and is filed as a theft.
- **Four registered data component types** in `state/CrimeDataComponents` —
  `lock_binding`, `key_ring_contents`, `key_mold_binding` and `key_mold_quality` — carrying
  what the Forge line keeps in item NBT. 1.21.1 has no item NBT, so the inline NBT reads the
  baseline keeps in `item/lock/KeyRingItem.java`, `item/lock/KeyMoldItem.java` and
  `item/PosterBlockItem.java` have no counterpart here.
- **A reinforced building set.** Eight reinforced blocks, with breaking, explosion and piston
  policies of their own, plus a `REINFORCED` palette option for newly generated holding cells.
  Nothing in the set is unbreakable: the default is an ordinary block that wants an iron pickaxe.
- **Five restraint enchantments** — Imbue, Famine, Shroud, Exhaust and Silence — each
  level-clamped before any arithmetic reads it, each individually disableable, and all of them still
  loadable and removable once disabled. On 1.21 an enchantment is a registry **data** entry, so they
  ship as `data/mcacrime/enchantment/*.json` with `ResourceKey` constants rather than as classes,
  and their availability is expressed by the vanilla tags `#minecraft:in_enchanting_table` and
  `#minecraft:on_random_loot`. None of the six joins `#minecraft:treasure`,
  `#minecraft:double_trade_price` or `#minecraft:tradeable`.

- **Capital sentence for killing a guard** (`sentencing.capitalPunishment`). The **only** capital
  offence is killing a guard: a new `mcacrime:kill_guard` crime id makes that distinguishable for the
  first time. **Nothing escalates automatically** — no other offence qualifies, and no timer,
  circuit, payload or scheduled task ever carries a sentence out. Execution is always a deliberate
  act at a guillotine by a player or an on-duty guard. With no usable guillotine the condemned stays
  in custody: no substitute death, no despawn, no automatic commutation, no expiry into freedom.
  Pardon and commutation are the only legal exits and both are explicit privileged transactions. One
  key, `sentencing.capitalPunishment.enabled`, switches the whole group off. This is a user-scoped
  feature, not Cuffed parity, and it is present on both lines with identical defaults.
- **Data-driven restraint profiles.** A datapack may retune an existing restraint definition —
  durability, the restriction components, the pick numbers, the key family and the supported rigs —
  through `data/<namespace>/mcacrime/restraint_profiles/<definition path>.json`. The file name is
  the definition id; a pack can never add, remove or re-slot a definition. A file is accepted or
  refused whole, no profile files ship, and profiles reload with `/reload` and sync to clients on
  login and on every reload through the new `mcacrime:restraint_profiles` payload. Format in
  [DATAPACK.md](DATAPACK.md).
- **Public API v2.** `McaCrimeApi.getApiVersion()` returns `2`. New read-only projections
  `RestraintView`, `RestraintSlotView`, `TransportView`, `DetentionView`, `CapitalSentenceView`,
  `FriskSessionView` and `LockView` (which never exposes a binding, so a view cannot mint a key); new
  events `RestraintAppliedEvent`, `RestraintRemovedEvent`, `PhysicalEscapeEvent`,
  `SubjectSeizedEvent`, `DetentionOutcomeEvent`, `CapitalSentenceAssignedEvent`,
  `ExecutionCarriedOutEvent` and `SentenceCommutedEvent`; `RestraintRegistrationApi` for third-party
  restraint definitions and inventory providers; and two clemency mutators,
  `commuteCapitalSentence` and `pardonCapitalSentence`. Nothing on the facade can assign a capital
  sentence, arm a device or carry an execution out.
- **Commands.** `/crime restraint apply|remove|inspect`, `/crime anchor set|remove`, `/crime lock inspect|reset`, `/crime debug restraints` and `/crime recovery restraints
  <target>`, with the mutating subcommands at permission 3.
- **Sounds.** The seven `mcacrime` sound events — `restraint.apply_handcuffs`,
  `restraint.apply_shackles`, `block.pillory.use`, `block.guillotine.use`, `block.guillotine.arm`,
  `block.safe.open` and `block.safe.close` — resolve to vanilla sounds through `"type": "event"`
  redirects in `assets/mcacrime/sounds.json`, each with a subtitle. **No audio files are shipped**,
  and the ids stay stable, so authored audio or a resource pack can replace any of them later
  without an id change. `SoundResourceCoverageTest` guards the set.

### Changed

- A padlock picked off any cell door now swings that door open, and a padlock hanging on a cell door
  holds it shut and answers key and pick interactions on the door until a key is cut for the door
  itself; previously a padlock on an unbound cell door did not lock it. Leaving a jail region is an
  escape in every containment mode once a generated cell's door has been breached (padlock picked,
  detached or unlocked); PHYSICAL mode is unchanged, and other exits in CONTAINMENT/REINFORCED still
  teleport the prisoner back. A generated cell that has come down is not a jail: walking back onto
  its ground does not resume the sentence, only recapture or surrender does.
- **World data is schema 15** (`CrimeDataMigrations.SCHEMA_CUFFED_PHYSICAL`): four new physical
  tables — `physicalRestraints`, `tethers`, `detentions` and `locks` — plus `custodyId`
  and `generation` on every custody row. The 14→15 step is pure and invents no gear; converting the
  old restraint enum into real gear is a separate impure pass in `RestraintMigrationReconciler`,
  stamped with a `reconciledSchema` marker so a repeated load is a no-op. See
  [docs/MIGRATION.md](docs/MIGRATION.md).
- **Network protocol is 16.** `RestraintSyncS2CPacket` and `RestraintBulkSyncS2CPacket` are replaced
  by `PhysicalStateS2CPacket`, `PhysicalStateDeltaS2CPacket` and `PhysicalStateRemoveS2CPacket`;
  `CaptiveStatusS2CPacket` keeps its legal payload and loses its restraint field. Every C2S payload
  now carries intent only — session, target handle, slot, input kind and sequence — and the server
  validates freshness, dimension, distance, sight, held item, target revision and menu ownership
  itself. All of it is NeoForge's common-side `CustomPacketPayload` API with stream codecs, routed
  to the client through `CrimeClientPayloadRouter`; every C2S enum is decoded by
  `CrimeStreamCodecs.enumCodec`, which refuses an ordinal no build ever wrote rather than falling
  back to a default.
- **Item identity.** `mcacrime:restraint_cuffs` is now **Shackles** and `mcacrime:restraint_locked_cuffs`
  is now **Handcuffs**; both textures are preserved byte for byte and neither id is repurposed or
  removed, so no stack is orphaned and the fence price table still resolves.
  `mcacrime.rescue.needs_key` was the only other string naming an old item name and now reads
  "Handcuffs. You need a key." `mcacrime:restraint_rope` stays registered as a hidden carrier id, is
  out of the creative tab, converts to **Duct Tape** at controlled boundaries, and has a lossless
  `rope_to_duck_tape` recipe.
- **Physical is not legal.** `restraint/CustodyTransitionService` is the only bridge between the two
  state machines. Removing a restraint is not a release, opening a cell door is not a pardon,
  escaping a kidnapper files no jailbreak and costs the victim no Heat, and a self-applied restraint
  is never a kidnapping.
- **The legacy engine is gone.** `CaptureChannel(s)`, `CaptureService`, `CaptureTicker`,
  `CaptureVulnerability`, `CuffEscapeService`, `CuffLockProgress`, `CustodyConfine`,
  `EscortRestraint`, `RestraintPolicy`, `RestraintSync`, the `RestraintVisual*` triple,
  `RestraintWristLayer`, `ClientRestraintData` and `compat/locksreforged/CuffLockPickingMenu` are
  deleted. `captivity/RestraintType` survives only as a deprecated projection behind
  `EntityKidnappedEvent#getRestraint` and `CustodyView#restraint`, and is never written to world data
  again. `compat/McaCompat.leashTo` is deleted; `clearLeash` survives as the legacy release path only.
- **Twenty-one config keys are retired** — nineteen physical `[kidnapping]` keys plus client
  `renderCuffs` and `renderEscortRope`. Values are **not** auto-migrated: `ModConfigSpec` drops them
  on rewrite, they are mapped one-for-one in [CONFIG.md](CONFIG.md) and
  [docs/MIGRATION.md](docs/MIGRATION.md), and `ConfigValidator` reads both `mcacrime-common.toml` and
  `mcacrime-client.toml` at startup and names every survivor it still finds without failing the load.
  Thirteen further 0.7.5 keys were renamed before release so that no key repeats its own section
  name; they are new in this version, so no existing file is affected.
- **Two presets, `restraints.preset`.** `CUFFED_PARITY` (default) is the shipped behaviour:
  immediate application (`restraints.application.channelTicks` now defaults to `0`), independent
  slots, source durability, keys, native picking, chains, fixed anchors, furniture and all items
  functioning, with low-health gating off. `BALANCED_VILLAGE` adds an application duration,
  vulnerability requirements, stricter player-capture permissions and non-destructive picking. A
  preset is never applied silently and never overwrites an operator's own later edits.
  `lockpicking.destructiveOutcome` is the one deliberate divergence: it ships `false` while
  `CUFFED_PARITY` holds `true`, and that is true of both lines. A config file with a **blank**
  `appliedPreset` marker no longer auto-applies the shipped default preset — that case is a fresh or
  hand-blanked file and the shipped defaults already are that preset apart from the one key; an
  explicitly chosen non-default preset still applies over a blank marker and names every moved key in
  the log.
- **A config reload cancels every live session** (`restraint/SessionReloadPolicy`, cause
  `SessionCancelCause.CONFIG_RELOADED`). Tethers are deliberately not detached.
- `JailSentenceView` gains a trailing `sentenceKind` component and a `capital()` helper; the 0.7.4
  seven-argument constructor is kept and reads as custodial, so existing callers still compile.

### Removed before release

Twelve items and the systems that existed only for them were cut from this release before it
shipped, on this line as on the Forge baseline, so none of this has a migration, a retired-key table
or an API deprecation — it simply is not there: the bandage, knife, fork and spoon (with them the
wound model and the fork-and-spoon excavation of reinforced blocks); the prisoner tag and the whole
identity layer (nicknames, the `identities` world table, `/crime nickname`, and the opt-in
`/crime privacy` consent gate, which had shipped off); the possessions box (frisking now opens from
the crime menu and seizes into the searcher's inventory); fuzzy handcuffs; the meal tray; the poster;
the warden's guide; the weighted anchor and the Buoyant enchantment (its datapack entry, its
`enchantable/anchor` tag and its exclusive-set tag); and the toilet. The config groups `[wounds]` and
`[identity]` and the keys `durabilityFuzzyHandcuffs`, `excavationChance`, `excavationStages`,
`utensilNutritionBonus`, `allowWeightedAnchors`, `maxLevelBuoyant`, `boxSlots`,
`boxMaxStackNbtBytes` and `boxMaxPayloadBytes` do not exist. The protocol moves from 15 to 16
because the warden-guide payload is gone; the Forge line is at 18 because it also carries the
player-report payloads this line does not have yet.

### Fixed

- The holding-cell journal recorded each block before its neighbours had updated it, which left bars
  without arms toward earlier-placed neighbours and made demolition skip them as "changed". Blocks
  are now settled against the finished structure before the journal is written, and demolition
  compares by block rather than by exact state, so an opened door is still the mod's door.
These are defects confirmed in the upstream Cuffed source and corrected while the behaviour was
transferred; none of them ever shipped in MCA: Crime.

- **Client-decided lockpick outcomes** and a client-named actor: the outcome is computed on the
  server and identity comes from the connection.
- **Unvalidated durability deltas** accepted from the client; the server owns durability.
- **A frisking container** whose validity, clear and remove paths were unguarded; replaced by a
  read-only projection plus explicit transactions.
- **Imbue** transferring to duplicate recipients, accumulating inside its own loop and recursing.
- **A dangling `else` in the guillotine** that could kill twice.
- **Chain duplication on unanchor**; detach is now idempotent and ownership is recorded once.
- **An invalid `ResourceLocation`** built when a reinforced padlock dropped.
- **Escort teleporting before its validity checks**; validity is checked first and the correction is
  bounded, with no teleport.
- **A restraint break cooldown that was never decremented.**
- **A self-application pitch test mixing degrees and radians**; an explicit slot selector replaces it.
- **A forged dispenser captor** taken from a payload.
- **UUIDs compared with `==`** in a key ring, and a `ResourceLocation` compared with `==`.
- **An inverted fence check** on the chain knot entity.
- **One damage source ignoring its type argument**; `mcacrime:hang` and `mcacrime:imbue` are two
  distinct damage types.
- **Every command cancelled for a restrained non-op**: commands are never blanket-cancelled here.
- **Restraint durability never serialised**, and a guillotine chop delay never persisted.
- **An unguarded UUID read** when a lockable block entity loaded.
- **Declared statistics that were never registered or awarded.** Every shipped statistic is
  registered — with its display formatter bound in common setup rather than inside the registry
  supplier — and awarded once per committed server event. The set is four tracked families times
  three kinds, plus `successful_lockpicks`, `lockpicks_broken` and `open_safe`. The two tape arm/leg
  definitions, the head tape, the hood and the pillory deliberately count towards no statistic,
  because Appendix A declares none for them.
- **A full-world entity scan on every block right-click**; reverse indices replace it.
- **Recipes yielding more than their result can stack.** `RecipeResultStackSizeTest` guards every
  recipe whose result is non-stackable, so a count next to a one-per-stack item fails the build.
- **A dead safe-slot constant** with the size hard-coded to 27; one authoritative profile value of
  36 is used.

Pre-existing defects on this port, found and fixed while 0.7.5 was landing:

- **Statistic formatters bound at registry time.** The formatters are now applied once from common
  setup, after the registry has resolved each id, and a failed id is named in a warning rather than
  skipped silently (`stat/CrimeStats.registerFormatters`); the GameTest server log carries no
  formatter warning.
- **A timing-dependent `SandBottleGameTests` assertion** that could fail on a slow tick.
- **`mixin/HopperLockMixin` re-targeted** at `HopperBlockEntity.suckInItems` and `ejectItems` (HEAD,
  cancellable), which is where 1.21.1 performs the transfer; the baseline's target does not exist on
  this line.

### Notes

Baseline classes this port deliberately does not have, each because the platform supplies the same
behaviour structurally:

- `state/CrimeCapabilities`, `state/PlayerCrimeDataProvider` and `state/CrimeCapabilityEvents` —
  `state/CrimeAttachments` (`AttachmentType.serializable(...).copyOnDeath()`) covers creation,
  serialisation, lifetime and the death copy in one declaration.
- The `LazyOptional` capability wrappers around the safe's item handler — NeoForge block
  capabilities plus `invalidateCapabilities`.
- `IForgeMenuType`-based menu registration — `IMenuTypeExtension`.
- `NetworkHooks.openScreen` and `NetworkHooks.getEntitySpawningPacket` —
  `player.openMenu(MenuProvider, …)` and NeoForge's own entity spawn packet.
- A jar-manifest `MixinConfigs` attribute — NeoForge does not honour it; both mixin configs are
  declared by `[[mixins]]` blocks in `META-INF/neoforge.mods.toml`, and `checkJarContents` asserts
  exactly those two and no refmap in either.
- The baseline's inline item-NBT reads for lock bindings, key rings and key molds
  (`item/lock/KeyRingItem.java`, `item/lock/KeyMoldItem.java`) — the four `DataComponentType`s above.
- The baseline's nested `CrimeEnchantment` class inside `enchantment/CrimeEnchantments.java` and its
  two custom `EnchantmentCategory` values — the five `data/mcacrime/enchantment/*.json` definitions
  and their tag files, because `Enchantment` is a registry data entry in 1.21. Both lines carry the
  same nine `enchantment/*.java` files.
- `HangingEntity` as the chain knot's parent — `BlockAttachedEntity`, which is what 1.21.1's own
  `LeashFenceKnotEntity` extends.

One behavioural divergence follows from the datapack enchantments and is deliberate: a tag cannot
read `enchantments.allowed`, so an enchanting table or a loot roll may still *offer* one of the five
that the config has switched off. The **effect** stays gated exactly as on the baseline — every
service asks `enchantment/EnchantmentApplicability` first, so a disallowed enchantment does nothing.
`EnchantmentAvailabilityTagsTest` asserts the tag membership. Full parity accounting:
[docs/0.7.5/PARITY.md](docs/0.7.5/PARITY.md).

### Provenance

Adapted from [Cuffed](https://github.com/LazrProductions/cuffed) by Lazr Productions under
**GPL-3.0**, the same licence this mod ships under. Every unattributed asset — the worn textures
that could not be attributed (the fuzzy one among them, since removed with its item) and the six
upstream sounds — was replaced by original MCA: Crime work or by vanilla sound events under the same
registry ids, as on the Forge line.

### Verification

Independently verified for this release on this line, including P6 and P7.

- Milestones P1–P5 were independently verified: 2143/33, 2192/35, 2291/40, 2440/49 and 2523/56 unit
  tests and GameTests respectively, with no failures.
- Final state, from a clean run: **2693 unit tests, 0 failures, 9 skipped**, and **63 GameTests**
  ("All 63 required tests passed"). `ConfigGroupCoverageTest` — the documentation gate that failed
  during P7 — now passes with its exemption list removed and all 75 keys documented.
- Packaging: `build/libs/mcacrime-0.7.5.jar` at **3,138,591 bytes**, `checkJarContents` clean over
  1960 entries, no refmap in either mixin config, and both protected textures byte-identical inside
  the jar. The run immediately before the sound fix produced 3,138,156 bytes and 2692 tests; the
  `sounds.json` addition accounts for both differences.
- **Dedicated server run:** `Done (5.134s)!` with mcacrime 0.7.5 on MC 1.21.1 / NeoForge 21.1.248 and
  mca 7.7.36-beta.3, both mixin configs selected, nine mixins applied with no apply failure, no
  client class on the server, and `mcacrime.dat` written with a schema root. The save was clean, but
  it was taken on the timeout's SIGTERM because Gradle did not forward the piped `stop`.
- **Client run:** 0.7.5 loaded, `client.RestraintPoseMixin` applied, the `blood_drip` particle
  provider registered, no model, texture, sprite, renderer or keybind error, a completed resource
  reload, and an idle title screen. There was no visual confirmation of anything in world.
- **Sound fix:** the client initially logged seven `Missing sound for event: mcacrime:…` warnings;
  `assets/mcacrime/sounds.json` (byte-identical to the baseline's) plus seven subtitle keys (none existed before 0.7.5) and
  `SoundResourceCoverageTest` removed them, confirmed by a bounded client relaunch with zero such
  lines.
- **Warnings assessed.** `ConfigValidator` reports a shipped-default mismatch on every fresh install
  — `guardThiefResponseRadius` 24.0 against `guardAggroRadius` 16.0. It is **pre-existing and
  identical on both lines**, not a 0.7.5 regression. The rest were the
  `criminalJobs.presentThiefAsMcaProfession` deprecation notice and one scenario-driven GameTest
  line.
- Static audits: no duplicate event registration across 67 subscriber classes, legacy names only in
  javadoc, and 16 `DeferredRegister`s each bound once.

### Known limits

- **Importing a world from an existing Cuffed install is out of scope for 0.7.5.** There is no donor
  import tool. A world that has both mods keeps two independent sets of state, and
  `compatibility.cuffedCoexistence` decides only whether MCA: Crime still applies restraints; no
  foreign data is read, cleared or disabled.
- Configuration values from the retired keys are dropped rather than converted; re-tune the
  replacements named in `CONFIG.md`.
- The enchanting-table and loot offer divergence described under *Notes*.
- The dedicated-server and client launches above were automated and bounded; no interactive session
  has exercised rendering, device interaction or a whole-world save/reload on this line.

## [0.7.4] — 2026-09-17

Two optional layers on top of the Townstead seam: explicit property law, and civic work with
optional village economy profiles, mirroring the Forge 0.7.4 release on the NeoForge 1.21.1 line.
Every switch added here defaults to **off**, and an install with them off — or without Townstead at
all — behaves exactly as 0.7.3 did.

### Added

- **Explicit property law (`townstead.propertyLaw`, off by default).** A new `property/` package.
  `PropertyPolicy` is one statement of ownership — owner kind, container or building scope, an
  access rule, and the source that declared it — held by `PropertyRegistry`. `PropertyAccess` is the
  whole permission table as a pure function and answers `ALLOWED`, `DENIED` or `UNKNOWN`, where
  **`UNKNOWN` never charges anyone**: no policy, an unidentifiable actor or an owner nobody can
  compare against is reported, never prosecuted. Ownership is never inferred — a generated building
  does not create ownership, and an existing player chest stays unclaimed until somebody claims it.
- **Transfer attribution that has to prove who did it.** `ContainerTransferWatcher` re-counts the
  container side and the actor side once per server tick and attributes a quantity only when the
  container lost exactly what that actor gained, of the same item, in the same tick. Open-and-close
  diffing is deliberately not used. Only four vanilla storage menus are watched — `ChestMenu`,
  `ShulkerBoxMenu`, `HopperMenu`, `DispenserMenu` — positioned by the player's own right-click.
  On this line an item is fingerprinted as its registry id plus a hash of the stack's
  `DataComponentPatch`, 1.21.1 having no item NBT; the semantics are the baseline's.
  `TransferAttribution` then produces exactly one of five outcomes, and only `CHARGED` creates a
  crime: `PERMITTED`, `AUTHORISED_WORK` (a live `WorkTransferContext` covers this worker, this
  source and this moment — a role label alone never does), `UNATTRIBUTED` and `UNSUPPORTED`.
  Transfers group into one incident per actor, policy and 100-tick window. The hooks are this line's
  `PlayerInteractEvent.RightClickBlock`, `PlayerContainerEvent.Open` / `.Close` and
  `ServerTickEvent.Post`.
- **Property receipts and restitution.** `PropertyReceipt` is the durable record of one loss —
  `LOST`, `RESTORED` or `UNRESOLVED` — keyed by transfer id, so one committed transfer yields one
  receipt however often the detector re-observes it, and the owner is copied in at the moment of
  loss so a later change of owner cannot rewrite who was robbed. Returning the goods to the same
  container, or paying the fine, marks the receipt restored.
- **Bounded automatic protection (`townstead.autoProtectGeneratedProperty`, off by default).**
  `PropertyAutoProtection` derives policies only from facilities an operator already assigned whose
  role is `evidence_storage` or `jail_cell`, plus the recognised building at those anchors where
  building enumeration is available. It never walks the world looking for chests and never touches a
  policy an operator wrote.
- **A fifth Townstead mixin, `mixin/townstead/StoragePolicyMixin`.** It forces
  `StorageSearchContext#isProtectedStorage` to `true` for containers MCA: Crime marks protected from
  auto-sourcing, so a settlement worker cannot quietly empty an impound chest. It never forces the
  answer the other way. This is what moves the `storage_policy` capability from `unavailable` to
  `available (mixin)`. Like every mixin on this line it names its target and descriptor in Mojang
  names with `remap = false` and carries no refmap; `mcacrime.townstead.mixins.json` now lists five
  mixins, four common and one client, and `checkJarContents` still asserts exactly two mixin configs
  and no refmap in either.
- **Typed jurisdiction for incidents.** `incident/IncidentContext` decides which community owns a
  case in a fixed order — the property's community first, then the victim's home, then the event
  location — and `ledger/CrimeContext` carries the new incident dimension and position, the
  community basis, the property id and revision, and the transfer id and grouping key.
- **Civic work (`townstead.communityService`, off by default).** `civic/CivicTask` has three kinds,
  each credited by something MCA: Crime already observes — the bounty and apology tasks from
  `BountyResolvedEvent` and `VictimCrimeMemoryChangedEvent`, restitution inline from the path that
  marks a receipt restored: `GUARD_ASSIST_PATROL` (a bounty resolved with the target taken alive),
  `RESTITUTION_DELIVERY` (a property receipt in the offender's name marked restored) and
  `VICTIM_AMENDS` (an apology accepted by a villager who remembers the crime).
  `civic/ServiceContract` is the durable state machine — `OFFERED`, `ACTIVE`, `COMPLETED`, `FAILED`,
  `CANCELLED` — bound to one case id and carrying no price. `CivicWorkService` never discounts the
  fine up front; completion settles through the ordinary fine path, and a failed or cancelled
  contract leaves the original sentence exactly as it was. A `civic_service` action sits in the self
  menu beside bail and settle. `CivicWorkHandlers` sweeps on `ServerTickEvent.Post` and clears its
  own state on `ServerStoppingEvent`.
- **Service restrictions (`townstead.serviceRestrictions`, off by default).**
  `ServiceRestrictionPolicy` is pure and applies four rules in order: an essential service is never
  refused; a villager who personally remembers being harmed may refuse, and that refusal decays with
  the memory rather than being cached; an open case this settlement knows about refuses a
  non-essential service, but only when the subject is wanted, or the service is a luxury and their
  band is Outlaw — and a fence is exempt from the public rule entirely, because its trade is with
  people the law is after; standing alone never refuses anything. `ServiceKind` marks food and
  shelter essential, and surrender, restitution and settling a case are not routed through the
  decision at all.
- **Economy profiles (`townstead.economyProfiles`, off by default).** `EconomyProfile` is three
  fixed profiles — `FRONTIER`, `TOWN`, `PROSPEROUS` — with every multiplier clamped to `[0.5, 2.0]`,
  applied to `SettlementPolicy` fines, `BountyService` bounties, `FenceOfferBuilder` prices and
  `VillagerPurse` refill. The refill multiplier may only ever select an amount at or below the
  configured one, so no village can mint currency. `EconomyProfileResolver` re-reads the profile
  rather than persisting it, behind the ordinary `townstead.snapshotCacheTicks` cache, and answers
  `TOWN` for every question it cannot answer, which is why the switch reports degraded rather than
  off when the settlement mod is absent.
- **Read-only API for the new layers.** `McaCrimeApi.serviceRefusal` returns a `ServiceRefusalView`
  (refused, service kind, and translation keys for the reason and the route back);
  `McaCrimeApi.civicContracts` returns `CivicContractView`s. There is deliberately no method to
  accept or advance a contract: this is an extension point for a quest mod's presentation, not an
  adapter, because MCA: Quests has no runtime quest-creation API and completion authority stays here.
- **Commands.** `/crime property list|inspect [pos]` at permission 2, `/crime property protect
  <rule> [pos]` and `/crime property release [pos]` at permission 3; `/crime service list
  [offender]` at permission 2, `/crime service offer <offender> <task>` and `/crime service cancel
  <contract>` at permission 3.
- Sixteen new language keys for the civic action, the three tasks, contract progress and the two
  refusal reasons with their repair lines.

### Changed

- **World data is schema 14** (`CrimeDataMigrations.SCHEMA_PROPERTY_LAW`): root `propertyPolicies`,
  `propertyReceipts` and `serviceContracts`, byte-identical to the Forge baseline's schema 14 and
  written inside this line's lookup-aware `SavedData` save and load. The 13→14 step writes only the
  version, so a schema-13 world loads unchanged and stays loadable by a build with every new switch
  off.
- **`communityService` now requires `activity_coordination` + `read_schedule`** in
  `TownsteadDiagnostics.REQUIREMENTS`, instead of `work_suspension`. `TownsteadBridge.has` never
  grants `work_suspension` — the start-gate is MCA: Crime's own vanilla brain hook and is
  permanently partial — so the old row could only ever report degraded however well the feature was
  working. What a contract actually consumes is an activity claim on an NPC offender and that
  villager's schedule.
- **Two new `/crime validate` rules.** `townstead.autoProtectGeneratedProperty` on while
  `townstead.propertyLaw` is off is reported, because automatic protection only writes policies and
  nothing evaluates one until property law is on. `townstead.communityService` on while
  `jail.enableFines` is off is reported, because civic work is offered only where a fine could have
  been paid.
- `activity/CrimeActivityView.Kind` gains `CIVIC_SERVICE`, so a villager working off a contract
  takes an ordinary routine claim.

### Fixed

- Townstead work-tool copy, restore, and cleanup hooks now use the actual villager argument.
  A different previous tick can no longer delete another villager's equipment record or leave the
  target's stash behind. Cleanup also runs with recording disabled, preventing obsolete stashes
  from returning when the integration is enabled again.
- Townstead guard-rest handling now preserves the actual claimed guard's walk order, including
  calls outside that guard's entity tick.
- Reactions that started before an escort now yield their ongoing freeze and saved walk-order
  restoration when Crime takes control of movement.
- Protected-storage searches now use their own dimension, including scans outside entity ticks and
  Overworld/Nether lookups made after a villager in another dimension ticked.
- The global Townstead switch now stops live queries and cached awareness immediately. Common
  config reloads rebind the integration, including enabling a bridge disabled at startup.
- Supplying a missing or unreadable Townstead probe jar now fails verification instead of silently
  skipping it. Mixin probes also assert target argument counts.

- Updated the NeoForge world-data GameTest to expect the current schema 14 instead of schema 12.

### Verification

- Ported the isolated production-server harness to Java 21 and NeoForge 1.21.1.
- Passed 1,993 unit tests (9 skipped), 12 Townstead jar probes, 32 GameTests, and build/package
  checks with the Reputation, Quests, and Locks adapters included.
- Passed 35 production-server checks: 27 with Townstead 0.7.7 and MCA 7.7.36-beta.3, plus four each
  with Townstead absent and with the integration disabled. Checks cover live reads, incapacity,
  navigation handovers, equipment, storage dimensions, custody supply accounting and recovery,
  config changes, and server/client separation.
- Full evidence and reproduction instructions: [Townstead verification](docs/0.7.4/TOWNSTEAD_VERIFICATION.md).

### Known limits

- **What transfer detection cannot see.** Throwing an item out of a container slot (`Q`) is a loss
  with no matched gain and is reported as unattributed rather than charged. Any menu outside the
  four whitelisted vanilla storage menus is `UNSUPPORTED` and nothing is attributed. A container
  opened without a right-click MCA: Crime saw is not positioned and so is not watched. An identical
  item leaving the actor in the same tick it arrived nets to zero. Building-scope "no sourcing" is
  enforced by neither the transfer hook nor the sourcing mixin: `PropertyRegistry` answers the
  hot-path question from the container index only, so a container-scope policy at a known position
  is what keeps settlement workers out.
- **Everything new here is off by default**, and two of the switches need capabilities an install
  may not have: `propertyLaw` needs `storage_policy` (now provided by MCA: Crime's own mixin) and
  `read_building`; `autoProtectGeneratedProperty` needs `building_enumeration`. A switch on without
  its capability reports `DEGRADED` rather than working silently.
- Interactive client and multiplayer playtests remain outstanding. Dialogue layout and packet round
  trips, populated-building lifecycle, and whole-world property/civic save-reload scenarios have not
  been exercised by the server fixtures.
- Townstead startup logs eight nonfatal client-class loading errors on the dedicated server. The
  same errors reproduce with Crime and the harness absent; see the verification report.

## [0.7.3] — unreleased

Adopts MCA: Reputation 0.6.0 on the NeoForge 1.21.1 line, mirroring the Forge 0.7.3 adoption.
Nothing here requires it: an older companion, or none at all, behaves exactly as it did in 0.7.2,
because what this mod uses is decided by a capability handshake rather than by a version number.

### Added

- **Capability negotiation with MCA: Reputation.** `compat/ReputationCapabilitySnapshot` holds what
  the installed companion advertised, queried once per server by `ReputationBridge.negotiate` at
  `ServerStartedEvent` and reported by `/crime debug integrations`. The API-version handshake still
  runs and still refuses a generation this build cannot speak, but it is no longer what decides
  which facilities are used: MCA: Reputation adds capabilities without moving its API generation, so
  comparing versions could not tell a 0.4.1 install from a 0.6.0 one. Each of keyed delivery,
  read-only receipt lookup, supersession, profiled delivery and bound resolution is used only when
  its feature string is advertised, and the fallback in every case is the older surface working as
  before.
- **Social profiles for every shipped incident.** Seven `incident_profiles` and two
  `credit_policies` under `data/mcacrime/mcareputation/`, attached through the new
  `social_profile` field on all eight incident definitions. They say what a crime makes a player
  *known for* — recognition plus violence, lawfulness and compassion evidence — separately from what
  it costs them in standing. The two commendable profiles carry repeat-credit policies, so paying a
  fine or serving a sentence repeatedly stops earning recognition rather than farming it; the
  adverse ones deliberately carry none, because repetition must never make harm cheaper. No scalar
  standing value changed. Nothing in a profile decides guilt, sentencing or bail: the legal case
  remains entirely this mod's.
- **Assault-to-killing parity.** `integration/SupersedePolicy` finds the linked assault a killing
  finished, and the delivery supersedes it instead of stacking on top of it — the same fold MCA:
  Reputation's own detector performs for the deed we took off it. Bounded by the new
  `integrations.reputation.supersedeWindowTicks` (default 1200, `0` disables), and only within one
  village, against the same victim, while the precursor case is still unsettled.
- **Resolutions that arrive before their link.** A settlement committed before the incident it
  settles has been filed is now queued and delivered once the link exists, rather than dropped. It
  waits under the new `AWAITING_LINK` outcome, which counts against the attempt budget so a
  settlement whose create dead-lettered does not retry forever.
- **Townstead integration, reflection plus four plugin-gated mixins.** `compat/TownsteadBridge` is
  the facade — `State` is `ABSENT`, `OFF`, `DISABLED`, `PARTIAL` or `FULL` — over eighteen
  independently reported `TownsteadCapability` values, twelve of which bind through the reflective
  manifest; every query answers through a `TownsteadQueryResult` that is never a zeroed record and
  never throws. The implementation lives under `compat/townstead`
  (`TownsteadBinding`, `TownsteadHandles`, `ReflectiveTownsteadBridge`), matches Townstead members by
  owner, name, arity and staticness against a manifest, and holds them as erased handles; the only
  reference into it from anywhere else is a dotted `Class.forName`. That is not fastidiousness:
  Townstead is compiled against MCA, so naming one Townstead class would put an MCA type into this
  mod's constant pool and re-link it to one MCA package layout. Binding happens once at
  `ServerStartedEvent` in `integration/CrimeIntegrationPump`, beside the MCA: Reputation handshake,
  and is released on server stop.
- **`/crime debug townstead [entity <target>|village]`** reports the bridge state, the detected
  Townstead version, which capabilities bound and how each one is provided — `available (api)`,
  `available (mixin)`, `degraded (mixin applied, hook not yet observed)`, `degraded (start-gate
  only)` or `unavailable` — plus the unresolved manifest members and the mixin layer's applied/fired
  record. `compat/TownsteadMixinStatus` is what makes "applied" and "actually reached" two separate
  facts, so a moved injection point can be told from a world where nothing has happened yet.
- **A `[townstead]` config section**, sixteen keys, documented in [CONFIG.md](CONFIG.md). Everything
  in it is a no-op with Townstead absent. `config/ConfigValidator.validateTownstead` reports a switch
  that is on while the capability behind it is missing as **DEGRADED** — on, but not running — rather
  than letting it look configured while nothing checks anything.
- **A second mixin config, `mcacrime.townstead.mixins.json`.** `required: false`, `defaultRequire 0`,
  no refmap key, and a `mixin/townstead/TownsteadMixinPlugin` that applies nothing unless Townstead is
  loaded *and* the named target class really resolves. Four mixins: `GuardRestYieldMixin`
  (Townstead's guard-rest ticker yields to an MCA: Crime claim), `ReactionLockGateMixin` (a reaction
  lock is refused over a villager this mod holds), `WorkToolProvenanceMixin` (a display tool is
  recorded as Townstead's, not the villager's) and client `RpgDialogueEntryMixin` (a Crime entry point
  on Townstead's dialogue screen). Both configs are declared by `[[mixins]]` blocks in
  `neoforge.mods.toml`, which is how NeoForge reads them — the Forge-era `MixinConfigs` manifest
  attribute is not honoured — and `checkJarContents` now asserts exactly those two configs and no
  `refmap` string in either.
- **`activity/`** — `CrimeActivityRegistry`, `CrimeActivityView`, `OperationPolicy` and
  `CrimeActivityOperation`: one place that says which villagers an enforcement action currently owns
  and what that ownership refuses.
- **`facility/`** — `TownsteadBuildingRef`, `FacilityRole`, `FacilityAssignment`, `CellReservation`,
  `CustodyCarePolicy`, `CareHandoverPolicy` and `CrimeFacilityService`, with `captivity/CustodyCareService`,
  `enforcement/GuardDutyService` and custody-recovery state on `captivity/CustodyRecord`. New commands
  `/crime duty inspect|suggest [village]` and `/crime facility list|validate|assign|remove|recognise`.
  `jail/JailRegistry.automatic` puts an assigned facility at the top of the *automatic* arrest ladder;
  `/crime jail` still means the jail an operator assigned, wherever it is.
- **`civic/VillageSecurityView` and `VillageSecurityService`**, plus `api/model/CrimePublicView` and
  `McaCrimeApi.publicView` / `effectiveStanding` — what one community may know about one person, with
  the same knowledge rule the civic incident filing uses. See [API.md](API.md).
- **Three datapack tables** under `data/mcacrime/townstead/`: `building_roles`,
  `personality_profiles` and `reaction_bindings`, loaded by `compat/TownsteadBuildingRoles`,
  `TownsteadPersonalityProfiles` and `TownsteadReactionBindings`. Each publishes whole or not at all.
  See [DATAPACK.md](DATAPACK.md).
- **A `townsteadProbeTest` Gradle task** (`-PtownsteadJar`) that resolves the binding manifest and the
  mixin targets against a real Townstead jar in its own JVM, paired with this branch's `mcaProbe<N>`
  MCA fleet. One jar, not the baseline's legacy/modern pair: a NeoForge 1.21.1 Townstead is built
  against the single MCA package root this line ships (`net.conczin.mca`). `checkJarContents` now also
  fails if any `com/aetherianartificer/townstead/` class is ever shaded into the jar.

### Changed

- **Typed delivery outcomes.** `compat/ReputationOps` no longer answers with `Optional<UUID>`. The
  new `compat/ReputationDelivery` distinguishes accepted, accepted-with-no-public-incident,
  duplicate, refused-for-capacity, refused-because-disabled, invalid, unknown-definition,
  missing-incident, unavailable and lost-answer, and `integration/DeliveryOutcome` maps each one
  honestly. Three real behaviour changes follow. An unwitnessed deed the companion legitimately
  keeps private is now a completed operation instead of being dead-lettered as a missing datapack
  definition (and no longer triggers the local village penalty, which contradicted the companion's
  own unwitnessed policy). A full village ledger is now a retryable `REFUSED_CAPACITY` instead of
  being reported as the companion being uninstalled — and never as the crime not having happened.
  And the companion's own integration being switched off is a delay rather than a failure, so it
  does not burn the retry budget.
- **Civic writes go through keyed delivery.** Where the companion advertises it, incidents are
  filed with `deliver`/`deliverProfiled` under a `mcacrime`-scoped operation key and resolutions
  through `resolveBound`, so a replay after a crash returns the settled answer rather than
  re-deciding anything. Crime's own dedupe keys are unchanged, so no queued operation changes
  identity across the upgrade.
- **The detection-authority claim respects the kind it is asked about.**
  `compat/CrimeAuthorityPolicy` declares exactly `MCA_VILLAGER_ASSAULT` and `MCA_VILLAGER_KILL`
  through the companion's `declaredKinds()`, and implements `canDeliver(kind)` so a claim we cannot
  currently file — the outbox pump switched off — hands detection straight back.

- **Mixins are no longer "vanilla only".** They were, and the required config still is; the rule that
  replaces it is narrower where it matters. Townstead targets live in a second, optional,
  plugin-gated config, and a mixin in it may name Townstead **only** as a dotted `targets=` string and
  may never name a Townstead or an MCA type. Every `@Mixin`, `@Inject` and `@Redirect` in it is
  `remap = false`, as is every `@At` that names a vanilla descriptor, because NeoForge 1.21.1 runs on
  Mojang names and there is no refmap and no annotation processor on this line. `NoTownsteadStaticLinkTest`, `NoMcaStaticLinkTest`,
  `MixinConfigTest` and `TownsteadMixinTargetTest` enforce that, and `OptionalClassloadTest` adds
  `compat/townstead/` to the adapters nothing outside them may name — with `mixin/townstead/` the one
  permitted namer, because those classes are not loaded on an install without Townstead either.
- **Work suspension generalised.** `job/ThiefWorkRegistry` used to wrap the `Activity.WORK` behaviours
  of employed Thieves only. It now also wraps the brain of any villager this mod holds an activity
  claim on, so an arrest can stand a villager down from work MCA: Crime never installed — vanilla's,
  MCA's or a settlement companion's. The cheap first question is still two `isEmpty()` calls.
- **Guard recruitment consults the settlement.** `enforcement/GuardPopulationService` now produces a
  `RecruitmentReport` — roster, available, protected workers, unreadable roles, and whether the pass
  was halted — shared with `/crime debug guards` so the number an operator reads is the number the
  pass acted on. `compat/TownsteadRolePolicy` supplies the stance, and an *unreadable* role halts
  recruitment in that village rather than being read as "not a worker": a village briefly short of
  guards recovers, a village whose baker was drafted does not. With Townstead absent, recruitment
  behaves exactly as it did.
- **World data schema 13** (`state/world/CrimeDataMigrations`): root `facilities` and
  `cellReservations`, and the custody `recovery*` keys — byte-identical to the Forge baseline's
  layout. The 12→13 step deliberately writes nothing but the version: both new collections read their
  absence as empty, and seeding facilities from the existing jail roster would invent buildings and
  capacities nobody ever validated.
- **Network protocol 14.** Three new `CustomPacketPayload` records with `StreamCodec`s:
  `RestraintRigSyncS2CPacket` (`mcacrime:restraint_rig_sync`), `RequestVillageSecurityC2SPacket`
  (`mcacrime:request_village_security`) and `VillageSecurityS2CPacket`
  (`mcacrime:village_security`); the client side is reached only through
  `CrimeClientPayloadRouter`, as every other packet on this line is.
  `integration/IntegrationTargets.TOWNSTEAD_REACTION` is a delivery target of its own, routed
  separately in the pump — a reaction that does not play is dropped, not retried like a civic write —
  and `DeliveryPolicy.appliesLocalVillagePenalty` now decides the local penalty per target.
- **Restrained-player rendering** picks its attachment points from a rig read: `client/ClientRestraintRig`
  and `client/render/RestraintWristLayer` fall back to the humanoid assumption on every uncertainty —
  no Townstead, an unbound stage read, an unknown villager.

### Fixed

- **The MCA: Reputation integration was silently off on this whole line.**
  `ReputationBridge.REQUIRED_API_VERSION` was `1` and is compared for exact equality, but the
  NeoForge 1.21.1 companion has advertised API `2` since 0.4.1 for the same additive surface the
  Forge line numbers `1`. Every NeoForge MCA: Reputation from 0.4.1 onwards therefore took the
  `ops = null; status = "incompatible API v2"` branch: MCA: Crime kept village standing in its own
  store, filed no civic incidents, and said so in exactly one error line. The gate is now `2`, and
  the too-old log hint moves from `0.2.0` to `0.4.1`, which is the oldest NeoForge companion
  carrying the surface this adapter is written against. The optional dependency range in
  `neoforge.mods.toml` stays permissive at `[0.2,)` on purpose — an optional integration must never
  stop the game launching.
- **A blanket authority claim took four deeds away from the mod that records them.** `owns(kind)`
  ignored its argument, so while the bridge was healthy this mod claimed villager rescues, cures,
  repelled raids and in-village player kills as well — none of which it detects. MCA: Reputation
  stood down for all four and nobody recorded them at all. The claim is now exactly the two kinds
  this mod produces.
- **An NPC offender's crime was filed as a player's civic deed.** `CrimeIntegrationHooks.onCommitted`
  did not look at `offender_kind`, so an NPC thief's theft was queued and delivered to MCA:
  Reputation against the *villager's* UUID — opening a standing record for somebody the system only
  ever described players with, and under 0.6.0 attaching public profile evidence to it. The new
  `isPlayerAttributed` check reads the flag the record already stamps at commit time rather than
  probing the world for an entity that may be dead or unloaded by the time the outbox drains.
  Existing records written that way are not retroactively removed; nothing here can delete another
  mod's data.
- **A lost incident link was recovered by recording a fake assault.** `findIncident` sent a
  synthetic `mcareputation:villager_assaulted` through the write path and read the duplicate
  refusal to learn the id. On a companion that had forgotten the key — a receipt horizon passed, a
  pre-0.4.1 build, retention — that probe *recorded a villager assault that never happened*. It is
  replaced by `findReceipt`/`findIncident`/`receiptFloor`, which write nothing; where those are
  unavailable, the answer is "unknown" and the keyed retry settles it.
- **A settlement's display tool dropped as a second real one.** `loot/VillagerDeathLoot` decided
  whether an equipped stack was extra loot by reference identity against the villager's inventory —
  the only rule that works for MCA, which equips inventory items by reference. Townstead adds a third
  case that rule cannot see: a copy it puts in the hand for the look of a work shift, owned by nobody.
  That is how one hoe became two. `compat/TownsteadEquipmentProvenance` now classifies the stack, and
  the old reference test survives as its `UNKNOWN` answer. Nothing anywhere compares by equality: two
  identical hoes on one villager are still two drops.
- **A criminal-job revert could overwrite somebody else's profession.** Restoring a villager's
  previous profession no longer reverts when the current profession is not the one MCA: Crime last
  wrote. `job/ProfessionPresentationRevision` makes that decision, and a player, a datapack or a
  settlement companion that assigned a profession afterwards keeps it; the remembered value is dropped
  with the claim rather than being left to stomp the new owner on the next revert.

### Known limits

- **Work suspension is start-gating only.** A work behaviour can be refused before it starts and
  stopped through its own stop path; a Townstead producer task that has already committed staged
  inputs is allowed to finish, because reconciling another mod's half-done recipe from the outside is
  not something this mod can do correctly. `/crime debug townstead` reports the capability as
  `degraded (start-gate only)` for exactly this reason.
- **The restraint rig fallback only sees a stage-level rig override.** A rig difference expressed
  anywhere other than the life stage record is not visible to it, and rendering falls back to the
  humanoid assumption.
- **The runtime matrix has not been run for this work.** Production jar, dedicated server, client,
  multiplayer, save-and-reload, and Townstead removal from an existing save are all unexercised. What
  has run is the unit suite, `build` (including `checkJarContents`), and the Townstead probe against
  the NeoForge Townstead 0.7.7 jar.

### Platform

- The optional companion class paths are now overridable: `-PmcaReputationClasses=<dir>` and the new
  symmetric `-PmcaQuestsClasses=<dir>`, so a build can compile the adapters against a snapshot of
  the companion's class output instead of a sibling checkout that may be mid-rebuild. The defaults,
  `-PrequireReputation` and `-PrequireQuests` are unchanged.
- `gradlew` is committed executable again (it had regressed to mode `100644`, so a fresh clone on a
  POSIX host could not run the wrapper without `sh gradlew`).
- Loader idioms this port re-expresses against the Forge adoption: `org.jetbrains.annotations.Nullable`
  for `javax.annotation.Nullable`, `ModConfigSpec` for `ForgeConfigSpec`, `ServerTickEvent.Post` for
  `TickEvent.ServerTickEvent` at phase END, `@EventBusSubscriber` for `@Mod.EventBusSubscriber`,
  `net.neoforged.neoforge.server.ServerLifecycleHooks`, and `ResourceLocation.fromNamespaceAndPath`
  for the now-private constructor. The datapack files under `data/mcacrime/mcareputation/**` are
  byte-identical to the Forge line: MCA: Reputation's own loader reads them, and they are untouched
  by the 1.21 `recipe/`/`loot_table/` directory renames.
- Townstead platform differences against the Forge adoption of the same work: no refmap anywhere
  (neither mixin config declares one, `checkJarContents` fails if either does, and every Townstead
  mixin `@Mixin`/`@Inject`/`@Redirect`, and every `@At` naming a vanilla descriptor, is
  `remap = false`); no
  `-AMSG_MIXIN_SOFT_TARGET_NOT_FOUND` compiler argument, because ModDevGradle runs no mixin annotation
  processor; both mixin configs declared by `[[mixins]]` blocks in `neoforge.mods.toml` rather than a
  JAR manifest attribute; the dialogue mixin selecting single `init()V` / `removed()V` where the
  baseline needs a dual Mojang/SRG selector; one probe jar (`-PtownsteadJar`) rather than a
  legacy/modern pair; data attachments rather than capabilities, with client caches cleared through
  the `client/ClientCaches.ALL` registry; `ItemStack.getFoodProperties(null)` for edibility in
  `captivity/CustodyCareService`; and `SavedData` load/save carrying a `HolderLookup.Provider`, which
  the new facility records do not need because they serialise only scalars. See
  [docs/0.7.3/TOWNSTEAD.md](docs/0.7.3/TOWNSTEAD.md).

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in
`gradle.properties`. Optional: MCA: Reputation `[0.2,)` — the integration itself needs `0.4.1` on
this line, `0.6.0` unlocks public profiles, and every older companion degrades to the surface it
does have rather than failing the load. Also optional: MCA: Quests, Locks Reforged, and Townstead —
reached only by reflection and a plugin-gated mixin config, and silently absent on an install that
does not have it.

## [0.7.2] — unreleased

### Added

- **Exclusive native Thief profession.** `mcacrime:thief` (`job/CriminalProfessions#THIEF_ID`) is a
  real vanilla-registered villager profession with its own Mask Station worksite rather than a
  cosmetic overlay on an existing one. `job/OccupationTransaction` is the only sequence that makes
  one: it reserves or adopts the station ticket, applies the profession through MCA's setter, installs
  empty offers, writes the validated job site, and rolls the whole thing back — ticket, claim,
  profession, villager data, trading XP, merchant offers, MCA clothing, family-tree profession and the
  four occupational memories — when any step fails. `job/WorldCriminalJobService#requestThiefOccupation`
  coordinates settlement sweeps and station recruitment and requires an unemployed adult on the
  settlement route. `job/ThiefWorksiteService` discovers and claims Mask Station points of interest
  within `SEARCH_RADIUS` (48) blocks with a `RESERVATION_TIMEOUT_TICKS` (400) reservation window.
  `job/ThiefOccupationLifecycle` reconciles every `INTERVAL_TICKS` (20) across `PENDING`,
  `ACTIVE_BOUND_NOVICE`, `ACTIVE_BOUND_ESTABLISHED`, `ESTABLISHED_UNBOUND`, `SUSPENDED` and `RETIRED`,
  with `NOVICE_GRACE_TICKS` (1200) loaded ticks of grace and establishment at `ESTABLISHMENT_TICKS`
  (24000) employment ticks. The five MCA members the transaction needs are still resolved by name:
  they are declared optional individually and checked as one bundle
  (`compat/mca/McaBinding#THIEF_OCCUPATION_CAPABILITY`) before any mutation, so a future MCA that
  drops one suspends this feature instead of the mod.
- **Mask Station worksite and crafting.** `block/MaskStationBlock` (`mcacrime:mask_station`) is a
  horizontal-directional, piston-immovable crafting block and a village point of interest
  (`job/CrimePoiTypes#MASK_STATION_KEY`). Right-clicking opens `menu/MaskStationMenu`, a per-viewer
  session with its own material, binding and optional dye slots and no block entity, so two players at
  one station never see each other's inputs. `recipe/MaskMakingRecipe` implements the
  `mcacrime:mask_making` recipe type with exact ingredient counts and an optional dye, producing
  exactly one mask; `recipe/MaskRecipeJson` validates a file registry-free and reports every problem
  at once rather than throwing at the first. `menu/MaskStationResultSlot` is the single debit: left
  click, right click and shift-click batching (capped at `MaskCraftPlan.MAX_BATCH`, 64) are allowed,
  while hotbar number swaps, off-hand swaps, drops, creative clones, double-click collection and
  click-drag distribution are denied by the exhaustive table in `menu/MaskStationRoute`.
- **16-style mask catalogue.** `item/MaskVariant` ships sixteen styles across four families
  (`item/MaskFamily`), four each, all with zero armour, no enchantability and one wear budget per
  family: Cloth 48 (`bandana`, `highwaymans_domino`, `wrapped_scarf`, `half_veil`), Leather 192
  (`leather_mask`, `raven_mask`, `jackal_mask`, `stitched_mask`), Clay 64 (`hockey_mask`, `clay_mask`,
  `comedy_mask`, `tragedy_mask`) and Metal 256 (`iron_skull_mask`, `brigand_visor`, `owl_mask`,
  `blank_iron_mask`). `clay_mask` and `leather_mask` keep their 0.7.1 ids and wear budgets, so saved
  stacks and the two crafting-table recipes still resolve. Every style takes a 24-bit RGB tint
  (`mask/MaskCustomization#tint`); on 1.21.1 that is the `minecraft:dyed_color` data component and the
  `minecraft:dyeable` item tag rather than item NBT, so vanilla's own dye blend applies and an undyed
  mask reads as untinted white instead of leather brown. A Forge world's mask tint lived in NBT and is
  not carried over.
- **Mask restyling.** The station's `restyle` operation (`mask/MaskCustomization#restyleResult`) moves
  a mask's history onto another style in the same family — wear, custom name, lore, enchantments and
  curses, repair cost, dye and unrecognised data alike. `mask/MaskNbtTransfer` does that arithmetic on
  the `DataComponentPatch` rather than on a `CompoundTag`, carrying known component types with
  understood semantics, copying unknown ones verbatim, and refusing `block_entity_data` and
  `entity_data` outright. Cross-family conversion (`WRONG_FAMILY`), an unregistered style
  (`NOT_A_REGISTERED_STYLE`), a no-op selection (`NO_CHANGE`) and unmovable data (`UNSUPPORTED_DATA`)
  are all refused (`mask/MaskRestyleRejection`). Item stacks on 1.21.1 carry no capabilities and no
  data attachments, so the component patch really is the whole of a stack's state and the Forge
  build's `ForgeCaps` refusal has no analogue here.
- **Non-sneak empty-hand apology.** Right-clicking a villager you wronged while **not** sneaking, with
  an empty main hand and no weapon in the off hand, apologizes directly
  (`memory/ApologyInteractionPolicy`, `memory/MemoryInteractionHandler`).
  `memory.emptyHandApologyMode` chooses the behaviour: `CONTEXTUAL_DIRECT` (the default) or
  `MENU_ONLY`, which restricts apologies to the Crime menu, its keybind and the MCA screen button.
  Neither mode changes settling time, cooldowns or how much is repaired.
- **Sand Bottle.** `item/SandBottleItem` (`mcacrime:sand_bottle`) throws an
  `entity/SandBottleProjectile` behind an 80-tick player item cooldown shared across both hands. On
  impact `effect/SandExposurePolicy` blinds with `effect/SandBlindedEffect`: up to 80 ticks on a direct
  hit, up to 40 ticks within a 2.0-block splash falling off linearly to a 10-tick minimum, capped at 64
  affected victims out of 256 candidates examined. A blinded entity loses line of sight beyond 1.5
  blocks (`effect/SandBlindness`, `ai/NpcAwareness#canSeeNow`, and one common `SandSensingMixin` for
  vanilla mobs), which halts pursuit repaths, mugging target acquisition and witness identification
  without clearing a single memory or legal status. `effect/SandRecovery` holds a 60-tick recovery
  window per target against **all** throwers, so two players cannot alternate bottles to stun-lock one
  victim. A `[sandBottle]` common block tunes every exposure parameter and `client.sandParticles`
  (`NORMAL` / `REDUCED` / `OFF`) controls the dust. The projectile carries launch provenance the server
  alone reads and adds nothing to the spawn packet — 1.21.1 spawns it with vanilla's own
  `ClientboundAddEntityPacket`.
- **Shared NPC-mugger eligibility.** `job/NpcMuggerEligibility` is one role evaluator for both the
  `ASSIGNMENT` and `EXECUTION` contexts, so the places that ask "may this villager mug" cannot drift
  apart. Responder identity is decided before any temporary state, and a failure to read MCA's
  classification fails closed with `CLASSIFICATION_UNAVAILABLE`.
- **Epic Fight compatibility.** `compat/EpicFightCompat` detects Epic Fight and the three MCA bridges
  that ship alongside it — "MC-Epicly-A" (`mcea`), "EpicFight-MCA Patch" (`efmca`) and "MCA Skin x Epic
  Fight Compatibility" (`mcaefcompat`) — by mod id only, with none of them named as a type anywhere in
  the mod. The client-only `client/EpicFightInteractShim` forwards an armed or restraint interaction
  that Epic Fight's battle mode had already cancelled at the use key, so MCA: Crime's menu still opens
  under the server's existing weapon-trigger rules (synced via two `WeaponPolicySnapshot` fields,
  `triggerEnabled` and `triggerRequireSneak`) without ever sending a duplicate packet. A startup log
  warning and `/crime debug compat` report the one thing this mod cannot work around: `mcea` blocks all
  player damage to MCA villagers with an unconditional mixin on `VillagerEntityMCA.hurt` plus an
  unconditional `LivingIncomingDamageEvent` cancel and has no friendly-fire option at all, and `efmca`
  carries the same mixin under its own id with a `friendlyFire` field that governs only a separate
  cancel and never lifts it — so assault, killing, self-defence and kill bounties against villagers do
  not fire while either is present. `mcaefcompat` is client rendering only and is reported, never acted
  on. See [docs/COMPATIBILITY_EPIC_FIGHT.md](docs/COMPATIBILITY_EPIC_FIGHT.md).
- **Configurable currency.** `integrations.currencyId` now resolves through a real registry
  (`economy/Currencies`) instead of always meaning emeralds. The built-in `mcacrime:item`
  provider (`economy/ItemCurrency`) charges in any single registered item named by
  `integrations.currencyItem`, sharing its inventory-walk logic with the emerald default via
  `economy/ItemStackCurrencySupport` and `economy/ItemCurrencyMath`. A queued payout records the
  item it was earned in as a bound provider id (`mcacrime:item/<namespace>/<path>`), so a config
  change afterwards cannot redirect a payment already owed. `Currency.creditBounded` credits
  without ever dropping a payout on the ground and reports the undelivered remainder;
  `BountyService` routes every payout through it. Economy mods can add their own id with
  `McaCrimeApi.registerCurrency`. An unregistered `currencyId`, or an unresolvable `currencyItem`,
  falls back to emeralds with one warning rather than taking fines, bail, ransom and theft
  offline; `/crime validate` also reports an unregistered `currencyId`
  (`config/ConfigValidator#currencyIdRegistryCheck`).
- **Numismatic Overhaul purse.** When Numismatic Overhaul (Reforged Again) is installed,
  `compat/NumismaticBridge` and `compat/numismatic/NumismaticCurrency` register
  `mcacrime:numismatic`, a currency backed by that mod's `CurrencyHolder` data-attachment purse
  rather than an inventory item; amounts are in bronze (100 bronze = 1 silver, 10000 = 1 gold). It
  has no item form, so it cannot be dropped, traded by a fence, or produced on the ground.
- Chat messages that used to say "emeralds" unconditionally — the guard challenge fine line, the
  case dossier, and the `/crime payfine` and mugging text — now read from whatever currency is
  active, formatted server-side so a client (which is forbidden to read the common config) never
  has to guess or hard-code a name.

### Changed

- **Protocol version 12 → 13.** `network/CrimeNetwork` raises the payload protocol version to `13` for
  the two new payloads, `mcacrime:select_mask_recipe` (`network/SelectMaskRecipeC2SPacket`) and
  `mcacrime:mask_selection` (`network/MaskSelectionS2CPacket`). These are NeoForge
  `CustomPacketPayload` types on a versioned `PayloadRegistrar`, not channel packets: a client whose
  registrar version does not match is rejected at the handshake, and a Forge client cannot join this
  port at all.
- **World save schema 11 → 12.** `state/world/CrimeDataMigrations.SCHEMA_OCCUPATION` is the current
  schema. `state/world/CriminalVillagerRecord` gains `status`, `source`, `establishedAt`,
  `lastVisitAt`, `employedTicks`, `worksite` (a `WorksiteRef`, dimension id plus `BlockPos`, so a
  saved record is readable without a bootstrapped registry), `reservation`, `reservationAt`,
  `unboundSince`, `previousProfessionKind` (`HistoricalProfessionKind`) and an `extra` compound that
  round-trips keys this build does not recognise. Migration is structural, lazy and idempotent;
  pre-existing thieves become `ESTABLISHED_UNBOUND`, because no pre-0.7.2 world contains a station.
- **Vanilla integration mixins.** `src/main/resources/mcacrime.mixins.json` now declares seven common
  mixins and one client mixin. Six of the seven are new or support 0.7.2:
  `MaskStationAcquisitionMixin` (`VillagerProfession.acquirableJobSite`, RETURN) hides the Mask Station
  from every profession except Thief; `NativeJobAssignmentMixin` (`AssignProfessionFromJobSite.create`,
  RETURN) routes Mask Station assignment through Crime and delegates every other site unchanged;
  `ThiefPoiValidationMixin` (`ValidateNearbyPoi.create`, RETURN) defers validation while a chunk cannot
  be inspected; `ThiefBrainMixin` (`Brain.tick`, HEAD) wraps this brain's `Activity.WORK` entries so
  station work yields to sleep, custody, panic and enforcement; `MerchantOffersAccessor`
  (`AbstractVillager.offers`) is a field accessor with no behaviour; and `SandSensingMixin`
  (`Sensing.hasLineOfSight`, HEAD) enforces sand blindness before the cached-positive return. The
  pre-existing common `MobDeathEquipmentMixin` (`Mob.setItemSlot`, HEAD) and the client-only
  `mixin/client/RestraintPoseMixin` (`LivingEntityRenderer.render`) are unchanged.
- **Villager XP floor on occupation commit.** `compat/OccupationCompat#applyXpFloor` raises trading XP
  to at least 1 when a Thief commits, which is the whole protection against vanilla's `ResetProfession`
  and MCA's `LoseUnimportantJobTask` — both of which require zero XP to strip a job. It costs a player
  nothing, because a Thief has no trades, and it also excludes committed Thieves from MCA's automatic
  guard recruitment.
- **Removal of sneak-to-open-menu.** `memory/MemoryInteractionHandler` no longer opens the Crime menu
  on a sneaking empty-hand right-click, which was fighting every mod that binds villager pickup to
  sneak. The menu remains available from the keybind (`key.mcacrime.crime_menu`), the Crime button on
  MCA's screen, and an armed interaction.
- **Guard promotion role exclusion.** `enforcement/GuardPopulationService` consults
  `job/NpcMuggerEligibility#guardPromotionBlocked`, so an adult villager carrying an active criminal
  record is not promoted to guard.

### Deprecated

- **`criminalJobs.presentThiefAsMcaProfession` is deprecated and inert.** Thief is exclusively a real
  native profession with its own worksite now, so a hidden Thief overlay on an ordinary profession is
  no longer a supported state. The key is still parsed, the config file is not rewritten, and setting
  it to `false` logs one startup warning through
  `job/WorldCriminalJobService#warnAboutDeprecatedThiefPresentation`. The companion
  `presentFenceAsMcaProfession` key is unchanged and still active.

### Fixed

- **Stale criminal records on guards and mugger aborts.** When an active mugger becomes, or is
  discovered to be, a law responder, `mug/npc/NpcMuggingService` and `ai/thief/ThiefBehaviorService`
  abort the session immediately with `mug/npc/NpcMugAbortReason#ACTOR_BECAME_RESPONDER`, and
  `job/NpcMuggerEligibility#contradictory` flags the contradictory record for reconciliation instead of
  leaving it to the next sweep.
- **Non-damaging disruption for Sand Bottles.** Sand blinds without dealing damage and without
  synthesising a damage event, so no false assault charge is raised and no third-party assault listener
  fires for a blow that never landed. `detect/CrimeGate#resolveNonDamageOffender` and
  `detect/DamageIncidentService#completeNonDamage` reuse the ordinary harm path — the same per-pair
  harm cooldown, the same replay guards, detection string `sand_bottle` and damage attribution
  `non_damaging` — rather than duplicating it, so one exposure is one consequence.

## [0.7.1] — unreleased

### Added

- **Masks.** A Clay Mask or Leather Mask (crafted from clay balls or leather; helmet slot, zero
  armour, non-enchantable) defers the Heat of most crimes while worn (command, jailbreak and
  contraband detections are excluded; gated on `mask.maskSuppressesHeat`); Karma still lands
  immediately, so a mask hides law-enforcement pressure, not standing. The banked Heat comes
  due the moment somebody witnesses the mask come off (`mask.maskRemovalWitnessRadius`, default
  `12.0` blocks) or the wearer is jailed. A guard who saw the crime keeps hunting the anonymous
  figure for `mask.maskedPursuitTicks` (default `1200` ticks) — a lawful, non-lethal-by-default
  target that is never bounty-eligible. Guards can also challenge any mask on sight
  (`mask.guardsChallengeMaskWearers`, off by default), and a masked player's nameplate can be
  hidden client-side (`maskHidesNameTag`, on by default). Master switch `mask.maskEnabled` is
  on by default. With `mask.maskHidesIdentityFromWitnesses` (on by default), a masked crime
  writes no villager observation, victim memory or direct guard report, but the victim and
  non-responder eyewitnesses still react in real time through the same evaluator as an unmasked
  crime — a mask hides who did it, not that somebody with a weapon is standing there.

### Changed

- A wanted player is no longer offered the MCA: Quests "Bounty Board" quest when the only postings
  on the board are their own; the guard's offer reason for them is the new translation key
  `quest.mcacrime.bounty.own_warrant` ("The only name on that board is yours."), while an empty
  board still reports `quest.mcacrime.bounty.none_posted`.
- The poster shown to a hunter (the objective text in the MCA: Quests log and tracker) never lists
  the hunter themselves.
- Holders of the contract now lose it (failed as TARGET_LOST) as soon as no posting they can claim
  remains, checked per holder when a bounty is paid, when a warrant is withdrawn, and when a new
  contract is posted; previously copies were only failed when the whole board emptied, so a hunter
  who became wanted kept an unfinishable copy listing their own name.

### Fixed

- An unarmed, non-brave villager under a live aimed threat now complies even with a guard nearby,
  instead of bolting to seek help on the first tick and instantly cancelling the mug; a refused mug
  now reports why ("They bolted for a guard." / "They ran." / "A guard is not mugged.") instead of
  the misleading "Something else has a claim on that action."

## [0.7.0] — unreleased

Family loyalty, family accomplices and bail, tighter mugging frequency, and configurable
contraband.

### Added

- **Family loyalty.** A relative in `relationship.familyLoyalty.familyLoyaltyScope` who witnesses a
  crime may decline to report it: a deterministic, RNG-free score against relationship hearts,
  family tier and personality, with six hard exclusions (victim, the victim's own relative, a
  responder, a minor, a tier out of scope, or Heat above `loyaltyMaxCrimeHeat`). A crime seen only
  by loyal family is un-witnessed for Heat, community standing and family heart loss; the relative's
  memory of it is still recorded, withheld rather than reported (`ReportState.WITHHELD`). On by
  default.
- **Family accomplices.** Three new actions in the Crime menu's `Conspire` category — Ask for a
  Lookout, Ask for a Distraction, Ask for Escape Help — let a player recruit an eligible relative to
  shrink the witness radius, hold civilians' attention elsewhere, or shake off pursuing guards for a
  window. An accomplice can be exposed by a witness who is neither loyal nor in on it, or when the
  principal is arrested while the agreement is active, and is then individually wanted, arrestable
  through the existing NPC custody path, and jailed for `accompliceJailTicks`. On by default.
- **Family bail.** With `enableFamilyBail`, a relative may buy a lawfully held accomplice out of
  the rest of their sentence for a price based on time remaining and prior arrests of that same
  relative, quoted to the client through a new `BailQuoteS2CPacket`. On by default.
- **Mugging protection.** A per-player protection window, shared across every thief rather than
  scoped to one, plus a longer repeat cooldown on the same thief/player pair, a daily mugging cap,
  a live thief-per-jurisdiction cap, and an `enableNpcMugging` master switch. All of it is stored on
  the `mcacrime:player_crime` data attachment as additive fields that read as zero on a save
  written before this release.
- **Configurable contraband.** A new `[contraband]` block lets an operator list illegal items and
  tags; guards discover them through patrol searches or arrest searches, gated on suspicion, line
  of sight and a chance roll. Nested shulker boxes and bundles are scanned one level deep, read
  from their 1.21 data components (`DataComponents.CONTAINER`, `DataComponents.BUNDLE_CONTENTS`).
  Off with an empty list by default.
- **Configurable spoken-line format.** `dialogueMessageFormat`, `dialogueNameColor` and
  `dialogueNameBold` under `[dialogue]` let an operator control how a villager's name and line are
  laid out in chat. Defaults now match MCA Conversations' chat mode (`<Name> line`, bold gold name)
  instead of the previous plain `Name: line`.

### Changed

- Three defaults retuned to reduce excessive mugging: `criminalJobs.villageThiefChance` `0.025` →
  `0.01`; `criminalJobs.assignmentScanIntervalTicks` `1200` → `2400`;
  `criminalJobs.thief.mugCooldownTicks` `12000` → `24000`.
- World data schema `10` → `11` (`SCHEMA_FAMILY`, additive: existing saves load unchanged, no new
  field is required to be present).
- Network protocol `11` → `12` (adds the `BailQuoteS2CPacket` S2C payload; a mismatched client is
  refused).
- NPC crime scope now includes player-recruited family accomplices — villagers still never decide
  to commit a crime on their own; `enableNpcCrime` remains a declared, unwired seam.

### Fixed

- Repeated NPC mugging of the same player by several different thieves in quick succession. Every
  existing cooldown was scoped to the thief, not the victim, so N thieves could each rob the same
  player back to back while individually staying inside their own limit. See
  [the verification doc](docs/FAMILY_CONTRABAND_MUGGING_VERIFICATION.md) for the diagnosis and the
  regression coverage.

### Notes

- `PlayerCrimeData` is a NeoForge data attachment (`mcacrime:player_crime`); every field this
  release adds is additive, so a legacy attachment (or one imported from the Forge capability) reads
  every new field as its zero value rather than needing a migration step of its own.

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in
`gradle.properties`. Optional: MCA: Reputation, MCA: Quests, Locks Reforged, NeoForge 1.21.1 builds.

## [0.6.4] — unreleased

### Fixed

- Fix the guard confrontation screen overflowing the stack while rendering, reported when
  clicking Surrender. Its background hook no longer calls `Screen.render()`, which immediately
  reentered the hook. Draw widgets, the countdown and the menu-displayed acknowledgment once
  from the main render method, and add regression checks shared with the Forge version.
- See [Surrender crash verification](docs/SURRENDER_CRASH_VERIFICATION.md) for the diagnosis,
  platform differences and client verification steps.

## [0.6.3] — unreleased

### Fixed

- Allow unarmed players to reach Apologize through the Crime button, menu keybind and
  sneak + empty-main-hand interaction, even when a frightened villager refuses conversation.
  Keep coercive actions behind their weapon requirements. Explain the one-minute settling
  period, repeat-apology cooldown, already accepted apologies and active threats separately.
  Refusal dialogue now explains the reconciliation shortcut.
- Asking a guard to show the charges, or opening a detention with no local charges, now sends
  readable fallback text alongside the translation key. A client missing the Wanted explanation
  no longer prints `mcacrime.challenge.reason.wanted` in chat. Existing client translations and
  resource-pack overrides still take precedence. The same protection covers resisting arrest,
  escaped custody, unlawful captivity and the no-charges response.

## [0.6.2] — unreleased

### Added

- Villagers, including thieves, will not mug players with 50 or more MCA relationship hearts
  with that villager. Configure `criminalJobs.thief.mugProtectionHearts` in the common config;
  `-1` disables relationship protection and `0` protects neutral and positive relationships.

### Fixed

- Wanted Heat now independently authorizes guard and archer pursuit and confrontation, including
  `/crime set heat <player> 100` without a recorded offense. Keep the configurable Wanted threshold
  (default 50), local case/fine scope, and existing response window. Explain Heat-only detention
  instead of displaying zero charges and claiming there is nothing against the player.
- Keep an active refusal enforceable after Heat drops, permit arrests on the same Wanted/refusal
  basis, and exclude captive responders from starting or continuing a confrontation.
- Recheck mugging eligibility during selection, approach, active sessions and immediately before
  theft. Relationship/config changes now stop an attempt before items or currency move, and
  `/crime mugtest` respects the same protections.
- Honor invulnerability, configured victim protection, custody and game-mode changes throughout
  an attempt. Check weapons and reach at both the start and completion, even when periodic weapon
  checks are configured less frequently. Recheck eligibility after external attempt/balance callbacks.
- Close the victim's HUD and mark the session aborted when a final check refuses theft. Refuse
  premature completion and starting another mugging while the thief already has a session.

## [0.6.1] — 2026-09-08

### Fixed

- Allow `/crime set heat <player> <value>` at permission level 2, so command blocks can set
  a selected player's heat for scripted areas such as bank vaults. Previously, the level-3
  requirement rejected command-block execution before the target selector was evaluated.
- Keep `/crime set karma` and other administrative changes at permission level 3, and continue
  rejecting heat commands from sources below level 2.
- Add regression tests for command parsing without an executing player, permission boundaries,
  and nonnegative heat values. Update the command reference with the heat-command permission.

## [0.6.0] — unreleased

Villager death loot:

- Limit death loot to one purchase worth of output per available trade (for example, one iron
  axe), rather than multiplying the output by remaining trade uses. Apply the same limit to fences.
- Drop actual equipped gear and one output bundle per unlocked, non-exhausted trade by default, including
  guard/archer equipment. Preserve item names, enchantments, durability and other item data.
- Recover equipment before MCA clears it during death, without duplicating gear carried in MCA's
  inventory or already included in normal drops. Newly added gear respects Curse of Vanishing.
- Check fences' persisted stock before dropping one item per available selling offer; exclude
  their buying orders and do not restock on death.
- Honor `doMobLoot` and loot-event cancellation. Add independent gear/stock toggles and a bounded
  trade-stack limit under `[loot]`; retain the old small profession drops as an opt-in fallback.
- See [death loot verification](docs/DEATH_LOOT_VERIFICATION.md) for coverage and scope.

Sleep and archer follow-up:

- Sleeping villagers cannot see or hear crimes, acquire new observations, report, gossip, flee,
  threaten players, trade, or respond to conversations. Existing memories are retained for after waking.
- Sleeping guards and archers are unavailable for challenges, pursuit, escort assignments and bounty
  hand-ins. Sleep during a challenge ends the conversation without treating it as refusal.
- Clear stale navigation, attack targets, fear speed modifiers and drawn bows while an MCA NPC sleeps,
  without cancelling its tick or forcing it awake. Damage keeps its normal wake-up behavior; physical
  restraint wakes a captive before a leash can drag them out of bed.
- Recognize MCA archers as law responders alongside guards, including immunity to civilian fear AI.
- Reject sleep-dependent interactions on the server and close a fence trade when the fence falls asleep.

HUD, escort and reaction refinements:

- Combine Heat/Wanted and Sentence/Captivity into one bottom-left panel, below passive chat and
  beside the hotbar. Fit the panel to the available GUI space and hide it while typing in chat.
  Migrate the former unmodified top-left default once; preserve custom placements.
- Give guard confrontations at least **15 seconds**, starting with the first displayed menu frame.
  Delivery acknowledgment has a bounded five-second allowance; reopening, requoting and replaying
  acknowledgments cannot renew the response window. Keep the speaking guard facing the suspect.
- Remove the competing legacy flee navigator. Apply civilian speed penalties on direct reaction
  entry too, use normal MCA walking multipliers and cap crime-directed movement. Retain successful
  flee paths and distinguish an interrupted path from arrival.
- Keep guards and other responders out of civilian fear/compliance states and fear-based interaction
  refusals. Reaction cleanup preserves active law routes and targets; responders file their own reports.
- Route escorts to reachable intake stands outside generated cells, consider alternative entrances
  and bounded segments toward distant assigned jails, allow detours and wait for the prisoner before
  the lead gets taut. Stop the guard's route at intake; retain the blocked-route teleport failsafe.
- Reject generated-cell sites containing living occupants, including the interior and wall margins.
  Repair older cells by moving trapped non-prisoner villagers/guards to checked safe exterior stands.
- Network protocol is now **11**; world schema remains **10**. See
  [HUD and AI verification](docs/HUD_AI_VERIFICATION.md) for coverage and remaining live checks.

Bounty payment recovery and operator tools:

- Reserve a provider-bound payment receipt alongside each new bounty claim before attempting credit.
  Retain exact emerald overflow in the receipt; `/crime collectbounty` and login collect known unpaid
  remainders. Uncertain external credits stop automatic retries. Pending claims survive normal expiry.
- Defer bounty completion events, Karma and paid messages until full payment is confirmed. Changing
  the active currency never converts a saved reward; collection resolves its recorded provider.
- Add permission-level-three `/crime recovery` receipt/escrow/quarantine/audit inspection and JSON
  export, plus revision-checked, noted operator acknowledgement/rearming. Corrections retain the prior
  receipt/property payload and do not directly issue money/items or replay bounty completion effects.
- Advance world data to schema 10 to protect the new audit records from older builds. Older saves
  migrate without inventing payment receipts for historical claims. See
  [recovery operations](docs/RECOVERY_OPERATIONS.md) for commands and cross-system crash limits.

Remaining-work review follow-up and cuff lockpicking:

- When Locks Reforged is installed, ordinary and locked cuff self-escapes require solving its native
  lockpicking minigame. Store the combination with custody, validate pins on the server, and invalidate
  attempts when custody, restraint, dimension or required-pick possession changes. Rope keeps its
  existing behavior. `kidnapping.cuffEscapeRequiresLockpick` defaults to `false`; enabling it requires
  a pick anywhere in inventory. Picks are not consumed or damaged by cuff attempts.
- Successful lawful cuff escapes preserve the sentence and surrender credit, end the escort, pause
  sentence service and file jailbreak. Recapture resumes the original sentence.
- Reserve economic receipts and stolen-property capacity before removing money/items. Reject changed
  transaction replays and retain ambiguous debit failures for operator reconciliation. These stores
  still cannot atomically save an external economy and Minecraft inventory/world data.
- Return stolen goods on arrest through provider-aware owner escrow and shared delivery receipts.
- Reconcile thief controllers after job changes and enable/disable reloads. Ignore other mods' config
  reloads and schedule live reload work on the server thread.
- Populate the public sentence view's identity and exact linked cases. Add a finite configurable
  locked-cuff work duration for nonzero timed escape chances when Locks Reforged is absent.

Confirmed death and property recovery follow-up
([phase notes](docs/MCA_CRIME_PHASE2_DEATH_RECOVERY.md)):

- Apply kill rewards, stolen-property recovery and death-specific custody/reaction/thief cleanup
  only after shared death confirmation. Reject cancellation, revival and repeated corpse callbacks.
- Require both bounty eligibility and lawful lethal force for kill rewards. Freeze the warrant
  revision, price and currency; refuse closed/replaced/revised warrants or a changed currency.
- Move stolen property to owner escrow after confirmed thief death instead of adding it to native
  death drops. Attempt delivery for online owners and retain undelivered property for login.
- Record escrow delivery attempts before external transfer. Keep exact partial remainders; suspend
  automatic retry after ambiguous outcomes. Full receipt/escrow tables preserve the property record.
- Preserve the currency provider on new stolen-goods records and retain legacy records with an
  unidentified provider. No additional schema, protocol or mod-version change.

Incident and combat follow-up ([phase notes](docs/MCA_CRIME_PHASE2_INCIDENTS.md)):

- Coordinate player, NPC and ransom records through checked incident insertion; reject repeated IDs
  and read-only stores before consequences, and defer incident notifications until state/evidence exist.
- Reconcile final damage and death events at server tick end. Armor reduction, zero/canceled damage,
  absorption, totems and canceled deaths no longer depend on an early lethal prediction.
- Record initiating aggression and lawful response in bounded, server/dimension-scoped encounters.
  AI targeting grants no self-defense exemption; nonlethal defense and lethal permission remain separate.
- Narrow raid grace to one nonlethal indirect explosion per encounter against a non-player,
  non-responder. Attribute supported tame-animal damage to its loaded player owner.
- Bind NPC commit notifications and ransom audit rows to their existing transaction/demand IDs.
  Confirm death before releasing custody. No save-schema, protocol or mod-version change.

Local law and settlement follow-up ([phase notes](docs/MCA_CRIME_PHASE2_JUSTICE.md)):

- Share local evidence assessment across guard pursuit, challenge, charge review and arrest; private case counts and stale refusal alone grant no guard authority.
- Freeze each displayed fine to its cases, penalties, policy, currency and Heat. Changed offers require another response and never debit on the stale click.
- Settle exact selections without adopting unrelated cases; cap Heat reduction by the selected cases' contribution. Commands and the Crime menu answer the open guard offer; outside an encounter, voluntary whole-record settlement remains available.
- Keep failed-payment screens open, refresh prices and controls by encounter revision, and retain the original response deadline. Surrender stays with the challenging guard.
- Run each resolution preflight once before debit, commit all selected cases before notifying listeners, and publish live case notifications after Heat is updated.
- Add responder basis and case IDs to `/crime debug guards`. No save-schema or mod-version change in this pass; the changed guard packets require protocol 10.

Arrest and custody follow-up ([implementation and migration notes](docs/MCA_CRIME_PHASE2_CUSTODY.md)):

- Preserve the original reported NPC case through arrest; record witnessed interventions once, before pursuit.
- Bind assessed charges at arrest and persist sentence identity independently of generated cells; prevent arrival/relogin from adopting later crimes.
- Bound NPC escort recovery across restarts, validate detention destinations, and protect guards assigned to another prisoner.
- Reconcile captive thief AI, recheck mugging participants before transfer, and remove resolved cases from report authority.
- Pause PHYSICAL escape sentence credit; return, surrender and guard recapture resume the original sentence without a second discount.
- Validate challenge conversations and retain the response window after a failed payment.

Witness, intimidation, victim memory and integrity release. Development reference and the in-world
verification checklist are in [the 0.6.0 phase notes](docs/MCA_CRIME_0.6.0_WITNESS_MEMORY.md).
This update closes reliability defects in payment, capture,
sentencing, packets, persistence, and world recovery; guards the frontier between older and newer
saves; and hardens the finite-economy guarantees. Fines now quote the exact amount per case and
refuse outright when not allowed; surrender only writes its discount after successful arrest;
sentences bind only their own cases; and a save written by a newer version is opened read-only
until the problem is fixed. Protocol and schema bump to prevent incompatible clients and worlds
from silently disagreeing.

### Added

- Per-crime visual and auditory awareness, anonymous hearing, identification confidence and local guard reporting.
- Dynamic compliance, panic, stalling, defiance and resistance using MCA personality, weapons, health, memory and nearby support.
- Bounded persistent fear/anger memories, repeated-offense merging, lazy decay, reduced family/witness memories and one-hop local gossip.
- Contextual interaction refusal, bounded apologies, matching-case restitution and sentence reconciliation.
- Immutable memory API context, a memory-change event, dialogue pools and witness/threat/memory debug commands.

- **New config option `criminalJobs.fence.offerMaxUses`.** How many times each fence trade may be
  repeated before that specific offer runs out. Uses are persisted per fence and survive relogging
  and restarts; they reset when the fence restocks (default: 8, range: 1–4096).
- **Fence stock persistence.** Stock no longer resets on screen close — each fence's uses and
  available trades are persisted in the save and survive restocking intervals.
- **Five new lang keys** for new player-facing outcomes: `mcacrime.surrender.already_serving`,
  `mcacrime.surrender.failed`, `mcacrime.arrest.no_custody`, `mcacrime.readonly`, and
  `mcacrime.escrow.delivered`.
- **Transaction receipts** track payment state (PREPARED, SOURCE_DEBITED, DELIVERY_PENDING, DELIVERED,
  REJECTED, NEEDS_RECONCILIATION) for finite-economy auditing and recovery. Debit is recorded before
  credit; credit failure marks the receipt as NEEDS_RECONCILIATION rather than retrying.
- **Property escrow.** Stolen goods that cannot be delivered to their owner become a property lot
  and are delivered on player login.
- **Restored-cell journal.** Cells that fail block restoration mid-dismantle record the unresolved
  block positions for retry rather than silently abandoning them.
- **Safe-destination validation** before teleporting a player into jail. Collision, support,
  hazards, fluids, border, chunk load state, and occupied cells are all checked; arrest fails
  with a clear outcome if teleport cannot succeed.
- **Sentence identity** linking case resolutions to their sentence. NPC release now settles the
  NPC's cases, not unrelated ones.
- **Bounty claim tracking.** Each claim carries how much was paid, so revision and expiry do not
  reopen rewards that were already collected.
- **Read-only mode** for worlds written by a newer schema. Operators with sufficient permission
  see a `mcacrime.readonly` message; all Crime mutations are blocked until the version mismatch
  is resolved.

### Changed

- **Protocol version 7 → 10.** Every packet now declares its direction explicitly; array and list
  bounds are validated at decode rather than clamped; and a `RequestBudget` per player throttles
  menu and ledger requests. Clients on older protocols are rejected at handshake.
- **World data schema 7 → 9.** This build adds optional category memories and witness relay markers,
  as well as the schema 8 development fields and collections for sentence
  identity, bounty claim payment tracking, transaction receipts, property escrow, restored-cell
  journal, and fence stock. Legacy fields are absent by default; existing worlds are not rewritten
  on load. Legacy sentences bind their cases at the offender's first login; legacy bounty claims
  count as fully paid.
- **Fines now quote and settle per-case.** `SettlementPolicy` computes an exact per-case amount
  before any debit; the quote is used by the guard screen, dossier, command and action handler
  alike. Cases flagged `MANDATORY_CUSTODY` refuse the fine regardless of entry point, and a
  failed resolution leaves Heat untouched.
- **Surrender only writes its discount after arrest succeeds.** Heat reduction, surrender
  timestamp and discount are now deferred until custody is committed. Repeat surrender while a
  sentence is active is refused with `mcacrime.surrender.already_serving`. Failure to establish
  custody produces `mcacrime.surrender.failed` and leaves the offender exactly as found.
- **Sentences now bind their cases.** `SentenceResolutionService` settles only the cases that
  were sentenced, not all open cases. NPC release now settles the NPC's own cases through the
  same path, rather than shadowing player releases.
- **Restraint consumption timing.** The restraint item is consumed only after custody is
  committed, not when capture starts. Failed captures leave inventory untouched.
- **Restraint visual policy.** Players and villagers held by hunters or kidnappers now render
  with pose and cuffs, not only lawfully arrested players. `RestraintPolicy` decides who is
  posed and restricted.
- **Capture commit result.** `ArrestService.Outcome` carries typed outcomes including `NO_CUSTODY` and
  `NO_CELL` (distinct from other failures), which abort an arrest instead of accepting the capture.
  `CaptureCommitResult` carries its own typed outcomes: CAPTURED, ALREADY_HELD, QUOTA_FULL,
  TARGET_INVALID, RESTRAINT_MISSING, SESSION_LOST, GATED.
- **Fence pricing validator.** `ConfigValidator` now warns and clamps effective `buyPriceRatio`
  if it would make the final price negative or non-finite. `FencePriceLoader` rejects entries
  that are non-finite, out of range, or name unknown items; keeps the last good map when a file
  fails; and replaces stock (rather than OR-merging) when `"sells"` or `"buys"` appears in a
  price file.
- **World-data robustness.** `ServerMutationGate` closes mutations when the save is from a newer
  schema or failed to load. Malformed records are quarantined in a bounded list and saved back
  out for manual inspection. Capacity limits are enforced at insertion via `CapacityResult`
  rather than truncating at load.

### Fixed

- **Payment no longer risks double-crediting.** `EconomicTransactionService` writes
  `SOURCE_DEBITED` and dirties the store before attempting the credit; a credit that fails or
  throws leaves the receipt `NEEDS_RECONCILIATION` instead of being retried.
- **Cell removal restores blocks before its restoration record is cleared.**
  `HoldingCellService.dismantle` demolishes the cell and only clears the pending-restoration
  journal entry once every block position came back; unresolved positions stay journaled for a
  later sweep instead of being silently abandoned.
- **Jail and custody teleports validate their destination.** `SafeCustodyDestination.validate` is
  checked before `JailService` and `HoldingCellService` move a player, instead of assuming a loaded
  chunk or three air blocks is safe.

### Notes

- **Three baseline defects were deliberately not ported:**
  - The baseline's `ServerPacketGuard` was not ported. NeoForge's payload registrar already runs
    every server-bound handler on the main thread, and each handler in `CrimeNetwork` already
    checks for a `ServerPlayer` before doing anything.
  - The baseline's `PacketBounds` was not ported. This port's payloads already bound every string,
    list, and map they carry, and an unknown enum ordinal already throws at decode — which is the
    whole of that policy.
  - The baseline's packet protocol bump was not carried over. No encoded payload shape changed in
    this release, so `CrimeNetwork`'s protocol version stays at `8` and the compatibility invariant
    is unchanged.
- **B09 and B22 are partially addressed.** B09 (bounty revision) has a no-repay delta guard
  (`BountyService.pay`, `BountyClaimLedger.alreadyPaid`) so a reopened warrant pays only the
  difference, but there is no reward-lot redesign. B22 (cell removal reliability) journals
  unresolved block positions for retry (`HoldingCellService`, `pendingCellRestorations`), but there
  is no policy for a cell altered by pistons or explosions.

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in
`gradle.properties`. Optional: MCA: Reputation, MCA: Quests, NeoForge 1.21.1 builds.

## [0.5.1] — unreleased

Criminal NPCs and their social ecology. Restrained villagers render with arms behind their back
and wrist restraints on every tracking client. Civilians freeze when threatened; armed villagers
resist. Thieves scout, mug, and flee autonomously; fences trade contraband with pricing that
reflects community standing and police attention. A unified outlaw authority governs guard
hostility, assault legality, and bounty eligibility. Bounties for killing or delivering escaped
prisoners reward players without gaming through repeated suicide.

### Added

- **Restraint artwork.** The three restraint items (open cuffs, locked cuffs, rope) now use custom
  icons by TheWiggleDuck instead of placeholder textures.
- **Restrained villager pose and wrist visuals.** Restrained MCA villagers hold both arms behind
  their back on all tracking clients, including those joining after the restraint was applied.
  Cuffed and rope-bound wrists render with distinct visuals.
- **Weapon-point compliance.** Unarmed civilian MCA villagers freeze in place and move more slowly
  during an active coercive crime. Armed villagers (guards, archers, weapon-holders, tagged combat
  NPCs) resist instead. Cancelling the coercive action restores full movement.
- **Criminal occupation system.** Thief and Fence are persisted criminal jobs, assigned to
  villagers through an optional sweep and shown as vanilla professions when enabled by config.
- **Autonomous thieves.** Thieves scout for targets, approach and threaten players, mug them for
  currency and one eligible inventory item (with protection for hotbar, armor, and off-hand by
  config), and flee. Mugging displays a timed HUD channel. Drawing a weapon or guard intervention
  aborts the mug before any theft occurs. Stolen goods are persisted by thief and owner, recovered
  on the thief's death or arrest, and protected from duplication on save/reload cycles.
- **Contraband trading.** Fences trade tag-driven illicit goods with pricing that adjusts for the
  buyer's karma, Heat, and Wanted status: discounts for ally NPCs and surcharges for criminals and
  fugitives, with Locks Reforged lock/pick support (optional, degrades gracefully). Fence stock
  cycles on a configurable day interval. Fences accept trade unarmed when opened from the Crime
  menu.
- **Guard intervention in NPC crime.** Guards pursue thieves, arrest them, apply restraints, escort
  them to jail, and release them after a sentence. Caught-in-the-act mugging creates mandatory
  custody that cannot be paid off with a fine.
- **Unified outlaw authority.** A single `OutlawResolver` now governs guard hostility, whether
  force is lawful, and bounty eligibility, so no player gains crime liability for force the law
  itself permits against an outlaw.
- **Bounty system.** Qualified kills of eligible outlaws can result in configurable bounty rewards
  (enabled by default). Bounty claims are keyed on warrant id + revision to prevent double-payment
  across respawns and failed arrests. Alive captures pay a multiplier of the kill reward. Optional
  MCA: Quests integration publishes bounties as guard-given contracts that never double-pay.
- **Crime button at bottom of MCA screen.** The Crime button now sits at the bottom of MCA's
  villager interaction screen (configurable position), is disabled without a drawn weapon, and
  shows a tooltip explaining why.
- **Crime button server validation.** The server re-validates the weapon requirement when the menu
  packet arrives, so client and server always agree on what is permitted.
- **Weapon policy sync.** The server sends the exact weapon classification policy to every client on
  login and `/crime reload`, so the Crime button state matches the server's rules.
- **Fence unarmed access.** Fences can be traded with unarmed through the Crime menu, bypassing the
  weapon requirement gate only for fence-specific trades.
- **Thief command suite.** `/crime job assign thief` and `/crime job clear` manage criminal
  assignments; `/crime job list` and `/crime debug thieves` report state.
- **Warrant system.** Warrants track open bounties per outlaw with revisions bumped on each new
  qualifying crime, preventing bounty claims from one warrant across multiple versions.
- **Bounty command suite.** `/crime warrant <player>` and `/crime bounty <player>` query outlaw
  status and bounty quotes; `/crime debug bounty` reports active bounties.
- **New config sections.** `criminalJobs`, `criminalJobs.thief`, `criminalJobs.fence`, and
  `bounty` sections added with every tuning value. All numeric keys are validated by
  `/crime validate`.
- **New entity tags.** `mcacrime:always_resists_weapon_threats`, `mcacrime:never_resists_weapon_threats`,
  and `mcacrime:armed_villager_roles` allow datapacks to customize threat compliance per entity type.
- **New item tags.** `mcacrime:illicit_goods`, `mcacrime:fence_sells`, `mcacrime:fence_buys`,
  `mcacrime:fence_blacklist`, and `mcacrime:thief_theft_immune` allow datapacks to drive fence
  pricing and thief targeting.
- **New API event classes.** `BountyResolvedEvent`, `CrimeAttemptEvent`, `CrimeIntentEvent`,
  `CriminalJobChangedEvent`, `FenceTradeEvent`, `NpcCrimeCommittedEvent`, and `WarrantChangedEvent`
  fire on bounty claims, crime attempts, crime intents, criminal job changes, fence transactions,
  NPC crime commission, and warrant changes respectively.
- **New commands.** `/crime job`, `/crime warrant`, `/crime bounty`, `/crime debug thieves`,
  `/crime debug bounty`, and `/crime debug jobs` for criminal management and bounty queries.

### Changed

- **World data schema 6 → 7.** Adds six new collections — criminal villagers, stolen goods,
  warrants, bounty claims, bounty contracts, and fence restock stamps. All new collections default
  to empty; absent entries read as empty everywhere, so existing worlds load without size increase.
- **Network protocol 7 → 8.** New S2C payloads for weapon policy sync and criminal job sync. Two
  new payload types; 17 total.
- **Restrained pose mixin target clarified.** The mixin injects at AFTER `EntityModel.setupAnim`
  call within `LivingEntityRenderer.render`, executed on clients that track the restrained entity,
  so late-joining clients see the pose immediately on entity spawn.
- **HUD outcome text now pre-formatted.** `ActionProgressS2CPacket` carries `outcomeText` as a
  pre-formatted `Component` rather than a bare key, so outcomes with dynamic content (fine amounts,
  stolen item names, ransom fees) render correctly without client-side re-translation.

### Fixed

- **HUD outcome line showed literal `%s` placeholder.** Pre-existing issue: outcome keys carried
  arguments but were re-translated clientside without the argument values. The server now sends both
  the identity key and a pre-formatted `Component` with arguments substituted, eliminating the
  placeholder visibility and the need for client-side translation logic.

### Notes

- Locks Reforged integration (optional) supports registry-based lock/pick lookups for fence pricing
  tiers. No 1.21.1 port of Locks Reforged exists at this time, so the integration cannot be tested
  but degrades gracefully if the mod is absent.
- MCA: Quests integration (optional) publishes bounties as guard-given bounty-board quests that
  never double-pay the principal. Compiled only when `../MCAQuests_1.21.1/build/classes/java/main`
  exists; `-PrequireQuests` forces the build to fail if absent.
- `CrimeDebug` now supports live toggling of debug logging via config reloads.

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in
`gradle.properties`. Optional: MCA: Reputation, MCA: Quests, NeoForge 1.21.1 builds.

## [0.5.0] — NeoForge 1.21.1 port

The maintainer deliberately kept the same version number across the loader change. The Minecraft/NeoForge
dependency ranges distinguish this artifact from any future Forge build.

**Back up your worlds before upgrading.** Player data is migrated from the legacy Forge capability format
on first load and the migration is not reversible.

### Changed (Forge 1.20.1 → NeoForge 1.21.1)

- **Moved to NeoForge for Minecraft 1.21.1; Java 21 toolchain; MCA dependency pinned to the tested NeoForge build in `gradle.properties`**.
- Player data is stored as a NeoForge data attachment `mcacrime:player_crime` rather than a Forge
  capability. Legacy Forge capability data under `ForgeCaps` is imported once on player load; new-format
  data always wins.
- Network protocol bumped from `6` to `7`: custom payloads with named identifiers replace numeric
  discriminators. Protocol 6 cannot talk to protocol 7.
- Resource paths are now singular: `data/<ns>/mcacrime/crimes/*.json`, `data/<ns>/mcacrime/dialogue/*.json`,
  and `data/<ns>/mcareputation/incidents/*.json` (was `recipes/`, `tags/items/`).
- Item tags now use the common `c:` prefix: `c:ropes` for restraints (was `forge:ropes`). Custom item
  tags like `#mcacrime:weapons` remain under the `mcacrime` namespace.
- The one client-side mixin that poses a restrained player's arms is now registered via `neoforge.mods.toml`
  rather than JAR manifest attributes (Forge-era MixinConfigs).
- Config API changed from `ForgeConfigSpec` to `ModConfigSpec` (implementation detail; TOML files are
  compatible).
- Event annotations changed from `@Mod.EventBusSubscriber` to `@EventBusSubscriber` (NeoForge).
- Events fire on `NeoForge.EVENT_BUS` instead of `MinecraftForge.EVENT_BUS`.
- Architectury is no longer required at runtime. The MCA version in `gradle.properties` does not use it.
- **MCA: Reputation companion requirement:** if you use the optional MCA: Reputation integration, use the NeoForge build. The integration handshake is API-version-gated and degrades gracefully if absent, but a Forge-era companion cannot load on this version.
- World data file `data/mcacrime.dat` remains schema 6; no migration needed for world data.

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in `gradle.properties`.
Optional: MCA: Reputation, NeoForge build.

## [0.5.0] — unreleased

Armed interactions. The crime menu now opens the way the fiction already implied it should: by
drawing a weapon on somebody.

### Added

- **A weapon classifier.** Swords, axes, tridents, bows, crossbows and modded firearms are recognised
  automatically; a `[weapons]` config block adds a whitelist and a blacklist (item ids or `#tags`),
  and the `mcacrime:weapons` / `mcacrime:weapons_blacklist` item tags let a datapack contribute
  without editing anybody's config. Guns are found by name (`gunKeywords`) and by namespace
  (`weaponMods`, a list of editable guesses), and the namespace rule ignores stackable and block items
  so a gun mod's ammo and workbenches are not weapons. The last-resort rule is a bonus-attack-damage
  threshold, with digging tools excluded above it so a diamond pickaxe stays a pickaxe.
- **An unbound "open the crime menu" keybind**, aimed at whoever is under the crosshair. It replaces
  the removed unarmed gesture for players who would rather not draw on a villager to open a menu; the
  server validates range and line of sight exactly as it does for every other way in.
- **`/crime debug weapon`** prints the held item's id, its class, the rule layer that decided it, and
  the threshold in force — so "why is my sword not a weapon" has a one-line answer.
- **`client.showButtonOnMcaScreen`** turns off the Crime button this mod adds to MCA's own
  interaction screen.

### Changed

- **The crime menu opens on right-clicking an MCA villager while holding a weapon.** The old
  sneak + empty-hand fallback is gone: it was a gesture nobody discovers and it competed with every
  ordinary interaction a villager has. Sneaking is not required by default
  (`weaponTrigger.requireSneak`), the off hand counts (`weaponTrigger.allowOffHand`), and the whole
  trigger can be switched off (`weaponTrigger.enabled`).
- **Mugging requires a weapon** (`weapons.mugRequiresWeapon`, on by default). Unarmed, the row stays
  visible on the menu and says what is missing, rather than vanishing.
- Restraints keep their claim on the interaction: the weapon trigger runs after capture, and a
  restraint is never classified as a weapon.
- **The Heat and sentence boxes now default to the bottom-left corner.** The top-left is where
  MCA: Quests draws its quest log, and the quest log won. Bottom anchors are also lifted clear of the
  hotbar and the health and armor HUD elements, with a configuration section for players who want to
  move them elsewhere.
- **Interaction priority is now strict.** Restrained villagers always show their restraint status
  and interaction menu rather than running ordinary MCA dialogue, fences with open offers bypass
  conversation directly into trading, and hostile or challenged guards reject unarmed talk without
  falling through to default chat.
- **Jail dismantle no longer drops cell blocks as items.** Cell removal cleanly restores the prior
  world state without dropping iron bars, doors, or lights on the floor.

### Fixed

- Fix player disguise not resetting properly when removing armor via inventory shift-click or number keys.
- Fix guard pursuit pathing failing when the suspect navigates across slab or stair block transitions.
- Fix fine calculation multiplying the base charge twice when multiple offenses of the same category were recorded.
- Fix fence trading GUI closing unexpectedly when the player's inventory changes due to an incoming server sync.

## [0.4.0] — unreleased

Bail, custody overhaul and fence trading refinements.

### Added

- **Bail.** Players serving a custodial sentence can have their bail paid by another player at a guard
  or warden. The cost is calculated from remaining time, crime severity, and prior convictions.
- **Fence stock rotation.** Fences restock and rotate their offers on a configurable day cycle.
  Persistent fence records track available stock and prices across server restarts.
- **Restraint durability.** Ropes and cuffs take durability damage when restraining resisting targets
  and break when depleted.

### Changed

- Guard aggression during an active hunt no longer transfers to unrelated innocent bystanders who
  enter the guard's field of view.
- Custody transfers to holding cells now verify target cell occupancy before moving the captive.

### Fixed

- Prevent players from escaping custody via ender pearl teleportation while restrained in cuffs.
- Fix duplicate fine assessments when an offender is simultaneously confronted by two guards.
- Fix corrupted sentence state when a server restarts while a player is in transit to a cell.

---

Compatibility: Minecraft 1.21.1 on NeoForge; requires the MCA Reborn version pinned in `gradle.properties`.

## [0.3.0] — unreleased

First playable preview of the detention and holding cell system.

### Added

- Holding cell generation and assignment for arrested players.
- Guard confrontation dialogue and surrender workflow.
- Sentence timer tracking and automatic release upon serving time.

### Changed

- Crime tracking records are now scoped to the Overworld dimension by default.

### Fixed

- Resolve server crash when attempting to sentence an offline player.

## [0.2.0] — unreleased

Core crime detection and guard response mechanics.

### Added

- Heat and Karma tracking systems.
- Guard suspicion and pursuit mechanics.
- Theft and assault detection in village boundaries.

### Changed

- Tune villager line of sight and awareness cones for crime detection.

### Fixed

- Correct Heat decay rates during uninterrupted peaceful periods.

## [0.1.0] — unpublished

Initial prototype.

### Added

- Project skeleton, build scripts, data attachment boilerplate and preliminary command tree.
- Capability migration stub from Forge 1.20.1.

---

**Server surfaces**

- The `/crime` command tree: status and self-service for players, reads at permission level 2, and
  mutation at level 3. Every mutator routes through the state chokepoint rather than writing
  capability NBT directly.
- A dedicated network channel, independent of MCA's. Every packet is server to client and
  display-only; the client never mutates state.
- Player data on a capability copied across death and dimension change, and world data in saved
  data pinned to the Overworld's storage.
- Configuration in which every number, chance, threshold, duration, and toggle is an option rather
  than a constant, with a validator that runs at load and on `/crime validate`.

### Compatibility

- **Works standalone.** MCA Reborn is the only requirement.
- **No Architectury dependency.** MCA 7.6 declares it itself and 7.7 dropped it; this mod names no
  Architectury type, so a 7.7 user who removed it is not blocked.
- **No mixins.** Everything that could have wanted one — the inventory card, nameplate colouring,
  chat colouring — uses a Forge event instead, so there is no MCA-internal signature to drift
  against.
- Every MCA symbol is reached through a single adapter class, so MCA API drift is a one-file fix.
  MCA Reborn ships a Forgix-merged universal jar whose Forge classes are relocated, in both the
  production and dev-remapped jars; the adapter consumes the relocated names.
