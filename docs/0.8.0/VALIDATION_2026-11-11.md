# MCA: Crime 0.8.0 comprehensive review — validation record, 2026-11-11 (Forge 1.20.1)

Implementation record for `docs/0.8.0/MCA_Crime_0.8.0_Comprehensive_Review_and_Implementation.md`. The version stays
0.8.0 (`gradle.properties`); nothing was committed or published. The release-time record, `docs/0.8.0/VALIDATION.md`, is
kept as it was. The NeoForge 1.21.1 port has its own record, `docs/0.8.0/VALIDATION_2026-11-11.md` in
`1.21.1 Ports/MCACrime_1.21.1`.

Environment: Minecraft 1.20.1, Java 17.0.20.1. Build: Forge 47.4.10 userdev through
`/home/otectus/Projects/.mcmod-tools/gradlew-quiet.sh <dir> <task> -Dnet.minecraftforge.gradle.check.certs=false`.
Production server: Forge 47.4.23 (`.mcacrime-qa/env/servers/forge-47.4.23`). Companions: MCA Reborn
7.7.1-beta.2+1.20.1, Architectury 9.2.14, GeckoLib 4.8.3; optional Locks Reforged 1.7.3 (Modrinth maven, the pinned
compile baseline), 1.7.5 (`d7ca3b95…`) and 1.8.2 (`0ce88fe2…`), Exposure 1.7.7 (`34fadeb2…`), the last three from local
game instances. Every artifact, log and result file cited here is staged in
`/home/otectus/Projects/.mcacrime-release/review-0.8.0-validation-2026-11-11/` (`SHA256SUMS`, `jars*/`, `logs/`, `runs/`).

## Artifacts

| File | SHA-256 |
|---|---|
| `mcacrime-0.8.0.jar` (final review build: the two final runs) | `425e750dddcd71d4da97edc5c62d91dadb6111f6731f5b7330d6b42eeac5290e` |
| `mcacrime-0.8.0.jar` (the matrix runs; differs from the final build only by the gallows order-window fix in `ExecutionAuthorization` and its `ConfigValidator` report, below) | `edae4faf0920b2d44a3a34b004532901fc9c4031c142d4496bd60f154a1e9efa` |
| `crime-usability-runtime-checks-0.8.0.jar` (harness, final runs: adds the R08 and gallows checks and the upgrade fix) | `bd0e25130207e99a4666a698f7473cb1995818de9a82b4185c873f201021df39` |
| `crime-usability-runtime-checks-0.8.0.jar` (harness, matrix runs) | `8f32ef6065c28a3c9d6421fe159019e64527154f013436c5982b9ef58426a550` |
| `mcacrime-0.8.0-forge-1.20.1.jar` (the published 0.8.0, upgrade phase 0; matches its release `SHA256SUMS`) | `45dd10eac01b8e42684d59f5fcf00f2f6fcc20323beab47748c318652c8ca71f` |

## Build and unit suite

| Command | Result | Log |
|---|---|---|
| `compileJava` | PASS | console |
| `test -PlocksProbeJars=<1.7.5>,<1.8.2>` | PASS: 3023 tests in 393 classes, 0 failures, 26 skipped: the Townstead (12) and Capitals (3) probes, which need a jar this run did not supply, and 11 cases that need a bootstrapped game (`ItemCurrencyInventoryTest` 7, `BundleHoodFamilyTest` 3, `ProfessionRestorationRevisionTest` 1) | `logs/gradle-MCACrime-test-20261111-204005.log`, `logs/forge-test-results/` |
| `build` (`test`, `bootstrapTest`, `checkJarContents`, `verifySiblingApis`, `apiJar`, `verifyApiJar`), final build | PASS; the same 3023 tests, 0 failures | `logs/gradle-MCACrime-build-20261111-210602.log` |
| `LocksPickMixinTargetTest` against 1.7.3 + 1.7.5 + 1.8.2 | PASS 4/4: 1.7.3 close-commit, 1.7.5 and 1.8.2 commit-method, every instrumented method through ASM's verifier | `logs/forge-test-results/TEST-…LocksPickMixinTargetTest.xml` |
| `python3 /home/otectus/Projects/.mcmod-tools/check_mod.py <repo>` | 0 errors, 0 warnings, 36 notes: the loop-registered masks, their `_dyed` targets and the `key_ring_N` targets, as at release | console |
| `python3 /home/otectus/Projects/.mcmod-tools/modmap.py <repo>` | regenerated, 90 registered entries; the text below `AUTO:END` kept, with the review notes added | console |
| `python3 tools/art/generate_device_models.py --check`, `python3 tools/art/generate_review_art.py --check` | PASS, both | console |

New unit tests: `jail/CellExpiryTest` (5), `justice/ExecutionScopeTest` (5), `locks/LockTamperingTableTest` (15),
`evidence/EvidenceStoreTest` (9), `guard/GuardStoreTest` (3), `npccrime/NpcCrimeStoreTest` (5),
`help/GuideCoverageTest` (6), `ReadmeCrimeCountTest` (1), `compat/LocksPickMixinTargetTest` (4); extended
`PacketBoundsTest` (batched snapshots), `MixinConfigTest` (the fourth config, the manifest, the locks package),
`ConfigSweepTest` (NPC-crime validation), `OptionalClassloadTest` (Exposure), `StolenGoodsCustodyTest` (schema 19),
`ExecutionTimingTest` (the gallows' wind-up stretches the order window).

## Production-server harness (`tools/usability`)

`python3 tools/usability/run_runtime.py --forge-server .mcacrime-qa/env/servers/forge-47.4.23 --crime <jar> --harness
<harness> --mca <MCA> --architectury <a> --geckolib <g> --suite full|upgrade --restart --timeout 900 [--extra-mod <jar>]
[--phase1-crime <jar>]`. A dedicated server on a fresh flat world; fixture players are real `ServerPlayer`s whose
packets are recorded. The review adds `ReviewChecks` (both phases), an R08 assertion in the guillotine scenarios, a
gallows scenario, and a schema-19 check in `UpgradeVerify`. Run directories are under `build/usability-runtime/` (copies of the result files in
`runs/`).

| Run | Phase 0 | After restart | Directory |
|---|---|---|---|
| full, no optional mods | 85 PASS, 12 OBSERVED, 0 FAIL | 5 PASS, 0 FAIL | `full-hc8ry37z` |
| full + Locks Reforged 1.7.3 | 85 PASS, 12 OBSERVED, 0 FAIL; pick hook `applied (close-commit (1.7.3))` | 5 PASS, 0 FAIL | `full-tf5drjlp` |
| full + Locks Reforged 1.8.2 | 85 PASS, 12 OBSERVED, 0 FAIL; pick hook `applied (commit-method (1.7.5+))` | 5 PASS, 0 FAIL | `full-t0eca37u` |
| full + Exposure 1.7.7 | 85 PASS, 12 OBSERVED, 0 FAIL; adapter `ready` | 5 PASS, 0 FAIL | `full-ydqs72x6` |
| full, final build and harness (adds the R08 and gallows checks) | 88 PASS, 12 OBSERVED, 0 FAIL | 5 PASS, 0 FAIL | `full-5jiqju7b` |
| upgrade: phase 0 on the published 0.8.0, phase 1 on the final build | 4 PASS (seed) | 7 PASS, 0 FAIL | `upgrade-l31ipt7b` |

OBSERVED lines are the same recorded answers as in the release record (the before/after targeting probe).

The review's runtime checks, each PASS in every full run: the pick hook is applied exactly when Locks Reforged is
installed; the Exposure adapter is ready exactly when Exposure is; a world this build creates prefers permanent jails;
picking somebody else's lock is one `lock_tampering` case per operation, placed at the lock, never repeated, and neither
the owner's own lock nor an unattributable one is charged; an appointed guard's own crime suspends the commission
through the real `CrimeCommittedEvent`, and a suspended guard cannot go on duty; notes and items are claims, a copy and a
split stack are duplicates, the offender and a stranger may not add to a case, `/crime evidence view` answers the victim
and refuses the offender, and attaching changes nothing on the case; the guide's live rules carry the review's switches
within the packet bound; after the restart, the case's attachments came back unchanged and in order.

The guillotine scenarios changed with the review (C2): a player's use of the boards goes through the load operation,
so an empty device says `mcacrime.device.load.nobody`, and closing it on a villager nobody holds first asks for
confirmation (`load.confirm_capture`); the scenarios that need a lawful prisoner now condemn before loading, as an
arrest would. Earlier runs of this session on the pre-refactor jar (`full-4ls20l0b` with 1.7.3; `full-d5ddmrgd` with
1.8.2, interrupted after phase 0) applied the hook as well; they are superseded.

### Upgrade

Final upgrade: phase 0 seeds a world on the published 0.8.0 (keys, a ring, molds, masks, an armour stand, an occupied
pillory under a falling guillotine), phase 1 reopens it on the review build: 7 PASS, 0 FAIL (`upgrade-l31ipt7b`, and
`upgrade-5gzvg6dc` on the matrix build). Keys,
rings and molds keep their bindings and still work the locks, every mask keeps its data, the armour stand keeps its mask,
the old blade falls on nobody with prisoner, custody, sentence and occupancy intact, no execution order survives, and the
schema-19 step leaves the world on `LEGACY_TEMPORARY` with no automatic commissioning, no new store state, and the world
written as schema 19. An earlier attempt (`upgrade-kdwoel2a`) passed every schema-19 assertion (policy decided,
`LEGACY_TEMPORARY`, no automatic commissioning, no permanent jails, guard, NPC-crime or evidence state) and then failed on
the harness's own `CrimeWorldData.save` call, which reobfuscation leaves unresolved through the subclass type; the
harness now calls it through `SavedData`.

## Findings and milestones

| Item | Evidence | Disposition |
|---|---|---|
| R01–R03 restraint pose, overlays, device pose | compiles; `RigAdapter`, `RestraintAnimations`, `RestraintPoseMixin` reviewed against MCA's wear fields | **No rendered evidence**: no client run was made for this record. Owed: a `tools/gameplay` restraint role with screenshots of simultaneous subjects on one renderer. |
| R04–R05 scoped sync, rig refresh | `PacketBoundsTest` (batches, never truncated); the port's GameTest proves the self delta and a tracked-scope snapshot that excludes the viewer | Fixed. No multi-client run. |
| R06 pillory loading | harness guillotine scenarios (nobody, confirm capture, secure at the spot, a second player's click) | Fixed. Chain-led loading of a walking villager is not exercised at runtime. |
| R07 cell expiry | `CellExpiryTest` | Fixed. No TTL runtime run. |
| R08 execution provenance | `ExecutionScopeTest`; harness `the lawful execution charged the executioner with nothing` and `gallows: the drop kills the condemned and charges the hangman with nothing` (`full-5jiqju7b`) | Fixed. |
| R09–R10 lockpick revalidation, statistics | compiles; existing lockpick suites pass | Fixed in code; **no dedicated regression test**. |
| R11 foreign ownership tri-state | compiles; harness runs with Locks Reforged load clean | Fixed in code; **no dedicated regression test**. |
| R12 serious NPC crime | `NpcCrimeStoreTest`, `ConfigSweepTest` | Implemented; **no runtime episode** was run (needs an MCA village with buildings). |
| R13 documentation drift | `ReadmeCrimeCountTest`, README, DATAPACK (16 crimes, 9 incidents, 8 profiles), corrected comments | Fixed. |
| M2 field guide | `GuideCoverageTest`; harness live rules | Implemented; no screenshot of the screen. |
| M3 permanent jails | upgrade keeps legacy; new world prefers permanent | Commissioning, reservations and rehoming are **not exercised at runtime**. |
| M4 lock tampering, pick hook | `LockTamperingTableTest`, `LocksPickMixinTargetTest`; harness tampering and hook rows | Implemented. A real Locks Reforged pick (pins to unlock) was not driven at runtime. |
| M5/M6 NPC crime | as R12 | as R12 |
| M7 guard service | `GuardStoreTest`; harness appoint, duty, badge, misconduct | Board, tasks, handover and rewards are not exercised at runtime. |
| M8 devices | guillotine and gallows via the harness (`full-5jiqju7b`: built from the item as three parts, the post loads a lawful prisoner, the crossbeam winds up, the drop kills the condemned) | The cord snare and unlawful use are **not exercised at runtime**. |
| M9 evidence | `EvidenceStoreTest`; harness claims, permissions, restart | Exposure verified to register (`ready`); no real camera capture (needs a client). The Evidence mod has no adapter: no build was available to verify. |

## Deviations and limits

- **Fixed during validation: the gallows' order could lapse mid-wind-up.** An execution order's lifetime was stretched to
  cover the guillotine's blade fall but not the gallows' wind-up, so with `executionDelayTicks` no longer than
  `gallowsWindupTicks` plus 3 (both legal), every gallows order expired before the drop and the act was void. The new
  gallows scenario found it (`full-y9d1m8p_`: `mcacrime.device.guillotine.order_void`, under the 40-tick window the guard
  scenario sets). `ExecutionAuthorization.windowTicks()` now covers the longer of the two device acts, `/crime validate`
  reports the stretch for the gallows too (`ExecutionTimingTest`), and `full-5jiqju7b` passes under the same window.
- Locks Reforged class loading: the NeoForge port's test runner refused the pick hook plugin's nested types
  (`IllegalClassLoadError`: Mixin loads no class of a declared mixin package but the plugin). Both trees now keep those
  types in `locks/LocksPickInstrumentation`. On Forge the earlier layout had loaded in production (above), so here the
  change is hardening.
- The translations `es_es` and `zh_cn` (untracked here, not part of this work) lack all 665 keys added since the release;
  English is complete (`en_us`: 1969 keys).
- The MCA probe fleet is unchanged (the family-wide list in `gradle.properties`); adding newer MCA builds is family work.
- Rendering, survival onboarding and two-client flows were not run (see the table); the spec's performance budget was
  not measured.
