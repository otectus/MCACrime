# Townstead production-runtime checks

This test-only Forge mod runs assertions in a disposable dedicated server, writes
`runtime-results.txt`, and stops that server. It is not included in MCA: Crime's release jar.

Build the release and test harness with Java 17 through ForgeGradle (the wrapper with
`--init-script tools/townstead/runtime.gradle build townsteadRuntimeJar`).

Supply an installed Forge **1.20.1** server directory and actual production jars. The runner reads
that installation's libraries, copies the selected mods into a fresh directory beneath
`build/townstead-runtime`, uses a loopback socket with an automatically assigned port, and reuses
the existing EULA acceptance in `run/eula.txt`. Existing worlds and installations are not changed.
It exits nonzero on a failed assertion, failed startup, missing result, or timeout.

Townstead 0.8.0 (the published Forge jar requires exactly MCA `7.7.1-beta.5+1.20.1`):

```sh
python3 tools/townstead/run_runtime.py \
  --forge-server /path/to/installed-forge-1.20.1-server \
  --crime build/libs/mcacrime-<version>.jar \
  --harness build/libs/townstead-runtime-checks-<version>.jar \
  --mca /path/to/minecraft-comes-alive-reborn-7.7.1-beta.5+1.20.1.jar \
  --geckolib /path/to/geckolib-forge-1.20.1-4.8.3.jar \
  --townstead /path/to/townstead-0.8.0-1.20.1.jar \
  --name townstead080
```

The published Townstead 0.7.6 runs the legacy path: pair it with MCA `7.6.26+1.20.1`, and add
`--architectury /path/to/architectury-9.2.14-forge.jar --patchouli /path/to/Patchouli-1.20.1-85-FORGE.jar`.
Omit Townstead for the absent scenario. Add `--disabled` to verify Townstead installed with the integration disabled
at startup. Add `--reputation /path/to/mcareputation-<version>.jar --reputation-delivery-off` to start with MCA:
Reputation installed but `integrations.enableReputation=false`; against Townstead 0.8.0 the checks then also verify
that MCA: Crime fills the player-deed gap Townstead's bridge leaves in that setup, and only with
`chronicleConsequences` on. Add `--control` to boot and stop the companion pair without Crime or the harness, for comparison of
upstream startup messages. Jar versions in the examples are the verified matrix, not a resolver for arbitrary
companion versions.

The checks are generation-aware. Against any Townstead they exercise the reobfuscated mixins and the bridge with real
MCA entities: identity, needs, life stage, calendar, empty-building queries, cache invalidation, incapacity and
recovery, guard navigation, reaction handovers, dimension-correct storage protection, custody supply accounting and
recovery, config changes, and side separation. Against a Townstead **without** the v1 API they also run the legacy
work-tool record checks (display copy, stash restore, forget). Against one **with** it (0.8.0) they instead verify:
v1 negotiation and the source of each capability, that the legacy overlay revision is never used, that event
subscriptions open once and survive a reload without duplication, the world's system switches, scaled needs, that a
disabled need never sends a prisoner into recovery, town-range queries, reaction-lock reads, detection of Townstead's
own Crime bridge, the display-prop model (a shown tool is a prop, never seizable or a drawn weapon, and every real
item exists once), that the legacy work-tool mixin was refused by structure, and one of MCA: Crime's own Chronicle
entries end to end: queued, claimed, emitted into Townstead exactly once only after a real save made the claim
durable, and never queued again. Lines marked `OBSERVED` record what
the server reported (adapter, systems, routing, capture amnesty) without asserting it. Fixtures invoke specific
Townstead methods on the server thread to make unusual call ordering repeatable; they do not simulate a player
operating the client UI or a multiplayer session.

For the complementary jar manifest/bytecode checks, `townsteadProbeTest` takes explicit Townstead/MCA pairs:
`-Ptownstead080Jar=<jar>` (paired with MCA `7.7.1-beta.5`), `-Ptownstead076Jar=<jar>` (MCA `7.6.26`), or
`-PtownsteadJar=<jar> -PtownsteadMca=<version>`; `-PrequireTownsteadProbe=true` fails a run with no jar or with every
test skipped.

See [the 0.8.0 validation record](../../docs/townstead-0.8.0/VALIDATION.md) for results and coverage limits, and
[the 0.7.4 verification report](../../docs/0.7.4/TOWNSTEAD_VERIFICATION.md) for the earlier matrix.
