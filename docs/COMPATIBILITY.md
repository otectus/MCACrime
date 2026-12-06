# Compatibility & Companion Integrations

MCA: Crime isolates every external mod integration behind reflective bridges and soft capability contracts (`compat/*`). Even if a companion mod updates its package layout, changes versions, or is added/removed mid-playthrough, MCA: Crime degrades gracefully instead of crashing your world.

Run `/crime debug integrations`, `/crime debug compat`, and `/crime debug mca` (level `2`) at any time to verify active handshakes.

---

## Companion Mod Matrix

| Companion Mod (`modid`) | Role in Ecosystem | Fallback if Absent |
|---|---|---|
| **MCA Reborn** (`mca`) | **Required.** Villagers, guards, families, villages, mail, Blueprint | Cannot launch without `mca` |
| **GeckoLib** (`geckolib`) | **Required.** Shaped disguise mask armor models | Cannot launch without `geckolib` |
| **MCA: Reputation** (`mcareputation`) | Single-producer incident tracking, village gossip, restitution & forgiveness | Built-in per-village standing store (`CrimeWorldData`) |
| **Townstead** (`townstead`) | Civic facilities (`guardhouse`, `infirmary`, `notice_board`), shift protection, container property law, civic service, Chronicles & news, economy profiles | Standard village facilities, temporary holding cells, emerald/coin fines |
| **MCA: Quests** (`mcaquests`) | Adds repeatable `mcacrime:bounty_board` quest (`mca:guard`) & quest gating | Standard `/crime guard board` and `/crime collectbounty` |
| **MCA Capitals** (`mcacapitals`) | Ruler Royal Decrees via guard/court menu & `/crime decree` | Royal decree menu/commands cleanly report no ruling authority |
| **MCA: Kingdoms** (`mcakingdoms` `0.4.0+`) | External Kingdom debtor warrant enforcement | External warrant bridge idle; normal decrees still function |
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
- **Tag bridging:** `data/locks/tags/items/lock_picks.json` (and `tags/item/lock_picks.json` on 1.21.1) also recognizes `mcacrime:lockpick`.

---

## Epic Fight, `efmca`, `mcea` & `mcaefcompat`

Using **Epic Fight** alongside MCA Reborn (typically paired with `efmca`, `mcea`, or `mcaefcompat` so MCA villagers/guards use Epic Fight combat animations) requires attention to two behaviors:

1. **Duplicate/Delayed Hit Attribution:** Epic Fight dispatches weapon swing animations asynchronously before/alongside `LivingHurtEvent`. Attacking an innocent villager in Combat Mode can sweep multiple nearby villagers into range—keep `[detection.minorHarm]` (`minorHarmMaxDamage = 2.0`, `enableMinorHarmForgiveness = true`) enabled, or tune `minorHarmMaxVictimsPerWindow` (`3` default) upward if wide sweeping blades catch crowds!
2. **Weapon Detection:** If a custom Epic Fight weapon mod does not extend standard vanilla `SwordItem`/`AxeItem`, add its item IDs or tags to `#mcacrime:weapons` or `[weapons].whitelist` so weapon checks and mugging deterrence recognize it cleanly.
3. **Camera Lock & Captive/Guard Screens:** Because Epic Fight alters player pose/camera state, if a captive screen or guard challenge interrupts a fight, use `J` (Situation/Captive Panel) or the bound **Reopen Guard Challenge** keybind rather than switching Epic Fight combat mode mid-escort.

---

## Townstead Integration Matrix (`townstead`)

MCA: Crime supports **legacy Townstead** (`<= 0.7.x`) and **Townstead `0.8.0+` / `0.8.1`** (verified via `townstead081Jar` paired with MCA `7.7.1-beta.6+1.20.1` and `7.8.0-beta.1+1.21.1`), controlled individually under `[townstead]`. Everything defaults to safe read-only / non-economy-inflating behavior unless opted in.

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
- **Single-Producer Handshake:** When `[integrations].enableReputation = true`, MCA: Crime negotiates ownership at server startup so MCA: Reputation does **not** duplicate villager assault or killing charges (`holds detection authority = true`).
- **Two-Way Safety:** `mirrorReputationFallback = true` mirrors score updates back into Crime's built-in village store (so removing MCA: Reputation later preserves town standing), while `suppressLocalVillagePenalty = true` prevents double penalties.
- **Amends & Supersession:** Paying fines or finishing jail sentences marks incidents `atoned` (`fineResolutionStatus` / `servedResolutionStatus`), and killing a villager within `supersedeWindowTicks` (`1200` ticks) merges the preceding assault incident into one murder record just like native Reputation!
- **Queued Outbox (`replayPendingOperations = true`):** If a companion mod is temporarily absent or a cross-mod write fails, operations queue reliably (`maxDeliveryAttempts = 6`) and appear in `/crime debug outbox` rather than being silently lost.

### MCA Capitals (`mcacapitals`) & MCA: Kingdoms (`mcakingdoms`)
- **Royal Decrees (`[capitals.decrees]`):** Rulers of an MCA Capitals settlement can issue, withdraw, or view decrees from any town Guard / court officer's **Crime** menu or via `/crime decree` without OP permissions. Notice `/crime debug capital` inspects capital **execution sentencing**, whereas `/crime debug capitals` inspects the **MCA Capitals** monarchy mod!
- **External Warrants (`0.8.2` / `0.9.0`):** `[capitals.decrees].externalWarrants = true` lets **MCA: Kingdoms (`0.4.0+`)** register debtor warrants through Crime's guard enforcement pipeline independently of whether MCA Capitals itself is installed.

### Exposure (`exposure`) & Blueprint Prisons (`mca`)
- **Exposure:** Verified only against **Exposure `1.7.7` on Minecraft 1.20.1 Forge** (`evidence.exposureAdapter = true`). On **1.21.1 NeoForge**, Exposure currently lacks a verified NeoForge capture adapter (`/crime evidence status` prints `unverified`), so photographs still attach cleanly as claim items without frame verification.
- **MCA Blueprint Prisons:** Both `mcacrime:reinforced_bars` & `mcacrime:reinforced_bars_gap` are tagged in `#mca:iron_bars`, and `mcacrime:cell_door` is tagged in `#mca:iron_doors`. Remember MCA Blueprint requires **8 bars + 1 door + 1 vanilla Minecraft bed** (`Bunk` does not count!), and on **MCA `7.7.36+` (1.21.1)** those bars/door must sit *inside* the floor cell footprint rather than recessed into the outer wall layer.

---

## Optional Client & Gameplay Adapters (`optionalAdaptersEnabled`)

When `[compatibility].optionalAdaptersEnabled = true`, startup detects and logs (`reportAdapterVersions = true`) optional integrations such as foreign accessory/container adapters (`ExternalInventoryAdapters` for Curios, Cosmetic Armor Reworked, Sophisticated Storage), magic mana drain under **Silence** (`ManaDrainAdapters` for Iron's Spells 'n Spellbooks, `manaDrainPerTick = 0.005`), and downed/revive mod compatibility states (`PlayerReviveAdapter`). Nether, End, and underground roofed villages are also supported across cell building, jail commissioning, patrol waypoints, guard tasks, and village ransoms. All protocol sync between server and client runs over **Network Protocol `"24"`** (`ServerRulesS2CPacket`, Dossier/Bail/Custody/Guide packets), ensuring servers remain authoritative at all times.
