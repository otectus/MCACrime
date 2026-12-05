# Restraints, Jail & Custody

MCA: Crime includes a full physical restraint, captive transport, detention device, kidnapping/ransom, sentencing, and permanent jail system integrated directly with MCA villages and guards.

---

## Restraints & Body Slots

Entities tagged in `#mcacrime:restrainable_entities` (plus players and MCA villagers) have **three wearable restraint slots** plus an occupied **device state**:

| Slot / Device | What Accepts It | Primary Effect |
|---|---|---|
| **Arms** (`arms`) | **Handcuffs** (`restraint_locked_cuffs`), **Shackles** (`restraint_cuffs`), **Duck Tape** (`duck_tape`) | Blocks attacking, mining, item use, containers, and interaction until unlocked, cut, or struggled off. |
| **Legs** (`legs`) | **Shackles** (`restraint_cuffs`), **Handcuffs** (`restraint_locked_cuffs`), **Duck Tape** (`duck_tape`) | Heavily slows movement and jumping (`slowness` / stamina penalty). |
| **Head** (`head`) | **Bundle Hood** (`minecraft:bundle` *\*experiment note below*), **Duck Tape** (`duck_tape`) | Blinds screen (`headTape` / hood darkness) and optionally muffles chat (`headTapeMufflesTextChat = false` by default). |
| **Pillory** (`pillory`) | **Pillory** (`mcacrime:pillory`) | Locks captive standing in a town square wooden stockade for public display or guillotine sentencing. |

> [!IMPORTANT]
> **Minecraft 1.20.1 Bundle Note:** Crafting or equipping `minecraft:bundle` on Minecraft 1.20.1 requires Mojang's built-in **`bundle` experimental datapack** toggled on at world creation. Without that vanilla toggle, crafting `bundle` is unavailable on 1.20.1, though `duck_tape` still works natively in the `head` slot. On **1.21.1**, Bundles are standard vanilla items!

### Applying & Removing Restraints

Two configuration presets govern how easy it is to bind someone (`restraintPresets.active`):

- **`CUFFED_PARITY`** *(default)*: Instant (`0` tick channel), does not require low HP/stun, permits player kidnapping (`enableKidnappingPlayer = true`), and allows full device mechanics.
- **`BALANCED_VILLAGE`**: Requires a **`60`-tick (3-second) channel**, requires the target to be vulnerable (`vulnerabilityGates = true` — sneaking behind them, low health, stunned, or sleeping), disables player kidnapping, and disables destructive guillotine/gallows deaths (`destructiveOutcome = false`).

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
| **Shroud** | `mcacrime:shroud` | Deepens darkness/obscurity while head-bound or restrained (`shroudEnabled`). |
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

| Device | Size / Placement | Purpose & Rules |
|---|---|---|
| **Pillory** (`mcacrime:pillory`) | `2` blocks tall | Public stockade for holding a prisoner in place (`arms`/`head` accessible, zero escape movement). |
| **Guillotine** (`mcacrime:guillotine`) | Placed **directly on top of a Pillory** (`3` blocks total) | Carries out lawful capital executions (or unlawful manual blows if `allowUnlawfulDeviceUse = true`) with a weighted blade drop (`5`-tick delay). Drops head trophy if `guillotineDropsHead = true`. |
| **Gallows** (`mcacrime:gallows`) | `3` blocks tall | Execution frame with a **`40`-tick (`2s`) windup** (`gallowsWindupTicks = 40`) for hanging capital sentences. |
| **Cord Snare** (`mcacrime:cord_snare`) | Floor trap block | Load with Rope, Duck Tape, Shackles, or Handcuffs. Springs on trespassers **only while the placer is online**, and never snares the owner, children, or guards. |
| **Bunk** (`mcacrime:bunk`) | `2`-block bed frame | Prison bunk captives can be loaded into; optionally acts as a respawn point (`bunkSetsRespawn`). **Does NOT count as a vanilla bed for MCA Blueprint rooms!** |

### Capital Punishment (`kill_guard`)

By default (`sentencing.enabled = true`, `sentencing.guardKillingIsCapital = true`), **only `mcacrime:kill_guard`** carries an automatic capital sentence:
- **Grace & escort delay (`executionDelayTicks = 1200`, `condemnedEscortTimeoutTicks = 2400`):** Condemned captives must be escorted to a designated execution facility within the escort window and wait out the delay before sentence execution.
- **Appeals & Clemency:** Only players are capital-eligible by default (`npcOffendersEligible = false`). Rulers/operators can commute sentences back to jail time (`/crime capital commute`), pardon (`/crime capital pardon`), or inspect/execute via `/crime capital`. Bail and ransom are refused on capital holds by default (`refuseBail = true`, `refuseRansom = true`).

---

## Kidnapping, Ransom & Rescues

- **Abducting Villagers:** Binding and hauling away an MCA villager triggers `mcacrime:kidnap` (`-40` Karma, `+35` Heat) if seen, plus village panic and **Kidnapping Rescue Hunts** by Town Guards.
- **Ransom (`/crime ransom` & `/crime payransom`):** Captors holding a villager captive can demand emerald/coin ransom from the victim's family or settlement (`/crime ransom` or through the Crime menu), while allies or family can buy freedom (`/crime payransom`).
- **Handing Over Criminals (`/crime guard handover` & Rescue Hunts):** Rescuing a kidnapped villager or delivering a captured Outlaw/Thief to an on-duty Town Guard earns Karma rewards, MCA: Reputation commendation (`captive_rescued`), and cash bounties!

---

## Arrest, Fines, Bail, Surrender & Jails

When you hit the **Wanted Threshold** (`50` Heat) or get stopped by a guard challenge (`fines.jailableHeatThreshold = 80`):
- **Pay Fine:** Use `J` → **Pay Fine**, `/crime payfine`, or pay directly in the Guard Challenge prompt. Clears Heat and resolves open fines cleanly.
- **Bail:** If locked up before trial or during holding, `bail` lets you (or loyal **family** when `enableFamilyBail = true`) post emerald/coin collateral (`/crime payfine` / Self Panel).
- **Surrender:** Press `J` → **Surrender** or type `/crime surrender` near a guard or jail to accept a peaceful arrest, reducing friction and serving a timed sentence (or **Civic Service** when Townstead is installed!).

### Permanent Jails & Blueprint Prisons

Towns prioritize dedicated permanent jails before falling back to temporary holding cells (`PermanentJailStore` policies: `LEGACY_TEMPORARY`, `PREFER_PERMANENT`, `PERMANENT_ONLY` — newly created worlds default to **`PREFER_PERMANENT`**):

- Operators or settlement builders can commission an auto-built/adopted jail (`/crime facility commission`), register a custom prison box (`/crime facility register <from> <to> [name]`), or inspect free cells (`/crime facility jails`).
- **MCA Blueprint Recognition:** MCA's Blueprint recognizes **Reinforced Bars**, **Gapped Reinforced Bars** (`#mca:iron_bars`), and **Cell Doors** (`#mca:iron_doors`) as valid prison parts.
  - **Minimum room rule:** `8` prison bars, a valid prison door, and **at least 1 vanilla Minecraft bed** (remember: a **Bunk** is not counted as a vanilla bed!).
  - **1.20.1 vs 1.21.1 MCA difference:** On **1.20.1**, MCA scans bars in the room walls; on **1.21.1 (`MCA 7.7.36+`)**, Blueprint scans `#mca:iron_bars` and `#mca:iron_doors` standing **inside the floor area of the room** rather than embedded in outer walls.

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
| **Bunk** (`1x mcacrime:bunk`) | `C.C / IBI` *(C = `Chain`, I = `Iron Ingot`, B = `White Bed`)* | Prisoner loading block; not a Blueprint bed. |
| **Cell Door** (`3x mcacrime:cell_door`) | `BB / BI / BB` *(B = `Iron Bars`, I = `Iron Ingot`)* | Included in `#mca:iron_doors` and `#mcacrime:lockable_blocks`. |
| **Reinforced Bars** (`8x mcacrime:reinforced_bars`) | `NIN / NIN` *(N = `Iron Ingot`, I = `Iron Bars`)* | Included in `#mca:iron_bars`. |
| **Gapped Reinforced Bars** (`4x mcacrime:reinforced_bars_gap`) | `NIN / I I / NIN` *(N = `Iron Ingot`, I = `Iron Nugget`)* | Included in `#mca:iron_bars`; pass-through slit variant. |
| **Reinforced Stone** (`8x mcacrime:reinforced_stone`) | `SSS / SIS / SSS` *(S = `Stone`, I = `Iron Ingot`)* | High blast/pick resistance prison block. |
| **Reinforced Smooth Stone** (`8x mcacrime:reinforced_smooth_stone`) | `SSS / SIS / SSS` *(S = `Smooth Stone`, I = `Iron Ingot`)* | Polished prison block variant. |
| **Chiseled Reinforced Stone** (`2x`) | `2x2` `Reinforced Stone Slabs` *(or stonecut 1:1 from Reinforced Stone)* | Decorative reinforced stone. |
| **Reinforced Stone Slab** (`6x`) | `BBB` (`Reinforced Stone`) *(or stonecut 2x from 1 block)* | Prison slab. |
| **Reinforced Stone Stairs** (`4x`) | Standard/mirrored stair grid of `Reinforced Stone` *(or stonecut 1:1)* | Prison stairs. |
| **Reinforced Lamp** (`4x mcacrime:reinforced_lamp`) | `.I. / IGI / .I.` *(I = `Iron Ingot`, G = `Glowstone`)* | Armored cell lighting. |
