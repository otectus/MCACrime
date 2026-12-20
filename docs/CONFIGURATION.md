# Configuration Reference

MCA: Crime splits configuration cleanly into server-authoritative common rules and client-side presentation preferences:

- **Common (Server / Authoritative):** `<instance>/config/mcacrime-common.toml` (`577` keys in `1.0.1` across Forge 1.20.1 and NeoForge 1.21.1; `612` total keys including `35` client keys). Controls detection, Karma, Heat, fines, jails, masks, restraints, locks, traps, serious NPC crime, village news, case management, and all mod integrations.
- **Client (Visual / HUD only):** `<instance>/config/mcacrime-client.toml` (`35` keys, including `guiStyle = "CINEMATIC"` and `crime_notifications` HUD settings). Controls UI theme/opacity/motion/sounds, HUD anchoring, colors, nameplate hiding on clients, particle density, and MCA button placement. Clients can never override server enforcement or legal outcomes. Both `COMMON` and `CLIENT` configs canonicalize enum values on load/reload (`1.0.1+`).

Because `mcacrime-common.toml` is registered as `ModConfig.Type.COMMON` (not `SERVER`), Forge and NeoForge do **not** copy it from `defaultconfigs/` on world creation—place your curated `mcacrime-common.toml` directly in `<instance>/config/mcacrime-common.toml` for modpacks and servers.

---

## Live Reloading & Persistence

- The loader watches the COMMON file. Check `/crime capital show` after saving. Restart if the change was missed. Use `/crime reload` (level 3) or `/reload` for datapacks. World gamerules apply to this save. See [law settings and examples](LAW.md).
- **Per-world Game Rules precedence:** When `/gamerule mcaCrimeUseWorldRules` is **`true`**, the existing rules below and the [five law overrides](LAW.md) override the matching entries in `mcacrime-common.toml` for that save only! Run `/crime rules status` to see which source (`config` vs `world`) is active.
- **World-state policies:** Permanent jail provisioning (`LEGACY_TEMPORARY`, `PREFER_PERMANENT`, `PERMANENT_ONLY`) and auto-commissioning live in SavedData (`CrimeWorldData`), controlled via `/crime facility policy` and `/crime facility autocommission`, not TOML.

---

## Restraint Presets (`restraints.preset`)

Changing `[restraints].preset` between `CUFFED_PARITY` and `BALANCED_VILLAGE` writes the five keys below once and stamps `[restraints].appliedPreset` so manual tweaks made afterward stay intact until you pick a different preset:

| Key Written | `CUFFED_PARITY` *(preset switch)* | Shipped Fresh Install Default | `BALANCED_VILLAGE` |
|---|---|---|---|
| `restraints.application.channelTicks` | `0` *(instant)* | `0` | `60` *(3s channel)* |
| `restraints.application.requireLineOfSight` | `true` | `true` | `true` |
| `restraints.application.vulnerabilityGates` | `[]` *(none)* | `[]` | `["low_health", "sleeping", "unconscious", "surrendered", "detained"]` |
| `kidnapping.enableKidnappingPlayer` | `true` | `true` | `false` |
| `lockpicking.destructiveOutcome` | `true` | **`false`** *(safe non-destructive default)* | `false` |

---

## Per-World Game Rules (`/gamerule` & `/crime rules`)

Set `mcaCrimeUseWorldRules = true` (or run `/crime rules import` as level `2+`) to manage these `24` registered game rules (`mcaCrimeUseWorldRules` master toggle + `18` justice rules + [5 capital rules](LAW.md)) per save independently of global server TOML files:

| Game Rule | Type / Range | Default | Corresponding Config Key |
|---|---|---|---|
| `mcaCrimeUseWorldRules` | Boolean | `false` | Master switch enabling per-world overrides |
| `mcaCrimeDetection` | Boolean | `true` | `detection.enableCrimeDetection` |
| `mcaCrimeObservations` | Boolean | `true` | `detection.observations.enableObservations` |
| `mcaCrimeThieves` | Boolean | `true` | `criminalJobs.enableThieves` |
| `mcaCrimeNpcMugging` | Boolean | `true` | `criminalJobs.thief.enableNpcMugging` |
| `mcaCrimeSeriousNpcCrime` | Boolean | `false` | `npccrime.enableNpcCrime` |
| `mcaCrimePvpCrime` | Boolean | `false` | `enforcement.pvpCountsAsCrime` |
| `mcaCrimeRequireWitnessForHeat` | Boolean | `true` | `heat.requireWitnessForHeat` |
| `mcaCrimePlayerReports` | Boolean | `true` | `villageJustice.enablePlayerReports` |
| `mcaCrimeThiefCombatPolicy` | Integer `0–2` | `2` (`ALL_THIEVES`) | `villageJustice.thiefCombatPolicy` |
| `mcaCrimeNews` | Boolean | `true` | `villageJustice.enableCrimeNews` |
| `mcaCrimeNewsIntervalDays` | Integer `1–30` | `1` | `villageJustice.crimeNewsIntervalDays` |
| `mcaCrimeNewsMaxStories` | Integer `1–8` | `4` | `villageJustice.crimeNewsMaxStories` |
| `mcaCrimeThiefMugCooldownTicks` | Integer `0–240000` | `24000` | `criminalJobs.thief.mugCooldownTicks` |
| `mcaCrimePlayerMugProtectionTicks` | Integer `0–1728000` | `36000` | `criminalJobs.thief.playerMugProtectionTicks` |
| `mcaCrimeMaxMuggingsPerDay` | Integer `0–64` | `2` | `criminalJobs.thief.maxMuggingsPerDay` |
| `mcaCrimeThiefJailTicks` | Integer `200–240000` | `12000` | `criminalJobs.thief.thiefJailTicks` |
| `mcaCrimeThiefProtectHotbar` | Boolean | `true` | `criminalJobs.thief.protectHotbar` |
| `mcaCrimeCaseExpiryDays` | Integer `1–365` | `7` | `cases.investigationExpiryDays` |

---

## Complete Config Key Reference

Every section below lists keys verbatim as they appear in `mcacrime-common.toml` (`COMMON`) and `mcacrime-client.toml` (`CLIENT`). Keys deprecated/inert in current code are explicitly marked so legacy files still load cleanly.


### `COMMON` — `[villageJustice]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enablePlayerReports` | Boolean | Default: `true` | Players may report server-recorded robbery evidence to nearby guards. |
| `enableCrimeNews` | Boolean | Default: `true` | Deliver relevant factual village news through MCA mail; MCA mailing and personal preference still apply. |
| `crimeNewsIntervalDays` | Integer | Default: `1` (Range: `1` .. `30`) | Monotonic Minecraft days between nonempty combined editions. |
| `crimeNewsMaxStories` | Integer | Default: `4` (Range: `1` .. `8`) | Stories per edition, also bounded by four pages and 3,600 serialized text characters. |
| `thiefDefenseGraceTicks` | Integer | Default: `1200` (Range: `0` .. `240000`) | How long, in ticks, being held up by a thief keeps justifying the victim's force after the mugging ends -- a mugger running off with the purse is still the aggressor to the player chasing them. Also the window in which, under EVIDENCE_REQUIRED, a robbery the player witnessed counts as evidence. 0 ends it with the mugging. Custody ends eligibility immediately. |
| `thiefCombatPolicy` | Enum | Default: `ALL_THIEVES` | Combat blame policy. All-Thieves includes free Thieves after serving a sentence; children, guards, unresolved roles and restrained prisoners remain protected. It creates neither report evidence nor rewards. Under every policy the victim of a mugging may fight the mugger off, from the moment it starts and for `thiefDefenseGraceTicks` after it ends; under `NORMAL_LAW` killing the mugger is still charged, as excessive defensive force (0.7.7). |

### `COMMON` — `[bands]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `karmaBlueThreshold` | Integer | Default: `100` (Range: `-1_000_000` .. `1_000_000`) | Karma at or above this is the Blue (lawful) band. Must be > redThreshold. |
| `karmaRedThreshold` | Integer | Default: `-100` (Range: `-1_000_000` .. `1_000_000`) | Karma at or below this is the Red (outlaw) band. Must be < blueThreshold. |
| `wantedHeatThreshold` | Integer | Default: `50` (Range: `0` .. `1_000_000`) | Heat at or above this makes a player Wanted. Nearby available guards and archers pursue and challenge them even without a crime report, including Heat set by commands. |

### `COMMON` — `[karma]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `karmaMin` | Integer | Default: `-1_000_000` (Range: `-1_000_000_000` .. `0`) | Lower clamp on Karma. |
| `karmaMax` | Integer | Default: `1_000_000` (Range: `0` .. `1_000_000_000`) | Upper clamp on Karma. |
| `karmaDecayPerDay` | Integer | Default: `1` (Range: `0` .. `1_000_000`) | Karma normalised toward 0 by this much per online MC day (24000 ticks). |
| `unwitnessedKarmaFactor` | Double | Default: `1.0` (Range: `0.0` .. `1.0`) | Fraction of Karma penalty applied for unwitnessed crime (1.0 = full). |

### `COMMON` — `[karma.rewardWeights]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `tradeKarma` | Integer | Default: `1` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |
| `giftKarma` | Integer | Default: `1` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |
| `questCompleteKarma` | Integer | Default: `5` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |
| `defendVillageKarma` | Integer | Default: `5` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |
| `protectVillagerKarma` | Integer | Default: `10` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |
| `failQuestKarma` | Integer | Default: `-2` (Range: `-1000` .. `1000`) | Reserved. Existing values are accepted for config compatibility. |

### `COMMON` — `[heat]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `heatMax` | Integer | Default: `1_000_000` (Range: `0` .. `1_000_000_000`) | Upper clamp on Heat. |
| `heatDecayPerMinute` | Integer | Default: `1` (Range: `0` .. `1_000_000`) | Heat bled off by this much per online minute (1200 ticks). |
| `requireWitnessForHeat` | Boolean | Default: `true` | If true, only witnessed crimes generate Heat (spec §3.5). |

### `COMMON` — `[mask]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `maskEnabled` | Boolean | Default: `true` | Master switch for masks. Off leaves them as ordinary wearables with no legal effect. |
| `maskSuppressesHeat` | Boolean | Default: `true` | Crimes committed while masked apply 0 Heat. Karma still applies immediately: what a player did is not in question, only whether anybody can say who did it. |
| `maskDefersHeat` | Boolean | Default: `true` | Suppressed Heat is parked against the player and lands all at once if a witness sees the mask come off (or at jail intake). Off voids it instead. |
| `maskHidesIdentityFromWitnesses` | Boolean | Default: `true` | Masked crimes write no identity-attributed villager observation or victim memory, and no responder files one on the spot. Only that attribution is hidden: the victim and any bystanders still react in real time to the figure in front of them. |
| `maskedPursuitTicks` | Integer | Default: `1200` (Range: `0` .. `432_000`) | How long a responder who witnessed a masked crime keeps hunting the figure they saw, in online ticks. 0 disables masked pursuit entirely. |
| `maskedOffenderLethalForce` | Boolean | Default: `false` | Whether masked pursuit on its own authorises lethal force, or only subdual. |
| `maskSuppressesRedBandTargeting` | Boolean | Default: `false` | While masked, the Red-band legal-target term does not apply. Closes the hole where a masked offender's Karma turns them Red and makes them a lawful target anyway. Being Wanted is never suppressed this way. |
| `guardsChallengeMaskWearers` | Boolean | Default: `false` | Guards challenge anyone they see wearing a mask, with no crime behind it. A challenge only: the guard walks over and asks, and it never authorises force on its own. |
| `maskedHeatExpiryTicks` | Integer | Default: `0` (Range: `0` .. `1_000_000_000`) | Deferred Heat older than this many online ticks is dropped. 0 means it never lapses. |
| `maskRemovalWitnessRadius` | Double | Default: `12.0` (Range: `0.0` .. `64.0`) | Block radius of the witness scan run when a mask comes off. 0 means an unmask is never seen, which leaves deferred Heat parked indefinitely. |
| `maskDurabilityEnabled` | Boolean | Default: `true` | Off makes masks take no damage from wear. |

### `COMMON` — `[maskStation]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableMaskStationCrafting` | Boolean | Default: `true` | Master switch for station crafting. Off closes any open station menu at the next tick and hands the inputs back; the block, its recipes and its worksite claim are untouched. |
| `enableMaskRestyling` | Boolean | Default: `true` | Whether a mask can be remade as another style of the same family. Off hides every restyle recipe from the catalogue; ordinary crafting is unaffected. |

### `COMMON` — `[sandBottle]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableSandBottles` | Boolean | Default: `true` | Master switch. Off stops new throws immediately; a bottle already in flight stops applying anything and discards itself, ammunition already spent is not refunded, and an effect already running finishes normally. |
| `sandCooldownTicks` | Integer | Default: `80` (Range: `0` .. `1200`) | Ticks between throws, shared across every Sand Bottle stack and both hands. |
| `sandDirectDurationTicks` | Integer | Default: `80` (Range: `1` .. `200`) | How long a directly struck target is blinded, in ticks. |
| `sandSplashDurationTicks` | Integer | Default: `40` (Range: `0` .. `200`) | The most a splash victim at the centre of the burst is blinded for, falling off linearly to nothing at the rim. Should not exceed sandDirectDurationTicks. |
| `sandRadius` | Double | Default: `2.0` (Range: `0.0` .. `4.0`) | Splash radius in blocks. 0 leaves only the directly struck target. |
| `sandRecoveryTicks` | Integer | Default: `60` (Range: `1` .. `1200`) | After the effect ends or is cured, how long sand cannot take hold on that target again -- from any thrower, which is what stops two players alternating bottles. |
| `sandAffectsPlayers` | Boolean | Default: `false` | Whether sand can blind other players. The server's own PvP setting and team friendly-fire rules are still obeyed when this is on; catching yourself in your own splash is never PvP and always possible. |

### `COMMON` — `[detection]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableCrimeDetection` | Boolean | Default: `true` | Master switch for crime detection (harm/kill of protected NPCs). |
| `witnessRadius` | Integer | Default: `12` (Range: `1` .. `64`) | Block radius in which an MCA villager/guard with line of sight witnesses a crime. |
| `communitySearchRadius` | Integer | Default: `64` (Range: `0` .. `256`) | How far beyond a village's border a victim with **no home village** is still charged to that village (0.7.5). A Guard Villagers guard bridged by MCA: Mob Compatibility has a hidden MCA stand-in with no residency; before this, a crime against it named no community and MCA: Reputation refused it as invalid. Uses the victim's own position, never the offender's. `0` restores the old home-village-only rule. |
| `harmCooldownTicks` | Integer | Default: `20` (Range: `0` .. `6000`) | Minimum ticks between counted harm crimes against the same victim by the same player, so a melee flurry is one crime rather than many. `0` counts every hit. |
| `maxStoredWitnesses` | Integer | Default: `8` (Range: `1` .. `64`) | How many witness identities a single crime record keeps. The nearest ones are kept and the true crowd size is still recorded, so a riot outside a busy village does not write an unbounded list into the save file. |

### `COMMON` — `[detection.observations]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableObservations` | Boolean | Default: `true` | Record identity-carrying observations. Off falls back to the count-only witness scan, which means no reports, no reaction triggers, and guards that only know what Heat says. |
| `hearingWitnessRadius` | Integer | Default: `16` (Range: `0` .. `64`) | DEPRECATED, no effect. Since 0.6.0 how far a crime carries is each crime type's own soundRadius (crime datapack), scaled by crimeAwareness.auditoryWitnessRadiusMultiplier. Kept only so an existing file still parses. |
| `reportRadius` | Integer | Default: `24` (Range: `1` .. `128`) | How far a witness will search for a guard or authority to report to. |
| `observationStatuteTicks` | Integer | Default: `168_000` (Range: `1200` .. `10_000_000`) | How long an undelivered observation stays reportable. Past this it is marked expired rather than deleted -- 'they saw it and never told anyone in time' is a different fact from 'nobody saw it', and dialogue needs the difference. |
| `reportConfidenceThreshold` | Double | Default: `0.6` (Range: `0.0` .. `1.0`) | Report confidence at or above which an arrest is justified. Below it a guard investigates instead, which is what a heard-but-unseen crime should produce. |

### `COMMON` — `[detection.minorHarm]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableMinorHarmForgiveness` | Boolean | Default: `true` | Forgive one minor hit per attacker and victim per window. |
| `minorHarmMaxDamage` | Double | Default: `2.0` (Range: `0.0` .. `10.0`) | Largest final damage (after armour and every other modifier) that can be forgiven. 2.0 is one heart, which covers an unarmed punch. 0 forgives nothing. |
| `minorHarmWindowTicks` | Integer | Default: `6000` (Range: `200` .. `72000`) | How long one forgiven hit protects nobody from the next. Any further hit by the same attacker on the same victim inside this window is charged as normal. Must not be shorter than detection.harmCooldownTicks. |
| `minorHarmMaxVictimsPerWindow` | Integer | Default: `3` (Range: `1` .. `16`) | How many different victims one attacker can be forgiven for inside the window, so walking down a street tapping everybody is still assault. |

### `COMMON` — `[reactions]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableVillagerReactions` | Boolean | Default: `true` | Master switch for the reaction state machine. |
| `reactionTickIntervalTicks` | Integer | Default: `5` (Range: `1` .. `100`) | Ticks between state evaluations for an active reaction. |
| `reactionNavigationIntervalTicks` | Integer | Default: `10` (Range: `1` .. `200`) | Ticks between path reissues. Reissuing every tick fights MCA's own sensors and produces visible jitter, so navigation is deliberately slower than state evaluation. |
| `maxActiveReactions` | Integer | Default: `64` (Range: `1` .. `512`) | Hard ceiling on simultaneously reacting villagers. Past it, new reactions are refused rather than queued: a village-wide panic must not become unbounded tick work. |
| `reactionThreatenedTicks` | Integer | Default: `60` (Range: `0` .. `12000`) | How long a villager faces the actor deciding what to do. |
| `reactionFleeTicks` | Integer | Default: `200` (Range: `0` .. `12000`) | How long a flight lasts before it becomes hiding. |
| `reactionSeekHelpTicks` | Integer | Default: `400` (Range: `0` .. `24000`) | How long a witness spends trying to reach a guard before giving up and running instead. The observation stays pending either way. |
| `reactionHideTicks` | Integer | Default: `600` (Range: `0` .. `24000`) | How long a villager stays hidden before recovering. |
| `reactionRecoveryTicks` | Integer | Default: `1200` (Range: `0` .. `72000`) | How long they keep refusing or altering interaction with the offender afterwards. Memory outlives this; only the behaviour stops. |
| `safeDestinationSamples` | Integer | Default: `8` (Range: `1` .. `32`) | How many candidate destinations a fleeing villager scores. Bounded sampling, never an unbounded POI search on the server thread. |
| `civilianCrimeReactionSpeedMultiplier` | Double | Default: `0.65` (Range: `0.10` .. `1.00`) | Movement speed of an unarmed villager while this mod is steering them, as a fraction of normal. A frightened farmer who runs at trading speed reads as a bug. Applied as a transient attribute modifier and removed on every exit path, so it can never persist. |
| `freezeComplyingVictims` | Boolean | Default: `true` | Whether an unarmed villager holds still while a coercive action (a mugging, a capture) is actually running against them. It takes a live session naming that villager -- being near an armed player never freezes anybody. Off makes them run instead. |
| `armedVillagersCanResist` | Boolean | Default: `true` | Whether guards, archers, weapon-holders and tagged combatants fight back instead of complying. Off means even a guard can be mugged, which is a legitimate but very different game. |
| `complianceResistThreshold` | Double | Default: `0.6` (Range: `0.0` .. `1.0`) | Bravery at or above which an unthreatened villager fights rather than runs. |
| `complianceHelpThreshold` | Double | Default: `0.5` (Range: `0.0` .. `1.0`) | Score at or above which a villager goes and fetches a responder rather than running, when there is one to fetch. |

### `COMMON` — `[crimeAwareness]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableWitnessSystem` | Boolean | Default: `true` | See config group summary. |
| `visualWitnessRadiusMultiplier` | Double | Default: `1.0` (Range: `0.0` .. `2.0`) | See config group summary. |
| `auditoryWitnessRadiusMultiplier` | Double | Default: `1.0` (Range: `0.0` .. `2.0`) | See config group summary. |
| `enableWitnessGossip` | Boolean | Default: `true` | Allow a direct witness to inform one nearby relative after a delay. |

### `COMMON` — `[intimidation]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableDynamicCompliance` | Boolean | Default: `true` | See config group summary. |
| `enablePanic` | Boolean | Default: `true` | See config group summary. |
| `enableStalling` | Boolean | Default: `true` | See config group summary. |
| `enablePleading` | Boolean | Default: `true` | See config group summary. |
| `threatReevaluationTicks` | Integer | Default: `10` (Range: `5` .. `100`) | See config group summary. |
| `meleeThreatRange` | Double | Default: `6.0` (Range: `1.0` .. `12.0`) | See config group summary. |
| `rangedThreatRange` | Double | Default: `24.0` (Range: `4.0` .. `64.0`) | See config group summary. |

### `COMMON` — `[victimMemory]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableVictimMemory` | Boolean | Default: `true` | See config group summary. |
| `enableFamilyMemory` | Boolean | Default: `true` | See config group summary. |
| `enableRestitution` | Boolean | Default: `true` | See config group summary. |
| `enableApologies` | Boolean | Default: `true` | See config group summary. |
| `memoryDecayMultiplier` | Double | Default: `1.0` (Range: `0.0` .. `10.0`) | See config group summary. |
| `maximumMemoriesPerVillager` | Integer | Default: `24` (Range: `1` .. `64`) | See config group summary. |
| `apologyCooldownTicks` | Integer | Default: `24000` (Range: `1200` .. `168000`) | See config group summary. |
| `emptyHandApologyMode` | Enum | Default: `CONTEXTUAL_DIRECT` | How the empty-hand apology gesture behaves. CONTEXTUAL_DIRECT: right-clicking a villager you wronged while not sneaking, with an empty main hand and no weapon in the off hand, apologizes directly. MENU_ONLY: only the Crime menu, its keybind and the screen button offer the apology. Neither mode changes settling time, cooldowns or how much is repaired. |

### `COMMON` — `[dialogue]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableDialogue` | Boolean | Default: `true` | Data-driven villager lines. The server picks the line and the client renders the key, so lines localise and no text crosses the wire. |
| `dialogueCooldownTicks` | Integer | Default: `40` (Range: `0` .. `12000`) | Minimum ticks between spoken lines from one villager to one player. |
| `speechRadius` | Double | Default: `16.0` (Range: `4.0` .. `64.0`) | How far (blocks) a villager's spoken line carries. A player in another dimension or farther away than this hears nothing, so a villager whose chunk another player keeps loaded cannot speak to somebody across the map. Refusals obey it too. |
| `dialogueMessageFormat` | String | Default: `"%1$s: %2$s"` | How a spoken line is laid out in chat. `%1$s` is the villager's name, `%2$s` the line. A template missing either placeholder falls back to `%1$s: %2$s`. |
| `dialogueNameColor` | String | Default: `""` | Hex colour (`#RRGGBB`) for the villager's name in spoken lines, or empty for MCA's default plain white. An unparseable value leaves the name uncoloured. |
| `dialogueNameBold` | Boolean | Default: `false` | Whether the villager's name in spoken lines is bold (`false` matches MCA). |

### `COMMON` — `[antifarm]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `perVillagerDailyKarmaCap` | Integer | Default: `20` (Range: `0` .. `1_000_000`) | Reserved. Existing values are accepted for config compatibility. |
| `perVillageDailyKarmaCap` | Integer | Default: `50` (Range: `0` .. `1_000_000`) | Reserved. Existing values are accepted for config compatibility. |
| `perPlayerDailyKarmaCap` | Integer | Default: `100` (Range: `0` .. `1_000_000`) | Reserved. Existing values are accepted for config compatibility. |
| `diminishingReturnsFactor` | Double | Default: `0.5` (Range: `0.0` .. `1.0`) | Reserved. Existing values are accepted for config compatibility. |

### `COMMON` — `[enforcement]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `pvpCountsAsCrime` | Boolean | Default: `false` | Whether harming another player is recorded as a crime. On, it produces `mcacrime:assault_player` and `mcacrime:murder_player` — their own crime types, not the villager ones. Force against a legal target is still lawful, so attacking a Wanted player is never itself an offence. |
| `raidGrace` | Boolean | Default: `true` | Forgive one nonlethal indirect explosion against a protected non-player, non-responder per combat encounter during an active raid. Direct/repeated attacks and killing remain crimes. |
| `redIsLegalTarget` | Boolean | Default: `false` | Whether being an Outlaw (Red band) is grounds for the law itself: guards pursue a Red player with no Wanted status, and force against them is lawful. Whether another player may fight one without a charge is outlawCombatLegal's question, not this one. |
| `allowKillingRed` | Boolean | Default: `false` | Whether **lethal** force is lawful against a player who is a legal target only because `redIsLegalTarget` makes Red one. Separate from `redIsLegalTarget` on purpose: a server can let the law subdue an outlaw without letting it execute one. Wanted status, an escape, or actively holding a captive each justify lethal force regardless of this setting. With `outlawCombatLegal` on, a private killing of an outlaw is uncharged whatever this says. |
| `outlawCombatLegal` | Boolean | Default: `true` | Attacking or killing an outlaw is never a crime: a Red-band player, or an adult MCA Outlaw villager who is not restrained or held. No Wanted status or bounty is needed, and no charge, Heat, Karma, memory, heart loss or guard response follows the fight. A player victim is only ever a crime with pvpCountsAsCrime on. This does not make guards hunt Red players (redIsLegalTarget) and never makes anybody bounty-eligible (bounty.redBandEligible). maskSuppressesRedBandTargeting hides a masked Red player from it too. Off restores redIsLegalTarget and allowKillingRed as the only Red-band rules. |
| `globalCrimePropagation` | Boolean | Default: `false` | If true, a crime in one village sours every village. |
| `guardAggroRadius` | Double | Default: `16.0` (Range: `1.0` .. `128.0`) | How far (blocks) a guard is made to pursue a Legal-Target player. |
| `guardScanIntervalTicks` | Integer | Default: `10` (Range: `1` .. `200`) | Server ticks between guard-pursuit scans (also the re-apply cadence). |
| `enableVillagerFlee` | Boolean | Default: `true` | Make villagers flee Red players. |
| `villagerFleeRadius` | Double | Default: `10.0` (Range: `1.0` .. `64.0`) | How close (blocks) a Red player must be for villagers to flee. |
| `enableGuardChallenge` | Boolean | Default: `true` | Guards and archers challenge Wanted players or reported suspects before attacking. They state the reason and open a window to surrender, pay, or refuse. Off returns guards to attacking a Wanted player on sight, which is the behaviour this replaces. |
| `guardChallengeWindowTicks` | Integer | Default: `300` (Range: `300` .. `12000`) | At least **15 seconds** to answer from the first displayed menu frame. Delivery acknowledgment has a bounded five-second allowance. Reopening/requoting does not restart the timer. No answer is a refusal. Older shorter settings are raised to 300. |
| `guardChallengeRadius` | Double | Default: `6.0` (Range: `1.0` .. `32.0`) | How close a guard must be to issue or keep a challenge. |
| `resistingArrestTicks` | Integer | Default: `2400` (Range: `20` .. `1_728_000`) | How long refusing a guard's challenge keeps you a lawful target, in online ticks. This is what makes refusal a decision rather than a message: for the duration, guards may use force whether or not your Heat would otherwise justify it. |

### `COMMON` — `[enforcement.guards]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `manageGuardPopulation` | Boolean | Default: `false` | Master switch. Read the note below before turning it on: MCA already does this, at a higher fraction. |
| `guardPopulationRatio` | Double | Default: `0.10` (Range: `0.0` .. `1.0`) | Fraction of a village's eligible villagers that should be guards. 0.10 = 10%. The target is ceil(population x ratio), floored at guardPopulationMinimum, so 10 villagers ask for 1 guard, 20 ask for 2, and 50 ask for 5. |
| `guardPopulationMinimum` | Integer | Default: `1` (Range: `0` .. `64`) | Fewest guards a village with any population at all should have. An empty village is still left alone -- the minimum is a floor, not a way to conjure a guard from nobody. |
| `guardPopulationMaxPerPass` | Integer | Default: `1` (Range: `1` .. `16`) | How many villagers may be converted in a single pass. Kept at one so a village grows its guard force gradually rather than a third of the population changing clothes at once. |
| `guardPopulationScanIntervalTicks` | Integer | Default: `1200` (Range: `200` .. `72_000`) | Game ticks between population passes. One village in one dimension is examined per pass, and only dimensions with players in them are considered at all. |
| `guardPopulationCooldownTicks` | Integer | Default: `6000` (Range: `1200` .. `1_728_000`) | Game ticks before the same village is examined again. Should be comfortably longer than the scan interval, and `/crime validate` says so if it is not. |
| `guardThiefResponseRadius` | Double | Default: `16.0` (Range: `4.0` .. `64.0`) | How far a guard will notice a mugging in progress. Line of sight is required as well, so this is the range at which a guard who can already see the threat reacts to it -- not a radius within which guards become psychic. Keep it no larger than guardAggroRadius: the chase that follows ends as soon as the thief is further away than that, so a guard who notices from beyond it gives up on the next tick. |
| `guardThiefPursuitTimeoutTicks` | Integer | Default: `600` (Range: `40` .. `24_000`) | How long a guard chases a thief before giving up. The chase also ends when the thief gets further away than guardAggroRadius. |
| `guardsUseForceOnArmedThieves` | Boolean | Default: `true` | An armed thief is fought rather than merely chased. Off makes every arrest a non-lethal capture, which is safer for the thief and slower for the guard. |
| `returnStolenGoodsOnArrest` | Boolean | Default: `true` | A guard hands back what the thief took, to any victim standing nearby. Off leaves killing the prisoner as the only way to recover property, which is exactly the incentive this exists to remove. |
| `stolenGoodsReturnRadius` | Double | Default: `16.0` (Range: `1.0` .. `64.0`) | How close a victim must be to the arrest to be handed their property back. Owners further away keep their claim: the ledger entry is untouched. |
| `npcEscortOrphanTicks` | Integer | Default: `1200` (Range: `100` .. `24_000`) | How long a restrained thief waits for a replacement escort after its guard dies or wanders off, before being jailed where it stands. This is the backstop against a cuffed villager standing in a field forever. |

### `COMMON` — `[kidnapping]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableKidnappingNpc` | Boolean | Default: `true` | Whether villagers can be taken captive. |
| `enableKidnappingPlayer` | Boolean | Default: `true` | Whether players can. |
| `npcCaptiveVirtualizeWhenUnloaded` | Boolean | Default: `true` | If true, an NPC captive in an unloaded chunk is virtually contained instead of force-loading the chunk. |
| `maxUnlawfulCaptivesPerCaptor` | Integer | Default: `1` (Range: `1` .. `16`) | Maximum simultaneous unlawful captives owned by one captor. |
| `captorDisconnectGraceTicks` | Integer | Default: `1200` (Range: `0` .. `72000`) | Player captive release grace after their captor disconnects. |
| `enableRescue` | Boolean | Default: `true` | Let a third party free somebody else's captive. This is the counterplay to kidnapping: with it off, only the captor or the captive can ever end a captivity. |
| `rescueChannelTicks` | Integer | Default: `40` (Range: `0` .. `6000`) | Channel duration to cut or unlock another player's captive free. |

### `COMMON` — `[restraints]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `preset` | Enum | Default: `CUFFED_PARITY` | Which tuning this server wants for the physical restraint system. See *The two presets* below. A preset is never imposed silently. |
| `appliedPreset` | String | Default: `"CUFFED_PARITY"` | The preset this config was last written from. Managed automatically, so a preset is applied once rather than overwriting an operator's own edits at every load. |
| `maxConcurrentSessions` | Integer | Default: `64` (Range: `1` .. `4096`) | How many restraint, lockpicking and frisking sessions the server will run at once. A refusal, never an eviction: at the cap a new session is declined rather than cancelling somebody else's work, because evicting would make a busy server a way to interrupt other players. |
| `sessionTimeoutTicks` | Integer | Default: `200` (Range: `20` .. `24000`) | How long a session may go without input before the server drops it. Sessions are never saved, so this only bounds a session whose owner walked away in the same sitting. |

### `COMMON` — `[restraints.definitions]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `durabilityHandcuffs` | Integer | Default: `40` (Range: `1` .. `4096`) | Struggle work a pair of handcuffs withstands, in accepted struggle inputs. This is the restraint's durability, not the item's: it lives on the worn instance, so two prisoners never share one counter. |
| `durabilityShackles` | Integer | Default: `15` (Range: `1` .. `4096`) | Work shackles withstand. |
| `durabilityDuckTapeArms` | Integer | Default: `5` (Range: `1` .. `4096`) | Arm and leg tape are configured independently. The source reads its arm setting for both, which makes the leg key look configurable and do nothing. |
| `durabilityDuckTapeLegs` | Integer | Default: `5` (Range: `1` .. `4096`) | Work leg tape withstands; configured independently of the arm value. |
| `durabilityDuckTapeHead` | Integer | Default: `5` (Range: `1` .. `4096`) | Work head tape withstands. |
| `durabilityBundleHood` | Integer | Default: `5` (Range: `1` .. `4096`) | Work a bundle hood withstands. |
| `headTapeMufflesTextChat` | Boolean | Default: `false` | Whether a gag (head tape) also muffles typed chat: the message is still sent, but its words arrive as 'mmph'. Off by default: a gag is about voice, and taking away a player's ability to say 'let me out' is a moderation problem, not a mechanic. Turn it on only with a server that wants it. |

### `COMMON` — `[restraints.application]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `allowSelfApplication` | Boolean | Default: `true` | Whether a subject may put a restraint on themselves. A self-applied restraint is never a kidnapping and files no case. |
| `channelTicks` | Integer | Default: `0` (Range: `0` .. `6000`) | How long applying a restraint to somebody else takes, in ticks. 0 applies instantly, which is the shipped parity behaviour and the replacement for the retired kidnapping.captureChannelTicks. The BALANCED_VILLAGE preset sets 60 instead. |
| `maxRangeBlocks` | Double | Default: `4.0` (Range: `0.5` .. `64.0`) | How far away a subject may be when a restraint is applied. |
| `requireLineOfSight` | Boolean | Default: `true` | Whether application needs line of sight to the subject. |
| `lowHealthFraction` | Double | Default: `0.35` (Range: `0.0` .. `1.0`) | What counts as "low health" for the `low_health` gate, as a fraction of maximum health. Only consulted when that gate is listed below. |
| `vulnerabilityGates` | List | Default: `[]` | Conditions a subject must meet before a restraint can be applied to them. Empty is the parity preset: the source gates nothing. Known gates: low_health, sleeping, unconscious, already_restrained, surrendered, detained. |

### `COMMON` — `[restraints.escape]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `minWorkIntervalTicks` | Integer | Default: `4` (Range: `1` .. `200`) | Minimum ticks between two accepted struggle inputs. The floor a hold-to-struggle accessibility binding hits, so an auto-clicker gains nothing over a human. |
| `maxInputsPerSecond` | Integer | Default: `5` (Range: `1` .. `100`) | Per-player ceiling on struggle packets the server will consider in one second. Counts refused inputs too, so a client that spams the key costs the server a bounded amount of work. Keep it at or below 20 / escapeMinWorkIntervalTicks, since anything above that can never be reached. |
| `returnsWornItem` | Boolean | Default: `true` | Whether removing a restraint gives its item back. System-issued gear returns nothing whatever this says. |
| `dropItemWhenBroken` | Boolean | Default: `false` | Whether a restraint that was struggled to pieces still drops its item. Off: gear that somebody broke out of is broken, and dropping it would make struggling free the cheapest way to keep a spare pair of cuffs. |

### `COMMON` — `[locks]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `maxKeysPerRing` | Integer | Default: `16` (Range: `1` .. `64`) | How many keys one key ring holds. Lowering this never erases keys from a ring that is already fuller than the new limit -- it only refuses further additions until the ring is back within it. |
| `foreignLockPolicy` | String | Default: `"REFUSE"` | What to do when another lock mod already owns the target: REFUSE or IGNORE. REFUSE is the default and declines to be the second lock on one block. Two independent access checks on one chest is how a player gets locked out of their own container by whichever mod answered last. |
| `tamperingLaw` | Boolean | Default: `true` | Whether picking somebody else's lock without authority is the `mcacrime:lock_tampering` crime (0.8.0). One incident per picking session, judged once when it ends: real progress on a lock that held is an attempt, an opened lock a bypass, a broken one a breach — the stage of one act, never a second charge. Authorised: the lock's owner, anybody carrying a key or ring entry that opens it, an on-duty guard whose task names it, a captive escaping unlawful custody, and (for a Locks Reforged lock) anybody a property policy on the protected block lets take from it. A prisoner breaking out is charged once by the jailbreak rules, not here. Off makes picking a purely physical act again. |
| `wildernessTamperingIsCrime` | Boolean | Default: `false` | Whether a lock with no owner outside every village is still protected. Off (default): a wilderness or dungeon lock with no legal owner is no village's offence. |
| `villageOwnsUnownedLocks` | Boolean | Default: `true` | Whether a lock with no recorded owner inside a village belongs to that village for the purposes of tampering. On (default): picking it is tampering with village property. |
| `lockAutomationPolicy` | String | Default: `"BLOCK_ALL"` | What automation may do to a locked container: BLOCK_ALL, ALLOW_INSERT or ALLOW_ALL. Hoppers, hopper minecarts, droppers and any pipe mod holding an IItemHandler are all covered. Checked on every single operation, so a handler fetched while the safe was open stops working the moment it is locked. |
| `protectLockedBlocksFromBreaking` | Boolean | Default: `true` | Whether a locked block resists being broken by hand. Off makes every lock a formality: the chest opens with a pickaxe instead of a key. |
| `protectLockedBlocksFromExplosions` | Boolean | Default: `true` | Whether a locked block survives explosions. Off restores the obvious TNT route in. |
| `protectLockedBlocksFromPistons` | Boolean | Default: `true` | Whether a locked block refuses to be pushed or pulled. Off allows a piston to move a locked container away from its lock, which is the oldest protection bypass there is. |
| `allowPadlockReinforcement` | Boolean | Default: `true` | Whether a padlock can be reinforced with an item from `mcacrime:can_reinforce_padlock`. Reinforcement only makes a lock harder to pick; it is never impossible. |

### `COMMON` — `[lockpicking]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Master switch. Off leaves keys as the only way through a lock. |
| `drainPerTickDivisor` | Integer | Default: `200` (Range: `20` .. `4000`) | The divisor in the per-tick meter drain. Larger is slower and therefore easier. |
| `minAttemptIntervalTicks` | Integer | Default: `2` (Range: `1` .. `100`) | Minimum ticks between two accepted alignment attempts; an automated client cannot beat this floor. |
| `windowBelowDegrees` | Double | Default: `10.0` (Range: `0.5` .. `180.0`) | How far below the phase target an alignment still counts. The source's window is asymmetric -- ten degrees below, five above -- and both halves are configurable here as the accessibility setting the specification asks for. |
| `windowAboveDegrees` | Double | Default: `5.0` (Range: `0.5` .. `180.0`) | How far above it counts. The window is deliberately asymmetric, and both halves are configurable as an accessibility setting. |
| `maxRangeBlocks` | Double | Default: `5.0` (Range: `1.0` .. `32.0`) | How far a picker may drift from what they are picking before the session ends. |
| `destructiveOutcome` | Boolean | Default: `false` | What a successful pick does to a door or a safe. False unlocks it, which is the default. True reproduces the source outcome and destroys the block -- a safe moves its contents out exactly once before it goes. Padlocks and restraints are unaffected: picking those always removes the lock and leaves the block or the prisoner intact. This is the one key the shipped defaults hold differently from the CUFFED_PARITY preset (restraints.preset): destroying a player's safe is not an outcome anybody should arrive at by accident, so it is off until an operator asks for parity. |

### `COMMON` — `[prison]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `safeSlots` | Integer | Default: `36` (Range: `9` .. `54`) | How many slots a safe holds, rounded down to a multiple of nine. Lowering it never destroys stored items: the surplus is kept and simply not shown until the size goes back up. |
| `reinforcedBreakingPolicy` | String | Default: `"PICKAXE_QUALIFIED"` | How reinforced blocks resist being taken apart. `PICKAXE_QUALIFIED`: ordinary blocks that need an iron pickaxe and a long time. `HARD_CONTAINMENT`: a subject in custody cannot break one at all; anybody else still can. Nothing here is unbreakable. |
| `reinforcedResistsExplosions` | Boolean | Default: `true` | Whether an explosion may remove a reinforced block. Configured separately from the breaking policy on purpose: a cell that a pickaxe opens in a minute and a bed does not open at all are two different decisions. |
| `reinforcedResistsPistons` | Boolean | Default: `true` | Whether a piston may push or pull a reinforced block. A wall a piston can walk away from is not a wall. |
| `reinforcedAuthorisedRemovalOnly` | Boolean | Default: `false` | Whether only an operator or a facility-authorised actor may break a reinforced block. Off by default: this is a survival building set, not a protection plugin. |

### `COMMON` — `[frisking]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `maxRangeBlocks` | Double | Default: `5.0` (Range: `1.0` .. `16.0`) | How far the searcher may get from the subject before the search ends. Re-checked every tick, not only when the menu opens. |
| `sessionTimeoutTicks` | Integer | Default: `1200` (Range: `20` .. `24000`) | How long a frisk session may stay open with no accepted transfer. |
| `transferIntervalTicks` | Integer | Default: `5` (Range: `0` .. `200`) | The minimum number of ticks between two accepted transfers in one session. The search delay is server-owned: a disabled button on a client is not enforcement. |
| `requiresArmRestraint` | Boolean | Default: `true` | Whether the subject's arms must be restrained before they can be searched. |
| `lawfulSeizureToEscrow` | Boolean | Default: `true` | Whether a lawful search's seizures are recorded in the property escrow so they come back when custody ends. Off makes a guard search an ordinary transfer into the searcher's own inventory, which is honest but forgets who owned what. |

### `COMMON` — `[compatibility]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `cuffedCoexistence` | String | Default: `"WARN"` | What to do when the Cuffed mod — the mod this release absorbs — is installed alongside. `WARN` logs one startup line and proceeds. `REFUSE` additionally stops MCA: Crime applying new restraints; removal, recovery and loading existing ones stay enabled, because a disabled mechanic must still let an operator get equipment off somebody. No Cuffed data is read, cleared or disabled either way. |
| `optionalAdaptersEnabled` | Boolean | Default: `true` | Master switch for every optional-mod adapter. Off leaves the mods installed and simply binds nothing: Silence drains no pool, foreign inventory slots are not searchable, and a downed player reads as an ordinary one. |
| `reportAdapterVersions` | Boolean | Default: `true` | Whether the startup log names each installed optional mod, its version and exactly what MCA: Crime does about it. On by default: 'unsupported' has to be visible rather than inferred from a feature quietly doing nothing. |

### `COMMON` — `[enchantments]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `allowed` | List | Default: `["imbue", "famine", "shroud", "exhaust", "silence"]` | Which of the five may be applied at all: imbue, famine, shroud, exhaust, silence. A name removed here stops being offered, stops being applicable and stops having any effect -- but an item already carrying it still loads and can still be removed, because disabling a mechanic must never make saved data undeserialisable. |
| `maxLevelImbue` | Integer | Default: `1` (Range: `1` .. `5`) | Maximum level of Imbue. Every level is clamped to this before any arithmetic reads it, which is the fix for the source's unbounded transfer percentage. |
| `maxLevelFamine` | Integer | Default: `1` (Range: `1` .. `5`) | Maximum level of Famine. |
| `maxLevelShroud` | Integer | Default: `1` (Range: `1` .. `5`) | Maximum level of Shroud. |
| `maxLevelExhaust` | Integer | Default: `1` (Range: `1` .. `5`) | Maximum level of Exhaust. |
| `maxLevelSilence` | Integer | Default: `1` (Range: `1` .. `5`) | Maximum level of Silence. |
| `effectDurationTicks` | Integer | Default: `100` (Range: `20` .. `1200`) | How long one applied Famine, Shroud or Exhaust instance lasts. Re-offered every second while the enchanted restraint is worn, so a shorter foreign instance of the same effect is never stomped and a longer one is never shortened. |
| `effectAmplifier` | Integer | Default: `1` (Range: `0` .. `4`) | The amplifier those instances carry. 1 is the source's own figure. |
| `manaDrainPerTick` | Double | Default: `0.005` (Range: `0.0` .. `1.0`) | Share of a Silenced subject's maximum spell pool drained per tick, per level. With no supported spell mod installed nothing drains and the startup log says so. |
| `imbueTransferPerLevel` | Double | Default: `0.2666` (Range: `0.0` .. `1.0`) | What share of the captor's damage each level of Imbue moves onto the prisoners they hold. The default is the source's own (level / 3) * 0.8 at level one. |
| `imbueMaxTransferFraction` | Double | Default: `0.8` (Range: `0.0` .. `1.0`) | The ceiling on that share whatever the level, so the captor always keeps some of what they were dealt and no configuration turns a prison into immortality. |
| `imbueMaxRecipients` | Integer | Default: `8` (Range: `1` .. `64`) | How many distinct prisoners may share one transfer. The budget does not grow with the number of recipients: more prisoners means a smaller share each, never more damage. |

### `COMMON` — `[transport]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `maxChainLength` | Double | Default: `5.0` (Range: `1.0` .. `64.0`) | How far a tethered subject may get before the tether starts pulling them back. |
| `overextensionLength` | Double | Default: `12.0` (Range: `1.0` .. `128.0`) | How far past the anchor a subject may be dragged before suspension damage starts. Must be greater than `maxChainLength`; `/crime validate` refuses any other ordering. |
| `guardTransportHarmless` | Boolean | Default: `true` | Whether a lawful escort's tether refuses to injure the prisoner it is walking. On by default: a guard taking somebody to a cell is not trying to kill them, and a prisoner who dies on the way to trial is a bug report, not a feature. |
| `suspensionDamagePerTick` | Double | Default: `2.0` (Range: `0.0` .. `20.0`) | Damage per tick past overextensionLength, through the mcacrime:hang damage type. Attributed to whoever or whatever holds the other end -- never to the victim. |
| `anchorOnlyWhenRestrained` | Boolean | Default: `false` | Whether a chain may only be attached to a subject who is already restrained. |
| `allowFenceAnchors` | Boolean | Default: `true` | Whether a chain may be tied to a fence. |
| `allowTripwireHookAnchors` | Boolean | Default: `true` | Whether a chain may be tied to a tripwire hook. |
| `maxTethersPerHolder` | Integer | Default: `8` (Range: `1` .. `64`) | How many subjects one holder may lead at once. A bound on a hostile client's right-clicking as much as on a hoarder's chain collection. |
| `forcedMountingEnabled` | Boolean | Default: `true` | Whether a holder may put the subject they are leading into a seat, a boat, a mount or a bunk. Off leaves every mount voluntary. |

### `COMMON` — `[detention]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `pilloryBreakoutTransitions` | Integer | Default: `100` (Range: `0` .. `10000`) | How many crouch transitions break a pillory open from the inside. `0` disables breaking out; stale-occupancy cleanup runs either way. |
| `guillotineEnabled` | Boolean | Default: `true` | Whether the guillotine may carry out an authorised execution at all. Off leaves the block placeable and usable as a restraint device that never takes a life. |
| `guillotineDropsHead` | Boolean | Default: `true` | Whether an executed player's head drops at the device. A non-player victim never fabricates a player head whatever this says. |
| `guillotineActivationDelayTicks` | Integer | Default: `5` (Range: `1` .. `200`) | Ticks between the blade being released and the blow landing. The fall is persisted so a reload neither repeats a blow nor freezes the blade, but the execution order is not: an unload or restart inside this delay cancels the order and the blade then harms nobody. |
| `bunkSetsRespawn` | Boolean | Default: `true` | Whether sleeping in a bunk sets the sleeper's respawn point. The previous point is restored on release only while this system still owns the override: a player who has since chosen a newer spawn keeps it. |
| `loadRadiusBlocks` | Double | Default: `4.0` (Range: `1.0` .. `8.0`) | How far a prisoner you are leading may be from a pillory, guillotine or gallows standing spot when you use its empty boards (0.8.0). A villager you lead walks the rest of the way; a player must be brought to the spot. |
| `loadTimeoutTicks` | Integer | Default: `100` (Range: `20` .. `1200`) | How long a led villager may take to walk onto a device's standing spot before loading is abandoned with a reason. Nothing is spent and no custody changes when it times out. |
| `allowUnlawfulDeviceUse` | Boolean | Default: `false` | Whether a player may deliberately work a guillotine or gallows on somebody with no lawful execution order (0.8.0 review H3). Off (default): the blade or trap harms nobody without an order, as before. On: a second, deliberate activation inside unlawfulConfirmTicks causes ordinary attributed harm, and whatever happens is charged like any other attack or killing. It is never an execution, never serves a sentence, and NPC guards never use it. |
| `unlawfulConfirmTicks` | Integer | Default: `60` (Range: `10` .. `400`) | How long the unlawful-use warning waits for the confirming second activation. |
| `gallowsEnabled` | Boolean | Default: `true` | Whether the gallows may carry out an authorised execution at all. Off leaves it placeable and usable as a detention device that never takes a life. |
| `gallowsWindupTicks` | Integer | Default: `40` (Range: `10` .. `400`) | Ticks between a gallows' lever being pulled and the trap opening: the visible warning in which a pardon, a rescue or a changed occupant cancels the act. |
| `snareEnabled` | Boolean | Default: `true` | Whether cord snares may be placed and armed. A snare is a capture device: it applies the cord it was loaded with once, under the ordinary restraint rules, and never harms anybody. |

### `COMMON` — `[sentencing]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Master switch for the whole feature. Off leaves the guillotine a usable device that never receives a lawful execution order. |
| `guardMayExecute` | Boolean | Default: `true` | Whether an on-duty enforcement guard may carry out a sentence. Off leaves execution to players only. |
| `executionDelayTicks` | Integer | Default: `1200` (Range: `0` .. `72000`) | How long an execution order stays valid once armed. A guard arms it on placing the condemned in the device and releases the blade so that it lands at the end of this window: the ceremony, which is the rescue and pardon window, is this value minus the blade's fall and 2 ticks. A player's lever arms the same order and releases the blade at once, with no ceremony. Clemency, rescue, escape, guard death, device destruction or a chunk unload inside it cancels the order and returns the condemned to custody, never to freedom. Never shorter in effect than `detention.guillotineActivationDelayTicks` plus 3 ticks (0.8.0; see below), nor than `detention.gallowsWindupTicks` plus 3 ticks (0.8.0 review). |
| `requiresExecutionDevice` | Boolean | Default: `true` | Whether a capital sentence needs a real device. May only be `false` while `enabled` is `false`; `/crime validate` refuses any other combination, because a capital sentence with no device requirement is an automatic death. |
| `guardKillingIsCapital` | `true` | legacy | Read only during migration when neither new list exists. |
| `lawVersion` | `1` | 1 | Migration marker. |
| `crimeWhitelist` | four murder IDs | string list | Exact namespaced IDs, #groups or *. Empty matches nothing. |
| `crimeBlacklist` | `[]` | string list | Deny per case before both eligibility checks. |
| `heatEnabled` | `false` | boolean | Allow aggregate player Heat to qualify a remaining case. |
| `heatThreshold` | `500` | 1 to heatMax | Inclusive minimum. Changing this value never enables Heat. |
| `heatMode` | `OR` | OR, AND, HEAT_ONLY | Combine whitelist and Heat after exclusions. |
| `heatBasis` | `SENTENCING` | SENTENCING, PRE_SURRENDER | Use adjusted or original Heat. |
| `lawOverrides` | `[]` | string list | Per-ID and group settings. Later entries win by field. |
| `npcOffendersEligible` | Boolean | Default: `false` | Whether a villager offender may be capitally sentenced at all. Off by default: an NPC arrest is carried out by another NPC with no player in the loop, and a village that executes its own by itself is a different game than the one this defaults to. |
| `condemnedEscortTimeoutTicks` | Integer | Default: `2400` (Range: `20` .. `216000`) | How long a guard may spend walking a condemned captive to a device before giving up and returning them to a cell. The captive stays condemned and stays held; only the walk ends. |
| `executionSiteSearchRadius` | Integer | Default: `48` (Range: `8` .. `128`) | How far a guard looks for an assigned execution site. A site is an explicit facility assignment an operator made, never a guillotine somebody happened to place. |
| `refuseRansom` | Boolean | Default: `true` | Whether a capital captive cannot be ransomed. On, the demand is refused with its own reason rather than quoting a price nobody may accept. |
| `refuseBail` | Boolean | Default: `true` | A capital sentence has no bail price. A fine never clears a capital case either way. |
| `dropPossessionsOnExecution` | Boolean | Default: `true` | Whether the possessions held in escrow for the condemned spill at the device. Off banks them instead, so an operator can return them to a family or to the village. |

### `COMMON` — `[npccrime]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableNpcCrime` | Boolean | Default: `false` | Master switch for serious NPC crime (petty stays low even when false). |
| `maxActiveNpcCrimesPerVillage` | Integer | Default: `2` (Range: `0` .. `1000`) | How many serious NPC crime episodes (theft from villagers, violent offenders, kidnappers) may run at once in one village (0.8.0 review F3). Keyed by dimension and village id. 0 allows none. The existing thief mugging loop is not counted and stays on its own switches. |
| `minTimeBetweenNpcCrimes` | Integer | Default: `6000` (Range: `0` .. `1_000_000`) | Minimum ticks between two episodes starting in one village, in world time. A missed episode is never replayed after an unload. |
| `villagerTheft` | Boolean | Default: `true` | With serious NPC crime on: whether opportunist thieves also steal from villagers and from explicitly owned village storage. Real items move, with their owner and provenance kept. |
| `violentOffenders` | Boolean | Default: `true` | With serious NPC crime on: whether violent offenders threaten and attack players and adult villagers. Non-lethal unless lethalAttacks is on. |
| `kidnappers` | Boolean | Default: `true` | With serious NPC crime on: whether kidnappers restrain and carry off villagers. Players are taken only with kidnapPlayers on as well. |
| `lethalAttacks` | Boolean | Default: `false` | Whether a violent offender's attack may kill. Off (default): it stops at injury, still with a report and consequences. |
| `kidnapPlayers` | Boolean | Default: `false` | Whether kidnappers may take players. Off (default). A player's captivity is capped by playerCaptivityMaxTicks and ends at logout, restart or the captor's unload. |
| `npcKidnapApplyHeadTape` | Boolean | Default: `true` | Within opted-in player kidnappings, whether NPC kidnappers also apply head/mouth tape (`mcacrime:duck_tape_head`). |
| `npcKidnapApplyLegTape` | Boolean | Default: `false` | Within opted-in player kidnappings, whether NPC kidnappers also apply leg tape (`mcacrime:duck_tape_legs`). |
| `captiveCallForHelpCooldownTicks` | Integer | Default: `120` (Range: `20` .. `2400`) | Minimum ticks between captive 'Call for help' shouts or muffled cries. |
| `captiveCallForHelpRadius` | Double | Default: `32.0` (Range: `8.0` .. `96.0`) | Radius (blocks) within which nearby players and eligible responders hear a captive's 'Call for help' cry. |
| `playerCaptivityMaxTicks` | Integer | Default: `6000` (Range: `600` .. `72000`) | Longest an NPC kidnapper may hold a player, in ticks. The captive is released once, with the crime case kept. |
| `villagerCaptivityMaxTicks` | Integer | Default: `24000` (Range: `1200` .. `240000`) | Longest an NPC kidnapper may hold a villager, in ticks, before the captive is released. |
| `victimCooldownTicks` | Integer | Default: `24000` (Range: `0` .. `1_000_000`) | Minimum ticks before the same victim may be chosen for another serious NPC crime. |
| `actorCooldownTicks` | Integer | Default: `12000` (Range: `0` .. `1_000_000`) | Minimum ticks before the same offender may start another episode. |
| `maxCasualtiesPerVillagePerDay` | Integer | Default: `1` (Range: `0` .. `100`) | How many villagers serious NPC crime may kill in one village per in-game day. A village at the limit gets no lethal episodes until the next day. |
| `directorIntervalTicks` | Integer | Default: `200` (Range: `20` .. `6000`) | How often the serious NPC crime director considers one loaded village. One village per pass, on a rotating cursor, so cost does not grow with the number of villages. |
| `npcMugHudUpdateIntervalTicks` | Integer | Default: `3` (Range: `1` .. `20`) | Ticks between progress packets for a thief's mugging bar. The client interpolates between them, so this is packet volume rather than smoothness. |
| `npcMugWeaponCheckIntervalTicks` | Integer | Default: `1` (Range: `1` .. `10`) | Ticks between weapon checks on a mugging victim. 1 is every tick, which is what the counterplay deserves: drawing a sword should stop the mug now, not in a moment. |

### `COMMON` — `[npccrime.accomplices]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableAccomplices` | Boolean | Default: `true` | Master switch for the whole feature. |
| `accompliceScope` | List | Default: `["SPOUSE", "CHILD", "SIBLING"]` | Which relatives may be recruited: SPOUSE, PARENT, CHILD, SIBLING, EXTENDED, IN_LAW. |
| `accompliceHeartsRequired` | Integer | Default: `65` (Range: `0` .. `100`) | MCA relationship hearts needed before a relative will help at all. |
| `accompliceRecruitCooldownTicks` | Integer | Default: `6000` (Range: `0` .. `240000`) | Ticks a relative waits after helping before they will be asked again. |
| `lookoutDurationTicks` | Integer | Default: `2400` (Range: `200` .. `24000`) | How long a lookout watches the street for you. |
| `lookoutWitnessRadiusMultiplier` | Double | Default: `0.6` (Range: `0.1` .. `1.0`) | Witness radius multiplier while a lookout is posted. Lower is safer. |
| `lookoutWarnRadius` | Double | Default: `24.0` (Range: `4.0` .. `64.0`) | How far a lookout looks for an approaching guard, in blocks. |
| `lookoutWarnCooldownTicks` | Integer | Default: `100` (Range: `20` .. `1200`) | Minimum ticks between two warnings from the same lookout. |
| `distractionDurationTicks` | Integer | Default: `600` (Range: `100` .. `6000`) | How long a distraction holds ordinary villagers' attention. |
| `distractionRadius` | Double | Default: `10.0` (Range: `2.0` .. `32.0`) | Blocks around the distraction inside which a civilian sees nothing else. Guards are never distracted. |
| `escapeHelpDurationTicks` | Integer | Default: `400` (Range: `100` .. `6000`) | How long a relative's interference keeps guards off you. |
| `escapeHelpEscapeBonus` | Double | Default: `0.5` (Range: `0.0` .. `5.0`) | Applied as a divisor on the work required to get out of a restraint, not as extra progress per tick: `0.5` means the requirement is divided by `1.5`, so it comes off a third faster while the window is open. |
| `implicateOnPrincipalArrest` | Boolean | Default: `true` | If true, arresting the player also makes any active accomplice wanted. |
| `accompliceJailTicks` | Integer | Default: `6000` (Range: `0` .. `240000`) | Sentence served by an arrested accomplice. |
| `notifyFamilyOnArrest` | Boolean | Default: `true` | Tell online relatives of an accomplice when they are arrested and when they are released. |
| `enableFamilyBail` | Boolean | Default: `true` | Let a relative buy an arrested accomplice out of the rest of their sentence. |
| `bailBase` | Integer | Default: `64` (Range: `0` .. `1_000_000`) | Flat part of the bail price, in units of the active currency. |
| `bailPerThousandTicks` | Double | Default: `8.0` (Range: `0.0` .. `1000.0`) | Currency units added per thousand ticks of sentence still to serve. |
| `bailMin` | Integer | Default: `16` (Range: `0` .. `1_000_000`) | Floor on the quoted price. |
| `bailMax` | Integer | Default: `4096` (Range: `0` .. `1_000_000`) | Ceiling on the quoted price. |
| `bailRepeatMultiplier` | Double | Default: `1.5` (Range: `1.0` .. `10.0`) | Price multiplier compounded once per prior arrest of that relative. |

### `COMMON` — `[criminalJobs]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableThieves` | Boolean | Default: `true` | See config group summary. |
| `enableFences` | Boolean | Default: `true` | Whether villages have fences; without this, stolen goods cannot be traded. |
| `villageThiefChance` | Double | Default: `0.01` (Range: `0.0` .. `1.0`) | Chance an eligible village adult is made a thief when the sweep considers them. |
| `villageFenceChance` | Double | Default: `0.010` (Range: `0.0` .. `1.0`) | As above, for fences. Fences belong to settlements, not the wilderness. |
| `wildThiefChance` | Double | Default: `0.0025` (Range: `0.0` .. `1.0`) | Chance for a villager with no home village. Independent criminals should be rare. |
| `minVillagePopulationForFence` | Integer | Default: `5` (Range: `1` .. `200`) | A village smaller than this never produces a fence. |
| `criminalAssignmentCooldownDays` | Integer | Default: `3` (Range: `0` .. `365`) | Days a village waits after producing one criminal before it may produce another. |
| `assignmentScanIntervalTicks` | Integer | Default: `2400` (Range: `200` .. `24000`) | Server ticks between assignment passes. |
| `presentFenceAsMcaProfession` | Boolean | Default: `true` | Show a fence as the 'mcacrime:fence' villager profession. On by default: a fence nobody can identify is a shop with no sign. The previous profession is remembered and restored if this is turned off again. |
| `presentThiefAsMcaProfession` | Boolean | Default: `true` | Deprecated, no effect: since 0.7.2 a thief is always the visible `mcacrime:thief` profession. A file that still says `false` gets one startup notice. |
| `staleRecordGraceDays` | Integer | Default: `14` (Range: `1` .. `365`) | Days a criminal record is kept after the villager was last seen loaded. |

### `COMMON` — `[criminalJobs.thief]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `mugDurationTicks` | Integer | Default: `80` (Range: `20` .. `600`) | How long the victim's bar takes to fill. Four seconds by default. |
| `mugCooldownTicks` | Integer | Default: `24000` (Range: `0` .. `240000`) | How long a thief waits after one mugging before looking for another. |
| `mugProtectionHearts` | Integer | Default: `50` (Range: `-1` .. `1000`) | A villager will not mug a player with at least this many MCA relationship hearts toward that villager. `-1` disables relationship protection; `0` protects neutral and positive relationships. |
| `scanIntervalTicks` | Integer | Default: `30` (Range: `10` .. `200`) | Ticks between a scouting thief's target scans. |
| `targetSearchRadius` | Double | Default: `20.0` (Range: `4.0` .. `64.0`) | How far a thief will consider a victim. |
| `guardAvoidRadius` | Double | Default: `16.0` (Range: `0.0` .. `64.0`) | Guards within this distance contribute to the thief's risk score. |
| `guardHardAbortRadius` | Double | Default: `8.0` (Range: `0.0` .. `64.0`) | A guard this close is a problem whatever else is true: the risk score jumps and the thief breaks off rather than robbing somebody beside the police station. |
| `guardRiskAbortThreshold` | Double | Default: `0.6` (Range: `0.0` .. `1.0`) | Risk score at or above which a target is refused and an approach broken off. |
| `minCurrencySteal` | Integer | Default: `1` (Range: `0` .. `1_000_000`) | Smallest amount of the active currency one mugging takes, when there is that much to take. |
| `maxCurrencySteal` | Integer | Default: `8` (Range: `0` .. `1_000_000`) | Largest amount one mugging takes. Must not be below the minimum. |
| `stealAllIfBelowMinimum` | Boolean | Default: `true` | When the victim holds less than minCurrencySteal, take all of it. Off instead skips currency entirely and falls through to the item, so a thief who will not take four units takes a spare pickaxe. |
| `protectHotbar` | Boolean | Default: `true` | Thieves never reach into the hotbar. On by default: what you are holding is yours. |
| `protectArmor` | Boolean | Default: `true` | Thieves never take worn armor. |
| `protectOffhand` | Boolean | Default: `true` | Thieves never take the offhand item. |
| `itemTheftMode` | Enum | Default: `SINGLE_ITEM` | How much of the chosen slot goes: SINGLE_ITEM takes one count, WHOLE_STACK takes the slot, RANDOM_COUNT takes somewhere between. SINGLE_ITEM is the default because it is the only one whose punishment does not depend on how the victim stacked. |
| `stolenGoodsPersistenceDays` | Integer | Default: `7` (Range: `0` .. `365`) | Days a stolen item stays attributable to its owner before it is laundered out of the world data. 0 keeps stolen goods forever. Goods are never expired out from under a thief who is still mugging or fleeing. |
| `thiefJailTicks` | Integer | Default: `12000` (Range: `200` .. `240_000`) | How long an arrested thief serves. Ten minutes by default. A criminal job survives the sentence: a thief comes out of jail still a thief. |
| `enableNpcMugging` | Boolean | Default: `true` | Villagers may mug players. Off leaves thieves and fences in place as occupations; they simply never rob anybody. |
| `muggingFrequencyMultiplier` | Double | Default: `1.0` (Range: `0.1` .. `10.0`) | Scales every victim-scoped cooldown below. Above 1 means muggings happen more often (the windows get shorter); below 1 means less often. |
| `playerMugProtectionTicks` | Integer | Default: `36000` (Range: `0` .. `1_728_000`) | How long after any mugging, successful or not, no thief may rob this player again. 30 in-game minutes by default. |
| `respawnMugProtectionTicks` | Integer | Default: `6000` (Range: `0` .. `1_728_000`) | Grace period after respawning. |
| `loginMugProtectionTicks` | Integer | Default: `1200` (Range: `0` .. `1_728_000`) | Grace period after logging in. |
| `releaseMugProtectionTicks` | Integer | Default: `12000` (Range: `0` .. `1_728_000`) | Grace period after release from a cell or from custody. |
| `thiefVictimRepeatCooldownTicks` | Integer | Default: `72000` (Range: `0` .. `1_728_000`) | How long before the same thief may rob the same player again. Longer than the shared protection on purpose: being robbed twice by a face you recognise is the part that reads as harassment. |
| `maxMuggingsPerPlayerPerDay` | Integer | Default: `2` (Range: `0` .. `64`) | Most muggings one player may suffer in an in-game day. Only completed muggings count. 0 disables the cap. |
| `maxActiveThievesPerJurisdiction` | Integer | Default: `2` (Range: `0` .. `64`) | Most thieves one village may have at once. `criminalAssignmentCooldownDays` throttles how often a village produces a thief; this is the live count nothing previously kept. |

### `COMMON` — `[criminalJobs.fence]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `maxKarmaDiscount` | Double | Default: `0.25` (Range: `0.0` .. `1.0`) | Largest discount criminal standing earns, at the Red band threshold. 0.25 = 25% off. |
| `maxHeatMarkup` | Double | Default: `0.35` (Range: `0.0` .. `1.0`) | Largest surcharge Heat adds, at the Wanted threshold. Stacks with the discount above. |
| `wantedMarkup` | Double | Default: `0.20` (Range: `0.0` .. `1.0`) | Flat surcharge added on top while the player is Wanted. |
| `minimumPriceMultiplier` | Double | Default: `0.55` (Range: `0.05` .. `1.0`) | Floor on the combined multiplier. Must be below maximumPriceMultiplier. |
| `maximumPriceMultiplier` | Double | Default: `2.50` (Range: `1.0` .. `10.0`) | Ceiling on the combined multiplier. |
| `buyPriceRatio` | Double | Default: `0.5` (Range: `0.05` .. `0.95`) | What a fence pays for goods, as a fraction of what it sells them for. Always resolved to strictly less than the sale price, so buying and re-selling the same item can never turn a profit. |
| `defaultBasePrice` | Integer | Default: `8` (Range: `1` .. `100000`) | Price used for contraband that a tag names but no fence_prices file gives a value. |
| `offerCount` | Integer | Default: `6` (Range: `1` .. `12`) | How many trades one fence offers at a time. |
| `offerMaxUses` | Integer | Default: `8` (Range: `1` .. `4096`) | How many times each trade may be repeated before that stock runs out. Uses are persisted per fence and survive closing the screen, relogging and a restart; they reset when the fence restocks. |
| `restockIntervalDays` | Integer | Default: `1` (Range: `0` .. `30`) | In-game days a fence keeps the same stock. 0 re-rolls it every time it is opened. |

### `COMMON` — `[bounty]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Whether players may enrol as village guards at all. |
| `baseBounty` | Integer | Default: `8` (Range: `0` .. `1_000_000`) | What a freshly Wanted outlaw is worth before their record is counted. |
| `minBounty` | Integer | Default: `1` (Range: `0` .. `1_000_000`) | Floor on the payout. A bounty worth nothing is a bounty nobody hunts. |
| `maxBounty` | Integer | Default: `128` (Range: `0` .. `1_000_000`) | Ceiling on the payout, so a career criminal is not a jackpot. |
| `severityRewardScale` | Double | Default: `2.0` (Range: `0.0` .. `100.0`) | Multiplier on the Heat of the target's unresolved cases. |
| `fineRewardShare` | Double | Default: `0.25` (Range: `0.0` .. `1.0`) | Fraction of the target's outstanding fines folded into the price. |
| `repeatOffenderBonus` | Integer | Default: `4` (Range: `0` .. `100_000`) | Added per warrant already closed against the target. |
| `payForKills` | Boolean | Default: `true` | Whether killing a bounty-eligible outlaw pays. |
| `payForAliveCapture` | Boolean | Default: `true` | Whether taking a bounty-eligible outlaw alive pays. This is also the switch that makes restraining one a citizen's arrest rather than a kidnapping: with it off, cuffing an outlaw is the crime it has always been. |
| `killMultiplier` | Double | Default: `1.0` (Range: `0.0` .. `10.0`) | Multiplier applied to a kill payout. |
| `aliveCaptureMultiplier` | Double | Default: `1.25` (Range: `0.0` .. `10.0`) | Alive is worth more than dead by default, which is the entire reason the restraint and jail mechanics are worth a hunter's trouble. |
| `karmaReward` | Integer | Default: `2` (Range: `0` .. `50`) | Karma granted to the claimant. Bounty hunting is lawful work. |
| `redBandEligible` | Boolean | Default: `false` | Whether a Red-band player with no Wanted status can carry a bounty. Off by default: a reputation is not a warrant, and redIsLegalTarget already decides whether it is grounds for force. |
| `claimRetentionDays` | Integer | Default: `30` (Range: `1` .. `3650`) | In-game days a paid claim is remembered before it is forgotten. |
| `deliveryRadius` | Double | Default: `4.0` (Range: `1.0` .. `16.0`) | How close a hunter holding an outlaw must bring them to a guard for the arrest to count as a delivery. |
| `enableBountyGuards` | Boolean | Default: `true` | Whether settlements with an open bounty against an online outlaw dispatch temporary elite MCA guards in Netherite gear (`Protection III`, `Sharpness III`, `Curse of Vanishing`) to pursue and capture them alive without causing villager panic or population drift. |
| `bountyGuardsPerParty` | Integer | Default: `2` (Range: `1` .. `4`) | Number of elite guards dispatched per pursuit party (at most one active party per warrant). |
| `bountyMaxActiveParties` | Integer | Default: `4` (Range: `1` .. `32`) | Server-wide ceiling on active dispatched bounty guard parties across all dimensions. |
| `bountyDispatchIntervalTicks` | Integer | Default: `400` (Range: `100` .. `24000`) | Interval in server ticks (`400` = 20 seconds) between bounty guard dispatch checks. |
| `bountySearchDurationTicks` | Integer | Default: `600` (Range: `100` .. `6000`) | Ticks (`600` = 30 seconds) dispatched bounty guards search the outlaw's last known position after losing sight before withdrawing. |
| `bountyPursuitCooldownTicks` | Integer | Default: `6000` (Range: `600` .. `172800`) | Cooldown in ticks (`6000` = 5 minutes) after evading pursuit or safe release from an undeliverable escort before another party can be dispatched. |
| `bountyGuardHealth` | Double | Default: `40.0` (Range: `20.0` .. `200.0`) | Maximum health of each dispatched elite bounty guard (zero equipment, loot, or XP drops). |
| `bountyCaptureHealthFraction` | Double | Default: `0.25` (Range: `0.0` .. `0.90`) | Fraction of actual maximum health at or below which a dispatched bounty guard's strike subdues the outlaw alive into the pre-intake rescue escort (`0.0` disables live subdual). |
| `bountyEscortDurationTicks` | Integer | Default: `6000` (Range: `6000` .. `72000`) | Online server ticks (`6000` = 5 minutes minimum at 20 TPS, paused offline) a subdued outlaw walks under bounty guard escort before intake commits at the issuing town. |
| `bountyStruggleRequiredInputs` | Integer | Default: `76` (Range: `16` .. `400`) | Sustained valid alternating Attack/Use inputs required for a solo captive to break free from a bounty escort (~30–45 seconds normal; 2x faster while escorts are distracted). |
| `bountyEscapeGraceTicks` | Integer | Default: `2400` (Range: `400` .. `72000`) | Recapture grace period (`2400` = 2 minutes) after escaping or being rescued from a bounty escort while keeping the warrant active. |

### `COMMON` — `[guardService]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Whether players may enrol as village guards at all. |
| `requiredStanding` | String | Default: `"NEUTRAL"` | Lowest standing a recruit needs in the village: LAWFUL or NEUTRAL (default). An Outlaw never qualifies, and nobody with an open arrest, a capital sentence or a local open case does. |
| `dutyEndsOnLogout` | Boolean | Default: `true` | Whether going offline ends a guard's duty. The commission itself persists either way. |
| `maxOpenTasksPerVillage` | Integer | Default: `8` (Range: `1` .. `64`) | How many open tasks one village's board holds at most. |
| `patrolCooldownTicks` | Integer | Default: `12000` (Range: `1200` .. `240000`) | Minimum ticks between two rewarded patrols by one guard. A patrol pays only when every waypoint is visited; standing still on duty earns nothing. |
| `patrolWaypoints` | Integer | Default: `4` (Range: `2` .. `8`) | How many waypoints a patrol route has. |
| `rewardPatrol` | Integer | Default: `2` (Range: `0` .. `64`) | Reward (in active currency units) for a completed patrol. |
| `rewardHandover` | Integer | Default: `6` (Range: `0` .. `64`) | Reward (in active currency units) for delivering a lawfully captured suspect into a cell. Never paid for a cooperative re-arrest of the same person, a prisoner moved between cells, or a crime the officer or an accomplice caused. |
| `rewardRecovery` | Integer | Default: `4` (Range: `0` .. `64`) | Reward (in active currency units) for returning somebody else's stolen goods to their escrow. |
| `rewardRescue` | Integer | Default: `8` (Range: `0` .. `64`) | Reward (in active currency units) for rescuing a captive held by somebody else. |
| `rewardInvestigation` | Integer | Default: `3` (Range: `0` .. `64`) | Reward (in active currency units) for closing an investigation task with a witness account. |
| `taskExpiryTicks` | Integer | Default: `48000` (Range: `2400` .. `1_000_000`) | How long an accepted task stays open before it lapses. |

### `COMMON` — `[evidence]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Whether evidence may be attached to cases. |
| `maxAttachmentsPerCase` | Integer | Default: `16` (Range: `1` .. `64`) | Most attachments one case holds. |
| `maxAttachments` | Integer | Default: `2048` (Range: `64` .. `65536`) | Most attachments the world keeps. A full store refuses new ones rather than evicting one that may belong to an open case; settled cases free room as they expire. |
| `retentionDays` | Integer | Default: `60` (Range: `1` .. `3650`) | In-game days an attachment is kept after its case is closed. Cleanup never changes a case's disposition. |
| `exposureAdapter` | Boolean | Default: `true` | Whether a verified Exposure capture (1.7.7's server-side frame event) may be attached to a case. Off: photographs can still be attached as items, which are claims. There is no Evidence mod adapter: no build of it was verified, so its samples are attachable as items only. |

### `COMMON` — `[guide]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `discoveryNotice` | Boolean | Default: `true` | Whether a player is told once, on first join, that `/crime guide` opens the field guide. Nothing is given, and the notice never repeats. |

### `COMMON` — `[jail]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableFines` | Boolean | Default: `true` | Whether `/crime payfine` works at all. |
| `enableBail` | Boolean | Default: `false` | Let a jailed player buy out the rest of a sentence. Off is the historical default and keeps a sentence something you serve rather than something you price. |
| `bailCostPerMinute` | Integer | Default: `4` (Range: `0` .. `100_000`) | Currency units charged per remaining real minute of sentence. |
| `bailMinServedFraction` | Double | Default: `0.25` (Range: `0.0` .. `1.0`) | Fraction of the sentence that must already be served before bail is offered. 0 lets a sentence be bought out the instant it starts. |
| `maxCaptivityRealMinutes` | Integer | Default: `360` (Range: `1` .. `100_000`) | Hard real-online-time ceiling on how long any player can be held. |
| `jailContainmentMode` | Enum | Default: `CONTAINMENT` | How a jail holds its prisoners. Applies to every sentence, including those already being served. CONTAINMENT (default): a prisoner cannot break blocks inside their jail region, and one who gets out another way is put back. PHYSICAL: a prisoner may break their way out of an assigned jail or a built holding cell, and walking out is a jailbreak -- one charge, the escaped flag, guards pursue, the sentence pauses -- with no teleport back. REINFORCED behaves as CONTAINMENT. In every mode worn restraints that forbid mining, locks, and the prison reinforced-block settings still refuse a break, and walking out through a cell door whose padlock was picked or opened is an escape. A built cell's blocks never drop. |
| `maxJailCommandTicks` | Integer | Default: `72000` (Range: `1` .. `100_000_000`) | Upper clamp on a `/crime jail` sentence, in online ticks. 72000 is one online hour. |
| `jailRadiusDefault` | Integer | Default: `8` (Range: `1` .. `64`) | Default jail-region radius for /crime assignjail and the fallback. |
| `buildHoldingCell` | Boolean | Default: `true` | **This is the temporary-jail switch.** When no jail anchor is assigned and no fallback is configured, build a small holding cell near the arrest — reinforced stone and reinforced bars around a cell door that faces the arrest, held shut by a padlock the mod hangs itself — and take it down again on release, restoring every block it replaced. The padlock can be picked, from outside or through the door; a prisoner who then walks out has escaped and the cell comes down without a release (see `jailContainmentMode`). It gates the only code path in the mod that places a block, so turning it off means the mod builds nothing, anywhere, ever. Player-built and `/crime assignjail` jails keep working exactly as before. See below for what happens to an arrest with nowhere to go. |
| `holdingCellSearchRadius` | Integer | Default: `24` (Range: `4` .. `96`) | How far (blocks) from the arrest to look for ground clear enough to build a cell on. |
| `holdingCellLifetimeTicks` | Integer | Default: `1_728_000` (Range: `1200` .. `100_000_000`) | Hard ceiling on how long a built holding cell may stand, in game ticks (24000 = one Minecraft day). This is the leak guard: a player who is arrested and never logs in again would otherwise leave a cage in somebody's village for the life of the save. |
| `holdingCellOfflineRetentionTicks` | Integer | Default: `3_456_000` (Range: `0` .. `100_000_000`) | How long past holdingCellLifetimeTicks a cell still holding an offline prisoner's live sentence is kept (0.8.0 review R07). A cell whose sentence is being served by somebody online or loaded is never taken down by the lifetime sweep. After this, the sentence is moved to administrative recovery: the prisoner is released at their next login with their cases still open, never charged with an escape the server caused. 0 recovers at the lifetime. |
| `fineHelp` | `false` | Boolean | Allow a nearby player to approve paying an eligible fine. |
| `familyFineLimit` | `0` | 0 to 1000000 | Maximum fine a willing friend or relative can cover once per game day from household savings. Requires fineHelp. Zero disables NPC help. |
| `casePetitions` | `false` | Boolean | Enable review of unresolved non-capital custodial cases by independent level 3 operators. Review expires after 24,000 game ticks and leaves sentence clocks running. |
| `prisonVisits` | `false` | Boolean | Allow visits at the outside entrance during daylight. Players must consent and staff must approve. Disabling closes requests and active visits at the next service check. |
| `depositBail` | `false` | Boolean | Let a prisoner ask for release on a returnable deposit until a hearing (deposit bail). Separate from the `enableBail` buy-out: the charges stay open and the rest of the term is still owed on return. Refused for capital sentences, outlaws, sentences without an open case and players who recently missed a hearing. |
| `jailerGrantsBail` | `true` | Boolean | Let an on-duty jailer agree to a pending deposit-bail request on rounds. Otherwise only the local mayor or a level 3 operator decides. Requires `depositBail` and `jailerRounds`. Victims and witnesses of the case never decide. |
| `bailDepositMultiplier` | `2.0` | 0.0 to 100.0 | Deposit as a multiple of `bailCostPerMinute` for the time still to serve, kept between `bailMin` and `bailMax`. |
| `bailHearingDays` | `3` | 1 to 100 | Game days a prisoner on bail has to return to the prison entrance and use `/crime bail appear`. The deadline is extended while the prisoner is offline, so nobody forfeits by being logged out. |
| `bailBreachDays` | `30` | 0 to 3650 | Game days after a missed hearing during which that player is refused deposit bail again. A forfeited deposit is kept; guards may arrest the player again for the open charges. |
| `kingdomsJustice` | `true` | Boolean | Read MCA: Kingdoms for rulers when it is installed. A verified Kingdoms ruler of the village's settlement gets local prison powers when `mayorPrisonManagement` is on. No effect without MCA: Kingdoms. |
| `prisonPickProgress` | `6` | 1–10 | Meter gain per successful alignment on a registered cell door. Lower values increase difficulty. Global lockpicking settings still apply. |
| `prisonKeys` | `false` | Boolean | Allow local mayors, operators and guards leading a transfer to borrow door access with a held key ring for 60 seconds. |
| `prisonRepairService` | `false` | Boolean | Allow Warden’s Desk repair contracts without Townstead. Existing packs with both `townstead.enabled` and `townstead.communityService` enabled also allow repair deliveries. Turning this on alone enables no other tasks. |
| `jailerMeals` | `false` | Boolean | On rounds, consume one plain loaf for a player at 15 hunger or less. Place an unlocked vanilla barrel named `mcacrime:meals` directly under the jailer's desk. A shortage never delays release. |
| `jailerRounds` | `true` | Boolean | During native work hours, adult MCA jailers inspect cells when their claimed desk lies within 16 blocks of exactly one active prison entrance. Disabling rounds leaves jobs and custody intact. |
| `blueprintPrisonSync` | `true` | Boolean | Follow MCA Blueprint edits. New prisons, added cells and moved rooms are picked up on their own under a permanent jail policy. A removed or repurposed building pauses intake and keeps its registration. Off: use `/crime facility scan` and the prison desk. |
| `mayorPrisonManagement` | `false` | Boolean | Allow MCA mayors and monarchs to manage prison intake within their current village. The server checks rank on every request. Permanent deletion requires operator level 3. |
| `autoCommissionVillageJails` | Boolean | Default: `true` | Enables automatic commissioning of one native permanent jail per newly discovered settlement before any arrest occurs (bounded per-tick scan). **Both** this key and the per-world switch (`/crime facility autocommission on \| off`) must be `true`; turning either off halts automatic builds including queued work while leaving existing jails, manual facilities, and active sentences intact. Upgraded saves keep `LEGACY_TEMPORARY` until policy is switched and optional `/crime facility backfill start` is run. `buildHoldingCell = false` globally forbids all automatic block placement. |
| `villageWhitelist` | List | Default: `[]` | Optional allowlist of canonical village structure registry IDs (`namespace:path` or `namespace:*`, plus `mca:structureless` for player-founded structureless MCA settlements) eligible for permanent jail construction. Empty allows all safe supported villages not excluded by datapack rules or `villageBlacklist`. Non-empty lists fail closed on invalid entries. |
| `villageBlacklist` | List | Default: `[]` | Deny-list of canonical village structure registry IDs (`namespace:path` or `namespace:*`) excluded from permanent jail construction. Takes precedence over `villageWhitelist`. `integrated_villages:airship_village` is already denied construction by default via `village_rules/overhauls.json`. |
| `commissionSearchRadius` | Integer | Default: `40` (Range: `8` .. `128`) | Base radius (blocks) from a settlement's center searched by the deterministic resumable plot finder (widened automatically for larger settlement bounds). |
| `permanentCellsPerJail` | Integer | Default: `2` (Range: `1` .. `2`) | How many independently reservable cells a Crime-built permanent jail has (`1` or `2`). |
| `emergencyTemporaryFallback` | Boolean | Default: `true` | Under `PREFER_PERMANENT`, whether an arrest with no usable local permanent cell may still build an emergency temporary holding cell (subject to `buildHoldingCell`). Turning this off leaves permanent village commissioning working while refusing temporary cages. `PERMANENT_ONLY` never builds temporary cells. |
| `sentenceBaseTicks` | Integer | Default: `1200` (Range: `0` .. `100_000_000`) | Fixed part of a sentence, in online ticks (1200 = one online minute). |
| `sentenceTicksPerHeat` | Integer | Default: `30` (Range: `0` .. `1_000_000`) | Added sentence length per point of Heat at the time of arrest. |
| `repeatSentenceTicks` | Integer | Default: `0` (Range: `0` .. `1000000`) | Extra ticks per prior served term for the same local offense. Zero disables repeat sentencing. |
| `repeatSentenceCapTicks` | Integer | Default: `1200` (Range: `0` .. `1000000`) | Maximum total extra ticks per fresh term, also subject to maxJailCommandTicks. |
| `repeatSentenceWindowDays` | Integer | Default: `30` (Range: `1` .. `3650`) | Look back this many Minecraft days at arrest. Count only terms served before the new offense. |
| `sentenceTicksPerCharge` | Integer | Default: `200` (Range: `0` .. `1_000_000`) | Added sentence length per outstanding charge being answered for. |
| `arrestEscortTimeoutTicks` | Integer | Default: `600` (Range: `0` .. `24000`) | How long a guard is given to walk an arrested player to the cell before the arrest completes by teleport instead. An escort that cannot finish must never be able to strand a player outside a cell with a sentence already running. |
| `escortTetherBlocks` | Double | Default: `16.0` (Range: `4.0` .. `64.0`) | How far an arrested player may get from their escort before the arrest is abandoned and they are marked resisting instead. Running from a surrender is a decision, so it gets a consequence rather than a teleport back, which would read as a bug. |
| `escortLeashBlocks` | Double | Default: `5.0` (Range: `1.0` .. `32.0`) | Soft radius: past this many blocks from the escorting guard an arrested player is pulled back toward them. It is what makes the escort a lead rather than a suggestion. Must stay comfortably below escortTetherBlocks, or the escort is abandoned before the leash ever engages. |
| `escortSpeedPenalty` | Double | Default: `0.35` (Range: `0.0` .. `0.9`) | How much of a restrained player's movement speed is taken away, as a fraction. 0.35 = they move at 65% of normal. Applied as an attribute modifier rather than a potion effect, so it is not visible, not dispellable with milk, and emits no particles. |
| `escortWalkSpeed` | Double | Default: `0.9` (Range: `0.1` .. `2.0`) | Relative walking pace. MCA navigation uses half the raw multiplier, with a cap on movement attribute times navigation speed. Guards wait for their prisoner before the lead gets taut. |
| `escortNavigationIntervalTicks` | Integer | Default: `20` (Range: `1` .. `200`) | How often the escort reissues its walk order. MCA villagers run their own brain, so an order reissued every tick fights it and the guard visibly stutters; the order is also refreshed whenever the previous path finishes. |
| `escortStuckScans` | Integer | Default: `6` (Range: `1` .. `100`) | How many consecutive escort scans may pass without either guard or prisoner moving toward the next part of the route before intake completes by teleport. Detours count as progress. This is the door, terrain and pathfinding failsafe: a guard that cannot find its way must never be able to cancel a sentence, only to finish it less gracefully. |
| `restrainedPlayerRestrictions` | Boolean | Default: `true` | While restrained, suppress attacking, interacting, breaking blocks, jumping, mounting, and sprinting. Off leaves the escort and the visuals intact but lets a cuffed player act normally, for servers that find the restriction too heavy-handed. |
| `arrestRecoveryTicks` | Integer | Default: `200` (Range: `20` .. `24000`) | How long, in online ticks, guards stand down after an arrest could not be completed -- no cell, no sentence, or nowhere to put the prisoner. This is a state the arrest genuinely reached, not a cooldown on the confrontation screen: without it a guard that just failed to arrest somebody re-opens the same screen on the next scan and fails again, which is what the repeating confrontation menu actually was. |
| `adminReleaseRecoveryTicks` | Integer | Default: `2400` (Range: `0` .. `72000`) | How long, in online ticks, guards stand down after an operator's /crime release or a jail that no longer exists frees a prisoner (0.7.7). Neither forgives anything -- the charges are released from the sentence and assessed again by a later arrest -- but without a pause the guards on the doorstep would put the player straight back into the custody the operator just ended. 0 leaves only the ordinary arrest recovery. |
| `jailAssignedMaxDistance` | Double | Default: `256.0` (Range: `0.0` .. `10_000.0`) | How far (blocks) an operator-assigned jail may be from an arrest and still be used. 0 means unlimited, which is the historical behaviour and means a single /crime assignjail anywhere in a dimension captures every arrest in it and permanently suppresses holding-cell construction. Beyond this distance the arrest builds or falls back locally instead. /crime jail is never distance-limited. |
| `jailFallbackEnabled` | Boolean | Default: `false` | If true, jail at jailFallbackPos when no anchor is assigned (instead of refusing). |
| `jailFallbackPos` | List | Default: `[0, 64, 0]` | Fallback jail position [x, y, z], used only when jailFallbackEnabled. |
| `jailFallbackDim` | String | Default: `"minecraft:overworld"` | Dimension id for the fallback jail position. |

### `COMMON` — `[fines]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `fineBase` | Integer | Default: `8` (Range: `0` .. `1_000_000`) | Flat cost of a fine in currency units, before the per-Heat term. |
| `finePerHeat` | Integer | Default: `1` (Range: `0` .. `1_000_000`) | Extra currency units charged per point of Heat. |
| `jailableHeatThreshold` | Integer | Default: `80` (Range: `1` .. `1_000_000`) | At/above this Heat a fine is refused — the offender must serve jail or surrender. |
| `blueFineMultiplier` | Double | Default: `0.5` (Range: `0.0` .. `10.0`) | Fine multiplier for Blue (lawful) offenders. |
| `redCanPayFine` | Boolean | Default: `false` | If false, Red (outlaw) players must /crime surrender before they can pay a fine. |
| `maxCasesPerFinePayment` | Integer | Default: `3` (Range: `1` .. `20`) | How many separate cases one fine payment may settle when it is not paying everything off at once. Kept small so a single payment cannot quietly clear a long history. |

### `COMMON` — `[surrender]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `surrenderNearRadius` | Double | Default: `8.0` (Range: `1.0` .. `64.0`) | How close (blocks) a guard / jail / Blue player must be to surrender. |
| `surrenderHeatReduction` | Integer | Default: `30` (Range: `0` .. `1_000_000`) | Heat removed on surrender (also forced below the jailable threshold). |
| `surrenderSentenceReductionPct` | Integer | Default: `25` (Range: `0` .. `100`) | Percent of a remaining jail sentence waived on surrender. |

### `COMMON` — `[entities]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `protectedEntities` | List | Default: `[]` | Extra entity IDs (or #tags) treated as protected victims, beyond MCA villagers. |
| `responderEntities` | List | Default: `[]` | Extra entity IDs (or #tags) treated as law responders, beyond MCA guards. |

### `COMMON` — `[weaponTrigger]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `false` | Legacy toggle (deprecated in 0.8.1, default false): right-clicking an MCA villager with a weapon no longer hijacks MCA's villager interaction screen. Open the Crime menu from the 'Crime' button on MCA's interaction menu or via key.mcacrime.crime_menu. |
| `requireSneak` | Boolean | Default: `false` | Require sneaking as well as a weapon before the menu opens. |
| `allowOffHand` | Boolean | Default: `true` | Also open the menu for an off-hand weapon interaction. |
| `requireWeaponForCrimeMenu` | Boolean | Default: `true` | See config group summary. |

### `COMMON` — `[weapons]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `whitelist` | List | Default: `[]` | Items always treated as weapons. Entries are 'namespace:path' for an item or '#namespace:path' for an item tag. No wildcards. This list is COMMON config and is not synced: a client whose list differs from the server's will mispredict the swing (the server still decides). |
| `blacklist` | List | Default: `[]` | Items never treated as weapons. Always wins. |
| `autoDetect` | Boolean | Default: `true` | Classify unlisted items automatically (swords, axes, tridents, bows, crossbows, guns). Off means only the whitelist and the mcacrime:weapons tag count as weapons. |
| `autoDetectMinAttackDamage` | Double | Default: `3.0` (Range: `0.0` .. `100.0`) | Last-resort melee threshold: an unlisted item granting at least this much bonus attack damage counts as a weapon. Vanilla's wooden sword grants 3. |
| `gunKeywords` | List | Default: `["gun", "rifle", "pistol", "revolver", "shotgun", "musket", "blunderbuss", "smg", "carbine", "sniper", "launcher", "minigun"]` | Substrings in an item's registry path that mark it as a gun, for mods this list has never heard of. |
| `weaponMods` | List | Default: `["tacz", "cgm", "pointblank", "scguns", "mwc"]` | Namespaces whose non-stackable, non-block items are assumed to be guns. These defaults are editable guesses at the common gun mods, not a verified list. |
| `mugRequiresWeapon` | Boolean | Default: `true` | Mugging requires a weapon in one of your hands. |

### `COMMON` — `[ransom]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `ransomCooldownPerVictimTicks` | Integer | Default: `24000` (Range: `0` .. `10_000_000`) | Anti-farm cooldown on one victim. |
| `ransomCooldownPerVillageTicks` | Integer | Default: `12000` (Range: `0` .. `10_000_000`) | Anti-farm cooldown on one village. |
| `ransomCooldownPerFamilyTicks` | Integer | Default: `24000` (Range: `0` .. `10_000_000`) | Anti-farm cooldown on one family. |
| `ransomBaseAmount` | Integer | Default: `16` (Range: `0` .. `1_000_000`) | Base ransom in currency units, before per-relationship multipliers. |
| `ransomSpouseMultiplier` | Double | Default: `2.0` (Range: `0.0` .. `100.0`) | A spouse pays most. |
| `ransomParentMultiplier` | Double | Default: `1.5` (Range: `0.0` .. `100.0`) | See config group summary. |
| `ransomChildMultiplier` | Double | Default: `1.5` (Range: `0.0` .. `100.0`) | See config group summary. |
| `ransomSiblingMultiplier` | Double | Default: `1.2` (Range: `0.0` .. `100.0`) | See config group summary. |
| `ransomRelativeMultiplier` | Double | Default: `1.0` (Range: `0.0` .. `100.0`) | See config group summary. |
| `ransomVillageMultiplier` | Double | Default: `0.75` (Range: `0.0` .. `100.0`) | Multiplier for the village-authority fallback ransom (the lower-value downgrade). |
| `enableVillageRansomFallback` | Boolean | Default: `true` | If no family payer can be found, fall back to a lower-value village-authority ransom (spec §8.5). |
| `enableCloseFriendTier` | Boolean | Default: `false` | MCA has no NPC-to-NPC friendship edge, so this tier is off and degrades to the village fallback. |
| `ransomDemandTtlTicks` | Integer | Default: `12000` (Range: `0` .. `10_000_000`) | How long an open ransom demand stands before it expires. |
| `villageTreasuryInitialBalance` | Integer | Default: `64` (Range: `0` .. `1_000_000`) | Finite initial balance, in currency units, for a newly observed village treasury. |
| `enableNpcKidnapRansom` | Boolean | Default: `true` | When an NPC kidnapper holds a player captive, whether it issues a ransom demand to eligible relatives. |
| `enableNpcFamilyAutoPay` | Boolean | Default: `true` | Whether an eligible, funded, loyal NPC relative can autonomously pay an NPC kidnapping ransom after a short response window. |
| `npcFamilyRansomResponseTicks` | Integer | Default: `200` (Range: `20` .. `24000`) | Response window in ticks before an eligible NPC family payer decides whether to pay. |
| `npcRansomLoyaltyThreshold` | Integer | Default: `20` (Range: `-500` .. `500`) | Minimum loyalty/affinity score required for an NPC relative to pay an NPC kidnapping ransom. |
| `villagerHouseholdSavingsInitial` | Integer | Default: `48` (Range: `0` .. `1_000_000`) | Initial currency balance seeded in a villager's real funded household savings purse. |
| `villagerHouseholdSavingsMax` | Integer | Default: `160` (Range: `0` .. `1_000_000`) | Maximum balance allowed in a villager's household savings purse. |
| `villagerHouseholdSavingsDailyIncome` | Integer | Default: `8` (Range: `0` .. `100_000`) | Currency accrued per Minecraft day into a villager's household savings purse. |

### `COMMON` — `[loot]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `dropEquipment` | Boolean | Default: `true` | Drop actual equipped items on MCA villager death, preserving item data and respecting vanishing enchantments. MCA owns carried inventory drops. |
| `dropTradeStock` | Boolean | Default: `true` | Drop one purchase worth of output from each unlocked, non-exhausted trade on MCA villager death, including fence goods. Respects doMobLoot. |
| `maxTradeDropStacks` | Integer | Default: `128` (Range: `1` .. `4096`) | Maximum trade-output stacks per death, split at each item's actual stack limit. Excess is discarded; equipment is separate. |

### `COMMON` — `[mugging]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableMugging` | Boolean | Default: `true` | Whether target-bound mug actions are available. |
| `muggingBaseLoot` | Integer | Default: `4` (Range: `0` .. `1_000_000`) | Currency units a villager 'pays' on a successful mugging. |
| `enableProfessionDeathDrops` | Boolean | Default: `false` | Legacy small profession drops for player kills, only when loot.dropTradeStock is disabled. Actual equipment and trade stock use the loot section. |
| `muggingChannelTicks` | Integer | Default: `60` (Range: `1` .. `6000`) | Overt threat channel duration before a mugging resolves. |
| `muggingAttemptCooldownTicks` | Integer | Default: `24000` (Range: `0` .. `10_000_000`) | Same actor/victim cooldown, stamped when the threat begins. |
| `muggingVictimRecoveryTicks` | Integer | Default: `12000` (Range: `0` .. `10_000_000`) | Global recovery after a successful loss. |
| `muggingFearMemoryTicks` | Integer | Default: `168000` (Range: `0` .. `100_000_000`) | Duration of offender-specific fear memory. |
| `muggingPanicTicks` | Integer | Default: `600` (Range: `0` .. `100_000`) | Short active-flee window for the direct victim; long-term fear remains memory/dialogue only. |
| `muggingActorSuccessCapPerDay` | Integer | Default: `4` (Range: `0` .. `10000`) | Profitable mug limit per player/day. |
| `muggingActorValueCapPerDay` | Integer | Default: `12` (Range: `0` .. `1_000_000`) | Stolen emerald limit per player/day. |
| `muggingVillageValueCapPerDay` | Integer | Default: `24` (Range: `0` .. `1_000_000`) | Stolen emerald limit per jurisdiction/day. |
| `muggingPurseCapacity` | Integer | Default: `5` (Range: `0` .. `1000`) | Finite purse capacity. |
| `muggingPurseInitialMax` | Integer | Default: `3` (Range: `0` .. `1000`) | Deterministic initial purse upper bound. |
| `muggingPurseDailyIncome` | Integer | Default: `1` (Range: `0` .. `1000`) | At most one lazy refill increment after dawn. |
| `allowHostileActionsAgainstChildren` | Boolean | Default: `false` | Hostile person-to-person actions against children are hidden by default. |
| `allowGameplayCommandFallback` | Boolean | Default: `true` | Keeps gameplay commands as adapters to the same action engine. |

### `COMMON` — `[contraband]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableContraband` | Boolean | Default: `false` | Master switch. |
| `illegalItems` | List | Default: `[]` | The list itself. See worked examples below. |
| `contrabandHeat` | Integer | Default: `-1` (Range: `-1` .. `100000`) | Heat one contraband charge adds, or -1 to use the crime type's own value. |
| `contrabandKarma` | Integer | Default: `-1` (Range: `-1` .. `100000`) | Karma one contraband charge applies, or -1 to use the crime type's own value. A positive number here is still applied as the crime type would apply it. |
| `perItemStackHeat` | Boolean | Default: `false` | Charge once per distinct illegal item found rather than once for the whole search. |
| `discoveryMode` | String | Default: `"BOTH"` | When a search may happen: GUARD_PATROL, ARREST_ONLY, or BOTH. |
| `searchRadius` | Double | Default: `4.0` (Range: `1.0` .. `16.0`) | How close a guard must be to search a player. |
| `searchIntervalTicks` | Integer | Default: `40` (Range: `10` .. `1200`) | Server ticks between patrol search passes. Never per tick per player. |
| `searchLosTicksRequired` | Integer | Default: `40` (Range: `0` .. `1200`) | Consecutive search passes a guard must have had line of sight for before it looks. Measured in ticks of the pass interval, not in raw ticks. |
| `searchChance` | Double | Default: `0.15` (Range: `0.0` .. `1.0`) | Chance a qualifying guard actually searches on a pass. |
| `searchRequiresSuspicion` | Boolean | Default: `true` | Only search players the guards already have a reason to stop. Off searches anybody. |
| `includeEquipped` | Boolean | Default: `true` | Worn armour is searched. |
| `includeOffhand` | Boolean | Default: `true` | The offhand slot is searched. |
| `searchNestedContainers` | Boolean | Default: `true` | Shulker boxes and bundles are opened. One level deep, hard-capped in code. |
| `rechargeTicks` | Integer | Default: `24000` (Range: `0` .. `1_728_000`) | How long before the same unchanged haul may be charged again. An in-game day by default, so carrying the same illegal item past ten guards is one crime. |
| `confiscateOnDiscovery` | Boolean | Default: `false` | A guard takes what it finds. DESTRUCTIVE: confiscated items are removed from the world and there is no recovery ledger for them. |

### `COMMON` — `[relationship]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `directVictimHeartLoss` | Integer | Default: `2` (Range: `0` .. `1000`) | Hearts the victim loses toward an offender who harms/mugs/kills them (§10.1). |
| `familyHeartLoss` | Integer | Default: `1` (Range: `0` .. `1000`) | Their family's. |
| `witnessTrustLoss` | Integer | Default: `1` (Range: `0` .. `1000`) | Every villager who watched. |
| `villageRepDrop` | Integer | Default: `2` (Range: `0` .. `1000`) | The village standing penalty. |
| `rescueHeartGain` | Integer | Default: `3` (Range: `0` .. `1000`) | Hearts the rescued villager (and family) gain toward a rescuer (§10.1). |
| `familyHeartGain` | Integer | Default: `2` (Range: `0` .. `1000`) | Their family's. |
| `villageRepRise` | Integer | Default: `2` (Range: `0` .. `1000`) | The village standing reward. |
| `restitutionHeartGain` | Integer | Default: `2` (Range: `0` .. `1000`) | Hearts returned to a victim when a fine is paid. |
| `restitutionFractionOfFine` | Double | Default: `0.5` (Range: `0.0` .. `1.0`) | Fraction of a paid fine conceptually returned to the victim as relationship recovery (§11.3). |
| `murderHeartPenalty` | Boolean | Default: `true` | Whether killing a villager costs personal hearts at all: MCA's own penalty (20 hearts from every villager within 32 blocks and from the victim's family) and MCA: Crime's family and witness loss for killings. Off removes both. Community standing is a separate control (villageRepDrop here, and MCA: Reputation's own killing settings) and is not affected. |
| `murderHeartsRequireWitness` | Boolean | Default: `true` | Whether a mourner must have seen who did it before MCA's killing penalty applies (0.7.7). Off restores MCA's native rule. Community standing is not affected. |

### `COMMON` — `[relationship.familyLoyalty]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enableFamilyLoyalty` | Boolean | Default: `true` | Master switch. |
| `familyLoyaltyScope` | List | Default: `["SPOUSE", "PARENT", "CHILD", "SIBLING"]` | Which relatives may decline to report: SPOUSE, PARENT, CHILD, SIBLING, EXTENDED, IN_LAW. |
| `familyLoyaltyGenerations` | Integer | Default: `1` (Range: `1` .. `3`) | How many generations out EXTENDED reaches. |
| `loyaltyHeartsWeight` | Double | Default: `1.0` (Range: `0.0` .. `10.0`) | Loyalty score added per MCA relationship heart with the offender. |
| `loyaltyThreshold` | Integer | Default: `50` (Range: `0` .. `1000`) | Score at or above which a relative stays quiet. |
| `loyaltyTierBonusSpouse` | Integer | Default: `25` (Range: `-500` .. `500`) | Score bonus for a spouse. |
| `loyaltyTierBonusImmediate` | Integer | Default: `10` (Range: `-500` .. `500`) | Applied to a parent, child or sibling. |
| `loyaltyTierBonusExtended` | Integer | Default: `0` (Range: `-500` .. `500`) | Applied to an extended relative or an in-law. |
| `loyalPersonalities` | List | Default: `[]` | MCA personality names that add personalityLoyaltyBonus. |
| `lawfulPersonalities` | List | Default: `[]` | MCA personality names that subtract personalityLoyaltyPenalty. |
| `personalityLoyaltyBonus` | Integer | Default: `20` (Range: `0` .. `500`) | See config group summary. |
| `personalityLoyaltyPenalty` | Integer | Default: `20` (Range: `0` .. `500`) | See config group summary. |
| `loyaltyMaxCrimeHeat` | Integer | Default: `60` (Range: `0` .. `100_000`) | Family never cover for an offender whose Heat is above this. |
| `notifyOnLoyalWitness` | Boolean | Default: `true` | Tell the offender that a relative saw it and said nothing. |

### `COMMON` — `[messages]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `ambientMessagesEnabled` | Boolean | Default: `true` | Send the player on-screen messages on band change, witnessed crime, and guard pursuit (spec §10.3). |
| `ambientMessageThrottleTicks` | Integer | Default: `100` (Range: `0` .. `100_000`) | Minimum ticks between repeated ambient messages of the same kind to one player. |
| `chatNameColorEnabled` | Boolean | Default: `false` | Colour player names in chat by band. This is now the only switch: the client-side `chatFormatToggle` that used to shadow it was removed in 0.4.0, because a client cannot opt out of text the server has already formatted, and a setting that reads as a choice but is not is worse than no setting at all. |
| `chatNameColorMode` | Enum | Default: `FULL` | On 1.20.1 signed chat only exposes the message body to the server, so `FULL` adds a coloured prefix marker rather than recolouring the sender's name. `PREFIX_ONLY` adds a plainer marker. |

### `COMMON` — `[matching]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `professionMatchingMode` | Enum | Default: `NORMALIZED` | How professions are matched: STRICT, NORMALIZED, or LOOSE. |

### `COMMON` — `[debug]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `strictJsonValidation` | Boolean | Default: `false` | Abort resource reload on invalid law JSON. Otherwise the last valid law remains active. |
| `debugLogging` | Boolean | Default: `false` | Verbose DEBUG for MCA access failures, witness selection, custody transitions, and delivery outcomes. Never one line per tick. |

### `COMMON` — `[integrations]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `currencyId` | String | Default: `"mcacrime:emerald"` | Which registered currency fines, bail, ransom, theft and bounties are paid in. Built in: `mcacrime:emerald`, `mcacrime:item` (the item named by `currencyItem`, one item to one unit) and `mcacrime:numismatic` (the Numismatic Overhaul purse, in bronze, offered only when that mod is installed). Economy mods register their own ids through `McaCrimeApi.registerCurrency`; an unregistered id falls back to emeralds with one warning rather than taking the economy offline. |
| `currencyItem` | String | Default: `"minecraft:emerald"` | The item `mcacrime:item` pays in, as a registry id. Only paid in when `currencyId` is `mcacrime:item`; validated regardless. An unknown or absent item falls back to emeralds with one warning. |
| `locksReforgedFenceTrades` | Boolean | Default: `true` | Let fences stock Locks Reforged locks, picks and keys when that mod is installed. A no-op without it: nothing here names a Locks class, and the goods are looked up by registry id. |
| `mcaQuestsBounties` | Boolean | Default: `true` | Publish open bounties as MCA: Quests contracts when that mod is installed. A bounty is paid once whichever route claims it. Also enable prison work objectives at startup. |
| `enableReputation` | Boolean | Default: `true` | Record community standing through MCA: Reputation when it is installed, instead of the built-in per-village store. With this off — or if MCA: Reputation sets `enableCrimeIntegration = false` and refuses `mcacrime:*` writes — MCA: Crime withdraws single-producer detection ownership and keeps recording standing in its own store while MCA: Reputation detects villager assault and killing itself, so there is never a state where both record the same deed or neither does. |
| `mirrorReputationFallback` | Boolean | Default: `true` | After MCA: Reputation commits a standing change, copy the resulting score into the built-in store. Costs nothing and means uninstalling Reputation later does not reset every player to a stranger. |
| `suppressLocalVillagePenalty` | Boolean | Default: `true` | Skip the built-in village standing penalty for crimes MCA: Reputation is canonically recording (`willRecordCanonically`). Turning this off applies both, which double-counts every witnessed crime; if Reputation refuses Crime writes, local penalties apply automatically. |
| `replayPendingOperations` | Boolean | Default: `true` | Retry cross-mod writes that were queued but not delivered -- after a crash, or while a companion mod was uninstalled. Turning this off strands pending work indefinitely. |
| `pumpIntervalTicks` | Integer | Default: `100` (Range: `20` .. `12000`) | How often the delivery queue is checked, in ticks. |
| `pumpBudgetPerTick` | Integer | Default: `8` (Range: `1` .. `128`) | How many queued writes may be delivered in one pass. |
| `maxDeliveryAttempts` | Integer | Default: `6` (Range: `1` .. `20`) | How many times a write is retried before it is set aside as a dead letter for an operator to inspect with /crime debug outbox. |
| `retryBaseDelayTicks` | Integer | Default: `200` (Range: `20` .. `24000`) | First retry delay; doubles on each failure. Must not exceed the maximum. |
| `retryMaxDelayTicks` | Integer | Default: `24000` (Range: `20` .. `1_728_000`) | Ceiling on the retry delay. Must be >= retryBaseDelayTicks. |
| `dedupeRetentionTicks` | Integer | Default: `168_000` (Range: `1200` .. `1_728_000`) | Reserved, no effect in this release: replays are recognised by transaction receipts and record revisions, which do not expire, and nothing writes to the table this would age out. |

### `COMMON` — `[integrations.reputation]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `fineResolutionStatus` | String | Default: `"atoned"` | How a paid fine reads to the village: 'atoned' (made good) or 'apologized' (said sorry). |
| `servedResolutionStatus` | String | Default: `"atoned"` | How a served sentence reads to the village: 'atoned' or 'apologized'. |
| `supersedeWindowTicks` | Integer | Default: `1200` (Range: `0` .. `24000`) | How far back a killing may absorb the assault that preceded it, in ticks. One encounter then reads to the village as one incident -- the killing -- exactly as MCA: Reputation's own detector would have recorded it before MCA: Crime claimed the deed. 0 records the assault and the killing as two separate incidents, which charges the player for both. Ignored when the installed MCA: Reputation does not advertise supersession. |

### `COMMON` — `[townstead]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Master switch for the whole Townstead integration. Off means MCA: Crime never asks Townstead anything, even when it is installed. |
| `respectIncapacity` | Boolean | Default: `true` | Treat a villager Townstead has collapsed, or whose life stage cannot move, as unable to witness, report, flee or be escorted. Off means crime treats a floored villager as an ordinary participant. |
| `protectWorkerAssignments` | Boolean | Default: `true` | Prefer villagers who are not on a Townstead work shift when MCA: Crime needs to draft guards or responders. This can leave a village under its guard target while everyone is at work, which is the intended trade: a settlement that empties its workshops the moment a crime happens reads worse than one that is briefly short of guards. |
| `excludeWorksitesFromTemporaryCells` | Boolean | Default: `true` | Refuse to build a temporary holding cell inside a registered Townstead building. |
| `equipmentProvenance` | Boolean | Default: `true` | Ask where a villager's held item came from before treating it as their own, so a display tool is not dropped as extra loot or counted as an armed villager. On Townstead 0.8.0 and later the display props mark themselves and are recognised through Townstead's own `HandProps` predicate (or its mark, read as data): a marked prop is never turned into loot, evidence or a seized item **whatever this switch says**, because that is item conservation rather than a feature. This switch governs the older work-tool record that Townstead before 0.8.0 needs, a hook into its work-tool ticker that MCA: Crime now applies only to that verified legacy layout. Without either provider the fallback is the equipment-only rule, which never deletes inventory. Needs `equipment_provenance` (satisfied by either the legacy hook or `prop_detection`). |
| `publicReactions` | Boolean | Default: `true` | Let Townstead play its own villager reactions when a crime, an arrest or a release becomes public knowledge. Needs `dispatch_reaction`. |
| `needResponseModifiers` | Boolean | Default: `false` | Let hunger, thirst and fatigue nudge how strongly a villager reacts to a crime. Off by default: it changes detection and threat numbers a server owner has already tuned. |
| `propertyLaw` | Boolean | Default: `false` | Treat marked containers and buildings as property, so taking from one can be a crime with an owner. Ownership is never inferred: a policy exists only because an operator, a datapack or the bounded automatic protection below wrote one, and a container nothing claims answers `UNKNOWN`, which never charges anyone. A taking is attributed only when the container lost exactly what one actor gained in the same tick, in one of four vanilla storage menus (chest, shulker box, hopper, dispenser); anything else is reported as unattributed or unsupported. Also reserves those containers from settlement auto-sourcing. Needs `storage_policy` — provided by MCA: Crime's own `StoragePolicyMixin` since 0.7.4 — and `read_building`. |
| `autoProtectGeneratedProperty` | Boolean | Default: `false` | Derive property policies instead of marking every container by hand. Bounded on purpose: it covers assigned civic facilities whose role is evidence storage or a jail cell, and the recognised building at those anchors -- it never walks the world looking for chests, and never touches a policy an operator wrote. Only meaningful with propertyLaw on. |
| `serviceRestrictions` | Boolean | Default: `false` | Let a settlement refuse services to an outlaw — trade, luxuries, the fence's back room. Four rules, in order: an essential service (food, shelter, care) is never refused; a villager who personally remembers being harmed may refuse, and that refusal fades as the memory decays rather than being cached; an open case this settlement knows about refuses a non-essential service, but only when the subject is wanted, or the service is a luxury and their band is Outlaw — and a fence is exempt from the public rule entirely; standing alone never refuses anything. Surrender, restitution and settling a case are never routed through the decision, so there is always a route back. Needs `read_profession` + `read_schedule`. |
| `communityService` | Boolean | Default: `false` | Offer civic work instead of paying a fine, for one eligible case at a time: help take a wanted outlaw alive, deliver eight iron bars to a village prison desk, return what was taken (needs `propertyLaw`, which is what writes the receipt), or apologise to the residents who remember. The fine is never discounted up front — completion settles the named case through the ordinary fine path, and a failed or cancelled contract leaves the original sentence untouched. `/crime validate` reports this being on while `jail.enableFines` is off, since there would be nothing for the work to replace. Needs `activity_coordination` + `read_schedule` (a claim on an NPC offender, and their schedule so nobody is held to civic work through the night). A villager on a contract is stopped from *starting* a work shift and is never interrupted mid-task. |
| `economyProfiles` | Boolean | Default: `false` | Let a village's Townstead character shape fence prices, fine scales and bounties. Off by default: it makes the same crime cost different amounts in different villages. Three fixed profiles, every multiplier between 0.5x and 2x, and a profile may only select a SMALLER villager purse refill than the one configured -- never a larger one, so no village can mint currency. A settlement whose character cannot be read is priced as an ordinary town, and /crime validate reports that as degraded, not off. |
| `automaticShiftAssignment` | Boolean | Default: `false` | Assign guard shifts through Townstead's own scheduler. Needs `activity_coordination` + `read_schedule`. |
| `chronicleConsequences` | Boolean | Default: `false` | Record public legal consequences no other bridge publishes in Townstead's Chronicles (0.8.0 or later): completed restitution, completed civic service, and a prisoner taken into custody care. When MCA: Reputation is installed but MCA: Crime is not delivering deeds to it, Townstead's own bridge publishes no player deeds at all; this also fills that gap, for deeds the settlement publicly knows about and never for a masked or unwitnessed one. Delivery is at most once (a crash can lose a story, never repeat one) and nothing legal depends on it. Off by default because a written chronicle cannot be unwritten. Needs `chronicle_emit`. The routing table is printed by `/crime debug townstead`. |
| `politicalContext` | Boolean | Default: `false` | Read the faction that holds a settlement, its form, its head and how many offices it fills from Townstead's political system (0.8.0 or later), for /crime debug townstead village. Display only: a Townstead office never grants an MCA: Crime permission by itself. Off by default. |
| `snapshotCacheTicks` | Integer | Default: `20` (Range: `1` .. `200`) | How long a Townstead villager snapshot is reused before it is read again. Snapshots are never persisted; this only bounds how stale one may be inside a tick loop. |
| `activityLeaseTicks` | Integer | Default: `40` (Range: `10` .. `400`) | How long MCA: Crime holds a villager for one enforcement action before the claim lapses. Should be at least as long as snapshotCacheTicks, or a decision can outlive the reading it was made from. The default is four guard scans. |
| `facilitySearchRadius` | Integer | Default: `96` (Range: `16` .. `512`) | How far an automatic arrest may look for an assigned civic facility -- a jail cell, a care room -- before falling back to the ordinary jail ladder. Bounded on purpose: an operator running /crime jail means the jail they assigned wherever it is, but an arrest that could reach any facility in the dimension would teleport prisoners across the map. |

### `COMMON` — `[capitals]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Master switch for the whole Capitals integration. Off means MCA: Crime never asks Capitals anything, even when it is installed, and no royal decree can be issued. |
| `readPlayerWarrants` | Boolean | Default: `true` | Mention in `/crime status` that Capitals itself holds a warrant against you in the capital you are standing in. Read only: such a warrant never makes MCA: Crime's guards challenge anybody. Needs `player_warrants`. |

### `COMMON` — `[capitals.decrees]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `enabled` | Boolean | Default: `true` | Whether a ruler may issue royal decrees at all. |
| `externalWarrants` | Boolean | Default: `true` | Whether a registered civil authority (MCA: Kingdoms' fiscal-enforcement contract) may ask the guards to bring in a debtor (`0.8.2`; config & API parity on `1.21.1 NeoForge`, verified with `mcakingdoms 0.4.0+` on `1.20.1 Forge`). Independent of MCA Capitals and of royal decrees. Off: no new external warrant is accepted and every existing one is kept but not enforced. |
| `durationTicks` | Integer | Default: `72000` (Range: `1200` .. `2_400_000`) | How long a decree stands, in overworld game ticks, counted whether or not the target is online. 72000 is three in-game days. A decree bound to a running sentence does not lapse while that sentence runs. |
| `cooldownTicks` | Integer | Default: `24000` (Range: `0` .. `2_400_000`) | How long after a decree against one player in one village ends (withdrawn, paid, served, lapsed or voided) before another may be issued against them there. 0 allows it at once. |
| `maxOpenPerCapital` | Integer | Default: `8` (Range: `1` .. `64`) | How many decrees one capital may hold open at the same time. |
| `sentenceTicks` | Integer | Default: `6000` (Range: `20` .. `2_400_000`) | The custody term, in online ticks, an arrest on a decree carries at least. 6000 is the five minutes Capitals itself sentences a player to. An arrest that also has charges serves the longer of this and their sentence. |
| `fineAmount` | Integer | Default: `32` (Range: `0` .. `1_000_000`) | The fine, in the active currency's units, that settles a decree at the guard's challenge or with /crime decree pay. 0 means a decree can only be served, never paid. |
| `chronicle` | Boolean | Default: `false` | Write one line into the capital's chronicle when a decree is issued or withdrawn. The line names the ruler, the target, the village and the reason, and nothing else. |
| `chronicleHerald` | Boolean | Default: `false` | Let the capital's herald announce that chronicle line to players in the capital. Only used while chronicle is on. |

### `COMMON` — `[news]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `suspectDisclosure` | Enum | Default: `PUBLICLY_IDENTIFIED` | When a publicly identified suspect may be named in village news correspondence (`PUBLICLY_IDENTIFIED`, `WARRANT_ONLY`, `SENTENCED_ONLY`). Unidentified, lead-only, and internal-lead cases never disclose suspect identity in news. |
| `publicNameAnonymization` | Enum | Default: `NONE` | Whether publicly identified offender names are anonymized in village news and public case listings (`NONE`, `PLAYERS`, `ALL`). |
| `victimDisclosure` | Boolean | Default: `true` | Include the victim display name snapshot in village news notices when known. |
| `showJailLocation` | Boolean | Default: `true` | Include the publicly commissioned holding facility name once a prisoner reaches a jail. |
| `urgentEscapeBypass` | Boolean | Default: `true` | Deliver prisoner escape alerts immediately instead of waiting for the next digest cycle. |

### `COMMON` — `[cases]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `publicRegistryAccess` | Enum | Default: `ALL` | Who may browse village public case registries without an officer commission or operator privileges (`ALL`, `RESIDENTS`, `OFFICERS_ONLY`). |
| `investigationExpiryDays` | Integer | Default: `7` (Range: `1` .. `365`) | In-game days before an unresolved, unidentified lead closes as an inactive investigation. |
| `archiveAfterDays` | Integer | Default: `30` (Range: `1` .. `3650`) | In-game days after closure before a terminal case is marked archived. |
| `reportRetentionDays` | Integer | Default: `30` (Range: `1` .. `365`) | Maximum in-game days filed reports linked to actionable cases are retained before cleanup. |
| `adminConfirmationSeconds` | Integer | Default: `60` (Range: `10` .. `600`) | Seconds a bulk or high-risk administrative case confirmation token remains valid. |
| `postSceneNpcGuardArrests` | Boolean | Default: `true` | Allow loaded village guards to pursue and arrest publicly identified NPC suspects on reported cases even after the live crime scene expires. |

### `CLIENT` — `[client]`

| Key | Type | Default & Bounds | Effect / Notes |
|---|---|---|---|
| `justiceConversations` | `true` | Boolean | Show the village justice action in compatible MCA Conversations cinematic dialogues. |
| `nameColorEnabled` | Boolean | Default: `true` | Color player names by band (Blue/Grey/Red) on their nameplates. |
| `nameColorMode` | Enum | Default: `FULL` | `FULL` recolours the name, but only where it is unstyled, so a nickname or formatting mod keeps its own styling. `PREFIX_ONLY` adds a marker and leaves the name alone. Neutral is never touched either way. |
| `showPlayerCardButton` | Boolean | Default: `true` | Show the reputation player-card button in the inventory screen. |
| `playerCardOpenByDefault` | Boolean | Default: `false` | Open the player card automatically whenever the inventory opens. |
| `showButtonOnMcaScreen` | Boolean | Default: `true` | Add the Crime button to MCA's own villager interaction screen. |
| `crimeButtonAnchor` | Enum | Default: `BOTTOM` | Where the Crime button sits on MCA's interaction screen. `BOTTOM` measures MCA's own widgets and drops in underneath them (stepping one column left if the bottom edge fills up); `TOP_RIGHT` is the corner placement used before 0.5.1, kept for MCA builds whose panel reaches the bottom of the screen. |
| `captiveScreenToggle` | Boolean | Default: `true` | Show the captive panel when you are being held. |
| `confirmHostileActions` | Boolean | Default: `true` | Ask for confirmation before a hostile action. Presentation only: the server validates every action either way. |
| `hudEnabled` | Boolean | Default: `true` | Master switch for the on-screen HUD. Off returns every message to chat. |
| `hudChannelBar` | Boolean | Default: `true` | Show the action channel bar, and why an action broke off. |
| `hudStatusIndicator` | Boolean | Default: `true` | Show Heat and Wanted status. Hidden entirely when you have neither. |
| `hudCustodyIndicator` | Boolean | Default: `true` | Show the remaining jail sentence or captivity time. |
| `hudRestraintPanel` | Boolean | Default: `true` | Show the restraint panel: what is physically worn, how far a struggle has got, and which escape actions are available. Replaces the 0.7.4 renderCuffs, which drew the worn cuffs and gated this panel from the same switch. |
| `renderRestraintPose` | Boolean | Default: `true` | Pose a restrained player's arms behind their back. Presentation only -- turning it off changes nothing the server knows or allows. |
| `renderWornRestraints` | Boolean | Default: `true` | Draw the worn restraint models -- cuffs, shackles, tape and hood -- on a restrained body. Presentation only: a hidden restraint restricts exactly as much as a drawn one. Replaces the 0.7.4 renderCuffs, which named one restraint when there is now a slot for each of head, arms and legs. |
| `renderTether` | Boolean | Default: `true` | Draw the tether between whoever is holding somebody -- an escorting guard, a captor, a chain anchor -- and the subject. Replaces the 0.7.4 renderEscortRope, which named only the escort case of what is now one transport engine. |
| `showNpcMuggingHud` | Boolean | Default: `true` | Show the bar and the hint line while a thief is mugging you. Presentation only -- with it off the mugging still runs, and drawing a weapon still stops it. |
| `hudLayoutVersion` | Integer | Default: `0` (Range: `0` .. `1`) | Managed migration marker. On first load, the former TOP_LEFT default at offsets 4/4 becomes BOTTOM_LEFT. Custom anchor/offset combinations survive. |
| `hudAnchor` | Enum | Default: `BOTTOM_LEFT` | Which screen corner or edge the combined Heat and Sentence panel sits against. BOTTOM_LEFT fits below chat and to the left of the hotbar, scaling down if needed. The panel hides while typing in chat. Other bottom anchors clear the health rows. The channel bar always sits above the hotbar, where the eye already is. |
| `hudOffsetX` | Integer | Default: `4` (Range: `-4096` .. `4096`) | Horizontal nudge inward from the anchored edge, in pixels -- right from a left anchor, left from a right one. Clamped on screen. |
| `hudOffsetY` | Integer | Default: `4` (Range: `-4096` .. `4096`) | Vertical nudge inward from the anchored edge, in pixels -- down from a top anchor, up from a bottom one. Clamped on screen. |
| `maskHidesNameTag` | Boolean | Default: `true` | Hide the nameplate of a player wearing a mask. Presentation only: the server still knows who they are, and turning this off changes nothing but what you see. |
| `sandParticles` | Enum | Default: `NORMAL` | How much dust a sand burst throws up. Presentation only: REDUCED and OFF change nothing the server decides, and a blinded NPC is exactly as blind either way. |
| `patrolWaypointStyle` | Enum | Default: `FULL` | Client visual guidance for active guard patrol waypoints: world beacon + particles + HUD (`FULL`), muted beacon + HUD (`MINIMAL`), HUD tracker only (`HUD_ONLY`), or disabled (`OFF`). |
| `guiStyle` | Enum | Default: `CINEMATIC` | Visual theme for MCA: Crime interfaces and HUD overlays: `CINEMATIC` (charcoal/bronze/parchment RPG UI) or `VANILLA` fallback. |
| `guiBackgroundOpacity` | Double | Default: `0.45` (Range: `0.0` .. `0.9`) | Dimming opacity behind `CINEMATIC` screens so the world remains visible behind them. |
| `guiAnimations` | Boolean | Default: `true` | Enable smooth transitions and focus highlights in `CINEMATIC` screens and notifications. |
| `guiReducedMotion` | Boolean | Default: `false` | Accessibility setting to snap transitions immediately while keeping `CINEMATIC` visuals. |
| `guiSounds` | Boolean | Default: `true` | Play subtle UI interaction and legal notice audio cues in `CINEMATIC` screens. |
| `guiSoundVolume` | Double | Default: `0.55` (Range: `0.0` .. `1.0`) | Master volume multiplier for MCA: Crime UI and notification audio cues. |
| `hudScale` | Double | Default: `1.0` (Range: `0.5` .. `1.75`) | Scale multiplier for HUD panels and legal notification toasts. |
| `hudOpacity` | Double | Default: `0.90` (Range: `0.25` .. `1.0`) | Opacity multiplier for HUD plates and legal notification toasts. |
| `notificationsEnabled` | Boolean | Default: `true` | Show consolidated non-intrusive legal status and case notification toasts on the HUD. |
| `notificationDurationSeconds` | Double | Default: `4.5` (Range: `1.5` .. `12.0`) | Seconds each consolidated notification toast remains visible on the HUD. |

## Multiplayer preset for supervised prisons

The [multiplayer example](examples/village-justice-multiplayer.toml) enables prison visits, petitions,
repair contracts, rounds and daily news. Prison management stays with operators. The preset leaves automatic
construction, meal consumption, desk keys, fine assistance, deposits and repeat-offense escalation off.

Stop the server and back up the world and configuration. Merge the listed keys into the existing sections
of `config/mcacrime-common.toml`. Keep unrelated settings and avoid duplicate TOML tables. Check
`/gamerule mcaCrimeUseWorldRules` and the news rules after restart. For an existing save, review
`/crime facility migration`, `/crime facility jails all` and the world's commissioning and placement
policies on a copy first. The preset does not rewrite those saved choices or settle existing obligations.
