# FAQ & Troubleshooting

Quick answers for common gameplay questions, integration quirks, and server troubleshooting.

---

## Gameplay Questions

### Why did a villager suddenly hate me after I accidentally bumped them once?
First check **what** you hit and **how hard**:
- **Hitting a Town Guard** is **always** an immediate crime (`assault_guard`).
- **Dealing more than `2.0` damage** (one heart after armor, such as holding a sword or axe) bypasses accidental hit forgiveness (`minorHarmMaxDamage = 2.0`).
- **Swinging at a crowd:** Forgiveness only covers up to `3` distinct villagers per `6000`-tick (5-minute) window (`minorHarmMaxVictimsPerWindow = 3`).

If it was an ordinary civilian who still holds a grudge, put away all weapons (both hands empty), wait out the apology cooldown (`24000` ticks by default unless lowered in config/gamerules), and **Right-Click** the villager without sneaking to apologize.

### Why won't my Bundle Hood craft or work on Minecraft 1.20.1?
In vanilla **Minecraft 1.20.1**, the `minecraft:bundle` item is gated behind Mojang's built-in **`bundle` experimental datapack** toggled when creating a world. If that experiment isn't enabled on 1.20.1, the Bundle recipe is inactive—use **`Duck Tape`** (`3 Paper + 1 Egg` or `1 Restraint Rope`) in the `head` slot instead! On **1.21.1**, Bundles are normal vanilla items.

### How do I open the Field Guide if I lost the book or loaded an old world?
Run **`/crime guide`** in chat (available to all players, level `0`). Use `[` / `]` to turn pages, `Alt+Left` / `Alt+Right` for history, and `Ctrl+F` to search. To craft a physical copy, combine any `Book + Iron Nugget`.

### My villagers killed/beat me up when I hit a Street Thief—why?
Check `[villageJustice].thiefCombatPolicy` and guards nearby:
- By default (`ALL_THIEVES` and `thiefDefenseGraceTicks = 1200`), striking an active Thief who is mugging you or running off with stolen loot is lawful.
- Make sure the villager is actually marked as a Thief (`/crime debug thief` as mod/OP) and not just an ordinary villager wearing dark clothing, and ensure you aren't accidentally clipping bystanders with a sweeping weapon (`Epic Fight` / Sweeping Edge).

### How do I build a cell that MCA's Blueprint recognizes as a prison?
MCA Blueprint requires **all three**:
1. At least **`8`** prison bars from `#mca:iron_bars` (`mcacrime:reinforced_bars`, `mcacrime:reinforced_bars_gap`, or vanilla iron bars).
2. A valid prison door from `#mca:iron_doors` (`mcacrime:cell_door` or vanilla iron door).
3. At least **`1` vanilla Minecraft bed**—`mcacrime:bunk` does **not** satisfy Blueprint's bed check!

> [!WARNING]
> **MCA `7.7.36+` (1.21.1) Blueprint Placement:** Newer MCA builds count bars and doors standing **inside** the room's interior floor boundary rather than recessed inside outer perimeter walls. If your 1.21.1 Blueprint sees `0` prison parts, step the bars one block inward or place them inside the floor footprint!

### How do I disable automatic village jails, switch policies, or populate old worlds?
- **Disable automatic permanent jail building:** Run `/crime facility autocommission off` (level `3`) or set `[jail].autoCommissionVillageJails = false` (stops queued and new auto-builds while leaving manual facilities and active sentences untouched). Setting `[jail].buildHoldingCell = false` globally disables all automatic block placement.
- **Temporary-only or permanent-only policy:** Run `/crime facility policy legacy_temporary` (temporary cages only) or `/crime facility policy permanent_only` (refuses arrests if no usable permanent cell is open). Under `prefer_permanent`, turn `[jail].emergencyTemporaryFallback = false` to stop temporary fallback cages while keeping permanent commissioning active.
- **Old worlds created before updating:** Existing worlds default to `legacy_temporary`. Switch policy first, preview targets with `/crime facility backfill preview`, and run `/crime facility backfill start` when ready.

### Why won't an NPC kidnapper's mouth tape mute chat, and how do I get free?
- `[restraints.definitions].headTapeMufflesTextChat` is `false` by default so typed moderation/emergency chat stays usable (`Call for help` still uses muffled cries at half radius while gagged).
- Struggle in **head -> arms -> legs** order with the Captive Panel, attack/use inputs, or `/crime escape`. Once head tape is broken, use `/crime callhelp` so nearby listeners and guards can respond. If you have an eligible MCA spouse or relative (or funded fallback), NPC kidnapping ransom demands can also be settled autonomously or by a teammate via `/crime payransom` / `/crime declineransom`.

---

## Server & Compatibility Troubleshooting

### Clicking a villager with a sword no longer opens the Crime menu!
In **`0.8.1+`**, `weaponTrigger.enabled` changed to **`false` by default** so armed players stop accidentally intercepting normal MCA dialogues! Instead:
- Click the **"Crime…"** / **"Crime"** button built directly onto MCA Reborn's villager interaction screen, OR
- Bind **Open Crime Menu** (`key.mcacrime.crime_menu`) in Controls, OR
- Use `Sneak + Right-Click` empty-handed.
*(If you prefer the old weapon-trigger shortcut, set `[weaponTrigger].enabled = true` in `mcacrime-common.toml`.)*

### I am Server Admin (OP level 4)—why did `/crime decree issue` refuse me?
**Royal Decrees check MCA Capitals throne authority, not vanilla OP level.** Being OP level 4 does not make you the ruler of a village in MCA Capitals. Either rule that settlement in MCA Capitals, enable `capitals` integration properly, or use OP moderation commands (`/crime warrant`, `/crime jail`, or `/crime decree void <target>` at level `3`) instead.

### Players got stuck with broken restraints, jail spawn points, or missing confiscated gear
1. Inspect and clear player custody state safely with `/crime repair <player> inspect` followed by `/crime repair <player>`.
2. If physical cuffs/pillory links survived a crash, run `/crime recovery restraints <target>` (note: unlike `/crime release`, this clears broken physical state cleanly without pardoning charges).
3. If an integration transfer (fines, bounties, escrow property) stalled, use `/crime recovery receipts` or `/crime recovery escrow`, then inspect and resolve with `/crime recovery inspect <uuid>`.
4. If a chest/door padlock has a lost key, run `/crime lock inspect <pos>` (level `2`) or `/crime lock reset <pos>` (level `3`).

### Commands aiming at a villager keep selecting the wrong mob or nothing
On **1.20.1 Forge**, crosshair targeting uses a two-pass expanded bounding-box raycast tailored for scaled MCA villagers (`0.6`x–`1.2`x+), filtering fluid/foliage occlusion and mounted/spectator states. Test exact crosshair targeting without mutating anything using **`/crime debug target`**. When running from console or command blocks, always pass an explicit entity selector (e.g., `@e[type=mca:villager,limit=1,sort=nearest]`).

### Epic Fight swings double-charge Karma/Heat or aggro guards unfairly
On **1.20.1 Forge**, per-swing multi-hit deduplication prevents a single Epic Fight attack swing from double-charging Karma or Heat against the same target, while `CombatExemptionProvider` preserves `[villageJustice].thiefCombatPolicy` defense exemptions. Make sure `[detection.minorHarm].enableMinorHarmForgiveness` stays `true` for wide bystander sweeps, check `[weapons]` tags if using custom mod weapons, and verify compatibility status with `/crime debug compat`. See [Compatibility & Integrations](COMPATIBILITY.md).

---

## Bug Report Checklist

When reporting a bug to pack authors or developers, include **all** of the following:
1. **Minecraft version, Loader & Mod Versions:** e.g., `1.20.1 Forge 47.4.10 / mcacrime 0.9.7` or `1.21.1 NeoForge 21.1.248 / mcacrime 0.9.7`, plus exact `mca` & companion mod versions.
2. **Active Config vs World Rules:** Run `/crime rules status` to check whether `mcaCrimeUseWorldRules` is overriding `mcacrime-common.toml`.
3. **Diagnostic Command Outputs (level `2–3`):**
   - `/crime validate`
   - `/crime debug integrations`
   - `/crime debug compat`
   - `/crime debug mca`
   - *(If Townstead-related)* `/crime debug townstead` and `/crime debug townstead village`
   - *(If delivery/outbox-related)* `/crime debug outbox` and `/crime debug outbox dead`
4. **Logs:** Attach `logs/latest.log` (and server crash report if applicable).
