# Getting Started with MCA: Crime

**MCA: Crime** (`mcacrime`) adds a complete law, justice, custody, disguise, lock-security, and criminal underworld simulation on top of **MCA Reborn** villages. Villagers notice, remember, investigate, gossip, flee, testify, or summon Town Guards, while players can live as honest deputies, petty pickpockets, masked highwaymen, or hunted outlaws.

Every subsystem runs server-side with live configuration syncing (`protocol "27"`), the **`CINEMATIC`** medieval-fantasy UI theme (switchable live to `VANILLA` via `guiStyle`), consolidated legal HUD notifications (`crime_notifications`), a craftable **Field Guide**, optional deep integration with companion MCA & RPG mods, and full per-world rule overrides.

---

## Requirements & Supported Platforms

**MCA: Crime must be installed on both the server and the client** (`side = BOTH`). Servers enforce all legal state, Karma, Heat, custody, lock ownership, and jails; clients render HUD meters, restraints, masks, and screens.

| Requirement | Minecraft 1.20.1 (Forge) | Minecraft 1.21.1 (NeoForge) | Side |
|---|---|---|---|
| **Mod Version** | `1.0.1` | `1.0.1` | Both |
| **Java** | Java 17 | Java 21 | Both |
| **Mod Loader** | Minecraft Forge `47.4.10+` (`[47,)`) | NeoForge `21.1.248+` (`[21.1.248,21.2)`) | Both |
| **MCA Reborn (`mca`)** | `[7.6, 8)` *(7.6.20–7.7.2 probed; 7.6 requires Architectury)* | `[7.7, 8)` *(7.7.0–7.8.0-beta.1 probed; 7.7.36+ floor-footprint Blueprint scan; no Architectury required)* | Both |
| **GeckoLib (`geckolib`)** | `[4.8.3, 5)` *(required for shaped mask models)* | `[4.8.3, 5)` *(required for shaped mask models)* | Both |

### Optional Companion Mods

| Companion Mod | What It Unlocks | Notes |
|---|---|---|
| **MCA: Reputation** (`mcareputation`) | Public gossip incidents, single-producer assault/kill tracking, restitution & amends | Handshake negotiates detection ownership automatically |
| **MCA: Mob Compatibility** (`mcamobcompat`) | Recognizes active bridged residents & guards with canonical character UUIDs in case records, skips hidden proxy entities, and honors modded animal ownership (`MobCompatibilityBridge`) | Only native MCA villagers, guards, and configured entity tags are tracked |
| **Townstead** (`townstead`) | Guardhouse/watchtower/infirmary/notice-board roles, container ownership law, civic service, Chronicles & news | Works with both legacy Townstead and 0.8.0+ |
| **MCA: Quests** (`mcaquests`) | Crime-aware quest gating and guard Bounty Board quests | Adds repeatable `mcacrime:bounty_board` quest |
| **MCA Capitals** (`mcacapitals`) | Ruler Royal Decrees (bounties, wanted status, exile) via UI or `/crime decree` | Authority resolved dynamically from ruler state |
| **MCA: Kingdoms** (`mcakingdoms` `0.4.0+`) | External Kingdom warrant sync via `[capitals.decrees].externalWarrants` | Verified on `1.20.1 Forge` (`0.4.1`); **unavailable on `1.21.1 NeoForge`** |
| **Numismatic Overhaul** (`numismaticoverhaul`) | Gold/silver/bronze coin fines, bail, bribes, ransoms, bounties & fence payouts (`emerald -> numismatic -> item`) | 0.9.0 supports Numismatic Overhaul `2.0.2+` and native stack conversion |
| **Locks Reforged** (`locks`) | Native bridge for lockpicking integration (`1.8.3` supported) and optional Fence lockpick stock | Native pick mechanic also works standalone |
| **Exposure** (`exposure`) | Capture verified photograph metadata when attaching photo evidence to `/crime evidence` | Verified on **1.20.1 (`1.7.7`)**; attaches as claim item on 1.21.1 |
| **Epic Fight** (`epicfight` + `efmca`/`mcea`/`mcaefcompat`) | Melee combat event & guard pursuit compatibility | See [Compatibility & Integrations](COMPATIBILITY.md) |
| **Cuffed** (`cuffed`) | Optional companion integration / shared prison-restraint design lineage | Native restraints, locks & devices work standalone without Cuffed installed |

---

## Controls & Keybinds

Open **Options → Controls → Key Binds → MCA: Crime** to rebind any key.

| Control / Input | Default Key / Action | What It Does |
|---|---|---|
| **Open your record** (`CaseRegistryScreen`) | `K` | Opens the **Case Registry** (`CaseRegistryScreen`) with **Village Docket**, **My Reports**, **My Record** (your Karma, Band, Heat, warrants & cases), and **Jails & History**. |
| **Situation / Captive Panel** | `J` | When held/restrained, opens the **Captive Panel** (struggle, break free, check sentence, call for help). When free, opens your **Self Panel** (pay fine, surrender to a nearby guard, apply self-restraints, inspect bail/service). |
| **Reopen Guard Challenge** | *Unbound* | Reopens an active guard confrontation banner or challenge dialogue if you closed it while still nearby. |
| **Open Crime Menu** | *Unbound* | Opens the Crime menu directly for the MCA villager under your crosshair. |
| **MCA Interaction Screen** | **Crime…** / **Crime** button | Primary way since 0.8.1 to pickpocket, intimidate/mug, report a crime, hand over a prisoner, negotiate ransom, or issue a Royal Decree. |
| **Fallback Villager Menu** | `Sneak + Right-Click` (empty hand) | Opens the Crime menu when `enableVillagerCrimeInteraction` is enabled (useful if you want a quick direct shortcut). |
| **Contextual Apology** | `Right-Click` (empty main hand, no off-hand weapon) | Apologizes directly to a villager who remembers you committing an offense (`memory.emptyHandApologyMode = CONTEXTUAL_DIRECT`). Default cooldown is 1 Minecraft day (`24000` ticks). |
| **Inventory Reputation Card** | Inventory button below player model | Opens your public Karma, Heat, and standing card directly from the survival inventory screen. |
| **Field Guide Shortcuts** | `[` / `]`, `Alt+Left` / `Alt+Right`, `Ctrl+F` | Inside the Field Guide: change pages, jump history back/forward, or focus chapter search. |

---

## Crafting Your In-Game Field Guide

Everything about your server's **live** Karma rules, fines, recipes, and justice policies can be read in-game inside the **MCA: Crime Field Guide**.

![Searchable in-game Law and Crime Field Guide open to the Restraints instructions chapter](/screenshots/docs/mca-crime/law-and-crime-field-guide.webp "In-game Field Guide teaches restraints, lockpicking, disguises, and patrol rules.")

```text
[Book] + [Iron Nugget]   (Shapeless)  ->  1x Field Guide (mcacrime:field_guide)
```

Lost your copy, or playing on an older save? Run `/crime guide` (available to all players, read-only) to open the exact same guide screen or read chapters in chat.

---

## First 10 Minutes Walkthrough

![Heavy stone prison cellblock fitted with iron bar doors, restraint lockers, and guard signage](/screenshots/docs/mca-crime/prison-cellblock-ward.webp "Enforce village law with fortified jail cells, custody blocks, and intake desks.")

1. **Check your initial standing:** Press `K` (**Open your record**) to open `CaseRegistryScreen` (browse **Village Docket**, **My Reports**, **My Record**, and **Jails & History**), or open your survival inventory and click the **Reputation Card** button below your player model. You start at `0` Karma (`Neutral` band) and `0` Heat.
2. **Craft a Field Guide:** Combine a **Book** and **Iron Nugget** in any crafting grid (or run `/crime guide`) to inspect the active rules configured on your world.
3. **Talk carefully around guards and villagers:**
   - Guarded settlements enforce theft, assault, trespassing/lock tampering, contraband possession, kidnapping, and murder.
   - A small accidental slap (below `2.0` damage) will normally be treated as an **accident** unless you keep hitting, kill the villager, or strike a guard.
   - If a villager gets angry or suspicious after an offense, unequip weapons, wait out the apology cooldown (`24000` ticks / 1 Minecraft day by default), and **Right-Click** them empty-handed to apologize and calm their memory.
4. **Interact via the Crime menu:** Speak to any adult MCA villager or Guard and click **Crime…** (or hold `Sneak + Right-Click` empty-handed). Depending on who you click, you can:
   - *Pickpocket*, *Intimidate / Mug* (at your own risk), or *Report a Crime* to witnesses/guards.
   - *Join the Watch / Check the Guard Board* or *Hand Over a Captive* when speaking to a Town Guard.
   - *Trade* when speaking to a secretive **Fence** villager (`#mcacrime:illicit_goods`).
5. **Know how to resolve Heat if you slip up:**
   - **Below Wanted threshold (`< 50` Heat):** Heat decays passively (`1` every `1200` online ticks / 1 real minute by default) while staying out of trouble.
   - **At Wanted threshold (`50+` Heat):** Guards challenge you (`15` seconds to respond) or pursue you! Open `J` (or respond to the challenge) to **Pay Fine**, **Surrender** for jail time or civic service, or resist (`80+` Heat crosses `jailableHeatThreshold`, requiring surrender/jail rather than a direct fine). Newly generated worlds build a permanent village jail automatically under `PREFER_PERMANENT`; run `/crime facility settlements` to inspect village readiness or `/crime facility autocommission off` / `/crime facility policy legacy_temporary` to opt out.
6. **Know what to do if an NPC kidnapper ambushes you (when `enableNpcCrime` + `kidnapPlayers` are enabled):**
   - If seized while trading or browsing an inventory, screens close safely without item loss. Struggle in **head -> arms -> legs** order via the Captive Panel or `/crime escape`, then use `/crime callhelp` once head tape comes off—or wait for a funded loyal MCA spouse/relative or human family member (`/crime payransom` / `/crime declineransom`) to pay your ransom.
7. **Try crafting security or disguise gear:**
   - Need to protect chest loot from wandering **Thieves**? Craft two **Padlocks** (`2` Iron Nuggets over `4` Iron Ingots) and a **Key** (`2` Iron Nuggets + `2` Iron Ingots), or forge a fire/explosion-resistant **Safe**.
   - Planning a heist? Build a **Mask Station** (`Planks + Leather + Clay Ball + String`) to craft, restyle, and dye any of 16 disguise masks that hide your identity and defer Heat while unseen.

---

## Where to Go Next

- Read [Law, Karma & Heat](LAW_AND_ENFORCEMENT.md) for all 16 crimes, witness line-of-sight, victim memory, combat self-defense, and bounties.
- Read [Restraints, Jail & Custody](CUSTODY_JAIL_AND_DEVICES.md) for handcuffs, chains, pillories, gallows, guillotines, kidnapping, and Blueprint prisons.
- Read [Locks, Masks & Jobs](LOCKS_AND_MASKS.md) for lockpicking, masks, Street Thieves, Fences, and Player Guard patrols.
