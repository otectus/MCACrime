# MCA: Crime 1.0.1 — Your world, your laws

**Available for Minecraft 1.20.1 Forge and 1.21.1 NeoForge**

Murder is now the default capital offense. Unlawfully killing a villager or guard, a mugging
that ends in murder, and player murder under PvP law can qualify. **Heat alone never qualifies
on a fresh install.** A capital sentence still requires lawful custody and the usual safeguards.

### For players

- Check the local law with `/crime capital show` and see which charge or Heat threshold led to your sentence.
- Surrender can reduce the Heat used at sentencing. Your server can choose to use your original Heat instead.
- Existing sentences keep their original decisions. A reload or recapture won't turn a jail term into a capital sentence.
- Fixed repeated log errors when checking whether MCA: Reputation accepts updates.

### For server owners

- Choose individual offenses or groups, add exceptions, combine charges with a Heat threshold, or turn capital punishment off.
- Preview mixed charges and surrender before changing the rules. Check both ordinary and case-specific fines against the same law.
- Get clearer diagnostics for broken packs. A rejected update keeps the last working law in that server session.

### For pack makers

Create offenses with their own names, evidence requirements, costs and consequences. Connect them to
gameplay or trigger them from a function. Try the optional **Orchard Vandalism** pack for a working
village law, a theft replacement and a festival event.

### Upgrading

If you disabled the old guard-killing rule, the upgrade keeps your eligibility list empty.
If you used the old default, eligibility expands to the four murder charges. To keep guard-only
sentencing, set `crimeWhitelist = ["mcacrime:kill_guard"]` with Heat off under
`[sentencing.capitalPunishment]` in `config/mcacrime-common.toml`.
