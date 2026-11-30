# Townstead 0.8.0 support matrix

What MCA: Crime does with Townstead 0.8.0 installed, as this working tree stands, and what it still cannot do.
It supersedes [the 0.7.4 matrix](../0.7.4/TOWNSTEAD.md) for every row it covers; rows not repeated here
(property-law blind spots, civic task kinds, economy profiles) are unchanged. Runtime evidence for this tree (NeoForge 1.21.1) is in
[VALIDATION.md](VALIDATION.md); the Forge record is in the Forge tree. Run `/crime debug townstead` on a live server for the same picture of that
install: adapter, Townstead and MCA versions, API generation and revision, the source of every capability, the
world's Townstead system switches, open event subscriptions, the Chronicle routing table, and the reason for
every degraded feature.

## Baselines

| Component | Revision | Notes |
|---|---|---|
| Townstead source | `0.8.0` tag, `c0c1634c` | Reviewed; the v1 API package carries no platform conditionals |
| Townstead Forge 1.20.1 jar | `townstead-0.8.0-1.20.1.jar`, SHA-1 `b64727e8…` | Published (Modrinth and CurseForge); requires MCA **exactly** `7.7.1-beta.5+1.20.1` (SHA-1 `66955aac…`) |
| Townstead NeoForge 1.21.1 jar | none | **Not published.** Its build pins a private MCA snapshot (`libs/mca-neoforge-1.21.1-20261024-SNAPSHOT.jar`), so it cannot be rebuilt faithfully either |
| Older supported Townstead | `0.7.6` (Forge `8f003207…`, NeoForge `83f78e2f…`) | The previous published tag; Forge on MCA's `forge.net.mca` root, NeoForge on `net.conczin.mca` |
| Original manifest | `0.7.7` source builds | What `TownsteadBinding` was written against; kept distinct from the published 0.7.6 |

Crime's own MCA binding was replayed against MCA `7.7.1-beta.5` too (it is not in the family probe fleet):
binding, native justice hooks and prison definition all hold.

## How it binds

Three adapters, one source per capability, chosen once when the bridge binds at server start:

1. **Townstead's v1 API** (`api.v1.TownsteadApiV1`, `compat/townstead/TownsteadV1Binding`). Preferred wherever it
   answers. Every member is bound by its **exact** parameter list with its return type checked, so the two
   `VillagesApi.village` and the two `PoliticsApi.faction` overloads cannot be confused. Resolution never runs
   Townstead code; negotiation then calls `get()`, requires generation 1, reads the revision (2 in 0.8.0) and
   leaves every member added by a later revision unbound below it. Records are read through accessors only.
   An unknown generation, a missing implementation or a malformed surface turns the v1 path off with the reason
   printed; the legacy facade then answers what it can.
2. **The legacy facade** (`api.TownsteadAPI` and its snapshots, `TownsteadBinding`), for what v1 cannot express
   and for every Townstead without v1.
3. **Named internals** (`TownsteadInternals`, plus the legacy manifest's internal members), only where neither
   API has an equivalent. Each is listed below with the range it was tested against.

Nothing in Crime names a Townstead type: every name is a dotted string inside `compat/townstead`, and
`NoTownsteadStaticLinkTest` enforces it without exemptions.

## Capabilities

`v1` = Townstead's versioned API, `legacy` = the legacy facade, `internal` = a Townstead implementation class,
`mixin` = Crime's own hook into a Townstead class, `Crime` = provided by Crime itself.

| Capability | On 0.8.0 | On 0.7.x | Notes |
|---|---|---|---|
| `read_villager` | v1 | legacy | Identity, root, stage, age, personality |
| `read_profession` | v1 | legacy | Profession id, **career tier** and **career path**; never the vanilla trade level, never a display name |
| `read_needs` | v1 | legacy | Every need on its own scale with neutral point, band, crisis and enabled flag (v1); fixed ranges on legacy |
| `needs_recovery_gate` | legacy | legacy | The fatigue recovery gate (`TownsteadNeedsSnapshot#gated` on the legacy facade); v1's needs record does not carry it |
| `read_schedule` | v1 | legacy | |
| `stage_capabilities` | internal | internal | `mobile` / `needs` / `talkable` and the rig; v1's life-stage record omits them |
| `read_root` | v1 | legacy | Root and life-stage shape |
| `read_calendar` | v1 | legacy | Sentence clocks stay on Crime's own time basis |
| `read_spirit` | v1 | internal | |
| `read_building` | v1 | legacy | One building at a position, nearest village |
| `building_enumeration` | v1 | internal (overlay) | v1: every MCA building of a village with family, tier and completion. The legacy overlay record is **never** read beside v1: 0.8.0 migrates every overlay back into MCA and clears it |
| `building_freshness` | **unavailable** | internal (overlay revision) | 0.8.0 publishes no revision or generation; see Facilities |
| `village_identity` | v1 | — | `within` (town range, no fallback, revision 2), `nearest`, `homeOf`, `all` |
| `villager_records` | v1 | — | Unloaded resident context only; never perception |
| `dispatch_reaction` | v1 | internal | `SocialApi.dispatchTaskTransition`; `reactionLocked` read too |
| `event_subscriptions` | v1 | — | Invalidation only; see Events |
| `world_settings` | v1 (rev 2) | — | System switches; an id Townstead does not advertise is reported unknown, not "on" |
| `political_context` | v1 (rev 2) | — | Display only |
| `chronicle_emit` | v1 | — | At most once; see Chronicles |
| `worksite_reads` | v1 | — | Storage roles are purpose, never ownership; counts are not receipts |
| `prop_detection` | internal | — | `villager.HandProps#isProp` |
| `consumable_selection` | internal | — | `needs.Consumables`, `hunger.diet.Diets` |
| `consumption_in_custody` | internal | internal | `hunger.VillagerConsumptionManager` |
| `equipment_provenance` | internal (props) | mixin | Either provider satisfies it |
| `activity_coordination` | mixin | mixin | `ReactionLockGateMixin` + `GuardRestYieldMixin` |
| `storage_policy` | mixin | mixin | `StoragePolicyMixin`; verified on the 0.8.0 jar |
| `client_dialogue_entry` | mixin (client) | mixin (client) | Always unavailable on a dedicated server |
| `work_suspension` | **degraded (start-gate only)** | same | Crime's own brain hook; see Work |
| `dialogue_detection` | not used | — | See Dialogue |
| `capture_policy` | **unavailable** | — | Townstead's native amnesty instead; see Capture |
| `storage_receipts` | **unavailable** | — | No permission provider or transfer receipt upstream |
| `rig_attachments` | unavailable | unavailable | |

### Internals relied on, and their tested range

| Internal | Capability | Tested against |
|---|---|---|
| `villager.HandProps#isProp(ItemStack)` | `prop_detection` | Forge 0.8.0 jar (probe + production server); absent in 0.7.6, as expected |
| `needs.Consumables#hasEffects`, `suppliesHydration`, `permitsConsumer`, `servings`; `hunger.diet.Diets#nourishment`, `refusesNativeFood` | `consumable_selection` | Forge 0.8.0 jar (probe + production server) |
| `hunger.VillagerConsumptionManager#startConsuming/isConsuming/applyConsumption/returnRemainder` | `consumption_in_custody` | Forge 0.7.6 and 0.8.0 jars; NeoForge 0.7.6 jar |
| `root.RootRegistry`, `root.LifeCycle`, `root.LifeStage` flags | `stage_capabilities` | Forge 0.7.6 and 0.8.0; NeoForge 0.7.6 |
| `spirit.VillageSpiritAggregator`, `reaction.ReactionDispatcher`, `village.TownsteadVillageSavedData` | `read_spirit`, `dispatch_reaction`, `building_enumeration`, `building_freshness` on 0.7.x | Forge 0.7.6 and 0.8.0 (bind on 0.8.0, never selected beside v1); NeoForge 0.7.6 |

## Equipment ownership

Townstead 0.8.0 replaced the copy-and-stash work tool with **display props**: a copy marked `townstead:prop`
(a root NBT boolean on 1.20.1; a custom-data key plus MCA's `mca:temporary` component on 1.21.1), with the real
hand item displaced into the inventory first. Crime's response:

- **The obsolete mixin is refused by structure.** `TownsteadMixinPlugin` reads the ticker's bytes and applies
  `WorkToolProvenanceMixin` only to the verified legacy layout (exactly two `ItemStack.copy()` calls in `tick`,
  plus `restore` and `forget`). On 0.8.0 it is refused and the refusal is recorded; on 0.7.6 it still applies.
- **A prop is never transferable, whatever the switches say** (`compat/TownsteadProps`): Townstead's own
  predicate when bound, its mark read as data otherwise, which also covers a prop left in a save after
  Townstead was removed. Applied at the early death-equipment capture (`VillagerDeathLoot.beforeEquipmentChange`)
  and the drop assembly, in both frisk providers (so searches, seizure and the frisk menu never see one), and
  in the NPC drawn-weapon check. Crime never removes a prop from a hand; it only refuses to move one, and a
  dying villager's prop is simply not dropped.
- **The legacy stash is never replayed beside props**, so an item Townstead already filed into the inventory
  cannot drop twice. Two identical real tools stay two items: ownership is identity, never equality.
- **No save migration was needed.** Crime's work-tool record was memory-only and never persisted. A display copy
  a pre-0.8.0 world saved into a hand is, after reload, an unmarked stack nobody can tell from a real one; it is
  treated as real, which can only add a drop.
- On 1.21.1, a stack carrying MCA's `mca:temporary` component is treated the same way: not owned, never
  transferred. Townstead describes that component as MCA's mark for generated equipment (uniforms, mourning
  flowers); an MCA build that does not register it (7.7.36-beta.3 among them) simply never matches.
- Curios slots are still reached only through Crime's existing Curios search adapter, and Townstead's wardrobe
  items and appearances are not disguises (only the mask tag makes one).

## Needs and custody care

- Every judgement reads the need on its own scale. Energy is read as energy. A disabled need (thirst with no
  thirst system, temperature switched off) contributes to nothing: not wellbeing, not crisis, not custody.
  Missing readings are unknown, never starvation.
- Temperature is judged by Townstead's crisis band and the side of neutral, never as a fraction; it is not part
  of the threat-response mean. The bounded, opt-in need effect on threat response is unchanged.
- Custody: a thermal crisis asks for shelter (warm or cooler) through the existing recovery and care-room
  handover, never food. Cell supplies are judged by Townstead's consumable and diet tables (datapack drinks,
  diet foods, consumer restrictions); a multi-serving item is not offered. Stock is taken once, only after
  Townstead accepts the serving. Restraints never block it: care given by somebody else is an action no
  restraint policy may cancel.
- Thermal suitability is observed from the prisoner's own reading; there is no room-climate query, so a cell
  is not judged before a prisoner is in it. Crime never confiscates an NPC's clothing automatically.

## Facilities and settlement identity

- v1's building record has geometry, tier and completion but **no revision**. A stored reference now records its
  identity source and a geometry signature (family, tier, bounds). Revalidation is explicitly limited: a match
  is `VALID` with its basis named; a changed tier or footprint, an incomplete building, or an id Townstead
  reported removed and established again is `STALE`; a reference from before signatures is `UNVERIFIED` until
  its first arrival stamps it. Nothing is presented as a revision.
- An empty answer is never proof of demolition (`UNVERIFIED`); only a removal Townstead reported, or a non-empty
  answer without the building, is `MISSING`. Validation only ever gates routing: nothing is deleted, no sentence
  is erased, nobody is freed or moved.
- Overlap queries return every building in every village whose town range contains the position, from a
  per-village index invalidated by building events and re-read after one minute regardless; one unreadable
  village makes the answer `failed`, never "none".
- A recognised building is suggested for a role only when complete.
- Townstead's `VillageId` is MCA's (dimension, village id), the same key Crime files cases under; `within`,
  `nearest` and `homeOf` are context, and Crime's jurisdiction resolver is unchanged.

## Work and activity conflicts

`work_suspension` stays **degraded (start-gate only)**: Crime refuses a work behaviour before it starts and
cannot interrupt one that has committed. 0.8.0's producer tasks preserve committed station cycles across stops,
and Crime does not zero their fields, roll back consumed inputs or grant output it did not see. A safe
interruption needs the external-activity and work-interruption contracts requested upstream. The guard-rest
and reaction-lock hooks were verified on 0.8.0 (0.8.0 also leaves a guard alone while MCA's own REST package is
active).

## Chronicles: one publisher per consequence

| Consequence | Crime alone | Crime + Reputation delivering | Reputation installed, delivery off |
|---|---|---|---|
| Player deed | Townstead (Crime event) | Townstead (Reputation incident) | **gap**: Crime fills it only with `chronicleConsequences` |
| NPC deed, report, jail/release, captivity/release, fine, warrant | Townstead (Crime event) | same | same |
| Restitution, civic service, custody care | Crime (`chronicleConsequences`) | same | same |

Crime's entries use `external` templates under its own namespace (`data/mcacrime/chronicle_event/`). A deed is
told only when the village publicly knows it, it was witnessed, and the offender was not masked; a deed MCA:
Reputation detects natively (assault, murder) is not part of the gap, since Townstead tells it from Reputation's
own incident. Delivery is
**at most once**: a claim is persisted and the story emitted only after a save has made the claim durable; a
claim found on load is dropped. A crash can lose a story, never repeat one, and nothing legal depends on it.
Belief data is never read by any justice decision.

## Capture amnesty

Townstead's `CrimeGateCaptureAmnestyMixin` is merged into Crime's offender resolution on 0.8.0 (observed on a
production server, even without Vampirism installed). While a reported capture window (600-tick tail) covers the
victim's position, it drops the offender for damaging and non-damaging acts alike, without checking the actor's
part in the capture or the victim's faction. Crime cannot narrow an offender another mod has erased, and does not
claim to. It now offers the proposed replacement (`McaCrimeApi.registerCombatExemptionProvider`): a structured
decision per act that Crime honours only within its dimension, window, act kinds and listed participants, never
for a player victim, and never for theft, kidnapping or anything outside offender resolution. Townstead would
have to adopt it and disable the mixin.

## Politics, dialogue, events

- **Politics** (`politicalContext`, off): `/crime debug townstead village` shows the settlement's faction, its
  status and form, its head, how many offices it fills, and any outside provider Townstead says governs it.
  None of it grants or refuses a Crime permission. The only governing answer Crime acts on is MCA Capitals',
  read through its own bridge for royal decrees, and it is never combined with Townstead's.
- **Dialogue**: the client bridge stays. The HUD is restored to what the player had when the conversation opened,
  not assumed visible; an early external-close mark lapses after five seconds, so a menu request the server refused
  cannot turn the player's next ordinary close into a second cleanup. Townstead's client v1 `isDialogueScreen`
  answers true only while the choice panel is showing, so it cannot stand in for the screen identity the bridge
  needs, and v1 has no action-registration or external-close contract to replace the mixin with.
- **Events**: building established/removed/upgraded, villager village/profession/tier/root/stage/collapse/
  recovery/crisis/death, spirit, world settings, and the political events when that capability binds. Opened once
  a server exists, closed at stop and before every reload. They only invalidate, scoped to what they name.
- **World switches**: a world with Townstead's `chronicles` system off gets no Crime chronicle entries, and one with
  `reactions` off gets no queued reactions.

## Known limits

- No NeoForge 0.8.0 runtime evidence exists anywhere (no jar). The NeoForge adapter is verified by unit tests
  over a generated v1 surface and by binding against the v1 API compiled from the reviewed source.
- `work_suspension`, `capture_policy`, `storage_receipts` and `building_freshness` need upstream contracts
  ([requests](../TOWNSTEAD_API_REQUESTS.md)). Production-based civic service stays unavailable.
- Diagnostics detect Townstead's native bridge and amnesty only while the integration is enabled.
