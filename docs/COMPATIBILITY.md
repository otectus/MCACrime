# Compatibility & Companion Integrations

MCA: Crime isolates every external mod integration behind reflective bridges and soft capability contracts (`compat/*`). Even if a companion mod updates its package layout, changes versions, or is added/removed mid-playthrough, MCA: Crime degrades gracefully instead of crashing your world.

Run `/crime debug integrations`, `/crime debug compat`, and `/crime debug mca` (level `2`) at any time to verify active handshakes.

---

## Companion Mod Matrix

| Companion Mod (`modid`) | Role in Ecosystem | Fallback if Absent |
|---|---|---|
| **MCA Reborn** (`mca`) | **Required.** Villagers, guards, families, villages, mail, Blueprint | Cannot launch without `mca` |
| **GeckoLib** (`geckolib`) | **Required.** Shaped disguise mask armor models | Cannot launch without `geckolib` |
| **MCA: Reputation** (`mcareputation`) | Single-producer incident tracking, village gossip, restitution & forgiveness (`1.0.1` uses `McaReputationApi.isIntegrationEnabled` without null-server `resolve()` probe spam) | Built-in per-village standing store (`CrimeWorldData`) |
| **MCA: Mob Compatibility** (`mcamobcompat`) | `MobCompatibilityBridge` filters hidden `mcamobcompat_proxy` villagers, recognizes active non-hostile bridged residents & guards with canonical character UUIDs in case records, and reads modded animal ownership | Only native MCA villagers, guards, and configured entity tags are tracked |
| **Townstead** (`townstead`) | Civic facilities (`guardhouse`, `infirmary`, `notice_board`), shift protection, container property law, civic service, Chronicles & news, economy profiles | Standard village facilities, temporary holding cells, emerald/coin fines |
| **MCA: Conversations** (`mcaconversations`) | Optional (`ConversationsClientBridge` preserves and restores open dialogue screens across Crime interaction menus) | Standard MCA `InteractScreen` fallback |
| **MCA: Quests** (`mcaquests`) | Adds repeatable `mcacrime:bounty_board` quest (`mca:guard`) & quest gating | Standard `/crime guard board` and `/crime collectbounty` |
| **MCA Capitals** (`mcacapitals`) | Ruler Royal Decrees via guard/court menu & `/crime decree` | Royal decree menu/commands cleanly report no ruling authority |
| **MCA: Kingdoms** (`mcakingdoms` `0.4.0+`) | External Kingdom debtor warrant enforcement (`0.4.0+` verified on `1.20.1 Forge`; config & API parity on `1.21.1 NeoForge`) | External warrant bridge idle; normal decrees still function |
| **Numismatic Overhaul** (`numismaticoverhaul`) | Coin fines, bribes, ransoms, bounties & Fence payments (`0.9.0` adds full `2.0.2+` breakdown & stack conversion) | Physical `minecraft:emerald` (or configured `currencyItem`) |
| **Locks Reforged** (`locks`) | Foreign lock coexistence (`1.7.3`–`1.8.3` verified) + optional Fence stock of Locks Reforged picks/locks | Native Padlock, Key, Key Mold, Key Ring & Lockpick system |
| **Iron's Spells 'n Spellbooks** (`irons_spellbooks`) | Optional Silence mana drain via reflective `ManaDrainAdapters` (`1.20.1` & `1.21.1`) | Gags mute voice/commands cleanly without requiring magic mods |
| **Curios / Cosmetic Armor / Sophisticated Storage** | Optional external slot & container adapters (`ExternalInventoryAdapters`) for frisking and lock/property checks | Standard vanilla + native armor/hand inventories |
| **PlayerRevive** (`playerrevive`) | Optional downed/incapacitated state recognition (`PlayerReviveAdapter`) | Standard vanilla death confirmation at tick end |
| **Exposure** (`exposure` `1.7.7`) | Captures verified server-side photograph frame metadata on `/crime evidence attach` (**1.20.1**) | Photos still attach cleanly as claim items without frame verification |
| **Epic Fight** (`epicfight` + `efmca`/`mcea`) | Combat swing/damage routing and guard aggro compatibility | Standard Forge/NeoForge LivingHurt & AttackEntity handling |
| **Cuffed** (`cuffed`) | Optional compatibility & design provenance (`WARN` on coexistence by default) | Native restraints, chains, keys & devices work fully standalone |

---

## Cuffed Provenance & Coexistence

MCA: Crime `0.7.5+` natively integrates its own adapted **Cuffed** restraint, key, lock, chain-tether, pillory, guillotine, gallows, cord-snare, dunk/bunk, lockpick, and reinforced prison mechanics (derived from *Cuffed* by Lazr Productions under **GPL-3.0**; see `CREDITS.md` in the mod root). As of **`0.9.1+`**, all textures in MCA: Crime are 100% original MCA: Crime artwork (zero Cuffed textures remain anywhere in the mod).

- **Do not assume you need Cuffed installed:** Installing both side by side is not required, and `[compatibility].cuffedCoexistence` defaults to `"WARN"` to log a clear startup warning if `cuffed` is also present.
- All mechanics live natively under the `mcacrime:` namespace, avoiding duplicate recipes, conflicting keybinds, or competing block/entity tags unless explicitly configured.

---

## Locks Reforged (`locks`)

- **`foreignLockPolicy` (`"REFUSE"` by default):** If a chest/door already carries a Locks Reforged lock, MCA: Crime refuses to stack a second lock onto the same block so players can never permanently lock themselves out between two mods.
- **`locksReforgedFenceTrades` (`true` by default):** When `locks` is installed, Fences automatically read `#mcacrime:fence_sells` and `#mcacrime:fence_buys` including `locks:wood_lock_pick` through `locks:netherite_lock_pick`, `locks:master_key`, `locks:key_blank`, and Locks Reforged locks/keys!
- **Tag bridging:** `data/locks/tags/items/lock_picks.json` (and `tags/item/lock_picks.json` on `1.21.1`) also recognizes `mcacrime:lockpick`.

---

## Epic Fight, `efmca`, `mcea` & `mcaefcompat`

Using **Epic Fight** alongside MCA Reborn (typically paired with `efmca`, `mcea`, or `mcaefcompat` so MCA villagers/guards use Epic Fight combat animations) requires attention to two behaviors:

1. **Single-Charge Multi-Hit Deduplication & Sweep Handling:** On **1.20.1 Forge**, Epic Fight multi-hit weapon animations that fire repeated hurt events within one swing window are deduplicated per swing (`SwingStamp`) so one swing never double-penalizes Karma or Heat. Attacking an innocent villager in Combat Mode can still sweep nearby bystanders into range—keep `[detection.minorHarm]` (`minorHarmMaxDamage = 2.0`, `enableMinorHarmForgiveness = true`) enabled, or tune `minorHarmMaxVictimsPerWindow` (`3` default) upward if wide sweeping blades catch crowds!
2. **Weapon Detection & Thief Defense Parity:** `[villageJustice].thiefCombatPolicy` and `CombatExemptionProvider` allow lawful defense against Street Thieves uniformly across Epic Fight and vanilla combat; if a custom Epic Fight weapon mod does not extend standard vanilla `SwordItem`/`AxeItem`, add its item IDs or tags to `#mcacrime:weapons` or `[weapons].whitelist`.
3. **Camera Lock & Captive/Guard Screens:** When opening a Guard Challenge, Crime Interaction, Lockpick, or Captive screen mid-combat on **1.20.1 Forge**, `releaseCombatUseState` releases item-use and key grab state automatically so camera and pose do not remain stuck. If a guard challenge interrupts a fight, you can also use `J` (Situation/Captive Panel) or the bound **Reopen Guard Challenge** keybind.

---

## Townstead Integration Matrix (`townstead`)

MCA: Crime supports **legacy Townstead** (`<= 0.7.x`) and **Townstead `0.8.0+` / `0.8.x`** (verified through Townstead `0.8.2` with MCA `7.7.5+1.20.1` and `7.8.4+1.21.1`), controlled individually under `[townstead]`. Everything defaults to safe read-only / non-economy-inflating behavior unless opted in.

| `[townstead]` Option | Default | What It Integrates | Known Behavior / Limits |
|---|---|---|---|
| `enabled` | `true` | Master Townstead bridge toggle | Disables all Townstead hooks cleanly if `false` |
| `respectIncapacity` | `true` | Collapsed / incapacitated villagers cannot witness, report, flee, or be escorted | Relies on Townstead injury/incapacity state |
| `protectWorkerAssignments` | `true` | Guard drafting avoids pulling villagers mid-shift | May leave guard counts slightly below target during busy work shifts |
| `excludeWorksitesFromTemporaryCells` | `true` | Refuses to construct arrest cages inside recognized Townstead buildings | Falls back to open clear ground (`holdingCellSearchRadius`) |
| `equipmentProvenance` | `true` | Tracks Townstead equipment provenance when handling confiscated/returned items | Only applies when equipment provenance metadata exists |
| `publicReactions` | `true` | Emits `townstead:alarmed`, `concerned`, `relieved`, `pleased` via `townstead/reaction_bindings/default.json` | Requires Townstead `0.8.0+` reaction bus; safe no-op on legacy builds |
| `needResponseModifiers` | `false` | Hunger/thirst/fatigue nudge witness awareness and resistance | Off by default so vanilla crime tuning remains predictable |
| `propertyLaw` / `autoProtectGeneratedProperty` | `false` | Respects Townstead private/building ownership on containers (`#mcacrime:lockable_blocks`); `/crime property` adds manual overrides | Does not blindly scan every chunk chest—only registered buildings / facility anchors |
| `serviceRestrictions` & `communityService` | `false` | Enables Townstead **Civic Service** sentences instead of pure cell confinement (`/crime service`) | Requires `townstead` village building/role infrastructure |
| `economyProfiles` | `false` | Scales fence prices, fines, and bounties (`0.5x–2.0x`) by Townstead village character; only shrinks or caps thief purse refills | Degrades cleanly to `1.0x` normal town pricing if unreadable |
| `automaticShiftAssignment` | `false` | Coordinates Townstead guard work shifts automatically with `/crime duty` | Off by default to avoid unexpected guard schedule rewrites |
| `chronicleConsequences` | `false` | Emits **Chronicle** headlines (`civic_service_completed`, arrests, etc.) into village news | Feeds `/mca mail` when both mods' chronicle systems are active |
| `politicalContext` | `false` | Displays faction/government/office summary in `/crime debug townstead village` | Strictly read-only display; does **not** grant royal decree permissions (MCA Capitals owns decree authority) |

> [!NOTE]
> **Townstead Guardhouse Recognition:** Custom or modified Townstead guardhouses/barracks must satisfy Townstead's own structure rules (including expected bed/post markers) to be adopted via `/crime facility recognise`. Inspect issues with `/crime facility validate` and `/crime debug townstead village`.

---

## MCA: Reputation (`mcareputation`), Quests, Capitals & Kingdoms

### MCA: Reputation (`mcareputation`)
- **Single-Producer Handshake:** When `[integrations].enableReputation = true`, MCA: Crime negotiates ownership at server startup so MCA: Reputation does **not** duplicate villager assault or killing charges (`holds detection authority = true`). If MCA: Reputation sets `enableCrimeIntegration = false` and refuses `mcacrime:*` writes, MCA: Crime automatically withdraws single-producer ownership (`companionAcceptsWrites = false`) and applies its built-in local standing penalties so villager harm is never silently dropped.
- **Two-Way Safety:** `mirrorReputationFallback = true` mirrors score updates back into Crime's built-in village store (so removing MCA: Reputation later preserves town standing), while `suppressLocalVillagePenalty = true` prevents double penalties.
- **Amends & Supersession:** Paying fines or finishing jail sentences marks incidents `atoned` (`fineResolutionStatus` / `servedResolutionStatus`), and killing a villager within `supersedeWindowTicks` (`1200` ticks) merges the preceding assault incident into one murder record just like native Reputation!
- **Queued Outbox (`replayPendingOperations = true`):** If a companion mod is temporarily absent or a cross-mod write fails, operations queue reliably (`maxDeliveryAttempts = 6`) and appear in `/crime debug outbox` rather than being silently lost.

### MCA Capitals (`mcacapitals`) & MCA: Kingdoms (`mcakingdoms`)
- **Royal Decrees (`[capitals.decrees]`):** Rulers of an MCA Capitals settlement can issue, withdraw, or view decrees from any town Guard / court officer's **Crime** menu or via `/crime decree` without OP permissions. Notice `/crime debug capital` inspects capital **execution sentencing**, whereas `/crime debug capitals` inspects the **MCA Capitals** monarchy mod!
- **External Warrants (`0.8.2` / `0.9.0`):** `[capitals.decrees].externalWarrants = true` lets **MCA: Kingdoms (`0.4.0+`)** register debtor warrants through Crime's guard enforcement pipeline independently of whether MCA Capitals itself is installed (verified on `1.20.1 Forge`; config & API parity ready on `1.21.1 NeoForge`).

### Exposure (`exposure`) & Blueprint Prisons (`mca`)
- **Exposure:** Verified only against **Exposure `1.7.7` on Minecraft 1.20.1 Forge** (`evidence.exposureAdapter = true`). On **1.21.1 NeoForge**, Exposure currently lacks a verified NeoForge capture adapter (`/crime evidence status` prints `unverified`), so photographs still attach cleanly as claim items without frame verification.
- **MCA Blueprint Prisons:** Both `mcacrime:reinforced_bars` & `mcacrime:reinforced_bars_gap` are tagged in `#mca:iron_bars`, and `mcacrime:cell_door` is tagged in `#mca:iron_doors`. Remember MCA Blueprint requires **8 bars + 1 door + 1 vanilla Minecraft bed** (`Bunk` does not count!), and on **MCA `7.7.36+` (1.21.1)** those bars/door must sit *inside* the floor cell footprint rather than recessed into the outer wall layer.

---

## Village Generator & Worldgen Compatibility (`0.9.7` / `1.0.1`)

MCA: Crime discovers villages from both verified `StructureStart` callbacks and MCA village geometry, reconciles structure identity with MCA village IDs as towns form or merge, and places biome-, terrain-, and style-matched two-story permanent jails using data-driven rules (`data/<ns>/mcacrime/village_rules/*.json` and `jail_templates/*.json`), `[jail].villageWhitelist` / `villageBlacklist`, and 2-block-thick natural substrate validation without touching worldgen worker threads.

### Verified Village Overhaul & Structure Packs

| Pack / Provider | Forge `1.20.1` Verified Build & Result | NeoForge `1.21.1` Verified Build & Result | Style / Notes |
|---|---|---|---|
| **Vanilla** (`5` styles) | Commissioned across seeds `101`/`202`/`303` (`15/15`) | Commissioned across seeds `101`/`202`/`303` (`15/15`) | Matching `plains`, `desert`, `savanna`, `snowy`, `taiga` standard/compact jails |
| **TONI's Better Villages** + Structure Lib | `tonisvillages-1.0.0-forge-1.20.1.jar` + `tonistructures-1.2.1` — `5/5` (`101`), `3/3` (`202`), `3/3` (`303`) | `tonisvillages-1.0.0-neoforge-1.21.1.jar` + `tonistructures-1.2.1` — `5/5` (`101`), `3/3` (`202`), `3/3` (`303`) | Handles non-jigsaw `McPiece` variants & outer plots reliably |
| **Better Villages** (`bettervillage`) | `3.3.1-all` + `libraryferret 4.0.0` (`3/3`) | `3.3.1` + `libraryferret 4.0.0` (`2/2`) | Reuses vanilla IDs; local architecture matching |
| **ChoiceTheorem's Overhauled Village (CTOV)** | `[forge]ctov-3.4.14` + `lithostitched 1.4.12` (`2/2`, plains + large desert) | `[neoforge]ctov-1.21.1-3.6.4` + `lithostitched 1.8.1` (`1/1`, plains; underground target not found on seed `101`) | Multi-pass stride plot discovery reaches large outer perimeters |
| **Towns and Towers** (`t_and_t`) | `Towns-and-Towers-1.12` + `cristellib 1.1.6` (`3/3`, incl. `village_snowy_taiga` & `village_ocean`; piglin excluded) | `t_and_t-1.13.11` + `cristellib 3.1.7` (`2/2`, `village_snowy_taiga` & `village_ocean`; piglin excluded) | `WATERFRONT` pier/boardwalk placement on ocean villages |
| **Integrated Villages** (`integrated_villages`) | `1.4.0+1.20.1-forge` + `integrated_api` + `supplementaries` + `create` (cabin & mangrove commissioned; `airship_village` denied construction by default in `1.0.1`) | **Unverified at NeoForge runtime** (1.21.1 `supplementaries`/`create` QA jars absent; `airship_village` rule & terrain checks verified in unit tests) | `integrated_villages:airship_village` defaults to `"deny_construction": true` while retaining `sky` / `SKY` inspection metadata |
| **Repurposed Structures** | `7.1.25+1.20.1` (`1/1` badlands; Nether crimson excluded) | `7.5.22+1.21.1` (`1/1` badlands; Nether crimson excluded) | Overworld variants commissioned; Nether crimson excluded |
| **Luki's Grand Capitals** | `lukis-grand-capitals-1.1.3.jar` (`2/2`) | `lukis-grand-capitals-1.1.3.jar` (`2/2`) | Exempts road/street pools via `single_giant_piece_box` / road rules |
| **Terralith** | `Terralith_1.20.x_v2.5.4.jar` (`2/2`, fortified plains/desert) | `Terralith_1.21.1_v2.6.2_Neoforge.jar` + `lithostitched 1.8.1` (`1/1`) | Fortified settlement bounds detected safely |
| **Moog's Missing Villages** (`mmv`) | `2.3.0` + `MoogsStructureLib 4.1.1` (`2/2` jungle stilts & swamp) | `2.3.1` + `MoogsStructureLib 4.1.1` (`1/1` jungle stilts) | Biome/waterfront templates matched |
| **CherryVillage** (`cherry_village`) | `1.0.0-Forge` (`1/1`) | `1.0.0-NeoForge` (`1/1`) | Native `cherry_watchhouse` / cherry palette |
| **Epic Structures: Villages** | `epic-structures-villages-2.0.1.jar` (`2/2`) | `epic-structures-villages-2.0.1.jar` (`1/1`) | Standard vanilla IDs honored |
| **Sky Villages** (`skyvillages`) | `1.0.4` (`1/1` docked cleanly at `Y=230`) | `1.0.6` (`1/1` docked cleanly at `Y=230`) | Cantilevered sky landing beside sky bridges |
| **Underground Villages** (`underground_villages`) | `2.1.0` — seed `101` zombie village deferred (`DEFERRED_ABANDONED`); seed `202` living cave (`1/1` at `Y=-16`) | `4.0.3` — seed `101` zombie deferred; seed `202` living cave (`1/1` at `Y=-16`) | Living cavern villages commissioned underground |
| **Stoneholm** (`underground_village`) | `1.5.7` + `cloth-config 11.1.136` (`1/1`) | **No 1.21.1 NeoForge build in test set** | Optional abandoned wings do not falsely defer living cities |
| **Lio's Spiral Tower Villages** (`lios_outlandish_villages`) | `spiral_tower_village-0.0.5.jar` (`2/2`: inland + `_sea` waterfront) | `spiral_tower_village-0.0.5.jar` (`1/1` inland) | Separate `surface` & `waterfront` rules |
| **Ender Villages** (`endervillages`) | **Upstream packaging defect:** `3.0.1-1.20.1.jar` ships Java 21 classfile `65.0` (fails Java 17 Forge boot) | `2.0-1.21.1.jar` (`1/1` End village at `(-282, 61, -1035)`) | `END` elevation keeps end-island support |
| **Underwater Village** (`underwater_village`) | `1.0.2-forge` (`0/0` excluded) | `1.0.2-neoforge` (`0/0` excluded) | 0-villager decorative ruins excluded by rule |

### Village Coexistence (Chef's Delight, Bountiful, Waystones & Companion Mods)

- **Chef's Delight (`chefsdelight`), Bountiful (`bountiful`), Waystones (`waystones`), Guard Villagers (`guardvillagers`), MCA: Mob Compat, Townstead, MCA Capitals (`1.20.1`), More Villagers (`1.20.1`):** Tested together in `mixed-coexistence` (`3/3` commissioned jails on both Forge `1.20.1` and NeoForge `1.21.1`) plus A/B vanilla runs (`Crime OFF` vs `Crime ON`). MCA: Crime caused **zero suppression** of Chef's Delight kitchens, Bountiful bounty boards, or Waystones (Forge vanilla `101` `2`/`2` Chef's pieces and `1`/`1` Bountiful pieces; NeoForge vanilla `101` `4`/`4` Chef's and `6`/`6` Bountiful pieces with Crime OFF and ON).
- **Upstream TONI's Limitation:** Under `tonisvillages-1.0.0`, Chef's Delight and Bountiful piece counts remained `0` **even with MCA: Crime removed** because TONI's replaces vanilla village template pools upstream without injecting optional compatibility pools.

---

## Optional Client & Gameplay Adapters (`optionalAdaptersEnabled`)

When `[compatibility].optionalAdaptersEnabled = true`, startup detects and logs (`reportAdapterVersions = true`) optional integrations such as foreign accessory/container adapters (`ExternalInventoryAdapters` for Curios, Cosmetic Armor Reworked, Sophisticated Storage), magic mana drain under **Silence** (`ManaDrainAdapters` for Iron's Spells 'n Spellbooks, `manaDrainPerTick = 0.005`), downed/revive mod compatibility states (`PlayerReviveAdapter`), and **MCA: Mob Compatibility** (`MobCompatibilityBridge`). Nether, End, and underground roofed villages are also supported across cell building, jail commissioning, patrol waypoints, guard tasks, and village ransoms. All protocol sync between server and client runs over **Network Protocol `"31"`** (`ServerRulesS2CPacket`, `ActionMenuS2CPacket`, `BountyEscortStatusS2CPacket`, Dossier/Bail/Custody/Case/Guide packets), ensuring servers remain authoritative at all times.

## Prison recognition

MCA and Townstead have independent building records. A manual Crime assignment with no Townstead link can still be valid. For an adopted MCA prison, restoration requires an available MCA village with one matching prison at the original bounds. A missing provider or incomplete read cannot establish demolition. Crime bunks are separate from MCA's vanilla bed requirement.
