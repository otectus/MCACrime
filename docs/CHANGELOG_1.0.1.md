# MCA: Crime 1.0.1 — Your world, your laws

**Available for Minecraft 1.20.1 Forge and 1.21.1 NeoForge**

Murder is now the default capital offense. Unlawfully killing a villager or guard, a mugging
that ends in murder, and player murder under PvP law can qualify. **Heat alone never qualifies
on a fresh install.** A capital sentence still requires lawful custody and the usual safeguards.

### For players

- Added complete Brazilian Portuguese (`pt_br`) localization across all menus, HUD overlays, prison operations, bounty escorts, Field Guide chapters, config labels, and notifications (2,706 keys across `en_us`, `pt_br`, `es_es`, and `zh_cn`).
- Encounter elite Netherite-armored MCA bounty hunting parties when carrying an open outlaw warrant. Instead of killing you on the final blow, bounty guards subdue you alive at 25% health and walk you toward jail during a 5-minute online escort window (`bountyEscortDurationTicks = 6000`) where you can struggle free during monster ambushes or be rescued by a masked accomplice—or even an on-duty Town Guard willing to risk recognition, criminal charges, and suspension from duty.
- Check the local law with `/crime capital show` and see which charge or Heat threshold led to your sentence.
- Surrender can reduce the Heat used at sentencing. Your server can choose to use your original Heat instead.
- Existing sentences keep their original decisions. A reload or recapture won't turn a jail term into a capital sentence.
- Fixed repeated log errors when checking whether MCA: Reputation accepts updates.

### For server owners

- Newly commissioned permanent village jails are now full two-story regional civic buildings (`17×15` standard and `13×13` compact) built exclusively from vanilla and MCA: Crime blocks, with walkable 2-wide interior staircases, furnished ground booking halls, real Warden's Desks, upper watch/briefing rooms, stacked reinforced cells, and 1-cell archive conversion (`permanentCellsPerJail = 1`). Existing villages and prisons are never auto-demolished or overwritten.
- Control where permanent jails may auto-generate with `[jail].villageWhitelist` and `[jail].villageBlacklist` (`namespace:path`, `namespace:*`, `mca:structureless`), re-check cached settlements after config/datapack edits with `/crime facility retry reevaluate`, and keep Integrated Villages Airship Villages protected out of the box (`"deny_construction": true` plus 2-block-thick natural ground verification across sky, End, waterfront, cave, and surface sites).
- Tune or toggle elite bounty pursuits, capture thresholds, 5-minute escort durations, solo struggle difficulty, and recapture grace under `[bounty]`.
- Choose individual offenses or groups, add exceptions, combine charges with a Heat threshold, or turn capital punishment off.
- Preview mixed charges and surrender before changing the rules. Check both ordinary and case-specific fines against the same law.
- Get clearer diagnostics for broken packs. A rejected update keeps the last working law in that server session.

### For pack makers

Create offenses with their own names, evidence requirements, costs and consequences. Connect them to
gameplay or trigger them from a function. Author custom two-story `mcacrime/jail_templates/*.json` designs (supporting `one_cell_layers`, `guard_desk_facing`, and explicit stair/slab/pillar/lantern state properties using `minecraft:` and `mcacrime:` blocks) or set `"deny_construction": true` in `mcacrime/village_rules/*.json` for fragile modded structures. Try the optional **Orchard Vandalism** pack for a working
village law, a theft replacement and a festival event.

### Upgrading

If you disabled the old guard-killing rule, the upgrade keeps your eligibility list empty.
If you used the old default, eligibility expands to the four murder charges. To keep guard-only
sentencing, set `crimeWhitelist = ["mcacrime:kill_guard"]` with Heat off under
`[sentencing.capitalPunishment]` in `config/mcacrime-common.toml`.
