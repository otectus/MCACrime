# Commands Reference

All commands live under the `/crime` root. Commands that mirror gameplay menus (guard service, decrees, evidence, surrender, bail, reports) execute the exact same server-side validation rules as the screens—commands never bypass legal checks unless explicitly tiered for moderators or server admins.

---

## Permission Tiers & Targeting Rules

| Level | Audience | Typical Use |
|---|---|---|
| **0** | All players *(+ console for read-only help/guide/rules)* | Help, Field Guide, checking Karma/Heat, paying fines, guard duty, royal decrees (ruler checked dynamically), evidence cases |
| **2** | Moderators & Command Blocks | Inspecting records, ledgers, facilities, properties, locks, restraints, capital status, setting scripted Heat, `/crime debug ...` |
| **3** | Server Administrators | Setting Karma, pardons/executions, clearing Heat/memories, commissioning/retiring jails, mutating restraints/locks/policies, `/crime validate`, `/crime reload`, `/crime recovery` |

### Optional Entity Targeting (`[target]`)
Commands marked with an optional entity argument (`/crime job assign`, `/crime debug villager`, `/crime debug target`) pick your **crosshair aim target** (`CrimeTargetResolver`) when omitted in-game, or require an explicit `<target>` entity selector when run from a server console or command block. Test what your aim would select without making changes via `/crime debug target`.

---

## Help, Info & World Rules

| Command | Perm | Description |
|---|---|---|
| `/crime` *(bare)* | `0` | Opens the concise command overview (read-only, console-friendly). |
| `/crime help [topic] [page]` | `0` | Prints clickable in-game help topics; unaffected if gameplay fallback commands are disabled. |
| `/crime guide [chapter] [chat [page]]` | `0` | Opens the Field Guide screen for players, or prints live rules and server recipes in chat / console. |
| `/crime status` | `0` | Shows your Karma, Band, Heat, Wanted state, active custody, and remaining sentence. |
| `/crime karma` | `0` | Prints your current Karma score and Reputation Band. |
| `/crime rules status` | `0` | Shows active justice rule values, whether world game rules override config (`mcaCrimeUseWorldRules`), and the world jail provisioning policy. |
| `/crime rules import` | `2` | Copies current values from `mcacrime-common.toml` into per-world game rules and enables `mcaCrimeUseWorldRules`. |
| `/crime rules defaults` | `2` | Resets per-world crime game rules back to shipped mod defaults. |

---

## Player Legal, Crime, Reports & News

*Note: Several player shortcut actions below respect `mugging.allowGameplayCommandFallback` when servers prefer menu-only interactions.*

| Command | Perm | Description |
|---|---|---|
| `/crime payfine` | `0` | Pays off active eligible fines / bail from your balance. |
| `/crime surrender` | `0` | Surrenders peacefully to a nearby guard or lawful detention anchor (reduces Heat/sentence per `[surrender]`). |
| `/crime ransom` | `0` | Demands ransom for a villager currently held captive by you. |
| `/crime payransom [demand]` | `0` | Accepts and pays an open ransom demand for a captive relative (select explicitly if multiple demands exist). |
| `/crime declineransom [demand]` | `0` | Declines an open ransom demand for a captive relative so payment can escalate to the next eligible payer. |
| `/crime mug` | `0` | Initiates an extortion/mug attempt on the targeted villager (respects `mugRequiresWeapon`). |
| `/crime escape` | `0` | Struggles against your next breakable restraint (`head -> arms -> legs`, same rate limit as the Captive Panel). |
| `/crime callhelp` | `0` | Shouts for help to nearby players and eligible responders (muffled at half range while head-taped; rate-limited). |
| `/crime releasecaptive` | `0` | Releases a captive you currently hold. |
| `/crime device load <pos> <subject>` | `0` | Loads a prisoner you are currently leading (by UUID, within `6` blocks) onto the targeted pillory, guillotine, gallows, or bunk. |
| `/crime report` | `0` | Files a crime report with/about the targeted suspect, witness, or guard. |
| `/crime reports` | `0` | Opens the Case Registry screen on the `My Reports` tab (or lists your filed reports if unavailable). |
| `/crime news on \| off \| status` | `0` | Opts in or out of periodic MCA village crime bulletins (`/mca mail`). |
| `/crime news category <reports\|arrests\|escapes\|outcomes> <on\|off>` | `0` | Enables or mutes individual village news categories in your personal subscription. |
| `/crime collectbounty` | `0` | Claims pending bounty payouts owed to you. |

---

## Case Evidence (`/crime evidence`)

| Command | Perm | Description |
|---|---|---|
| `/crime evidence status` | `2` | Shows whether evidence is enabled, total stored attachments/cases, and adapter status (e.g., Exposure). |
| `/crime evidence cases` | `0` | Lists up to `12` cases you have permission to inspect (as victim, on-duty guard of that village, or OP), with short clickable 6-character prefixes. |
| `/crime evidence view <case>` | `0` | Displays all notes and physical/photo attachments on `<case>`. |
| `/crime evidence note <case> <text>` | `0` | Adds an unverified written note to `<case>`. |
| `/crime evidence attach <case>` | `0` | Attaches a description of your currently held item—including verified frame metadata if using **Exposure** (`1.20.1`). |

---

## Player Guard Service (`/crime guard`)

| Command | Perm | Description |
|---|---|---|
| `/crime guard [status]` | `0` | Shows your guard commission, duty status, active task, and pay owed. |
| `/crime guard join` | `0` | Enlists you as a Player Guard in your current village if you meet standing requirements. |
| `/crime guard duty [on \| off]` | `0` | Toggles or sets active patrol duty. |
| `/crime guard leave` | `0` | Resigns your Player Guard commission cleanly. |
| `/crime guard board` | `0` | Lists open guard board tasks (patrol, escort, rescue, recovery, investigation, wanted). |
| `/crime guard accept <task>` | `0` | Accepts an open task by ID from the board. |
| `/crime guard abandon` | `0` | Drops your current guard task. |
| `/crime guard ping` | `0` | Highlights or pings your next active patrol waypoint. |
| `/crime guard reroll` | `0` | Rerolls your patrol route when off cooldown. |
| `/crime guard handover` | `0` | Hands over an arrested suspect or rescued captive to a nearby guard / facility. |
| `/crime guard collect` | `0` | Collects earned guard service emerald/coin pay. |
| `/crime guard list` | `2` | Lists all active player guards across the server. |
| `/crime guard reinstate <player>` | `2` | Reinstates a suspended player guard commission. |
| `/crime guard appoint <player> [village]` | `3` | Directly appoints `<player>` as a guard (for their current village or specific numeric village ID). |
| `/crime guard revoke <player>` | `3` | Revokes `<player>`'s guard commission. |

---

## Royal Decrees (`/crime decree` — MCA Capitals)

Requires **MCA Capitals** (`capitals.enabled` & `capitals.decrees.enabled`). Authority for `issue`, `withdraw`, `pay`, and `list` is verified server-side against Capitals' ruler/village state—**no operator level is required for rulers**.

| Command | Perm | Description |
|---|---|---|
| `/crime decree issue <player> [reason]` | `0` *(ruler)* | Issues a Royal Decree against `<player>` in the village you are standing in (`reason` auto-suggested). |
| `/crime decree withdraw <profile>` | `0` *(ruler)* | Withdraws an active decree issued against `<profile>`. |
| `/crime decree pay` | `0` | Settles your own open decree fine in the current settlement (if `decreeFineAmount > 0`). |
| `/crime decree list` | `0` | Lists decrees naming you—and, if you rule the settlement you stand in, its open decrees. |
| `/crime decree void <profile>` | `3` | Operator override that clears a decree immediately without consulting Capitals. |

---

## Administration, Facilities, Property, Locks, Restraints & Recovery

### Player State & Moderation

| Command | Perm | Description |
|---|---|---|
| `/crime query <player>` | `2` | Prints detailed Karma, Band, Heat, Wanted state, and active jail info for `<player>`. |
| `/crime ledger <player>` | `2` | Prints `<player>`'s recorded criminal ledger history. |
| `/crime warrant <player>` | `2` | Inspects active warrants against `<player>`. |
| `/crime bounty <player>` | `2` | Inspects current bounty valuation and claim status for `<player>`. |
| `/crime duty inspect [village]` | `2` | Inspects guard duty coverage in the current or named village. |
| `/crime duty suggest [village]` | `2` | Suggests shift coverage adjustments for the village. |
| `/crime set heat <player> <value>` | `2` | Sets `<player>`'s Heat directly (`>= 0`). Allowed at level `2` for command-block regions. |
| `/crime set karma <player> <value>` | `3` | Sets `<player>`'s Karma score directly. |
| `/crime clearheat <player>` | `3` | Zeroes `<player>`'s Heat and clears active Wanted pressure. |
| `/crime clear memory <villager> <player>` | `3` | Clears all stored offense memories a specific `<villager>` holds against `<player>`. |
| `/crime jail <player> <ticks>` | `3` | Immediately sentences `<player>` for `<ticks>` ticks using the jail ladder. |
| `/crime release <player>` | `3` | Releases `<player>` from jail with admin recovery cooldown (does not wipe underlying unpaid cases). |
| `/crime repair <player> [inspect]` | `3` | Inspects or fixes desynced restraint, jail, escrow, or custody state for `<player>`. |
| `/crime assignjail <pos> [radius]` | `3` | Assigns a legacy jail anchor centered at `<pos>` (`1–64` radius, defaults to `jailRadiusDefault`). |
| `/crime validate` | `3` | Validates loaded datapacks, tags, config bounds, effective jail policies/settings, settlement/jail slots, pending retries, and integration state. |
| `/crime reload` | `3` | Reloads live crime definitions and integration caches cleanly. |

### Case Management (`/crime cases`)

Administrative lifecycle inspection, non-destructive dismissal (`Resolution.DISMISSED`), resolution, reopening, statistics, and repair. Case identifiers accept full UUIDs, 6+ character UUID prefixes, `<scope>#<num>`, or `#<num>` (resolved in the current village).

| Command | Perm | Description |
|---|---|---|
| `/crime cases list [page <n>]` | `2` | Pages active cases across the server (`10` per page). |
| `/crime cases list all [page <n>]` | `2` | Pages both active and historical/archived cases. |
| `/crime cases list [village] <village> [all] [page <n>]` | `2` | Filters case listing to one unambiguous village/scope key (e.g., village name, `minecraft:overworld/1`, or `wilderness`). |
| `/crime cases inspect <case>` | `2` | Shows jurisdiction, resolution history, attribution tier, enforcement links, audit entries, and per-case repair findings. |
| `/crime cases dismiss <case> [--dry-run] [reason]` | `2` | Dismisses one eligible case immediately (`Resolution.DISMISSED`), preserving history and independent holds on other cases. Supports `--dry-run`. |
| `/crime cases dismiss suspect <entity> [scope=<v>] [--confirm <token>] [reason]` | `3` | Previews (`dry-run`) and, with an actor/scope/selection-bound `--confirm <token>`, dismisses eligible active cases for one suspect. |
| `/crime cases clear <village> [--confirm <token>] [reason]` | `3` | Previews and confirms bulk administrative dismissal of active cases in one jurisdiction while keeping history (`DISMISSED`). |
| `/crime cases clear all [--confirm <token>] [reason]` | `3` | Previews and confirms global bulk dismissal of active cases while preserving audit history and independent non-case holds if any. |
| `/crime cases resolve <case> <resolution> [reason]` | `2` | Transitions a case to an authorized `<resolution>` via `CaseLifecycleService`. |
| `/crime cases reopen <case> [--force] [--confirm <token>] [reason]` | `2` / `3` | Reopens `DISMISSED`/`PARDONED`/`EXPIRED` cases (`2`); reopening `SERVED`/`FINED`/`DECEASED` requires perm `3`, `--force`, and `--confirm <token>`, preserving prior served/paid credits. |
| `/crime cases stats [village]` | `2` | Reports total, active, escaped, dismissed/historical, archived, and pending offline reconciliation counts. |
| `/crime cases repair [diagnose [village]]` | `2` | Read-only structural diagnostics (`missing_metadata`, `orphan_report`, `stale_sentence_link`, `stale_warrant`, `destroyed_jail_hold`, plus manual-review flags). |
| `/crime cases repair apply [category...] [--confirm <token>]` | `3` | Previews and confirms safe automated repairs without force-loading offline chunks or altering ambiguous custody records. |
| `/crime cases purge <case> [--confirm <token>] [reason]` | `3` | Explicitly confirms and permanently deletes one closed/terminal case record and its metadata/reports (requires prior dismissal/resolution). |

### Jobs, Facilities, Property & Civic Service

| Command | Perm | Description |
|---|---|---|
| `/crime job assign thief \| fence [target]` | `3` | Assigns a villager as a Street Thief or Fence (aim target or explicit selector). |
| `/crime job clear [target]` | `3` | Removes criminal job status from a villager and restores prior profession. |
| `/crime job list` | `3` | Lists active Thieves and Fences (`20` shown per page). |
| `/crime mugtest` | `3` | Triggers a diagnostic Thief mugging test against nearby Thief within `32` blocks. |
| `/crime facility list [role]` | `2` | Lists civic facilities (`guardhouse`, `care_room`, `execution_site`, etc.) and statuses. |
| `/crime facility validate` | `2` | Re-validates configured civic facility anchors and checks permanent jails for MCA Blueprint advisories. |
| `/crime facility inspect` | `2` | Inspects the nearest permanent jail's dimensions, style/template, settlement link, slot occupancy, and MCA Blueprint advisories (`mcacrime:bunk` bed check & interior floor-footprint bars). |
| `/crime facility assign <role> [pos]` | `3` | Assigns a civic `<role>` anchor at `<pos>` or aimed block. |
| `/crime facility recognise [pos]` | `3` | Scans a Townstead building at `<pos>` to adopt matching roles automatically. |
| `/crime facility remove <id>` | `3` | Removes a custom civic facility anchor by ID. |
| `/crime facility jails` | `2` | Lists every permanent jail, origin, dimension, village ID, and free cell count. |
| `/crime facility policy [policy]` | `2` / `3` | Reads (`2`) or sets (`3`) the world's `JailProvisioning` policy (`legacy_temporary`, `prefer_permanent`, `permanent_only`). |
| `/crime facility autocommission [on \| off]` | `2` / `3` | Reads (`2`) or toggles (`3`) automatic permanent jail commissioning for settlements (`off` halts queued/new automatic builds cleanly). |
| `/crime facility settlements [all \| pending \| failed \| deferred \| ready]` | `2` | Lists discovered settlements, resolved provider IDs, styles, assigned jails, pending reasons, and next retry times. |
| `/crime facility retry [here \| <target>]` | `3` | Clears backoff and re-queues permanent jail commissioning for the current or named settlement. |
| `/crime facility backfill <preview \| status \| start \| stop>` | `2` / `3` | Previews (`2`), monitors (`2`), starts (`3`), or stops (`3`) opt-in background permanent jail construction across existing pre-0.9.7 villages. |
| `/crime facility commission [name]` | `3` | Auto-builds (or adopts an MCA Blueprint prison as) the permanent jail for your current settlement. |
| `/crime facility register <from> <to> [name]` | `3` | Registers a custom player-built prison bounding box as an official permanent jail. |
| `/crime facility retire <id>` | `3` | Retires a permanent jail from active intake without destroying the physical building. |
| `/crime property list` | `2` | Lists explicitly protected property containers/areas. |
| `/crime property inspect [pos]` | `2` | Inspects ownership, protection rule, and recent loss receipts at `<pos>`. |
| `/crime property protect <rule> [pos]` | `3` | Protects container/block at `<pos>` with `<rule>`. |
| `/crime property release [pos]` | `3` | Removes property protection from `<pos>`. |
| `/crime service list [offender]` | `2` | Lists active civic service contracts (all or for one `<offender>`). |
| `/crime service offer <offender> <task>` | `3` | Offers a civic service sentence contract (`task`) to `<offender>`. |
| `/crime service cancel <contract>` | `3` | Cancels an open civic service contract by ID. |

### Serious NPC Crime, Restraints, Locks, Capital & Recovery

| Command | Perm | Description |
|---|---|---|
| `/crime npccrime status` | `2` | Shows whether Serious NPC Crime is enabled, active episodes, hidden profile count, and geometry status. |
| `/crime npccrime profile <villager> <archetype \| none>` | `3` | Sets or clears a villager's hidden crime propensity archetype. |
| `/crime npccrime stop <episode>` | `3` | Stops an active serious NPC crime episode cleanly. |
| `/crime restraint inspect <target>` | `2` | Inspects all worn restraints, durability, enchantments, holders, and anchors on `<target>`. |
| `/crime restraint apply <target> <definition>` | `3` | Applies a restraint definition (`handcuffs_arms`, `shackles_legs`, `duck_tape_head`, etc.) to `<target>`. |
| `/crime restraint remove <target> <slot>` | `3` | Removes a worn restraint slot (`head`, `arms`, `legs`, `pillory`) without pardon/release side-effects. |
| `/crime anchor set <target> <holder>` | `3` | Tethers/anchors `<target>` to `<holder>` entity. |
| `/crime anchor remove <target>` | `3` | Clears an entity chain anchor on `<target>`. |
| `/crime lock inspect <pos>` | `2` | Inspects lock binding ID, revision, owner, and tampering status at `<pos>`. |
| `/crime lock reset <pos>` | `3` | Strips/resets a stuck lock at `<pos>`. |
| `/crime capital inspect <target>` | `2` | Inspects `<target>`'s capital sentence timer, escort status, and execution eligibility. |
| `/crime capital commute <target>` | `3` | Commutes a capital sentence into standard custodial prison time. |
| `/crime capital pardon <target>` | `3` | Pardons a capital sentence cleanly. |
| `/crime capital execute <target>` | `3` | Executes an active condemned sentence immediately without waiting for a device. |
| `/crime recovery receipts \| escrow \| quarantine \| audit [page]` | `3` | Pages open transaction receipts, property escrow lots, quarantined records, or reconciliation audits. |
| `/crime recovery inspect <receipt>` | `3` | Displays full receipt JSON, linked property/bounty claims, and a fresh one-time `<revision>` token. |
| `/crime recovery resolve <receipt> <revision> delivered \| cancelled \| retry <note>` | `3` | Resolves an open transaction receipt using its fresh revision token and mandatory operator note. |
| `/crime recovery export` | `3` | Exports full financial/property recovery records to disk for inspection. |
| `/crime recovery restraints <target>` | `3` | Safely clears corrupted physical restraint/device state on `<target>` while preserving legal status. |

---

## Operator Diagnostics (`/crime debug`, Permission `2`)

| Subcommand | What It Diagnoses |
|---|---|
| `/crime debug integrations` | Reports MCA: Crime API version, `mcareputation` detection ownership/handshake, `locks`, `mcaquests`, `mcacapitals`, `mcakingdoms`, `townstead`, `numismaticoverhaul`, and `exposure` states. |
| `/crime debug compat` | Reports optional adapter status (`Cuffed`, `Locks Reforged`, `Epic Fight`, inventory/mana/revive bridges). |
| `/crime debug mca` | Reports detected MCA Reborn class bindings and Blueprint prison scanner compatibility. |
| `/crime debug townstead [entity [t] \| village]` | Inspects Townstead bridge state, villager work/need snapshots, or village building/political summary. |
| `/crime debug witness \| threat \| memory [villager]` | Dumps observation, intimidation threat, and victim memory state for the nearest/targeted villager. |
| `/crime debug crimeevents` | Lists active villager reaction state-machine instances. |
| `/crime debug thieves \| thief [villager]` | Inspects village thief roster, cooldowns, mugging state, or a specific Thief. |
| `/crime debug bounty \| jobs \| custody \| guards \| arrest \| restraints \| actions \| weapon \| capital \| capitals` | Prints targeted subsystem diagnostics without modifying state or leaking extra player UUIDs in `/crime debug integrations`. |
| `/crime debug villager [target]` | Inspects full MCA: Crime state on an aimed or selected entity. |
| `/crime debug target [target]` | Explains what `CrimeTargetResolver` would pick from your current crosshair raycast. |
| `/crime debug outbox [dead]` | Lists queued cross-mod integration deliveries (or failed dead letters with `dead`). |
