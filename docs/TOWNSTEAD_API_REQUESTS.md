# API requests for Townstead

From the author of MCA: Crime, to the maintainer of Townstead (`AetherianArtificer/Townstead`). Reviewed against
Townstead **0.8.0**, tag commit `c0c1634c`, and its published Forge 1.20.1 jar. The previous edition of this
document was written against a 0.7.7 source build (`4d6206cd`); its numbering is kept where a request carries over.

## Context

MCA: Crime adds crimes, witnesses, guard response, arrests and custody on top of MCA villagers, on Forge 1.20.1 and
NeoForge 1.21.1. It never names a Townstead type: everything is resolved by name, through `compat/townstead`. With
0.8.0, most of what Crime reads now comes through `api.v1` (generation 1, revision 2), bound by exact descriptor
and negotiated at server start — thank you; that retired most of the guesswork the old requests were about.
What remains is the cooperation surface: things Crime must ask Townstead to *do* or *tell it*, which v1 does not yet
offer. None of the requests below needs Townstead to know anything about Crime, and every one would be consumed
reflectively, so additions can land incrementally.

## Status of the earlier requests

| Request | Status in 0.8.0 | Next action |
|---|---|---|
| 1. Safe external production interruption | No operation on v1 or on the work-task adapter | Add a material-safe interruption with durable resumption (below, A) |
| 2. External activity provider | No general provider on v1 | Add scoped leases and operation-level yielding (B) |
| 3. Guard rest yields to an external claim | The ticker now yields while MCA's REST package is active, but still has no external-claim check | Crime keeps its tested redirect until B covers it |
| 4. Equipment provenance | New `HandProps` props; no v1 equipment facade | Crime adapts to props now (`HandProps.isProp`); please publish a stable classification (C) |
| 5. Persistent hand stash | The stash model is gone; displaced items return to the inventory | Done from Crime's side; nothing to request |
| 6. Overlapping buildings with revision | `VillagesApi.buildings`: bounds, tier, completion — no generation or revision | Add lifecycle identity and an all-overlap query (D) |
| 7. Building change events | Established, removed, upgraded | Document or add merge, split and id-reuse coverage (D) |
| 8. Life-stage behaviour flags | Not on v1 `RootSnapshot.LifeStageInfo` | Add `mobile`, `needs`, `talkable` (E) |
| 9. Purpose-aware storage policy | Storage roles readable; no permission provider or transfer contract | Authorisation before transfer, receipt after it (F) |
| 10. Vanilla-typed consumption flow | Need mutations exist; consumption stays internal and MCA-typed | Accepted-consumption transactions and suitability reads (G) |
| 11. Reaction dispatch with de-duplication | Stable dispatch (`SocialApi.dispatchTaskTransition`); no operation key or expiry | Crime keeps its own de-duplication; destination-side identity where possible (H) |
| 12. Stable contract version | Delivered as generation and revision | Adopted |
| 13. Dialogue extension and external close | Choice APIs exist; no action registration or close reason | An explicit extension contract (I) |

## Requests

**A. Work interruption.** An operation on each work engine (`ProducerWorkTask` and the work-task adapter) that an
external owner can call with an operation token and a reason, returning an explicit result. Before production
commits it returns or retains staged resources exactly once and releases claims as the recipe engine would; after
inputs enter a station it leaves the station's authoritative state alone (no refund, no fabricated result); produced
output stays owned by exactly one station, inventory or delivery record; a pending transfer and its receipt survive
interruption, unload and restart; and resumption re-checks profession, order, station and materials. Today Crime only
refuses to *start* work, and reports `work_suspension=degraded`.

**B. External activity leases.** A Townstead-owned interface an external owner registers, taking an owner id, an
operation token, a reason, a lease expiry and the operations it holds (work start, navigation, rest enforcement,
reaction freezes, meals, hangouts, station protocols, scripted movement), with explicit acquire and release results.
Townstead's tickers consult it; a lease cannot outlive its operation and is released on completion, cancellation,
death, unload reconciliation, world stop and configuration disablement. This one contract would retire Crime's guard
rest and reaction-lock mixins.

**C. Equipment classification.** On v1: whether the stack in a slot is a real owned item, an inventory item lent to
the slot, a display prop, or MCA-generated equipment, and for a prop the slot of its source. `HandProps.isProp` and
`WornItems` answer this today, but are not a stable promise.

**D. Building lifecycle identity.** A generation or revision on `BuildingSnapshot` (or a per-village revision), every
overlapping building at a position, and documented coverage of merge, split and id reuse in the building events.
Crime currently revalidates by a geometry signature it does not present as a revision.

**E. Life-stage behaviour flags** on `RootSnapshot.LifeStageInfo`: `mobile`, `needs`, `talkable` (and the rig), so
Crime can stop reading `RootRegistry` internals.

**F. Storage permission and receipts.** A policy provider Townstead asks *before* a worker transfers (worker UUID,
task, order or worksite, dimension and container, direction, purpose, quantity, operation id), and a notification
*after* a committed transfer with the same identity. One cannot stand in for the other. Linked and sided inventories,
double containers, storage extensions, refills, serving plates and remainder returns all matter.

**G. Accepted-consumption transactions.** A vanilla-typed call that starts consuming one serving and reports
acceptance, plus a suitability read (`would this consumer accept this item, and as food or drink`), preserving
Townstead's timing, effects, serving count and remainder ownership.

**H. Reaction identity.** An optional operation key and expiry on `dispatchTaskTransition`, so one legal outcome
produces one reaction even across retries.

**I. Dialogue action extension.** Registration of an extra dialogue action with a stable target UUID, an
external-close call carrying a reason, and a completion callback. Crime does not use the number-key feature: MCA:
Conversations already takes part in choice numbering, and the API documents last-caller-wins.

**J. Chronicles.**
- An emit that accepts an idempotency key (destination-side de-duplication). Today Crime's entries are delivered
  at most once by a durable claim, because exactly once is impossible without it.
- An immutable-subject emit (UUID and name, no live entity), so offline and unloaded transitions are not dropped.
- A publisher handshake for the native MCA: Crime / MCA: Reputation bridge, so the publisher of each consequence is
  negotiated rather than decided by mod presence. With Reputation installed but Crime's delivery to it off, your
  bridge records no player deed; Crime fills that gap itself only when `chronicleConsequences` is on.
- Carry source record, incident, report, transaction, warrant revision and jurisdiction identifiers into the
  bridge envelope; de-duplicate by consequence identity rather than actor and tick; keep accusation, report
  acceptance, finding, settlement and release distinct; respect masking and case disclosure in player-visible text.
- Crime-only templates where a shipped template listens only to a Reputation trigger (the assault story has no
  Crime-triggered equivalent when Reputation is absent).

**K. Capture participation.** Replace `CrimeGateCaptureAmnestyMixin` with a structured decision per act: capture
identity, dimension, time, actor, victim, the participating factions, the act's kind and a reason. Crime now exposes
`McaCrimeApi.registerCombatExemptionProvider` for exactly this, and honours a decision only within the scope it names
(never a player victim, never theft or kidnapping; a non-damaging act only if listed). Please disable the mixin when
the provider is registered, and coordinate the same decision with MCA: Reputation's exemption.

**L. Settings.** Keep advertising the system list: Crime trusts `systemEnabled` only for ids it lists.

## Closing

Happy to review a branch or to test any of these against MCA: Crime on both Forge 1.20.1 and NeoForge 1.21.1 before
a release. A published NeoForge 0.8.0 jar would also let Crime run its NeoForge runtime checks against the real
thing; today only the Forge build exists.
