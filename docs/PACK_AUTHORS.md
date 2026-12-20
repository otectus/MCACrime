# Pack Authors, Datapacks & Multi-Version Guide

Every crime value, awareness radius, dialogue response pool, Fence market price, Townstead reaction/role table, MCA: Reputation incident, and restraint profile is data-driven. All JSON examples below are complete and copy-pasteable into your own pack—you never need to modify jar assets directly.

Validate pack reloads in-game anytime with **`/crime validate`** (level `3`) or enable `[debug].strictJsonValidation = true` during pack authoring to fail loudly on typos.

---

## Datapack & Resource Pack Formats

| Platform / Version | `pack_format` | Datapack Folder Conventions |
|---|---|---|
| **1.20.1 (Forge)** | `15` (`data` & `assets`) | Plural registry paths (`recipes/`, `loot_tables/`, `advancements/`, `tags/items/`, `tags/blocks/`, `tags/entity_types/`) and `#forge:` common tags |
| **1.21.1 (NeoForge)** | `48` (`data`) / `34` (`assets`) | Singular registry paths (`recipe/`, `loot_table/`, `advancement/`, `tags/item/`, `tags/block/`, `tags/entity_type/`, `tags/enchantment/`), `#c:` common tags, data-driven `enchantment/*.json`, item components |

---

## Crime Definitions (`mcacrime/crimes/*.json`)

Location: `data/<namespace>/mcacrime/crimes/<name>.json`.  
Identity comes from the `"id"` field inside the JSON (not the filename), so placing `"id": "mcacrime:theft"` at `data/mypack/mcacrime/crimes/theft.json` cleanly overrides the built-in crime.

```json
{
  "id": "mcacrime:theft",
  "karmaDelta": -18,
  "heatDelta": 24,
  "witnessedMultiplier": 1.25,
  "victimTag": "villager",
  "awareness": {
    "visualRadius": 12,
    "soundRadius": 6,
    "severity": 0.4,
    "violent": false,
    "memoryDays": 7
  }
}
```

- **`witnessedMultiplier`:** Scales Karma and Heat upward when seen.
- **`unwitnessedKarmaFactor` & `requireWitnessForHeat` (Config):** Scales Karma downward (`1.0` default) and optionally suppresses Heat (`true` default) when nobody observed the crime.
- **`awareness` (optional):** Radii `0–64` blocks (`soundRadius` halved across solid walls, never identifies a suspect by itself), `severity` `0.0–1.0`, `violent` boolean, `memoryDays` `1–365`.
- *Built-in IDs:* `theft`, `harm_villager`, `extortion`, `assault_guard`, `jailbreak`, `kidnap`, `kill_villager`, `mugging_murder`, `kill_guard`, `kill_bounty_guard`, `assault_player`, `murder_player`, `possess_contraband`, `lock_tampering`, `mugging`, `attempted_mugging`, `aiding_a_criminal`.

---

## Villager Dialogue Pools (`mcacrime/dialogue/*.json`)

Location: `data/<namespace>/mcacrime/dialogue/<event_name>.json`.

Built-in event keys include `apology_accepted`, `captive_released`, `captive_rescued`, `captive_taken`, `fence_greet_affinity`, `fence_greet_hot`, `fence_greet_outsider`, `fence_greet_wanted`, `guard_challenge`, `guard_stand_down`, `memory_anger`, `memory_apologized`, `memory_family`, `memory_fear`, `memory_restitution`, `mug_resist`, `mug_success`, `mug_target_interrupted`, `mug_witnessed`, `npc_mug_abort_armed`, `npc_mug_start`, `npc_mug_success`, `ransom_counter`, `ransom_demand`, `threat_defy`, `threat_panic`, `threat_plead`, and `threat_stall`.

```json
{
  "event": "mcacrime:apology_accepted",
  "fallback": "dialogue.mcacrime.apology.accepted.generic",
  "variants": [
    {
      "priority": 90,
      "lines": [
        "dialogue.mcacrime.apology.accepted.family.1"
      ],
      "when": {
        "relationship": "family"
      }
    },
    {
      "priority": 0,
      "lines": [
        "dialogue.mcacrime.apology.accepted.generic"
      ]
    }
  ]
}
```

Available predicate context facts include `relationship`, `personality`, `role`, `wanted`, `band`, `crime_family`, `crime_victim`, `crime_witness`, `crime_restitution`, `crime_fear`, and `crime_anger`.

---

## Fence Market Prices (`mcacrime/fence_prices/*.json`)

Location: `data/<namespace>/mcacrime/fence_prices/<name>.json`.  
Sets base emerald/coin values for contraband items traded by Fences (`#mcacrime:fence_buys` and `#mcacrime:fence_sells`; unlisted tagged items fall back to `criminalJobs.fence.defaultBasePrice = 8`).

```json
[
  { "item": "minecraft:tnt", "base": 24 },
  { "item": "minecraft:ender_pearl", "base": 12 },
  { "item": "mcacrime:restraint_locked_cuffs", "base": 12 }
]
```

---

## Mask Station Recipes (`mcacrime:mask_making`)

1.20.1 location: `data/<namespace>/recipes/mask_station/<name>.json` *(use singular `recipe/` on 1.21.1, and `"id"` instead of `"item"` in `"result"` if overriding 1.21.1 recipes)*. Supports `"operation": "craft"` and `"operation": "restyle"`:

```json
{
  "type": "mcacrime:mask_making",
  "operation": "craft",
  "group": "mcacrime:cloth_masks",
  "material": { "ingredient": { "tag": "minecraft:wool" }, "count": 1 },
  "binding": { "ingredient": { "item": "minecraft:string" }, "count": 1 },
  "allow_dye": true,
  "result": { "item": "mcacrime:bandana", "count": 1 },
  "sort_order": 0
}
```

### Dyed Mask Resource Packs (`assets/mcacrime/...`)
Every mask uses a base layer plus dyeable overlay texture tinted via item color (`#tag`/`color` NBT on 1.20.1, `minecraft:dyed_color` Data Component on 1.21.1) and renders worn 3D geometry via GeckoLib armor models. To customize colors or add custom textures via resource packs, replace the corresponding PNGs and `.geo.json` files inside `assets/mcacrime/textures/` and `assets/mcacrime/geo/`.

---

## Restraint Profiles (`mcacrime/restraint_profiles/*.json`)

Location: `data/<namespace>/mcacrime/restraint_profiles/<definition_path>.json`.  
Retunes durability, active restrictions, pickability, key family, and rig compatibility of an existing code-registered restraint (`handcuffs_arms`, `handcuffs_legs`, `shackles_arms`, `shackles_legs`, `duck_tape_arms`, `duck_tape_legs`, `duck_tape_head`, `bundle`). Files are accepted or rejected **whole**—unknown fields or non-existent definition IDs are rejected safely.

```json
{
  "durability": 60,
  "restrictions": {
    "sprint": false,
    "obscure_vision": true
  },
  "pick": {
    "pickable": true,
    "progress_increase": 6,
    "speed_increase": 30
  },
  "key_family": "shackles",
  "supported_rigs": ["*"]
}
```

- **Permission components (14):** `mine_blocks`, `use_item`, `attack`, `interact_entity`, `interact_block`, `drop_item`, `mutate_inventory`, `swap_offhand`, `change_hotbar`, `voluntary_movement`, `jump`, `sprint`, `steer_vehicle`, `dismount`.
- **Imposed effects (2):** `obscure_vision`, `voice_gag`.
- **`key_family`:** `handcuffs`, `shackles`, `tape`, `hood`, `legacy_rope`, or `none`.

---

## Townstead & Chronicle Tables

Published **whole-or-nothing** (duplicate keys across files fail the load and report cleanly in `/crime validate`):

### Building Roles (`data/<ns>/townstead/building_roles/default.json`)
```json
[
  { "building": "townstead:guardhouse", "role": "guardhouse" },
  { "building": "townstead:barracks", "role": "guard_post" },
  { "building": "townstead:jail_l1", "role": "jail_cell", "capacity": 2 },
  { "building": "townstead:infirmary", "role": "care_room", "capacity": 1 },
  { "building": "townstead:notice_board", "role": "public_notice" }
]
```
Allowed roles: `guard_post`, `jail_cell`, `guardhouse`, `evidence_storage`, `care_room`, `public_notice`. Optional `capacity`: `0–16`.

### Personality Profiles (`data/<ns>/townstead/personality_profiles/default.json`)
Additive modifiers clamped strictly to **`-0.10 .. +0.10`** *(out-of-range values fail validation instead of silently clamping)*:
```json
[
  { "personality": "townstead:brave", "threat": -0.05, "report": 0.05, "flee": -0.05 },
  { "personality": "townstead:timid", "threat": 0.05, "report": -0.03, "flee": 0.05 }
]
```

### Reaction Bindings (`data/<ns>/townstead/reaction_bindings/default.json`)
Maps Crime's 10 public events (`crime_witnessed`, `crime_threatened`, `alarm_heard`, `report_delivered`, `custody_started`, `custody_ended`, `jailbreak`, `rescued`, `property_returned`, `restitution_completed`) to Townstead reaction IDs (`radius` `1–48`):
```json
[
  { "event": "custody_started", "reaction": "townstead:concerned", "radius": 24 },
  { "event": "jailbreak", "reaction": "townstead:alarmed", "radius": 32 }
]
```

### Chronicle Events (`data/<ns>/chronicle_event/*.json`)
Four external triggers consumed by Townstead 0.8.0+ when `townstead.chronicleConsequences = true` (`mcacrime:restitution_completed`, `mcacrime:civic_service_completed`, `mcacrime:custody_care`, `mcacrime:deed`):
```json
{
  "schema": "townstead:chronicle_event/v1",
  "category": "crime.service",
  "weight": 10,
  "rarity": "uncommon",
  "keep": true,
  "contexts": ["live"],
  "trigger": { "type": "external", "key": "mcacrime:civic_service_completed" },
  "reach": "village",
  "news_value": 2.0,
  "roles": [{ "id": "worker", "kind": "player" }],
  "display": {
    "headline": { "translate": "chronicle.mcacrime.civic_service_completed" },
    "params": ["worker"]
  }
}
```

---

## MCA: Reputation Incidents, Profiles & Credit Policies

When **MCA: Reputation** is installed, **9** shipped incident files live under `data/mcacrime/mcareputation/incidents/*.json` (`captive_rescued`, `fine_paid`, `guard_assaulted`, `guard_killed`, `jailbreak`, `kidnapping`, `mugging_murder`, `sentence_served`, `theft`), alongside `incident_profiles/*.json` and `credit_policies/*.json` (`captive_rescue`, `legal_settlement`). Notice `harm_villager` and `kill_villager` map straight to MCA: Reputation's own `mcareputation:villager_assaulted` and `mcareputation:villager_killed` IDs.

```json
{
  "display": { "translate": "mcacrime.incident.captive_rescued" },
  "default_delta": 5,
  "visibility": "witnessed",
  "severity": "moderate",
  "tags": ["amends", "service"],
  "retention_ticks": 336000,
  "decay": { "type": "none" },
  "resolution": { "apologized": 1.0, "atoned": 1.0, "forgiven": 1.0, "disproven": 0.0 },
  "gossip": { "tone": "approval", "phrase": "mcacrime.gossip.captive_rescued", "with": ["player", "subject"] },
  "max_override_abs": 15,
  "social_profile": "mcacrime:captive_rescued"
}
```

### 1.21.1 Data-Driven Restraint Enchantments (`data/mcacrime/enchantment/*.json`)
On Minecraft **1.21.1 NeoForge**, the five restraint enchantments (`exhaust`, `famine`, `imbue`, `shroud`, `silence`) are datapack registries targeting `#mcacrime:enchantable/restraint`:

```json
{
  "description": { "translate": "enchantment.mcacrime.imbue" },
  "supported_items": "#mcacrime:enchantable/restraint",
  "weight": 2,
  "max_level": 1,
  "min_cost": { "base": 10, "per_level_above_first": 10 },
  "max_cost": { "base": 40, "per_level_above_first": 10 },
  "anvil_cost": 4,
  "slots": ["any"]
}
```

---

## Key Tags & Damage Types

Use singular directories (`tags/block`, `tags/item`, `tags/entity_type`) on 1.21.1 and plural (`tags/blocks`, `tags/items`, `tags/entity_types`) on 1.20.1:

- **Item Tags:** `mcacrime:weapons`, `mcacrime:weapons_blacklist`, `mcacrime:illicit_goods`, `mcacrime:fence_buys`, `mcacrime:fence_sells`, `mcacrime:fence_blacklist`, `mcacrime:thief_theft_immune`, `mcacrime:sand_bottle_inputs`, `mcacrime:restraints`, `mcacrime:cuff_keys`, `mcacrime:keys`, `mcacrime:lockpicks`, `mcacrime:cutting_tools`, `mcacrime:can_reinforce_padlock`, `mcacrime:masks` (`cloth`, `leather`, `clay`, `metal`), `locks:lock_picks`.
- **Block Tags:** `mcacrime:lockable_blocks`, `mcacrime:non_lockable_blocks`, `mcacrime:reinforced_blocks`, `mca:iron_bars` (`reinforced_bars`, `reinforced_bars_gap`), `mca:iron_doors` (`cell_door`).
- **Entity Type Tags:** `mcacrime:restrainable_entities`, `mcacrime:chainable_entities`, `mcacrime:always_resists_weapon_threats`, `mcacrime:never_resists_weapon_threats`, `mcacrime:armed_villager_roles`, `mcacrime:sand_immune`.
- **Damage Types:** `mcacrime:hang` *(in `#minecraft:bypasses_armor`)*, `mcacrime:imbue`.

### Example Weapon Tag Extension (`mcacrime:weapons`)
```json
{
  "replace": false,
  "values": [
    "#minecraft:swords",
    "#minecraft:axes",
    { "id": "#forge:tools/bows", "required": false }
  ]
}
```
*(In 1.21.1 NeoForge, the shipped file uses `#c:tools/melee_weapon`, `#c:tools/ranged_weapon`, `#c:tools/bow`, `#c:tools/crossbow`, and `#c:tools/spear`.)*

---

## Java API Summary

Companion mods targeting **MCA: Crime** (`McaCrimeApi.getApiVersion()` = `2`) consume server-side immutable views under package `dev.otectus.mcacrime.api`:
- **Three API contracts:** methods never throw across mod boundaries, only defensive immutable views cross out (never raw `CrimeRecord` or `SavedData`), and queries are strictly player/entity-scoped (plus `RestraintRegistrationApi` during mod setup and clemency capital hooks).
- **Key events:** `CrimeObservationEvent`, `CrimeReportEvent`, `WitnessReactionChangedEvent`, `VictimCrimeMemoryChangedEvent` (`created`, `witnessed`, `family`, `informed`, `apology`, `reconciled`), `FinePaidEvent`, and `BountyResolvedEvent` (emitted on confirmed settlement / tick-end death confirmation—never prematurely inside `LivingDeathEvent`). See `API.md` in the mod repository root for full Java signatures.

---

## Village Jail Rules & Custom Templates

Third-party village generators, custom datapack settlements, excluded structures, and alternative jail blueprints are extensible without modifying Java code:

- **Village Rules (`data/<namespace>/mcacrime/village_rules/*.json`):** Each file contains an `"entries"` array evaluated in descending `"priority"` order. Supported rule fields include:
  - Selection matchers: `"structure_ids"`, `"structure_tags"`, `"structure_types"`, `"id_prefixes"`, plus `"exclude"` (`true` skips settlement commissioning), `"exclude_ids"`, `"exclude_tags"`, `"exclude_types"`, and `"exclude_dimensions"`.
  - Behavior & visuals: `"provider"`, `"style"` (e.g. `plains`, `desert`, `savanna`, `taiga`, `snowy`, `jungle`, `swamp`, `cherry`, `underground`, `sky`), `"template"`, `"compact_template"`, `"elevation_mode"` (`surface`, `waterfront`, `sky`, `cave`, `end`), `"search_radius"`, and `"single_giant_piece_box"`.
  - Invalid or unknown template IDs automatically fall back to the matched style/biome default without failing server startup. Verify rules in-game with `/crime validate` and `/crime facility settlements`.
- **Custom Jail Templates (`data/<namespace>/mcacrime/jail_templates/*.json`):** Define multi-layer ASCII blueprints with explicit `"width"`, `"depth"`, `"max_support_drop"`, `"entrance_door"`, `"release_point"`, `"approach_path"`, `"guard_desk"`, indexed `"cells"` (`door`, `hinge`, `door_facing`, `stand`, `bunk_foot`, `bunk_facing`, `min`, `max`), `"palette"`, and `"layers"`.
- **Sample Datapack Snippet:** Full multi-file templates ship in the repository under `docs/examples/custom-village-jail-datapack/` (`pack_format: 15` on `1.20.1` / `48` on `1.21.1`):

```json
{
  "entries": [
    {
      "priority": 60,
      "provider": "example_pack",
      "style": "plains",
      "template": "example_pack:custom_watchpost",
      "compact_template": "example_pack:custom_watchpost",
      "elevation_mode": "surface",
      "search_radius": 84,
      "structure_ids": ["example_pack:frontier_village"]
    }
  ]
}
```

---

## Minecraft 1.20.1 (Forge) vs 1.21.1 (NeoForge) Port Notes

| Area | 1.20.1 Forge (`1.0.1`) | 1.21.1 NeoForge (`1.0.1`) |
|---|---|---|
| **Runtime & Loader** | Java 17, Forge `47.4.10+`, `ForgeConfigSpec` | Java 21, NeoForge `21.1.248+`, `ModConfigSpec`, no Architectury |
| **Item & Block State** | Legacy ItemStack NBT tags | Vanilla Data Components (`minecraft:dyed_color`, `mcacrime:key_ring_labels`, etc.) |
| **Datapack Layout** | Plural folders (`recipes/`, `tags/items/`), `#forge:` common tags | Singular folders (`recipe/`, `tags/item/`), `#c:` common tags |
| **Enchantments** | Code-registered enchantments | Datapack JSONs in `data/mcacrime/enchantment/` + `#mcacrime:enchantable/restraint` |
| **Bundles (`bundle` hood)** | Adds recipe for vanilla `bundle` (`bundle` experiment caveat in 1.20.1 UI) | Bundles are baseline vanilla items |
| **MCA Blueprint Scan** | Counts `#mca:iron_bars` & `#mca:iron_doors` in prison walls | MCA `7.7.36+` counts prison parts placed inside the floor footprint |
| **MCA: Kingdoms** | `[capitals.decrees].externalWarrants = true` supported (`0.4.0+`, verified with `0.4.1`) | `[capitals.decrees].externalWarrants = true` supported (`549` COMMON keys, full config parity; companion jar unavailable on `1.21.1 NeoForge`) |
| **Exposure Photos** | Verified Exposure `1.7.7` frame capture adapter | Unverified adapter; photos attach as claim items only |

## Custom offenses

Start with [the orchard tutorial and owner presets](LAW.md). See [the field reference](RULES.md) for profiles, group merging, triggers and conditions.

### Prison materials

Copy [prison-materials](examples/prison-materials) into the world's datapacks directory, add your block IDs alongside the working examples, then reload. Keep `replace` false. The shared `#mca:iron_doors` and `#mca:iron_bars` tags affect MCA too. Use real two-part doors with matching direction and hinge. A bar must physically block the opening. For Crime's `#mcacrime:cell_beds` and `#mcacrime:cell_bunks`, use blocks exposing vanilla bed part and horizontal facing properties with matching solid head and foot halves. A tag cannot turn a decorative slab into a bed. A Crime bunk alone does not satisfy MCA's native bed requirement.

Use **Rescan** on a loaded player-built prison to preview the result. A previously registered bed must retain its foot position, standing place and door. Legacy cells without a recorded bed retain their old behavior until a matching rescan. Removing a recorded bed prevents new bookings without resetting the current sentence.

### Prison objectives for MCA: Quests

Enable `integrations.mcaQuestsBounties` before starting the game. The five bundled examples under `data/mcacrime/mcaquests/quests` use matching definition and objective IDs. Each example is offered once and gives one heart with the giver. Crime retains ownership of the case settlement and guard payment.

| Objective | Required action |
|---|---|
| `mcacrime:prison_build` | Register a new custom prison as an authorized manager. |
| `mcacrime:prison_repair` | Fix an invalid cell and confirm a matching rescan. Scanning a healthy prison gives no credit. |
| `mcacrime:prison_escort` | Complete a lawful arrest assignment by handing the suspect to a guard. |
| `mcacrime:prison_recover` | Hand over the assigned escapee while their sentence is paused. Recovering goods does not count. |
| `mcacrime:prison_service` | Accept a desk service contract, then deliver the requested bars to settle the case. |

The service giver is `mcacrime:jailer`. Other examples use `mca:guard`. Quests applies its own availability rules. Crime checks unfinished bundled copies every 100 server ticks and withdraws ineligible work. Keep the matching IDs and single objective if you rely on this withdrawal behavior. Community service still works without MCA: Quests.
