# MCA: Crime 1.0.4 — Sentence Clocks & Case Repair

**Available for Minecraft 1.20.1 Forge and 1.21.1 NeoForge** · Preserves **World Schema 20** · Upgrades **Network Protocol to `"33"`** (matching client and server builds required).

### Fixed
- **Frozen Docket timer (`client/ClientCaseRegistryData`, `client/screen/CaseRegistryScreen`, `network/CaseViewSync`):** the Docket drew the time left once, when a case was selected, and never moved it. It now counts down on the client, asks the server again every 5 seconds while a running case is open (every second once the time is up), refreshes when it is reopened, and is told when custody changes. Closed cases are not polled, and nothing is sent per tick.
- **Sentences that never resumed (`captivity/CustodyCareService`, `facility/CustodyCarePolicy`):** a resident whose sentence was paused by custody care stayed paused while unloaded even when nothing tracked their needs any more, and otherwise had to be completely fed before it resumed. The sentence now resumes as soon as the prisoner is out of danger, keeping the time already served.
- **Stale sentence links (`ledger/CrimeRecord`, `ledger/CrimeCaseService`):** a jailed case that ended by time served, a fine, bail, a capital pardon or a death kept its sentence link, which `/crime cases repair diagnose` reported as `stale_sentence_link` once per closed case. Closing a case now moves the sentence into that step of its history. Repeat sentencing, credit for time served on reopening, attribution and news read it from there.
- **`/crime cases repair apply` (`ledger/CaseRepairService`, `command/CaseCommand`):** it ignored `scope=`, dropped the chosen category from the command it told you to confirm, and treated unknown words as "repair everything". It now honours the scope, prints the full confirmation command, refuses words it does not know, checks each record again before changing it, and changes nothing on a second run. A closed case whose sentence may still be running is listed for manual review. Repairs no longer erase the history that repeat sentencing counts.
- **Large ledgers:** diagnosis and repair now work from one pass over the ledger.
- **Cells 0 (`civic/VillageSecurityService`):** the village security view now counts usable cells of registered prisons, not only Townstead cell assignments.

### Added
- The Docket says **clock stopped** and gives the reason when a sentence is really paused: no usable supplies, supplies that cannot be handed over, cold, heat, player offline, or a missing or damaged cell.
- `/crime cases inspect` shows the ended sentence, who holds the suspect, the ticks left and any pause. `/crime cases repair diagnose` prints a count per category and lists manual findings first.
- 8 localization keys in each of `en_us`, `pt_br`, `es_es` and `zh_cn` (`2,785` each).

### Upgrading
- Existing stale links stay until an operator repairs them. Back up, diagnose, preview, confirm and recheck: see [Clearing Old Sentence Links](MIGRATION.md#clearing-old-sentence-links-crime-cases-repair).
