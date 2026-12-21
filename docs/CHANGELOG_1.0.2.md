# MCA: Crime 1.0.2 — Elite Bounty AI, Escort Defense & Warden's Desk Polish

**Available for Minecraft 1.20.1 Forge and 1.21.1 NeoForge** · Preserves **World Schema 20** and **Network Protocol 31** (drop-in upgrade from `1.0.1` with zero world or config migration).

### Key Fixes

- **Elite Bounty Hunter AI (`BountyGuardSpawner`, `McaJusticeMixinPlugin`, `NativeCombatContext`, `DamageIncidentService`):**
  - Elite bounty hunters now preserve their `mca:guard` combat brain across MCA `refreshBrain` rebuilds, chunk reloads, nighttime schedules, and barehanded hits without reverting to ordinary villagers, panicking at healthy HP, emitting accidental-hit forgiveness warnings, or dropping Netherite equipment on spawn or reload.
  - Preserves nonlethal capture at `<= 25%` HP, zero bed/village population claims, zero droppable gear/XP, legitimate `< 25%` HP tactical retreat, and untouched ordinary civilian panic.
- **Escort Defense & Prisoner Safety (`BountyEscortDefense`, `BountyPursuitService`, `BountyPursuitEvents`, `EscortTransport`, `ArrestService`):**
  - Escort parties now coordinate across a 28-block scan radius (32-block leash) to intercept Vindicators, ranged Pillagers, blocked-sight attackers, and multi-attacker ambushes threatening restrained prisoners or guards, pause lead tether pull (`Step.SLACK`) during combat so captives are not dragged into hostile fire, and cleanly resume escort once threats are eliminated.
  - Added bounded single-blow fatal-hit emergency breakout (`1.0F` HP clamp without blanket invulnerability, preserving open warrants and struggle/rescue/escape/intake mechanics) and fixed `ArrestService.reconcileOnLogin` so disconnects and server restarts preserve active pre-intake bounty escort custody.
- **Warden's Desk (`PrisonScreen`) & GUI Audit (`CaseRegistryScreen`):**
  - Fixed the NeoForge 1.21.1 `PrisonScreen` rendering order by overriding `renderBackground(GuiGraphics, int, int, float)` so Minecraft's menu background blur affects only the 3D world behind Vanilla-theme screens while foreground panels and text stay crisp in both Cinematic and Vanilla themes.
  - Fixed screen-edge clamping, title centering, delete-confirmation spacing, null-level guards, and vanilla-theme scrollbar rendering in `CaseRegistryScreen` across both loaders.
- **Cross-System Audit & Cross-Loader Parity:**
  - Fixed `JailSiteValidator` build-height pre-checking so superflat (`Y = -60`) and deep subterranean (`Y < -48`) villages commission permanent jails reliably.
  - Fixed `GuardService.eligibility` so concealed, unidentified masked offenses no longer leak identity or block Town Guard appointment.
  - Closed Forge → NeoForge 1.21.1 parity gaps across melee swing coalescing/sweep forgiveness, `NativeCombatContext` / `CombatExemptions`, dimension-transfer tether cleanup & respawn restraint sync, Locks Reforged foreign-lock/double-chest/door-base explosion protection, and multi-point `CrimeTargetResolver` line-of-sight checks.
- **Compatibility & Localization:**
  - Verified live integrated-client, dedicated-server multiplayer, and automated probe compatibility with **MCA Reborn `7.7.5+1.20.1` / `7.8.4+1.21.1`**, **Townstead `0.8.2`**, **MCA: Quests `2.0.3`**, **MCA: Reputation `0.7.2`**, and **MCA: Mob Compatibility `0.4.3`**.
  - Updated all 4 locales (`en_us`, `pt_br`, `es_es`, `zh_cn`) to `2,707` keys (`mcacrime.bounty.escort.hostile_breakout`).
