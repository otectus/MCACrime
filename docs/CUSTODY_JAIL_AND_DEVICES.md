# Restraints, Jail & Custody

MCA: Crime includes a full physical restraint, captive transport, detention device, kidnapping/ransom, sentencing, and permanent jail system integrated directly with MCA villages and guards.

---

## Restraints & Body Slots

Entities tagged in `#mcacrime:restrainable_entities` (plus players and MCA villagers) have **three wearable restraint slots** plus an occupied **device state**:

![Restrained villagers standing wearing handcuffs, leg shackles, and head gags outside prison cells](/screenshots/docs/mca-crime/restraints-and-custody-gear.webp "Apply handcuffs, shackles, or head restraints to detain suspects safely during transport.")

| Slot / Device | What Accepts It | Primary Effect |
|---|---|---|
| **Arms** (`arms`) | **Handcuffs** (`restraint_locked_cuffs`), **Shackles** (`restraint_cuffs`), **Duck Tape** (`duck_tape`) | Blocks attacking, mining, item use, containers, and interaction until unlocked, cut, or struggled off. |
| **Legs** (`legs`) | **Shackles** (`restraint_cuffs`), **Handcuffs** (`restraint_locked_cuffs`), **Duck Tape** (`duck_tape`) | Heavily slows movement and jumping (`slowness` / stamina penalty). |
| **Head** (`head`) | **Bundle Hood** (`minecraft:bundle` *\*experiment note below*), **Duck Tape** (`duck_tape`) | Blinds screen (`headTape` / hood darkness) and optionally muffles chat (`headTapeMufflesTextChat = false` by default). |
| **Pillory** (`pillory`) | **Pillory** (`mcacrime:pillory`) | Locks captive standing in a town square wooden stockade for public display or guillotine sentencing. |

> [!IMPORTANT]
> **Minecraft 1.20.1 Bundle Note:** Crafting or equipping `minecraft:bundle` on Minecraft 1.20.1 requires Mojang's built-in **`bundle` experimental datapack** toggled on at world creation. Without that vanilla toggle, crafting `bundle` is unavailable on 1.20.1, though `duck_tape` still works natively in the `head` slot. On **1.21.1**, Bundles are standard vanilla items!

### Applying & Removing Restraints

Two configuration presets govern how easy it is to bind someone (`[restraints].preset`, paired with `[restraints].appliedPreset` so manual tweaks afterward remain intact):

- **`CUFFED_PARITY`** *(preset switch)*: Instant (`0` tick channel), does not require low HP/stun, permits player kidnapping (`kidnapping.enableKidnappingPlayer = true`), and enables `lockpicking.destructiveOutcome = true` (destroying doors/safes on successful lockpicks; shipped fresh installs keep `lockpicking.destructiveOutcome = false`).
- **`BALANCED_VILLAGE`**: Requires a **`60`-tick (3-second) channel**, requires the target to meet a vulnerability condition (`restraints.application.vulnerabilityGates = ["low_health", "sleeping", "unconscious", "surrendered", "detained"]`), disables player kidnapping (`kidnapping.enableKidnappingPlayer = false`), and leaves `lockpicking.destructiveOutcome = false` so lockpicking unlocks doors/safes non-destructively (unrelated to guillotine/gallows execution sentencing).

**To unlock or remove a restraint:**
- **Handcuffs** (`restraint_locked_cuffs`, Dur `40`): Unlock with **Handcuffs Key** (`mcacrime:handcuffs_key`, copper Z-key).
- **Shackles** (`restraint_cuffs`, Dur `15`): Unlock with **Shackles Key** (`mcacrime:shackles_key`, cobblestone Z-key).
- **Duck Tape / Bundle Hood** (Dur `5`): Keyless — crouch and right-click with an empty hand, or slice faster with any item in `#mcacrime:cutting_tools` (shears, swords, axes).
- **Struggling Free (Captive Panel `J`):** Bound players can struggle (`minWorkIntervalTicks = 4`, capped at `maxInputsPerSecond = 5`) to wear down worn restraint durability (`40` Handcuffs / `15` Shackles / `5` Duck Tape or Hood; broken restraints vanish when `dropItemWhenBroken = false`), or run `/crime escape` as a fallback command.
- **Self-Restraining:** Players can peacefully restrain themselves via the `J` **Self Panel** or pick handcuffs up to surrender cleanly to guards.

---

## Restraint Enchantments

Five custom enchantments can be applied to restraints (default max level **`1`**, clampable up to `5` via config; controlled by `enchantments.allowed`):

| Enchantment | ID | Effect While Worn |
|---|---|---|
| **Imbue** | `mcacrime:imbue` | Inflicts escalating custom `mcacrime:imbue` harm damage when the captive tries to struggle or resist. |
| **Famine** | `mcacrime:famine` | Drains hunger/saturation (`exhaustion`) rapidly while bound. |
| **Shroud** | `mcacrime:shroud` | Deepens darkness/obscurity while head-bound or restrained (controlled by `[enchantments].allowed` and `[enchantments].maxLevelShroud`, default `1`, range `1–5`). |
| **Exhaust** | `mcacrime:exhaust` | Accelerates fatigue and saps stamina during struggle attempts. |
| **Silence** | `mcacrime:silence` | Mutes shouted pleas, text/voice chat (`headTapeMufflesTextChat`), or verbal escape calls when gagged/bound. |

*1.21.1 NeoForge note:* On 1.21.1, these 5 enchantments live as datapack JSON registries under `data/mcacrime/enchantment/` and include `#minecraft:in_enchanting_table` & `#minecraft:on_random_loot`. `enchantments.allowed` still disables any stripped enchantment's actual effect at runtime.

---

## Chains, Anchors & Prisoner Transport

Once a villager, player, or `#mcacrime:chainable_entities` mob is restrained:

1. **Attach a Chain:** Use a vanilla **Iron Chain** (`minecraft:chain`) on the bound subject to tether them to your hand (`maxChainLength = 5.0` blocks).
2. **Lead Multiple Captives:** You can lead multiple chained villagers at once.
3. **Tie to an Anchor:** Use the chain on a Fence, Wall, or Tripwire Hook to anchor a prisoner at a post.
4. **Forced Mounting:** Walk near a Boat, Minecart, or **Bunk** while leading a chained captive, or interact with the seat/device to load them inside! If leading more than one prisoner, clicking a detention device shows a selection menu (backed by `/crime device load <pos> <subject>`).
5. **Overextension & Hanging:** Pulling a chained prisoner too far (`overextensionLength = 12.0` blocks) triggers `mcacrime:hang` suffocation damage—though **`guardTransportHarmless = true`** prevents guards from accidentally choking players while escorting them to jail!

---

## Detention & Execution Devices

![Town square detention courtyard displaying wooden stocks, pillories, and gallows](/screenshots/docs/mca-crime/detention-pillory-and-gallows.webp "Detention devices such as pillories and gallows hold convicted prisoners in town centers.")

| Device | Size / Placement | Purpose & Rules |
|---|---|---|
| **Pillory** (`mcacrime:pillory`) | `2` blocks tall | Public stockade for holding a prisoner in place (`arms`/`head` accessible, zero escape movement). |
| **Guillotine** (`mcacrime:guillotine`) | Placed **directly on top of a Pillory** (`3` blocks total) | Carries out lawful capital executions (or unlawful manual blows if `allowUnlawfulDeviceUse = true`) with a weighted blade drop (`5`-tick delay). Drops head trophy if `guillotineDropsHead = true`. |
| **Gallows** (`mcacrime:gallows`) | `3` blocks tall | Execution frame with a **`40`-tick (`2s`) windup** (`gallowsWindupTicks = 40`) for hanging capital sentences. |
| **Cord Snare** (`mcacrime:cord_snare`) | Floor trap block | Load with Rope, Duck Tape, Shackles, or Handcuffs. Springs on trespassers **only while the placer is online**, and never snares the owner, children, or guards. |
| **Bunk** (`mcacrime:bunk`) | `2`-block bed frame | Prison bunk captives can be loaded into; optionally acts as a respawn point (`bunkSetsRespawn`). **Does NOT count as a vanilla bed for MCA Blueprint rooms!** |

### Capital punishment

Only four unlawful killing charges qualify by default. The [sentencing policy](LAW.md) applies once at lawful intake. An eligible sentence still requires a separate authorized device action.
- **Grace & escort delay (`executionDelayTicks = 1200`, `condemnedEscortTimeoutTicks = 2400`):** Condemned captives must be escorted to a designated execution facility within the escort window and wait out the delay before sentence execution.
- **Appeals & Clemency:** Only players are capital-eligible by default (`npcOffendersEligible = false`). Rulers/operators can commute sentences back to jail time (`/crime capital commute`), pardon (`/crime capital pardon`), or inspect/execute via `/crime capital`. Bail and ransom are refused on capital holds by default (`refuseBail = true`, `refuseRansom = true`).

---

## Kidnapping, Ransom & Rescues

- **Abducting Villagers:** Binding and hauling away an MCA villager triggers `mcacrime:kidnap` (`-40` Karma, `+35` Heat) if seen, plus village panic and **Kidnapping Rescue Hunts** by Town Guards.
- **NPC Kidnappings (`enableNpcCrime` + `kidnappers` + opt-in `kidnapPlayers`):**
  - Opted-in NPC kidnappers preserve surprise capture even while trading or browsing inventory (carrying stacks and screen inputs are reconciled safely without duplication or loss). Captors escort captives to a safe in-game rendezvous, visibly hold and watch over them, react to rescuers/guards, and honor a fixed deadline from capture (`playerCaptivityMaxTicks` / `villagerCaptivityMaxTicks` and `maxCaptivityRealMinutes`).
  - Within opted-in player kidnappings, captors apply system-issued `mcacrime:duck_tape_head` (`npcKidnapApplyHeadTape = true` default) and `mcacrime:duck_tape_arms` (plus optional `npcKidnapApplyLegTape = false`). Captives struggle in **head → arms → legs** order via the Captive Panel, bound struggle inputs, or `/crime escape`. Breaking head tape immediately restores speech and unlocks `/crime callhelp` (rate-limited within `captiveCallForHelpRadius`; `headTapeMufflesTextChat` stays `false` by default). Escaping an unlawful captor clears matching escort/tether holds and never files a jailbreak charge.
- **Ransom (`/crime ransom`, `/crime payransom`, `/crime declineransom`):** Player captors or holding NPC kidnappers create at most one tracked demand tied to the active episode (`enableNpcKidnapRansom = true`). Priority runs `spouse -> parent -> adult child -> sibling -> extended relative -> village fallback`. In single-player or when no human relative answers, an eligible, funded, loyal MCA NPC relative can pay autonomously from their `VillagerPurse` savings after `npcFamilyRansomResponseTicks` (`enableNpcFamilyAutoPay = true`). Online human relatives must explicitly confirm with `/crime payransom` or `/crime declineransom` to pass to the next payer; rescues or arrests invalidate competing open demands safely.
- **Handing Over Criminals (`/crime guard handover` & Rescue Hunts):** Rescuing a kidnapped villager or player, or delivering a captured Outlaw/Thief to an on-duty Town Guard, earns Karma rewards, MCA: Reputation commendation (`captive_rescued`), and cash bounties!

---

## Arrest, Fines, Bail, Surrender & Jails

When you hit the **Wanted Threshold** (`50` Heat) or get stopped by a guard challenge (`fines.jailableHeatThreshold = 80`):
- **Pay Fine:** Use `J` → **Pay Fine**, `/crime payfine`, or pay directly in the Guard Challenge prompt. Clears Heat and resolves open fines cleanly.
- **Bail:** If locked up before trial or during holding, `bail` lets you (or loyal **family** when `enableFamilyBail = true`) post emerald/coin collateral (`/crime payfine` / Self Panel).
- **Surrender:** Press `J` → **Surrender** or type `/crime surrender` near a guard or jail to accept a peaceful arrest, reducing friction and serving a timed sentence (or **Civic Service** when Townstead is installed!).

![Guard confrontation dialog demanding Surrender, Ask to see the charges, or Refuse within 15 seconds](/screenshots/docs/mca-crime/guard-surrender-confrontation.webp "Guards confront high-heat offenders with timed Surrender or Refuse encounters.")

### Permanent Jails & Blueprint Prisons

Towns commission dedicated, native biome- and settlement-styled permanent jails across vanilla and third-party village generators (with compact `1`-cell and standard `2`-cell plans, settlement identity reconciliation across structure starts and MCA village formation, and protected preflight placement):

![Third-person view inside a barred cell showing Restrained limb meters and active sentence countdown](/screenshots/docs/mca-crime/restrained-sentence-jail-hud.webp "Attempt to struggle free of restraints—or serve out your timed prison sentence.")

- **Policy & Automatic Commissioning (`PermanentJailStore`):**
  - **Two-story regional watchhouses (`1.0.1`):** All 16 built-in templates generate as two-story civic watchhouses (`17×15` standard and `13×13` compact) using exclusively `minecraft:*` and `mcacrime:*` blocks, with ground booking halls, functional `mcacrime:wardens_desk` blocks (with non-air `Y=-1` floor below for `jail.jailerMeals` barrel designation), 2-wide interior staircases, upper watch rooms, stacked reinforced cells (`A` at `Y=0..2`, `B` at `Y=4..6`), and 1-cell archive conversion (`permanentCellsPerJail = 1`). Operational prison bounds exclude the public exterior release/visitor landing while build/protection bounds cover the full modified footprint.
  - **Whitelist, blacklist & Airship/terrain safety (`1.0.1`):** `[jail].villageWhitelist` and `[jail].villageBlacklist` filter automatic and manual commissioning by structure ID, namespace wildcard (`namespace:*`), or `mca:structureless` (blacklist always wins; run `/crime facility retry reevaluate` after changes). `integrated_villages:airship_village` ships with `"deny_construction": true` by default, and site validation requires 2 continuous blocks of natural load-bearing ground across surface, shallow waterfront, cavern, sky-island, and End-island sites.
  - **New worlds** default to **`PREFER_PERMANENT`** with both `[jail].autoCommissionVillageJails = true` and world `/crime facility autocommission on`: a free permanent cell is reserved before falling back to an emergency temporary cage (`emergencyTemporaryFallback` & `buildHoldingCell`).
  - **Recapture & Cell Commitment (`0.9.4+`):** Recapturing an escaped prisoner commits a single authoritative destination across active escorts, saved jail state, and custody ownership so guards never pull an escapee back to a dismantled cage; temporary cells queue terrain restoration per cell until each cage's blocks are safely restored, and cell teleport footing clamps strictly inside the usable interior (`0.6 × 1.8` bounding box validated).
  - **Disabling auto-generation:** Turn off world auto-commissioning with `/crime facility autocommission off` (or `[jail].autoCommissionVillageJails = false`), switch to temporary-only behavior with `/crime facility policy legacy_temporary`, or enforce permanent-only custody with `/crime facility policy permanent_only`. Setting `buildHoldingCell = false` preserves its global no-automatic-building meaning.
  - **Existing saves & backfill:** Upgraded worlds stay on `LEGACY_TEMPORARY` so older villages are never modified unexpectedly; administrators can preview and run opt-in commissioning via `/crime facility backfill preview` and `/crime facility backfill start`.
- **Facility Management Commands:** Inspect settlement discovery, generator styles, and pending reasons with `/crime facility settlements`, inspect nearest permanent jail slots and Blueprint checks with `/crime facility inspect`, retry a settlement with `/crime facility retry`, commission manually with `/crime facility commission`, or register a custom player build with `/crime facility register <from> <to> [name]`.
- **MCA Blueprint Recognition:** MCA's Blueprint recognizes **Reinforced Bars**, **Gapped Reinforced Bars** (`#mca:iron_bars`), and **Cell Doors** (`#mca:iron_doors`) as valid prison parts. Civilian residents never claim permanent jail bunks as home beds.
  - **Minimum room rule:** `8` prison bars, a valid prison door, and **at least 1 vanilla Minecraft bed** (remember: a **Bunk** is not counted as a vanilla bed — `/crime facility register`, `inspect`, and `validate` warn builders when `mcacrime:bunk` is used without a vanilla bed!).
  - **1.20.1 vs 1.21.1 MCA difference:** On **1.20.1**, MCA scans bars in the room walls; on **1.21.1 (`MCA 7.7.36+`)**, Blueprint scans `#mca:iron_bars` and `#mca:iron_doors` standing **inside the floor area of the room** rather than embedded in outer walls (`/crime facility inspect` / `validate` warns if bars sit only in the outer wall ring).

---

## Restraint, Device & Prison Recipes

### Restraints, Keys & Security

| Result | Pattern / Ingredients | Notes |
|---|---|---|
| **Shackles** (`1x mcacrime:restraint_cuffs`) | Top/Row: `Iron Ingot \| Iron Nugget \| Iron Ingot` | Leg/Arm cuffs, dur `15`, unlocked by `Shackles Key`. |
| **Handcuffs** (`1x mcacrime:restraint_locked_cuffs`) | Row: `Iron Ingot \| Chain \| Iron Ingot` | Heavy arm/leg cuffs, dur `40`, unlocked by `Handcuffs Key`. |
| **Duck Tape** (`4x mcacrime:duck_tape`) | *Shapeless:* `3x Paper + 1x Egg` | Or convert `1x Restraint Rope` → `1x Duck Tape`. |
| **Shackles Key** (`1x mcacrime:shackles_key`) | `..C / .CC / C..` *(C = Cobblestone tag)* | Unlocks Shackles (`#forge:cobblestone` on 1.20.1 / `#c:cobblestones` on 1.21.1). |
| **Handcuffs Key** (`1x mcacrime:handcuffs_key`) | `..C / .CC / C..` *(C = Copper Ingot)* | Unlocks Handcuffs. |
| **Bundle Hood** (`1x minecraft:bundle`) | `String` above `Leather` | Requires Bundle experiment enabled in vanilla 1.20.1; standard on 1.21.1. |
| **Cord Snare** (`1x mcacrime:cord_snare`) | *Shapeless:* `Tripwire Hook + 2x String + Stick` | Floor snare; load right-clicking with rope/tape/shackles/handcuffs. |

### Detention Devices & Prison Masonry

| Result | Pattern / Ingredients | Notes |
|---|---|---|
| **Pillory** (`1x mcacrime:pillory`) | `PPP / PIP / P P` *(P = `#planks`, I = `Iron Ingot`)* | `2` blocks tall. |
| **Guillotine** (`1x mcacrime:guillotine`) | `PBP / PIP / P P` *(P = `#planks`, B = `Iron Block`, I = `Iron Ingot`)* | Place on top of a Pillory (`3` tall). |
| **Gallows** (`1x mcacrime:gallows`) | `LPP / L.R / LT.` *(L = `#logs`, P = `#planks`, R = `Lead`, T = `#wooden_trapdoors`)* | `3` blocks tall. |
| **Bunk** (`1x mcacrime:bunk`) | `C.C / IBI` *(C = `Chain`, I = `Iron Ingot`, B = Any Bed (`#minecraft:beds`))* | Prisoner loading block; not a Blueprint bed. |
| **Cell Door** (`3x mcacrime:cell_door`) | `BB / BI / BB` *(B = `Iron Bars`, I = `Iron Ingot`)* | Included in `#mca:iron_doors` and `#mcacrime:lockable_blocks`. |
| **Reinforced Bars** (`8x mcacrime:reinforced_bars`) | `NIN / NIN` *(N = `Iron Ingot`, I = `Iron Bars`)* | Included in `#mca:iron_bars`. |
| **Gapped Reinforced Bars** (`4x mcacrime:reinforced_bars_gap`) | `NIN / I I / NIN` *(N = `Iron Ingot`, I = `Iron Nugget`)* | Included in `#mca:iron_bars`; pass-through slit variant. |
| **Reinforced Stone** (`8x mcacrime:reinforced_stone`) | `SSS / SIS / SSS` *(S = `Stone`, I = `Iron Ingot`)* | High blast/pick resistance prison block. |
| **Reinforced Smooth Stone** (`8x mcacrime:reinforced_smooth_stone`) | `SSS / SIS / SSS` *(S = `Smooth Stone`, I = `Iron Ingot`)* | Polished prison block variant. |
| **Chiseled Reinforced Stone** (`2x`) | `2x2` `Reinforced Stone Slabs` *(or stonecut 1:1 from Reinforced Stone)* | Decorative reinforced stone. |
| **Reinforced Stone Slab** (`6x`) | `BBB` (`Reinforced Stone`) *(or stonecut 2x from 1 block)* | Prison slab. |
| **Reinforced Stone Stairs** (`4x`) | Standard/mirrored stair grid of `Reinforced Stone` *(or stonecut 1:1)* | Prison stairs. |
| **Reinforced Lamp** (`4x mcacrime:reinforced_lamp`) | `.I. / IGI / .I.` *(I = `Iron Ingot`, G = `Glowstone`)* | Armored cell lighting. |

## Managing permanent registrations in 1.0.1

Use `/crime facility list here` to compare permanent registrations, separate assignment IDs and manual anchors. A missing Townstead link tells you nothing about MCA recognition. In Pearlfalls the manual cell at -346 84 1009, the nearby entrance at -342 84 1008 and Cell2 at -230 63 879 are distinct. A free slot does not prove a route.

1. Run `/crime facility inspect de606039` and check every slot and hold.
2. For a replacement, register the new building, verify it, then demote an existing primary to secondary before promoting the new one. Use `priority <old-id> overflow` for a backup or `drain <old-id> start` to let existing custody finish. Cancellation works only until retirement.
3. Use `/crime facility jails retired` or the Warden's Desk **Retired** tab for retired facilities. Retirement leaves blocks, cell indices, disabled flags, release overrides, rules, and history intact. Stand in the same dimension with all cell, wall, and exit chunks loaded, then click **Restore** at the desk or run `/crime facility restore de606039`. Restoration automatically prunes expired reservations/transfers, checks live physical health (even if a retired cell previously carried a stale invalid flag), reconciles legacy pre-1.0.0 slots, re-locks cell doors, and switches the desk directly to **Current** focused on the reopened prison. If another active prison already holds **Primary** priority in that village, demote the retired prison to **Secondary**, **Overflow**, or **Inactive** right from the **Retired** tab (or with `/crime facility priority <id> secondary`) before restoring. Any remaining refusal names the exact blocker—such as the affected cell index, coordinates, conflicting prison, live hold, or land-claim/spawn protection source—with actionable guidance (hover any wrapped desk notice for full details).
4. To add cells inside existing player-built or MCA bounds, run `scan <id>`, then `repair <id>` under `/crime facility`. Check the additions and holds before submitting the generated command. A changed scan or competing reservation invalidates confirmation. Moved or missing existing cells require review. Commissioned templates are excluded from additive rescans.

To permanently remove an empty retired registration, an operator runs `/crime facility delete <id>`. Review the settlement links and remaining capacity. Use the suggested command with the full UUID and single-use token within 1,200 game ticks or use `/crime facility delete <id> cancel`. A deleted site cannot be restored. An explicit new registration at the same bounds gets a new UUID. Preserve the backup for rollback.

### Replacing a village jail

Open **Manage Prison** at the Warden’s Desk as an operator or authorized local mayor. Find the inactive new prison in **Current**. When there is one admitting jail in the same village, choose **Review**. Load the new cells and make sure at least one is safe and free. Check the old jail ID, its occupied and reserved places combined, and the available places in the new prison.

* **Keep both** opens the new prison at secondary priority.
* **Primary + drain old** stops new admissions at the old jail. Current inmates stay in place. Once holds and custody clear, periodic validation retires it. Use **Stop drain** before retirement to reopen it at secondary priority.
* **Old as overflow** makes the new jail primary and keeps the old jail available at overflow priority.
* **Cancel** leaves intake unchanged.

A changed booking or capacity can invalidate the review. Refresh and check again. These actions do not move inmates or demolish buildings.

### Desk placement and rounds

Place a Warden’s Desk outside the cells and less than 16 blocks from one active prison entrance. Leave a clear approach for an unemployed adult MCA villager. A claimed desk identifies the workplace. When two eligible prisons are within range, move the desk so only one qualifies. During native work hours a free jailer can approach the cell doors for inspection. Sleeping, captive and incapacitated residents do not take rounds. Removing the desk stops new rounds. Guards can still deliver prisoners without a jailer.

### Registering a custom prison in survival

Build an enclosed room with a complete bed or bunk, a clear standing place, a two-part cell door and a safe route from the corridor to open ground. Use a Warden’s Desk as the selection tool before placing it. Operators and authorized local mayors can sneak-use it on opposite corners including the floor occupied by the bed, the walls and both door halves. A marker identifies the first corner. Repeat it to cancel. After the second corner, check the cell count, release point and intake setting. Wait half a second, then sneak-use the second corner again within 1,200 game ticks to confirm. Choosing another block cancels. A new prison in a village with working intake starts inactive. Place the desk normally to manage it.

Choose **Cells** to check the bed foot, door, stand, floor height and exit. Use **Next** and **Prev** to review individual slots. The overlay is limited to nearby cells while this view is open. Structural issues and occupancy are reported separately. Disable a vacant cell before maintenance. Repair and rescan will preserve that choice. Re-enable it when it is safe. A question mark on a legacy bed means that its position has not yet been verified.

### Working off a minor fine

Enable `jail.prisonRepairService` to offer repair work independently. Servers that already enable both `townstead.enabled` and `townstead.communityService` retain access. Townstead itself is optional. At a desk near one active village prison, use paper to review an eligible witnessed local case and fine. Use paper again to accept. Deliver eight ordinary iron bars together in your main hand before the contract expires. The desk consumes them and gives a receipt when the case settles. A short stack earns no credit. Use a book to withdraw. Withdrawal or expiry leaves the original penalty in place. This option cannot override a mandatory sentence.

### Upgrade checks

Stop the server and back up the entire world, player files and configuration together. On a copy, run `/crime facility migration` as a level 3 operator. Compare current and retired totals with `/crime facility jails all`. Inspect orphaned holds and quarantine entries before editing. Use `scan` for a loaded legacy player-built jail and review the preview before repair. Never resolve missing building evidence by reusing a numeric ID alone. To roll back, stop the server, restore the complete matching backup and reinstall the previous mod set. Do not load a newly saved registry using an older mod.

### Transferring prisoners

In game, inspect the two registered jails. Use `/crime facility transfer <origin> <destination> <slot>` or replace the slot with `batch`. This requires permission level 3 and permanent intake. Both prisons must be loaded, in the same dimension and linked to the same village or settlement. Use healthy cells with recorded bounds and facility doors free of player locks and issued keys. An inactive or draining destination cannot receive new prisoners.

The operator who queues the move acts as escort. Approach within six blocks of the prisoner. Wait for the start message, walk to the indicated cell and wait outside its door while the prisoner enters. Stay within ten blocks of the prisoner. The origin remains occupied during the walk. Each destination shows as reserved. Sentence time continues. The queue holds at most 64 operations in a world, with up to 16 accepted per command and one walk per escort. Each operation expires 2400 game ticks after it is queued. Queue smaller groups for long walks.

Use `/crime facility transfer cancel <operation>` with the full operation UUID to cancel one move. If a walk is interrupted, the server tries to return the prisoner to the original safe cell. Check both sites with `/crime facility inspect` before retrying.

### Sentence clocks and pauses

The server owns every sentence clock. An MCA resident's sentence runs whether or not their chunk is loaded. A player's sentence counts online time only.

Open the **Docket** and select the case to watch it. The time left counts down while the screen is open, and the server corrects it every few seconds and whenever custody changes. When a sentence is really paused, the Docket says **clock stopped** and gives the reason:

- **Care (MCA residents, with Townstead):** a prisoner who is starving, parched, exhausted or dangerously hot or cold stops serving until they are out of danger. Confinement is suspended; it is not a release. Keep food and drink in an unlocked container inside the cell, within two blocks of where the prisoner is held. The sentence resumes as soon as the prisoner is out of danger, and does not wait for them to be full.
- **Offline (players):** the sentence waits for the player to return.
- **Damaged or missing cell (players):** the sentence waits while the cell is repaired or another one is found.

A pause keeps the time already served. A suspect with several open cases may serve them one after another, so a new time after a release can belong to the next case.

**Cells** in the village security view counts the usable cells of registered prisons in the village you are standing in, plus any Townstead cell assignments outside those prisons. Disabled and invalid cells are not counted.

Operators can read the same facts with `/crime cases inspect <case>`. `/crime cases repair` fixes case records, `/crime facility repair <id>` fixes a prison's registered cells, and `/crime repair <player>` fixes one player's state. None of them replaces another. See the [FAQ](FAQ.md#the-jail-timer-in-the-docket-is-not-moving).

### Food and repeat sentencing

With `jail.jailerMeals` enabled, name a barrel `mcacrime:meals` in an anvil, place it directly below the Warden’s Desk and stock it with plain bread. Keep the barrel unlocked. During rounds the on-duty jailer consumes one loaf to feed a player in the cell at 15 hunger or below. The prison overview reports shortages while staff are on duty. This optional service does not change the sentence or replace normal eating. NPC custody uses the existing Townstead needs and consumption flow. Store NPC provisions inside their cell, away from locked storage.

For optional repeat sentencing, set `jail.repeatSentenceTicks` above zero. Each prior served sentence for the same witnessed offense in the same community may count once. Its recorded completion must predate the new offense and fall within `repeatSentenceWindowDays` Minecraft days at arrest. Pardons, dismissals, fines and allegations do not count. The extra time cannot exceed `repeatSentenceCapTicks` or raise the term beyond `maxJailCommandTicks`. Existing terms keep their clocks.

When retirement or deletion reports that offline custody is being checked, wait a few seconds and repeat the request. A changed player file needs a new check. Unreadable data, incomplete backups and invalid anchors prevent removal. Confirm a deletion only from a fresh preview.

## Visiting hours

Enable `jail.prisonVisits` to admit visitors to the **outside** meeting point between 07:00 and 17:00. Visits last up to 1,200 ticks. The prisoner stays in custody. No visitor receives keys. One appointment can be approved per prison at a time. Requests expire after 24,000 ticks.

Use `/crime visit` to review invitations. Both players must agree. An inmate can also ask for an available adult MCA relative or friend within 32 blocks. Close friends need 75 hearts, or 100 for a shy villager. On-duty guards serving the village, delegated local mayors and level 3 operators can review requests nearby. An assigned jailer can also approve during daylight rounds at a healthy occupied cell. Each reviewer must be independent of the visit.

## Appeals and pardons

Enable `jail.casePetitions` to open `/crime petition`. Choose an unresolved custodial case and give a short reason. An appeal seeks dismissal. A pardon asks for clemency. Pending review leaves the sentence running. Capital sentences retain their separate safeguards and commands.

Review takes at most one game day. A change of sentence or resolution invalidates the request. A recorded victim, witness or applicant cannot decide it. Granting relief uses the case registry's ordinary dismissal or pardon process, so another valid hold can still keep the prisoner in custody. Denial and withdrawal leave the original case intact. View decisions in the same menu. The registry retains up to 512 requests, replacing expired records when full. While a request is retained, a second filing for that case revision and sentence is refused.

## Refundable bail

When the server enables `jail.depositBail`, use `/crime bail` to request release pending a hearing. A permanent prison must hold you on open charges. Outlaws and prisoners under capital sentence are ineligible. A local rule can suspend offers. A jailer can review requests on rounds when `jail.jailerGrantsBail` is enabled.

The prisoner or another player near the entrance can accept the quoted deposit. The payer receives any refund. Paying pauses the sentence and leaves the charges open. Return within eight blocks of the entrance and use `/crime bail appear` before the deadline. If no cell is available, the hearing moves back. Offline prisoners never forfeit a hearing while disconnected: logout, server startup and periodic sweeps keep at least half a game day on the clock until reconnect, while unanswered requests and offers lapse cleanly with a notice. If a prison closes or charges settle while the payer is offline, the deposit stays queued as `REFUND_DUE` across restarts and is credited to the exact payer once on login. Missing the hearing while online forfeits the deposit (notifying a third-party payer too) and restores enforcement. Outstanding returns remain available after new offers are disabled.

## Staffing and maintenance

Use **Staff** at the desk to appoint a nearby available adult, change a shift or dismiss a member. Dismissing an appointment leaves an existing MCA job intact. An appointment can claim an available desk, but it cannot take a workstation another villager has claimed. On-duty officers can check their badge or `/crime guard board` for nearby damaged cells, unstaffed entrances and empty food supplies. These requests update when the board is reopened.

### Borrowing cell keys

With `jail.prisonKeys` enabled, use a `mcacrime:key_ring` in your main hand at a Warden’s Desk within
16 blocks of exactly one active prison entrance. Keep the same ring selected. For one minute, the local mayor
or a server operator can open or close that prison’s registered, loaded cell doors. An on-duty guard must
already be leading a transfer and can use only the assigned cell at that site. Use the ring again to close
and lock the door once everyone has cleared the doorway. A loan never creates a permanent key. It expires
when you change hands, lose authority or disconnect. Rekeying invalidates access to that lock. Private and
foreign locks are excluded. The feature works without Locks Reforged.

With lockpicking enabled, use a lockpick on a registered iron cell door to start the normal dial.
`jail.prisonPickProgress` sets the gain per successful alignment from 1 to 10 (default 6).
A lower value makes picking harder. Rekeying or retiring the site interrupts a pick.
A successful non-destructive pick opens the door. Normal tampering and escape rules still apply.

### Site replacement and private notices

After deletion, automatic discovery skips the former site. To register it again, mark the two corners
with the desk. Check the name and short ID of the excluded site before confirming. Confirmation creates
a fresh ID. Selecting an area that overlaps multiple exclusions requires review.

A successful appeal uses the existing civic incident and requests forgiveness from MCA: Reputation.
An administrative dismissal alone leaves standing unchanged. A victim who recognized a kidnapper can
object to speaking with them after release. Lawful bookings do not create kidnapping memories.

With village news and MCA mail enabled, the reports subscription includes a local prison bulletin for
authorized staff. The bulletin combines damage, capacity, missing cover and recent cancelled transfers.
It checks the current conditions at delivery and omits prisoner names and coordinates. An unchanged
bulletin does not repeat after successful delivery. The outcomes subscription includes private receipts
for fine assistance and release. The immediate chat messages remain available when mail is disabled.

### Visiting a jailed resident

Stand outside within eight blocks of the entrance. Use the visits menu and select the name of an
eligible jailed adult MCA resident. The menu looks for awake spouses, relatives and close friends
nearby who have no hostile target and whose relationship with you is neutral or better. A shy friend
requires 100 hearts and other friends require 75. Your request goes to staff for review. A guest
cannot approve their own request. The entrance accommodates one approved appointment at a time.
Stay outside during visiting hours. Disabling local visits ends outstanding appointments.

---

## Manual prison release point

By default, every permanent prison releases lawful prisoners using its **Automatic** exit (the detected cell exit and prison entrance). Beginning in **1.0.3**, operators (permission level 3) and authorized local mayors (within their settlement jurisdiction) can set **one optional manual release point per permanent prison**—either visually at the Warden's Desk or via `/crime facility exit`—so every cell in that prison releases prisoners to the same chosen spot.

### Warden's Desk controls

- **Manage Prison → Overview:** Displays the current release mode (**Automatic**, **Manual**, or **Manual (fallback active)** with the specific reason), the destination coordinates, and action buttons for **Set Exit** / **Change Exit** and **Reset to Automatic**.
- **Manage Prison → Cells:** Lists each cell's **Detected exit** (preserved from the cell scan) separately from its **Effective release** destination (showing the active manual override, or noting when fallback is using the automatic exit), and highlights the effective release marker in the world preview.
- **Selecting a floor block in the world:**
  1. Click **Set Exit** (or **Change Exit**) in **Overview**. The screen closes and displays a concise HUD banner with the prison name and remaining timer.
  2. Aim at the **floor block** you want released prisoners to stand *on* and **Right-Click**. A 3D marker highlights that floor block and previews the 2-block standing space directly above it (`floor Y + 1`) alongside the prison name, target feet coordinates, and live validation result.
  3. **Right-Click the same floor block again** (after a brief half-second confirmation delay) to confirm and save the override.
  4. **Sneak + Right-Click** anywhere to cancel, or simply walk away—unused selections expire automatically after **60 seconds (`1,200` ticks)** or if you disconnect, die, or change dimension.
  - Floor-block selection is completely separate from Warden's Desk corner selection and normal block/item interactions while active; confirming rechecks the prison's identity, your permissions, and live destination safety on the server.

### Equivalent commands

All `/crime facility exit` commands run the exact same server-side validation, jurisdiction, and permission checks as the Warden's Desk (rejecting ambiguous ID prefixes):

- `/crime facility exit <id> show` — inspect mode, coordinates, and any fallback reason (level 2+ operator or authorized local mayor).
- `/crime facility exit <id> set here` — set the release point to your current feet position.
- `/crime facility exit <id> set <x> <y> <z>` — set the release point to explicit or relative feet coordinates (for example `~ ~ ~`).
- `/crime facility exit <id> reset` — immediately clear the override and return to Automatic mode.

`/crime facility inspect [here | id]` also prints the prison's release exit mode, coordinates, and any fallback reason.

### Safety rules, persistence & automatic fallback

- **Validation (checked at selection and again at actual release):**
  - Must be in the **same dimension** as the prison and in **loaded terrain** (MCA: Crime never force-loads arbitrary unloaded chunks).
  - Must lie inside the world border and build height, **within `48` blocks** of the prison's operational bounds (`min..max`).
  - Must be **outside confinement areas** (cells, interior operational bounds, and active holding cages)—a safe spot just outside the prison wall or front gate is allowed.
  - Must have **solid, non-hazardous footing** beneath the feet, **2 blocks of clear headroom** free of solid blocks, fluids, and hazards (fire, lava, magma, cacti, sweet berry bushes, wither roses, etc.), and **no entity occupying** the standing space.
- **Persistence:** Saved per permanent prison registration (tied to its UUID and dimension). Automatic cell exits and legacy saves remain intact (older saves default to Automatic). The override survives server restarts, cell rescans, repairs, and retiring + restoring the same registration—and is **never** inherited by a fresh registration after a deleted prison is replaced.
- **Live release & safe fallback:** The active override is resolved at the moment of lawful release for **players and MCA residents alike**, covering time served, captivity caps, bail/deposit bail/family bail, pardons/dismissals/decree lifts, and administrative `/crime release`—including sentences already underway when the exit was changed. Escapes, deaths, intake, cell assignments, entrance/escort routing, visits, and temporary jails are untouched. If a saved manual exit later becomes blocked, hazardous, occupied, or unloaded at release time, MCA: Crime **retains** the saved override, reports why fallback triggered (at the desk, in prison history, and in `/crime facility inspect`), and safely releases the prisoner using the established automatic release path so nobody is ever teleported into danger or stranded.

### Walkthrough: Four cells sharing one front-gate release point

Suppose you built a custom stone prison with **four registered cells** (`A` through `D`) and later added a new front gate facing the town square. Two cells already hold prisoners—one player and one MCA resident—and you want everyone released just outside the front gate without rebuilding cells, re-registering the prison, moving prisoners early, or resetting their remaining sentences.

1. **Confirm your prison ID and current mode:**
   - Open your Warden's Desk (**Manage Prison → Overview**) or run `/crime facility inspect here`. Suppose the prison ID starts with `a1b2c3d4` and currently shows **Release exit: Automatic**.
2. **Choose the new spot outside the front gate (two equivalent ways):**
   - **Option A — Warden's Desk (Floor-block selection):**
     1. In **Overview**, click **Set Exit**. The desk closes and shows the selection banner.
     2. Walk outside the front gate and look at the **cobblestone floor block** where you want prisoners to stand (for example, block `120, 63, -45`).
     3. **Right-Click that floor block once.** Notice the 3D preview highlights the **standing feet position one block above** (`120, 64, -45`) and confirms it is valid. *(Click the floor block, not the air above it!)*
     4. Wait half a second and **Right-Click the same floor block again** to save.
   - **Option B — Command (Feet coordinates):**
     - Stand directly **on top of** that cobblestone block (`120, 63, -45`) so your own feet are at **`120, 64, -45`**, and run:
       ```text
       /crime facility exit a1b2c3d4 set here
       ```
     - Or specify the feet coordinates directly from anywhere in the same dimension (relative `~` coordinates work too):
       ```text
       /crime facility exit a1b2c3d4 set 120 64 -45
       ```
     - **Key difference to remember:** At the Warden's Desk you click the **floor block (`Y = 63`)** and the game automatically places the prisoner's feet on top (`Y = 64`). In `/crime facility exit ... set <x> <y> <z>`, you pass the **prisoner's feet coordinates (`Y = 64`)** directly—matching what the F3 screen shows when standing there.
3. **Verify without disturbing current prisoners:**
   - Check the four cells: both occupied prisoners remain in their cells with their remaining sentences untouched.
   - Re-open **Warden's Desk → Overview** (now shows **Manual** at `120, 64, -45`) and **Cells** (each of the four cells still shows its original **Detected exit**, while **Effective release** displays `120, 64, -45`).
4. **Watch the next lawful release:**
   - When any prisoner in Cell A, B, C, or D finishes their sentence, posts bail, receives a pardon/dismissal, or is released by an admin, they step out at `120, 64, -45` just outside your front gate.
5. **If something blocks the gate later, or you want Automatic back:**
   - If someone places cobblestone or lava at `120, 64, -45`, releases safely fall back to the prison's automatic exit while keeping `120, 64, -45` saved and explaining the issue in Overview/Cells/`/crime facility exit a1b2c3d4 show`. Once you clear the obstruction, manual releases resume automatically.
   - To stop using the custom exit altogether, click **Reset to Automatic** in Overview or run `/crime facility exit a1b2c3d4 reset`.
