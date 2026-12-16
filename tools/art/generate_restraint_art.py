"""Draws the restraint art MCA: Crime authors itself, so the pixels are readable rather than merely present.

Every file this script writes is bucket (c) in `docs/0.7.5/PROVENANCE.md`: original MCA: Crime
work, under the same registry ids, with no upstream pixel copied into it.

What it writes:

  assets/mcacrime/textures/entity/restraint/handcuffs.png  worn cuffs, slim variant & chain links (32x32)
  assets/mcacrime/textures/entity/restraint/shackles.png   worn shackles, slim variant & chain links (32x32)

What it deliberately does not touch:

  assets/mcacrime/textures/item/restraint_cuffs.png        bucket (a), protected
  assets/mcacrime/textures/item/restraint_locked_cuffs.png bucket (a), protected

Those two are guarded by `ProtectedTextureHashTest` and are only ever *read* / sampled for palette
harmony so the worn cuffs match the icons a player holds.

Run by hand:

    python3 tools/art/generate_restraint_art.py            # rewrite the textures
    python3 tools/art/generate_restraint_art.py --check    # prove the committed files match

Minecraft unwraps a w x h x d box placed at texOffs(u, v) as:

    top    (u + d,         v)         w x d
    bottom (u + d + w,     v)         w x d
    east   (u,             v + d)     d x h
    north  (u + d,         v + d)     w x h
    west   (u + d + w,     v + d)     d x h
    south  (u + d + w + d, v + d)     w x h

Regions on the 32x32 sheet:
  - WIDE_BAND (0, 0, 20, 7): 5 x 2 x 5 band (wide arms & legs; side faces at rows y=5..6)
  - SLIM_BAND (0, 8, 18, 7): 4 x 2 x 5 band (slim arms; side faces at rows y=13..14)
  - CHAIN_STRIP (0, 16, 16, 4): interlocking 3D iron chain links with hollow cutouts for
    the dynamic crossed-quad chain bridge between wrists or ankles.
"""

import argparse
import sys
from pathlib import Path

from PIL import Image

REPO = Path(__file__).resolve().parents[2]
ENTITY_DIR = REPO / "src/main/resources/assets/mcacrime/textures/entity/restraint"

# Steel & iron palette sampled from restraint_cuffs.png and restraint_locked_cuffs.png.
STEEL_OUTLINE = (27, 27, 32, 255)
STEEL_DARK = (42, 42, 47, 255)
STEEL = (69, 69, 73, 255)
STEEL_LIT = (98, 98, 104, 255)
STEEL_HIGHLIGHT = (134, 134, 144, 255)
STEEL_SPEC = (176, 180, 190, 255)
BRASS_DARK = (146, 78, 8, 255)
BRASS = (207, 116, 8, 255)
BRASS_LIT = (229, 178, 46, 255)

CLEAR = (0, 0, 0, 0)

WIDE_BAND = (0, 0, 20, 7)     # 5 x 2 x 5 at texOffs(0, 0)
SLIM_BAND = (0, 8, 18, 7)     # 4 x 2 x 5 at texOffs(0, 8)
CHAIN_STRIP = (0, 16, 16, 4)  # 16 x 4 interlocking links


def _fill(image, box, colour):
    x, y, w, h = box
    for px in range(x, x + w):
        for py in range(y, y + h):
            image.putpixel((px, py), colour)


def _draw_band(image, x0, y0, w_box, d_box, base, top_face, lit_edge, dark_edge, rivet, keyhole):
    """Draws a crisp 3D-shaded w x 2 x d cuff band at texOffs(x0, y0)."""
    total_w = 2 * (w_box + d_box)
    # Top & bottom faces: rows y0 .. y0 + d_box - 1
    _fill(image, (x0 + d_box, y0, w_box, d_box), top_face)
    _fill(image, (x0 + d_box + w_box, y0, w_box, d_box), dark_edge)
    # Subtle rim highlight on outer edges of top face
    for dx in range(w_box):
        image.putpixel((x0 + d_box + dx, y0), lit_edge)
        image.putpixel((x0 + d_box + dx, y0 + d_box - 1), base)

    # Visible side faces: rows y0 + d_box (top bevel) and y0 + d_box + 1 (bottom shadow)
    sy_top = y0 + d_box
    sy_bot = y0 + d_box + 1
    for dx in range(total_w):
        # Corner vertical seam lines get slightly darker bevel
        seam = dx in (0, d_box, d_box + w_box, 2 * d_box + w_box)
        image.putpixel((x0 + dx, sy_top), base if seam else lit_edge)
        image.putpixel((x0 + dx, sy_bot), dark_edge if not seam else STEEL_OUTLINE)

    # Front face (north): x0 + d_box .. x0 + d_box + w_box - 1
    front_mid = x0 + d_box + w_box // 2
    if keyhole is not None:
        # Brass lockplate + keyhole slot on front of handcuffs
        image.putpixel((front_mid, sy_top), keyhole)
        image.putpixel((front_mid, sy_bot), STEEL_OUTLINE)
        if w_box >= 5:
            image.putpixel((front_mid - 1, sy_top), BRASS)
            image.putpixel((front_mid + 1, sy_top), BRASS)
            image.putpixel((front_mid - 1, sy_bot), BRASS_DARK)
            image.putpixel((front_mid + 1, sy_bot), BRASS_DARK)
    else:
        image.putpixel((front_mid, sy_top), rivet)

    # Side & back rivets (east, west, south centers)
    east_mid = x0 + d_box // 2
    west_mid = x0 + d_box + w_box + d_box // 2
    south_mid = x0 + 2 * d_box + w_box + w_box // 2
    for rx in (east_mid, west_mid, south_mid):
        image.putpixel((rx, sy_top), rivet)
        image.putpixel((rx, sy_bot), base)


def _draw_chain_strip(image, rim, hi, shadow):
    """Draws 4 repeating interlocking iron chain links across 16x4 with hollow centers."""
    x0, y0, w, h = CHAIN_STRIP
    _fill(image, CHAIN_STRIP, CLEAR)
    # Pattern repeating every 4 pixels horizontally: open ring link + flat edge-on connector link
    for lx in range(0, w, 4):
        # Outer link ring: 3x4 with 1x2 hollow interior cutout
        for dx in range(3):
            image.putpixel((x0 + lx + dx, y0), hi if dx < 2 else rim)
            image.putpixel((x0 + lx + dx, y0 + 3), shadow)
        image.putpixel((x0 + lx, y0 + 1), hi)
        image.putpixel((x0 + lx, y0 + 2), rim)
        image.putpixel((x0 + lx + 2, y0 + 1), rim)
        image.putpixel((x0 + lx + 2, y0 + 2), shadow)
        # Middle connector bar at dx=3 linking to the next ring
        image.putpixel((x0 + lx + 3, y0 + 1), hi)
        image.putpixel((x0 + lx + 3, y0 + 2), shadow)


def worn_handcuffs():
    """Forged dark steel handcuffs with brass lockplate and heavy interlocking links."""
    image = Image.new("RGBA", (32, 32), CLEAR)
    _draw_band(image, 0, 0, 5, 5, STEEL, STEEL_DARK, STEEL_HIGHLIGHT, STEEL_DARK, BRASS_LIT, BRASS_LIT)
    _draw_band(image, 0, 8, 4, 5, STEEL, STEEL_DARK, STEEL_HIGHLIGHT, STEEL_DARK, BRASS_LIT, BRASS_LIT)
    _draw_chain_strip(image, STEEL_LIT, STEEL_SPEC, STEEL_DARK)
    return image


def worn_shackles():
    """Paler iron shackles with simple steel rivets and lighter links."""
    image = Image.new("RGBA", (32, 32), CLEAR)
    _draw_band(image, 0, 0, 5, 5, STEEL_LIT, STEEL, STEEL_SPEC, STEEL, STEEL_SPEC, None)
    _draw_band(image, 0, 8, 4, 5, STEEL_LIT, STEEL, STEEL_SPEC, STEEL, STEEL_SPEC, None)
    _draw_chain_strip(image, STEEL_HIGHLIGHT, STEEL_SPEC, STEEL)
    return image


TARGETS = [
    (lambda: ENTITY_DIR / "handcuffs.png", worn_handcuffs),
    (lambda: ENTITY_DIR / "shackles.png", worn_shackles),
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true",
                        help="verify the committed PNGs match this script instead of rewriting them")
    args = parser.parse_args()

    ENTITY_DIR.mkdir(parents=True, exist_ok=True)
    failures = []
    for path_of, draw in TARGETS:
        path = path_of()
        image = draw()
        if args.check:
            if not path.exists():
                failures.append(f"missing: {path.relative_to(REPO)}")
                continue
            committed = Image.open(path).convert("RGBA")
            if committed.tobytes() != image.tobytes() or committed.size != image.size:
                failures.append(f"differs: {path.relative_to(REPO)}")
        else:
            image.save(path)
            print(f"wrote {path.relative_to(REPO)}")

    if args.check:
        if failures:
            for failure in failures:
                print(failure, file=sys.stderr)
            return 1
        print("every authored restraint texture matches this script")
    return 0


if __name__ == "__main__":
    sys.exit(main())
