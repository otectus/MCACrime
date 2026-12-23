# Upgrading, World Schema & Recovery

MCA: Crime persists per-world law state in SavedData (`mcacrime.dat` and `mcacrime_evidence.dat`, currently at **World Schema `20`** and **Network Protocol `"33"`**). Always take a full backup of your `world/` folder before major mod upgrades or cross-version tests.

---

## Schema Migration & Rollback Policy

- **Forward upgrades:** Opening an older world (from `0.5.x`, `0.6.x`, `0.7.x`, `0.8.x`, or `0.9.x`) automatically migrates SavedData schemas forward to **Schema `20`** cleanly and idempotently on first server load (`v19to20` backfills per-jurisdiction sequential case numbers, public attribution states, and v2 news categories/envelopes without inventing missing identities).
- **Pre-upgrade backup:** Before booting a `0.9.4`/`0.9.6` world under `0.9.7`, back up `world/data/mcacrime.dat` and `world/data/mcacrime_evidence.dat`. Schema `21+` worlds from future versions load in read-only `__future` mode without overwriting unknown tags.
- **Jail Policy Preservation (`0.8.0`+ / `0.9.7`):**
  - **Brand-new worlds** start at `PREFER_PERMANENT` with world `/crime facility autocommission on` (building native permanent jails across vanilla and supported third-party villages before reserving an emergency temporary cage when `[jail].emergencyTemporaryFallback` and `buildHoldingCell` allow).
  - **Existing migrated worlds** preserve `LEGACY_TEMPORARY` (and keep pre-existing villages untouched) until an administrator changes `/crime facility policy prefer_permanent` or `permanent_only` and optionally previews/runs `/crime facility backfill preview` → `/crime facility backfill start`.
  - **Explicit `buildHoldingCell = false`** continues to prohibit all automatic block placement across upgrades while still permitting manual `/crime assignjail` and `/crime facility register`.
  - **Disabling automatic builds cleanly:** Run `/crime facility autocommission off` (or set `[jail].autoCommissionVillageJails = false`), or `/crime facility policy legacy_temporary` for temporary-only cells, or `/crime facility policy permanent_only` for strict permanent-only custody.
  - **Large explored worlds & NPC encounter defaults:** Permanent jail storage indexes scale beyond `512` jails with active-reservation protection; opted-in NPC kidnappings (`enableNpcCrime`, `kidnapPlayers`) enable `npcKidnapApplyHeadTape`, `enableNpcKidnapRansom`, and `enableNpcFamilyAutoPay` by default while keeping `headTapeMufflesTextChat = false`.
- **Per-World Rules Preservation:** Pre-existing worlds only switch from TOML config to per-world game rules when an admin runs `/crime rules import` or flips `/gamerule mcaCrimeUseWorldRules true`.
- **Never downgrade a save without a backup:** An older jar reading a Schema `20` world file will drop newer facility, guard-commission, case-management, evidence, serious-NPC-crime, or outbox tags—or refuse to deserialize missing fields. Restore from backup if rolling back.

---

## Key Release Milestones

| Release | Notable Additions & Structural Changes |
|---|---|
| **`0.7.5`** | Integrated native Cuffed-lineage restraints (`head`/`arms`/`legs`), handcuffs/shackles/tape/hoods, 5 restraint enchantments, chains/anchors, pillory/guillotine/gallows/cord snare/bunk, padlocks/safes/keys/molds/rings, native lockpicking, and reinforced prison masonry. Deprecated `kidnapping.captureChannelTicks` into `restraints.application.channelTicks` and replaced client `renderCuffs`/`renderEscortRope` with `renderWornRestraints`/`renderRestraintPose`/`hudRestraintPanel`/`renderTether`. |
| **`0.7.8`** | Added **MCA Capitals** integration (`[capitals]`, `[capitals.decrees]`, `/crime decree`) and **Blueprint Prison** tags (`#mca:iron_bars`, `#mca:iron_doors`). |
| **`0.8.0`** | Added searchable **Field Guide** (`mcacrime:field_guide`, `/crime guide`), **Player Guard Service** (`/crime guard`), **Permanent Jails** & **Civic Facilities** (`/crime facility`), **Property Law & Civic Service** (`/crime property`, `/crime service`), **Serious NPC Crime director** (`/crime npccrime`), **Case Evidence attachments** (`/crime evidence`), **Villager Crime Reports & News** (`/crime report`, `/crime news`), **17 per-world game rules** (`/crime rules`), **Townstead `0.8.0` integration** (`chronicle`, `reaction_bindings`, `economyProfiles`), and `/crime recovery`. |
| **`0.8.1`** | Added direct **"Crime"** button on MCA Reborn's villager interaction screen (default primary entry; legacy `weaponTrigger.enabled` now defaults to `false`), enhanced native lockpicking UX, unified `1.21.1` NeoForge port parity. |
| **`0.8.2` *(1.20.1 Forge; rolled into 0.9.0 on 1.21.1 NeoForge)*** | Added **`capitals.decrees.externalWarrants`** for **MCA: Kingdoms `0.4.0+`**, updated **MCA Reborn `7.7.2`** compatibility, and added **Numismatic Overhaul `2.0.1+`** support. |
| **`0.9.0`** | Unified **1.20.1 Forge & 1.21.1 NeoForge** release at **Network Protocol `"24"`** (Schema `19` stays forward-compatible with additive NBT keys): added **Runecraft RPG** bridges (Iron's Spells mana drain, Curios/Cosmetic Armor/Sophisticated Storage external inventories, PlayerRevive, Locks Reforged `1.8.3`, Townstead `0.8.1`, Numismatic Overhaul `2.0.2+` denomination & stack support), Nether/End/underground village support, Fence single-trader concurrency locking, HUD/UI stacking & scrolling improvements, external warrants parity on NeoForge, and complete `2,036`-key `en_us`/`es_es`/`zh_cn` localization parity. |
| **`0.9.4`** | Preserves **World Schema `19`** & **Network Protocol `"24"`** across **1.20.1 Forge & 1.21.1 NeoForge**: commits recaptured escapees to one authoritative destination across active escorts, saved jail state, and custody ownership; validates safe `0.6 × 1.8` interior cell footing and door orientation; protects padlocked vanilla containers against hopper/pipe `IItemHandler` capability bypass; hardens custody/restraint/device/escrow lifecycle cleanup across deaths & dimension travel; deduplicates Epic Fight multi-hit swings and adds `releaseCombatUseState` on 1.20.1 Forge; improves scaled MCA villager crosshair targeting; and adds MCA Blueprint prison advisories on `/crime facility inspect` & `validate`. |
| **`0.9.5`–`0.9.6`** | Preserves **World Schema `19`** & **Network Protocol `"24"`**: fixes `NpcEscrowDelivery.tick` `ConcurrentModificationException` and bounds GUI text (`ScreenText`); queues per-cell temporary terrain restoration safely; checks spawn/claim protection before auto-building; fixes serious NPC crime scheduling & non-lethal caps; integrates **MCA: Mob Compatibility** (`MobCompatibilityBridge`); adds **MCA: Reputation** `enableCrimeIntegration = false` write-refusal local-standing fallback; and enforces padlocks on NeoForge cached block inventory handlers (`BlockItemCapabilityLockMixin`). |
| **`0.9.7`** | Upgrades **World Schema `20`** & **Network Protocol `"26"`** across Forge 1.20.1 & NeoForge 1.21.1: overhauls **permanent village jails** (deterministic resumable plot scan, structure-start + MCA settlement identity reconciliation, biome/modded templates including sky/cave/boardwalk/cherry/stilt styles, datapack `village_rules` & `jail_templates`, opt-in `/crime facility backfill` + `settlements` + `retry` + `autocommission`, scaled permanent-jail storage past 512 villages); completes **NPC kidnapping & family ransom** (safe inventory/trade screen capture, `head -> arms -> legs` escape, `/crime callhelp`, autonomous loyal funded MCA NPC family ransom via `VillagerPurse`, human `/crime declineransom` / `/crime payransom`); adds non-destructive `Resolution.DISMISSED`, `caseManagement` side-store (`CaseMetadata` public attribution tiers, per-scope sequential numbers, served/fined reopen credits, offline `PendingEntityReconcile`, audit trail), `/crime cases` admin suite & `/crime cases repair`, contextual **Village News v2** (`/crime news category`, `news.publicNameAnonymization`), `CaseRegistryScreen` (`K`, `/crime reports`), `cases.postSceneNpcGuardArrests`, `CrimeWorldSettings` reload invalidation, and `18` per-world game rules (`mcaCrimeCaseExpiryDays`). |
| **`0.9.8`** | Fixes stolen-goods `RECOVER` loop & premature frisk completion (`StolenGoodsTransfer` escrow, frisk release on close), `INTERVIEW` witness filing (`ReportService.fileFromInterview`), guard task validation & orphaned custody sweeps, physical `RESCUE` completion, lawful unarmed officer detention, dedicated `CASE_REGISTRY` throttles, and gold-bordered stolen slots + multi-line HUD wrapping. |
| **`1.0.0`** | Upgrades **Network Protocol `"27"`** (preserving **World Schema `20`**): introduces the default **`CINEMATIC`** UI/HUD theme (switchable live to `VANILLA` via `guiStyle`, 10 new client keys / `583` total keys, live entity portraits in `CrimeInteractionScreen` / `CaptiveActionScreen`), consolidated `crime_notifications` HUD toasts, expanded non-leaking `ActionMenuContext` + `REPORT`/`INVESTIGATE`/`ENFORCE` categories, `ConversationsClientBridge`, overhauled worn handcuffs/shackles, slim-arm 3D models & catenary links, keyboard accessibility (`LockpickScreen`/`CaseRegistryScreen`), spacious `11x11`/`9x9` permanent jail cells with interior floor roaming (`CellInteriorScanner`), and fixed bunk wall attachment & self-slot rehoming loops. |
| **`1.0.1`** | Upgrades **Network Protocol `"31"`** (preserving **World Schema `20`**): redesigns all **16 built-in permanent village jail templates** as distinct two-story regional civic buildings (`17×15` standard and `13×13` compact, pure `minecraft:`/`mcacrime:` blocks, real `mcacrime:wardens_desk`, 2-wide interior stairs, stacked cells + `one_cell_layers` archive conversion, separated operational vs. build/protection vs. public-landing bounds, incremental chunk-aware journal rollback); unifies permanent jail auto-commissioning controls (`[jail].villageWhitelist` / `villageBlacklist`, snapshot-scoped backfill, `/crime facility retry reevaluate`, default `integrated_villages:airship_village` construction denial, and 2-block-thick natural ground verification); adds **elite Netherite bounty guards**, `mcacrime:kill_bounty_guard`, nonlethal capture at `<= 25%` HP, a **5-minute live escort rescue window** (`BountyEscortStatusS2CPacket` HUD, solo struggle, monster distraction, masked & on-duty Town Guard rescue accountability); ships complete **Brazilian Portuguese (`pt_br`)** localization (`2,706` keys across 4 locales); expands capital sentencing options (`/crime capital show`); adds Warden's Desk prison management (keys, repairs, visits, petitions, refundable bail deposits, transfers, priority/drain/delete); fixes `McaReputationApi.isIntegrationEnabled` write probes; and canonicalizes config enums. |
| **`1.0.2`** | Preserves **World Schema `20`** & **Network Protocol `"31"`** (drop-in upgrade from `1.0.1`): hardens elite bounty hunter AI across MCA `refreshBrain`, chunk reloads, nighttime schedules, and barehanded hits while eliminating equipment-overflow drops; upgrades escort defense against Vindicators, ranged Pillagers, and multi-attacker ambushes with `Step.SLACK` tether pause, clean escort resumption, relog custody preservation (`ArrestService.reconcileOnLogin`), and bounded single-blow fatal-hit emergency breakout (`2,707` keys across 4 locales); fixes the NeoForge 1.21.1 blurry Warden's Desk (`PrisonScreen.renderBackground`) and GUI spacing/scrollbar polish; fixes `JailSiteValidator` superflat/deep-cave height pre-check and `GuardService` masked-case attribution leakage; closes Forge → NeoForge 1.21.1 combat/tether/locks/targeting parity gaps; and verifies compatibility with MCA Reborn `7.7.5+1.20.1` / `7.8.4+1.21.1` and Townstead `0.8.2`. |
| **`1.0.3`** | Upgrades **Network Protocol `"32"`** (preserving **World Schema `20`** with additive `"releaseOverride"` NBT on `PermanentJail`; existing saves load cleanly in Automatic mode without migration): adds **manual prison release points** per permanent prison via **Warden's Desk** (`Manage Prison → Overview` & `Cells`, world floor-block selection with live 3D standing preview, HUD banner, debounce confirmation, cancellation, and expiry) and equivalent **`/crime facility exit <id> show \| set here \| set <x> <y> <z> \| reset`** commands for operators and authorized local mayors; resolves live overrides at lawful player and MCA resident release with automatic safe fallback and retained override reporting; adds 70 localization keys (`2,777` total across `en_us`, `pt_br`, `es_es`, and `zh_cn`). |
| **`1.0.4`** | Upgrades **Network Protocol `"33"`** and preserves **World Schema `20`**; update clients and server together. The Docket counts sentences down live and explains a pause, custody recovery can no longer pause a sentence for good, closed cases no longer keep a sentence link, and `/crime cases repair apply` honours `scope=`. Older links stay in the world until an operator [repairs them](#clearing-old-sentence-links-crime-cases-repair). Adds 8 localization keys (`2,785` in each of the four locales). |
| **`1.0.5`** | Upgrades **Network Protocol `"34"`** and preserves **World Schema `20`** (no world migration needed; legacy retired slots reconcile in place on restore); update clients and server together. Fixes circular `slot.valid == false`, stale expired hold, retired `PRIMARY` priority, legacy/tight-exit scan, unloaded-shell, post-restore lock/review, and outer-ring retired mayor restoration defects across the Warden's Desk and `/crime facility` commands; replaces generic refusals with 60 structured localized reason + hint pairs naming exact cells, coordinates, conflicts, holds, and protection sources; adds color-coded cell-state breakdowns, hover tooltips, retired priority controls, and live multiplayer desk sync. Adds 139 localization keys (`2,924` in each of the four locales). |

---

## Safely Removing MCA: Crime or MCA: Reputation

### Removing MCA: Reputation (`mcareputation`) While Keeping MCA: Crime
Because `[integrations].mirrorReputationFallback` defaults to `true`, all reputation scores are mirrored into MCA: Crime's internal per-village store as they happen. Simply remove `mcareputation` and restart—village standing persists without resetting players to strangers.

### Removing MCA: Crime (`mcacrime`) From an Existing World
Before uninstalling the mod jar, perform this clean-out sequence while the server is running (level `3` OP):

1. **Free prisoners & clear restraints:**
   - Run `/crime release <player>` for every currently jailed player so respawn points (`bunkSetsRespawn`), inventory escrow, and world containment flags restore cleanly.
   - Run `/crime recovery restraints <target>` on any restrained/tethered players or villagers so transient speed/pose modifiers are stripped.
2. **Return pending escrow & resolve receipts:**
   - Check `/crime recovery escrow` and `/crime recovery receipts` so seized property lots and pending payouts are settled or returned (`resolve` / `export`).
3. **Clear criminal villager jobs (optional but tidy):**
   - Run `/crime job list` and `/crime job clear <villager>` on Thieves and Fences so villagers revert to their previous MCA professions before the `mcacrime:thief` / `mcacrime:fence` professions vanish.
4. **Stop server, back up, remove jar:** Custom `mcacrime:*` blocks/items (`safe`, `reinforced_stone`, `mask_station`, etc.) will disappear from chunks/inventories on the next load per standard Minecraft missing-registry behavior. Once safely removed and saved, you may optionally delete `world/data/mcacrime.dat` and `world/data/mcacrime_evidence.dat`.

---

## Operator Repair & Financial Reconciliation Workflows

### Repairing Stuck Player State (`/crime repair`)
If a crash, interrupted cross-mod call, or mod update leaves a player desynced (stuck escort speed, phantom custody timer, stranded property lot, or mismatched respawn override):
1. Preview without changing anything: **`/crime repair <player> inspect`**
2. Apply automatic repair: **`/crime repair <player>`**

### Clearing Old Sentence Links (`/crime cases repair`)
Worlds played before 1.0.4 can hold many closed cases that still name their old sentence. They are harmless leftovers, and upgrading does not remove them for you.

1. Stop the server, back up the whole world folder, then start it with 1.0.4.
2. Diagnose (level `2`): **`/crime cases repair diagnose "<village>"`**
3. Preview (level `3`): **`/crime cases repair apply stale_sentence_link scope=<village>`**
4. Run the printed command, which ends in `--confirm <token>`, within 60 seconds.
5. Diagnose again, and once more after the next restart. The category should no longer appear.

Leave out `scope=` and the village to cover the whole world. Findings marked manual are never changed. If you go back to 1.0.3, a repaired case still loads, but 1.0.3 no longer counts it as a prior served sentence when `jail.repeatSentenceTicks` is on.

### Resolving Stuck Payouts, Escrow & Quarantine (`/crime recovery`)
When a cross-mod economy payment (e.g., Numismatic Overhaul outage, full inventory, disconnected player) or serialized record fails cleanly into holding:

1. **List pending entries:**
   - `/crime recovery receipts [page]` — unresolved fine/bounty/bail payouts
   - `/crime recovery escrow [page]` — confiscated items held in property escrow
   - `/crime recovery quarantine [page]` — corrupt/legacy records set aside safely instead of crashing load
   - `/crime recovery audit [page]` — log of prior operator resolutions
2. **Inspect & obtain a revision token:**
   - Run `/crime recovery inspect <receipt-uuid>`. Copy the printed **Revision token** UUID.
3. **Record a verified resolution:**
   - Run `/crime recovery resolve <receipt-uuid> <revision-uuid> <decision> <note>`
   - **`delivered`**: You verified payment/compensation happened externally (closes receipt).
   - **`cancelled`**: Verified no transfer is owed (cannot cancel unreturned property lots).
   - **`retry`**: Verified nothing was delivered yet and re-queues a bounty/property remainder for delivery.
4. **Export diagnostics:** Run `/crime recovery export` to write complete JSON dumps for offline review.

## 1.0.1 law & permanent jail upgrade

Before COMMON correction, the legacy guard setting becomes an empty whitelist if false or the four murder charges if true. Explicit lists win. Review [presets and migration](LAW.md) before the next arrest. Existing sentences keep their kind.

Existing worlds, commissioned pre-1.0.1 single-story village jails, player-built prisons, active sentences, and open warrants remain completely intact—MCA: Crime **never** automatically demolishes, reconstructs, or overwrites an existing jail on upgrade.
- To inspect existing permanent registrations and legacy layouts, run `/crime facility migration` and `/crime facility jails all`.
- To replace an older jail non-destructively with a new two-story 1.0.1 building or custom prison, commission or register the replacement site, review it at the Warden's Desk (**Manage Prison → Current → Review**) or use `/crime facility priority <old-id> overflow` / `/crime facility drain <old-id> start` (and `/crime facility transfer <origin> <destination> batch` when moving active inmates), then retire the old registration once empty.
- After editing `[jail].villageWhitelist`, `[jail].villageBlacklist`, or `village_rules` datapacks, run `/crime facility retry reevaluate` to refresh cached `PENDING`, `FAILED`, and `EXCLUDED` settlement decisions without touching already `COMMISSIONED`, `ADOPTED`, or `DEMOLISHED` sites.
