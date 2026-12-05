# Upgrading, World Schema & Recovery

MCA: Crime persists per-world law state in SavedData (`mcacrime.dat` and `mcacrime_evidence.dat`, currently at **World Schema `19`** and **Network Protocol `"24"`**). Always take a full backup of your `world/` folder before major mod upgrades or cross-version tests.

---

## Schema Migration & Rollback Policy

- **Forward upgrades:** Opening an older world (from `0.5.x`, `0.6.x`, `0.7.x`, or `0.8.0`) automatically migrates SavedData schemas forward to **Schema `19`** cleanly on first server load.
- **Jail Policy Preservation (`0.8.0`+):**
  - **Brand-new worlds** start at `PREFER_PERMANENT` (permanent jails built or adopted before falling back to emergency temporary cages).
  - **Existing migrated worlds** automatically preserve `LEGACY_TEMPORARY` behavior until an administrator runs `/crime facility policy prefer_permanent` or `/crime facility policy permanent_only` so existing settlements don't break mid-save.
- **Per-World Rules Preservation:** Pre-existing worlds only switch from TOML config to per-world game rules when an admin runs `/crime rules import` or flips `/gamerule mcaCrimeUseWorldRules true`.
- **Never downgrade a save without a backup:** An older jar reading a Schema `19` world file will drop newer facility, guard-commission, evidence, serious-NPC-crime, or outbox tags—or refuse to deserialize missing fields. Restore from backup if rolling back.

---

## Key Release Milestones

| Release | Notable Additions & Structural Changes |
|---|---|
| **`0.7.5`** | Integrated native Cuffed-lineage restraints (`head`/`arms`/`legs`), handcuffs/shackles/tape/hoods, 5 restraint enchantments, chains/anchors, pillory/guillotine/gallows/cord snare/bunk, padlocks/safes/keys/molds/rings, native lockpicking, and reinforced prison masonry. Deprecated `kidnapping.captureChannelTicks` into `restraints.application.channelTicks` and replaced client `renderCuffs`/`renderEscortRope` with `renderWornRestraints`/`renderRestraintPose`/`hudRestraintPanel`/`renderTether`. |
| **`0.7.8`** | Added **MCA Capitals** integration (`[capitals]`, `[capitals.decrees]`, `/crime decree`) and **Blueprint Prison** tags (`#mca:iron_bars`, `#mca:iron_doors`). |
| **`0.8.0`** | Added searchable **Field Guide** (`mcacrime:field_guide`, `/crime guide`), **Player Guard Service** (`/crime guard`), **Permanent Jails** & **Civic Facilities** (`/crime facility`), **Property Law & Civic Service** (`/crime property`, `/crime service`), **Serious NPC Crime director** (`/crime npccrime`), **Case Evidence attachments** (`/crime evidence`), **Villager Crime Reports & News** (`/crime report`, `/crime news`), **17 per-world game rules** (`/crime rules`), **Townstead `0.8.0` integration** (`chronicle`, `reaction_bindings`, `economyProfiles`), and `/crime recovery`. |
| **`0.8.1`** | Added direct **"Crime"** button on MCA Reborn's villager interaction screen (default primary entry; legacy `weaponTrigger.enabled` now defaults to `false`), enhanced native lockpicking UX, unified `1.21.1` NeoForge port parity. |
| **`0.8.2` *(1.20.1 Forge; rolled into 0.9.0 on 1.21.1 NeoForge)*** | Added **`capitals.decrees.externalWarrants`** for **MCA: Kingdoms `0.4.0+`**, updated **MCA Reborn `7.7.2`** compatibility, and added **Numismatic Overhaul `2.0.1+`** support. |
| **`0.9.0`** | Unified **1.20.1 Forge & 1.21.1 NeoForge** release at **Network Protocol `"24"`** (Schema `19` stays forward-compatible with additive NBT keys): added **Runecraft RPG** bridges (Iron's Spells mana drain, Curios/Cosmetic Armor/Sophisticated Storage external inventories, PlayerRevive, Locks Reforged `1.8.3`, Townstead `0.8.1`, Numismatic Overhaul `2.0.2+` denomination & stack support), Nether/End/underground village support, Fence single-trader concurrency locking, HUD/UI stacking & scrolling improvements, external warrants parity on NeoForge, and complete `2,036`-key `en_us`/`es_es`/`zh_cn` localization parity. |

---

## Safely Removing MCA: Crime or MCA: Reputation

### Removing MCA: Reputation (`mcareputation`) While Keeping MCA: Crime
Because `[integrations].mirrorReputationFallback` defaults to `true`, all reputation scores are mirrored into MCA: Crime's internal per-village store as they happen. Simply remove `mcareputation` and restart—village standing persists without resetting players to strangers.

### Removing MCA: Crime (`mcacrime`) From an Existing World
Before uninstalling the mod jar, perform this clean-out sequence while the server is running (level `3` OP):

1. **Free prisoners & clear restraints:**
   - Run `/crime release <player>` for every currently jailed player so respawn points (`bunkSetsRespawn`), inventory escrow, and world containment flags restore cleanly.
   - Run `/crime recovery restraints <target>` on any restrained/tethered players or villagers so transient speed/pose modifiers are stripped.
2. **Return pending escrow & resolve receipts:**
   - Check `/crime recovery escrow` and `/crime recovery receipts` so seized property lots and pending payouts are settled or returned (`resolve` / `export`).
3. **Clear criminal villager jobs (optional but tidy):**
   - Run `/crime job list` and `/crime job clear <villager>` on Thieves and Fences so villagers revert to their previous MCA professions before the `mcacrime:thief` / `mcacrime:fence` professions vanish.
4. **Stop server, back up, remove jar:** Custom `mcacrime:*` blocks/items (`safe`, `reinforced_stone`, `mask_station`, etc.) will disappear from chunks/inventories on the next load per standard Minecraft missing-registry behavior. Once safely removed and saved, you may optionally delete `world/data/mcacrime.dat` and `world/data/mcacrime_evidence.dat`.

---

## Operator Repair & Financial Reconciliation Workflows

### Repairing Stuck Player State (`/crime repair`)
If a crash, interrupted cross-mod call, or mod update leaves a player desynced (stuck escort speed, phantom custody timer, stranded property lot, or mismatched respawn override):
1. Preview without changing anything: **`/crime repair <player> inspect`**
2. Apply automatic repair: **`/crime repair <player>`**

### Resolving Stuck Payouts, Escrow & Quarantine (`/crime recovery`)
When a cross-mod economy payment (e.g., Numismatic Overhaul outage, full inventory, disconnected player) or serialized record fails cleanly into holding:

1. **List pending entries:**
   - `/crime recovery receipts [page]` — unresolved fine/bounty/bail payouts
   - `/crime recovery escrow [page]` — confiscated items held in property escrow
   - `/crime recovery quarantine [page]` — corrupt/legacy records set aside safely instead of crashing load
   - `/crime recovery audit [page]` — log of prior operator resolutions
2. **Inspect & obtain a revision token:**
   - Run `/crime recovery inspect <receipt-uuid>`. Copy the printed **Revision token** UUID.
3. **Record a verified resolution:**
   - Run `/crime recovery resolve <receipt-uuid> <revision-uuid> <decision> <note>`
   - **`delivered`**: You verified payment/compensation happened externally (closes receipt).
   - **`cancelled`**: Verified no transfer is owed (cannot cancel unreturned property lots).
   - **`retry`**: Verified nothing was delivered yet and re-queues a bounty/property remainder for delivery.
4. **Export diagnostics:** Run `/crime recovery export` to write complete JSON dumps for offline review.
