# MCA: Crime

**Village law for Minecraft Comes Alive: Reborn—witnessed crimes, persistent cases, guards, jail, fines, kidnapping, ransom, mugging, and consequences that survive a restart.**

MCA Reborn already tracks how individual villagers feel about you. MCA: Crime adds the legal layer around those relationships: what happened, who witnessed it, which village has jurisdiction, how much Heat you have attracted, whether force against you is lawful, and how each case was resolved.

Commit a crime unseen and the village may never learn about it. Do it in front of witnesses and the incident can produce Heat, reports, guard intervention, relationship damage, and—when MCA: Reputation is installed—public gossip that spreads through the community.

MCA: Crime is server-authoritative. It does not use generative AI, send gameplay data to an external service, or manufacture outcomes on the client.

---

## Latest Release — 1.0.0

- **Cinematic medieval-fantasy UI, HUD & legal toasts.** Introduces the default `CINEMATIC` theme across all 16 mod screens, the inventory reputation card, and HUD overlays—featuring dark charcoal/bronze frames, warm parchment headers, wax seals, clipped live 3D entity portraits on interaction and captive screens, subtle motion/sound cues, and a live `VANILLA` fallback via `guiStyle`. Adds consolidated HUD legal notification toasts (`notificationsEnabled`) and 10 new client settings (all 34 live-configurable in-game) alongside keyboard navigation across Crime menus, the Case Registry, and the Lockpick dial.
- **Non-leaking action menus & 3D restraint overhaul.** Expands action categories (`REPORT`, `INVESTIGATE`, `ENFORCE`) with server-derived non-leaking context (jurisdiction, legal badge, witness sight, masked-Heat hints), adds an optional **MCA: Conversations** dialogue-screen return bridge, and overhauls 3D worn restraints and poses—fixing behind-the-back and front-bound wrists, adding slim-arm variants, MCA head scaling, dynamic catenary chain/tape connectors, regenerated forged-steel handcuffs and iron shackles textures, and improved escort rope anchors.
- **Spacious permanent village jails & cell overhaul.** Overhauls all 16 biome/terrain permanent village jail templates (`11x11` standard, `9x9` compact, waterfront, sky, cave, and End layouts—plus data-driven `village_rules` / `jail_templates` and `/crime facility backfill` for existing worlds) with full interior cell bounds (`0.45` thin-bar margin) so prisoners roam freely without false rehome loops or sentence timer resets, solid-wall bunk attachment, and unobstructed holding doorways.
- **Guard service, Case Registry, NPC kidnapping & ecosystem parity.** Hardens Player Guard tasks (`ARREST`, `RECOVER`, `INTERVIEW`, `RESCUE`) with lawful detention UX, adds the paginated Case Registry (`K`) and `/crime cases` admin suite, Village News v2, opt-in NPC kidnapping with MCA family ransom and strict `head → arms → legs` escape order, and **2,300 translation keys** 100% matched across English, Spanish, and Simplified Chinese alongside compatibility across **MCA Reborn `7.6.x–7.7.2+`**, **MCA: Reputation**, **MCA: Mob Compatibility**, **MCA: Quests**, **MCA: Conversations**, **MCA Capitals**, **MCA: Kingdoms (`0.4.0+`)**, **Townstead (`0.8.1`)**, **Locks Reforged (`1.8.3`)**, **Numismatic Overhaul (`2.0.2+`)**, **Iron's Spells 'n Spellbooks**, **Curios**, **Cosmetic Armor Reworked**, **Sophisticated Storage**, **PlayerRevive**, **Exposure**, **Epic Fight**, and major village overhaul mods.

`1.0.0` uses **network protocol 27** and **world schema 20** (automatic forward migration from older schemas; legacy permanent-jail slots automatically upgrade with full interior bounds on load): update the client and the server together and back up older worlds before upgrading.

For the full list of changes, see [CHANGELOG.md](https://github.com/otectus/MCACrime/blob/main/CHANGELOG.md).

---

## Gameplay

### Crime actions

Open MCA's normal villager interaction screen and select **Crime…** (or bind **Open Crime Menu** in Controls); legacy right-click interception (`weaponTrigger.enabled`) defaults to off in `0.8.1+`. Gameplay commands under `/crime` are accessibility fallbacks and use the same validation, cooldowns, locks, and finite accounts as the menu.

#### Mug

Threaten the exact villager you selected through a short channel. Moving away, losing sight of the victim, or being interrupted can break the action, but beginning the threat still creates memory and legal consequences.

A completed mug transfers emerald value from the victim's finite purse. It does not create free money, switch to a nearby bystander, or reset merely because the villager unloaded. Repeating the same victim is limited by memory and cooldowns, while offender and village caps prevent rotating through an entire settlement for unlimited profit.

Killing a recently mugged victim becomes **murder during a robbery**, the heaviest built-in charge, and does not grant another mugging payout.

#### Restrain and capture

A restraint is applied to a slot on the subject's body and stays there as real 3D worn gear with its own durability, dynamic chain or tape connectors, and pose animations. Getting out of it is work: struggling follows a strict **`head → arms → legs`** escape order (unlocking `/crime callhelp` as soon as mouth tape is cleared), a key opens matching cuffs or shackles at once, and a lockpick runs a server-authoritative mini-game.

- **Duct tape:** quick and weak (also fits the head slot as a gag).
- **Shackles:** the ordinary restraint for arms or legs.
- **Handcuffs:** the strongest; struggling alone rarely wins.
- **A bundle hood** covers the head, and leg restraints are a separate slot from arm restraints.

Two presets ship. **Cuffed parity** is the default: restraints apply instantly and nothing gates who may be restrained. **Balanced village** adds an application duration, vulnerability requirements and stricter rules for capturing players, and is never applied to your config without you choosing it.

Captured NPCs are never deleted. Custody is persisted, bounded by safety timers, and unwound on release, escape, rescue, death, invalid ownership, or administrative recovery.

#### Demand ransom

An unlawful captor can demand a ransom for the selected captive. The payer is resolved by family priority—spouse, parent, adult child, sibling, then close relative—with an optional lower-value village-authority fallback. Human relatives can accept (`/crime payransom`) or decline (`/crime declineransom`), and when opt-in NPC kidnapping is enabled, loyal MCA NPC relatives can also settle tracked demands from finite household savings.

Demands expire and have victim, family, and village cooldowns. A demand immediately becomes invalid if the captive dies, escapes, is rescued, or enters lawful custody. Village-authority payments come from a finite persisted treasury rather than newly created emeralds.

#### Apologize and release

Apologize is a bounded restorative action. It can slowly repair negative MCA hearts toward zero, but cannot create positive-heart farms, erase a crime case, remove stolen-value memory, or replace paying a fine.

Release Captive appears for the exact villager you unlawfully hold. **/crime releasecaptive** provides the same player-facing recovery path when an old or unloaded captive cannot be selected in the world.

#### Player guard service, reporting & case registry

Players in good standing can report crimes to guards (**Report a crime** / `/crime report`), review records and village security status in the paginated **Case Registry** (`K` keybind or `/crime reports`), and receive Village News digests through **`/mca mail`** (`/crime news`).

With **`/crime guard join`**, players can enlist in a village's guard service, go on duty, and take board tasks—patrolling waypoints, arresting wanted suspects, interviewing witnesses, recovering stolen goods through lawful frisking, and rescuing captives—with rank progression, clickable board actions, and emerald or coin pay.

---

## Law, witnesses, and enforcement

### Karma and Heat

MCA: Crime separates long-term identity from immediate police attention.

- **Karma** determines your band: Lawful, Neutral, or Outlaw. It changes slowly and persists across sessions.
- **Heat** represents current enforcement pressure and decays while you are online. You become Wanted after the configured Heat threshold.

The two values do not automatically overwrite one another. A known Outlaw can lie low without being Wanted, while a normally Lawful player can attract serious short-term Heat.

### Witnessed crimes

Witnesses are resolved around the victim at the moment the crime occurs. Distance, line of sight, entity type, and configuration determine who actually saw it. Their identities are stored on the case rather than guessed later.

Unwitnessed crimes still affect the offender's private Karma, but normally generate no Heat because the village does not know what happened. Direct victims can retain offender-specific memory and report actions such as mugging.

### Guards and legal targets

Guards pursue players who are lawful targets because they are Wanted, escaped prisoners, active kidnappers, or—when enabled—known Outlaws. The player receives a message explaining why guards are intervening.

Nearby guards challenge the suspect first and allow a short surrender window. The challenge timer does not begin from nowhere: a real guard must be present in the configured radius. Ordinary villagers are not placed into a permanent global flee loop; active fleeing is limited to the direct victim's short panic state.

---

## Jail, fines, and case resolution

Every offence is recorded as a case with a stable ID, offender, victim, jurisdiction, witness set, time, legal values, and resolution. Cases can be unresolved, fined, served, pardoned, dismissed, escaped, or otherwise closed through explicit transitions.

- **Fines** settle eligible unresolved cases oldest-first and debit real emeralds (or Numismatic coins when configured).
- Serious cases can exceed the fine threshold and require jail or another resolution.
- **Surrender** clears escape state, reduces Heat, and can shorten the resulting sentence.
- **Sentences count online ticks:** logging out pauses time instead of serving the sentence offline.
- Jail state survives death, dimension changes, logout, and server restart.
- **Permanent village jails** commission spacious, biome- and terrain-matched jailhouses (16 built-in templates across vanilla and modded village generators, customizable via datapacks, plus `/crime facility backfill` for existing worlds) with full interior cell bounds so prisoners roam their cells freely without false rehome loops.
- Configurable containment mode can return prisoners to the jail area and protect its blocks.
- Physical-jail mode permits a real escape, which creates a jailbreak case rather than silently cancelling the sentence.
- Safety ceilings, **/crime release**, **/crime repair**, and **/crime cases** provide full administrative recovery and case lifecycle management.

---

## MCA: Reputation integration

MCA: Reputation is optional. MCA: Crime works by itself using its built-in village standing store.

When MCA: Reputation 0.3.0 or newer is present and the bridge handshake succeeds, MCA: Crime becomes the single producer for villager assault and death incidents. This prevents the same act from being recorded twice. Crime cases are published as public incidents, while paying a fine, serving a sentence, and rescuing a captive can publish restorative outcomes.

Cross-mod writes use a persisted outbox with deduplication and retry handling. Temporarily removing the companion mod or crashing during delivery does not silently discard the legal event.

One balancing difference is intentional: MCA: Reputation alone may fold an assault into a later killing, while MCA: Crime keeps the assault and killing as separately resolvable cases. A beating followed by murder can therefore reduce public standing more than Reputation's standalone defaults.

---

## MCA Capitals: royal decrees

MCA Capitals is optional and reached entirely by reflection. With it installed, the player who rules a capital can issue a **royal decree**: another player, below Noble status in that capital, is wanted in that village and nowhere else. The ruler chooses **Royal decree** from the Crime menu on one of the village's guards or court officers, or uses `/crime decree issue <player> [reason]`, and no operator permission is involved. Capitals is asked on the server for every action, and anything it cannot confirm is refused.

The village's guards then stop that player inside the village to pay a fine or surrender, and serving a decree's term or paying its fine ends it. A decree is not a crime: it touches no Heat, Karma, band, bounty, case or reputation, guards never use force on a decree alone, and it lapses on its own after three in-game days by default. Knights, lords, dukes, princes, the Hand, the Lord Commander and the throne are protected, and a title from another capital counts for nothing.

## Blueprint prisons

MCA's Blueprint counts MCA: Crime's reinforced bars, the gapped bars and the cell door exactly like iron bars and an iron door, so a cell built from them, with one vanilla bed, is an MCA prison, and Capitals' prison too when Capitals is installed. Vanilla materials still count, and mixed materials count together (note that `mcacrime:bunk` does not replace the vanilla bed for Blueprint; `/crime facility inspect` and `/crime facility validate` report Blueprint advisories including MCA `7.7.36+` floor-footprint checks). No companion is needed.

---

## Player information and presentation

- **Cinematic UI & HUD theme (default):** All 16 mod screens, the inventory reputation card, and HUD overlays ship with the `CINEMATIC` medieval-fantasy theme (dark charcoal/bronze frames, warm parchment headers, wax seals, clipped live 3D entity portraits, subtle motion/audio cues) with live switching back to classic `VANILLA` styling at any time.
- **Consolidated legal notification toasts:** Up to 3 deduplicated, severity-coded HUD toasts announce wanted/cleared transitions, arrest/custody updates, guard challenges, and case notices without cluttering chat.
- **Inventory reputation card:** Recipe-book-aware side panel showing Karma, band, Heat, Wanted state, sentence time, lawful-target state, and captivity status.
- **Keyboard-friendly screens & Field Guide:** Navigate Crime menus, the Case Registry (`K`), the Captive Panel (`J`), the Lockpick dial, and the 15-chapter interactive Field Guide (`/crime guide`) cleanly by keyboard or mouse.
- Player nameplates can be tinted by band without replacing nickname formatting; ambient messages report band changes, witnessed crimes, and why a guard is pursuing you; optional server-authoritative chat coloring by band is disabled by default.

---

## Commands

All commands are under **/crime**. Players can inspect and act on their own state without operator permission. Reading another player's legal state (and scripted `/crime set heat` for command blocks) requires permission level 2; administrative mutations require level 3.

~~~text
/crime guide [chapter] [chat [page]]         the interactive Field Guide (15 chapters)
/crime help [topic]                          the in-game topic quick-help (commands, targeting, guillotine, keys, keyring, keymold, masks)
/crime karma                                 show your Karma and band
/crime status                                show Karma, Heat, Wanted, jail, guard duty, and escape state
/crime rules status                          show active justice rules and world-rule override status
/crime payfine                               settle eligible cases, oldest first
/crime surrender                             surrender near an eligible authority
/crime mug                                   mug the exact villager in your crosshair
/crime ransom                                demand ransom for an active captive
/crime payransom [demand]                    pay an open ransom for a held relative
/crime declineransom [demand]                decline an open ransom so it can escalate
/crime escape                                struggle against your next restraint (head -> arms -> legs)
/crime callhelp                              shout for help while captive
/crime releasecaptive                        release unlawful captive records you own
/crime report                                report a witnessed crime to a targeted guard
/crime reports                               open the Case Registry on your filed reports
/crime news on|off|status|category ...       manage Village News digests via /mca mail
/crime collectbounty                         claim pending bounty payouts
/crime guard status|join|duty|board|accept|abandon|ping|reroll|handover|collect|leave
                                             enlist and run village Player Guard tasks
/crime evidence cases|view|attach|note ...   inspect or attach items/photos/notes to eligible cases
/crime decree issue|withdraw <player>        as a capital's ruler, decree or withdraw (MCA Capitals)
/crime decree pay|list                       pay a decree against you, or list decrees

/crime query <player>                        inspect another player                          (level 2)
/crime ledger <player>                       inspect another player's cases                  (level 2)
/crime cases list|inspect|stats|repair ...   inspect, diagnose, or manage cases              (level 2/3)
/crime facility jails|settlements|inspect|validate|retry|backfill
                                             inspect or commission permanent village jails   (level 2/3)
/crime guard list|reinstate <player>         list commissions or reinstate a guard           (level 2)
/crime npccrime status                       inspect running serious NPC crime episodes      (level 2)
/crime rules import|defaults                 sync common config or defaults into game rules  (level 2)
/crime set heat <player> <value>             set Heat (available to command blocks)          (level 2)
/crime debug villager|custody|actions|target|mca|weapon|guards|arrest|integrations|outbox|capitals|townstead|compat
                                             diagnostic inspection commands                  (level 2)

/crime validate                              validate configuration, datapacks, and jails    (level 3)
/crime reload                                reload datapack crime definitions               (level 3)
/crime set karma <player> <value>                                                            (level 3)
/crime clearheat <player>                                                                    (level 3)
/crime jail <player> <ticks>                                                                 (level 3)
/crime release <player>                      universal jail/custody backstop                 (level 3)
/crime repair <player> [inspect]             diagnose and fix stuck custody/jail/escrow      (level 3)
/crime assignjail <pos> [radius]                                                             (level 3)
/crime guard appoint|revoke <player>         appoint or revoke a player guard                (level 3)
/crime decree void <player>                  operator override clearing all decrees          (level 3)
/crime job assign thief|fence [target]       give the aimed or named villager a criminal job (level 3)
/crime job clear [target]                    clear the aimed or named villager's job         (level 3)
~~~

**/crime debug integrations** deliberately avoids printing player UUIDs so its output can be included in a public bug report. See [docs/COMMANDS.md](https://github.com/otectus/MCACrime/blob/main/docs/COMMANDS.md) for the complete command reference.

---

## Configuration and datapacks

Nearly every subsystem and balancing value is configurable: Karma bands, Heat and decay, witness rules, guard radii, victim panic, fines, jail, surrender, capture vulnerability, restraint strength, escape timing, ransom prices and cooldowns, mugging purses and daily caps, relationship effects, messages, presentation, and optional integrations.

### Common config (server-authoritative)

Key toggles and balancing values (world owners can also opt into per-world overrides via **Create World → Game Rules** or `/crime rules`):

- **enableMugging** (default on): whether villagers can be mugged. When off, the Mug action is hidden.
- **enableBail** (default off): whether a player can pay bail to reduce a jail sentence before serving it.
- **enableNpcCrime** (default off): whether villagers can initiate serious NPC crimes (theft, assault, kidnapping with family ransom) in addition to Thieves mugging players.
- **enableProfessionDeathDrops** (default off): legacy fallback for profession drops on kill when `loot.dropTradeStock` is disabled.
- **enableVillageRansomFallback** (default on): whether a ransom demand falls back to village-authority payment when no family member is reachable.
- **enableReputation** (default on): whether to record community standing through MCA: Reputation when installed, instead of the built-in store.

Many fine-grain settings are also available for Karma thresholds, Heat decay, witness distance and line-of-sight rules, permanent/temporary jail construction, ransom pricing, mugging economics, Player Guard duties, and relationship effects.

### Client config (presentation only — 34 settings, live-editable in-game)

- **guiStyle** (default `CINEMATIC`): switches live between the `CINEMATIC` medieval-fantasy UI/HUD theme and the classic `VANILLA` fallback.
- **guiBackgroundOpacity / guiAnimations / guiReducedMotion / guiSounds / guiSoundVolume**: controls menu dimming, smooth open/hover/toast animations, reduced-motion accessibility, and restrained UI audio cues.
- **hudScale / hudOpacity / hudAnchor / hudOffsetX / hudOffsetY** (default `1.0`, `0.90`, `BOTTOM_LEFT`, `4`): sizes, tints, and positions the HUD status panels and toasts.
- **notificationsEnabled / notificationDurationSeconds** (default on, `4.5`): toggles and times consolidated legal notification toasts.
- **showButtonOnMcaScreen** (default on): whether the Crime button appears on MCA's own interaction screen.
- **renderRestraintPose / renderWornRestraints / renderTether** (default on): poses restrained limbs, renders 3D cuffs/shackles/tape/hoods with chain/tape connectors, and draws escort tethers. Presentation only—the server enforces restraint state either way.
- **Ambient messages** (default on) and **Chat color** (default off): controls on-screen legal notices and optional band-colored chat names.

There is no SERVER config spec. Configuration is COMMON + CLIENT only: the COMMON section is server-authoritative, and the CLIENT section controls presentation only.

Crime definitions, permanent village jail rules, and jail templates are datapack-driven:

~~~text
data/<namespace>/mcacrime/crimes/*.json
data/<namespace>/mcacrime/village_rules/*.json
data/<namespace>/mcacrime/jail_templates/*.json
~~~

MCA: Reputation incident definitions are datapack-driven as well:

~~~text
data/<namespace>/mcareputation/incidents/*.json
~~~

**/crime reload** reloads those definitions, and **/crime validate** reports configuration, jail, or content problems with their precise file and field.

Full documentation is maintained in the repository:

- [Documentation hub](https://github.com/otectus/MCACrime/blob/main/docs/README.md)
- [Configuration reference](https://github.com/otectus/MCACrime/blob/main/CONFIG.md)
- [Commands reference](https://github.com/otectus/MCACrime/blob/main/docs/COMMANDS.md)
- [Compatibility & integrations](https://github.com/otectus/MCACrime/blob/main/docs/COMPATIBILITY.md)
- [Datapack formats](https://github.com/otectus/MCACrime/blob/main/DATAPACK.md)
- [Upgrading & migration notes](https://github.com/otectus/MCACrime/blob/main/docs/MIGRATION.md)
- [Java API](https://github.com/otectus/MCACrime/blob/main/API.md)
- [Changelog](https://github.com/otectus/MCACrime/blob/main/CHANGELOG.md)

---

## Installation

1. Install Minecraft 1.20.1 and Forge 47.x.
2. Install a compatible MCA Reborn version (7.6.x or 7.7.x) and GeckoLib for Forge 1.20.1.
3. Put the MCA: Crime jar in the mods folder on both the client and server.
4. Optionally install MCA: Reputation 0.3.0 or newer on both sides.
5. Start the game once to generate `config/mcacrime-common.toml` and `config/mcacrime-client.toml`.

For an existing world, make a backup before upgrading. When the world loads, saved crime data is migrated to the current schema if needed. The migration is designed to be forward-safe but is not reversible by installing an older jar.

---

## Requirements and compatibility

| Component | Requirement |
|---|---|
| Minecraft | 1.20.1 |
| Mod loader | Forge 47.4.10+; compatible with Forge 47.x range `[47,)` |
| Required | MCA Reborn 7.6.x or 7.7.x (version range `[7.6,8)`), plus GeckoLib (`[4.8.3,5)`) for Forge 1.20.1 |
| Optional | MCA: Reputation `0.3.0+` (older versions degrade to the built-in store; automatic fallback if `enableCrimeIntegration = false`) |
| Optional | MCA: Mob Compatibility, MCA: Quests, and MCA: Conversations (bridged residents/guards, bounty contracts, voiced guard lines, and dialogue-screen return bridge) |
| Optional | Townstead (`0.7.x–0.8.1`), reached entirely by reflection and silently absent without it |
| Optional | MCA Capitals `1.3.5–1.3.7`, reached entirely by reflection, for royal decrees; silently absent without it |
| Optional | MCA: Kingdoms `0.4.0+`, for external kingdom debtor warrants (`capitals.decrees.externalWarrants`) |
| Optional | Numismatic Overhaul `2.0.1+` / `2.0.2+`, for coin fines, ransoms, bounties, and Fence payments |
| Optional | Locks Reforged (`1.7.3–1.8.3`), for its own locks and Fence stock. **Not required**: since `0.7.5` lockpicking is native. On a block Locks Reforged already owns, MCA: Crime refuses to place a second lock. |
| Optional | Iron's Spells 'n Spellbooks, Curios, Cosmetic Armor Reworked, Sophisticated Storage, PlayerRevive, Exposure (`1.7.7`), Epic Fight (`efmca`/`mcaefcompat`), and major village overhaul packs (TONI's Better Villages, Better Villages, CTOV, Towns and Towers, Integrated Villages, Repurposed Structures, Terralith, Luki's Grand Capitals, Sky Villages, Underground Villages, Stoneholm, etc.) |
| Not required | **Cuffed.** `0.7.5` absorbs its feature set natively (with 100% original MCA: Crime artwork since `0.9.1`). Installed alongside, it is detected by mod id and MCA: Crime logs one startup warning; a config option can additionally stop MCA: Crime applying new restraints. No Cuffed data is ever read, cleared or disabled, and there is no world-import tool. |
| Java | Java 17 |

MCA: Crime resolves MCA integration through a runtime compatibility layer rather than linking one specific MCA package layout. The same jar is probed against MCA Reborn `7.6.20`, `7.6.26`, `7.7.0-beta.2`, `7.7.1-alpha.2`, `7.7.1-beta.1`, `7.7.1-beta.2`, `7.7.1-beta.6`, and `7.7.2` package layouts.

Architectury is MCA's own requirement and is deliberately not declared by this mod. Install the dependencies required by your chosen MCA Reborn build normally.

---

## For mod developers

MCA: Crime exposes a server-authoritative Java API (read-only views plus capital-sentence clemency and the `FiscalEnforcementApi` external-warrant contract), Forge events for crimes, witnessing, Karma and Heat changes, Wanted changes, jail, release, custody, fines, and case resolution, and a client `CrimeGuiExtensions` registry for optional header badges and action icon overrides. Public reads return immutable views and safe empty results instead of exposing mutable internal state. Gameplay mutation remains behind the mod's authoritative services so integrations cannot bypass idempotency, case transitions, or economy rules.

---

## Credits

Restraint item artwork (open cuffs, locked cuffs, rope) by TheWiggleDuck.

The `0.7.5` restraint, lock, and prison mechanics and code are adapted from **Cuffed** by Lazr Productions under GPL-3.0, with full attribution recorded in [CREDITS.md](https://github.com/otectus/MCACrime/blob/main/CREDITS.md). As of `0.9.1`, all textures in MCA: Crime are 100% original MCA: Crime artwork (zero Cuffed textures remain).

---

## Known limitations

- **Bundle Hood on Minecraft 1.20.1.** Crafting or right-clicking with a `minecraft:bundle` hood requires Mojang's built-in `bundle` experimental datapack enabled on world creation (`duck_tape` works unconditionally in the `head` slot).

---

Licensed **GPL-3.0-only**, matching MCA Reborn.

### Jail command migration

The default permanent jail list hides retired entries. Use `/crime facility jails all` for the complete list, `jails retired` for retired sites and `restore <id>` to validate and reopen one. Assignment removal and retirement are separate operations.
