# Locks, Masks & Criminal Jobs

Beyond open street violence, **MCA: Crime** provides high-security locks and counterfeiting, 16 disguise masks forged at a Mask Station, smoke/sand blinders, a Fence & Street Thief underground economy, serious NPC crime episodes, and a playable **Town Guard** career.

---

## Padlocks, Safes, Keys & Lockpicking

Protect your own chests against thieving villagers—or risk cracking locked blocks yourself.

![Interactive Lockpicking screen picking mechanical chest tumblers using a Lockpick](/screenshots/docs/mca-crime/safe-lockpicking-minigame.webp "Break into locked coffers and restraints through the tumbler lockpicking minigame.")

### Securable Blocks (`#mcacrime:lockable_blocks`)

Out of the box, padlocks protect **Safes**, **Cell Doors**, chests, barrels, fence gates, doors, trapdoors, anvils, storage blocks, furnaces/blast furnaces/smokers, crafting tables, enchanting tables, hoppers, dispensers, droppers, shulker boxes, and brewing stands. Locked vanilla containers and **Safes** enforce lock rules on Forge and NeoForge `IItemHandler` capabilities (including brewing stands, base containers, and NeoForge cached block inventory handlers) as well as hopper transfers and explosions, blocking pipes, automation, and unauthorized extraction while shut.

### Keys, Key Rings & Counterfeit Molds

1. **Padlock a block:** Craft `2x Padlocks` (`NN / II / II`, Iron Nuggets over Iron Ingots) and a blank `Key` (`..N / .IN / I..`, Iron Ingots + Iron Nuggets). Right-click the Padlock onto any lockable block, then use your **Key** to bind a unique key signature!
2. **Duplicate or reset keys:**
   - **Duplicate with Molds:** Combine a bound **Key** + **Clay Ball** in a crafting grid (`mcacrime:key_mold_copy`, returning your Key!)—or combine a blank **Key Mold** + bound **Key** (`mcacrime:key_mold_imprint`)—to take an impression, smelt it in a furnace (`mcacrime:key_mold_bake`, `200` ticks) into a **Baked Key Mold**, and combine the Baked Key Mold with an **Iron Ingot** (`mcacrime:baked_key_mold_copy`) to cast up to **`4` copies**!
   - **Carry neatly with Key Rings:** Combine keys into a **Key Ring** (default max **`16`** keys synced via server rules) so opening a door automatically checks every key on the ring without cluttering hotbar slots.
   - **Wipe a Key:** Put a single bound `Key` in any crafting grid (`key_reset`) to clear its signature back into a blank key.
3. **Armored Safes (`mcacrime:safe`):** Craft `BBB / BPB / BBB` (`Iron Blocks` around a `Padlock`). Safes hold **`36` slots** by default (configurable `9–54`) and are protected against explosions and unauthorized breaking while locked.
4. **Native Lockpicking & Tampering:**
   - Craft a **Lockpick** (`..N / .SN / S..`, Sticks + Iron Nuggets; durability `48`, enchantability `10`) and interact with a locked block (unless `Locks Reforged` overrides the lock system).
   - Align the pin sweetspot (`windowBelowDegrees = 10.0`, `windowAboveDegrees = 5.0`, `minAttemptIntervalTicks = 2`) to pop the lock cleanly—mistakes drain durability (`drainPerTickDivisor = 200`) and make noise (`soundRadius = 6`)!
   - By default (`destructiveOutcome = false`), picking unlocks doors/safes non-destructively (removing padlocks cleanly rather than smashing containers).
   - Tampering within witness line-of-sight (`visualRadius = 10`) or earshot (`6` blocks) logs **`mcacrime:lock_tampering`** (`-6` Karma, `+10` Heat, remembered for `5` days).

---

## Masks, Disguises & Sand Bottles

Craft and customize disguises at the **Mask Station** (`mcacrime:mask_station`, also the villager workstation for the **Thief** profession!).

![Display rack of crafted animal, monster, and cloth disguise masks beside a Mask Station](/screenshots/docs/mca-crime/disguise-masks-and-workbench.webp "Wear crafted masks to hide your identity from village witnesses while committing crimes.")

```text
Mask Station:   S L S / P C P / P P P
  S = String, L = Leather, P = #minecraft:planks, C = Clay Ball
```

### All 16 Mask Styles (4 Material Families)

All 16 masks equip in the head slot (`0` armor, non-enchantable), suppress villager/player witness identification (`maskHidesIdentityFromWitnesses = true`), hide nametags (`maskHidesNameTag = true` on client), prevent MCA heart/relationship loss on assault/tragedy while anonymous, and **defer Heat** (`maskDefersHeat = true`). All styles are dyeable at the Mask Station (slot 3 dye input) or crafting grid (`272+` color variants!) and washable in a **Water Cauldron**.

![Mask Station GUI crafting themed disguise masks from dye and cloth components](/screenshots/docs/mca-crime/mask-station-crafting-screen.webp "Custom Mask Station interface for crafting and styling disguise masks.")

| Family | Wear (Durability) | Mask Station Craft Cost | Restyle Cost | Available Mask Styles |
|---|---|---|---|---|
| **Cloth** | `48` | `1x #minecraft:wool` + `1x String` | `1x String` | Bandana, Highwayman's Domino, Wrapped Scarf, Half Veil |
| **Leather** | `192` | `2x Leather` + `1x String` | `1x String` | Leather Mask *(also helmet-pattern craftable)*, Plague Doctor Mask (`raven_mask`), Jackal Mask, Stitched Mask |
| **Clay** | `64` | `4x Clay Ball` + `2x String` | `1x String` | Hockey Mask, Clay Mask *(also helmet-pattern craftable)*, Comedy Mask, Tragedy Mask |
| **Metal** | `256` | `2x Iron Ingot` + `1x Leather` | `1x Leather` | Balaclava (`iron_skull_mask`), Brigand Visor, Owl Mask, Blank Iron Mask |

### How Masked Crime & Deferred Heat Work

- While wearing a mask (`maskEnabled = true`), crimes still happen—guards nearby notice an **anonymous masked offender** for **`1200` online ticks (60 seconds)** (`maskedPursuitTicks`) without immediately learning your true name!
- **`maskDefersHeat`:** Earned Heat is **parked** while anonymous.
- **Unmasking Risk:** Removing your mask while witnesses are within **`12` blocks** (`maskRemovalWitnessRadius`), or being booked into jail (`jail intake`), immediately **flushes** deferred Heat and binds the anonymous crimes to your real identity!
- **`maskedOffenderLethalForce = false`:** By default, Town Guards prefer non-lethal pursuit/cuffs against masked suspects unless escalated.
- **Suspicious Guards (`guardsChallengeMaskWearers`):** Disabled by default; servers/packs can turn this on so guards demand mask removal at checkpoints.

### Sand Bottle (`mcacrime:sand_bottle`)

```text
[Glass Bottle] + [#mcacrime:sand_bottle_inputs (Sand or Red Sand)]  (Shapeless) -> 1x Sand Bottle (stacks to 16)
```

Throw a **Sand Bottle** (`0` damage) to blind a direct target (up to `80` ticks) or splash targets within `2.0` blocks (up to `40` ticks), breaking line-of-sight past arm's reach so you can slip away or unmask unseen!
- Has an `80`-tick (`4s`) throw cooldown and a `60`-tick (`3s`) recovery per victim, and **never** erases memories or open cases—it only breaks live sightlines (`#mcacrime:sand_immune` mobs are unaffected).

---

## Criminal Jobs: Street Thieves & Fences

Two full criminal villager roles operate inside MCA settlements:

### Street Thieves (`mcacrime:thief`)
- Spawn naturally in settlements (`villageThiefChance = 0.01`, `enableThieves = true`, POIs tied to `mask_station`) or can be assigned/cleared by operators via `/crime job assign thief`.
- **Daytime Mugging & Pickpocketing:** Street Thieves stalk distracted players, demand coin/items via mugging encounters (respond via `/crime mug` or dialogue options), and steal unguarded drops (`#mcacrime:thief_theft_immune` items stay safe; `mugCooldownTicks = 24000` = 1 day per villager).
- **Fair Play & Reputation Exemption:** Striking a Thief follows `[villageJustice].thiefCombatPolicy` (`ALL_THIEVES` by default, alongside `NORMAL_LAW` and `EVIDENCE_REQUIRED`) so lawful self-defense or bounty engagement against thieves doesn't turn the whole town against you!

### Fences (`mcacrime:fence`)
- Assignable via `/crime job assign fence` (or found in criminal networks).
- **Contraband Market:** Buys and sells items listed in `#mcacrime:fence_buys`, `#mcacrime:fence_sells`, `#mcacrime:illicit_goods`, and datapack **`fence_prices/*.json`** tables (including TNT, Fire Charges, Gunpowder, Wither Skulls, Spyglasses, Ender Pearls, Golden Apples, Name Tags, Tape, Cuffs, and—when Locks Reforged is loaded—lockpicks!).
- Refuses service or reacts warily if you hold high Heat or are openly hostile (`fence_greet_hot`, `fence_greet_wanted`), warming up with lower Karma/criminal standing (`fence_greet_affinity`).

---

## Serious NPC Crime & Family Accomplices

When `npccrime.enableNpcCrime` (world gamerule `mcaCrimeSeriousNpcCrime`, default `false`) is enabled:
- Villages periodically generate hidden-propensity **Serious NPC Crime Episodes** (`NpcCrimeEpisode.Kind`: `THEFT`, `ASSAULT`, and `KIDNAP`, driven by `OPPORTUNIST`, `VIOLENT`, and `KIDNAPPER` villager archetypes) investigated by players and Town Guards (`/crime npccrime status` for operators—propensities remain hidden from normal players!).
- Villagers caught committing serious NPC offenses face arrest, jail, or player-filed `/crime report` investigations.
- **Family Accomplices (`enableFamilyAccomplices`):** Loyal relatives can help hide witnesses, pass contraband, or post family bail (`enableFamilyBail`) instead of turning you in.

---

## Player Guard Service & Bounties

Players with good standing (or recruited directly by settlement leadership) can enlist in the **Player Guard Service** without needing OP permissions:

![Guard Badge duty HUD guiding the player along illuminated Town Square patrol checkpoints](/screenshots/docs/mca-crime/guard-patrol-waypoint-hud.webp "Sign onto Village Guard service to run timed patrol routes and earn lawful rewards.")

- **Join & Duty:** Speak to an MCA Guard (`Crime…` → **Guard Service**) or use `/crime guard join`, toggle shifts with `/crime guard duty on|off`, and resign with `/crime guard leave`.
- **Guard Board (`/crime guard board`):** Browse live village assignments (`patrol` routes, `escort`, `rescue`, `wanted` bounty hunts), accept one with `/crime guard accept <task>`, track active patrol waypoints with `/crime guard ping`, or reroll with `/crime guard reroll`.
- **Handover & Rewards:** Lead restrained thieves/outlaws or rescued hostages back to a Town Guard and run `/crime guard handover` (or use the Guard menu), then claim standing paychecks with `/crime guard collect` or bounty rewards with `/crime collectbounty`!

---

## Lock, Key & Mask Recipes Reference

| Result | Pattern / Ingredients | Notes |
|---|---|---|
| **Padlock** (`2x mcacrime:padlock`) | `NN / II / II` *(N = `Iron Nugget`, I = `Iron Ingot`)* | Apply onto any `#mcacrime:lockable_blocks`. |
| **Safe** (`1x mcacrime:safe`) | `BBB / BPB / BBB` *(B = `Iron Block`, P = `Padlock`)* | `36`-slot locked vault (`9–54`). |
| **Blank Key** (`1x mcacrime:key`) | `..N / .IN / I..` *(I = `Iron Ingot`, N = `Iron Nugget`)* | Craft a single Key alone (`key_reset`) to wipe its lock ID. |
| **Key Ring** (`mcacrime:key_ring`) | Combine `Key` + `Iron Nugget`/`Key Ring` recipes | Holds up to `16` keys by default. |
| **Key Mold → Baked Key Mold** | Imprint `Key` + `Clay Ball` (or blank `Key Mold`), Smelt `200t`, then + `Iron Ingot` | Returns original Key; Baked Mold casts up to `4` copies. |
| **Lockpick** (`1x mcacrime:lockpick`) | `..N / .SN / S..` *(S = `Stick`, N = `Iron Nugget`)* | Durability `48`, enchantability `10`. |
| **Mask Station** (`1x mcacrime:mask_station`) | `SLS / PCP / PPP` *(S = `String`, L = `Leather`, P = `#planks`, C = `Clay Ball`)* | Crafts, restyles, and dyes all 16 masks. Also Thief POI. |
| **Clay Mask** (`1x mcacrime:clay_mask`) | `CCC / C.C` *(C = `Clay Ball`)* | Craftable directly on a Crafting Table or Mask Station. |
| **Leather Mask** (`1x mcacrime:leather_mask`) | `LLL / L.L` *(L = `Leather`)* | Craftable directly on a Crafting Table or Mask Station. |
| **Sand Bottle** (`1x mcacrime:sand_bottle`) | `Glass Bottle` + `Sand` or `Red Sand` *(Shapeless)* | Stacks to `16`; breaks witness line-of-sight. |
| **Field Guide** (`1x mcacrime:field_guide`) | `Book` + `Iron Nugget` *(Shapeless)* | Opens the searchable in-game manual (`/crime guide`). |
