# Choosing the law in 1.0.1

Run `/crime capital show` first. Check the effective settings, source, validity, warnings and revision.
Single-player owners can edit `config/mcacrime-common.toml` in the instance with the game closed.
On dedicated servers edit the server's copy. Back it up first. Edit the existing
`[sentencing.capitalPunishment]` table once. The server owns every decision.

## Five minutes to a playable law

1. Copy [orchard-vandalism](examples/orchard-vandalism/) from your loader's branch directly into
   `<world>/datapacks/`. Check that `orchard-vandalism/pack.mcmeta` sits beside `data/`.
   Use pack format 15 on Forge 1.20.1 and 48 on NeoForge 1.21.1.
2. Run `/reload` and `/datapack list enabled`. If necessary run
   `/datapack enable "file/orchard-vandalism"`. Run `/crime validate`,
   `/crime types show example:orchard_vandalism` and
   `/crime rules explain example:orchard_vandalism`.
3. Find an occupied Overworld village. Stay next to a villager's claimed bed or workstation.
   Place oak leaves, wait a second and break them in survival in full view of a nearby villager.
   The rule calls the server's `ServerLevel.isVillage(BlockPos)` on the block position. This uses
   vanilla village POI proximity. MCA borders, claims, property ownership and the player who
   placed the leaves have no bearing. Birch leaves work too. Try stone at the same spot and oak
   leaves far outside the village as negative controls. Wait 20 ticks between trials.
4. With neutral modifiers a witnessed violation costs 12 Karma and adds 18 Heat. Without a
   witness, the world can withhold Heat or add 12. The unwitnessed Karma factor still applies.
   A mask can delay identification. Check `/crime status`. This offense starts noncapital.
5. As an operator running as a player, try `/function example:festival`. It submits
   `example:orchard_festival`, which charges `example:festival_disruption`. The pack also replaces
   the theft charge on a confirmed unauthorized village barrel transfer with orchard vandalism.
   The latter requires the property system to establish a denial. An unowned barrel is insufficient.
   To require a known non-owner, add `{"owner":false}` to the theft rule's `all` array.
   Breaking a block has no trusted ownership context.

The [field reference](RULES.md) links to the shipped JSON. Removing this optional pack removes
its active rules. IDs in old records survive. Restore the same IDs to restore their definitions.

## Owner presets

Use **one** snippet under the existing table. Keep `requiresExecutionDevice = true` and
`npcOffendersEligible = false` for normal play. Reset the five world values below to 0 when
testing COMMON settings. `guardKillingIsCapital` is migration input only.

### Murder only (fresh install)

```toml
enabled = true
crimeWhitelist = ["mcacrime:kill_villager", "mcacrime:kill_guard", "mcacrime:mugging_murder", "mcacrime:murder_player"]
crimeBlacklist = []
heatEnabled = false
heatThreshold = 500
heatMode = "OR"
heatBasis = "SENTENCING"
```

These are exact unlawful charges. Player murder still needs PvP law. A lawful killing, a
revived victim or an ordinary monster kill cannot qualify from the death event alone.

### Guard only

```toml
enabled = true
crimeWhitelist = ["mcacrime:kill_guard"]
crimeBlacklist = []
heatEnabled = false
```

### Murder plus orchard vandalism

```toml
enabled = true
crimeWhitelist = ["mcacrime:kill_villager", "mcacrime:kill_guard", "mcacrime:mugging_murder", "mcacrime:murder_player", "example:orchard_vandalism"]
crimeBlacklist = []
heatEnabled = false
```

### All registered offenses except the orchard group

```toml
enabled = true
crimeWhitelist = ["*"]
crimeBlacklist = ["#example:orchard_offenses"]
heatEnabled = false
```

### Heat alone

```toml
enabled = true
crimeWhitelist = []
crimeBlacklist = []
heatEnabled = true
heatThreshold = 500
heatMode = "HEAT_ONLY"
heatBasis = "SENTENCING"
```

### Murder and minimum Heat

```toml
enabled = true
crimeWhitelist = ["mcacrime:kill_villager", "mcacrime:kill_guard", "mcacrime:mugging_murder", "mcacrime:murder_player"]
crimeBlacklist = []
heatEnabled = true
heatThreshold = 500
heatMode = "AND"
heatBasis = "SENTENCING"
```

### Disable capital punishment

```toml
enabled = false
heatEnabled = false
```

## Why a sentence qualifies

The server evaluates the prisoner's actionable assessed charges at first lawful intake.
Already bound cases keep their decision through reload, recapture and restart. Open unbound
cases use current law on their next intake. A deadline, decree, Heat change or arrest alone
does not confer authority to use a device. Independent mandatory custody and settlement
restrictions still apply. Both payment paths check current eligibility before spending.

* A blacklist entry excludes that case from both routes. An empty whitelist matches nothing.
  Only an entire `*` matches everything. A missing whitelist entry is inactive. A missing
  blacklist entry, broken policy or unavailable initial table withholds new capital decisions.
* Heat starts off. The inclusive threshold must be 1 through `heatMax` (normally 1,000,000).
  Changing 500 alone never turns Heat on. With Heat on, OR accepts either route, AND needs
  both and HEAT_ONLY ignores the whitelist. At least one eligible case must remain.
  NPCs have no Heat, even when opted in.
* Heat is aggregate. Removing `mcacrime:murder_player` from the whitelist still permits that
  case under OR at 500 Heat. Blacklisting it excludes that case entirely. At 501 Heat an
  additional unblocked theft can still qualify through Heat. Historical Heat is never
  apportioned between charges.
* SENTENCING uses exactly the value used to calculate the term. With default surrender settings,
  520 minus 30 is capped below the jailable threshold of 80, giving 79. PRE_SURRENDER uses 520.
  Try `/crime capital surrender mcacrime:theft 520` with Heat enabled under OR.
* Disabling the master stops lawful execution, including pending orders. Review condemned
  prisoners before reenabling it. Use `/crime capital inspect <target>` (level 2),
  `/crime capital commute <target>` to retain the ordinary term or
  `/crime capital pardon <target>` for clemency (level 3). A device, live authorization,
  custody and all ordinary safeguards still apply to guard execution. The privileged
  administrative execute command remains separate.

## Commands and world precedence

Anyone can use `/crime types list [page]`, `/crime types show <id>` and `/crime capital show`.
Level 2 can explain a rule, submit a custom event or run synthetic previews such as
`/crime capital test mcacrime:theft,mcacrime:kill_guard 501`. No private records are read.
Level 3 can edit the persistent COMMON lists with suggestions. Each list supports
`add <selector>`, `remove <selector>`, `clear` and `reset`. Reset restores that list's shipped default.

```mcfunction
crime capital whitelist add example:orchard_vandalism
crime capital whitelist remove mcacrime:murder_player
crime capital blacklist add #example:orchard_offenses
crime capital blacklist remove #example:orchard_offenses
crime capital whitelist reset
crime capital blacklist reset
```

With `/gamerule mcaCrimeUseWorldRules true`, each of these world rules inherits COMMON at 0.
The master in COMMON always wins when disabled. Use `/gamerule <name> 0` to reset a value.

| World rule | Nonzero values |
|---|---|
| mcaCrimeCapital | 1 disables |
| mcaCrimeCapitalHeat | 1 off, 2 on |
| mcaCrimeCapitalThreshold | 1 to 1,000,000,000 subject to heatMax |
| mcaCrimeCapitalMode | 1 OR, 2 AND, 3 HEAT_ONLY |
| mcaCrimeCapitalBasis | 1 SENTENCING, 2 PRE_SURRENDER |

## Upgrading and troubleshooting

Before config correction, the migration recognizes a legacy guard toggle without new lists.
False becomes an empty whitelist. True expands to the four murder IDs and logs the change.
The existing master is preserved. New lists, even empty, take precedence. Leave `lawVersion = 1`
in place. Migration changes no historical fines, credits or custody. An old sentence without
an explicit decision cannot become capital on recovery.

Command edits and world settings take effect live. The loader watches COMMON. Confirm edits
with `/crime capital show` and restart if the loader missed a file edit. Use `/crime reload`
(level 3) for datapacks. A malformed law keeps the last valid table in that server session.
The table is rebuilt on restart. Strict JSON validation can fail resource loading entirely.
Check the server log and `/crime validate` for the pack and file. Correct the offending field
or restore missing dependencies and reload. After intentionally removing a pack, remove any
obsolete denial selectors only after reviewing the consequences.
