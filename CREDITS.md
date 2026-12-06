# Credits

## Cuffed

MCA: Crime's physical-restraint, lock, transport, frisking and prison-equipment content is adapted
from **Cuffed** by **LazrProductions**.

- Repository: <https://github.com/LazrProductions/cuffed>
- Commit used: `48a336508abda1f4684bd337bc83199a212e5422`
- Licence: GNU General Public License v3.0, per the repository's `LICENSE` file and the GPL-3.0 badge
  in its `README.md`

Adapted from Cuffed: the restraint mechanics and worn tape/bundle hood box geometry (handcuffs,
shackles, tape, bundle hood), the lock, key, key-ring and key-mold systems, chains, fence and
hook anchors and escort transport, frisking, and the prison equipment mechanics and block shapes —
cell doors, safes, reinforced construction, pillories, guillotines and bunks — together with the
code itemised in `docs/0.7.5/PROVENANCE.md` of the Forge 1.20.1 repository, which this NeoForge
1.21.1 port shares (the port carries the same content under 1.21.1's singular data folders and
data components). Several further Cuffed items that were transferred during development (bandage,
knife, fork, spoon, prisoner tag, possessions box, fuzzy handcuffs, tray, poster, weighted anchor,
warden's guide, toilet) were removed again before release; section 5 of that provenance manifest
lists what was deleted.

As of MCA: Crime **0.9.1**, every texture in the mod — including all 35 formerly Cuffed-origin
block, item, worn-restraint, and effect textures — has been replaced with original MCA: Crime
artwork generated deterministically by `tools/art/generate_restraint_art.py`,
`tools/art/generate_review_art.py`, and `tools/art/generate_prison_and_lock_art.py` (guarded by
`CuffedTextureAbsenceTest` so zero Cuffed textures remain). The remaining Cuffed-derived
attribution covers code and UV-compatible model geometry under GPL-3.0 (`gradle.properties`
upstream declares `All Rights Reserved` vs repo GPL-3.0, recorded in that manifest).

## MCA: Crime

MCA: Crime is licensed under **GPL-3.0-only** (`mod_license` in `gradle.properties`). It is built for
Minecraft Comes Alive: Reborn and requires it at runtime.
