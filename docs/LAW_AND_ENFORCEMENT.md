# Law, Karma, Heat & Enforcement

MCA: Crime separates **long-term moral reputation (Karma)** from **short-term legal urgency (Heat)**. Karma decides how villagers and guards treat you day to day; Heat decides whether town guards ignore you, demand a fine, arrest you on sight, or post a bounty on your head.

---

## Karma & Reputation Bands

Karma ranges from **`-1,000,000`** to **`+1,000,000`** by default (`karmaMin` / `karmaMax`, starting at `0`). Positive deeds—trading, gifting, completing quests, defending villages, stopping thieves, rescuing captives, serving as a guard, or paying restitution—raise Karma, while crimes lower it.

![Inventory reputation sidebar showing Negative Outlaw karma, Heat 100, and WANTED status](/screenshots/docs/mca-crime/outlaw-reputation-card.webp "Track live Karma, local Heat, Standing, and active jail timer on the Inventory Reputation Card.")

| Band | Default Karma Range | World Behavior |
|---|---|---|
| **Lawful** (`BLUE`) | `+100` and above (`karmaBlueThreshold`) | Discounts on fines (`0.5x`), favorable guard/villager reactions, eligible for lawful guard status. |
| **Neutral** (`GREY`) | `-99` to `+99` | Standard baseline citizen standing. |
| **Outlaw** (`RED`) | `-100` and below (`karmaRedThreshold`) | Villagers within `10` blocks flee (`enableVillagerFlee`); fences offer deeper discounts (`maxKarmaDiscount`); configurable legal-target rules (`redIsLegalTarget` / `outlawCombatLegal`). |

### Natural Karma Decay

Karma slowly normalizes toward `0` over time by **`1` point per online Minecraft day (`24000` ticks)** (`karma.karmaDecayPerDay = 1`), whether above or below zero.

---

## Heat, Wanted Status & Escalation

Heat starts at `0` (upper clamp `1,000,000`), bleeding off naturally by **`1` point per online minute (`1200` ticks)** (`heat.heatDecayPerMinute = 1`) while staying out of trouble.

| Threshold / Rule | Default | Enforcement Effect |
|---|---|---|
| **Heat Accumulation** | Only when witnessed (`requireWitnessForHeat = true`) | Unwitnessed offenses still apply Karma (`unwitnessedKarmaFactor = 1.0`), while Heat is reserved for crimes someone observed or reliably overheard. |
| **Wanted Threshold** | `50` (`bands.wantedHeatThreshold`) | Marks you **Wanted**. Town Guards within `16` blocks confront and challenge you (`enableGuardChallenge`) or pursue on sight if challenges are disabled. |
| **Guard Challenge Window** | `300` ticks (`15s` within `6.0` blocks) | Guards state your charges and offer a window to pay, surrender, or run. Refusing/fleeing keeps you a lawful target for `2400` ticks (`resistingArrestTicks`). |
| **Jailable Heat Threshold** | `80` (`fines.jailableHeatThreshold`) | At or above this Heat, guards refuse pure fine payments (`redCanPayFine = false` also requires Outlaws to surrender first). |
| **Automatic Bounties** | `bounty.enabled = true` | Wanted targets earn scaled bounties (`baseBounty = 8` + `2.0x` unresolved Heat + `0.25x` unpaid fines + `4` per prior closed warrant, clamped `1–128`). |

---

## All 17 Built-In Crimes

Crimes are defined in datapack JSON files under `data/mcacrime/mcacrime/crimes/*.json`. Every crime multiplies its base values by `witnessedMultiplier` (`1.0` default). By default, unwitnessed crimes still apply Karma (`unwitnessedKarmaFactor = 1.0`), whereas Heat is only added when witnessed (`requireWitnessForHeat = true`).

| Crime ID | Karma Delta | Heat Delta | Victim Tag | How It Triggers & Special Rules |
|---|---|---|---|---|
| `mcacrime:theft` | `-8` | `+12` | `villager` | Pickpocketing a villager or stealing from protected Townstead/owned containers. |
| `mcacrime:harm_villager` | `-10` | `+15` | `villager` | Hurting a non-guard villager above the accidental hit threshold (`2.0` max damage, 1 hit per `6000`-tick window). |
| `mcacrime:extortion` | `-12` | `+10` | `villager` | Coercing or mugging a villager via the Crime menu or intimidation. |
| `mcacrime:assault_guard` | `-15` | `+25` | `guard` | Attacking a Town Guard or elite bounty guard (`minorHarmGrace` does **not** excuse guard hits). |
| `mcacrime:jailbreak` | `-20` | `+30` | *(none)* | Breaking out of handcuffs, chains, detention devices, or fleeing active sentenced custody/jail. |
| `mcacrime:kidnap` | `-40` | `+35` | `villager` | Binding/restraining a villager (or kidnapping a player when `enableKidnappingPlayer = true`) and abducting them. |
| `mcacrime:kill_villager` | `-50` | `+40` | `villager` | Slaying an innocent villager. Also incurs major MCA: Reputation tragedy if enabled. |
| `mcacrime:mugging_murder` | `-70` | `+55` | `villager` | Killing a villager while actively extorting or mugging them. |
| `mcacrime:kill_guard` | `-80` | `+60` | `guard` | Slaying a resident Town Guard. One of four default capital offenses. |
| `mcacrime:kill_bounty_guard` | `-60` | `+45` | `guard` | Slaying a temporary elite bounty guard dispatched on an active warrant (`1.0.1`). Non-capital by default; configurable via `crimeWhitelist` and `lawOverrides`. |
| `mcacrime:assault_player` | `-10` | `+15` | `player` | Attacking another player (only counts when `pvpCountsAsCrime = true`; disabled by default). |
| `mcacrime:murder_player` | `-50` | `+40` | `player` | Killing another player (only counts when `pvpCountsAsCrime = true`). |
| `mcacrime:possess_contraband` | `-8` | `+12` | *(none)* | Being inspected/caught carrying items tagged in `#mcacrime:illicit_goods` (`enableContraband = true`). |
| `mcacrime:lock_tampering` | `-6` | `+10` | *(none)* | Picking or forcing a padlocked chest/door/safe (`visualRadius = 10`, `soundRadius = 6`, remembered `5` days). |
| `mcacrime:mugging` | `0` | `0` | `player` | Completed NPC street thief mugging record (scored internally for justice/reports, not player Heat). |
| `mcacrime:attempted_mugging` | `0` | `0` | `player` | Failed/aborted NPC mugging attempt record. |
| `mcacrime:aiding_a_criminal` | `0` | `0` | *(none)* | Accomplice / aiding record (`enableAccompliceWitness = true`). |

> [!NOTE]
> **Accidental Hits vs Assault:** A single light bump or accidental punch against a non-guard villager dealing at most `minorHarmMaxDamage` (`2.0` — one heart after armor) defaults to an **accident** (`enableMinorHarmForgiveness = true`) rather than assault—provided you do not hit the same villager again inside `minorHarmWindowTicks` (`6000` ticks) or strike more than `minorHarmMaxVictimsPerWindow` (`3`) different victims in that window.

---

## Witnesses, Line of Sight & Awareness

When an illegal act happens, MCA: Crime scans nearby MCA villagers (`detection.witnessRadius = 12` blocks visually, scaled by each crime's awareness settings):

![Live frisking and robbery inventory screen flagging witnessed theft crimes](/screenshots/docs/mca-crime/witnessed-robbery-search-screen.webp "Search vulnerable targets' pockets—watch out for witnesses reporting theft to village guards.")

- **Sight & Obstruction:** Direct visual witnesses require line-of-sight and record identity observations (`enableObservations = true`, statute length `168000` ticks / 7 Minecraft days, nearest `8` witnesses saved per crime record).
- **Sound Detection:** Actions with an acoustic radius (such as `lock_tampering` with `soundRadius = 6` scaled by `crimeAwareness.auditoryWitnessRadiusMultiplier = 1.0`) alert nearby villagers who hear disturbance; lower report confidence (`< 0.6` threshold) prompts guards to investigate rather than arrest on the spot.
- **Unconscious / Bound / Blinded Victims:** Head restraints, `sand_bottle` blindness, and Townstead incapacity states block new observations cleanly (`respectIncapacity`).
- **Witness Reporting & Reaction:** Non-guard witnesses flee, hide, or seek guards within `reportRadius = 24` blocks (taking `reactionNavigationIntervalTicks = 10`, up to `64` concurrent village reactions), and direct witnesses can pass hearsay gossip to nearby relatives (`enableWitnessGossip = true`).

### Family Loyalty & Relationships

Close family members (`SPOUSE`, `PARENT`, `CHILD`, `SIBLING`) evaluate a loyalty score (`hearts * loyaltyHeartsWeight + tierBonus` vs `loyaltyThreshold = 50`) via `[relationship.familyLoyalty]`:
- **Loyal cover:** When Heat is at or below `loyaltyMaxCrimeHeat` (`60`), loyal relatives stay silent (`notifyOnLoyalWitness = true`) instead of testifying.
- **Serious violence & Heat ceiling:** Above `loyaltyMaxCrimeHeat = 60`—or if a relative has a `lawfulPersonalities` trait penalty—family members report crimes like any other citizen.
- **Family support:** High-relationship relatives (`accompliceHeartsRequired = 65`) can also act as lookouts, distractions, or escape helpers (`[npccrime.accomplices]`) or post bail (`enableFamilyBail = true`).

---

## Victim Memory, Intimidation & Apologies

Villagers do not immediately suffer total amnesia after escaping a fight. Instead, MCA: Crime stores **structured per-villager memories** (`victimMemory` & `memory`):

![Villager Crime action modal listing Mug, Restrain, Search, and Apologize options with tooltips](/screenshots/docs/mca-crime/crime-interaction-menu.webp "Coerce, restrain, search, or apologize through the dedicated villager Crime interaction menu.")

- **Memory Duration & Cap:** Each villager stores up to **`24`** memories (`maximumMemoriesPerVillager`), fading over time (`memoryDecayMultiplier = 1.0`, cleared cleanly per crime type or apology).
- **Intimidation:** While threatening a villager with a weapon in `#mcacrime:weapons` (excluding `#mcacrime:weapons_blacklist`) or via the Crime menu (`muggingChannelTicks = 60` ticks):
  - Cautious unarmed villagers may freeze (`freezeComplyingVictims = true`) and pay out or keep quiet under fear (`enableDynamicCompliance = true`).
  - Town Guards, armed villagers (`armedVillagersCanResist = true`), bold personalities above `complianceResistThreshold = 0.6`, and entities in `#mcacrime:always_resists_weapon_threats` / `#mcacrime:armed_villager_roles` **refuse to comply** and retaliate or call help (`complianceHelpThreshold = 0.5`).
  - Fear fades or backfires if allies arrive or weapon threat breaks within `meleeThreatRange = 6.0` / `rangedThreatRange = 24.0`.
- **Apologies & Making Amends:**
  1. Wait out the **`24000`-tick (1 Minecraft day)** cooldown after an incident (`victimMemory.apologyCooldownTicks`).
  2. Put away any weapon (empty main hand, no weapon in off-hand).
  3. **Right-Click** the villager without sneaking (`memory.emptyHandApologyMode = CONTEXTUAL_DIRECT`), or use the Crime menu option.
  4. Restitution and apologies (`enableRestitution = true`, `enableApologies = true`) repair villager hearts and mark MCA: Reputation incidents as forgiven/atoned!

---

## Combat Rules, Self-Defense & Outlaws

- **Thief Defense & Combat Policy (`villageJustice.thiefCombatPolicy`):** Controls when force against Street Thieves is lawful (`thiefDefenseGraceTicks = 1200` ticks / 1 real minute after being mugged; default policy `ALL_THIEVES`, alongside stricter `NORMAL_LAW` and `EVIDENCE_REQUIRED` options). Attacking a Town Guard is always `assault_guard`.
- **Outlaw Combat (`enforcement.outlawCombatLegal = true`):** Attacking or killing an Outlaw (Red-band player or restrained/active Outlaw villager not already in custody) incurs no charges, Karma loss, Heat, or guard response by default (separate from `redIsLegalTarget = false`, which controls whether guards proactively hunt Red-band players without Wanted Heat, and `pvpCountsAsCrime = false` for non-outlaw players).
- **Guards & Pursuit (`guardAggroRadius = 16.0`):** Guards challenge Wanted targets (`Heat >= 50`), enforce `resistingArrestTicks` (`2400`), subdue offenders non-lethally when masked unless lethal force is allowed (`maskedOffenderLethalForce = false`), and villagers within `villagerFleeRadius` (`10.0`) flee Outlaws (`enableVillagerFlee = true`).
- **Elite Bounty Guards, Nonlethal Capture & 5-Minute Escort Rescues (`1.0.1`, `[bounty]`):**
  - Open warrants on wanted outlaws dispatch temporary Netherite-armored MCA bounty guards (`enableBountyGuards = true`, `bountyGuardsPerParty = 2`, `bountyGuardHealth = 40.0`, `Curse of Vanishing`) bound strictly to the issuing jurisdiction—never triggering civilian panic, bed/population drift, or equipment/XP drops.
  - Bringing the target down to `<= bountyCaptureHealthFraction` (`0.25` max HP) clamps the blow non-lethally and begins a visible **`ESCORT`** rescue window (`bountyEscortDurationTicks = 6000` online ticks minimum, paused while offline) with a synced countdown, destination, and cuff-struggle HUD.
  - During the escort walk, captives can struggle free with alternating `Attack`/`Use` inputs (`bountyStruggleRequiredInputs = 76`, 2× faster while escorts are distracted fighting hostile monsters, granting `bountyEscapeGraceTicks = 2400` without adding a pre-sentence `jailbreak` charge), or be rescued at close range by a friend or on-duty Town Guard (`Rescue` action). Unmasked recognized rescuers are charged with `mcacrime:aiding_a_criminal` (and on-duty Town Guards have their duty suspended), while an active mask conceals identity and banks deferred Heat cleanly; neither rescue nor recapture awards farmable rewards.

---

## Crime Reports, Village News, Ledger & Evidence

MCA: Crime tracks an authoritative audit trail for every village incident (`ledger`, `reports`, `evidence`):

### Case Registry Screen & Player Access
All players can open the **Case Registry Screen** (`CaseRegistryScreen`) without operator privileges or optional mods:
- **How to open:** Choose **Inspect Village Cases** from an MCA villager/guard interaction menu, press the **`K`** keybind (rebindable in Controls), or run **`/crime reports`** (opens directly to the `My Reports` tab).
- **Tabs & views:** Browse **Village Docket** (open/active public incidents), **My Reports** (reports you filed, filtered so your statement never reveals other witnesses' attachments), **My Record** (your own cases/warrants), and **Jails & History** (settled history + publicly disclosed holding facilities with direction/distance).
- **Privacy & anti-leak enforcement:** The server computes every page and detail view through `CaseAccessPolicy` before networking. Cases marked `UNIDENTIFIED`, `LEAD_ONLY`, or `IDENTIFIED_INTERNAL` never expose suspect names or UUIDs in public rows, search results, or wire buffers. Public display names follow `news.publicNameAnonymization` (`NONE` by default; configurable to `PLAYERS` or `ALL`).
- **Post-scene guard response:** When `cases.postSceneNpcGuardArrests = true`, loaded village guards can pursue and apprehend publicly identified NPC suspects on reported cases even after the live crime-scene timer expires.
- When **MCA: Conversations** is installed, opening **Inspect Village Cases** with an MCA villager plays an optional flavor greeting alongside the authoritative screen.

![Law enforcement Case Dossier window tracking open charges, evidence, and fines](/screenshots/docs/mca-crime/case-dossier-investigation-screen.webp "Review active charges, unpaid fines, and witness reports inside the Case Dossier.")

### Filing Player Crime Reports
Did a wandering Thief mug you, or did an NPC break into a neighbor's chest?
- Talk to a witness or Town Guard using the **Crime** menu and choose **Report Crime**, or run **`/crime report`** while aiming at the suspect/witness/guard.
- Run **`/crime reports`** to open your personal report docket directly in the Case Registry screen.

### Village News (`/mca mail` & `/crime news`)
When `villageJustice.enableCrimeNews` is active:
- Settlements deliver structured, localized **village news bulletins** containing jurisdiction, sequential case number, in-game day, attribution state (naming suspects only when permitted), clear distinction between **apprehension in the field** vs. **confirmed imprisonment in a named jail**, escapes, and final outcomes (dismissal/release/fines/sentences).
- Prisoner escapes trigger urgent delivery (`news.urgentEscapeBypass = true`) with per-suspect/village cooldown and automatically supersede stale queued custody notices before delivery while leaving already-delivered letters intact.
- Players can toggle overall delivery with `/crime news on | off | status`, mute/enable individual categories via `/crime news category <reports|arrests|escapes|outcomes> <on|off>`, or adjust all five news switches directly from the Case Registry screen.

### Case Ledger & Physical Evidence (`/crime evidence`)
Every recorded offense creates a **Case ID** (visible by short prefix in `/crime evidence cases` or to operators via `/crime ledger <player>`):
- Victims, on-duty guards of that village, and operators can view cases (`view <case>`), attach written claims (`note <case> <text>`), or submit items (`attach <case>`).
- When **Exposure** (`1.7.7` on 1.20.1 Forge) is present, photographing a scene and running `/crime evidence attach <case>` records verified frame metadata on the case!
- Remember: notes and attached items are **claims and exhibits**, not automatic legal verdicts—guards and rulers still inspect them when evaluating disputes or decrees.

---

## Next Guides

- Need to know what happens once handcuffs click? Read [Restraints, Jail & Custody](CUSTODY_JAIL_AND_DEVICES.md).
- Want to hide behind a mask or secure chests with safes and keys? Read [Locks, Masks & Jobs](LOCKS_AND_MASKS.md).

## Sentencing law

See [capital policy and overrides](LAW.md) for the four murder IDs, Heat timing and exclusions. Use `/crime capital show` before surrender and `/crime status` to review an active sentence.
