# Crime datapack reference

Start with the [five-minute tutorial and owner settings](LAW.md).
Resources live under `data/<namespace>/mcacrime/`. Use lowercase namespaced IDs everywhere.
The active pack with highest priority supplies the entire definition, rule or profile for an ID.
An explicit definition ID can target a built-in from another namespace. Same-priority duplicates
are errors. Groups combine in pack order. Unknown fields and broken references reject the candidate
law. For optional integrations, put dependent rules in a separate pack and enable it only when
the mod and tags are present. Never use a missing tag as an ownership check.

## Definitions and profiles

See [the full orchard definition](examples/orchard-vandalism/data/example/mcacrime/crimes/orchard_vandalism.json),
[festival disruption](examples/orchard-vandalism/data/example/mcacrime/crimes/festival_disruption.json)
and [its profile](examples/orchard-vandalism/data/example/mcacrime/consequence_profiles/minor.json).

| Field in `crimes/<path>.json` | Meaning |
|---|---|
| `id`, `karmaDelta`, `heatDelta` | Required. Exact ID, signed integer Karma points and nonnegative integer Heat points, signed 64-bit storage. Server limits still apply. |
| `victimTag` | Informational string only, default empty. Use rule predicates for filtering. |
| `enabled` | Defaults true. False prevents new charges and eligibility, including for a built-in. Records retain their IDs. |
| `display`, `description` | Plain string fallback or an object with `translationKey` and `fallback`. Description is optional, up to 256 characters. Other presentation strings are limited to 128. No control or formatting codes. |
| `translationKey` | Optional top-level key starting with `crime.`. Defaults to `crime.<namespace>.<path>` with slashes replaced by dots. Supply translations in a client resource pack. Absent fallback uses the ID. |
| `groups` | Optional array of group IDs without #. Adds memberships after group files merge. |
| `awareness` | Optional object. Omitting the object preserves ID-specific defaults. A custom ID outside mcacrime defaults to sight 10, sound 2, severity 0.25, nonviolent, 3 days. |
| `awareness.visualRadius`, `soundRadius` | 0–64 blocks, defaults 12 and 0 inside a supplied object. Sight checks obstructions. Sound alone cannot identify a face. |
| `awareness.severity`, `violent`, `memoryDays` | 0–1, boolean, 1–365 game days. Defaults 0.25, false, 3. |
| `profile` | ID of a `consequence_profiles/<path>.json` file containing any of the following five fields or `responses`. An explicit field replaces that whole profile field, including the responses object. |
| `witnessedMultiplier` | 0–100, default 1. Scales witnessed Karma and Heat, rounded to whole points. Unwitnessed Heat still requires world permission. Specialized built-in costs apply to the original charge. |
| `fineMultiplier` | 0–100, default 1. Scales a case contribution before the ordinary quote limits and minimum. Zero cannot bypass mandatory custody. |
| `jailMultiplier` | 0–100, default 1. Average across assessed charges scales the shared term once. Decree rules, limits and served-time credit still apply. |
| `mandatoryCustody`, `settleable` | Default false and true. Setting the first true or second false blocks ordinary settlement. Neither grants execution powers. |
| `responses` | Optional object of controls below. Omission inherits normal system behavior. |

Boolean response fields gate existing services. `guard` affects guard assessment and response,
`warrant` and `bounty` control contributions, `memory` controls victim memory, `relationship`
controls relationship effects, `dialogue` gates suspect dialogue from reports, `report` gates
reporting and `restitution` gates property restitution credit. None can create missing evidence,
authority or a relationship. `unwitnessedKarmaFactor` (0–100) overrides the world factor.
`incident` chooses a Reputation mapping from `none`, `harm_villager`, `kill_villager`,
`assault_guard`, `kill_guard`, `theft`, `jailbreak`, `kidnap` or `mugging_murder`.
An unknown crime has no built-in Reputation mapping. The companion is optional.

Server owners can override these response fields, the five consequence fields and `enabled`.
Use one string per field under `[sentencing.capitalPunishment]` in COMMON. Later matching
entries win per field. This example leaves the ordinary case and disables its bounty contribution.

```toml
lawOverrides = ["#example:orchard_offenses fineMultiplier=1.5", "example:orchard_vandalism bounty=false"]
```

Global settings, evidence, legal exemptions, the final sentencing lists and world overrides
still apply. No offense field can declare capital eligibility. Use the existing server recidivism
settings for repeat sentence escalation and rule cooldowns for repeated actions.

## Groups

[Example group](examples/orchard-vandalism/data/example/mcacrime/crime_groups/orchard_offenses.json).
A `crime_groups/<path>.json` object requires `members`, an array of crime IDs and/or
`#namespace:other_group`. Optional `id` overrides the resource ID. `replace:true` clears earlier
group-file contributions. Duplicates collapse. Cycles, unknown members and nesting beyond
32 groups reject reload. Reference a group as `#example:orchard_offenses`.

## Rules and confirmed context

Each `crime_rules/<path>.json` requires `trigger` and either `crime` or `suppress:true`.
Optional `id` defaults to the file's resource ID. `enabled:false` disables that binding.
Use `base` (an exact crime or #group) on every domain trigger and omit it on standalone actions.
A built-in murder requires its own confirmed kill classification. Multiple rules may select one offense.

Rules run by descending signed integer `priority` (default 0), then lexical ID.
The first matching primary wins. An unmatched domain action keeps its original charge.
A winning suppression or cooling primary stops the charge. A cooling additional rule is skipped.
`additional:true` explicitly requests a distinct extra charge (maximum eight, deduplicated by ID).
`cooldownTicks` is 0–72,000 per actor and rule, default 0. There are normally 20 ticks per second.
Recent operations and cooldowns each retain up to 16,384 entries per server session.
A domain replacement preserves the primary operation ID. Separate additions derive IDs from the rule.
Captured NPC theft and paid ransom keep their audit semantics and never repeat the physical transfer.
Use `/crime rules explain <id>` to read a rule and its priority, then compare eligible rules on that trigger.

| Trigger | Server facts |
|---|---|
| [mcacrime:block_break](examples/orchard-vandalism/data/example/mcacrime/crime_rules/orchard_vandalism.json) | Player, original block, coordinates and main hand at break. Requires a noncancelled change by tick end. |
| `mcacrime:block_place` | Player, event position and placed block still present at tick end. Multi-placement uses the event's primary block. No tool supplied. |
| `mcacrime:item_use` | Server living-item use finish for either hand, player position and event stack. Instant right-clicks without a use finish do not qualify. |
| `mcacrime:harm`, `mcacrime:kill` | Protected victim, attributed player, confirmed combat outcome after legality checks. Main hand at classification may differ from a projectile's launch weapon. |
| [mcacrime:theft](examples/orchard-vandalism/data/example/mcacrime/crime_rules/replace_theft.json) | Classified theft. Confirmed property transfers can supply container position, loaded block, revision-checked denial and owner. Other theft may lack these facts. |
| `mcacrime:lock_tampering` | Classified unauthorized lock action, known owner where supplied, interaction context if available. |
| `mcacrime:contraband` | Search discovery and identified contraband item. |
| `mcacrime:kidnap`, `mcacrime:mugging`, `mcacrime:jailbreak`, `mcacrime:aiding_a_criminal` | Domain operation, actor and available victim. A delayed NPC mugging receipt supplies NPC and player roles, captured position and authority, without guessing live entities or equipment. |
| `mcacrime:extortion` | Paid ransom audit linked to demand UUID. Release and prior capture costs remain independent. |
| [example:orchard_festival](examples/orchard-vandalism/data/example/mcacrime/crime_rules/orchard_festival.json) | Any non-mcacrime namespaced event, acting player and current position. No inferred block, equipment, victim or authority. |

Live domain actions use incident position when supplied, otherwise actor position. They use the
current main hand unless specialized above. Victim and jurisdiction are optional. Ordinary standalone
rules obtain evidence from the normal witness scan. Optional top-level `witnessed:true` or
`false` filters using captured or resolved evidence. It never supplies an identity.

### Conditions

Omit `conditions` for no filter. Each node has one key. Combine with nonempty `all` or `any`
arrays and single-node `not` (maximum depth 8 and 128 nodes). Missing context remains unknown
under negation. Only true matches. Use tags and groups to share selector sets.

| Key | Value |
|---|---|
| `actor`, `victim` | `player`, `npc` (non-player living actor), `guard` or `villager` (MCA) |
| `actorEntity`, `victimEntity` | Entity type ID or #entity_type tag |
| `block`, `item`, `tool` | Exact ID or #tag in the relevant registry. Tool aliases item. |
| `weapon` | Boolean from the server weapon detector for the supplied item |
| `dimension`, `biome` | Exact dimension ID, biome ID or #biome tag for biome |
| `inSettlement` | Boolean vanilla village test at the loaded event position |
| `jurisdiction` | Exact authority, e.g. `minecraft:overworld/42`, only when available |
| `owner`, `permitted` | Boolean for classified theft or lock tampering. Unknown authority never establishes denial. |

### External events

A level-2 source acting as a player can use `/crime submit example:orchard_festival [operationUUID]`.
The [sample function](examples/orchard-vandalism/data/example/functions/festival.mcfunction) starts
a new operation per invocation. For retries reuse the UUID. The API equivalent is
`McaCrimeApi.submitLawEvent(ServerPlayer, ResourceLocation, UUID)` on the server thread.
The event must have a matching rule. Native event impersonation and recursive submission are rejected.
No ticking function is needed. For durable retries use stable event, actor and operation IDs and
retain the primary case. Administrative record commands are a separate privileged path.
