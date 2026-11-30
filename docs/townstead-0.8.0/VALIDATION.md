# Townstead 0.8.0 compatibility: validation record (Forge 1.20.1)

Local verification of the Townstead 0.8.0 compatibility work on branch `main`, run on 2026-11-01. Unreleased:
no version has been chosen, so the jar is still named `0.8.0`. Each row says whether it is a passed assertion, an
observed behaviour, a skipped test, or a dependency that is unavailable. The NeoForge record is in the port's tree
(`docs/townstead-0.8.0/VALIDATION.md` on `neoforge/1.21.1`).

## Artifacts

| Artifact | SHA-256 / SHA-1 | Source |
|---|---|---|
| MCA: Crime jar | `16a28c9f893c72719eace8cc0c025de459d012d4c3ddfd43164b3e8f74fc6c80` | `build/libs/mcacrime-0.8.0.jar` (this tree) |
| Townstead runtime harness | `9637579815b9778908bd3cab958f9c447dba5cfe6de63025fe16ff957019ef66` | `build/libs/townstead-runtime-checks-0.8.0.jar`, reobfuscated |
| Townstead 0.8.0 (Forge) | SHA-1 `b64727e8076259a697187662963c54e39dc5827d` | Published `townstead-0.8.0-1.20.1.jar`; matches Modrinth |
| MCA 7.7.1-beta.5+1.20.1 | SHA-1 `66955aac690c91f090a54f47d56359aea7cbaace` | The exact MCA the Townstead 0.8.0 jar requires (its `mods.toml` and its Modrinth dependency) |
| Townstead 0.7.6 (Forge) | SHA-1 `8f003207bdcee8d53eab6aa1ea00720e01deaff0` | Published; matches Modrinth. Paired with MCA 7.6.26, Architectury 9.2.14, Patchouli 1.20.1-85 |
| MCA: Reputation 0.6.1 (Forge) | SHA-1 `70c3359bf9dcf17e4695108f0c026bc46f6c1252` | Built locally in `MCAReputation/build/libs`; the API version this tree's sibling jar is pinned to |
| Townstead source | `c0c1634c498c0cba192bd1391d1141880c8223fb` | The reviewed `0.8.0` tag |
| Forge server | `forge-47.4.23` | `.mcacrime-qa/env/servers/forge-47.4.23` |

## Build and unit tests (passed assertions)

| Command (through `gradlew-quiet.sh`) | Result |
|---|---|
| `compileJava` | PASS |
| `build` | PASS: `test` 2,965 tests, 26 skipped, 0 failed; `bootstrapTest` 17 tests, 0 skipped, 0 failed; `checkJarContents` clean; `verifyApiJar` 214 classes |

Of the 26 skips, 15 are the jar-dependent probes (Townstead binding 2, v1 binding 4, mixin targets 6, Capitals 3),
which the ordinary `test` run skips by design and `townsteadProbeTest` runs below. The other 11 are pre-existing tests
this work did not touch, which skip by assumption without a bootstrapped game in the shared JVM
(`ItemCurrencyInventoryTest` 7, `BundleHoodFamilyTest` 3, `ProfessionRestorationRevisionTest` 1). New tests:
`TownsteadV1AdapterTest` (10, in the bootstrapped JVM: negotiation, revision gating, unknown generation, missing
implementation, malformed surface, a missing member disabling exactly its capability, exact overload selection,
subscription lifecycle with no duplication across a reopen, political subscriptions gated, scaled-needs mapping),
`TownsteadPropsTest` (3, bootstrapped), `TownsteadChronicleRoutingTest` (5), `TownsteadChroniclesProtocolTest` (7,
including that backing off after a claim keeps the claim through a save), `CombatExemptionsTest` (6),
`TownsteadFacilitySignatureTest` (7), `CustodyCarePolicyScaledTest` (6), `TownsteadWorkToolLayoutTest` (4),
`TownsteadDialogueStateTest` (3).

## Jar probes (passed assertions)

`townsteadProbeTest -Ptownstead080Jar=<0.8.0> -Ptownstead076Jar=<0.7.6> -PrequireTownsteadProbe=true`:
PASS, **17 tests, 0 skipped, 0 failed**.

| Pair | Result |
|---|---|
| 0.8.0 + MCA 7.7.1-beta.5 | v1: 169 members bound by exact descriptor, 17 capabilities; generation 1, revision 2 read from the implementation's bytecode; the `village`/`faction` overloads verified. Internals: `prop_detection`, `consumable_selection` bound. Legacy manifest: 14 capabilities, root `forge.net.conczin.mca`. Mixin targets: guard rest, reaction lock, storage policy and the dialogue screen verified; `WorkToolProvenanceMixin` refused by structure (`tick` copies 0, `forget` absent) and `HandProps` present |
| 0.7.6 + MCA 7.6.26 | No v1 API (clean absence). Legacy manifest: 14 capabilities, root `forge.net.mca`. Work-tool legacy layout verified (`tick` copies `m_41777_` twice, `restore`, `forget`) |

`townsteadProbeTest -PrequireTownsteadProbe=true` with no jar: FAILED as intended ("requireTownsteadProbe is set, but
no Townstead jar was supplied").

MCA binding against the MCA build Townstead 0.8.0 requires, which is not in the family probe fleet:
`test -PmcaProbeVersions=<fleet>,7.7.1-beta.5+1.20.1 --tests McaBindingProbeTest --tests McaPrisonDefinitionProbeTest
--tests McaJusticeTargetTest`: PASS, 5 tests, 0 skipped, 0 failed; all seven MCA jars bind
(`7.7.1-beta.5 -> forge.net.conczin.mca`), and beta.5's prison definition reads
`{"#mca:iron_bars":8,"#mca:iron_doors":1,"#minecraft:beds":1}`.

The probes ran on the build before the last two fixes (Chronicle delivery: the deed gap-fill's reachability and the
claim surviving its back-off). Neither fix touches the binding, internals or mixin-plugin code the probes exercise, so
they were not repeated; every row below ran on the final jars above.

## Production dedicated server (`tools/townstead/run_runtime.py`)

Production jars on a Forge 47.4.23 dedicated server, one fresh world each. Directories are under
`build/townstead-runtime/`.

| Scenario | Result | Directory |
|---|---|---|
| Townstead 0.8.0 + MCA 7.7.1-beta.5 | **35 PASS, 0 FAIL** | `rc080-1lveqc1a` |
| Townstead 0.8.0 + MCA 7.7.1-beta.5 + MCA: Reputation 0.6.1, `integrations.enableReputation=false` | **36 PASS, 0 FAIL** | `rcrep080-zobukvsk` |
| Townstead 0.7.6 + MCA 7.6.26 (legacy path) | **27 PASS, 0 FAIL** | `rc076-2rb193_4` |
| Townstead absent (MCA 7.7.1-beta.5) | **4 PASS, 0 FAIL** | `rcabsent-gw5svv8d` |
| Townstead 0.8.0 installed, `townstead.enabled=false` | **4 PASS, 0 FAIL** | `rcdisabled080-3ys511o4` |

Assertions on 0.8.0 include: v1 negotiated at generation 1 revision ≥ 2; v1 is the source of every capability it can
answer, stage flags stay internal, the recovery gate legacy, prop detection internal; the legacy overlay revision is
never produced; event subscriptions include the building events, none unavailable, unchanged across
`TownsteadBridge.reload()`; world systems read; needs scaled with an energy reading; a prisoner whose thirst is not
simulated stays `WELL`; town-range queries invent no village; reaction locks readable through v1; Townstead's own
Crime bridge detected; the work-tool ticker shows a hoe **prop**, the displaced sword and the real hoe each exist
once in the inventory, the legacy stash is not replayed, a search cannot see the prop, and it is not a drawn weapon;
the legacy work-tool mixin is not applied and its structural refusal is recorded; **one of MCA: Crime's own Chronicle
entries end to end**: a custody-care entry for a spawned villager is queued, the first pass claims it, a second pass
before any save does not call Townstead, the claim is in the stored operation, a real data-storage save makes it
durable, the next pass emits, a receipt is written, Townstead's counter for the key rises by exactly one, the entry is
among Townstead's recent chronicle events, and the same consequence cannot be queued again; plus every pre-existing
check (identity, needs, schedule, stage, calendar, cache invalidation, collapse, guard rest, reaction locks, storage
protection in both dimensions, custody feeding consuming exactly one bread, custody recovery preserving the sentence
through save and load, the kill switch and rebind).

With MCA: Reputation installed and MCA: Crime's delivery to it switched off, it also asserts the player-deed gap: with
`chronicleConsequences` off MCA: Crime does not publish deeds; with it on the routing names MCA: Crime, a public,
witnessed, unmasked theft passed through `CrimeIntegrationHooks.onCommitted` queues a `mcacrime:deed` entry, a masked
one queues nothing, and no MCA: Reputation incident is queued. The offender is not online, so that entry is queued,
not emitted.

Observed behaviour on 0.8.0 (recorded, not asserted):

- Adapter `v1 r2 + legacy facade + internals`, 22 capabilities; Crime's log: "Townstead 0.8.0+1.20.1 detected through
  the v1 r2 + legacy facade + internals adapter; all 22 capabilities it can provide bound (MCA root
  forge.net.conczin.mca)".
- World systems: all twenty on, including `chronicles`, `reactions` and `work`.
- Needs in the test world: thirst off, temperature off (no thermal provider), hunger 80/100, energy 20/20.
- **Townstead's capture amnesty is merged into Crime's gate** (`capture amnesty merged=true`) even with no
  Vampirism installed; Townstead logged `[Otectus] chronicle bridge active (reputation=false, crime=true)`, and
  `reputation=true, crime=true` in the Reputation scenario.
- Townstead logged `Loaded 74 chronicle event templates`: its own 70 plus MCA: Crime's four, with no parse failure.
- The emitted entry: `chronicle entry 1 (mcacrime:custody_care), counter 0 -> 1`.
- Chronicle routing with Reputation absent and `chronicleConsequences` off: player and NPC deeds and every report,
  custody, fine and warrant consequence to Townstead's bridge; restitution, civic service and custody care to none.
  In the Reputation scenario the player deed reads `GAP` with the switch off and MCA: Crime with it on.
- Guard-rest fixture: 0.8.0 leaves a guard alone while MCA's REST package is active, so the fixture forces the REST
  activity inactive to reach the erasure path (`REST active before=true, after=false`), which is what an escort at
  night looks like.
- Seven `RuntimeDistCleaner` errors ("net/minecraft/client/Minecraft for invalid dist DEDICATED_SERVER") at mod
  loading, while MCA: Crime's event subscribers load, and only when Townstead is installed. They predate this work:
  the released 0.8.0 jar (SHA-256 `45dd10ea…`, from the release copy) shows the same seven beside Townstead 0.8.0
  (`released080control-f8q9r1u4`), the count is unchanged with the integration disabled, and MCA: Crime 0.7.7 showed
  six beside Townstead 0.7.6 in the October QA runs. The servers start and every check passes; the cause was not
  investigated in this pass.

## Not run, and why

- **Townstead 0.8.0 on NeoForge 1.21.1**: no jar has been published and none can be rebuilt faithfully (its build
  pins a private MCA snapshot). See the port's record for what was verified instead.
- **A client session, a multiplayer client, and the dialogue bridge at runtime**: the harness is a dedicated server;
  the dialogue lifecycle (HUD restore, mark expiry) is covered by unit tests only.
- **Emitting a player deed, restitution or civic-service story live**: a deed's actor must be an online player, which
  a dedicated server with no client cannot provide, so the deed gap is verified up to the queue. Restitution and
  civic service need a property-law loss and a completed service contract; their templates loaded and their routing
  is unit-tested, and the emission path they share was exercised by the custody-care entry.
- **Vampirism captures**: Vampirism is not installed here, so the amnesty was observed merged but never triggered.
- **Thirst and climate providers, datapack consumables, special diets, Curios**: none of those mods or packs is on
  this machine; their logic is unit-tested.
- **Work-interruption, storage-receipt, building-lifecycle, persistence-across-Townstead-removal and performance
  scenarios** from the specification's acceptance table: the upstream contracts they test do not exist, or the
  fixtures (a large settlement, a save reopened without Townstead) were not built in this pass.
- **GameTests**: this tree has none.
