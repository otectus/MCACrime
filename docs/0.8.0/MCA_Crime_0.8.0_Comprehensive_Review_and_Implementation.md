# MCA: Crime 0.8.0 — comprehensive review and implementation handoff

**Review date:** 2026-11-09  
**Repository:** `/home/otectus/Projects/MCACrime`  
**Reviewed HEAD:** `719fc401a57d1b3dd43da7ea64c35318ccbe4770`, branch `main`, **including the existing dirty working tree**.  
**Deliverable:** instructions for a coding agent. This review does not implement the gameplay changes.

## 1. Release objective and authority

Make the mod understandable in survival, correct its remaining restraint/custody inconsistencies, and complete a coherent village-crime loop: learn the mechanics, transport a prisoner, use a permanent jail, investigate actual offenses, and optionally serve as a village guard. Add dangerous NPC behavior and criminal device use through explicit server settings, with the same evidence and consequence rules as existing crimes.

The six supplied feedback threads concern restraint animation, a manual, Locks Reforged crimes, pillory transport, persistent village cells, broader criminal/device/investigation gameplay, and a player guard role. They are not all reports of missing code. Several mechanisms already exist and need better integration or explanation.

The requested target remains **0.8.0**. However, `gradle.properties` already declares that version, `CHANGELOG.md` records a dated 0.8.0 usability release, and the working tree contains a later Townstead compatibility pass. Treat this document as an additional specification against that actual baseline. Do not reset the version, repeat completed work, overwrite historical validation, or replace an already published binary under the same filename without a separately authorized release decision. Implementing this handoff does not authorize publication.

Preserve the existing changes and these documents:

- [Earlier usability instructions](MCA_Crime_0.8.0_Coding_Agent_Instructions.md) and [their validation](VALIDATION.md).
- [Townstead compatibility validation](../townstead-0.8.0/VALIDATION.md), [support notes](../townstead-0.8.0/TOWNSTEAD.md), and [upstream API requests](../TOWNSTEAD_API_REQUESTS.md).
- The root `MCA_ Crime and Townstead 0.8.0 Compatibility Implementation.md` handoff.

The release scope recommended here has two levels:

1. **Required foundation:** resolve the confirmed/high-confidence defects below; ship the complete manual, usable prisoner transport, permanent facilities, and native lock-tampering law; retain existing features and migrations.
2. **Full feedback implementation:** ship the player guard loop, controlled NPC threats, one restraint trap, one additional execution device, optional unlawful device use, and verified optional investigation adapters. These are designed below rather than left as vague suggestions. Do not describe a partial foundation release as implementing all the feedback. External integration support is conditional on a verified dependency surface; an unavailable adapter must be reported explicitly, not simulated or silently marked complete.

This is a broad source review, not proof that all bugs have been found in the 938-file production Java tree. Findings distinguish direct code evidence, likely runtime consequences, missing features, and design choices. Runtime reproduction and release acceptance remain the implementation agent's responsibility.

## 2. Baseline and evidence

### 2.1 Actual project facts

| Area | Reviewed baseline | Implementation constraint |
| --- | --- | --- |
| Platform | Minecraft 1.20.1, Forge 47.4.10 configured, Java 17, official mappings | Read `gradle.properties` and `build.gradle`; do not apply NeoForge/Fabric APIs to this tree. |
| Client models | Vanilla humanoid integration plus MCA models, GeckoLib for masks | Preserve client/common separation and existing mask rendering. |
| MCA integration | Runtime reflection, multiple package roots, no static MCA imports | Extend the compatibility seam; probe actual jars. |
| Optional mods | Reputation/Quests API jars; reflective Townstead/Capitals; Locks Reforged support | Keep optional classes isolated and missing mods loadable. |
| Network | Exact-match protocol `21`, `network/CrimeNetwork.java:42` | New packet fields require a deliberate protocol increment and matching clients/servers. |
| World data | Schema 18, `state/world/CrimeDataMigrations.java:144` | Allocate migration steps for new persisted state; preserve future-schema read-only protection. |
| Configuration | COMMON + CLIENT, with effective per-world settings | Gameplay and guide values come from the server's effective rules. |
| Existing content | Physical restraints, chains, escorts, pillory, guillotine, bunks, native locks/picks, thief/fence occupations, bounties, reports, evidence memory, civic facilities | Extend these services rather than creating parallel state machines. |
| Existing help | Seven `/crime help` topics, tooltips, recipe unlocks | A useful base, but not a complete manual. |
| Existing tests | Extensive JUnit, bootstrap and jar probes; production runtime/client harnesses | Reuse meaningful checks; compilation cannot validate animation or multiplayer interaction. |

Read applicable `AGENTS.md`, `CLAUDE.md`, `MODMAP.md`, and the Minecraft skill before editing. Source references below are relative to `src/main/java/dev/otectus/mcacrime/` unless another root is stated. Line numbers identify this snapshot; locate the named methods again after changes.

### 2.2 Checks performed during this review

Command actually run:

```bash
/home/otectus/Projects/.mcmod-tools/gradlew-quiet.sh /home/otectus/Projects/MCACrime check -Dnet.minecraftforge.gradle.check.certs=false
```

**Result: PASS, 14 seconds.** Log: `/tmp/gradle-MCACrime-check-20261109-134839.log`.

`compileJava`, `test`, and `bootstrapTest` were **UP-TO-DATE**, not freshly executed. The existing XML results contain 2,965 tests with 26 skipped and zero failures/errors, plus 17 bootstrap tests with no skips or failures. `verifySiblingApis` ran and passed; `verifyApiJar` ran and verified 214 classes. Reusing these valid results was appropriate for a read-only review. Do not call this a fresh 2,982-test runtime exercise.

The review also inspected the cached mapped MCA `7.7.1-beta.2+1.20.1` jar using `javap -p -c`. Its `VillagerEntityModelMCA.setupAnim` copies `leftArm/rightArm` into `leftArmwear/rightArmwear`, and the legs into corresponding legwear, before returning. This supports finding R01. The jar path is under:

```text
~/.gradle/caches/forge_gradle/deobf_dependencies/maven/modrinth/
  minecraft-comes-alive-reborn/7.7.1-beta.2+1.20.1_mapped_official_1.20.1/
```

No client, dedicated server, visual reproduction, packaged release build, or new upgrade test was run during this review. Prior runtime records are useful evidence for their recorded artifacts, not validation of the proposed changes.

### 2.3 How the player feedback maps to the code

| Feedback | What exists now | Remaining work |
| --- | --- | --- |
| Broken restraint skeleton/animation | Pose injection after the renderer's `setupAnim`; worn-slot layer | MCA overlay mismatch, device pose, model compatibility, reliable visual tests. |
| Need a manual | `/crime help`, item tooltips, some recipe unlocks | Searchable craftable guide covering the entire playable loop and effective server settings. |
| Locks mod compatibility / lockpicking crimes | Native locks and minigame; foreign-lock detection and fence stock | A server-side tampering incident path for native and verified foreign locks. |
| How to put a restrained villager in a pillory | A vanilla chain attaches to a restrained subject; boards capture somebody at the standing spot | Teach the complete sequence; reliably select/load the held subject; show destination and refusals. |
| Cells should stay in villages | Assigned jails and civic facility reservations already persist; generated fallback cages are intentionally demolished | Settlement-owned permanent cell lifecycle, separate from prisoner-owned temporary cages. |
| Killers, kidnappers, consequences, traps/devices, investigation | Thieves autonomously mug players; player kidnapping, NPC arrests, case/memory/recovery systems exist | NPC-to-villager crime and serious NPC activities; safe integration with existing law and custody; additional devices and verified evidence adapters. |
| Let the player be a guard | NPC guard staffing, lawful capture, bounties and civic service | Actual enrollment, duty, case-based powers, assignments, rewards and dismissal. A badge alone is insufficient. |

## 3. Findings to resolve before adding new gameplay

**Priority:** P1 = consequential correctness/authority or principal reported malfunction; P2 = usability, presentation, integration robustness, or smaller accounting error. No P0 crash/data-loss reproduction was established. **Status:** confirmed = code directly establishes the discrepancy; trace = high-confidence consequence needing runtime reproduction; investigate = plausible risk, not a proven defect.

| ID | Priority / status | Finding and evidence | Required response |
| --- | --- | --- | --- |
| R01 | P1, confirmed mismatch | `mixin/client/RestraintPoseMixin.java` applies after `setupAnim`; `client/render/restraint/RestraintAnimations.java:164` only re-copies overlays for `PlayerModel`. MCA's separate armwear/legwear have already copied the unrestrained pose. | Fix all affected MCA render passes through a client-only adapter; verify body, clothing and equipment alignment. |
| R02 | P2, investigate | `RestraintAnimations.java:134–155` overwrites both arm Z pivots with absolute 2 or 0, despite comments claiming no shared offsets are touched. There is no explicit restore in the mixin. Vanilla resets some transforms, so this alone does **not** prove a cross-entity leak. | Test custom pivots, subclass models and render ordering; preserve animated baseline transforms and restore only modifications Crime owns where required. Correct the comments. |
| R03 | P2, confirmed gap | `RestraintAnimations.poseFor` returns FREE when slots are empty and ignores `DETAINED`; `PhysicalRestraintView` exposes only a detained boolean, not device pose/facing. A device-only prisoner has no device-specific body pose. | Synchronize minimal detention render context and implement pillory/guillotine poses, with a safe fallback for unsupported rigs. |
| R04 | P1, confirmed | `restraint/RestraintSyncService.java:64–86` snapshots **all** world restraint records; `engine/CrimeReconciler.java:94` sends this on login. This contradicts the tracking-only contract. `PhysicalStateS2CPacket.encode` silently truncates at 256 subjects. | Scope snapshots to self and currently tracked subjects; guarantee self delivery and complete bounded synchronization; remove tracking state when appropriate. Do not leak hidden prisoners or other dimensions. |
| R05 | P2, confirmed lifecycle gap | `ClientRestraintRig` gives pushed values no expiry; sends occur on tracking and restraint publication. Townstead stage invalidation clears server caches but does not itself update already-tracking clients. The pose mixin also does not consult the rig check used by the worn layer. | Publish rig changes while a restrained entity remains tracked; gate both pose and worn geometry consistently. |
| R06 | P1, confirmed selection gap | `block/PilloryBlock.java:197–225` tests horizontal proximity, then chooses the nearest eligible entity. It does not prioritize the actor's chained subject, reject ambiguous candidates, or validate an unobstructed transfer path. Its broad box can include elevated/adjacent bodies. | Add a precise loading transaction and target-specific feedback. Test overlapping players, multiple prisoners, slabs and solid obstructions. Do not silently capture a bystander. |
| R07 | P1, trace | `jail/HoldingCellService.java:362` expires a cell regardless of a live sentence and calls demolition without a sentence transition. `JailConfine.java:103` returns when the temporary cell is absent; `JailService.java:517` still advances a non-escaped sentence. NPC confinement also treats a missing cell as HELD. | Separate facility expiry from custody. Rehome, retain safely, or enter explicit recovery before removing an active cell; never erase the physical destination while leaving ordinary confinement running. |
| R08 | P1, trace | `block/entity/GuillotineBlockEntity.java:313–331` attributes ordinary `hang` damage to the operator. `CrimeGate.resolveOffender` has no execution-order exemption; `ThiefCombatPolicy` protects restrained NPCs. With NPC capital sentencing enabled, a real player carrying out a lawful execution can therefore enter the ordinary villager-harm/kill charge path. | Reproduce with a real player. Bind a narrow legal execution context to the actual damage and its deferred finality; preserve unrelated crime detection and native MCA/Reputation behavior. |
| R09 | P1, trace | `lockpick/LockpickService.java:322–356` rechecks life, dimension, a generic held pick, target identity and range, but not target visibility or the actor's current action restrictions. Starting legally does not establish permission to finish after becoming restrained/detained or moving behind a wall. | Revalidate target accessibility and the correct action policy at start, attempt and commit; preserve explicitly supported self-escape. Define tool-change behavior. |
| R10 | P2, confirmed | `LockpickService.succeed`, line 383, increments `SUCCESSFUL_LOCKPICKS` even when the target operation returns false and the result is CANCELLED. | Award statistics, achievements, successful-tampering events and rewards only after a successful state transition. |
| R11 | P2, confirmed policy weakness | `compat/locksreforged/LocksReforgedCompat.java:77–123` and `LocksReforgedBridge.ownsLock` convert an unavailable/failed ownership query into false. Under `foreignLockPolicy=REFUSE`, that permits overlapping locks when compatibility is uncertain. This is currently an explicit design choice, not a confirmed failure with a supported jar. | Introduce OWNED / NOT_OWNED / UNAVAILABLE results. Make REFUSE conservative for new attachments when the installed adapter cannot answer, with useful feedback and diagnostics. |
| R12 | P2, confirmed incompleteness | `McaCrimeConfig.java:1582–1589` declares serious NPC crime controls but they do not schedule crime. `CrimeGate` requires a player offender; `DamageIncidentService.actor` does not handle NPC-vs-NPC combat; `CombatIncidentProcessor` exempts non-player attackers from committing combat cases. | Implement serious NPC crime through the real incident/finality system, not just new AI goals. Preserve existing autonomous player mugging. |
| R13 | P2, confirmed documentation drift | README says fourteen built-in crimes, but fifteen crime JSON files/IDs exist. It also says villagers never decide to commit a crime while explaining autonomous thieves. Some source comments still describe retired milestone boundaries, unused privacy checks or an older Locks cuff adapter. | Reconcile player-facing docs with actual behavior, count resources from the registry, and correct touched misleading comments without a formatting campaign. |

The first eight findings are especially relevant to the supplied feedback. Do not merge an animation fix based solely on rotating the arms differently, or call a permanent-jail change complete by disabling cell demolition.

### 3.1 Reproduction contracts for the less certain findings

- **R02:** Render constrained A, free B, constrained C and A again using the same model in one frame; repeat in inverse order, after release, and with the pose toggle off. Compare every touched base/overlay pivot and rotation. Test MCA child scales and a custom rig. If the model already restores a particular field correctly, do not add an unnecessary reset for it.
- **R07:** On a disposable world set `jail.holdingCellLifetimeTicks=1200`, impose a longer sentence and keep the prisoner online through the sweep; repeat with an offline player, a loaded NPC, and a capital sentence. Observe physical blocks, destination/reservation, custody, remaining time, escape status and recovery diagnostics together. Cell cleanup must not create a jailbreak charge against someone moved by the server.
- **R08:** Enable NPC capital eligibility, sentence an adult NPC for an actual qualifying case, detain it and operate the guillotine as a real non-operator player. Inspect the operator's ledger, Heat, Karma, MCA hearts, Reputation and witnesses after deferred damage processing. Compare an ordinary attack on the same protected prisoner. Fake-player-only harnesses cannot prove this case because the crime gate excludes fake players.
- **R09:** Start picking a safe, move behind a solid wall within range, and submit an otherwise valid attempt. Separately start a session before another player cuffs or detains the picker. Check commit refusal and the client cancellation result. Self-picking permitted by the restraint design must still work.

## 4. Shared architecture and invariants

These rules apply to every workstream; implement them once in the owning service.

1. **Physical capability and legal authority are separate.** Gear, tethers and devices describe physical holds; custody owns the lawful/unlawful relationship; cases and sentences own legal consequences. A chain is not a warrant, a badge is not immunity, and a device opening is not a pardon.
2. **Truth, evidence and public knowledge are separate.** An incident can exist privately. A guard, player officer, newspaper or photo does not gain the server's private offender UUID merely because that UUID is stored somewhere. Reuse observation confidence, jurisdiction, identity concealment and report admissibility.
3. **One incident and one material transaction per real act.** AI, trap, direct interaction, compatibility hook and damage event may observe the same action. Carry a stable action/incident ID through them; deduplicate before consequences. A repeated packet or restart must not multiply theft, charges, restitution, loot or rewards.
4. **Final damage and confirmed death decide harm/kill outcomes.** Reuse `DamageFinality`, `DamageIncidentService`, `DeathConsequences` and the existing recovery ledgers. Cancellation, totems, revivals and invulnerability still work. Never call `kill`, remove an entity, or directly set health to zero to make a device appear reliable.
5. **Server-side commits validate current facts.** Connection identity, feature rules, target identity/generation, dimension, reach, line of sight or permitted physical access, ownership/authority, inventory, cooldown and capacity are checked at the mutation boundary. Client screens and item NBT cannot grant a commission or choose a criminal outcome.
6. **Save safety comes first.** Honor `ServerMutationGate`; persist stable IDs and revisions; treat unloaded as unknown, not dead. Failures leave an explicit retry/recovery state, never an orphan physical hold or an unrecorded transfer.
7. **One movement owner.** Reuse `CrimeActivityRegistry`, `TransportArbiter`, `TetherService`, escort navigation and custody recovery. A device, vehicle, escort and ordinary chain must not fight over the same entity.
8. **Bound the work.** Loaded local candidates, indexes, cursors and per-tick budgets; no world-wide entity scans, forced chunks, one task per every AI tick, or unbounded evidence/mission history. Per-village limits are keyed by dimension plus village identity, not display name.
9. **Keep integration failures local.** No optional static imports outside isolated adapters, no required mod range added for convenience, no vendored foreign runtime classes. Expose capabilities and reasons for unavailable features.
10. **Keep existing policy explicit.** The current configurable Thief combat exemption and voluntary whole-record fine settlement are deliberate documented behaviors. Preserve compatibility; do not silently extend occupation-based lethal permission to new criminal roles or player officers.

## 5. Workstream A — restraint rendering and synchronization

### A1. Fix MCA body and clothing pose composition

Relevant code: `RestraintPoseMixin`, `RestraintAnimations`, `RestraintSlotLayer`, `RestraintModels`, `CrimeRenderLayers`, `ClientRestraintRig`, and `compat/mca/client/`.

Implement a client-only model adapter that recognizes supported MCA model layouts through cached descriptor-checked reflection, following the existing MCA package-root discipline. Resolve once per model class/resource reload, not every frame. The adapter should expose relevant base parts, overlay parts and any separately animated clothing/armor layer models. Probe the actual supported jars; do not assume `PlayerModel` inheritance or that copying vanilla sleeves reaches MCA's clothing render layers.

Apply the restraint pose after the owning model finishes its normal animation. Copy the resulting transforms into the corresponding overlay/layer parts at the correct point in each render path. Preserve MCA age/body scaling, skin layers, clothing visibility, held-item alignment and armor. An unavailable adapter should fall back to ordinary rendering and restrained-item indicators, with a once-only diagnostic; it must not corrupt an unknown skeleton.

For pivot changes, derive offsets from that frame's animated baseline. Never force every model's arm origin to a vanilla constant. If a model reuses mutated state without resetting it, bracket Crime's modifications with a scoped snapshot/restore that covers its own fields and overlays. Keep the pose active until all dependent layers have rendered; restore afterwards. A blanket `resetPose` would erase legitimate MCA/other-mod animation and is not an acceptable fix.

Define pose precedence explicitly: valid detention pose, then applicable arm/leg restrictions, then ordinary movement. Hood visibility is independent. Preserve walking of unbound limbs; bound hands should not swing weapons. Define seated/sleeping behavior and avoid impossible combinations rather than stacking unrelated rotations.

### A2. Add detention render context

Extend the render view with a bounded optional device descriptor: kind, facing, pose variant, occupancy generation, and an anchor only when needed for rendering a currently tracked device. Read it from `DetentionRecord`; do not infer device kind from a generic restraint effect. A pillory holds hands at the boards; a guillotine uses the same base geometry with a compatible neck/head pose. Unknown or non-humanoid bodies receive a tested fallback, not forced humanoid rotations.

Do not synchronize legal cases, captor inventory, lock secrets or arbitrary NBT to render this. Update codecs/bounds, bump the protocol once for the final wire change, and keep all new client classes out of common classloading.

### A3. Repair sync visibility and lifecycle

- Replace world-wide login snapshots with an authoritative reset followed by self state and the currently tracked, same-dimension subjects. Reuse Forge tracking events; a bounded range query is not automatically equivalent to actual tracking visibility.
- Send self state independently so a busy village cannot push it beyond a list cap. If a legitimate visible set exceeds one packet, batch with explicit snapshot identity/completion semantics; do not silently truncate it or call `replaceAll` for each partial batch.
- Include generation/revision in updates and removals where necessary. A removed old hold must not erase a newer one. Do not claim TCP randomly reorders packets; test lifecycle, queued reset and stale-generation cases that actually exist.
- Forget remote subjects on stop tracking and dimension reset; clear caches on disconnect/resource lifecycle as appropriate. Tracking again sends complete current state even when the subject is now free.
- Send rig changes from the server when Townstead reports a stage change. Where an event is unavailable, use a bounded low-frequency refresh of already restrained/tracked entities. Reuse current Townstead invalidation rather than adding another all-villager poll.
- Apply the same supported-rig decision to both posing and worn geometry. Handle a rig change while gear remains equipped without deleting physical or legal state.

### A4. Acceptance

Automate pose projection and packet-scope tests, then capture real in-game screenshots/video for adult male/female MCA villagers, varied dimensions/scales, supported children, players with normal/slim arms, and representative armor/clothing. Cover each slot and combinations, standing/walking/crouching/riding/sleeping, panic, pillory/guillotine, removal, resource reload, world rejoin, and two clients viewing different subjects in one frame.

Run the older and newer MCA package-root families. Test Townstead rig changes and Epic Fight only with actual supported artifacts; unavailable dependencies are reported, not passed. Neither numeric pose assertions nor an Xvfb screenshot of an empty world proves the reported animation fixed.

## 6. Workstream B — a complete in-game field guide

### B1. Deliver an accessible manual without a required guide dependency

Add `mcacrime:field_guide`, a craftable book opening a dedicated client guide screen. Recommended recipe: shapeless book + iron nugget, with a recipe unlock. Add `/crime guide [topic]` as a read-only fallback for lost books and existing saves. Existing `/crime help` syntax stays valid.

Use one topic/content registry for the screen, short chat help, tooltip links and contextual help buttons. Extend the existing `help/` package rather than maintaining several independently written manuals. Content should be localized structured entries with headings, paragraphs, item/recipe references and simple diagrams; use repo-native textures/layout code for diagrams. Do not require Patchouli or JEI to read the instructions.

Provide contents, search, back/forward navigation, related topics, readable GUI scaling, keyboard navigation and narration. A one-time player notification can offer to open the guide; opening it must not repeatedly grant items. Persist only the notification/bookmark state necessary, not a copy of every page in every player's NBT.

### B2. Required chapters and executable tutorials

| Chapter | The player must be able to do after reading it |
| --- | --- |
| First five minutes | Recognize an MCA villager, open Crime actions through each supported route, identify disabled features and get help. |
| Law and identity | Distinguish Karma, Heat, Wanted, reports, witnesses, masks, public cases and private incidents. |
| Crime and defense | Understand mugging, theft, aggression, self-defense, NPC threats and the server's actual combat policy. |
| Restraints | Apply eligible gear, choose a body slot, understand vulnerability requirements, remove gear, struggle and use matching keys. |
| Moving a prisoner | Use a vanilla chain, lead slowly through a doorway, attach to an anchor, seat/unseat safely, release a hold and recover after a broken chain. |
| Pillory | Place it, see the standing location, load the selected prisoner, secure/release, and distinguish physical detention from lawful custody. |
| Jail and surrender | Find assigned/permanent facilities, surrender, serve online time, understand capacity, escape and recovery. |
| Devices | Assemble each device, understand legal execution prerequisites, cancellations and any enabled unlawful-use rules. |
| Locks | Place/claim a native lock, bind/rekey, make a ring/mold, pick a lock, and understand authorization versus tampering. |
| Masks | Craft/restyle/dye/wash; understand deferred Heat and exposure rather than treating masks as permanent amnesty. |
| Property and reporting | Report a crime, identify unknown suspects honestly, inspect accepted cases, recover goods/escrow and collect unpaid rewards. |
| Kidnapping and rescue | Understand legal capture versus abduction, ransom, escape, rescue and non-duplicated restitution. |
| Guard service | Enroll, go on duty, take a task, identify permitted force, hand over a prisoner and collect the task's reward. |
| Optional integrations | Distinguish native features from Locks Reforged, Townstead, Reputation, Quests, Capitals, Evidence and Exposure capabilities. |
| Server administration | Permissions, effective rules, facility assignment, diagnostics, recovery and migration; hide privileged command actions from ordinary players. |

Each tutorial must specify exact items, interaction hand/key, prerequisites, visible success, likely refusal, recovery, and a link to the next step. Include the chain-to-pillory walkthrough explicitly. Do not use “escort them” as an unexplained instruction when the current player action is a chain and the named escort service is chiefly an enforcement mechanism.

Show live server values through a small effective-rules/capability snapshot: feature enabled, ring capacity, relevant escape/transport limits, legal force policy and device availability. Missing data reads “server rules unavailable,” not the client's COMMON defaults. Existing commands already resolve several values correctly; retain that behavior.

Crafting illustrations must reflect actual loaded recipes or clearly identify a data-dependent special recipe. A datapack changing a recipe should not leave the guide asserting an obsolete craft. Preserve the existing key mold/ring and mask recipes and their validated NBT behavior.

### B3. Acceptance

A fresh non-operator player should complete restraint → chain → pillory → release using only in-game information. A second fresh player should join guard service and finish one lawful task without an operator command. Verify disabled systems, missing optional mods, full inventory, existing saves, alternative keybinds, GUI scales and English fallback for missing translations. Add targeted content/link/recipe coverage checks, not tests that merely compare entire prose strings.

## 7. Workstream C — precise prisoner transport and pillory loading

Relevant code: `tether/TetherInteractHandler`, `TetherService`, `EscortTransport`, `TransportArbiter`, `MountTransfer`, `block/PilloryBlock`, `block/entity/PilloryBlockEntity`, `detention/DetentionService`, and `restraint/CustodyTransitionService`.

### C1. Preserve and teach the existing working interaction

The baseline player workflow is: restrain an eligible subject; right-click it with a **vanilla chain**; walk it to the device; use the boards when the subject reaches the standing spot. Empty-hand crouch-interact releases a subject the player is leading. Empty-hand interaction with a suitable vehicle can seat a led subject. Fence/wall/tripwire-hook anchoring is config-dependent.

Add a short action-bar confirmation and guide link on the first chain attachment. Display the led subject's name and an actionable reason for attachment/movement failure. Provide a standing-spot outline when aiming at an empty device with a led prisoner; keep it visual and server-confirmed. Feedback must not reveal another player's hidden captive offscreen.

### C2. Introduce one server-authoritative load operation

Recommended behavior for using empty boards:

1. Prefer the single subject the actor is actively leading. If several are led, require a target selection from a small server-issued list or an explicit targeted action; do not use map iteration order.
2. Require that selected subject to be alive, in the same dimension, loaded, reachable and within a short documented transfer radius. Use existing 4-block gameplay reach as the initial ceiling; validate actual collision/path geometry too.
3. If not yet at the spot, navigate the subject there using the existing movement owner. Allow only a small collision-safe final alignment, not teleportation through walls or from another floor. Time out with a reason if pathing cannot succeed.
4. Without a led selection, accept a single eligible subject genuinely at the device's standing spot. Reject ambiguity; do not substitute a closer player for the requested villager. Treat deliberate self-loading as an explicit option.
5. Revalidate the exact subject and device generation when closing. Claim occupancy and apply legal transition once. Suspend lower-priority chains through the arbiter; do not refund, destroy or duplicate them.
6. Keep frame placement, crouching block placement, unrelated item actions and the existing simultaneous-toggle protection intact.

Define vertical tolerance from the device and actual supporting collision surface. A slab can be supported deliberately; an entity on the roof or behind solid boards/walls cannot qualify merely because its X/Z matches. All four facings must share the same geometry calculation.

Do not pretend that existing `actor`/`lawful` parameters enforce authorization where their implementation does not use them. Route new lawful guard loading through a real authority decision. If unlawful detention is allowed, it remains physically possible under the relevant capture rules and records the correct crime; the UI must say what will happen.

### C3. Acceptance

Test two actors closing one device, one subject being offered to two devices, a bystander nearer than the led subject, several led subjects, actor at the spot, an elevated entity, blocked paths, boats/minecarts, a dead/disconnected holder, portals, chunk unload and restart. On every failure: no item loss, duplicate chain, orphan occupancy or new legal custody. Opening the boards restores only the suspended holds that are still valid.

## 8. Workstream D — native and Locks Reforged crime integration

### D1. Finish native lockpick correctness first

Fix R09/R10 in `lockpick/LockpickService`. Validate accessibility without requiring a block-center ray where a door handle/padlock is legitimately reachable; define the access point for each target kind. At commit, verify that the same lock still belongs to the same holder and revision, or that the exact restraint instance remains worn. A detached/replaced padlock or destroyed safe cannot yield success.

Cancel prohibited sessions after relevant actor-state changes and send the result to the client. Decide self-escape through the existing restraint/removal policy rather than a generic “hands unavailable” rejection that would make picking one's own cuffs impossible. Reuse the existing reload cancellation policy; it already cancels transient work on config reload.

Successful-opening statistics belong inside the success branch. For destructive picking, inventory release, lock detachment and block removal must be coordinated with mutation/protection checks. A denied operation must not first empty a safe or detach its lock. Test both destructive and nondestructive settings, not just the default.

The minigame presently sends its target angle to the client and accepts a client-chosen aim angle. That is an input-based puzzle, not an automation-proof challenge. Preserve server-owned outcomes, costs and pacing, but do not claim that hiding the success packet makes automated aim impossible. Add bounded attempt/session-age rules if needed; do not redesign the whole puzzle solely to promise impossible anti-cheat guarantees.

### D2. Add a shared tampering observation boundary

Introduce a narrow service, for example `LockTamperingService`, consumed by native picking and optional adapters. Input should identify:

- Stable operation ID, actor UUID, target lock/provider ID and binding revision.
- Dimension and precise act position; legal owner/property community where known.
- Action stage: a real tampering attempt, successful bypass, or destructive breach.
- Verified authorization and source provenance; no client-provided legal boolean.

Recommended new data-driven crime: `mcacrime:lock_tampering`, charged once per actual unauthorized operation. A successful bypass upgrades context/evidence for that operation instead of charging every pin and then another identical case at success. A later transfer of goods can be a separate theft because it is a different act; link both through provenance. Merely opening/canceling a screen before a meaningful attempt is not enough to create a crime.

Use `IncidentService` and existing awareness/witness machinery. Witnesses see/hear the action at the lock, not at a distant owner or the player's current position after finishing. Masked identity remains uncertain. A quiet, unwitnessed act can have private consequences under current rules without instantly alerting every guard.

Do not pass a distant owner's entity as the physical scene just to make them the victim; preserve owner UUID and property jurisdiction independently of act position. Extend the public/internal incident model only where necessary and keep compatibility overloads.

### D3. Define authorization explicitly

| Situation | Recommended legal result |
| --- | --- |
| Owner testing their own lock | Authorized, no tampering crime. |
| Holder of a valid currently authorized key/access grant | Authorized according to the same access service used by normal opening. |
| Active officer with a specific lawful search/rescue/custody assignment | Authorized only for that target, action and jurisdiction. |
| Captive escaping unlawful custody / genuine rescue of that captivity | No crime against the escaping victim; use existing rescue rules for rewards. |
| Prisoner defeating lawful confinement | Preserve jailbreak semantics when confinement is actually defeated; avoid duplicate penalties for one escape episode. |
| Stranger bypassing a privately owned or village-owned lock | Tampering, subject to configured law and witnesses. |
| Wilderness/dungeon generated lock with no legal owner or assigned jurisdiction | No village offense by default; configurable property policy may establish one. |
| Ownership unavailable | Do not invent an owner or guilt. Report unsupported legal attribution. Separately apply conservative physical coexistence policy. |

These are two different questions: whether a second lock may be attached, and whether picking a lock is criminal. An unknown foreign owner must neither become a false criminal accusation nor permission to add conflicting native protection.

### D4. Verify the actual Locks Reforged versions and hooks

The build compiles against published Locks Reforged **1.7.3**. The sibling checkout `/home/otectus/Projects/locks-reforged` exists, but is not proof of the published 1.7.3 contract. Its current `common/container/LockPickingContainer` has a server-side `commitUnlock` boundary and delegates lock mutation through `LocksUtil`; inspect the exact supported jars before selecting hooks.

Prefer an upstream public server event/API for start/attempt/success with actor, lock identity, position and revision. If absent, use a descriptor-gated optional integration hook in this mod, following the existing optional-mixin conventions. Never infer success from a client packet, GUI close, pick item use or a nearby block changing. A general unlock hook must distinguish a key, lockpick, operator action and other mods.

Do not edit the sibling or publish an upstream API as an incidental step in this task. Specify any required upstream contract separately; this repo's adapter should degrade visibly if it cannot observe the relevant operation safely. Preserve fence stock independently of crime detection, and preserve both mods' keys, recipes and lock ownership.

Implement R11 using a result type with unavailable reason and supported version diagnostics. In REFUSE mode, a failed probe refuses **new native attachments** with an actionable message; it must not disable existing lock access or destroy records. The absence of Locks Reforged is the ordinary NOT_OWNED result. Keep an explicitly permissive coexistence setting if the existing policy offers one.

### D5. Acceptance

Test native only; supported Locks Reforged only on a target; both installed without overlapping ownership; unsupported/missing foreign methods; both block halves and multi-block containers; valid/old/copied keys; owned/unowned/village property; masked/witnessed/unwitnessed tampering; failed attempt, success, cancel and rekey mid-session. One completed act produces at most one matching tampering incident. One native or foreign lock remains the authority for the target. Both mods still load and operate independently.

## 9. Workstream E — permanent village jails

### E1. Separate buildings from sentences

`HoldingCell` is currently a prisoner/sentence-owned temporary structure with a restoration journal. It is the wrong persistent identity for a village jail. Introduce a settlement-owned facility record, reusing `facility/CrimeFacilityService`, `FacilityAssignment`, reservations and existing `JailRegistry` selection where possible.

Suggested persisted fields: stable facility UUID, dimension/community key, creation origin, bounds, entrance, cell-slot IDs and safe stand positions, linked lock/device identities, revision, validity, generation/provisioning state, and reservation IDs. Keep the temporary-cell restoration journal unchanged for its own purpose.

Facility origins must distinguish player-built, assigned existing building, world-generated, and Crime-commissioned. No sentence release, prisoner death, escape, logout, retention sweep or config disable may demolish a permanent building. Player-built structures must never enter automatic restoration/demolition. Cosmetic weathering or future maintenance is outside this release.

Cell slots, not whole buildings, have occupancy. Reserve one slot atomically for one sentence/custody episode; compare its generation on handoff. Occupancy and building lifetime cannot be the same row. A prisoner release clears a reservation and opens/provides a safe exit, then leaves the structure available for reuse.

### E2. Provide explicit provisioning modes

Implement a clear effective policy, using the existing world-settings pattern:

- `LEGACY_TEMPORARY`: existing assigned-facility/anchor/fallback behavior, with a temporary cage when allowed.
- `PREFER_PERMANENT`: use/commission settlement facilities through the lifecycle below; a temporary emergency fallback is a separate documented setting.
- `PERMANENT_ONLY`: never create arrest-time cages; if no usable slot exists, return the existing recoverable “no destination” outcome without spending gear or entering broken custody.

Recommend `PREFER_PERMANENT` for **new** worlds and preserved legacy behavior for migrated worlds until their owner changes it. Implement this distinction explicitly at world initialization/migration; simply adding a COMMON default cannot distinguish existing worlds from new ones. Respect an existing `buildHoldingCell=false` as a prohibition on surprise construction, not permission to introduce a different automatic builder under another name. Existing per-world overrides take precedence.

Publish the effective policy and fallback reason in `/crime rules`, `/crime validate`, facility diagnostics and the guide. Do not silently replace a user's existing anchors or Townstead assignments.

### E3. Make permanent jails exist independently of an arrest

Use the village discovery/loaded-village infrastructure already exercised by guard staffing, plus MCA/Townstead building discovery where available. Prefer a suitable existing assigned prison or an explicitly commissioned player building. A new village may receive one small, biome-appropriate Crime jail during a bounded settlement commissioning pass, before it is needed for an arrest. The building remains after every sentence.

For existing villages, default to reuse or explicit commissioning with a placement preview; avoid retroactively filling developed villages with structures. If automatic commissioning is enabled, use conservative loaded-terrain checks, village identity and a durable “already provisioned” marker. Destroying the building must not continually generate another free building. Do not spawn structures near whoever happens to be arrested and call them village infrastructure.

Reuse the safe parts of `CellBuilder`: loaded chunks, build height/world border, collision/fluids, no block entities, no occupied footprint, and rollback. Add protection/claim permission hooks where the supported modpack exposes them. Check the entire footprint, including access space and neighboring block effects. Townstead absence must not prevent a native village jail; Townstead unreadable-building answers must not mean its developed land is empty.

Persist a staged construction transaction before mutations: proposed footprint/original states, placement progress, linked locks, verification and final registration. Validate each placement result. Recover an interrupted construction on restart without overwriting subsequent player edits. Preserve block entities by refusing to replace them, rather than serializing arbitrary foreign inventories for convenience.

Ship an intentionally small usable layout: one or two independently reservable cells, a door/path a guard and prisoner can actually traverse, light, and a supported bed/bunk. Use the existing prison-tag integration. Validate MCA's real prison definition against supported jars; cosmetic bars alone do not establish a recognized prison. Further village-worldgen pool injection is optional if the bounded commissioning route meets the behavior; do not invent an unverified Forge jigsaw API.

### E4. Intake, access, release and recovery

Select destinations by lawful jurisdiction, capacity, validity, loaded accessibility and the existing distance policy. Do not reserve a distant foreign village's jail because it is the first row in a map. Use existing escort/reservation handover and safe-position logic. Concurrent arrests must not share a slot inadvertently.

Provide guard/facility access through a server-validated authority check or issued credentials; never give all villagers or all badge holders a global master key. Player officers may open the assigned facility for their authorized task. A released prisoner must have an actual safe way out; leave other occupied cells secure.

For demolition or damage, mark affected slots invalid and resolve occupants before releasing reservations. Do not recreate walls through players. For unload, retain reservations and distinguish unverified from destroyed. For dimension deletion, enter the existing administrative recovery path while preserving case dispositions appropriately.

Fix R07 for temporary cells regardless of whether permanent provisioning is enabled. An active online/loaded sentence must not lose its only structure to a TTL sweep. An offline long-term occupant needs a durable recovery/reassignment decision before a cell is reclaimed. Prefer retaining an occupied cell or rehoming the sentence; if no valid custody can continue, use an explicit administrative release/recovery with open cases, not a fabricated escape. Missing-cell diagnostics must also cover **non-escaped** sentences, which `JailRecovery` currently overlooks in this situation.

### E5. Acceptance

Arrest, release and rearrest three subjects in the same permanent jail; verify identical building/lock IDs and unchanged blocks. Restart while a slot is reserved, while escorting, while occupied, and during commissioning. Test full capacity, simultaneous intake, partial destruction, chunk boundaries, blocked entrance, unsafe exit, changed ownership, disabled builder, missing Townstead and a future-schema read-only world. No facility leaks, free-material regeneration loop, lost reservation or orphan sentence is acceptable.

## 10. Workstream F — NPC crime against players and villagers

### F1. Extend actors and evidence before adding behavior

The existing `ThiefBehaviorService` and `MugTargetSelector` target players. `IncidentService.commitNpc` already provides a useful NPC incident path and NPC arrests are not restricted to a currently active Thief profession. Preserve these capabilities.

Extend combat detection/finality to supported NPC perpetrators and NPC victims. Avoid replacing every `ServerPlayer` parameter with `LivingEntity` indiscriminately: inventory currency, player capability, native hearts and offline ownership have different semantics. Introduce a small typed actor/victim context at incident boundaries, keeping player and NPC state writers explicit. Preserve public API overloads where callers depend on them.

`IncidentService.commitNpcSnapshot` currently writes `VICTIM_ROLE="player"` and automatically adds the victim as a witness; it was designed for a visible mugging threat. Do not reuse it unchanged for a sleeping villager, an unseen killer, an absent player or a deceased victim. Extend snapshots with actual victim kind, perception, identifiable actor and captured witnesses. A dead victim cannot newly deliver a report after death, although existing testimony can survive them.

Give each episode a stable ID shared by attempt, damage, theft, captivity and eventual outcome. Preserve distinct acts where necessary: intimidation, theft and subsequent murder are not all the same outcome, but a single blow must not produce duplicate generic and activity-specific murder cases. Classify NPC-vs-player assault independently of the PvP setting; PvP means player-versus-player. Include NPC attacks in self-defense provenance.

### F2. Keep occupation, criminal behavior and guilt distinct

Add a behavior profile/archetype associated with a villager's crime state: opportunist/thief, violent offender, or kidnapper. It need not replace the MCA profession. Do not overwrite a traded profession or invent exclusive workstations just to enable an activity. Use existing occupation eligibility and activity claims, including Townstead life-stage capabilities, collapse/recovery, existing custody, guards, children, family roles and protected villagers.

A hidden propensity is not a public conviction. Do not expose the archetype as a nameplate, give officers omniscient suspect lists, or allow a player to kill anyone labeled “killer” without an actual legal basis. Retain the existing configurable Thief policy as its own legacy choice.

### F3. Implement a bounded incident director

Wire the existing effective serious-NPC-crime switch and reserved per-village cap/interval into a real scheduler. Keep `enableNpcMugging` separate so disabling serious crime does not silently disable the existing thief loop. Use explicit enablement for lethal NPC attacks and player kidnapping; recommended defaults remain off for these disruptive additions, including migrated worlds.

Schedule only in active loaded settlements, with eligible nearby victims and actual paths. Use a per-village cursor/budget, the existing two-activity cap and interval as defaults, plus per-actor/per-victim recovery. Define whether cooldowns use world time or active simulation time; persist the chosen deadlines with domain labels. Do not replay missed attacks after a long unload or fast-forward a captive's danger on login.

An episode lifecycle should cover at least:

```text
considered → reserved → approaching → visible threat → action in progress
           → fleeing / holding captive → completed / interrupted / recovery
```

Reserve actor, victim and any destination before the visible threat. Release all reservations on every terminal path. A failed path, a vanished destination, a guard intervention or unavailable compatibility data aborts cleanly. The player receives an honest warning when their character perceives a threat; guards receive only observations/reports they could acquire.

### F4. Deliver three complete activity loops

**Theft against villagers:** extend the existing thief to select an eligible villager or explicitly owned village storage as well as players. Transfer actual items/currency through the inventory/provider transaction layer, retaining owner UUID and provenance. Do not generate emeralds from an arbitrary “wealth” number. Occupation tools/display props must obey the existing Townstead provenance fixes. Stolen NPC goods must return to that NPC's appropriate inventory or a durable owner escrow; the player-only delivery path is insufficient.

**Violent offender:** use a visible approach/threat and ordinary AI navigation/attacks against an eligible player or adult villager. Honor damage protections, natural escape and guard intervention. Lethal intent is an opt-in activity; nonlethal injury still produces consequences and a report opportunity. Use per-village victim/casualty caps and cooldowns to avoid population collapse from an unattended recurring scheduler. Do not make a villager permanently hostile merely because one attempt failed.

**Kidnapper:** choose an eligible victim and a real reachable holding destination; issue a visible threat, restrain through valid vulnerability rules, then transport through existing tethers/activity ownership. Use a typed NPC custody owner, not a player UUID impersonation. Escape and rescue remain possible. NPC kidnapping of players needs its own enabled setting and a short explicit maximum active captivity duration, logout/restart behavior and recovery; never trap a player indefinitely while the captor is unloaded.

After reaching a safe holding place, the kidnapper can make a ransom demand or keep a rescue objective active. Extend the payer model deliberately: NPC household/village funds are real accounts if supported, not invented online player balances. Give a human player a useful notification only when they have a relationship or actual report. Offline payers do not lose money through an unconfirmed prompt. A captor's death, unavailable destination or maximum captivity timeout releases/reconciles once, retaining the crime case.

### F5. Consequences must be material and bounded

Use existing systems for injury, missing work, fear/family memory, stolen property, reports, warrants, pursuit, sentences and recovery. Add a disappearance/rescue task only from a verified kidnapping episode. Townstead reactions and Chronicles can reflect committed events through existing integration routing; do not publish the same consequence through both mods.

Disabling serious crime stops new episodes and cleanly resolves or pauses active ones according to an explicit recovery rule. It must not erase cases, delete stolen goods, remove prisoners, or strand a kidnapping when its AI ticker stops. Retain data when a profile disappears from a datapack and provide a recovery explanation.

### F6. Acceptance

Exercise thief→player, thief→villager, theft→owned storage, violent offender→player, violent offender→villager, kidnapper→player and kidnapper→villager. For each: witnessed/unwitnessed/masked or unknown actor, successful/failed/interrupted, guard intervention, victim defense, death canceled, actor death, logout/unload/restart, disabled setting and full destination. Verify one coherent case history, proper report visibility, actual item conservation, and no false charges against the victim.

## 11. Workstream G — a playable guard role

### G1. Enrollment and authority

Add a server-owned commission keyed by player UUID and community, with status, revision, issue/revoke time, duty state and a small explicit privilege set. Start through a guard-post/guard interaction and the guide. Suggested public commands: `/crime guard status`, `join`, `duty`, `leave`; operator commands may appoint/revoke for administration. The exact command grammar is new work, not an existing feature.

Recommended eligibility: an established village jurisdiction, an available recruitment authority, no active lawful arrest/capital sentence or disqualifying local case, and a configurable standing requirement. Use Crime's built-in standing when Reputation is absent. Do not make every Lawful-band player an officer automatically. A named badge is presentation only; copying it or its NBT grants nothing.

Start with one active commission/duty jurisdiction per player to keep authority explainable. Explicitly leave or transfer a commission; neither village destruction nor a stale Townstead building ID silently grants authority elsewhere. Duty ends on logout by default; the commission can persist. Invalid credentials, suspension or revocation cancel/revalidate active powers immediately.

### G2. Complete a useful non-operator gameplay loop

1. Join at a valid guard post/guard and read a concise rules-of-force summary.
2. Go on duty; open a case/task board containing only admissible local information.
3. Accept a bounded patrol, witness interview/report, property recovery, prisoner escort, or captive rescue task.
4. Investigate or approach the actual subject. Challenge and offer surrender where applicable.
5. Use nonlethal lawful capture/search against the specific legal target; recover property into its owner's escrow.
6. Deliver a prisoner to an available cell or hand over to a qualified guard. A failed destination leaves a recoverable task, not an instantly rewarded arrest.
7. Complete and claim the reward once, then continue or go off duty.

Reuse `JusticeService`, reports, `NpcArrestEvidence`, arrest/custody, `ResponderAssignments`, facility reservations, `BountyService`/claim ledgers and `civic/` where their contracts fit. Do not impersonate an NPC guard by adding players to an entity-type tag, call operator commands from a screen, or give a client permission to declare a case solved.

### G3. Powers and misconduct

Use a shared authorization result explaining permitted actions and their legal basis, including jurisdiction and target case revision. A commission may allow challenge, authorized search, restraint, escort and facility access within a task. It does not automatically authorize lethal force, execution, unrelated container access, global reports, pardons or confiscation for personal profit.

The same public evidence should justify an NPC officer's and a player officer's action. A private server case or a low-confidence unknown-face report must not become a named arrest target merely because the player is on duty. Allow investigation tasks for uncertain reports without granting arrest power.

Misconduct—unlawful restraint, stealing seized goods, assault or unlawful device use—uses ordinary crimes and can suspend/revoke the commission after a committed policy violation. Revalidate on every action; do not trust the duty state captured when the menu opened. Players may investigate fellow officers through normal law; avoid unbounded officer immunity or automatic retaliation loops.

### G4. Rewards and anti-farming

Reward verifiable outcomes: a completed authorized handover, returning somebody else's genuine stolen property, or a rescue from an independent NPC/player offense. Store a durable reward receipt with task, incident, actor and payout state. Reuse pending payout/reconciliation for full inventory and uncertain currency results.

No reward for arresting a player who cooperated to farm repeated release/arrest, crimes caused by the same officer/accomplice, moving the same prisoner between cells, repeating the same report, or standing still while on duty. Patrol rewards require a bounded route/activity completion and cooldown; salary purely per online tick is outside this release. Where a bounty and task concern the same outcome, apply one explicit combined payout rule rather than paying twice.

### G5. Acceptance

Run a real non-operator player from enrollment through investigation, lawful capture, handover, reward and departure. Test forged/copied badge, stale menu after revocation, foreign jurisdiction, unknown suspect, insufficient evidence, lawful self-defense, misconduct, duplicate completion, two officers competing for a task, full inventory, offline target and restart before/after reward commit. The entire loop must work without optional companions.

## 12. Workstream H — traps, additional devices and unlawful use

### H1. Consolidate the device action boundary

Keep existing pillory/guillotine IDs and saved occupancy. Introduce an internal shared device action service only to the extent needed for multiple devices: validation, physical occupancy, animation intent, legal basis, damage provenance and confirmed outcome. Do not replace working block entities with a speculative universal framework.

A pending use must pin the exact device, dimension, occupant and occupancy generation, actor, action ID, start/expiry, intended operation, and either a validated sentence/order reference or an explicit unlawful-force intent. Persist device animation state as necessary, but do not resume a lethal action across restart/unload: cancel the pending act and retain appropriate custody, as the existing guillotine does.

Legal execution uses the existing capital policy. Preserve its restricted qualifying crime list and config switches. Current lawful player operation must remain available under existing policy; the new guard role must not accidentally make every previously permitted civilian operation illegal. A commission by itself still does not authorize execution.

For R08, capture narrowly scoped execution provenance **before** applying damage and carry it into `DamageIncidentService.Pending`/finality. The current `hang` damage type is also used by ordinary harmful chains, so exempting that damage type globally would hide kidnapping assaults. Likewise, checking only “victim has a capital sentence” would legalize an unrelated sword attack. Native MCA and Reputation integration must consume the same exact-act exemption through their verified seams; Crime's exemption alone does not prove no duplicate blame occurs elsewhere.

Consume the order once at an actual attempted strike and settle legal execution only on confirmed death. Define a nonfatal/canceled strike as a completed attempt requiring a fresh deliberate use, not an automatic lethal retry. If the current API retains an order briefly for diagnostics, ensure it cannot strike another occupant or bypass revalidation. Pardon, commutation, actor death, revocation, device removal and occupancy changes all invalidate pending authority.

### H2. Add one additional execution device: gallows

Recommended bounded addition: a three-block-tall gallows using a shared restraint/occupancy base and a top crossbeam. Give it one occupant, explicit setup and deliberate activation, with a brief visible warning/wind-up. Provide real block models, collision/selection shapes, textures, item model, recipe, loot rules, sound/subtitle, translated feedback and guide assembly diagram.

Use the shared device action service and normal damage processing; no autonomous scheduled execution from merely being occupied, and no redstone authority. A lawful execution requires the same capital authorization as the guillotine. Unauthorized activation follows H3 only if enabled; otherwise it explains the refusal. This single extra device meets the request for variation without adding several unvalidated death implementations.

Test all horizontal facings, partial placement rollback, headroom, adjacent walls, terrain edges, upper/lower destruction, explosion/piston behavior, chunk-border unload, rescue during wind-up and restart. No floating multiblock, duplicated drop, stuck subject or damage from a no-longer-present device.

### H3. Make unlawful device use explicit and optional

Add a server rule such as `detention.allowUnlawfulDeviceUse`, default **false** for compatibility. When enabled, a physically valid player activation without a lawful execution basis can cause ordinary attributed harm/death and commits the resulting crime. The default's harmless unauthorized blade behavior remains unchanged when the setting is off.

Do not implement this as removing the condemned check from `ExecutionAuthorization`. A criminal act needs a separate intent, must never be labeled a served execution, and cannot close the victim's cases as punishment. Capture actor identity/observation at activation and act time as appropriate; masking, witnesses and reporting still matter. Use actual outcome classification—harm, kill-villager, murder-player, guard killing, or the existing robbery-murder precedence—not an unconditional “murder” event at button press.

Warn the initiating player that the act is unlawful and require a deliberate second activation within a short window or an equivalent explicit confirmation. It is an in-game irreversible choice, not an operator permission dialog. Revalidate after confirmation. NPC guards never use the unlawful path; hostile NPC use, if later added, must be a separately enabled activity using the same incident authority.

Player victims obey the server's physical restraint/device policy. Distinguish “PvP does not create criminal charges” from “PvP damage is disabled”; do not bypass the server's damage protections because the action is a device.

### H4. Add one nonlethal restraint trap

Recommended addition: a visible, craftable cord snare with an actual consumable restraint item. Store placer/arming actor, generation, payload and activation ID. A trigger performs a single validated restraint application and transfers the payload's ownership/provenance to the worn state. Refusal consumes nothing; success cannot drop the same payload again when the trap is broken.

Use explicit armed/disarmed/spent states and a way to inspect/disarm the trap. A trap does not gain lawful authority because an officer placed it; lawful deployment needs a bounded assignment/target policy, otherwise a capture can be kidnapping. A trap placed without an accountable actor cannot quietly impersonate the eventual victim or nearest player.

Do not capture spectators, unsupported rigs, protected children or already occupied device subjects by bypassing existing eligibility. Test whether the trap's physical location/path actually allows activation. Do not silently exempt an ordinary healthy target from vulnerability rules; define an intentional trap-specific rule and its limits if that is part of the design, then document and test it.

No automatic execution trap ships in this release. The trap adds capture gameplay; gallows/guillotine remain deliberate devices. Picking up, breaking, piston-moving or replacing a trap must invalidate its old generation and delayed activation.

### H5. Acceptance

Run both execution devices with lawful and unlawful settings, ordinary and condemned subjects, player/NPC operators, canceled damage/death, armor/absorption/totems, a pardon mid-animation, actor logout, changed occupant, broken device, duplicated request and server restart. Assert ordinary assaults still charge while the exact lawful execution does not. Test trap item conservation across every trigger/refusal/break/reload path, rescue with no victim penalty, and attribution when the placer is offline.

## 13. Workstream I — investigation and optional Evidence/Exposure support

### I1. Establish native evidence attachment semantics first

Use existing `memory/CrimeObservation`, reports, case records and report UI as the legal foundation. Add an evidence attachment model only for material that can be inspected/submitted: stable evidence ID, provider/type, source incident when known, creation time/dimension/position, collector/submitter, integrity/provenance, admissible facts, and redacted presentation. Store large images outside Crime's case NBT; retain only bounded references.

Separate “this sample/photo exists” from “this proves this person committed this crime.” An attachment can support investigation without independently authorizing arrest. Reject duplicate submission rewards and forged/stale provider IDs. Copying a photo or splitting a sample stack must not create independent corroborating witnesses.

Provide useful native functionality without optional mods: officers can view admissible witness accounts, link returned stolen goods to their case, record a verified rescue/capture scene and attach notes as unverified claims. Notes and renamed items never manufacture authoritative identity or a crime. Do not create a second universal evidence ledger that competes with existing observations.

### I2. Evidence adapter

The likely referenced mod is [Evidence by radboi321](https://www.curseforge.com/minecraft/mc-mods/evidence), whose project page lists a Forge 1.20.1 release and blood/footprint sampling, including fake and unidentifiable material. This identification is an informed assumption from the feedback, not confirmation from the commenter. The review did not verify a public integration API or runtime jar behavior.

Before coding the adapter, identify the exact mod ID, version, authoritative sample/block metadata and how it is produced. Keep its classes inside `compat/evidence/` reached through a capability bridge. Obtain the supported artifact/source through the project's legitimate distribution; do not copy its implementation/assets into Crime.

Only trusted server-generated sample metadata can contribute known facts. A name in lore is not an authenticated UUID. Fake, disinfected, unknown and corrupted samples must retain those distinctions. Blood identifies the blood source, not automatically the killer; a footprint indicates presence under the provider's actual rules, not proof of intent. Test whether MCA's entity types are handled: the advertised vanilla-villager behavior does not prove MCA support.

If provenance cannot be verified, support descriptive attachments for players only and mark automatic legal attribution unavailable. Do not claim complete forensic compatibility until a real collection → submission → case-view scenario passes. The guide/diagnostic must distinguish attachment-only support from admissible server facts.

### I3. Exposure adapter

[Exposure's project page](https://modrinth.com/mod/exposure) identifies it as a photography mod with Minecraft 1.20.1/Forge support. Verify the exact target version and server-side capture/frame events before selecting any class or method. The review did not verify an API signature; do not manufacture a dependency on a guessed event name.

At a verified server capture boundary, record camera owner, frame/exposure ID, time/dimension and a bounded scene association. Correlate with recent actual server-observed acts, visibility, direction/frustum where available, and identifiable actors. A photo taken later beside an innocent villager cannot retroactively prove a crime. A masked subject remains unknown unless independently identified. Imported/edited/client-provided imagery is a visual attachment, not authoritative proof.

Never use image recognition or client-supplied pixels to decide guilt. Do not add remote image processing or outbound services. Where the installed API lacks trustworthy capture context, restrict integration to viewing/attaching a photo and advertise that limitation. An album, copied print, deleted frame, unavailable image or missing client mod must degrade without crashing case views or changing a sentence.

### I4. Compatibility acceptance

Test each adapter absent, enabled, disabled, supported, unsupported and removed after saving evidence. Run a dedicated server to catch accidental client classloads. Complete real sample collection and camera capture, submission, case viewing and restart with an ordinary player. Verify no guilt from fake samples, imported photos, duplicate copies, arbitrary NBT, stale IDs or hidden/occluded actors. Evidence retention cleanup may remove attachments according to policy but must not silently alter the disposition of an already adjudicated case.

## 14. Remaining audit coverage and consistency work

The following are targeted verification obligations, **not claims that each subsystem is broken**. The existing suite covers many of them; reuse valid checks and add regression tests only for new behavior or uncovered consequential paths.

| Area | What the implementation agent must trace/verify | Existing anchors |
| --- | --- | --- |
| Combat/death | Final damage, canceled deaths, self-defense, raids, lawful execution context, NPC and indirect trap attribution | `detect/`, `justice/`, `compat/mca/NativeCombatContext`, `tools/justice/` |
| Reports/privacy | Local knowledge and confidence; unknown identities; server-issued report candidates; officer/camera redaction | `memory/ReportService`, `report/PlayerCrimeReportService`, case/network views |
| Heat/Karma/masks | New crimes use current decay and masked-deferred Heat once; NPC morality does not mutate an unrelated player's capability | `engine/`, `mask/`, `incident/IncidentService` |
| Sentences/custody | No orphan holds after failed intake, death, pardon, dimension removal or cell expiry; every reservation has an owner | `ledger/`, `captivity/`, `jail/`, `enforcement/` |
| Restraints/escape | Definition-specific actions, provenance, durability, voluntary gear, lawful gear cleanup and rescue accounting | `restraint/`, `enchantment/`, `detention/` |
| Inventory/loot | Conservation across theft, frisk, death, fencing, trap payloads and restitution; no duplicate Townstead props | `frisk/`, `mug/npc/`, `loot/`, `economy/fence/` |
| Money/rewards | Exact-once task/bounty/ransom transactions; unknown currency results and inventory overflow remain recoverable | `economy/account/`, payout receipts, `docs/RECOVERY_OPERATIONS.md` |
| Townstead | Preserve current v1/legacy work; stage changes, facilities, disabled needs, real tools versus props, event subscription lifecycle | `compat/townstead/`, `docs/townstead-0.8.0/` |
| Capitals/royal decrees | A decree remains a legal basis, not a fabricated crime or permission inherited by every officer | `decree/`, `compat/capitals/`, `DecreeIsolationTest` |
| Other integrations | Reputation is not paid twice; Quests and native guard tasks share a stable completion receipt; Epic Fight input does not double-activate | `integration/`, `compat/reputation/`, `compat/mcaquests/`, interaction shim |
| Networking | Bounded decode, request budgets, server-thread work, stale action revisions, scoped snapshots, dedicated-server separation | `network/ServerPacketGuard`, `PacketBounds`, `RequestBudget`, codec tests |
| Persistence | Migrations, malformed rows, missing dimensions, future versions, load failures, rollback recovery | `state/world/`, `ServerMutationGate`, migration/recovery tests |
| Data/resources | Recipe unlocks, tags, models, loot, sounds, subtitles, translated refusal/help keys, resource-pack overrides | Existing resource coverage tests and `check_mod.py` |
| Performance | No growth without retention; bounded NPC/facility/evidence/task work under loaded-village stress | Tickers, indexes, existing budgets; measured server/client profiling |
| Public contracts/docs | Stable API jars, supported model/mod versions, accurate release/config/datapack/manual claims | `API.md`, `CONFIG.md`, `DATAPACK.md`, `README.md`, `CURSEFORGE.md` |

Specific documentation corrections:

- Explain that thieves already act autonomously against players; the missing feature is broader serious NPC crime and NPC victims. Stop saying that no villager ever initiates a crime.
- Explain permanent facilities separately from temporary fallback cages and state their migration/default policy accurately.
- Update all references to “fourteen crimes” from the actual final registry count after additions; prefer a list/reference over another fragile hard-coded count.
- Replace misleading `RestraintAnimations` assertions about offsets; obsolete `RestraintSyncService` comments about an unwired milestone; the unused-policy claim in `DetentionService.claim`; and `LocksReforgedBridge` descriptions of a cuff adapter that the current bridge no longer exposes.
- Do not replace earlier historical validation with new assertions. Add a clearly dated validation section/file for this work when implementation is actually tested.
- Reconcile the default MCA probe fleet with the Townstead validation's **7.7.1-beta.5** dependency, which is tested in that record but absent from the configured six-version default fleet. Add the supported pairing to repeatable release checks rather than depending on somebody remembering an override.
- Audit new keys in the existing English, Spanish and Chinese locale files. A clear English fallback is preferable to invented translations; preserve existing translator work and report remaining untranslated content.

## 15. Persistence, settings and migration design

### 15.1 Persisted records and ownership

| Record | Owner/lifetime | Required invariant |
| --- | --- | --- |
| Permanent facility and cell slots | Settlement, until explicitly retired/destroyed | Independent of prisoner lifetime; stable IDs and generation. |
| Reservation | Sentence/custody episode | At most one owner per slot, released exactly once. |
| NPC crime episode | Actor/victim/incident with finite recovery | No replayed attack or theft after restart. |
| Guard commission | Player and jurisdiction | Privileges derive from current server record. |
| Guard task and reward receipt | Accepted task and committed outcome | No repeated payout or invented completion. |
| Trap payload and delayed device action | Physical device generation and actor | Item conservation and cancellation when generation changes. |
| Evidence attachment | Provider object and case reference | No secrets/large images in broad sync; unknown provider retained safely. |
| Guide discovery/bookmarks | Player presentation state | No repeated gift or mutation of law. |

Use named schema steps from the actual current version. Do not hard-code “19” throughout the design before reconciling concurrent work. Persist record type/version where format evolution needs it and keep read limits. Save enough context to recover a transaction; do not persist Java object graphs, renderer state, arbitrary task closures or live entity references.

Migrate existing temporary cells as temporary, existing assignments as assigned, and existing thieves/fences without changing occupations. New commissions/tasks/evidence start empty. Serious NPC crime, player kidnapping and unlawful device use do not activate in an old world merely because the mod was updated. Preserve gear NBT, lock bindings, masked Heat, money receipts, stolen-goods custody and all case dispositions.

Maintain future-schema refusal behavior for every new mutation path. An old jar cannot safely downgrade new data; document rollback from backups. Test supported upgrade origins through the real migration chain, including the historically recorded 0.7.8 → schema-18 path and the present dirty 0.8.0 baseline where relevant.

### 15.2 Proposed settings policy

Names below are design suggestions; keep existing canonical keys where they already cover the behavior and document final names in `CONFIG.md`.

| Setting/policy | Recommended initial behavior |
| --- | --- |
| Guide availability | Always readable; optional one-time discovery notice. |
| Jail provisioning | New worlds prefer permanent; migrated worlds retain explicit existing behavior. |
| Automatic construction | Off when the owner already prohibited generated cells; explicit commissioning always available to an authorized administrator. |
| Lock tampering law | Enabled with crime/property authority; unknown/unowned wilderness locks not criminal by default. |
| Serious NPC crime | Existing effective switch, off by default; current mugging remains separately controlled. |
| Lethal NPC activity / NPC kidnapping of players | Separate opt-ins; finite episode and per-victim limits. |
| Guard career | Available to eligible players; becoming an officer is an explicit enrollment. |
| Unlawful lethal device use | Off by default; physical prevention and legal consequences described separately. |
| Evidence/Exposure | Optional capability-based adapters; automatic legal attribution only where verified. |

All settings need validation, reload semantics, guide visibility and per-world effective-rule handling. Invalid intervals/capacities cannot create zero-delay loops. Disabling a system must stop new actions and settle active reservations/sessions safely while retaining persisted history. Keep client settings cosmetic.

## 16. Ordered implementation plan

| Milestone | Deliverable | Dependencies / completion gate |
| --- | --- | --- |
| M0 | Reconcile dirty baseline, record exact artifact inputs, reproduce R01/R07/R08/R09 | No source reset, no duplicate earlier fixes. |
| M1 | Fix rendering/sync, selection, cell expiry, execution provenance and lockpick accounting/revalidation | Focused tests plus rendered and real-player evidence for the relevant paths. |
| M2 | Field guide and reliable chain-to-device loading | A fresh player completes the tutorial without external documentation. |
| M3 | Permanent facility model, provisioning, migration and custody handoff | Reuse/restart/full-capacity/destruction matrix passes before new NPC captivity uses it. |
| M4 | Shared tampering service and verified Locks Reforged adapter | Native/foreign event dedupe and authority tests pass; unsupported behavior explicit. |
| M5 | Generic NPC incident/finality support and bounded crime director | NPC-vs-player/villager evidence and self-defense work before dangerous behaviors activate. |
| M6 | Theft, violent-offender and kidnapper loops | All termination/recovery branches tested, including real inventory/custody effects. |
| M7 | Guard commission, board, lawful actions, handover and payout | Full ordinary-player loop; no privilege/reward duplication. |
| M8 | Snare, gallows and optional unlawful use | Shared device provenance/finality; actual assets/recipes/tutorials; no autonomous execution. |
| M9 | Native evidence attachments and verified Evidence/Exposure adapters | Actual provider workflows, privacy and missing-provider behavior pass. |
| M10 | Final migration, compatibility, documentation and performance verification | All selected release promises have evidence and no unresolved P1 defects. |

The main agent may own this directly. If specialists are used under applicable instructions, give independent file ownership and bounded tasks; do not run overlapping builds or ask multiple agents to rewrite `CrimeWorldData`, config or network registration simultaneously. A final independent review is appropriate for new permissions, persistence and release-critical custody changes.

## 17. Validation and release acceptance

### 17.1 Automated checks

Use the project's quiet wrapper. For the implementation, run focused tests as defects change, then the standard gate and packaging checks. Example commands for this Forge tree:

```bash
/home/otectus/Projects/.mcmod-tools/gradlew-quiet.sh /home/otectus/Projects/MCACrime check -Dnet.minecraftforge.gradle.check.certs=false
/home/otectus/Projects/.mcmod-tools/gradlew-quiet.sh /home/otectus/Projects/MCACrime build -Dnet.minecraftforge.gradle.check.certs=false
python3 /home/otectus/Projects/.mcmod-tools/check_mod.py /home/otectus/Projects/MCACrime
```

The certificate-check flag matches the repository's recorded workaround; it does not disable artifact verification. Reassess whether the environment still needs it. Do not run `clean` in the main checkout to obtain a prettier log: its build directories contain prior evidence. A clean verification can run from an isolated snapshot that includes the intended dirty-tree changes, dependencies and new resources.

Add behavioral regression tests for the findings and new state transitions. Include actual freeze/failure/rollback boundaries, not only predicates that repeat the implementation. Keep existing static-link, API closure, resource, mixin target and migration tests. Supply real jars for dependency probes; do not count skipped probes as compatibility passes.

The current Townstead probe task can enforce actual execution:

```text
townsteadProbeTest -Ptownstead080Jar=<Forge jar> -Ptownstead076Jar=<Forge jar> -PrequireTownsteadProbe=true
```

Use the exact compatible MCA pairing for each supplied jar. Run the supported MCA model/justice/binding probes, including the version used by Townstead. Probe Locks Reforged separately against the pinned baseline and any newly supported current version.

### 17.2 Runtime facilities already available

- `tools/usability/runtime.gradle` / `run_runtime.py`: packaged-server targeting, devices, keys, masks and upgrades. Its current suites are `full`, `baseline`, `upgrade`; extend deliberately for new coverage.
- `tools/gameplay/runtime.gradle`, `run_client.py`, `run_multiplayer.py`: real rendered clients, two-client roles and reconnect flows. Add named restraint/guard/NPC roles; names proposed in this document are not already implemented commands.
- `tools/justice/` and `tools/justice-client/`: damage/legal behavior and real client interaction.
- `tools/townstead/` and `tools/capitals/`: existing integration-specific runtime checks.

For example, the existing harness jars are built with `usabilityRuntimeJar gameplayRuntimeJar -I tools/usability/runtime.gradle -I tools/gameplay/runtime.gradle` through the wrapper. Consult each script's current arguments before launching. Use disposable worlds, production reobfuscated mod jars and exact artifact hashes. A fake-player server test cannot establish rendering, survival onboarding or a gate that intentionally excludes fake players.

### 17.3 Minimum runtime matrix

| Scenario | Assertions required |
| --- | --- |
| Base mod + supported MCA, optional companions absent | Dedicated-server load, singleplayer and two-client survival loop all work. |
| Older/newer MCA package roots | Models/clothing, identity, native blame and prison recognition remain correct. |
| Many restrained entities, including hidden/other-dimension subjects | Self/visible state complete; private roster never sent; bounded packets/caches. |
| Restraint/rig transitions | No detached overlays, stale pose, floating cuffs or cross-entity transform contamination. |
| Chain and pillory targeting | Intended subject only; correct reach/height/path; exact item/hold ownership. |
| Temporary-cell TTL and permanent-cell reuse | No active orphan confinement; permanent blocks survive releases/escapes/restarts. |
| Facility failure/recovery | Full/invalid/unloaded/removed dimension/failed placement paths are recoverable. |
| Native and foreign lockpicking | Correct ownership, law, accessibility, transaction result, statistics and dedupe. |
| NPC crime combinations | Real consequences, bounded selection and complete termination paths; no victim blame. |
| Guard career | Non-operator enrollment→task→handover→reward; no cloned badge privilege or duplicate reward. |
| Legal execution vs ordinary murder | Exact-act exemption only; correct MCA/Reputation consequences and confirmed death. |
| Trap and unlawful devices | Config-respecting attributed crime, no duplicate payload/drop or delayed stale act. |
| Evidence and photo workflows | Admissible facts preserved; forged/fake/unknown/imported material cannot convict. |
| Inventory/currency failure | Full inventories, offline owners and unknown results retain recoverable receipts. |
| Reload/toggle during each long action | No half-applied rules, stuck screen, vanished reservation or silent item debit. |
| Upgrade/restart with active state | Preserve old locks/masks/cases; reconcile new missions, reservations and holds once. |
| Protected/future-schema/read failure | Every new mutation path refuses safely and diagnoses recovery. |
| Townstead 0.7.6 and 0.8.0 where supported | Preserve current compatibility work; needs, props, dialogue and rig changes are tested at the correct runtime layer. |
| Optional mods removed or unsupported | Core gameplay loads; adapter unavailable reasons visible; stored attachments/history retained safely. |

Performance validation should measure a representative dense loaded village and a larger multi-village server against the baseline, with many inactive records plus the configured maximum active episodes. Record mean/p95 tick contribution, scan counts, packet counts and record growth. Set an explicit environment-specific budget before accepting performance; no invented universal TPS guarantee. Visual tests must include simultaneous subjects sharing the same renderer.

### 17.4 Evidence required for completion

Produce a dated implementation validation record with exact commands, outputs, test counts/skips, mod/loader versions and artifact hashes, world/scenario IDs, relevant logs, screenshots/video for rendering and onboarding, and remaining limitations. Link each R finding and milestone to its evidence or a justified non-defect disposition.

The final check must include:

- All P1 findings reproduced/resolved or shown not to occur with a specific supported-case explanation.
- Every supplied feedback item mapped to completed native behavior or an explicitly unsupported optional integration capability.
- No unresolved item/currency duplication, private-roster leak, false legal authority or orphan custody.
- Recipe/assets/localization/guide entries for every new item, block, screen, setting and refusal.
- Migration tests from supported historical saves and the actual implementation baseline.
- Existing gameplay/compatibility checks retained; new runtime checks actually run where claimed.
- `checkJarContents`, `verifySiblingApis`, `verifyApiJar`, and relevant optional-classload/static-link tests passing.
- README, config, datapack, API and changelog claims matching the final artifact. Keep version declarations authoritative in `gradle.properties`.

An existing NeoForge companion tree was located at `/home/otectus/Projects/1.21.1 Ports/MCACrime_1.21.1`. It was **not reviewed or tested in this audit**. Project guidance calls for family parity: if the intended release includes that port, apply the same behavioral requirements using its own instructions/build APIs and require its own evidence. Forge passes cannot certify the port. Changes to unrelated sibling mods and publication remain separate work.

## 18. External references and review limits

External project identity/platform claims were checked against primary project pages during this review:

- [Locks Reforged on Modrinth](https://modrinth.com/mod/locks-reforged): establishes the matching locks project; the local Crime build's pinned artifact is still the implementation baseline.
- [Locks Reforged on CurseForge](https://www.curseforge.com/minecraft/mc-mods/locks-reforged): lists Forge 1.20.1 and NeoForge 1.21.1 releases, including 1.8.2 at review time. This is a reason to validate the support matrix, not proof the existing adapter supports that version.
- [Evidence on CurseForge](https://www.curseforge.com/minecraft/mc-mods/evidence): probable identity of the feedback's Evidence mod; its advertised gameplay does not establish a usable API or MCA entity compatibility.
- [Exposure on Modrinth](https://modrinth.com/mod/exposure): correct photography project and platform context; target API details remain to be verified against the chosen artifact.

No upstream API, foreign event signature, runtime bug reproduction, release readiness, or exhaustive absence of further bugs is inferred from those pages. The strongest immediate findings are the inspected MCA overlay mismatch, unscoped restraint snapshot/truncation, active-cell expiry inconsistency, and incomplete player onboarding. Complete those foundations before relying on the new NPC and guard gameplay.


