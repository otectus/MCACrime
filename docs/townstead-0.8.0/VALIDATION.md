# Townstead 0.8.0 compatibility: validation record (NeoForge 1.21.1)

Local verification of the Townstead 0.8.0 compatibility work on branch `neoforge/1.21.1`, run on 2026-11-01.
Unreleased: no version has been chosen, so the jar is still named `0.8.0`. Each row says whether it is a passed
assertion, an observed behaviour, a skipped test, or a dependency that is unavailable. The Forge record, including
the runtime runs against the real Townstead 0.8.0 jar, is in the Forge tree (`docs/townstead-0.8.0/VALIDATION.md`
on `main`).

## The one gap that shapes this record

**No Townstead 0.8.0 jar exists for NeoForge 1.21.1.** Modrinth and CurseForge list 0.8.0 for Forge 1.20.1 only, the
GitHub release has no assets, and Townstead's NeoForge build compiles against a private MCA snapshot
(`libs/mca-neoforge-1.21.1-20261024-SNAPSHOT.jar`) that is not distributed, so it cannot be rebuilt faithfully.
Renaming a different MCA jar to that filename would make the build lie about what it was compiled against, so it was
not done. What was verified instead:

- Townstead's `api.v1` package carries no platform conditionals, so it was compiled on its own from the reviewed source
  (`c0c1634c`) with JDK 21 against NeoForge 21.1.248's Minecraft, into
  `~/.cache/mcac-townstead/v1-api-source-build-neoforge/townstead-0.8.0-api-v1-SOURCE-BUILD-neoforge-1.21.1.jar`
  (145 classes, provenance file beside it). That is **not a delivered artifact**; it proves the v1 manifest's exact
  descriptors against 1.21.1's types, and nothing about Townstead's implementation.
- The v1 adapter is unit-tested against a generated v1 surface (`FakeTownsteadV1`), which runs identically here.
- The legacy path is verified against the published Townstead 0.7.6 NeoForge jar, by probe and on a production server.

## Artifacts

| Artifact | SHA-256 / SHA-1 | Source |
|---|---|---|
| MCA: Crime jar | `1509172759a73387c5e545ee7c0ed1d8c0f133cac5f0b65e0bcda5e61693e4ab` | `build/libs/mcacrime-0.8.0.jar` (this tree) |
| Townstead runtime harness | `959356afe5c3f9933b3a5de6e1f4270f56cb9e50cb0c54169ee39ab04a5fc78a` | `build/libs/townstead-runtime-checks-0.8.0.jar` |
| Townstead 0.7.6 (NeoForge) | SHA-1 `83f78e2f209ef0ad298ef726f55b5947f2a97a61` | Published; downloaded from Modrinth and checked against its hash. Requires MCA `[7.7.0,)` and Patchouli |
| MCA 7.7.36-beta.3+1.21.1 | from the Conczin Maven (Gradle cache) | This project's runtime MCA, within 0.7.6's range |
| Patchouli 1.21.1-93-NEOFORGE | SHA-1 `5413bb9b8fc35ebe46b06b48bf9afafbd8471140` | Downloaded from Modrinth, checked against its hash |
| GeckoLib 4.8.3 (NeoForge 1.21.1) | from the Gradle cache | MCA: Crime's mandatory dependency |
| Locks Reforged 1.7.5 (NeoForge 1.21.1) | built locally | `Locks_Reforged_1.21.1/build/libs/locks_reforged-neoforge-1.21.1-1.7.5.jar`, the GameTests' runtime Locks |
| NeoForge server | `21.1.250` | `.mcacrime-qa/env/servers/neoforge-21.1.250`, run with JDK 21 |

## Build, unit tests and GameTests (passed assertions)

| Command (through `gradlew-quiet.sh`) | Result |
|---|---|
| `compileJava` | PASS |
| `build` | PASS: `test` 3,064 tests, 16 skipped, 0 failed; `checkJarContents` 2,222 entries, nothing shaded, all classes Java 21; `verifyApiJar` 212 classes |
| `runGameTestServer -PlocksRuntimeJar=<Locks Reforged 1.7.5>` | PASS: "All 126 required tests passed" |

Of the 16 skips, 15 are the jar-dependent probes (Townstead binding 2, v1 binding 4, mixin targets 6, Capitals 3),
which the ordinary `test` run skips by design and `townsteadProbeTest` runs below; the 16th is the pre-existing
`LegacyFixturePresenceTest`, `@Disabled` until its fixture is captured. The new tests are the same as the
Forge tree's (`TownsteadV1AdapterTest` 10, `TownsteadFacilitySignatureTest` 7, `TownsteadChroniclesProtocolTest` 7,
`CombatExemptionsTest` 6, `CustodyCarePolicyScaledTest` 6, `TownsteadChronicleRoutingTest` 5,
`TownsteadWorkToolLayoutTest` 4, `TownsteadDialogueStateTest` 3), plus a 1.21.1 `TownsteadPropsTest` (3) for the
custom-data prop mark. NeoForge's JUnit runner boots the game, so the adapter tests need no separate JVM here.

## Jar probes (passed assertions)

`townsteadProbeTest -Ptownstead076Jar=<0.7.6> -PtownsteadJar=<source-built api.v1 jar>
-PtownsteadMca=7.7.36-beta.3+1.21.1 -PrequireTownsteadProbe=true`: PASS, **17 tests, 0 skipped, 0 failed**.

| Pair | Result |
|---|---|
| Published 0.7.6 + MCA 7.7.36-beta.3 | No v1 API (clean absence); the prop and consumable internals bind nothing (props did not exist). Legacy manifest: 14 capabilities, root `net.conczin.mca`. Mixin targets present; work-tool legacy layout verified (`tick` calls `ItemStack.copy` twice, `restore` and `forget` present) |
| Source-built `api.v1` + MCA 7.7.36-beta.3 | v1: **169 members bound by exact descriptor**, 17 capabilities, the `village`/`faction` overloads verified. Generation/revision, the internals and the legacy facade are skipped with a printed reason, and the mixin-target tests take whole jars only: an API-only build carries none of them |

The probes ran on the build before the last two fixes (Chronicle delivery: the deed gap-fill's reachability and the
claim surviving its back-off). Neither fix touches the binding, internals or mixin-plugin code the probes exercise, so
they were not repeated; every other row ran on the final jars above.

## Production dedicated server (`tools/townstead/run_runtime.py`)

Production jars on a NeoForge 21.1.250 dedicated server with JDK 21, one fresh world each. Directories are under
`build/townstead-runtime/`.

| Scenario | Result | Directory |
|---|---|---|
| Townstead 0.7.6 + MCA 7.7.36-beta.3 + Patchouli (legacy path) | **27 PASS, 0 FAIL** | `neorc076-0eawjflf` |
| Townstead absent | **4 PASS, 0 FAIL** | `neorcabsent-1dpxq75b` |
| Townstead 0.7.6 installed, `townstead.enabled=false` | **4 PASS, 0 FAIL** | `neorcdisabled076-0b31nn2e` |

The 0.7.6 run observed adapter `legacy facade + internals` (here "internals" are the legacy manifest's own internal
reads, such as spirit, stage capabilities and reaction dispatch, not the 0.8.0 prop internals), API "absent — this
Townstead predates the v1 API", 14 capabilities, and applied all four common mixins including the legacy work-tool
one, whose display, stash-restore and forget checks passed.

## Not run, and why

- **Every runtime scenario against Townstead 0.8.0** (v1 negotiation live, subscriptions, the prop model, Townstead's
  capture amnesty, Chronicle routing and emission, the deed gap with MCA: Reputation, scaled needs): no NeoForge 0.8.0
  jar exists. The harness carries those checks, the same as the Forge harness that passed them against the Forge
  0.8.0 jar, and runs them by itself against a NeoForge Townstead with the v1 API once one is published.
- **A client session, a multiplayer client, and the dialogue bridge at runtime**: dedicated server only; the dialogue
  lifecycle is unit-tested.
- **Vampirism captures, thirst and climate providers, datapack consumables, special diets, Curios**: those mods and
  packs are not on this machine; the logic is unit-tested.
- **Work-interruption, storage-receipt, building-lifecycle, persistence-across-Townstead-removal and performance
  scenarios**: the upstream contracts do not exist, or the fixtures were not built in this pass.
