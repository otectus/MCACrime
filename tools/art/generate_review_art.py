"""Draws the art the 0.8.0 review adds: the field guide, the guard badge, the cord snare and the gallows.

Every pixel here is original MCA: Crime work (bucket (c) in docs/0.7.5/PROVENANCE.md): each colour is
either stated outright below or shared with MCA: Crime's aged-oak carpentry palette, so the gallows,
cord snare, pillory, and guillotine read as matching village craftsmanship.

Run by hand, like the other author tools. The build must work on a machine with no Python, so the PNGs
are committed art:

    python3 tools/art/generate_review_art.py            # rewrite the textures
    python3 tools/art/generate_review_art.py --check    # prove the committed files match

What it writes:

  assets/mcacrime/textures/item/field_guide.png   16x16
  assets/mcacrime/textures/item/guard_badge.png   16x16
  assets/mcacrime/textures/item/cord_snare.png    16x16
  assets/mcacrime/textures/block/cord_snare.png   16x16  (top face of the placed snare; cutout)
  assets/mcacrime/textures/block/gallows.png      32x32  (one sheet; the UV regions are listed in gallows())
"""

import argparse
import sys
from pathlib import Path

from PIL import Image

REPO = Path(__file__).resolve().parents[2]
TEX = REPO / "src/main/resources/assets/mcacrime/textures"

CLEAR = (0, 0, 0, 0)

# Aged medieval oak carpentry palette, shared across gallows, cord snare, pillory, guillotine, and bunk.
WOOD_DARK = (54, 36, 22, 255)
WOOD_SHADE = (74, 50, 30, 255)
WOOD = (98, 68, 41, 255)
WOOD_MID = (120, 85, 52, 255)
WOOD_LIGHT = (142, 103, 64, 255)
WOOD_LIT = (164, 122, 78, 255)

# Rope: hemp, stated.
ROPE_DARK = (112, 86, 52, 255)
ROPE = (168, 136, 88, 255)
ROPE_LIT = (206, 178, 124, 255)

# Book leather and page edge, stated.
LEATHER_DARK = (58, 30, 22, 255)
LEATHER = (96, 48, 32, 255)
LEATHER_LIT = (128, 68, 44, 255)
PAGE = (232, 224, 198, 255)
PAGE_SHADE = (196, 186, 158, 255)

# Gold, stated.
GOLD_DARK = (138, 96, 18, 255)
GOLD = (214, 168, 46, 255)
GOLD_LIT = (252, 222, 120, 255)

IRON_DARK = (60, 60, 66, 255)
IRON = (120, 120, 128, 255)


def _img(w, h):
    return Image.new("RGBA", (w, h), CLEAR)


def _rect(im, x0, y0, x1, y1, colour):
    """Fills the inclusive rectangle (x0, y0)-(x1, y1)."""
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            im.putpixel((x, y), colour)


def _px(im, points, colour):
    for x, y in points:
        im.putpixel((x, y), colour)


def field_guide():
    im = _img(16, 16)
    # pages, visible on the right and bottom edge
    _rect(im, 4, 2, 13, 14, PAGE)
    _rect(im, 4, 14, 13, 14, PAGE_SHADE)
    _rect(im, 13, 3, 13, 13, PAGE_SHADE)
    # cover
    _rect(im, 2, 1, 12, 13, LEATHER)
    _rect(im, 2, 1, 12, 1, LEATHER_LIT)
    _rect(im, 2, 1, 2, 13, LEATHER_DARK)   # spine edge
    _rect(im, 3, 1, 3, 13, LEATHER_DARK)
    _rect(im, 2, 13, 12, 13, LEATHER_DARK)
    _rect(im, 12, 1, 12, 13, LEATHER_DARK)
    # spine bands
    _px(im, [(3, 4), (3, 10)], GOLD_DARK)
    # gold shield emblem
    _rect(im, 6, 4, 10, 4, GOLD_LIT)
    _rect(im, 6, 5, 10, 7, GOLD)
    _rect(im, 7, 8, 9, 8, GOLD)
    _px(im, [(8, 9)], GOLD)
    _px(im, [(6, 5), (6, 6), (6, 7), (7, 8), (8, 9), (9, 8), (10, 5), (10, 6), (10, 7)], GOLD_DARK)
    _px(im, [(8, 5), (8, 6), (8, 7)], LEATHER_DARK)  # the shield's dividing line
    return im


def guard_badge():
    im = _img(16, 16)
    star = [
        "......#.......",
        ".....###......",
        ".....###......",
        "##############",
        ".############.",
        "..##########..",
        "...########...",
        "...########...",
        "..####..####..",
        "..###....###..",
        ".###......###.",
        ".##........##.",
    ]
    for dy, row in enumerate(star):
        for dx, ch in enumerate(row):
            if ch == "#":
                im.putpixel((1 + dx, 2 + dy), GOLD)
    # outline: any gold pixel touching clear space darkens
    base = im.copy()
    for y in range(16):
        for x in range(16):
            if base.getpixel((x, y)) != GOLD:
                continue
            edge = any(
                not (0 <= x + ox < 16 and 0 <= y + oy < 16) or base.getpixel((x + ox, y + oy)) == CLEAR
                for ox, oy in ((1, 0), (-1, 0), (0, 1), (0, -1)))
            if edge:
                im.putpixel((x, y), GOLD_DARK)
    # highlight and centre stud
    _px(im, [(7, 3), (7, 4), (5, 6), (6, 6)], GOLD_LIT)
    _rect(im, 7, 7, 8, 8, IRON)
    _px(im, [(8, 8)], IRON_DARK)
    return im


def _loop(im, cx, cy, r, dark, base, lit):
    """A rope ring of radius r, two pixels thick, twisted (alternating light and dark)."""
    import math
    for i in range(96):
        a = 2 * math.pi * i / 96
        for t in (0.0, 0.9):
            x = int(round(cx + (r - t) * math.cos(a)))
            y = int(round(cy + (r - t) * math.sin(a)))
            if 0 <= x < im.width and 0 <= y < im.height:
                twist = (i // 6) % 2
                im.putpixel((x, y), lit if twist == 0 and t == 0.0 else base if twist == 0 else dark)


def cord_snare_item():
    im = _img(16, 16)
    _loop(im, 7.5, 9.0, 5.0, ROPE_DARK, ROPE, ROPE_LIT)
    # the stake the loop is pegged to
    _rect(im, 12, 1, 13, 8, WOOD)
    _rect(im, 12, 1, 12, 8, WOOD_LIGHT)
    _px(im, [(12, 9), (13, 9)], WOOD_DARK)
    _px(im, [(11, 5), (10, 6)], ROPE)  # the tie from stake to loop
    return im


def cord_snare_block():
    im = _img(16, 16)
    _loop(im, 7.5, 7.5, 6.0, ROPE_DARK, ROPE, ROPE_LIT)
    # the peg, seen from above
    _rect(im, 13, 1, 14, 2, WOOD_DARK)
    _px(im, [(13, 1)], WOOD_LIGHT)
    _px(im, [(12, 3), (11, 4)], ROPE)
    return im


def gallows():
    """One 32x32 sheet.

    UV regions (pixels; the model divides by 2 for its 16-unit UV space):
      post grain   (0, 0)-(7, 31)    vertical posts and the beam's ends
      beam grain   (8, 0)-(31, 7)    the horizontal crossbeam and the platform's rim
      planks       (8, 8)-(31, 23)   the trap platform
      rope         (0, 24)-(7, 31) is inside the post region's bottom; rope uses (24, 24)-(31, 31)
      lever        (8, 24)-(15, 31)
    """
    im = _img(32, 32)
    # posts: vertical grain
    for y in range(32):
        for x in range(8):
            shade = (WOOD, WOOD_MID, WOOD_SHADE, WOOD, WOOD_MID, WOOD_LIGHT, WOOD, WOOD_SHADE)[x]
            if (y * 7 + x * 3) % 11 == 0:
                shade = WOOD_DARK
            im.putpixel((x, y), shade)
    # beam: horizontal grain
    for y in range(8):
        for x in range(8, 32):
            shade = (WOOD_LIGHT, WOOD, WOOD_MID, WOOD, WOOD_SHADE, WOOD, WOOD_MID, WOOD_DARK)[y]
            if (x * 5 + y * 3) % 13 == 0:
                shade = WOOD_SHADE
            im.putpixel((x, y), shade)
    # planks: three boards with gaps
    for y in range(8, 24):
        for x in range(8, 32):
            board = (y - 8) // 5
            edge = (y - 8) % 5 == 4
            base = (WOOD_LIGHT, WOOD_LIT, WOOD_LIGHT, WOOD)[board % 4]
            im.putpixel((x, y), WOOD_DARK if edge else base)
        if (y - 8) % 5 != 4:
            for nail_x in (10, 29):
                im.putpixel((nail_x, y), IRON_DARK if (y - 8) % 5 == 2 else im.getpixel((nail_x, y)))
    # lever: a short handle with an iron band
    _rect(im, 8, 24, 15, 31, WOOD_SHADE)
    _rect(im, 10, 24, 13, 31, WOOD)
    _rect(im, 10, 28, 13, 29, IRON)
    # rope: twisted, vertical
    for y in range(24, 32):
        for x in range(24, 32):
            twist = (x + y) % 4
            im.putpixel((x, y), (ROPE_LIT, ROPE, ROPE, ROPE_DARK)[twist])
    return im


OUTPUTS = {
    TEX / "item/field_guide.png": field_guide,
    TEX / "item/guard_badge.png": guard_badge,
    TEX / "item/cord_snare.png": cord_snare_item,
    TEX / "block/cord_snare.png": cord_snare_block,
    TEX / "block/gallows.png": gallows,
}


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="fail if a committed file differs")
    args = parser.parse_args()
    stale = []
    for path, draw in OUTPUTS.items():
        image = draw()
        if args.check:
            if not path.exists() or list(Image.open(path).convert("RGBA").getdata()) != list(image.getdata()):
                stale.append(path)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        image.save(path)
        print("wrote", path.relative_to(REPO))
    if stale:
        for path in stale:
            print("stale:", path.relative_to(REPO), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
