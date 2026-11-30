# MCA: Crime 0.8.0 comprehensive review — validation record, 2026-11-11 (NeoForge 1.21.1 port)

The port of the Forge 1.20.1 review implementation (`MCACrime/docs/0.8.0/MCA_Crime_0.8.0_Comprehensive_Review_and_Implementation.md`;
Forge record: `MCACrime/docs/0.8.0/VALIDATION_2026-11-11.md`). The version stays 0.8.0; nothing was committed or
published. The release-time record, `docs/0.8.0/VALIDATION.md`, is kept as it was. Files, logs and result copies are
staged in `/home/otectus/Projects/.mcacrime-release/review-0.8.0-validation-2026-11-11/` (`neoforge/`, `logs/`, `runs/`).
The working tree before the port is archived as `.mcacrime-release/port-backup-2026-11-11/port-worktree-before-review-port.tgz`.

Environment: Minecraft 1.21.1. Build and GameTests: NeoForge 21.1.248 under ModDevGradle, through
`/home/otectus/Projects/.mcmod-tools/gradlew-quiet.sh "<port dir>" <task>`. Production server for the upgrade run:
NeoForge 21.1.250 (`.mcacrime-qa/env/servers/neoforge-21.1.250`) on Java 21.0.12.1. Companions: MCA Reborn
7.7.36-beta.3+1.21.1, GeckoLib 4.8.3; Locks Reforged for NeoForge 1.21.1 1.7.5, 1.8.0, 1.8.1 and 1.8.2 (the sibling
checkout's built jars, `../Locks_Reforged_1.21.1/build/libs`).

## How the port was made

Each Forge file the review modified was merged into the port three ways (`git merge-file`: the port's file, the Forge
0.8.0 release file, the Forge review file), so the port's platform adaptations stay and the review's changes are laid
over them; of the 85 files (84 Java sources and `sounds.json`), 64 merged cleanly and 21 had conflicts, resolved by hand,
as were those in README, CONFIG and DATAPACK. The 68 new Java files were copied and adapted;
the new resources were translated to the 1.21.1 layout (`recipe/`, `advancement/`, `loot_table/`, `tags/block/`, recipe
results as `id`, item predicates as strings); 661 English strings were added (`en_us`: 1969 keys). Platform adaptations:

- Payloads: `OpenGuideS2CPacket` (new), the batched `PhysicalStateS2CPacket`, the generation-aware removal and the
  widened `ServerRulesS2CPacket` as `CustomPacketPayload`s with stream codecs, routed through `CrimeClientPayloadRouter`.
- Blocks: the gallows and cord snare implement `codec()`, `useWithoutItem` / `useItemOn` and the registry-aware block
  entity persistence; the snare's payload is saved with `ItemStack.save(registries)`.
- Item data: the guard badge's village is custom data; an item handed in as evidence is identified by its item and
  data components (count left out); recovered goods are read with `ItemStack.parseOptional`.
- Saved positions in the four new stores use the 1.20.1 compound `X/Y/Z` shape (`util/BlockPosNbt`), as observations
  already do, so a store means the same thing in both trees.
- `mcacrime.locks.mixins.json` is declared in `neoforge.mods.toml`; `checkJarContents` expects four configs.
- **Exposure is not bound on NeoForge.** No Exposure build for 1.21.1 was available to verify, so `compat/ExposureBridge`
  reports `unverified` when Exposure is installed and a photograph is an item attachment (a claim). The Forge build's
  capture adapter is not carried.

## Results

| Command | Result | Log |
|---|---|---|
| `compileJava`, `compileTestJava` | PASS | console |
| `test` | PASS: 3121 tests in 405 classes, 0 failures, 16 skipped | `logs/gradle-MCACrime_1.21.1-test-20261111-203940.log`, `logs/port-test-results/` |
| `LocksPickMixinTargetTest` (sibling jars 1.7.5, 1.8.0, 1.8.1, 1.8.2) | PASS 4/4, every build `commit-method`, every instrumented method verified | `logs/gradle-MCACrime_1.21.1-test-20261111-203849.log` |
| `runGameTestServer` (final build) | PASS: all 133 required GameTests (126 existing, 6 new `ReviewGameTests`, the new gallows test, armed under a 10-tick window); pick hook `not installed` | `logs/gradle-MCACrime_1.21.1-runGameTestServer-20261111-210757.log` |
| `runGameTestServer -PlocksRuntimeJar=<1.8.2>` (final build) | PASS: all 133; pick hook `applied (commit-method (1.7.5+))` | `logs/gradle-MCACrime_1.21.1-runGameTestServer-20261111-210717.log` |
| `build -PrequireLocks=true` (`test`, `checkJarContents`, `verifyApiJar`), final build | PASS; the same 3121 tests, 0 failures | `logs/gradle-MCACrime_1.21.1-build-20261111-210648.log` |
| `tools/art/generate_device_models.py --check`, `generate_review_art.py --check` | PASS, both | console |
| upgrade (`tools/usability/run_runtime.py --suite upgrade --restart`): phase 0 on the published 0.8.0, phase 1 on the final review jar | phase 0: 4 PASS; phase 1: 7 PASS, 0 FAIL, including the schema-19 step (`LEGACY_TEMPORARY`, no automatic commissioning, empty new stores, written as schema 19) | `build/usability-runtime/upgrade-vmfwwx_l` (and `upgrade-u75odpqr` on the earlier jar), copies in `runs/` |

| Artifact | SHA-256 |
|---|---|
| `mcacrime-0.8.0.jar` (final review build) | `ece19905e5661b5c4e338c45c1b4d2dd10336d275cdcb30241f168204a53d9f4` |
| `mcacrime-0.8.0.jar` (earlier build, before the gallows order-window fix) | `423114e276cba63f61798e81196f2ebce6638e2d9acb18e6d2ee6e9ab5d0bce0` |
| `mcacrime-0.8.0-neoforge-1.21.1.jar` (published 0.8.0; matches its release `SHA256SUMS`) | `69719790e6d070549276741a9c093229ced49cf91ad049d00fabc275b9ad688f` |
| `crime-usability-runtime-checks-0.8.0.jar` (upgrade harness) | `97673fc42f1fcec8ccd01a49ddca80e41e5e9fce49fd5dc35e6c172d2dfe2458` |

`ReviewGameTests`: the optional hooks report what is installed; a new world prefers permanent jails and an old one keeps
its cells; lock tampering is one case per operation placed at the lock, never the owner's or an unknown owner's; a
guard's own crime suspends the commission through the real crime event; evidence notes and items are claims, copies are
duplicates, the offender may not add, attachments survive a save, and `/crime evidence view` answers the victim and
refuses the offender; the guide's live rules carry the review's switches. `UsabilityGameTests.theGallowsBuildsLoadsAndHangsOnlyUnderAnOrder`:
the gallows is built from its item as three parts on this platform's block API, its post loads a lawful prisoner, its
crossbeam winds up under a 10-tick window, and the drop kills the condemned without charging the player who pulled the lever.

GameTests changed with the review's intended behaviour: `worldDataRoundTrip` (schema 19), `appliedRestraintReachesTheClientPayload`
(the viewer's own state is a delta, not part of the tracked-scope snapshot), `aCancelledDeathResolvesNothing` (a strike
that did not kill spends its order, H1), four guillotine usability tests (a player's use of the boards goes through the load
operation, so the empty device names the spot through `load.nobody`; and in three, a lawful prisoner is condemned before
loading), and `aBladeLongerThanTheWindowStillStrikesInsideItsOrder`
(now also asserts the executioner is charged with nothing, R08). `SoundResourceCoverageTest`'s allow-list gained the four
vanilla events the gallows and snare alias, each confirmed in asset index 17.

## Found while porting

- Mixin refuses to load any class of a declared mixin package other than the plugin (`IllegalClassLoadError`). The pick
  hook plugin's nested `Probe`/`Layout` types therefore moved to `locks/LocksPickInstrumentation` in both trees, and
  `MixinConfigTest.theLocksMixinPackageHoldsOnlyTheMarkerAndThePlugin` guards it.
- Locks Reforged 1.8.0 for NeoForge returns an `int` from `LocksUtil.setLocked`; the hook no longer inspects the return.
- The gallows' execution order could lapse mid-wind-up whenever `executionDelayTicks` was no longer than
  `gallowsWindupTicks` plus 3 (found by the Forge harness; see the Forge record). The order window now covers the longer
  device act in both trees; the port's gallows GameTest arms under a 10-tick window and the drop lands.

## Limits

The Forge record's table of findings applies here unchanged: no rendered evidence for the restraint pose (R01–R03); no
runtime episode of serious NPC crime; permanent-jail commissioning, the cord snare, the guard board and a real
Locks Reforged pick are not driven at runtime; R09–R11 have no dedicated regression test. In addition, Exposure has no
verified build on this platform.
