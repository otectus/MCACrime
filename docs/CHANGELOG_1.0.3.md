# MCA: Crime 1.0.3 — Manual Prison Release Point

**Available for Minecraft 1.20.1 Forge and 1.21.1 NeoForge** · Preserves **World Schema 20** (additive `"releaseOverride"` NBT; existing saves load cleanly in Automatic mode without migration) · Upgrades **Network Protocol to `"32"`** (matching client and server builds required).

### Key Additions

- **Per-Prison Manual Release Point (`PrisonReleaseExit`, `PermanentJail`, `PermanentJailStore`, `PermanentJails`):**
  - Operators (level 3) and authorized local mayors can assign one optional release destination per permanent prison, tied to its UUID and dimension, without rebuilding cells, re-registering, moving inmates immediately, or resetting sentences.
  - Validated at selection and again at actual release across same dimension, loaded terrain (never force-loading arbitrary chunks), world bounds, `48`-block distance from operational bounds, outside confinement areas (allowing spots just outside the prison boundary), solid non-hazardous footing, 2-block clear headroom, and unoccupied space.
  - Resolved live for all lawful player and MCA resident releases (time served, captivity caps, bail, pardons, dismissals, decree lifts, and administrative release), including sentences already underway. If the saved point later becomes unsafe or unavailable, the override is retained, the fallback reason is explained, and safe automatic release is used.
  - Survives restarts, rescans, repairs, and retirement + restoration of the same registration; never inherited by a new registration after deletion.
- **Warden's Desk UI & World Floor Selection (`PrisonScreen`, `PrisonExitSelection`, `PrisonCellRenderer`, `CrimeHudOverlays`):**
  - **Manage Prison → Overview** displays release mode (`Automatic`, `Manual`, or `Manual fallback`), destination coordinates, fallback reason when applicable, and **Set/Change Exit** / **Reset to Automatic** actions.
  - **Manage Prison → Cells** distinguishes each cell's **Detected exit** from its **Effective release** destination.
  - **Set/Change Exit** closes the screen, displays a HUD instruction banner and 3D marker previewing the standing position above the clicked floor block (`floor Y + 1`) with prison name, coordinates, and validation result, requires confirmation by re-clicking the same floor block, supports Sneak + Right-Click cancellation and 60-second expiry, stays strictly separate from corner selection and normal block/item use, and rechecks prison identity, permissions, and safety on confirmation.
- **Equivalent Facility Commands (`JailFacilityCommand`, `CrimeCommand`):**
  - Added `/crime facility exit <id> show`, `/crime facility exit <id> set here`, `/crime facility exit <id> set <x> <y> <z>` (feet coordinates, relative `~` coordinates supported), and `/crime facility exit <id> reset`, sharing the same server-side implementation, jurisdiction/mayor rules, and ambiguous-ID rejection as the Warden's Desk.
  - Extended `/crime facility inspect` to report release mode, destination coordinates, and fallback reason.
- **Documentation & Localization:**
  - Added in-game Field Guide and `/crime help commands` entries, a beginner-friendly four-cell walkthrough explaining floor selection vs. command coordinates in `docs/CUSTODY_JAIL_AND_DEVICES.md`, updated `docs/COMMANDS.md` and `README.md`, and added `70` localized keys across all four locales (`2,777` keys in `en_us`, `pt_br`, `es_es`, and `zh_cn`).
