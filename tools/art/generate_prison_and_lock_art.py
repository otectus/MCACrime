"""Draws the 35 original MCA: Crime textures replacing all Cuffed-origin artwork (0.9.1).

Every pixel produced by this script is original MCA: Crime work authored from scratch against
the mod's own UV layouts and medieval prison palette (no Cuffed source file is opened or sampled).
Running this script deterministically regenerates all 35 files, and `--check` proves that the
committed PNGs match this generator pixel for pixel.

What it writes (35 PNGs total):
  Blocks (17):
    textures/block/reinforced_stone.png                    16x16
    textures/block/reinforced_stone_top.png                16x16
    textures/block/reinforced_smooth_stone.png             16x16
    textures/block/chiseled_reinforced_stone.png           16x16
    textures/block/chiseled_reinforced_stone_top.png       16x16
    textures/block/chiseled_reinforced_stone_bottom.png    16x16
    textures/block/reinforced_bars_top.png                 16x16 cutout
    textures/block/reinforced_bars_middle.png              16x16 cutout
    textures/block/reinforced_bars_bottom.png              16x16 cutout
    textures/block/reinforced_bars_gapped.png              16x16 cutout
    textures/block/cell_door_top.png                       16x16 cutout
    textures/block/cell_door_bottom.png                    16x16 cutout
    textures/block/safe_closed.png                         32x32
    textures/block/safe_open.png                           32x32
    textures/block/bunk.png                                48x48 cutout
    textures/block/pillory.png                             32x32
    textures/block/guillotine.png                          32x32 cutout
  Entity worn restraint sheets (2):
    textures/entity/restraint/bundle.png                   64x64
    textures/entity/restraint/duck_tape.png                32x32
  Mob effect icon (1):
    textures/mob_effect/restrained.png                     18x18
  Items (15):
    textures/item/cell_door.png                            16x16
    textures/item/key.png                                  16x16
    textures/item/handcuffs_key.png                        16x16
    textures/item/shackles_key.png                         16x16
    textures/item/key_ring_0.png                           16x16
    textures/item/key_ring_1.png                           16x16
    textures/item/key_ring.png                             16x16
    textures/item/key_ring_3.png                           16x16
    textures/item/key_ring_4.png                           16x16
    textures/item/key_mold.png                             16x16
    textures/item/baked_key_mold.png                       16x16
    textures/item/lockpick.png                             16x16
    textures/item/creative_key.png                         16x16
    textures/item/creative_bind_breaker.png                16x16
    textures/item/creative_restraint_cutter.png            16x16

Run by hand from the repository root:
    python3 tools/art/generate_prison_and_lock_art.py
    python3 tools/art/generate_prison_and_lock_art.py --check
"""

import argparse
import io
import sys
from pathlib import Path

from PIL import Image

REPO = Path(__file__).resolve().parents[2]
TEX = REPO / "src/main/resources/assets/mcacrime/textures"

CLEAR = (0, 0, 0, 0)

# ---------------------------------------------------------------------------
# Shared original MCA: Crime material palettes (harmonized with lamp, cuffs,
# padlock, duck_tape, and review carpentry).
# ---------------------------------------------------------------------------

# Dark prison ashlar stone (matches reinforced_lamp.png warm/dark iron border)
STONE_DEEP = (40, 38, 43, 255)
STONE_MORTAR = (52, 50, 56, 255)
STONE_SHADOW = (66, 64, 71, 255)
STONE_DARK = (78, 76, 84, 255)
STONE_MID = (94, 92, 100, 255)
STONE_LIGHT = (110, 108, 116, 255)
STONE_HI = (128, 125, 133, 255)

# Wrought iron & tempered steel
IRON_OUT = (24, 26, 32, 255)
IRON_DARK = (42, 45, 54, 255)
IRON_SHADOW = (58, 62, 74, 255)
IRON_MID = (82, 87, 100, 255)
IRON_LIT = (112, 118, 134, 255)
IRON_HIGH = (144, 151, 166, 255)
IRON_SPEC = (188, 195, 210, 255)
IRON_GLINT = (224, 229, 238, 255)

# Burnished brass / bronze hardware
BRASS_OUT = (58, 34, 10, 255)
BRASS_DARK = (102, 62, 16, 255)
BRASS_MID = (156, 102, 24, 255)
BRASS_LIT = (206, 148, 42, 255)
BRASS_HI = (238, 192, 74, 255)
BRASS_GLINT = (252, 226, 134, 255)

# Aged medieval oak carpentry (shared with generate_review_art.py)
WOOD_DARK = (54, 36, 22, 255)
WOOD_SHADE = (74, 50, 30, 255)
WOOD = (98, 68, 41, 255)
WOOD_MID = (120, 85, 52, 255)
WOOD_LIGHT = (142, 103, 64, 255)
WOOD_LIT = (164, 122, 78, 255)

# Coarse burlap / hemp (bundle hood, rope cinch, bunk bedding)
BURLAP_OUT = (46, 32, 22, 255)
BURLAP_DARK = (72, 52, 36, 255)
BURLAP_SHADE = (96, 70, 48, 255)
BURLAP = (122, 92, 62, 255)
BURLAP_LIGHT = (148, 114, 78, 255)
BURLAP_LIT = (172, 138, 98, 255)

ROPE_DARK = (112, 86, 52, 255)
ROPE = (168, 136, 88, 255)
ROPE_LIT = (206, 178, 124, 255)

# Prison bedding: unbleached linen pillow + coarse charcoal-brown wool blanket
LINEN_DARK = (116, 108, 96, 255)
LINEN_MID = (148, 139, 124, 255)
LINEN_LIT = (178, 170, 152, 255)
LINEN_HI = (202, 194, 176, 255)

WOOL_DARK = (62, 50, 44, 255)
WOOL_SHADE = (80, 65, 58, 255)
WOOL_MID = (98, 82, 74, 255)
WOOL_LIT = (116, 98, 88, 255)
WOOL_STRIPE = (132, 92, 66, 255)

# Slate-blue cloth duct tape (harmonized with textures/item/duck_tape.png)
TAPE_DARK = (43, 45, 70, 255)
TAPE_SHADE = (64, 73, 112, 255)
TAPE_MID = (92, 101, 142, 255)
TAPE_LIT = (132, 139, 174, 255)
TAPE_HI = (172, 178, 204, 255)
TAPE_SPEC = (208, 212, 228, 255)

# Blood stains for bloody guillotine blade
BLOOD_DARK = (74, 10, 14, 255)
BLOOD_MID = (128, 18, 22, 255)
BLOOD_FRESH = (178, 32, 34, 255)
BLOOD_GLINT = (212, 64, 58, 255)

# Clay & kiln-fired terracotta key molds
CLAY_OUT = (46, 50, 58, 255)
CLAY_DEEP = (68, 74, 86, 255)
CLAY_DARK = (96, 104, 118, 255)
CLAY_MID = (128, 136, 150, 255)
CLAY_LIT = (158, 166, 180, 255)
CLAY_HI = (188, 194, 206, 255)

TERRA_OUT = (58, 24, 16, 255)
TERRA_DEEP = (92, 38, 22, 255)
TERRA_DARK = (134, 58, 34, 255)
TERRA_MID = (174, 84, 50, 255)
TERRA_LIT = (206, 114, 74, 255)
TERRA_HI = (228, 146, 102, 255)

# Leather (lockpick handle & safe shelf)
LEATHER_OUT = (38, 22, 14, 255)
LEATHER_DARK = (68, 40, 24, 255)
LEATHER_MID = (102, 62, 36, 255)
LEATHER_LIT = (136, 86, 52, 255)

# Amethyst crystal + royal gold (Magistrate creative items)
GEM_OUT = (46, 18, 76, 255)
GEM_DARK = (86, 36, 134, 255)
GEM_MID = (138, 66, 198, 255)
GEM_LIT = (188, 120, 238, 255)
GEM_GLINT = (236, 196, 255, 255)

GOLD_DARK = (146, 94, 14, 255)
GOLD_MID = (212, 154, 30, 255)
GOLD_LIT = (248, 208, 72, 255)
GOLD_GLINT = (255, 240, 168, 255)

# Safe open interior vault shadow & glinting coins
VAULT_VOID = (16, 17, 22, 255)
VAULT_DARK = (24, 26, 33, 255)
VAULT_BACK = (34, 37, 46, 255)


# ---------------------------------------------------------------------------
# Deterministic pixel helpers
# ---------------------------------------------------------------------------

def _img(w, h):
    return Image.new("RGBA", (w, h), CLEAR)


def _px(im, x, y, colour):
    if 0 <= x < im.width and 0 <= y < im.height:
        im.putpixel((x, y), colour)


def _rect(im, x0, y0, x1, y1, colour):
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            _px(im, x, y, colour)


def _grid(im, rows, palette, ox=0, oy=0):
    for dy, row in enumerate(rows):
        for dx, ch in enumerate(row):
            if ch in palette:
                _px(im, ox + dx, oy + dy, palette[ch])


def _encode_png(im):
    buf = io.BytesIO()
    im.save(buf, "PNG", optimize=False, compress_level=9)
    return buf.getvalue()


# ---------------------------------------------------------------------------
# 1. Reinforced Masonry Blocks (6 x 16x16 opaque)
# ---------------------------------------------------------------------------

STONE_PAL = {
    "0": STONE_DEEP,
    "1": STONE_MORTAR,
    "2": STONE_SHADOW,
    "3": STONE_DARK,
    "4": STONE_MID,
    "5": STONE_LIGHT,
    "6": STONE_HI,
    "r": IRON_DARK,
    "R": IRON_LIT,
    "s": IRON_HIGH,
    "x": IRON_OUT,
}


def reinforced_stone():
    """Two uniform 7px courses of dressed dark prison stone with 1px mortar seams and iron rivets."""
    im = _img(16, 16)
    rows = [
        "6666666166666661",
        "5s444321554443s1",
        "5r454321545443r1",
        "4444332144434331",
        "4434322143433321",
        "3333222133322221",
        "2222221122222211",
        "1111111011111110",
        "6665666666655661",
        "443s5544433r5421",
        "432r5454432r4321",
        "3321444333224321",
        "3221434332223221",
        "2221333222222221",
        "2211222222222211",
        "1110111111111110",
    ]
    _grid(im, rows, STONE_PAL)
    return im


def reinforced_stone_top():
    """Dressed fortress cap stone with subtle ashlar center score and iron corner dowels."""
    im = _img(16, 16)
    rows = [
        "6666666666666651",
        "6555555555555542",
        "65s044444444s032",
        "65r244444444r232",
        "5444444344444332",
        "5444434443444322",
        "5444344444343322",
        "5444443114444322",
        "5444344113443322",
        "4443444444434222",
        "4434443444343222",
        "4344344434433222",
        "43s033333333s021",
        "33r222222222r111",
        "2222222222222110",
        "1111111111111000",
    ]
    _grid(im, rows, STONE_PAL)
    return im


def reinforced_smooth_stone():
    """Smooth monumental dressed prison slab with chamfered rim and four flush iron bolts."""
    im = _img(16, 16)
    rows = [
        "6666666666666651",
        "6555555555555542",
        "6533333333333332",
        "6534444444444332",
        "5434s14444s14322",
        "5434r24444r24322",
        "5434444444444322",
        "5434444444443322",
        "5434444444433322",
        "4434444444333222",
        "4334s14443s13222",
        "4334r24443r23222",
        "4333333333333221",
        "3322222222222211",
        "2222222222222110",
        "1111111111111000",
    ]
    _grid(im, rows, STONE_PAL)
    return im


def chiseled_reinforced_stone():
    """Carved gothic prison frieze with recessed diamond-and-ironwork crest."""
    im = _img(16, 16)
    rows = [
        "6666666666666651",
        "5555555555555542",
        "0000000000000000",
        "5431000000001321",
        "4320566666650221",
        "4320611R1R100221",
        "4320515101500221",
        "4320511s6s100221",
        "4320511s5s100221",
        "4320514101400221",
        "3320511R1R100211",
        "3220222222220111",
        "2211000000001111",
        "5555555555555542",
        "3333333333333321",
        "1111111111111110",
    ]
    _grid(im, rows, STONE_PAL)
    return im


def chiseled_reinforced_stone_top():
    """Concentric stepped prison keystone with central iron-studded boss."""
    im = _img(16, 16)
    rows = [
        "6666666666666651",
        "6555555555555542",
        "6500000000000032",
        "6505555555554032",
        "6505444444434032",
        "5405400000034022",
        "540540sR65033022",
        "540430R543033022",
        "5404305432022022",
        "540430432r022022",
        "4304300000022021",
        "4304333333222021",
        "4302222222222021",
        "3300000000000011",
        "3222222222222211",
        "1000000000000000",
    ]
    _grid(im, rows, STONE_PAL)
    return im


def chiseled_reinforced_stone_bottom():
    """Quadrant-channeled heavy foundation cap stone."""
    im = _img(16, 16)
    rows = [
        "6666666666666651",
        "6555555555555542",
        "6500000000000032",
        "6506554065544032",
        "5405443054433022",
        "5405432054332022",
        "5404332043322022",
        "5400000000000022",
        "5400000000000022",
        "4305543065443021",
        "4305433054332021",
        "4304332043322021",
        "3303222032221011",
        "3200000000000011",
        "2222222222222211",
        "0000000000000000",
    ]
    _grid(im, rows, STONE_PAL)
    return im


# ---------------------------------------------------------------------------
# 2. Wrought-Iron Bars & Cell Door (6 block PNGs + 1 item PNG)
#
# CRITICAL BAR COLUMN INVARIANT:
#   Multipart bar models slice `post` at uv x=[7..9] and `side` at [0..8]/[8..16].
#   All vertical bars sit ONLY at columns x in {0, 3, 4, 7, 8, 11, 12, 15}.
#   Gaps x in {1, 2, 5, 6, 9, 10, 13, 14} stay transparent where open!
# ---------------------------------------------------------------------------

def _draw_iron_bar_col(im, x, y0, y1, seam_left=False):
    """Shade a smooth cylindrical vertical iron bar column (left=lit, right=shadow)."""
    for y in range(y0, y1 + 1):
        if seam_left:
            # Smooth cylindrical highlight with subtle hammer variation
            c = IRON_HIGH if y % 4 != 2 else IRON_LIT
        else:
            c = IRON_DARK if y % 5 == 0 else IRON_SHADOW
        _px(im, x, y, c)


def _draw_iron_bars_span(im, y0, y1):
    # Paired bars: (3,4), (7,8), (11,12), plus wrap-around pair (15,0)
    for lx, rx in ((3, 4), (7, 8), (11, 12), (15, 0)):
        _draw_iron_bar_col(im, lx, y0, y1, seam_left=True)
        _draw_iron_bar_col(im, rx, y0, y1, seam_left=False)


def _draw_iron_rail(im, y, tone="mid"):
    """Full 16px horizontal wrought-iron cross-rail with riveted collars over bar columns."""
    for x in range(16):
        if tone == "hi":
            c = IRON_HIGH if x % 3 != 1 else IRON_LIT
        elif tone == "dark":
            c = IRON_DARK if x % 3 != 0 else IRON_SHADOW
        else:
            c = IRON_MID
        _px(im, x, y, c)
    # Clean collar specular & shadow at bar intersections
    for bx in (3, 7, 11, 15):
        _px(im, bx, y, IRON_SPEC if tone != "dark" else IRON_LIT)
    for bx in (0, 4, 8, 12):
        _px(im, bx, y, IRON_OUT if tone == "dark" else IRON_DARK)


def reinforced_bars_top():
    im = _img(16, 16)
    _draw_iron_bars_span(im, 0, 15)
    _draw_iron_rail(im, 0, "hi")
    _draw_iron_rail(im, 2, "mid")
    _draw_iron_rail(im, 4, "dark")
    # Crisp shadow/collar under rail at y=5 on bars
    for bx in (3, 7, 11, 15):
        _px(im, bx, 1, IRON_HIGH)
        _px(im, bx, 3, IRON_HIGH)
        _px(im, bx, 5, IRON_LIT)
    return im


def reinforced_bars_middle():
    im = _img(16, 16)
    _draw_iron_bars_span(im, 0, 15)
    # Forged mid-joint tie-collar strictly inside bar columns at y=7..8
    for bx in (3, 7, 11, 15):
        _px(im, bx, 7, IRON_SPEC)
        _px(im, bx, 8, IRON_MID)
    for bx in (0, 4, 8, 12):
        _px(im, bx, 7, IRON_MID)
        _px(im, bx, 8, IRON_OUT)
    return im


def reinforced_bars_bottom():
    im = _img(16, 16)
    _draw_iron_bars_span(im, 0, 15)
    _draw_iron_rail(im, 2, "hi")
    _draw_iron_rail(im, 3, "dark")
    _draw_iron_rail(im, 11, "mid")
    _draw_iron_rail(im, 15, "dark")
    return im


def reinforced_bars_gapped():
    """Bars with riveted pass-through feeding window (x=2..13, y=3..12 transparent)."""
    im = _img(16, 16)
    _draw_iron_bars_span(im, 0, 0)
    _draw_iron_bars_span(im, 14, 14)
    _draw_iron_rail(im, 1, "hi")
    _draw_iron_rail(im, 2, "dark")
    _draw_iron_rail(im, 13, "hi")
    _draw_iron_rail(im, 15, "dark")
    # Solid side stiles along x=0..1 and x=14..15
    for y in range(1, 16):
        _px(im, 0, y, IRON_DARK)
        _px(im, 1, y, IRON_HIGH if y % 4 != 2 else IRON_LIT)
        _px(im, 14, y, IRON_LIT if y % 4 != 2 else IRON_MID)
        _px(im, 15, y, IRON_DARK)
    for ry in (2, 7, 13):
        _px(im, 1, ry, IRON_SPEC)
        _px(im, 14, ry, IRON_SPEC)
    return im


def _door_stile_and_bars(im, y0, y1):
    """Draw the opaque left/right door stiles (x=0..1, 14..15) and smooth vertical bars."""
    for y in range(y0, y1 + 1):
        _px(im, 0, y, IRON_DARK)
        _px(im, 1, y, IRON_HIGH if y % 5 != 2 else IRON_LIT)
        _px(im, 14, y, IRON_LIT if y % 5 != 3 else IRON_MID)
        _px(im, 15, y, IRON_DARK)
    _draw_iron_bar_col(im, 4, y0, y1, seam_left=True)
    _draw_iron_bar_col(im, 5, y0, y1, seam_left=False)
    _draw_iron_bar_col(im, 8, y0, y1, seam_left=True)
    _draw_iron_bar_col(im, 9, y0, y1, seam_left=False)
    _draw_iron_bar_col(im, 12, y0, y1, seam_left=True)


def cell_door_top():
    """Upper half of fortified wrought-iron barred cell door (x=0..1,14..15 opaque!)."""
    im = _img(16, 16)
    _door_stile_and_bars(im, 0, 15)
    _draw_iron_rail(im, 0, "hi")
    _draw_iron_rail(im, 1, "mid")
    _draw_iron_rail(im, 2, "dark")
    _draw_iron_rail(im, 15, "mid")
    # Raised brass & iron lock housing top half at x=11..15, y=13..15
    _rect(im, 11, 13, 15, 15, IRON_SHADOW)
    _rect(im, 12, 13, 14, 15, BRASS_MID)
    _px(im, 12, 13, BRASS_HI)
    _px(im, 13, 13, BRASS_LIT)
    _px(im, 14, 13, BRASS_DARK)
    _px(im, 11, 14, IRON_HIGH)
    _px(im, 15, 14, IRON_OUT)
    _px(im, 13, 14, IRON_OUT)
    _px(im, 13, 15, IRON_OUT)
    for hy in (4, 5, 11, 12):
        _px(im, 0, hy, IRON_MID)
        _px(im, 1, hy, IRON_SPEC if hy in (4, 11) else IRON_DARK)
    return im


def cell_door_bottom():
    """Lower half of fortified wrought-iron barred cell door (x=0..1,14..15 opaque!)."""
    im = _img(16, 16)
    _door_stile_and_bars(im, 0, 15)
    _draw_iron_rail(im, 0, "mid")
    # Lock housing lower half at x=11..15, y=0..2
    _rect(im, 11, 0, 15, 2, IRON_SHADOW)
    _rect(im, 12, 0, 14, 1, BRASS_MID)
    _px(im, 12, 0, BRASS_LIT)
    _px(im, 14, 1, BRASS_DARK)
    _px(im, 13, 0, IRON_OUT)
    _px(im, 13, 1, IRON_OUT)
    _px(im, 11, 2, IRON_DARK)
    _px(im, 12, 2, IRON_MID)
    _px(im, 13, 2, IRON_MID)
    _px(im, 14, 2, IRON_DARK)
    _px(im, 15, 2, IRON_OUT)
    # Heavy riveted kick-plate at bottom (y=12..15)
    _draw_iron_rail(im, 12, "hi")
    for y in (13, 14):
        for x in range(16):
            c = IRON_MID if (x + y) % 3 != 0 else IRON_SHADOW
            if x in (0, 15):
                c = IRON_OUT
            elif x == 1:
                c = IRON_LIT
            _px(im, x, y, c)
    for rx in (2, 6, 10, 13):
        _px(im, rx, 13, IRON_SPEC)
        _px(im, rx, 14, IRON_DARK)
    _draw_iron_rail(im, 15, "dark")
    for hy in (4, 5, 10, 11):
        _px(im, 0, hy, IRON_MID)
        _px(im, 1, hy, IRON_SPEC if hy in (4, 10) else IRON_DARK)
    return im


def item_cell_door():
    """16x16 inventory sprite for mcacrime:cell_door."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT,
        "d": IRON_DARK,
        "s": IRON_SHADOW,
        "m": IRON_MID,
        "l": IRON_LIT,
        "h": IRON_HIGH,
        "g": IRON_SPEC,
        "B": BRASS_LIT,
        "b": BRASS_DARK,
    }
    rows = [
        "...oooooooooo...",
        "...ohhhlllldo...",
        "...ol.h.m.hdo...",
        "...ol.m.s.mdo...",
        "...ol.h.m.hdo...",
        "...ol.m.s.mdo...",
        "...ol.h.m.hdo...",
        "...oglllmmBbo...",
        "...ommmssdbbo...",
        "...ol.h.m.hdo...",
        "...ol.m.s.mdo...",
        "...ol.h.m.hdo...",
        "...oghhllllmo...",
        "...olmmssmmmo...",
        "...odddssdddo...",
        "...oooooooooo...",
    ]
    _grid(im, rows, pal)
    return im


# ---------------------------------------------------------------------------
# 3. Multi-UV Prison Furniture & Detention Sheets
# ---------------------------------------------------------------------------

def _bevel_plate(im, x0, y0, w, h, rivets=True):
    """Draw a dark wrought-iron armor plate with recessed face and corner rivets."""
    x1, y1 = x0 + w - 1, y0 + h - 1
    _rect(im, x0, y0, x1, y1, IRON_MID)
    _rect(im, x0, y0, x1, y0, IRON_OUT)
    _rect(im, x0, y1, x1, y1, IRON_OUT)
    _rect(im, x0, y0, x0, y1, IRON_OUT)
    _rect(im, x1, y0, x1, y1, IRON_OUT)
    if w >= 5 and h >= 5:
        _rect(im, x0 + 1, y0 + 1, x1 - 1, y0 + 1, IRON_HIGH)
        _rect(im, x0 + 1, y0 + 1, x0 + 1, y1 - 1, IRON_LIT)
        _rect(im, x0 + 1, y1 - 1, x1 - 1, y1 - 1, IRON_DARK)
        _rect(im, x1 - 1, y0 + 1, x1 - 1, y1 - 1, IRON_DARK)
        _rect(im, x0 + 2, y0 + 2, x1 - 2, y1 - 2, IRON_SHADOW)
        for py in range(y0 + 3, y1 - 2):
            for px in range(x0 + 3, x1 - 2):
                _px(im, px, py, IRON_MID if (px + py * 2) % 7 != 0 else IRON_SHADOW)
        _rect(im, x0 + 2, y0 + 2, x1 - 2, y0 + 2, IRON_DARK)
        _rect(im, x0 + 2, y0 + 2, x0 + 2, y1 - 2, IRON_DARK)
        _rect(im, x0 + 2, y1 - 2, x1 - 2, y1 - 2, IRON_LIT)
        _rect(im, x1 - 2, y0 + 2, x1 - 2, y1 - 2, IRON_LIT)
    if rivets and w >= 7 and h >= 7:
        for rx, ry in ((x0 + 2, y0 + 2), (x1 - 2, y0 + 2), (x0 + 2, y1 - 2), (x1 - 2, y1 - 2)):
            _px(im, rx, ry, IRON_SPEC)


def _safe_base_shell(im):
    """Common shell plates on safe_closed and safe_open (32x32, uv*2)."""
    _bevel_plate(im, 0, 0, 14, 16)
    _bevel_plate(im, 14, 0, 12, 14)
    _bevel_plate(im, 0, 16, 12, 16)
    _rect(im, 5, 17, 6, 30, IRON_LIT)
    _rect(im, 6, 17, 6, 30, IRON_DARK)
    for ry in (19, 23, 27):
        _px(im, 5, ry, IRON_SPEC)


def safe_closed():
    """32x32 forged medieval iron & brass vault safe (closed)."""
    im = _img(32, 32)
    _safe_base_shell(im)
    _bevel_plate(im, 12, 16, 12, 16, rivets=False)
    _rect(im, 14, 18, 21, 29, IRON_MID)
    _rect(im, 14, 18, 21, 18, IRON_HIGH)
    _rect(im, 14, 18, 14, 29, IRON_LIT)
    _rect(im, 14, 29, 21, 29, IRON_DARK)
    _rect(im, 21, 18, 21, 29, IRON_DARK)
    for hy in (19, 20, 26, 27):
        _px(im, 13, hy, IRON_SPEC if hy in (19, 26) else IRON_DARK)
        _px(im, 14, hy, IRON_HIGH if hy in (19, 26) else IRON_SHADOW)
    _rect(im, 16, 20, 19, 22, BRASS_MID)
    _px(im, 16, 20, BRASS_HI)
    _px(im, 17, 20, BRASS_LIT)
    _px(im, 19, 22, BRASS_DARK)
    _px(im, 18, 20, IRON_OUT)
    _px(im, 18, 21, IRON_OUT)
    _rect(im, 17, 24, 19, 28, IRON_HIGH)
    _rect(im, 16, 25, 20, 27, IRON_HIGH)
    _px(im, 16, 24, IRON_OUT)
    _px(im, 20, 24, IRON_OUT)
    _px(im, 16, 28, IRON_OUT)
    _px(im, 20, 28, IRON_OUT)
    _px(im, 18, 26, BRASS_HI)
    for sx, sy in ((17, 25), (19, 25), (17, 27), (19, 27)):
        _px(im, sx, sy, IRON_OUT)
    return im


def safe_open():
    """32x32 forged medieval iron & brass vault safe (open cavity with shelf & glint)."""
    im = _img(32, 32)
    _safe_base_shell(im)
    _bevel_plate(im, 12, 16, 12, 16, rivets=False)
    _rect(im, 14, 18, 21, 29, VAULT_VOID)
    _rect(im, 15, 19, 20, 28, VAULT_DARK)
    _rect(im, 16, 20, 19, 27, VAULT_BACK)
    # Four front vault-jamb rivets
    for rx, ry in ((13, 17), (22, 17), (13, 30), (22, 30)):
        _px(im, rx, ry, IRON_SPEC)
    # Right-jamb locking bolt mortises
    _px(im, 21, 20, IRON_LIT)
    _px(im, 21, 21, IRON_DARK)
    _px(im, 21, 26, IRON_LIT)
    _px(im, 21, 27, IRON_DARK)
    # Interior oak shelf divider at y=24
    _rect(im, 15, 24, 20, 24, WOOD_MID)
    _px(im, 15, 24, WOOD_LIGHT)
    _px(im, 20, 24, WOOD_DARK)
    # Subtle glinting gold coin stack & silver ingot
    _px(im, 17, 22, BRASS_LIT)
    _px(im, 18, 23, BRASS_HI)
    _px(im, 17, 23, BRASS_DARK)
    _px(im, 16, 27, IRON_LIT)
    _px(im, 17, 27, IRON_HIGH)
    _px(im, 18, 27, IRON_MID)
    return im


def bunk():
    """48x48 hanging iron-and-oak prison bunk with wool blanket, linen pillow, and chains."""
    im = _img(48, 48)

    # 1. Bed frame top/bottom (0..15, 0..15)
    _rect(im, 0, 0, 15, 15, WOOD_SHADE)
    for y in range(2, 14):
        if y % 3 == 1:
            _rect(im, 2, y, 13, y, WOOD_DARK)
        else:
            for x in range(2, 14):
                c = WOOD_LIGHT if (x + y * 2) % 5 == 0 else (WOOD_MID if y % 3 == 2 else WOOD)
                _px(im, x, y, c)
    _rect(im, 0, 0, 15, 1, IRON_MID)
    _rect(im, 0, 14, 15, 15, IRON_MID)
    _rect(im, 0, 0, 1, 15, IRON_MID)
    _rect(im, 14, 0, 15, 15, IRON_MID)
    _rect(im, 0, 0, 15, 0, IRON_HIGH)
    _rect(im, 0, 0, 0, 15, IRON_LIT)
    _rect(im, 0, 15, 15, 15, IRON_OUT)
    _rect(im, 15, 0, 15, 15, IRON_OUT)
    for rx, ry in ((1, 1), (14, 1), (1, 14), (14, 14)):
        _px(im, rx, ry, IRON_SPEC)

    # 2. Frame aprons (0..15, 16..19) & (0..15, 20..23)
    for y0 in (16, 20):
        _rect(im, 0, y0, 15, y0, IRON_HIGH)
        _rect(im, 0, y0 + 1, 15, y0 + 2, IRON_MID)
        _rect(im, 0, y0 + 3, 15, y0 + 3, IRON_OUT)
        for rx in (1, 5, 10, 14):
            _px(im, rx, y0 + 1, IRON_SPEC)
            _px(im, rx, y0 + 2, IRON_DARK)

    # 3. Cutout wall-suspension chain (16..31, 0..15)
    chain_links = [
        (30, 1, False), (29, 2, True), (27, 4, False), (26, 5, True),
        (24, 7, False), (23, 8, True), (21, 10, False), (20, 11, True),
        (18, 13, False), (17, 14, True),
    ]
    for lx, ly, hollow in chain_links:
        if hollow:
            for dx, dy, c in (
                (-1, -1, IRON_DARK), (0, -1, IRON_HIGH), (1, -1, IRON_DARK),
                (-1, 0, IRON_LIT), (1, 0, IRON_MID),
                (-1, 1, IRON_DARK), (0, 1, IRON_SHADOW), (1, 1, IRON_OUT),
            ):
                _px(im, lx + dx, ly + dy, c)
        else:
            _px(im, lx, ly, IRON_SPEC)
            _px(im, lx + 1, ly - 1, IRON_MID)
            _px(im, lx - 1, ly + 1, IRON_DARK)
    _px(im, 31, 0, IRON_OUT)
    _px(im, 31, 1, IRON_DARK)
    _px(im, 16, 15, IRON_OUT)

    # 4. Mattress top: head half (17..31, 18..31) & foot half (32..46, 18..31)
    for y in range(18, 32):
        for x in range(17, 47):
            if x <= 23:
                if y in (18, 31):
                    c = LINEN_DARK
                elif x == 17 or x == 23 or y == 19 or y == 30:
                    c = LINEN_MID if (x + y) % 2 == 0 else LINEN_DARK
                elif 20 <= x <= 21 and 22 <= y <= 27:
                    c = LINEN_HI
                elif x == 20 and y in (21, 28):
                    c = LINEN_MID
                else:
                    c = LINEN_LIT if (x + y) % 3 != 0 else LINEN_HI
            elif x in (24, 25):
                c = LINEN_MID if x == 25 else LINEN_HI
                if y in (18, 31):
                    c = LINEN_DARK
            elif x == 26:
                # Fold shadow seam under turned-back sheet cuff
                c = WOOL_DARK
            else:
                edge = y in (18, 31) or x == 46
                if edge:
                    c = WOOL_DARK
                elif x in (41, 42):
                    c = WOOL_STRIPE if (x + y) % 2 == 0 else WOOL_SHADE
                else:
                    weave = (x * 3 + y * 5) % 7
                    c = WOOL_LIT if weave == 0 else (WOOL_SHADE if weave in (2, 5) else WOOL_MID)
                    if y in (22, 27) and x % 2 == 0:
                        c = WOOL_SHADE
            _px(im, x, y, c)

    # 5. Mattress side strips
    for x in range(3, 17):
        _px(im, x, 28, LINEN_HI if x % 3 != 0 else LINEN_LIT)
        _px(im, x, 29, WOOL_DARK if x % 4 == 0 else LINEN_DARK)
    for x in range(2, 17):
        if x <= 8:
            _px(im, x, 30, LINEN_LIT)
            _px(im, x, 31, LINEN_DARK)
        elif x <= 10:
            _px(im, x, 30, LINEN_HI)
            _px(im, x, 31, WOOL_SHADE)
        else:
            _px(im, x, 30, WOOL_LIT if x % 2 == 0 else WOOL_MID)
            _px(im, x, 31, WOOL_DARK)
        if x in (11, 12):
            _px(im, x, 32, WOOL_STRIPE)
            _px(im, x, 33, WOOL_DARK)
        else:
            _px(im, x, 32, WOOL_MID if x % 2 == 0 else WOOL_LIT)
            _px(im, x, 33, WOOL_DARK)

    return im


def pillory():
    """32x32 aged-oak & wrought-iron pillory stocks and guillotine frame sheet."""
    im = _img(32, 32)
    wood_ramp = (WOOD_DARK, WOOD_SHADE, WOOD, WOOD_MID, WOOD_LIGHT, WOOD_LIT)

    # 1. Upright timber posts (x=10..19, y=0..23)
    for y in range(24):
        for x in range(10, 20):
            base = (2, 3, 4, 3, 2, 1, 3, 4, 2, 1)[x - 10]
            if (y * 5 + x * 3) % 13 == 0:
                base = max(0, base - 1)
            elif (y * 7 + x) % 17 == 0:
                base = min(5, base + 1)
            if y in (0, 8, 23):
                base = min(base, 1)
            _px(im, x, y, wood_ramp[base])
    for by in (4, 13, 20):
        for bx in (11, 14, 17):
            _px(im, bx, by, IRON_LIT)
            _px(im, bx, by + 1, IRON_DARK)

    # 2. Horizontal top crossbeam (x=20..31, y=0..5)
    for y in range(6):
        for x in range(20, 32):
            if x in (20, 21, 30, 31):
                c = IRON_HIGH if y == 0 else (IRON_OUT if y == 5 else (IRON_LIT if (x + y) % 2 == 0 else IRON_MID))
            else:
                idx = (5, 4, 3, 2, 1, 0)[y]
                if (x * 3 + y * 5) % 11 == 0:
                    idx = max(0, idx - 1)
                c = wood_ramp[idx]
            _px(im, x, y, c)
    _px(im, 20, 2, IRON_SPEC)
    _px(im, 31, 2, IRON_SPEC)
    _px(im, 25, 2, IRON_LIT)
    _px(im, 26, 2, IRON_DARK)
    _px(im, 25, 4, IRON_OUT)

    # 3. Horizontal pillory yokes & guide channel (x=0..9, y=0..11) + caps (x=4..9, y=12..15)
    for y in range(12):
        for x in range(10):
            idx = (4, 3, 2, 4, 3, 1, 4, 3, 2, 3, 1, 0)[y]
            if (x * 5 + y * 3) % 11 == 0:
                idx = max(0, idx - 1)
            _px(im, x, y, wood_ramp[idx])
    _rect(im, 0, 0, 0, 11, WOOD_DARK)
    for y in range(8, 22):
        _px(im, 0, y, IRON_MID if y % 3 == 0 else IRON_DARK)
    _px(im, 1, 2, IRON_LIT)
    _px(im, 1, 3, IRON_DARK)
    _px(im, 8, 2, IRON_LIT)
    _px(im, 8, 3, IRON_DARK)
    for y in range(12, 16):
        for x in range(4, 10):
            ring = 1 if x in (4, 9) or y in (12, 15) else (4 if x in (6, 7) and y in (13, 14) else 3)
            _px(im, x, y, wood_ramp[ring])
    for x in range(2, 8):
        _px(im, x, 5, WOOD_DARK)
        _px(im, x, 11, WOOD_DARK)
    return im


def _draw_guillotine_blade(im, ox, oy, bloody=False):
    """Draw a 12x11 smooth forged-steel oblique guillotine blade block at (ox, oy)."""
    _rect(im, ox, oy, ox + 11, oy, IRON_DARK)
    for x in range(ox + 1, ox + 11):
        _px(im, x, oy, IRON_SHADOW if x % 2 == 0 else IRON_MID)

    max_dy = (6, 6, 7, 7, 8, 8, 9, 9, 9, 10, 10, 10)
    for dx in range(12):
        limit = max_dy[dx]
        for dy in range(1, limit + 1):
            x = ox + dx
            y = oy + dy
            if dx == 0:
                c = IRON_LIT if dy < limit else IRON_HIGH
            elif dx == 11:
                c = IRON_DARK if dy < limit else IRON_HIGH
            elif dy == limit:
                c = IRON_GLINT if dx >= 4 else IRON_SPEC
            elif dy == limit - 1:
                c = IRON_SPEC if dx >= 3 else IRON_HIGH
            elif dy == 1:
                c = IRON_DARK
            else:
                # Subtle sleek diagonal polish sheen across blade face
                band = (dx + dy)
                if band in (5, 6, 12):
                    c = IRON_HIGH
                elif band in (7, 13):
                    c = IRON_LIT
                elif dy == 2:
                    c = IRON_SHADOW
                else:
                    c = IRON_MID
            _px(im, x, y, c)

    for rx in (ox + 2, ox + 9):
        _px(im, rx, oy + 2, IRON_GLINT)
        _px(im, rx, oy + 3, IRON_OUT)

    if bloody:
        for dx in range(12):
            limit = max_dy[dx]
            _px(im, ox + dx, oy + limit, BLOOD_FRESH if dx % 3 != 0 else BLOOD_GLINT)
            _px(im, ox + dx, oy + limit - 1, BLOOD_MID if dx % 2 == 0 else BLOOD_DARK)
            if dx in (2, 3, 6, 7, 8, 10):
                _px(im, ox + dx, oy + limit - 2, BLOOD_DARK if dx % 2 == 0 else BLOOD_MID)
            if dx in (3, 7, 10):
                _px(im, ox + dx, oy + limit - 3, BLOOD_MID)
            if dx == 7:
                _px(im, ox + dx, oy + limit - 4, BLOOD_DARK)


def guillotine():
    """32x32 guillotine blade, suspension straps, and weighted crosshead sheet."""
    im = _img(32, 32)

    # 1. Weighted crosshead for block models (0..11, 0..1)
    _rect(im, 0, 0, 11, 1, WOOD_MID)
    _rect(im, 0, 0, 11, 0, WOOD_LIGHT)
    _rect(im, 0, 1, 11, 1, WOOD_DARK)
    for x in (0, 1, 10, 11):
        _px(im, x, 0, IRON_HIGH)
        _px(im, x, 1, IRON_DARK)
    for rx in (3, 8):
        _px(im, rx, 0, IRON_LIT)
        _px(im, rx, 1, IRON_OUT)

    # 2. Forged suspension straps for block models (2..4, 2..7)
    for y in range(2, 8):
        _px(im, 2, y, IRON_HIGH if y % 2 == 0 else IRON_LIT)
        _px(im, 3, y, IRON_MID)
        _px(im, 4, y, IRON_DARK)
        if y in (3, 6):
            _px(im, 2, y, IRON_SPEC)
            _px(im, 3, y, IRON_OUT)

    # 3. Weighted crosshead for item model (0..17, 7..9)
    _rect(im, 0, 7, 17, 7, WOOD_LIT)
    _rect(im, 0, 8, 17, 8, WOOD_MID)
    _rect(im, 0, 9, 17, 9, IRON_DARK)
    for x in (0, 1, 12, 13, 16, 17):
        _px(im, x, 7, IRON_HIGH)
        _px(im, x, 8, IRON_MID)
        _px(im, x, 9, IRON_OUT)
    for rx in (4, 9, 15):
        _px(im, rx, 8, IRON_SPEC)

    # 4. Clean block blade (0..11, 9..19) & Bloody block blade (12..23, 9..19)
    _draw_guillotine_blade(im, 0, 9, bloody=False)
    _draw_guillotine_blade(im, 12, 9, bloody=True)

    # 5. Item model clean blade (1..12, 21..31; east/west edge x=0, 22..31)
    _draw_guillotine_blade(im, 1, 21, bloody=False)
    for y in range(22, 29):
        _px(im, 0, y, IRON_LIT)

    # 6. Item model suspension straps (29..31, 26..31)
    for y in range(26, 32):
        _px(im, 29, y, IRON_HIGH if y % 2 == 0 else IRON_LIT)
        _px(im, 30, y, IRON_MID)
        _px(im, 31, y, IRON_DARK)

    return im


# ---------------------------------------------------------------------------
# 4. Entity Worn Restraint Sheets (2 PNGs) + Status Effect Icon (18x18)
# ---------------------------------------------------------------------------

def worn_bundle():
    """64x64 woven burlap sack hood (9x9x9 box at texOffs(0, 0), bottom clear)."""
    im = _img(64, 64)

    for y in range(0, 9):
        for x in range(9, 18):
            dist = abs(x - 13) + abs(y - 4)
            if dist <= 1:
                c = BURLAP_DARK
            elif (x - 13) * (y - 4) % 3 == 0:
                c = BURLAP_SHADE
            elif dist <= 3:
                c = BURLAP_LIT if y < 4 else BURLAP_LIGHT
            else:
                c = BURLAP if (x + y) % 2 == 0 else BURLAP_LIGHT
            _px(im, x, y, c)
    _px(im, 13, 4, ROPE)

    for y in range(9, 18):
        for x in range(0, 36):
            if y == 17 and (x % 3 == 1 or x in (0, 8, 9, 17, 18, 26, 27, 35)):
                continue
            if y == 15:
                twist = x % 4
                c = ROPE_LIT if twist == 0 else (ROPE_DARK if twist == 2 else ROPE)
                _px(im, x, y, c)
                continue
            if x in (0, 8, 9, 17, 18, 26, 27, 35):
                c = BURLAP_OUT if y % 2 == 0 else BURLAP_DARK
                _px(im, x, y, c)
                continue
            # Organic vertical cloth fold pleat + subtle burlap weft
            fold = (x % 9) in (3, 6)
            weft = (x + y * 3) % 5 == 0
            c = BURLAP_SHADE if (fold and y > 10) else (BURLAP_LIGHT if not weft else BURLAP)
            if y in (14, 16):
                c = BURLAP_SHADE if (x + y) % 3 != 0 else BURLAP_DARK
            elif y == 9:
                c = BURLAP_LIT if not fold else BURLAP_LIGHT
            if 11 <= x <= 15 and 11 <= y <= 13:
                c = BURLAP_SHADE if (x in (11, 15) and y == 11) else BURLAP
            _px(im, x, y, c)
    for px, py in ((21, 11), (22, 11), (21, 12), (22, 12)):
        _px(im, px, py, BURLAP_LIT if (px + py) % 2 == 0 else BURLAP_LIGHT)
    for sx, sy in ((21, 10), (22, 13), (20, 12), (23, 11)):
        _px(im, sx, sy, BURLAP_OUT)

    return im


def _tape_strip(im, x0, y0, w, light_edge=True):
    """Draw a smooth 2px-tall slate-blue cloth tape wrap with subtle specular folds."""
    for dx in range(w):
        x = x0 + dx
        if dx == 0 or dx == w - 1:
            _px(im, x, y0, TAPE_MID)
            _px(im, x, y0 + 1, TAPE_DARK)
        elif dx % 6 == 2:
            _px(im, x, y0, TAPE_SPEC if light_edge else TAPE_HI)
            _px(im, x, y0 + 1, TAPE_LIT)
        elif dx % 6 == 3:
            _px(im, x, y0, TAPE_HI if light_edge else TAPE_LIT)
            _px(im, x, y0 + 1, TAPE_MID)
        else:
            _px(im, x, y0, TAPE_LIT if light_edge else TAPE_MID)
            _px(im, x, y0 + 1, TAPE_SHADE if dx % 4 == 0 else TAPE_MID)


def worn_duck_tape():
    """32x32 worn duct tape sheet matching RestraintModels.tapeHead/Arms/Legs."""
    im = _img(32, 32)
    _tape_strip(im, 2, 6, 11, light_edge=True)
    _px(im, 2, 6, TAPE_SHADE)
    _px(im, 2, 7, TAPE_DARK)
    _px(im, 12, 6, TAPE_SHADE)
    _px(im, 12, 7, TAPE_DARK)
    _tape_strip(im, 0, 14, 20, light_edge=True)
    _tape_strip(im, 0, 18, 20, light_edge=True)
    _tape_strip(im, 0, 20, 14, light_edge=False)
    _tape_strip(im, 0, 30, 22, light_edge=True)
    return im


def effect_restrained():
    """18x18 native Minecraft status effect icon for mcacrime:restrained."""
    im = _img(18, 18)
    pal = {
        "o": IRON_OUT,
        "d": IRON_DARK,
        "s": IRON_SHADOW,
        "m": IRON_MID,
        "l": IRON_LIT,
        "h": IRON_HIGH,
        "g": IRON_SPEC,
        "B": BRASS_HI,
        "b": BRASS_MID,
        "r": BRASS_DARK,
    }
    rows = [
        "..................",
        "..................",
        "...oooo....oooo...",
        "..ohhglo..ohhglo..",
        ".ohg..mloohg..mlo.",
        ".ol....mool....mo.",
        ".om....sdol....so.",
        "..od..sdo.od..sdo.",
        "...odBbo...odBbo..",
        "....obro....obro..",
        ".....ooh....ooh...",
        ".....olmo..olmo...",
        "......oodooodo....",
        ".......ooghgo.....",
        "........oooo......",
        "..................",
        "..................",
        "..................",
    ]
    _grid(im, rows, pal)
    return im


# ---------------------------------------------------------------------------
# 5. Keys, Key Rings, Key Molds, Lockpick & Operator Items (14 x 16x16)
# ---------------------------------------------------------------------------

def item_key():
    """16x16 standard wrought-iron warded block-lock key with clover bow."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "s": IRON_SHADOW,
        "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
        "B": BRASS_LIT, "b": BRASS_DARK,
    }
    rows = [
        "................",
        "..........ooooo.",
        ".........oghhgho",
        ".........ohlmmmo",
        "........ohlmdooo",
        ".......ohlmdoo..",
        "......ohBbd.....",
        "....ooglbo......",
        "..ooghglmo......",
        ".oghh.ohmdo.....",
        ".ol....omdo.....",
        ".om.o..omdo.....",
        ".odsmoohmdo.....",
        "..oddmmddo......",
        "...oooooo.......",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_handcuffs_key():
    """16x16 brass & steel handcuff barrel key (pairs with restraint_locked_cuffs)."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "m": IRON_MID,
        "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
        "k": BRASS_OUT, "R": BRASS_DARK, "B": BRASS_MID,
        "Y": BRASS_LIT, "G": BRASS_HI, "W": BRASS_GLINT,
    }
    rows = [
        "................",
        "..........oooo..",
        ".........ogghho.",
        ".........olmooo.",
        "........ohlmo...",
        ".......ohlmdo...",
        "......ohBBdo....",
        "......kGWGYo....",
        "....kkGYBGYk....",
        "...kWGYo.oBRk...",
        "..kGYk....kBYk..",
        "..kGk......kBk..",
        "..kBYk....kBRk..",
        "...kBYBYYBRRk...",
        "....kkkkkkkk....",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_shackles_key():
    """16x16 heavy cold-forged prison turnkey with square bow & double-warded bit."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "s": IRON_SHADOW,
        "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
    }
    rows = [
        "................",
        "..........ooooo.",
        ".........oghhgho",
        "........ohlmdmho",
        "........ohlmdodo",
        ".......ohllmdoo.",
        "......ohllmdo...",
        "..oooohhhmdo....",
        ".oghhllmmmdo....",
        ".ohlo..omdo.....",
        ".olmo..omdo.....",
        ".omsdooosdo.....",
        ".odssdddsdo.....",
        "..oooooooo......",
        "................",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def _base_ring():
    """Shared split wrought-iron key ring loop (16x16)."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "s": IRON_SHADOW,
        "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
    }
    rows = [
        "................",
        ".....ooooo......",
        "...oogghhho.....",
        "..oghlmmmlho....",
        ".oghlmooolmho...",
        ".ohdm....omlmo..",
        ".olmo.....omdo..",
        ".olmo.....omdo..",
        ".omdo.....osdo..",
        ".odmo....omddo..",
        "..odmmoooomdo...",
        "...odmmmmdoo....",
        "....oooooo......",
        "................",
        "................",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def _draw_mini_key(im, pts, pal):
    for x, y, k in pts:
        _px(im, x, y, pal[k])


def item_key_ring_0():
    return _base_ring()


def item_key_ring_1():
    im = _base_ring()
    pal = {"o": IRON_OUT, "d": IRON_DARK, "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC}
    _draw_mini_key(im, [
        (9, 9, "o"), (10, 9, "h"), (11, 9, "o"),
        (9, 10, "o"), (10, 10, "g"), (11, 10, "l"), (12, 10, "o"),
        (10, 11, "o"), (11, 11, "h"), (12, 11, "m"), (13, 11, "o"),
        (11, 12, "o"), (12, 12, "l"), (13, 12, "d"), (14, 12, "o"),
        (12, 13, "o"), (13, 13, "h"), (14, 13, "m"), (15, 13, "o"),
        (12, 14, "o"), (13, 14, "d"), (14, 14, "o"),
    ], pal)
    return im


def item_key_ring_2():
    """key_ring.png (2 keys: steel + brass)."""
    im = item_key_ring_1()
    pal = {"o": BRASS_OUT, "d": BRASS_DARK, "m": BRASS_MID, "l": BRASS_LIT, "h": BRASS_HI}
    _draw_mini_key(im, [
        (4, 10, "o"), (5, 10, "h"), (6, 10, "o"),
        (3, 11, "o"), (4, 11, "l"), (5, 11, "m"), (6, 11, "o"),
        (2, 12, "o"), (3, 12, "h"), (4, 12, "d"), (5, 12, "o"),
        (1, 13, "o"), (2, 13, "l"), (3, 13, "m"), (4, 13, "o"),
        (1, 14, "o"), (2, 14, "d"), (3, 14, "o"),
    ], pal)
    return im


def item_key_ring_3():
    im = item_key_ring_2()
    pal = {"o": IRON_OUT, "d": IRON_DARK, "m": IRON_SHADOW, "l": IRON_MID, "h": IRON_HIGH}
    _draw_mini_key(im, [
        (7, 10, "o"), (8, 10, "h"), (9, 10, "o"),
        (7, 11, "o"), (8, 11, "l"), (9, 11, "m"), (10, 11, "o"),
        (7, 12, "o"), (8, 12, "h"), (9, 12, "d"), (10, 12, "o"),
        (7, 13, "o"), (8, 13, "l"), (9, 13, "m"), (10, 13, "o"),
        (7, 14, "o"), (8, 14, "d"), (9, 14, "o"),
    ], pal)
    return im


def item_key_ring_4():
    im = item_key_ring_3()
    pal = {"o": BRASS_OUT, "d": BRASS_DARK, "m": BRASS_MID, "l": BRASS_LIT, "h": BRASS_HI}
    _draw_mini_key(im, [
        (11, 7, "o"), (12, 7, "h"), (13, 7, "o"),
        (11, 8, "o"), (12, 8, "l"), (13, 8, "m"), (14, 8, "o"),
        (12, 9, "o"), (13, 9, "h"), (14, 9, "d"), (15, 9, "o"),
        (13, 10, "o"), (14, 10, "m"), (15, 10, "o"),
    ], pal)
    return im


def _key_mold_tablet(pal):
    """Angled clay/terracotta impression tablet with crisp diagonal key cavity."""
    im = _img(16, 16)
    rows = [
        "................",
        ".......ooooo....",
        ".....oohhhlloo..",
        "....ohllmmmlldo.",
        "...ohlmmm00mmdo.",
        "..ohlmmm01mmmdo.",
        ".ohlmmm01mmmmdo.",
        ".ohmm001mmmmddo.",
        ".omm01m0mmmdddo.",
        ".omm0110mmdddo..",
        "..odm00mmmddo...",
        "..oddmmmdddo....",
        "...ommmdddo.....",
        "....oddddo......",
        ".....oooo.......",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_key_mold():
    pal = {
        "o": CLAY_OUT, "d": CLAY_DARK, "m": CLAY_MID, "l": CLAY_LIT, "h": CLAY_HI,
        "0": CLAY_OUT, "1": CLAY_DEEP, "2": CLAY_DARK,
    }
    return _key_mold_tablet(pal)


def item_baked_key_mold():
    pal = {
        "o": TERRA_OUT, "d": TERRA_DARK, "m": TERRA_MID, "l": TERRA_LIT, "h": TERRA_HI,
        "0": TERRA_OUT, "1": TERRA_DEEP, "2": TERRA_DARK,
    }
    return _key_mold_tablet(pal)


def item_lockpick():
    """16x16 thief's leather-wrapped hook lockpick with brass ferrule."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
        "k": LEATHER_OUT, "D": LEATHER_DARK, "M": LEATHER_MID, "L": LEATHER_LIT,
        "B": BRASS_LIT, "b": BRASS_DARK,
    }
    rows = [
        "................",
        "..........oooo..",
        ".........oghgho.",
        "........ohmo.odo",
        "........odo...o.",
        ".......ohdo.....",
        "......ogmo......",
        ".....ogmo.......",
        "....oBbo........",
        "...kLbo.........",
        "..kLMk..........",
        ".kLMDk..........",
        ".kMDk...........",
        ".kDk............",
        "..k.............",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_creative_key():
    """16x16 gilded royal magistrate master key with amethyst core and crown teeth."""
    im = _img(16, 16)
    pal = {
        "o": BRASS_OUT, "d": GOLD_DARK, "m": GOLD_MID, "l": GOLD_LIT, "g": GOLD_GLINT,
        "P": GEM_OUT, "a": GEM_DARK, "A": GEM_MID, "v": GEM_LIT, "w": GEM_GLINT,
    }
    rows = [
        "................",
        "..........ooooo.",
        ".........ogllggo",
        "........olmmldmo",
        "........olmomdoo",
        ".......oglmmdoo.",
        "......oglmmdo...",
        ".....ogmmdo.....",
        "....ogmdo.......",
        "..ooPAAPo.......",
        ".oPAvwAPo.......",
        ".oPvwwAPo.......",
        ".oPAaAAPo.......",
        "..ooPPPo........",
        "................",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_creative_bind_breaker():
    """16x16 gilded & amethyst Magistrate seal-breaker mallet."""
    im = _img(16, 16)
    pal = {
        "o": BRASS_OUT, "d": GOLD_DARK, "m": GOLD_MID, "l": GOLD_LIT, "g": GOLD_GLINT,
        "P": GEM_OUT, "a": GEM_DARK, "A": GEM_MID, "v": GEM_LIT, "w": GEM_GLINT,
        "k": WOOD_DARK, "K": WOOD,
    }
    rows = [
        "................",
        ".......oooo.....",
        "......oglllo....",
        ".....ogPAAPmo...",
        "....oglvwvAPmo..",
        ".....omPAaAAPmo.",
        "......omlmmllmo.",
        "......oKoommmdo.",
        ".....oKko..ooo..",
        "....oKko........",
        "...oKko.........",
        "..oKko..........",
        ".olmo...........",
        ".odo............",
        "..o.............",
        "................",
    ]
    _grid(im, rows, pal)
    return im


def item_creative_restraint_cutter():
    """16x16 forged steel & gilded-amethyst heavy restraint shears."""
    im = _img(16, 16)
    pal = {
        "o": IRON_OUT, "d": IRON_DARK, "m": IRON_MID, "l": IRON_LIT, "h": IRON_HIGH, "g": IRON_SPEC,
        "B": BRASS_OUT, "G": GOLD_LIT, "M": GOLD_MID, "D": GOLD_DARK,
        "P": GEM_OUT, "A": GEM_MID, "v": GEM_LIT, "w": GEM_GLINT,
    }
    rows = [
        "................",
        ".........ooo....",
        "........ohgho...",
        ".......ohmdo.ooo",
        "......ohlmo.ogho",
        ".....ohmdo.ohmdo",
        "....ooPwoohlmo..",
        "...oGAvPoimdo...",
        "..oGMGooPwo.....",
        ".oGMDo..ooGMo...",
        ".oMDo....oGMDo..",
        ".oDo......oDGo..",
        "..o........oo...",
        "................",
        "................",
        "................",
    ]
    pal["i"] = IRON_MID
    _grid(im, rows, pal)
    return im


# ---------------------------------------------------------------------------
# Target manifest (35 PNGs)
# ---------------------------------------------------------------------------

TARGETS = {
    TEX / "block/reinforced_stone.png": reinforced_stone,
    TEX / "block/reinforced_stone_top.png": reinforced_stone_top,
    TEX / "block/reinforced_smooth_stone.png": reinforced_smooth_stone,
    TEX / "block/chiseled_reinforced_stone.png": chiseled_reinforced_stone,
    TEX / "block/chiseled_reinforced_stone_top.png": chiseled_reinforced_stone_top,
    TEX / "block/chiseled_reinforced_stone_bottom.png": chiseled_reinforced_stone_bottom,
    TEX / "block/reinforced_bars_top.png": reinforced_bars_top,
    TEX / "block/reinforced_bars_middle.png": reinforced_bars_middle,
    TEX / "block/reinforced_bars_bottom.png": reinforced_bars_bottom,
    TEX / "block/reinforced_bars_gapped.png": reinforced_bars_gapped,
    TEX / "block/cell_door_top.png": cell_door_top,
    TEX / "block/cell_door_bottom.png": cell_door_bottom,
    TEX / "item/cell_door.png": item_cell_door,
    TEX / "block/safe_closed.png": safe_closed,
    TEX / "block/safe_open.png": safe_open,
    TEX / "block/bunk.png": bunk,
    TEX / "block/pillory.png": pillory,
    TEX / "block/guillotine.png": guillotine,
    TEX / "entity/restraint/bundle.png": worn_bundle,
    TEX / "entity/restraint/duck_tape.png": worn_duck_tape,
    TEX / "mob_effect/restrained.png": effect_restrained,
    TEX / "item/key.png": item_key,
    TEX / "item/handcuffs_key.png": item_handcuffs_key,
    TEX / "item/shackles_key.png": item_shackles_key,
    TEX / "item/key_ring_0.png": item_key_ring_0,
    TEX / "item/key_ring_1.png": item_key_ring_1,
    TEX / "item/key_ring.png": item_key_ring_2,
    TEX / "item/key_ring_3.png": item_key_ring_3,
    TEX / "item/key_ring_4.png": item_key_ring_4,
    TEX / "item/key_mold.png": item_key_mold,
    TEX / "item/baked_key_mold.png": item_baked_key_mold,
    TEX / "item/lockpick.png": item_lockpick,
    TEX / "item/creative_key.png": item_creative_key,
    TEX / "item/creative_bind_breaker.png": item_creative_bind_breaker,
    TEX / "item/creative_restraint_cutter.png": item_creative_restraint_cutter,
}


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true",
                        help="verify the committed PNGs match this script instead of rewriting them")
    args = parser.parse_args()

    failures = []
    for path, draw in TARGETS.items():
        image = draw()
        if args.check:
            if not path.exists():
                failures.append(f"missing: {path.relative_to(REPO)}")
                continue
            committed = Image.open(path).convert("RGBA")
            if committed.size != image.size or committed.tobytes() != image.tobytes():
                failures.append(f"differs: {path.relative_to(REPO)}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(_encode_png(image))
            print(f"wrote {path.relative_to(REPO)}")

    if args.check:
        if failures:
            for f in failures:
                print(f, file=sys.stderr)
            return 1
        print(f"all {len(TARGETS)} original prison/lock textures match this script")
    return 0


if __name__ == "__main__":
    sys.exit(main())
