"""Writes the gallows and cord snare block models, blockstates and item models (0.8.0 review H2/H4).

Hand-run author tool beside generate_review_art.py: the model elements and the UV regions of
textures/block/gallows.png are defined together here, so moving one cannot silently misalign the other.

    python3 tools/art/generate_device_models.py            # rewrite the JSON
    python3 tools/art/generate_device_models.py --check    # prove the committed files match

The gallows is drawn for a frame facing north: the post stands at the south edge, the crossbeam reaches north over
the middle of the block, where the occupant stands. Blockstates rotate it for the other facings.
"""

import argparse
import json
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
ASSETS = REPO / "src/main/resources/assets/mcacrime"

# UV regions of the 32x32 sheet, in 16-unit UV space (pixel / 2).
POST = (0, 0, 4, 16)
BEAM = (4, 0, 16, 4)
PLANK = (4, 4, 16, 12)
LEVER = (4, 12, 8, 16)
ROPE = (12, 12, 16, 16)


def region(uv, w, h):
    """A face UV cut from a region, sized to the face (w x h model units), clamped to the region."""
    u0, v0, u1, v1 = uv
    return [u0, v0, min(u1, u0 + max(0.5, w / 4)), min(v1, v0 + max(0.5, h))]


def cube(frm, to, uv, rotation=None):
    w = to[0] - frm[0]
    h = to[1] - frm[1]
    d = to[2] - frm[2]
    faces = {
        "north": {"uv": region(uv, w, h), "texture": "#0"},
        "south": {"uv": region(uv, w, h), "texture": "#0"},
        "east": {"uv": region(uv, d, h), "texture": "#0"},
        "west": {"uv": region(uv, d, h), "texture": "#0"},
        "up": {"uv": region(uv, w, d), "texture": "#0"},
        "down": {"uv": region(uv, w, d), "texture": "#0"},
    }
    element = {"from": frm, "to": to, "faces": faces}
    if rotation:
        element["rotation"] = rotation
    return element


def model(elements, parent=None, particle="mcacrime:block/gallows", texture="mcacrime:block/gallows",
          render_type=None):
    out = {}
    if parent:
        out["parent"] = parent
    out["texture_size"] = [32, 32]
    if render_type:
        out["render_type"] = render_type
    out["textures"] = {"0": texture, "particle": particle}
    out["elements"] = elements
    return out


POST_EL = cube([6.5, 0, 13], [9.5, 16, 16], POST)


def gallows_lower(open_trap):
    plank = cube([2, 0, 2], [14, 1, 14], PLANK,
                 {"angle": -45, "axis": "x", "origin": [8, 0, 14]} if open_trap else None)
    brace = cube([5.5, 0, 12], [10.5, 2, 16], POST)
    return model([POST_EL, brace, plank])


def gallows_middle():
    rope = cube([7.6, 11, 7.6], [8.4, 16, 8.4], ROPE)
    loop_n = cube([7, 8, 7], [9, 9, 7.6], ROPE)
    loop_s = cube([7, 8, 8.4], [9, 9, 9], ROPE)
    loop_e = cube([8.4, 8, 7.6], [9, 11, 8.4], ROPE)
    loop_w = cube([7, 8, 7.6], [7.6, 11, 8.4], ROPE)
    return model([POST_EL, rope, loop_n, loop_s, loop_e, loop_w])


def gallows_upper():
    post = cube([6.5, 0, 13], [9.5, 12, 16], POST)
    beam = cube([7, 9, 2], [9, 12, 16], BEAM)
    brace = cube([7.25, 5, 10], [8.75, 6.5, 13], BEAM, {"angle": 45, "axis": "x", "origin": [8, 6, 12]})
    rope = cube([7.6, 0, 7.6], [8.4, 9, 8.4], ROPE)
    lever = cube([9.5, 3, 13.5], [11, 10, 15], LEVER)
    return model([post, beam, brace, rope, lever])


def gallows_item():
    els = [
        cube([7, 0, 12], [9, 16, 14], POST),
        cube([7, 14, 3], [9, 16, 14], BEAM),
        cube([7.7, 9, 4.6], [8.3, 14, 5.4], ROPE),
        cube([3, 0, 2], [13, 1, 12], PLANK),
    ]
    out = model(els, parent="block/block")
    return out


def snare(armed):
    texture = "mcacrime:block/cord_snare" if armed else "mcacrime:item/cord_snare"
    el = {"from": [0, 0.1, 0], "to": [16, 0.1, 16],
          "faces": {"up": {"uv": [0, 0, 16, 16], "texture": "#0"},
                    "down": {"uv": [0, 16, 16, 0], "texture": "#0"}}}
    return {"render_type": "minecraft:cutout",
            "textures": {"0": texture, "particle": texture},
            "elements": [el]}


ROT = {"north": 0, "east": 90, "south": 180, "west": 270}


def gallows_blockstate():
    variants = {}
    for facing, y in ROT.items():
        for trap in ("false", "true"):
            for part in ("lower", "middle", "upper"):
                name = {"lower": "gallows_lower_open" if trap == "true" else "gallows_lower",
                        "middle": "gallows_middle", "upper": "gallows_upper"}[part]
                entry = {"model": f"mcacrime:block/{name}"}
                if y:
                    entry["y"] = y
                variants[f"facing={facing},part={part},trap={trap}"] = entry
    return {"variants": variants}


def snare_blockstate():
    return {"variants": {"armed=false": {"model": "mcacrime:block/cord_snare"},
                         "armed=true": {"model": "mcacrime:block/cord_snare_armed"}}}


FILES = {
    ASSETS / "models/block/gallows_lower.json": lambda: gallows_lower(False),
    ASSETS / "models/block/gallows_lower_open.json": lambda: gallows_lower(True),
    ASSETS / "models/block/gallows_middle.json": gallows_middle,
    ASSETS / "models/block/gallows_upper.json": gallows_upper,
    ASSETS / "models/block/gallows_item.json": gallows_item,
    ASSETS / "models/item/gallows.json": lambda: {"parent": "mcacrime:block/gallows_item"},
    ASSETS / "blockstates/gallows.json": gallows_blockstate,
    ASSETS / "models/block/cord_snare.json": lambda: snare(False),
    ASSETS / "models/block/cord_snare_armed.json": lambda: snare(True),
    ASSETS / "blockstates/cord_snare.json": snare_blockstate,
}


def render(value):
    return json.dumps(value, indent=2) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    stale = []
    for path, build in FILES.items():
        text = render(build())
        if args.check:
            if not path.exists() or path.read_text(encoding="utf-8") != text:
                stale.append(path)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        print("wrote", path.relative_to(REPO))
    for path in stale:
        print("stale:", path.relative_to(REPO), file=sys.stderr)
    return 1 if stale else 0


if __name__ == "__main__":
    sys.exit(main())
