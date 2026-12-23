# MCA: Crime

> Villages that notice, remember, and answer back.

An add-on for [Minecraft Comes Alive: Reborn](https://modrinth.com/mod/minecraft-comes-alive-reborn)
that gives a village law. Hurt someone where a guard can see it and you are pursued, fined, and
jailed. Do it where nobody is looking and the world still records what happened — the law simply
never hears about it.

- **Minecraft** 1.21.1 · **NeoForge** 21.1.248+ · **Java** 21 (`1.0.6`)
- **Requires** MCA Reborn `[7.7,8)` — tested across `7.7.0` through `7.8.5+1.21.1`
- **Requires** GeckoLib (compatible version declared in `gradle.properties`) for the shaped mask models
- **Optional companion** MCA: Reputation 0.2.0+ · Townstead 0.7.6–0.8.2 · MCA: Quests · MCA: Conversations · MCA: Kingdoms · MCA Capitals · Locks Reforged 1.7.5–1.8.3 · Numismatic Overhaul 2.0.2+ · Iron's Spells 'n Spellbooks · Curios · Cosmetic Armor Reworked · Sophisticated Storage · PlayerRevive · Epic Fight
- **Not required** the Cuffed mod, whose feature set 0.7.5 absorbs natively, and Locks Reforged
- **Licence** GPL-3.0-only

---

## What it does

The latest development pass confirms death before awarding kill bounties or recovering stolen
property. Recovered goods go to their owner's escrow, with delivery attempted immediately for
online owners and on login for everyone else. A living thief's stolen property also appears in the
search screen (0.7.7): its owner takes it back, and a lawful search seals it for the owner. See the
[upgrading and recovery guide](docs/MIGRATION.md) for validation and limits.

After a robbery or witnessed attempt, approach a guard peacefully and choose **Report a crime**.
The server supplies your recent accounts; unknown identities remain unknown. `/crime report` opens
the same picker for a targeted nearby guard, and `/crime reports` shows your accepted reports.
Acceptance may mean a guard is responding or that the case awaits an available guard. Actual arrest
uses the existing custody, sentence and property recovery systems; property is secured in owner
escrow, with delivery when possible. Reporting pays no reward.

Relevant public outcomes and personal report/property updates arrive as nonempty digests through
**`/mca mail`**, normally once per Minecraft day. `/crime news off`, `on`, and `status` manage your
subscription. MCA's own mailing switch still applies. Publication never gives guards new knowledge.

World owners can set genuine rules in **Create World → Game Rules**. Overrides default off, preserving
COMMON config. Use `/crime rules import` to carry configured values into a world, or `/crime rules defaults`
to start from shipped defaults; both use normal operator permissions. See [configuration](CONFIG.md).

The Thief combat policy (`villageJustice.thiefCombatPolicy`, 0.7.7 on this port) exempts adult
canonical Thieves from combat blame by default; children, guards, restrained prisoners and unresolved
roles remain protected. Under every policy the victim of a mugging may fight the mugger off, from the
moment the hold-up starts until `thiefDefenseGraceTicks` after it ends; under `NORMAL_LAW`, killing the
mugger is still charged.

MCA already models how one villager feels about you — that is what hearts are. This mod models
what the **law** does about you, on two separate axes that never read each other.

- **Karma** is long-term moral standing, and it derives your **band**: Lawful above +100, Outlaw
  below −100, Neutral in between. It moves slowly and normalises toward zero over online days.
- **Heat** is short-term law-enforcement pressure. At 50 you are **Wanted** and guards come for
  you. It bleeds off per online minute, so lying low genuinely works — and lying logged out does
  not, because every clock in this mod counts online time only.
- **Crimes are data.** Seventeen ship as JSON — theft, harming a villager, assaulting a guard,
  killing a bounty guard, jailbreak, kidnapping, killing a villager, murder during a robbery and lock
  tampering — each with
  its own karma and Heat cost, among others. A datapack can retune any of them or add its own.
- **Witnesses** see or hear crimes within offense-specific ranges. Walls block sight; sound alone
  identifies no suspect. Civilians carry their information to guards, and only sufficiently confident
  reports create public consequences. Local family conversations can spread uncertain accounts.
- **Intimidation and memory (0.6.0).** Victims can comply, panic, stall, resist or defy depending on
  weapon aim, personality, health, support and history. Persistent fear and anger affect later
  interactions and soften through time, apologies and matching-case reconciliation.
  To apologize, put weapons away, wait one minute after the incident, then right-click the
  villager with an empty main hand and nothing weapon-like in the off hand — without sneaking.
  `memory.emptyHandApologyMode` (default `CONTEXTUAL_DIRECT`) governs that gesture; set it to
  `MENU_ONLY` and the apology is offered only through the Crime menu, its keybind and the MCA
  screen button. An apology helps repair trust but does not immediately erase fear or legal
  charges.
- **Enforcement.** Guards act on reported cases in their own jurisdiction. Wanted Heat,
  including Heat set by commands, independently causes nearby guards
  and archers to approach and confront you. Refusal keeps pursuit lawful until it expires or is
  resolved. These statuses do not reveal private crimes to a guard.
  Escaped prisoners and active captors also provide a basis for intervention. Victims react from
  personal memory; neither system runs a per-tick world scan.
- **Elite bounty guards and live capture escorts (1.0.1).** Open warrants on wanted outlaws can
  dispatch temporary Netherite-equipped MCA bounty guards from the issuing jurisdiction
  (`bounty.enableBountyGuards`, default `true`), without causing civilian panic, village bed drift
  or farmable gear drops. Bringing a target down to `bountyCaptureHealthFraction` (`25%` health)
  subdues them alive into a visible five-minute pre-intake escort (`bountyEscortDurationTicks =
  6000` online ticks) with a synced countdown and struggle HUD. Captives can struggle free (twice
  as fast when hostile monsters distract their escorts), and friends or on-duty Town Guards can
  attempt a close-range rescue — concealing identity behind a mask to defer Heat, or risking
  `mcacrime:aiding_a_criminal` and guard duty suspension if recognized.
- **Two-story regional permanent jails (1.0.1).** All sixteen built-in village jail templates
  generate as two-story regional civic watchhouses (`17×15` standard and `13×13` compact) using
  only vanilla and MCA: Crime blocks, complete with ground booking halls, working Warden's Desks,
  walkable two-wide interior staircases, upper watch rooms and stacked reinforced cells (or a
  second-story archive office when `permanentCellsPerJail = 1`). `[jail].villageWhitelist`,
  `[jail].villageBlacklist`, default construction denial on `integrated_villages:airship_village`
  and natural load-bearing substrate verification keep floating airships, roofs and thin decks untouched.
- **In-place jail restoration & structured diagnostics (1.0.5).** Retired permanent prisons can be restored directly in place at the Warden's Desk or via `/crime facility restore <id>`—preserving UUIDs, cells, disabled flags, settlement links, release overrides, rules, and history—even after repairs or priority changes. Generic refusals are replaced across the desk and commands with exact localized reasons and hints (cell index, coordinates, conflicting prison/primary, holds, or land-claim/spawn protection source), paired with retired/damaged/unloaded/disabled cell breakdowns and immediate multiplayer desk sync.
- **Live sentence clocks (1.0.4).** The Docket counts a sentence down while you watch it and says why
  a paused one has stopped. `/crime cases repair` clears old sentence links from closed cases, one
  village at a time if you like. See the [custody guide](docs/CUSTODY_JAIL_AND_DEVICES.md#sentence-clocks-and-pauses).
- **Manual prison release point (1.0.3).** Operators and authorized local mayors can set one
  optional custom release destination per permanent prison—either by selecting a floor block in
  the world from **Warden's Desk → Manage Prison → Overview** (with live 3D standing preview,
  validation, confirmation, cancellation, and expiry) or via `/crime facility exit <id> show |
  set here | set <x> <y> <z> | reset`. Changing the exit works even while cells are occupied
  without rebuilding, re-registering, moving prisoners immediately, or resetting sentences; the next
  lawful release for any player or MCA resident from any cell uses the new point, with automatic
  safe fallback if the spot later becomes obstructed or unloaded.
- **Localization.** Ships with complete English (`en_us`), Brazilian Portuguese (`pt_br`), Spanish
  (`es_es`) and Simplified Chinese (`zh_cn`) translations.
- **Combat evidence.** Damage charges use final damage and confirmed death. Armor-reduced hits,
  totem saves and canceled deaths cannot become a predicted murder charge. Self-defense requires
  a recent unprovoked attack and permits nonlethal retaliation; provoking a villager or guard does
  not make their retaliation a license to attack them. Lethal force needs its own permission.
- **Jail** is served in **online ticks**. Logging out pauses your sentence, dying does not clear
  it, changing dimension does not stop it, and a server restart resumes it. Three containment
  modes decide whether the walls are breakable and whether leaving counts as a breakout.
- **Fines and surrender.** Guards quote and settle only their locally known cases. A changed offer
  requires another confirmation before payment; insufficient funds leaves surrender available.
  Local Heat reductions are capped by the selected cases' recorded contribution. Outside an encounter, `/crime payfine`
  remains a voluntary settlement of the whole record and Heat, including unreported crimes.
  Mandatory-custody cases and cases already assigned to a sentence cannot be paid away. The configured
  Heat threshold and Outlaw payment policy still apply to each settlement's scope.
- **Kidnapping** is the structural twin of jail, deliberately kept legally distinct — and since
  0.7.5 it is entirely separate from what is physically on the captive. Removing a restraint is not
  a release, and escaping a kidnapper is never a crime.
- **Restraints (0.7.5).** Head, arms and legs are three independent slots, each holding real gear
  with its own durability, applier and provenance. Shackles, handcuffs, duct tape and a bundle
  hood, with keys, struggling, chains, fence and tripwire-hook anchors, escort, pillory, guillotine
  and bunks. Five restraint enchantments — shipped as datapack entries, because an enchantment is a
  registry data entry on 1.21 — a search opened from the crime menu on a restrained subject, and a
  reinforced prison building set. Item state rides in registered data components, 1.21.1 having no
  item NBT.
- **Native lockpicking and locks (0.7.5).** Padlocks, a safe, a cell door, key rings and key molds,
  and a server-owned lockpicking mini-game. **Neither Cuffed nor Locks Reforged is required for any
  of it.** Locks Reforged stays an optional companion for its own locks and fence stock; on a block
  it already owns, MCA: Crime refuses to be the second lock.
- **Configurable law.** Four murder charges qualify for capital sentencing by default. Heat is opt-in.
  See [owner presets](docs/LAW.md) or use `/crime capital show`. Executions still require a lawful
  order and a working device. [Datapack rules](docs/RULES.md) connect custom offenses to gameplay.
- **Ransom.** Somebody has to pay for your captive, and who it is follows a strict priority:
  spouse, parent, adult child, sibling, close relative, and failing all of those, the village
  itself at a lower price. Family payers must be reachable online players.
- **Mugging.** Rob a villager for a modest amount of the active currency (emeralds by default;
  see `integrations.currencyId`) and take a moderate theft charge. Kill that same villager shortly
  afterwards and the death is reclassified as murder during a robbery — the heaviest crime in the mod.
- **Masks and the Mask Station.** Sixteen mask styles in four families — Cloth (`bandana`,
  `highwaymans_domino`, `wrapped_scarf`, `half_veil`), Leather (`leather_mask`, `raven_mask`,
  `jackal_mask`, `stitched_mask`), Clay (`hockey_mask`, `clay_mask`, `comedy_mask`, `tragedy_mask`)
  and Metal (`iron_skull_mask`, `brigand_visor`, `owl_mask`, `blank_iron_mask`) — defer the Heat of
  most crimes while worn. Within a family every style is identical in everything a player can
  measure: the same concealment, the same wear budget (Cloth 48, Clay 64, Leather 192, Metal 256),
  the same cost. None grants armour and none is enchantable. Masks are crafted at a **Mask Station**
  (`mcacrime:mask_station`, a wooden bench crafted from planks, clay, leather and string) from a
  material, a binding and an optional dye; the same station **restyles** a mask into another style of
  the same family, carrying its wear, name, lore, enchantments and dye across and refusing anything
  it cannot move honestly. Dye is the vanilla `minecraft:dyed_color` component, so one dye produces
  the same colour it would on a leather cap, and it tints the worn layer as well as the icon.
- **Thief is a real profession.** `mcacrime:thief` is a registered villager profession whose
  workstation is the Mask Station: a recruited thief claims a station, works it, and can be found by
  it. Nothing else may take a Mask Station as its job site, and a thief that loses its station keeps
  the job for a grace period before it lapses rather than being stripped mid-shift.
- **Sand Bottle.** `mcacrime:sand_bottle` is a thrown disruption tool, not a weapon: it deals no
  damage and synthesises no damage event, so nothing raises a false or duplicated charge. Blinding
  somebody who is not fair game is still a crime — one hostile exposure records exactly one incident,
  attributed `non_damaging`. A direct hit blinds for up to 80 ticks, a
  splash within 2 blocks for less, and a blinded guard, thief or mob loses live line of sight past
  arm's reach — pursuit walks to the last place it genuinely saw you. It never erases a memory, a
  case or a warrant, and a 60-tick recovery window per target stops two throwers stun-locking one
  victim. Tuned under `[sandBottle]`; `client.sandParticles` controls the dust.
- **Death loot.** Villagers drop equipped gear and one purchase worth of each available trade; guards
  and archers leave their equipment. Item data is preserved and carried gear is not duplicated.
  Fences leave one item per available selling offer. Configure these defaults under `[loot]` in [CONFIG.md](CONFIG.md).
- **The ledger.** Every crime is a case with an identity, a victim, a community, its witnesses,
  and a disposition: unresolved, fined, served, pardoned, escaped, or expired. Escaping is not
  forgiveness — an escaped case stays actionable, and can still be settled later.
- **Consequences with people, not just numbers.** The victim loses hearts toward you, so does
  their family, so do the witnesses. Rescuing a captive earns them back. Paying a fine returns a
  fraction of it as restitution.

## What it deliberately does not do

No hearts replacement. No trials. No villager turns to crime unless the server asks for it: out of
the box the only villagers who commit crimes are Thieves, and a villager with the Thief occupation robs
players, never another villager. Serious NPC crime — villagers stealing from each other, attacking,
abducting — is off until `npccrime.enableNpcCrime` turns it on, and then goes through the same
witnesses, reports and cases as a player's crime. A player can recruit an eligible relative as an
accomplice, though: that villager is then individually wanted, arrestable, and bailable by family for
what they did. No positive karma for trading, gifting, or clicking through dialogue; those are farmable
and belong to systems that already own them. Mixins stay narrow and are all either vanilla-targeted or
optional: the required config touches vanilla classes only (thirteen common hooks and the client-only
`RestraintPoseMixin`, which poses restrained arms); a second, plugin-gated config applies five small
hooks into Townstead and is skipped entirely when Townstead is not installed; a third, plugin-gated
config touches MCA's own heart, guard-alert and mailbox sites only after matching each by exact
descriptor, degrading that one capability on an MCA build whose shape differs; and a fourth instruments
Locks Reforged's lock-picking menu only after verifying its layout, and is skipped without it. No
per-tick village scans, no AI text generation, no telemetry, no outbound network calls. Turning a
subsystem off changes behaviour only, and deletes nothing; time-based retention does — stale
criminal-villager records, expired bounty contracts, and claims past their retention window are
dropped on a timer.

## Installing

In 0.6.0, bounty payments retain unpaid inventory overflow and uncertain currency outcomes. Use
`/crime collectbounty` to collect queued rewards. Operators can inspect/export/reconcile retained
receipts with `/crime recovery`; see [upgrading and recovery](docs/MIGRATION.md).

Drop the jar in `mods/` alongside MCA Reborn. That is the whole installation; the mod works
standalone.

**Architectury is not required by this mod.** MCA's version in `gradle.properties` does not use it; this mod names no
Architectury type, so a user is not blocked.

**The MCA dependency range is pinned to the one tested NeoForge 1.21.1 build of MCA Reborn** (see `gradle.properties`); widen it only after the gameplay matrix has been run on another build. No class in this mod names an MCA type. Every MCA class
and member is resolved by name at runtime, against whichever package root the installed MCA
actually uses. Anything MCA has removed degrades to "absent" per member rather than throwing, so a
future MCA that drops one method loses one feature instead of crashing a server.

---

## Credits

**Restraint item artwork:** TheWiggleDuck designed and provided custom textures for the three
restraint items (open cuffs, locked cuffs, and rope) used in this release.

## With the rest of the suite

Each add-on works alone, and any combination works.

| Installed | What you get |
|---|---|
| **Crime** alone | Karma and Heat, the seventeen built-in crimes, witnesses, guards, jail, kidnapping, ransom, mugging, fines, the ledger, and a built-in per-village standing store |
| **+ MCA: Reputation** | Crime becomes the single producer for villager assault and killing; every case becomes a public incident the village can gossip about, and paying a fine or serving a sentence reads publicly as making good |
| **+ Townstead** | Crime reads the settlement: a collapsed or immobile villager stops being treated as a witness or a suspect, villagers on shift are passed over when guards are drafted, temporary cells are never dug inside a registered building, a display tool is no longer dropped as duplicate loot, and Townstead plays its own reactions when a crime, an arrest or a release becomes public |
| **+ MCA Capitals** | The player who rules a capital can issue a **royal decree**: a player below Noble status is wanted in that village alone, and its guards stop them there to pay a fine or surrender. A decree is not a crime and touches no Heat, Karma, bounty or case |

Nothing here depends on MCA: Reputation at compile time, and removing it leaves this mod working
on its own store. The handover is a real handshake rather than a guess — one mod produces each
deed, never both and never neither. `/crime debug integrations` reports which.

**Townstead is optional and reached only by reflection.** No class in this mod names a Townstead
type; the adapter under `compat/townstead` matches members by name and arity, and the five Townstead
mixins name their targets as dotted strings in a `required: false` config whose plugin refuses to
apply anything unless Townstead is installed and the target class is really there. With Townstead
absent — the normal case — nothing is asked, nothing is logged as a problem, and crime behaves
exactly as it does today. The whole integration can be switched off with `townstead.enabled`, and
each part of it is a separate switch under `[townstead]`; a switch that is on while the Townstead
surface behind it is missing is reported as *degraded* by `/crime validate` and
`/crime debug townstead`, never silently ignored. Two further layers are opt-in and off by default:
**property law**, where marked settlement containers and buildings have an owner and taking from one
can be a crime, and **civic work**, where an eligible case can be settled by doing something useful
for the settlement instead of paying its fine. See
[the compatibility matrix](docs/COMPATIBILITY.md#townstead-integration-matrix-townstead) for what is available, degraded and unavailable.

**MCA Capitals is optional and reached only by reflection** under `compat/capitals`, the same way.
Royal decrees are switched by `[capitals]` and `[capitals.decrees]`; without Capitals nothing is asked
and a decree command is refused because nobody can be shown to rule. The ruler opens the Crime menu on
a guard or a court officer of their capital and chooses **Royal decree**, or uses `/crime decree`.
Neither needs an operator level, because the throne is read from Capitals on the server for every
action. See [Compatibility & Integrations](docs/COMPATIBILITY.md).

**Blueprint prisons.** MCA's prison tags include Crime's reinforced bars, the gapped bars and the cell
door, so they count toward MCA's prison exactly like iron bars and an iron door, with or without any
companion: eight bars, a door and a vanilla bed (a bunk is not a bed). On MCA 7.7.36+ a room counts the
blocks standing inside it, not its walls, so the bars and that door go inside the room, for iron and for
Crime's blocks alike. See [Restraints, Jail & Custody](docs/CUSTODY_JAIL_AND_DEVICES.md#permanent-jails--blueprint-prisons).

## Seeing where you stand

- A **reputation card** opens from a small button at the bottom-left of the player model in your
  inventory: karma, standing, Heat, whether you are Wanted, your remaining sentence, whether you
  are a legal target, and who is holding you.
- **Nameplates** are tinted by band. Neutral is left completely untouched, and the colour is
  applied so that a nickname or formatting mod keeps its own styling.
- **Ambient messages** tell you when your band changes, when a villager witnessed something, and
  *why* a guard is currently pursuing you — there are four distinct reasons and the game names the
  one that applies.
- **Chat colouring** by band exists but is **off by default**, and is server-authoritative when
  enabled.

## Help in the game (0.8.0)

**The field guide.** Craft a **Field Guide** from a book and an iron nugget, or type `/crime guide`, for a
fifteen-chapter book: first steps, law and identity, crime and defence, restraints, moving a prisoner, the
pillory, jail, execution devices and traps, locks, masks, property and reporting, kidnapping and rescue, the
guard service, other mods, and server administration. Every chapter shows numbered steps (what to do, what it
needs, what you will see, why it can be refused, what to try next) and ends with the rules this server is
actually using. `/crime guide <chapter> chat` reads a chapter in chat instead; tooltips name the chapter that
explains an item.

`/crime help` lists the older quick topics and `/crime help <topic>` opens one: `commands`, `targeting`,
`guillotine`, `keys`, `keyring`, `keymold` and `masks`. Help is read-only, works for every player and from the
console, and `/crime` on its own shows the overview. Tooltips give one line of guidance; hold Shift for the rest and
the matching topic. The Mask Station's **?** button prints `/crime help masks`. The short versions:

**Pointing a command at a villager.** `/crime mug` and `/crime report` use the villager or guard under your
crosshair, within 4 blocks and in clear sight; they never pick somebody else nearby. Operator commands
(`/crime job assign thief|fence`, `/crime job clear`, `/crime debug villager`) use the villager under your
crosshair too; aiming at nothing, they take the only visible MCA villager within 8 blocks, and ask you to
look at one when there are several. Each also accepts an explicit `[target]` (one entity, any selector),
which is how to run it from the console or a command block. A refusal says why: nothing in reach, the wrong
kind of entity, a wall in the way, several candidates, or MCA villager recognition unavailable.
`/crime debug target [target]` shows what a command saw, and `/crime debug mca` shows the MCA binding.

**The pillory and guillotine.**

1. Place a **Pillory** on solid ground. It is two blocks tall.
2. Place the **Guillotine** on top of its upper half (three blocks of height in all); it faces the way the
   pillory does. Crouch while holding a block to place it against the device instead of using the device.
3. Lead the restrained subject on a chain to within a few blocks of the pillory and right-click its boards:
   a villager walks onto the spot, a player must be brought to it, and the action bar names who was secured.
   Leading several people, you pick one from a list in chat; with nobody led, the boards take only the one
   person actually standing at the spot, never a bystander. Putting somebody nobody holds in lawful custody
   into the pillory is capturing them, and you are asked to confirm first.
4. Use the frame to drop the blade, and again to raise it. The blow only lands on a subject under a capital
   sentence under the effective law while capital punishment and the guillotine are
   enabled; otherwise the blade falls harmlessly and the action bar says why.
5. Right-click the boards to release the subject. Releasing somebody is not a pardon.

Guards carry out sentences at an assigned execution site; the operator commands are in
`/crime help guillotine`, and the timing settings in [CONFIG.md](CONFIG.md).

**Copying keys.**

1. Use a blank **Key** on your own padlock, safe or cell door to bind it to that lock.
2. Two or more bound keys in a crafting grid make a **Key Ring**; a ring and more keys add to it; a ring
   alone gives back its last key. A renamed key keeps its name on the ring.
3. A bound key and a clay ball, or a blank **Key Mold** and a bound key, make a recorded Key Mold. The key
   comes back.
4. Fire the mold in a furnace into a **Baked Key Mold**, then cast a key with an iron ingot. A mold casts
   four keys.
5. A key alone in the grid is reset to a blank key, erasing its binding. Rekeying a lock stops every old
   key, ring entry and later copy from opening it.

**Dyeing masks.** Every style takes all 16 dyes. At the **Mask Station**, put a dye in the third slot while
making a mask, or put a mask in the first slot and pick its own style to recolour it; another style of the
same family restyles it and keeps its wear, name and enchantments. Two dyes blend like leather armour, and
a water cauldron washes the colour out. In creative, the **Masks** tab holds every style in every colour.

## Commands

Everything is under `/crime`. Checking your own standing and acting on your own situation needs no
permission; reading someone else's needs level 2. Setting heat also needs level 2 so command blocks
can use it; other administrative changes need level 3.

For ordinary play, open MCA's villager interaction screen and choose **Crime…**. If a supported MCA
layout cannot be bridged, Shift+interact with an empty hand opens the same server-issued menu. The
gameplay commands below are accessibility fallbacks and use identical validation, timing, locks,
cooldowns, and finite accounts.

```
/crime guide [chapter] [chat [page]]         the field guide, or one chapter (in chat with `chat`)
/crime help [topic]                          the quick topics (commands, targeting, guillotine,
                                             keys, keyring, keymold, masks)
/crime karma                                 your karma and band
/crime status                                karma, band, Heat, Wanted, sentence, charges, options
/crime payfine                               pay off cases in the active currency, oldest first
/crime surrender                             surrender near a guard, jail, or lawful player
/crime mug                                   threaten the exact villager in your crosshair
/crime ransom                                demand a ransom for the captive you hold
/crime payransom                             pay a ransom for a held relative
/crime escape                                begin timed work against your restraint
/crime releasecaptive                        release any captive record you own
/crime decree issue <player> [reason]        as a capital's ruler, decree a player wanted here
/crime decree withdraw <player>              as its ruler, withdraw a decree standing here
/crime decree pay                            pay the decree standing against you here
/crime decree list                           decrees against you; for a ruler, those standing here
/crime guard status|join|duty [on|off]|board|accept <task>|abandon|handover|collect|leave
                                             the player guard service (see the guide's Guard chapter)
/crime evidence status|cases                 what can be attached here; the cases you may look into
/crime evidence view|attach <case>           a case's attachments; describe your held item on it
/crime evidence note <case> <text>           add a note to a case, kept as a claim
/crime device load <pos> <subject>           load the prisoner you lead (what the boards' list runs)
/crime rules status                          the rules in force and where they come from

/crime query <player>                        another player's full status           (level 2)
/crime ledger <player>                       another player's every crime record    (level 2)
/crime debug villager [target]               a villager's crime and job state       (level 2)
/crime debug custody|actions                 custody or action state                (level 2)
/crime debug target [target]                 how a command would choose its target  (level 2)
/crime debug mca                             the MCA binding and villager recognition (level 2)
/crime debug integrations                    API version, bridge state, outbox      (level 2)
/crime debug outbox [dead]                   queued or dead-lettered cross-mod work (level 2)
/crime debug thief [villager]                why a villager may or may not mug now   (level 2)
/crime debug capitals                        the MCA Capitals binding and this village (level 2)
/crime guard list                            every guard commission                 (level 2)
/crime npccrime status                       serious NPC crime episodes running now  (level 2)
/crime facility jails                        current jails and their cells          (level 2)

/crime validate                              run config validation                  (level 3)
/crime reload                                reload datapack crime definitions       (level 3)
/crime set heat <player> <value>             also available to command blocks       (level 2)
/crime set karma <player> <value>                                                   (level 3)
/crime clearheat <player>                                                           (level 3)
/crime jail <player> <ticks>                 ticks are online ticks                 (level 3)
/crime release <player>                      clears jail and kidnapping alike       (level 3)
/crime assignjail <pos> [radius]                                                    (level 3)
/crime repair <player> [inspect]             find, explain and fix a stuck sentence (level 3)
/crime decree void <player>                  clear every decree against a player    (level 3)
/crime job assign thief|fence [target]       give the aimed or named villager a criminal job (level 3)
/crime job clear [target]                    clear the aimed or named villager's job (level 3)
/crime guard appoint <player> [village]      commission a guard                     (level 3)
/crime guard revoke <player>                 end a commission                       (level 3)
/crime facility policy [policy]              how this world provisions jails        (level 3 to change)
/crime facility autocommission on|off        build jails for new villages           (level 3)
/crime facility commission <name>            build a permanent jail in this village (level 3)
/crime facility register <from> <to> <name>  register a jail you built             (level 3)
/crime facility retire <id>                  retire a permanent jail                (level 3)
/crime npccrime profile <villager> <archetype>  give a villager a hidden propensity  (level 3)
/crime npccrime stop <episode>               end a running episode                  (level 3)
```

`/crime debug integrations` deliberately emits no player UUIDs, so its output can be pasted
straight into a bug report. `/crime release` is the universal backstop: it frees a player from a
sentence, from a kidnapper, or from their own captive, whichever applies. Since 0.7.7 it forgives
nothing: the charges are released from the sentence for a later arrest, and guards hold off for
`jail.adminReleaseRecoveryTicks`. `/crime repair <player> inspect` names what is wrong with a stuck
prisoner before `/crime repair <player>` fixes it.

## Configuration

`config/mcacrime-common.toml` (server-authoritative) and `config/mcacrime-client.toml`
(presentation only). Every option, its default, its range, and what switching it off actually does
is in **[CONFIG.md](CONFIG.md)** — including which options are declared but not yet wired.

### The Mask Station and Sand Bottles

```toml
[maskStation]
    enableMaskStationCrafting = true
    enableMaskRestyling = true

[sandBottle]
    enableSandBottles = true
    sandCooldownTicks = 80
    sandDirectDurationTicks = 80
    sandSplashDurationTicks = 40
    sandRadius = 2.0
    sandRecoveryTicks = 60
    sandAffectsPlayers = false
```

Turning station crafting off closes any open station menu at the next tick and hands the inputs
back; the block, its recipes and its worksite claim are untouched, so a thief keeps its job.
Turning restyling off hides every restyle style from the catalogue and leaves ordinary crafting
alone. For sand, the master switch stops new throws immediately — a bottle already in flight
applies nothing and discards itself, ammunition already spent is not refunded, and an effect
already running finishes normally. `sandAffectsPlayers` can only ever subtract: with it on, the
server's own PvP setting and team friendly-fire rules still apply, and catching yourself in your
own splash is never PvP.

Two more keys worth naming here. `memory.emptyHandApologyMode` (`CONTEXTUAL_DIRECT` by default,
or `MENU_ONLY`) decides whether a non-sneaking empty-hand right-click on a villager you wronged
apologizes directly or only the Crime menu does. `client.sandParticles` (`NORMAL`, `REDUCED` or
`OFF`) is presentation only — a blinded NPC is exactly as blind at every setting.

### Currency

`integrations.currencyId` selects what fines, bail, ransom, theft and bounties are paid in:
`mcacrime:emerald` (the default), `mcacrime:item` (the item named by `integrations.currencyItem`,
one item per unit), and `mcacrime:numismatic` (the Numismatic Overhaul purse, offered only when
that mod is installed; its balance is in bronze — 100 bronze is one silver, 10000 is one gold).
Economy mods register further ids at common setup with `McaCrimeApi.registerCurrency`. An id
nothing has registered falls back to `mcacrime:emerald` with a single warning rather than taking
fines, bail and ransom offline; `/crime validate` also reports an unregistered `currencyId`.

```toml
[integrations]
    currencyId = "mcacrime:item"
    currencyItem = "minecraft:emerald"
```

```toml
[integrations]
    currencyId = "mcacrime:item"
    currencyItem = "numismaticoverhaul:bronze_coin"
```

`currencyItem` is only read when `currencyId` is `mcacrime:item`, as a registry id. An item that is
absent, unparseable, or not registered falls back to emeralds with one warning, not one per
transaction. `mcacrime:numismatic` has no item form of its own: it spends and pays into the purse
attachment, not the inventory, so an item currency and the Numismatic purse are two different
balances even when both eventually mean coins. Numismatic Overhaul (Reforged Again) hard-depends on
owo-lib without declaring it, so install owo-lib alongside it or the server fails at Mixin
bootstrap before any mod loads.

Money already owed follows the currency it was earned in, not the currency configured when it is
paid. A queued payout (a bounty, a recovered-property lot) records the provider id it was
created with — for `mcacrime:item` that is `mcacrime:item/<namespace>/<path>`, naming the exact
item — so switching `currencyItem` afterwards does not change what a pending payment is owed in.

## Compatibility

Epic Fight's battle mode can swallow the right-click that would open MCA: Crime's menu (armed, or
holding a restraint) — MCA's own empty-handed conversation screen is deliberately not forwarded;
use Epic Fight's vanilla mode or set key_conflict_resolve_scope = NONE for that. Three MCA
bridges that ship alongside it are detected by id: "MC-Epicly-A" (`mcea`) and "EpicFight-MCA Patch"
(`efmca`) both make MCA villagers immune to all player damage, and "MCA Skin x Epic Fight
Compatibility" (`mcaefcompat`) is client rendering only and is reported rather than acted on.
MCA: Crime forwards the swallowed interaction and can only report the damage block. See
[Compatibility & Integrations](docs/COMPATIBILITY.md#epic-fight-efmca-mcea--mcaefcompat).

Dramatic Doors adds a `waterlogged` property to every door. From 0.7.7 the cell door and reinforced
bars carry it like any vanilla door; earlier versions of MCA: Crime fail during block registration with
Dramatic Doors installed.

## For pack authors

Crime definitions are datapack-driven, and so are the incidents this mod publishes to MCA:
Reputation:

```
data/<namespace>/mcacrime/crimes/*.json
data/<namespace>/mcareputation/incidents/*.json
```

`/crime reload` swaps them in and reports the counts; `/crime validate` lists every problem with
its file and field. Schemas and worked examples are in **[DATAPACK.md](DATAPACK.md)**, along with the
dynamic key recipes and the recipe-book unlock advancements (0.8.0).

A resource pack that retextures masks should also cover the dyed art 0.8.0 adds: each style's
`<style>_dyed` and `<style>_dyed_detail` textures (item and worn) and its `<style>_dyed` item model, which
the style's own model selects through the `mcacrime:dyed` predicate. See the 0.8.0 entry in
[CHANGELOG.md](CHANGELOG.md).

## For mod authors

A server-authoritative Java API — read-only but for two clemency methods over a capital sentence —
plus events that include two cancellable Pre events. 0.7.5 is **API version 2**: physical restraint,
transport, detention, lock and capital-sentence views, eight new events, and
`RestraintRegistrationApi` for another mod's own restraint definitions and searchable inventories.
See **[API.md](API.md)**.

## Upgrading an existing world

Older saves are migrated on load, up to schema 19 (0.8.2–0.9.0 add only additive NBT fields), without a
server or a config being consulted. `0.9.0` uses **network protocol 24**, so client and server must be
updated together; `0.7.5` also retired twenty-one config keys whose replacements are named one for one
in [CONFIG.md](CONFIG.md). The migration is **not reversible** — take a copy of your world first. The
policy, what changes about village identity, and what an old jar does with a new save are in
**[docs/MIGRATION.md](docs/MIGRATION.md)**.

## Documentation

Start with the **[Documentation Hub](docs/README.md)** or jump straight into **[Getting Started](docs/GETTING_STARTED.md)**.

### Player & Admin Guides (`docs/`)

| Guide | What is in it |
|---|---|
| [docs/README.md](docs/README.md) | Documentation hub organized for players, server owners, and pack makers |
| [docs/GETTING_STARTED.md](docs/GETTING_STARTED.md) | Supported MC 1.20.1 Forge & 1.21.1 NeoForge (`0.9.0`) versions, controls, Field Guide, and first 10 minutes |
| [docs/LAW_AND_ENFORCEMENT.md](docs/LAW_AND_ENFORCEMENT.md) | Karma bands, Heat, all 16 crimes, witnesses, victim memory, apologies, combat rules, news & bounties |
| [docs/CUSTODY_JAIL_AND_DEVICES.md](docs/CUSTODY_JAIL_AND_DEVICES.md) | Restraints, keys, chains, pillories, gallows, guillotines, kidnapping, ransoms, permanent jails & recipes |
| [docs/LOCKS_AND_MASKS.md](docs/LOCKS_AND_MASKS.md) | Padlocks, safes, key molds, lockpicks, Mask Station, 16 dyeable masks, sand bottles, thieves, fences & guard duty |
| [docs/COMMANDS.md](docs/COMMANDS.md) | Complete `/crime` command & subcommand reference with target rules and permission tiers |
| [docs/CONFIGURATION.md](docs/CONFIGURATION.md) | Config files, live reload behavior, restraint presets, 17 world game rules & all 551 config keys |
| [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) | Companion integrations (MCA: Reputation, Townstead, Quests, Capitals, Kingdoms, Locks Reforged, Exposure, Epic Fight, Cuffed) |
| [docs/PACK_AUTHORS.md](docs/PACK_AUTHORS.md) | Datapack & resource pack JSON schemas with inline examples, tags, Java API overview & 1.21.1 port notes |
| [docs/MIGRATION.md](docs/MIGRATION.md) | Schema 19 upgrades, safe mod removal checklist, `/crime repair` & `/crime recovery` workflows |
| [docs/FAQ.md](docs/FAQ.md) | Frequently asked troubleshooting questions and bug-report diagnostic checklist |

### Repository Technical Reference

| File | What is in it |
|---|---|
| [CONFIG.md](CONFIG.md) | Automated key-coverage configuration reference |
| [DATAPACK.md](DATAPACK.md) | Repository datapack schemas and notes |
| [API.md](API.md) | Public Java API (`dev.otectus.mcacrime.api`), events, and failure contracts |
| [CHANGELOG.md](CHANGELOG.md) | Release notes |
| [CURSEFORGE.md](CURSEFORGE.md) | Store listing summary |

## Building

Needs the Java toolchain configured in `build.gradle`. The build resolves it through the Gradle wrapper
and the foojay resolver if needed, so it works on any machine without needing `JAVA_HOME` pinned.

```bash
./gradlew build
```

`build/libs/mcacrime-<version>.jar` is the release artifact. The build also runs
`checkJarContents`, which fails if a companion mod's classes ever end up shaded into it.

To include every optional integration in a release, build the NeoForge sibling projects
`MCAReputation_1.21.1`, `MCAQuests_1.21.1` and `Locks_Reforged_1.21.1` first, then require all three
adapters when building Crime. For example, build Reputation first:

```bash
cd ../MCAReputation_1.21.1 && ./gradlew build
```

```bash
./gradlew build -PrequireReputation=true -PrequireQuests=true -PrequireLocks=true
```

Without the corresponding `require` flag, an unavailable sibling excludes that optional adapter.
Release flags make a missing dependency fail the build. If Locks is installed but the cuff adapter
is unavailable, cuff escape reports the problem and never substitutes a timed escape.

The test suite includes a probe that replays the entire MCA binding manifest against the real MCA jars
listed in `mca_probe_versions` in `gradle.properties`, each in its own class loader, and fails if anything
the mod needs has been renamed or removed. Because no class names an MCA type, the compiler can no
longer catch that; this is what replaces it. Add a version to `mca_probe_versions` whenever MCA moves again.

MCA Reborn loads in the NeoForge development runtime. Unit tests boot its mod loader, and
`runGameTestServer` exercises real world and attachment behavior (`mcacrime-0.9.0.jar`). Use
`townsteadProbeTest -Ptownstead076Jar=<path> -Ptownstead081Jar=<path> -PrequireTownsteadProbe=true`
to replay the reflective & bytecode mixin compatibility probes against shipped Townstead builds.

## Licence

GPL-3.0-only, because this mod links against MCA Reborn's internals. See [LICENSE.md](LICENSE.md).

### Permanent jail registry in 1.0.1

`/crime facility jails` hides retired records. Scripts that need every registration should use `/crime facility jails all` and request subsequent pages explicitly. Use `inspect <id>` for one site or `inspect` for active sites in this dimension. See [commands](docs/COMMANDS.md) and [intake and restoration](docs/CUSTODY_JAIL_AND_DEVICES.md#managing-permanent-registrations-in-101).
