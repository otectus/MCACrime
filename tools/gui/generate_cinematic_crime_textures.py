#!/usr/bin/env python3
"""
Deterministic pixel-art generator for the MCA: Crime CINEMATIC GUI texture kit.

Outputs crisp Stoneborn-harmonized warm dark-brown charcoal, saddle-leather, brass/gold,
warm parchment textures, and bespoke 32x32 pixel-art icons (256x256 atlas, zero blue) under:
  src/main/resources/assets/mcacrime/textures/gui/cinematic/

Usage:
  python3 tools/gui/generate_cinematic_crime_textures.py            # write PNGs
  python3 tools/gui/generate_cinematic_crime_textures.py --check    # verify bytes match
  python3 tools/gui/generate_cinematic_crime_textures.py --preview /tmp/preview.png
"""

import argparse
import io
import math
import sys
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = ROOT / "src/main/resources/assets/mcacrime/textures/gui/cinematic"


def c(hex_str, a=255):
    hex_str = hex_str.lstrip("#")
    return (int(hex_str[0:2], 16), int(hex_str[2:4], 16), int(hex_str[4:6], 16), a)


TRANSPARENT = (0, 0, 0, 0)
OBSIDIAN = c("#111315")
CHARCOAL_DEEP = c("#181A1C", 246)
CHARCOAL_MID = c("#242629", 244)
CHARCOAL_SOFT = c("#313438", 244)
CHARCOAL_WELL = c("#181A1C", 242)
CHARCOAL_SOLID = c("#242629", 255)
CHARCOAL_HUD = c("#1D2023", 242)

BRONZE_DEEP = c("#3D2912")
BRONZE_DARK = c("#303336")
BRONZE_MID = c("#43474A")
GOLD_MID = c("#55595C")
GOLD_LIGHT = c("#646867")
GOLD_BRIGHT = c("#797C7B")
GOLD_HIGHLIGHT = c("#95958C")

PARCHMENT_BASE = c("#D6CDBA")
PARCHMENT_LIGHT = c("#E1D8C6")
PARCHMENT_SPECK = c("#CFC5B1")
PARCHMENT_EDGE = c("#ABA08D")
PARCHMENT_FLOURISH = c("#918570")

# Warm Stoneborn saddle-leather & luminous topaz-gold primary selection/active chrome
ACCENT_FILL = c("#454A50", 246)
ACCENT_FILL_BRIGHT = c("#50555A", 248)
ACCENT_DARK = c("#373A3E")
ACCENT_MID = c("#626668")
ACCENT_BRIGHT = c("#858985")
ACCENT_GLOW = c("#A19D90")
ACCENT_WHITE = c("#C7B58E")

# Banner hanging ribbons (warm russet-saddle leather replacing teal)
RIBBON_DARK = c("#503636")
RIBBON_MID = c("#734D48")
RIBBON_LIGHT = c("#997267")

CRIMSON_DARK = c("#724343")
CRIMSON_MID = c("#A56360")
CRIMSON_BRIGHT = c("#BC7770")
CRIMSON_SPEC = c("#D69D96")

# Warm pewter-bronze replacing slate-blue wax seal & neutral crest
PEWTER_SEAL_DARK = c("#4A3F35")
PEWTER_SEAL_MID = c("#786858")
PEWTER_SEAL_LIGHT = c("#ADA090")
PEWTER_SEAL_SPEC = c("#DDD2C2")

ROW_IDLE_BG = c("#313438", 238)
ROW_IDLE_RIM = c("#3A3D40", 245)
ROW_IDLE_INNER = c("#43474A", 238)
ROW_IDLE_SHADOW = c("#181A1C", 248)

ROW_HOVER_BG = c("#41454A", 244)
ROW_HOVER_RIM = c("#646867", 252)
ROW_HOVER_INNER = c("#55595C", 244)

ROW_PRESSED_BG = c("#1D2023", 245)
ROW_PRESSED_RIM = c("#3A3D40", 248)
ROW_PRESSED_INNER = c("#303336", 245)

ROW_DISABLED_BG = c("#212326", 218)
ROW_DISABLED_RIM = c("#2B2E30", 228)
ROW_DISABLED_INNER = c("#2B2E30", 220)

BTN_DANGER_BG = c("#483033", 246)
BTN_DANGER_RIM = c("#995F5D", 252)
BTN_DANGER_INNER = c("#684345", 246)

KEYCAP_BG = c("#27292C", 250)
KEYCAP_INNER = c("#27292C", 255)
KEYCAP_RIM_LIGHT = c("#484C50")
KEYCAP_RIM_MID = c("#34373B")
KEYCAP_RIM_DARK = c("#181A1C")

# Icon crest accents (zero blue)
IC_OUTLINE = c("#140F0B")
IC_INK = c("#3E2816")
IC_GREEN_DARK = c("#425649")
IC_GREEN_MID = c("#798D71")
IC_GREEN_BRIGHT = c("#A9BBA2")
IC_CREAM = c("#F7F3EA")
IC_PEWTER_DARK = c("#5E564D")
IC_PEWTER_MID = c("#877D71")

# Material ramps: (deep/shadow, dark, mid, light, peak) — strictly zero blue dominance
R_GOLD = (c("#504435"), c("#756248"), c("#9A896B"), c("#C7B58E"), c("#E0D1B1"))
R_BRONZE = (c("#4C2A12"), c("#703F1B"), c("#A25F2C"), c("#CD8649"), c("#EEB882"))
R_WOOD = (c("#3D2311"), c("#5E381B"), c("#88542D"), c("#B37949"), c("#D6A574"))
R_LEATHER = (c("#472616"), c("#6B3B22"), c("#945433"), c("#BC754E"), c("#DF9D74"))
R_PAPER = (c("#776954"), c("#A6987E"), c("#C2B59E"), c("#D6CDBA"), c("#E5DDCC"))
R_PEWTER = (c("#3E3832"), c("#5E564D"), c("#877D71"), c("#B4AA9B"), c("#DFD8CB"))
R_RUBY = (c("#482426"), c("#73383A"), c("#A35453"), c("#C67C74"), c("#E1A69D"))
R_EMERALD = (c("#293D30"), c("#405B46"), c("#68805D"), c("#95AE85"), c("#BCD0AC"))
R_VERDIGRIS = (c("#1B4031"), c("#2B614B"), c("#448B6D"), c("#70BA97"), c("#ACE2C4"))
R_AMBER = (c("#513424"), c("#805338"), c("#AA7650"), c("#CE9E69"), c("#E4C69A"))
R_CHARCOAL = (c("#1B1612"), c("#2A221C"), c("#40352C"), c("#5C4E41"), c("#7B6B5B"))


def new_img(w, h):
    return Image.new("RGBA", (w, h), TRANSPARENT)


def px(img, x, y, col):
    if 0 <= x < img.width and 0 <= y < img.height:
        img.putpixel((x, y), col)


def fill_rect(img, x0, y0, x1, y1, col):
    for y in range(max(0, y0), min(img.height, y1)):
        for x in range(max(0, x0), min(img.width, x1)):
            img.putpixel((x, y), col)


def hline(img, x0, x1, y, col):
    for x in range(x0, x1 + 1):
        px(img, x, y, col)


def vline(img, x, y0, y1, col):
    for y in range(y0, y1 + 1):
        px(img, x, y, col)


def stamp_4_corners(img, corner_pixels):
    w, h = img.width, img.height
    for (dx, dy), col in corner_pixels.items():
        px(img, dx, dy, col)
        px(img, w - 1 - dx, dy, col)
        px(img, dx, h - 1 - dy, col)
        px(img, w - 1 - dx, h - 1 - dy, col)


def generate_panel_frame():
    """64x64, 10px nine-slice border. Dark warm charcoal-brown RPG frame with double bronze/gold bevel."""
    w, h = 64, 64
    img = new_img(w, h)
    fill_rect(img, 3, 3, w - 3, h - 3, CHARCOAL_DEEP)
    fill_rect(img, 6, 6, w - 6, h - 6, CHARCOAL_MID)

    hline(img, 3, w - 4, 0, OBSIDIAN)
    hline(img, 3, w - 4, h - 1, OBSIDIAN)
    vline(img, 0, 3, h - 4, OBSIDIAN)
    vline(img, w - 1, 3, h - 4, OBSIDIAN)

    hline(img, 3, w - 4, 1, GOLD_LIGHT)
    hline(img, 3, w - 4, h - 2, BRONZE_MID)
    vline(img, 1, 3, h - 4, GOLD_LIGHT)
    vline(img, w - 2, 3, h - 4, BRONZE_MID)

    hline(img, 3, w - 4, 2, GOLD_BRIGHT)
    hline(img, 3, w - 4, h - 3, GOLD_MID)
    vline(img, 2, 3, h - 4, GOLD_MID)
    vline(img, w - 3, 3, h - 4, GOLD_MID)

    hline(img, 4, w - 5, 3, OBSIDIAN)
    hline(img, 4, w - 5, h - 4, OBSIDIAN)
    vline(img, 3, 4, h - 5, OBSIDIAN)
    vline(img, w - 4, 4, h - 5, OBSIDIAN)

    hline(img, 5, w - 6, 4, BRONZE_DARK)
    hline(img, 5, w - 6, h - 5, BRONZE_DEEP)
    vline(img, 4, 5, h - 6, BRONZE_DARK)
    vline(img, w - 5, 5, h - 6, BRONZE_DEEP)

    hline(img, 6, w - 7, 5, GOLD_MID)
    hline(img, 6, w - 7, h - 6, BRONZE_MID)
    vline(img, 5, 6, h - 7, GOLD_MID)
    vline(img, w - 6, 6, h - 7, BRONZE_MID)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): TRANSPARENT, (2, 0): OBSIDIAN,
        (0, 1): TRANSPARENT, (1, 1): OBSIDIAN, (2, 1): GOLD_HIGHLIGHT,
        (0, 2): OBSIDIAN, (1, 2): GOLD_HIGHLIGHT, (2, 2): GOLD_BRIGHT,
        (3, 0): OBSIDIAN, (0, 3): OBSIDIAN,
        (3, 1): GOLD_BRIGHT, (1, 3): GOLD_BRIGHT,
        (3, 2): GOLD_LIGHT, (2, 3): GOLD_LIGHT,
        (3, 3): GOLD_MID,
        (4, 2): GOLD_BRIGHT, (2, 4): GOLD_BRIGHT,
        (4, 3): BRONZE_MID, (3, 4): BRONZE_MID,
        (4, 4): GOLD_LIGHT,
        (5, 5): GOLD_HIGHLIGHT,
        (6, 6): GOLD_MID, (7, 5): BRONZE_MID, (5, 7): BRONZE_MID,
        (7, 4): BRONZE_DARK, (4, 7): BRONZE_DARK,
        (8, 5): BRONZE_MID, (5, 8): BRONZE_MID,
        (8, 6): BRONZE_DARK, (6, 8): BRONZE_DARK,
    }
    stamp_4_corners(img, corner)
    return img


def generate_crest_scales():
    """64x24 golden Scales of Justice + flanking olive-gold laurel sprigs."""
    w, h = 64, 24
    img = new_img(w, h)
    P = {
        "O": OBSIDIAN, "Y": GOLD_HIGHLIGHT, "B": GOLD_BRIGHT,
        "L": GOLD_LIGHT, "M": GOLD_MID, "D": BRONZE_MID,
        "K": BRONZE_DARK, "E": c("#8A7A3A"), "G": c("#B59D4B"),
    }
    rows = [
        "..............................OOOO..............................",
        ".............................OYYYYO.............................",
        ".............................OBBBBO.............................",
        "......................OOOOOOOOMMMMOOOOOOOO......................",
        "....................OOBYYYYYYYYYYYYYYYYYYBOO....................",
        "..................OOBLLLLBMMMMYYYYMMMMBLLLLBOO..................",
        ".................OBKO....O....OYYO....O....OKBO.................",
        "................OBO......O....OBBO....O......OBO................",
        "...............OOBO.....OO....OBBO....OO.....OBOO...............",
        ".........OO...O.OB.....O.O....OMMO....O.O.....BO.O...OO.........",
        "........OGEO.OGO.O....O..O....OMMO....O..O....O.OGO.OEGO........",
        "........OGGOGGO......O...O....OMMO....O...O......OGGOGGO........",
        ".......OEOGGGOO.....O....O....ODDO....O....O.....OOGGGOEO.......",
        ".......OGOGGOO.....O.....O....ODDO....O.....O.....OOGGOGO.......",
        "........OOGGGO....O......O....OKKO....O......O....OGGGOO........",
        ".........OOGGOO..OLLLLLLLO....OKKO....OLLLLLLLO..OOGGOO.........",
        "..........OOGGO.OOBBBBBBOO....OBBO....OOBBBBBBOO.OGGOO..........",
        "...........OOEO..OOMMMMOO....OBYYBO....OOMMMMOO..OEOO...........",
        "............OOO...OOOOOO....OOBBBBOO....OOOOOO...OOO............",
        "...........................OLLLLLLLLOO..........................",
        ".........................OOBBBBBBBBBBBBOO.......................",
        ".........................OMMMMMMMMMMMMMMO.......................",
        "..........................OOOOOOOOOOOOOO........................",
        "................................................................",
    ]
    for y, row in enumerate(rows):
        for x, ch in enumerate(row[:w]):
            if ch in P:
                px(img, x, y, P[ch])
    return img


def generate_title_banner():
    """160x28 chamfered title plaque with gold trim, warm russet cloth ribbons, and crimson gem."""
    w, h = 160, 28
    img = new_img(w, h)

    for y in range(1, 23):
        indent = 6 - min(y - 1, 5) if y <= 6 else (6 - min(22 - y, 5) if y >= 17 else 1)
        x0, x1 = indent, w - 1 - indent
        for x in range(x0, x1 + 1):
            edge = min(x - x0, x1 - x, y - 1, 22 - y)
            if y == 1 or y == 22 or x == x0 or x == x1:
                px(img, x, y, OBSIDIAN)
            elif edge == 1:
                px(img, x, y, GOLD_HIGHLIGHT if y <= 10 else GOLD_MID)
            elif edge == 2:
                px(img, x, y, GOLD_BRIGHT if y <= 12 else BRONZE_MID)
            elif edge == 3:
                px(img, x, y, OBSIDIAN)
            elif edge == 4:
                px(img, x, y, BRONZE_DARK)
            else:
                px(img, x, y, CHARCOAL_SOFT if y <= 11 else CHARCOAL_MID)

    for step in range(1, 6):
        lx = 6 - step
        rx = w - 1 - lx
        for yy in (1 + step, 22 - step):
            px(img, lx, yy, OBSIDIAN)
            px(img, lx + 1, yy, GOLD_BRIGHT if yy < 12 else GOLD_MID)
            px(img, rx, yy, OBSIDIAN)
            px(img, rx - 1, yy, GOLD_LIGHT if yy < 12 else BRONZE_MID)

    # Warm saddle-russet hanging ribbons (replaces teal ribbons)
    for rx in (8, w - 20):
        rw = 12
        for y in range(6, 28):
            notch = 0 if y < 24 else (y - 23)
            for dx in range(rw):
                if y >= 25 and 4 <= dx <= 7:
                    continue
                if dx == 0 or dx == rw - 1 or y == 6 or y == 27 - (2 if 3 <= dx <= 8 else 0):
                    col = OBSIDIAN
                elif dx == 1 or dx == rw - 2:
                    col = GOLD_LIGHT if y < 22 else GOLD_MID
                elif y >= 23 and (dx == 2 or dx == rw - 3):
                    col = GOLD_BRIGHT
                elif dx <= 4:
                    col = RIBBON_LIGHT
                elif dx <= 7:
                    col = RIBBON_MID
                else:
                    col = RIBBON_DARK
                if notch > 0 and dx in (5, 6):
                    continue
                if notch > 1 and dx in (4, 7):
                    px(img, rx + dx, y, OBSIDIAN)
                    continue
                px(img, rx + dx, y, col)
        hline(img, rx + 1, rx + rw - 2, 7, GOLD_HIGHLIGHT)
        hline(img, rx + 1, rx + rw - 2, 8, GOLD_MID)
        hline(img, rx + 1, rx + rw - 2, 9, OBSIDIAN)

    cx, cy = w // 2, 22
    for y in range(cy - 4, cy + 5):
        dy = abs(y - cy)
        for x in range(cx - 5, cx + 6):
            dx = abs(x - cx)
            d = dx + dy * 1.25
            if d <= 2.3:
                col = CRIMSON_SPEC if (dx == 0 and y < cy) else (CRIMSON_BRIGHT if y <= cy else CRIMSON_MID)
                px(img, x, y, col)
            elif d <= 3.3:
                px(img, x, y, CRIMSON_DARK)
            elif d <= 4.3:
                px(img, x, y, GOLD_HIGHLIGHT if y <= cy else GOLD_MID)
            elif d <= 5.4:
                px(img, x, y, OBSIDIAN)

    return img


def generate_panel_parchment():
    """64x64, 10px nine-slice border. Warm parchment card inside ornate bronze/gold frame."""
    w, h = 64, 64
    img = new_img(w, h)
    fill_rect(img, 4, 4, w - 4, h - 4, PARCHMENT_BASE)

    for y in range(5, h - 5):
        for x in range(5, w - 5):
            if x < 10 or x >= w - 10 or y < 10 or y >= h - 10:
                if (x * 7 + y * 13) % 17 == 0:
                    px(img, x, y, PARCHMENT_SPECK)
                elif (x * 11 + y * 5) % 23 == 0:
                    px(img, x, y, PARCHMENT_LIGHT)

    hline(img, 5, w - 6, 4, PARCHMENT_EDGE)
    hline(img, 5, w - 6, h - 5, PARCHMENT_EDGE)
    vline(img, 4, 5, h - 6, PARCHMENT_EDGE)
    vline(img, w - 5, 5, h - 6, PARCHMENT_EDGE)
    hline(img, 6, w - 7, 5, PARCHMENT_LIGHT)
    vline(img, 5, 6, h - 7, PARCHMENT_LIGHT)

    hline(img, 3, w - 4, 0, OBSIDIAN)
    hline(img, 3, w - 4, h - 1, OBSIDIAN)
    vline(img, 0, 3, h - 4, OBSIDIAN)
    vline(img, w - 1, 3, h - 4, OBSIDIAN)

    hline(img, 3, w - 4, 1, GOLD_MID)
    hline(img, 3, w - 4, h - 2, BRONZE_DARK)
    vline(img, 1, 3, h - 4, GOLD_MID)
    vline(img, w - 2, 3, h - 4, BRONZE_MID)

    hline(img, 3, w - 4, 2, GOLD_BRIGHT)
    hline(img, 3, w - 4, h - 3, GOLD_MID)
    vline(img, 2, 3, h - 4, GOLD_LIGHT)
    vline(img, w - 3, 3, h - 4, GOLD_MID)

    hline(img, 4, w - 5, 3, BRONZE_DARK)
    hline(img, 4, w - 5, h - 4, OBSIDIAN)
    vline(img, 3, 4, h - 5, BRONZE_DARK)
    vline(img, w - 4, 4, h - 5, BRONZE_DARK)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): TRANSPARENT, (2, 0): OBSIDIAN,
        (0, 1): TRANSPARENT, (1, 1): OBSIDIAN, (2, 1): GOLD_HIGHLIGHT,
        (0, 2): OBSIDIAN, (1, 2): GOLD_HIGHLIGHT, (2, 2): GOLD_BRIGHT,
        (3, 1): GOLD_BRIGHT, (1, 3): GOLD_BRIGHT,
        (3, 3): GOLD_MID, (4, 3): BRONZE_MID, (3, 4): BRONZE_MID,
        (5, 5): PARCHMENT_FLOURISH, (6, 5): PARCHMENT_FLOURISH, (7, 5): PARCHMENT_FLOURISH,
        (5, 6): PARCHMENT_FLOURISH, (5, 7): PARCHMENT_FLOURISH,
        (6, 7): PARCHMENT_FLOURISH, (7, 6): PARCHMENT_FLOURISH,
        (8, 6): PARCHMENT_EDGE, (6, 8): PARCHMENT_EDGE,
    }
    stamp_4_corners(img, corner)
    return img


def generate_portrait_frame():
    """48x48, 6px nine-slice border. Dark portrait well inside crisp double bronze/gold bezel."""
    w, h = 48, 48
    img = new_img(w, h)
    fill_rect(img, 3, 3, w - 3, h - 3, c("#140F0B", 252))

    hline(img, 1, w - 2, 0, OBSIDIAN)
    hline(img, 1, w - 2, h - 1, OBSIDIAN)
    vline(img, 0, 1, h - 2, OBSIDIAN)
    vline(img, w - 1, 1, h - 2, OBSIDIAN)

    hline(img, 1, w - 2, 1, GOLD_BRIGHT)
    hline(img, 1, w - 2, h - 2, GOLD_MID)
    vline(img, 1, 1, h - 2, GOLD_LIGHT)
    vline(img, w - 2, 1, h - 2, GOLD_MID)

    hline(img, 2, w - 3, 2, BRONZE_MID)
    hline(img, 2, w - 3, h - 3, BRONZE_DARK)
    vline(img, 2, 2, h - 3, BRONZE_MID)
    vline(img, w - 3, 2, h - 3, BRONZE_DARK)

    hline(img, 3, w - 4, 3, OBSIDIAN)
    hline(img, 3, w - 4, h - 4, OBSIDIAN)
    vline(img, 3, 3, h - 4, OBSIDIAN)
    vline(img, w - 4, 3, h - 4, OBSIDIAN)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): GOLD_HIGHLIGHT, (2, 1): GOLD_HIGHLIGHT, (1, 2): GOLD_HIGHLIGHT,
        (2, 2): GOLD_BRIGHT, (3, 2): GOLD_LIGHT, (2, 3): GOLD_LIGHT,
        (3, 3): GOLD_MID, (4, 3): BRONZE_DARK, (3, 4): BRONZE_DARK,
        (4, 4): BRONZE_MID,
    }
    stamp_4_corners(img, corner)
    return img


def generate_section_well():
    """48x48, 6px nine-slice border. Warm charcoal category well with bronze hairline rim."""
    w, h = 48, 48
    img = new_img(w, h)
    fill_rect(img, 2, 2, w - 2, h - 2, CHARCOAL_WELL)

    hline(img, 1, w - 2, 0, OBSIDIAN)
    hline(img, 1, w - 2, h - 1, OBSIDIAN)
    vline(img, 0, 1, h - 2, OBSIDIAN)
    vline(img, w - 1, 1, h - 2, OBSIDIAN)

    hline(img, 1, w - 2, 1, BRONZE_MID)
    hline(img, 1, w - 2, h - 2, BRONZE_DARK)
    vline(img, 1, 1, h - 2, BRONZE_MID)
    vline(img, w - 2, 1, h - 2, BRONZE_DARK)

    hline(img, 2, w - 3, 2, GOLD_MID)
    hline(img, 2, w - 3, h - 3, BRONZE_DEEP)
    vline(img, 2, 2, h - 3, BRONZE_DARK)
    vline(img, w - 3, 2, h - 3, BRONZE_DEEP)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): GOLD_LIGHT, (2, 1): GOLD_MID, (1, 2): GOLD_MID,
        (2, 2): GOLD_BRIGHT,
    }
    stamp_4_corners(img, corner)
    return img


def generate_row_plate(bg, rim, inner, shadow):
    """96x28, 6px nine-slice border."""
    w, h = 96, 28
    img = new_img(w, h)
    fill_rect(img, 2, 2, w - 2, h - 2, bg)
    hline(img, 1, w - 2, 0, OBSIDIAN)
    hline(img, 1, w - 2, h - 1, shadow)
    vline(img, 0, 1, h - 2, OBSIDIAN)
    vline(img, w - 1, 1, h - 2, OBSIDIAN)

    hline(img, 1, w - 2, 1, rim)
    hline(img, 1, w - 2, h - 2, rim)
    vline(img, 1, 1, h - 2, rim)
    vline(img, w - 2, 1, h - 2, rim)

    hline(img, 2, w - 3, 2, inner)
    corner = {(0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN, (1, 1): rim}
    stamp_4_corners(img, corner)
    return img


def generate_row_selected_cyan():
    """96x28, 6px nine-slice border. Warm Stoneborn saddle-leather selection plate with gold trim."""
    w, h = 96, 28
    img = new_img(w, h)
    fill_rect(img, 2, 2, w - 2, h - 2, ACCENT_FILL)
    hline(img, 3, w - 4, 2, ACCENT_DARK)
    hline(img, 3, w - 4, h - 3, ACCENT_DARK)
    vline(img, 2, 3, h - 4, ACCENT_DARK)
    vline(img, w - 3, 3, h - 4, ACCENT_DARK)

    hline(img, 2, w - 3, 0, OBSIDIAN)
    hline(img, 2, w - 3, h - 1, OBSIDIAN)
    vline(img, 0, 2, h - 3, OBSIDIAN)
    vline(img, w - 1, 2, h - 3, OBSIDIAN)

    hline(img, 2, w - 3, 1, ACCENT_BRIGHT)
    hline(img, 2, w - 3, h - 2, ACCENT_MID)
    vline(img, 1, 2, h - 3, ACCENT_BRIGHT)
    vline(img, w - 2, 2, h - 3, ACCENT_BRIGHT)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): ACCENT_GLOW, (2, 1): ACCENT_WHITE, (1, 2): ACCENT_WHITE,
        (2, 2): ACCENT_BRIGHT, (3, 2): ACCENT_MID, (2, 3): ACCENT_MID,
        (3, 3): ACCENT_DARK,
    }
    stamp_4_corners(img, corner)
    mid_y = h // 2
    for dy in (-1, 0, 1):
        px(img, 0, mid_y + dy, ACCENT_GLOW if dy == 0 else ACCENT_BRIGHT)
        px(img, w - 1, mid_y + dy, ACCENT_GLOW if dy == 0 else ACCENT_BRIGHT)
    px(img, 1, mid_y, ACCENT_WHITE)
    px(img, w - 2, mid_y, ACCENT_WHITE)
    return img


def generate_button_plate(bg, top_rim, bot_rim, inner, spec):
    """96x24, 6px nine-slice border."""
    w, h = 96, 24
    img = new_img(w, h)
    fill_rect(img, 2, 2, w - 2, h - 2, bg)

    hline(img, 1, w - 2, 0, OBSIDIAN)
    hline(img, 1, w - 2, h - 1, OBSIDIAN)
    vline(img, 0, 1, h - 2, OBSIDIAN)
    vline(img, w - 1, 1, h - 2, OBSIDIAN)

    hline(img, 1, w - 2, 1, top_rim)
    hline(img, 1, w - 2, h - 2, bot_rim)
    vline(img, 1, 1, h - 2, top_rim)
    vline(img, w - 2, 1, h - 2, bot_rim)

    hline(img, 2, w - 3, 2, inner)
    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): spec, (2, 1): top_rim, (1, 2): top_rim, (2, 2): inner,
    }
    stamp_4_corners(img, corner)
    return img


def generate_tab_plate(state):
    """48x24, 6px nine-slice border."""
    w, h = 48, 24
    img = new_img(w, h)
    if state == "active":
        bg, top_c, side_c, bot_c, spec = ACCENT_FILL, ACCENT_BRIGHT, GOLD_LIGHT, GOLD_MID, ACCENT_WHITE
    elif state == "hover":
        bg, top_c, side_c, bot_c, spec = ROW_HOVER_BG, ROW_HOVER_RIM, ROW_HOVER_RIM, BRONZE_DARK, GOLD_BRIGHT
    else:
        bg, top_c, side_c, bot_c, spec = ROW_IDLE_BG, BRONZE_MID, BRONZE_DARK, OBSIDIAN, GOLD_LIGHT

    fill_rect(img, 2, 2, w - 2, h - 1, bg)
    hline(img, 2, w - 3, 0, OBSIDIAN)
    vline(img, 0, 2, h - 1, OBSIDIAN)
    vline(img, w - 1, 2, h - 1, OBSIDIAN)

    hline(img, 2, w - 3, 1, top_c)
    vline(img, 1, 2, h - 1, side_c)
    vline(img, w - 2, 2, h - 1, side_c)
    hline(img, 1, w - 2, h - 1, bot_c)

    px(img, 1, 1, OBSIDIAN)
    px(img, w - 2, 1, OBSIDIAN)
    px(img, 2, 1, spec)
    px(img, w - 3, 1, spec)
    return img


def generate_hud_plate():
    """64x32, 6px nine-slice border. Compact translucent dark plate with subtle bronze trim."""
    w, h = 64, 32
    img = new_img(w, h)
    fill_rect(img, 2, 2, w - 2, h - 2, CHARCOAL_HUD)
    hline(img, 1, w - 2, 0, OBSIDIAN)
    hline(img, 1, w - 2, h - 1, OBSIDIAN)
    vline(img, 0, 1, h - 2, OBSIDIAN)
    vline(img, w - 1, 1, h - 2, OBSIDIAN)

    hline(img, 1, w - 2, 1, GOLD_MID)
    hline(img, 1, w - 2, h - 2, BRONZE_DARK)
    vline(img, 1, 1, h - 2, GOLD_MID)
    vline(img, w - 2, 1, h - 2, BRONZE_DARK)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): GOLD_HIGHLIGHT, (2, 1): GOLD_BRIGHT, (1, 2): GOLD_BRIGHT,
        (2, 2): BRONZE_MID,
    }
    stamp_4_corners(img, corner)
    return img


def generate_toast_plate():
    """96x32, 6px nine-slice border. Official notification banner plate with double gold bezel."""
    w, h = 96, 32
    img = new_img(w, h)
    fill_rect(img, 3, 3, w - 3, h - 3, c("#14100E", 238))
    hline(img, 2, w - 3, 0, OBSIDIAN)
    hline(img, 2, w - 3, h - 1, OBSIDIAN)
    vline(img, 0, 2, h - 3, OBSIDIAN)
    vline(img, w - 1, 2, h - 3, OBSIDIAN)

    hline(img, 2, w - 3, 1, GOLD_BRIGHT)
    hline(img, 2, w - 3, h - 2, GOLD_MID)
    vline(img, 1, 2, h - 3, GOLD_LIGHT)
    vline(img, w - 2, 2, h - 3, GOLD_MID)

    hline(img, 3, w - 4, 2, BRONZE_DARK)
    hline(img, 3, w - 4, h - 3, BRONZE_DEEP)
    vline(img, 2, 3, h - 4, BRONZE_DARK)
    vline(img, w - 3, 3, h - 4, BRONZE_DEEP)

    corner = {
        (0, 0): TRANSPARENT, (1, 0): OBSIDIAN, (0, 1): OBSIDIAN,
        (1, 1): GOLD_HIGHLIGHT, (2, 1): GOLD_HIGHLIGHT, (1, 2): GOLD_HIGHLIGHT,
        (2, 2): GOLD_BRIGHT, (3, 2): GOLD_MID, (2, 3): GOLD_MID,
    }
    stamp_4_corners(img, corner)
    return img


def draw_wax_seal(img, ox, oy, dark, mid, bright, spec):
    """Draws a 14x14 scalloped wax seal with inner crest stamp."""
    for y in range(14):
        dy = abs(y - 6.5)
        for x in range(14):
            dx = abs(x - 6.5)
            d = (dx * dx + dy * dy) ** 0.5
            if d > 6.5:
                continue
            elif d > 5.4:
                px(img, ox + x, oy + y, OBSIDIAN)
            elif d > 4.2:
                px(img, ox + x, oy + y, dark if y > 7 else mid)
            elif d > 2.2:
                px(img, ox + x, oy + y, bright if y < 6 else mid)
            else:
                px(img, ox + x, oy + y, spec if (x < 6 and y < 6) else bright)
    for i in range(4, 10):
        px(img, ox + i, oy + 4, dark)
        px(img, ox + i, oy + 9, dark)
        px(img, ox + 4, oy + i, dark)
        px(img, ox + 9, oy + i, dark)
    px(img, ox + 6, oy + 6, spec)
    px(img, ox + 7, oy + 7, mid)


def paint_grid_icon(atlas, col_idx, row_idx, rows, palette):
    ox = col_idx * 16
    oy = row_idx * 16
    for y, row in enumerate(rows[:16]):
        for x, ch in enumerate(row[:16]):
            if ch in palette:
                px(atlas, ox + x, oy + y, palette[ch])


def generate_ornaments():
    """64x48 ornaments sheet (zero blue)."""
    img = new_img(64, 48)

    for y in range(9):
        dy = abs(y - 4)
        for x in range(13):
            dx = abs(x - 6)
            if dx + dy <= 1:
                px(img, x, y, GOLD_HIGHLIGHT if y <= 4 else GOLD_BRIGHT)
            elif dx + dy == 2:
                px(img, x, y, GOLD_BRIGHT if y <= 4 else GOLD_LIGHT)
            elif dx + dy == 3:
                px(img, x, y, GOLD_MID if y <= 5 else BRONZE_DARK)
            elif dx + dy == 4:
                px(img, x, y, OBSIDIAN)
    px(img, 0, 4, OBSIDIAN)
    px(img, 1, 4, GOLD_MID)
    px(img, 11, 4, GOLD_MID)
    px(img, 12, 4, OBSIDIAN)

    # Wax seals: crimson warrant, gold decree, warm pewter-bronze neutral/archive (zero slate-blue)
    draw_wax_seal(img, 16, 0, CRIMSON_DARK, CRIMSON_MID, CRIMSON_BRIGHT, CRIMSON_SPEC)
    draw_wax_seal(img, 32, 0, BRONZE_DARK, GOLD_MID, GOLD_BRIGHT, GOLD_HIGHLIGHT)
    draw_wax_seal(img, 48, 0, PEWTER_SEAL_DARK, PEWTER_SEAL_MID, PEWTER_SEAL_LIGHT, PEWTER_SEAL_SPEC)

    kx, ky, kw, kh = 0, 16, 16, 14
    fill_rect(img, kx + 2, ky + 2, kx + kw - 2, ky + kh - 2, KEYCAP_BG)
    fill_rect(img, kx + 2, ky + 2, kx + kw - 2, ky + kh - 3, KEYCAP_INNER)
    hline(img, kx + 1, kx + kw - 2, ky, OBSIDIAN)
    hline(img, kx + 1, kx + kw - 2, ky + kh - 1, OBSIDIAN)
    vline(img, kx, ky + 1, ky + kh - 2, OBSIDIAN)
    vline(img, kx + kw - 1, ky + 1, ky + kh - 2, OBSIDIAN)
    hline(img, kx + 1, kx + kw - 2, ky + 1, KEYCAP_RIM_LIGHT)
    hline(img, kx + 1, kx + kw - 2, ky + kh - 2, KEYCAP_RIM_DARK)
    vline(img, kx + 1, ky + 1, ky + kh - 2, KEYCAP_RIM_MID)
    vline(img, kx + kw - 2, ky + 1, ky + kh - 2, KEYCAP_RIM_MID)
    for cx, cy in ((kx, ky), (kx + kw - 1, ky), (kx, ky + kh - 1), (kx + kw - 1, ky + kh - 1)):
        px(img, cx, cy, TRANSPARENT)

    arrows = [(18, True, False), (28, True, True), (38, False, False), (48, False, True)]
    for ax, is_up, hovered in arrows:
        ay = 16
        fill_rect(img, ax + 1, ay + 1, ax + 9, ay + 9, CHARCOAL_SOFT if hovered else CHARCOAL_SOLID)
        hline(img, ax, ax + 9, ay, OBSIDIAN)
        hline(img, ax, ax + 9, ay + 9, OBSIDIAN)
        vline(img, ax, ay, ay + 9, OBSIDIAN)
        vline(img, ax + 9, ay, ay + 9, OBSIDIAN)
        rim = GOLD_BRIGHT if hovered else GOLD_MID
        hline(img, ax + 1, ax + 8, ay + 1, rim)
        hline(img, ax + 1, ax + 8, ay + 8, BRONZE_DARK)
        vline(img, ax + 1, ay + 1, ay + 8, rim)
        vline(img, ax + 8, ay + 1, ay + 8, BRONZE_DARK)
        chev = GOLD_HIGHLIGHT if hovered else GOLD_BRIGHT
        pts = ([(4, 3), (5, 3), (3, 4), (4, 4), (5, 4), (6, 4), (2, 5), (3, 5), (6, 5), (7, 5), (2, 6), (7, 6)]
               if is_up else
               [(2, 3), (7, 3), (2, 4), (3, 4), (6, 4), (7, 4), (3, 5), (4, 5), (5, 5), (6, 5), (4, 6), (5, 6)])
        for dx, dy in pts:
            px(img, ax + dx, ay + dy, chev)

    sx, sy = 58, 16
    for y in range(16):
        px(img, sx + 0, sy + y, OBSIDIAN)
        px(img, sx + 5, sy + y, OBSIDIAN)
        if y == 0 or y == 15:
            for x in range(1, 5):
                px(img, sx + x, sy + y, OBSIDIAN)
        elif y == 1:
            for x in range(1, 5):
                px(img, sx + x, sy + y, GOLD_HIGHLIGHT)
        elif y == 14:
            for x in range(1, 5):
                px(img, sx + x, sy + y, BRONZE_MID)
        else:
            px(img, sx + 1, sy + y, GOLD_HIGHLIGHT)
            px(img, sx + 2, sy + y, GOLD_BRIGHT)
            px(img, sx + 3, sy + y, GOLD_LIGHT)
            px(img, sx + 4, sy + y, GOLD_MID)

    P_CREST = {
        "O": OBSIDIAN, "E": IC_GREEN_MID, "e": IC_GREEN_DARK, "A": IC_GREEN_BRIGHT,
        "Y": GOLD_HIGHLIGHT, "G": GOLD_BRIGHT, "g": BRONZE_MID,
        "S": IC_PEWTER_MID, "s": IC_PEWTER_DARK, "W": IC_CREAM,
    }
    paint_grid_icon(img, 0, 2, [
        "................", ".....OOOOOO.....", "...OOAAAAAAOO...", "..OAAEEEEEEAAO..",
        ".OAEWEEEEEEWEAO.", ".OAEWWEEEEWWEAO.", ".OAEEWWEEWWEEAO.", ".OAEEEWWWWEEEAO.",
        ".OAEEEEWWEEEEAO.", ".OAAEEEEEEEEAAO.", "..OeeEEEEEEeeO..", "...OOeeeeeeOO...",
        ".....OOOOOO.....", "................", "................", "................",
    ], P_CREST)
    paint_grid_icon(img, 1, 2, [
        "................", ".....OOOOOO.....", "...OOYYYYYYOO...", "..OYYGGGGGGYYO..",
        ".OYGGWWWWWWGGYO.", ".OYGGWWGGWWGGYO.", ".OYGGGGGGWWGGYO.", ".OYGGGGGWWGGGYO.",
        ".OYGGGGWWGGGGYO.", ".OYGGGGGGGGGGYO.", "..OggGGWWGGggO..", "...OOggggggOO...",
        ".....OOOOOO.....", "................", "................", "................",
    ], P_CREST)
    paint_grid_icon(img, 2, 2, [
        "................", ".....OOOOOO.....", "...OOSSSSSSOO...", "..OSSssssssSSO..",
        ".OSssssssssssSO.", ".OSssWWWWWWssSO.", ".OSssWWWWWWssSO.", ".OSssssssssssSO.",
        ".OSssssssssssSO.", ".OSSssssssssSSO.", "..OssSSSSSSssO..", "...OOssssssOO...",
        ".....OOOOOO.....", "................", "................", "................",
    ], P_CREST)

    return img


# --- 32x32 Pixel-Art Engine ---------------------------------------------------------------------

class Layer32:
    """32x32 pixel-art rasterizer with ramp shading, SDF strokes, and crisp 4-connected outlines."""

    def __init__(self):
        self.buf = [[TRANSPARENT for _ in range(32)] for _ in range(32)]

    def set(self, x, y, col, erase=False):
        ix, iy = int(x), int(y)
        if 0 <= ix < 32 and 0 <= iy < 32 and (erase or col[3] > 0):
            self.buf[iy][ix] = col

    def get(self, x, y):
        if 0 <= x < 32 and 0 <= y < 32:
            return self.buf[y][x]
        return TRANSPARENT

    def hline(self, x0, x1, y, col):
        lo, hi = min(int(x0), int(x1)), max(int(x0), int(x1))
        erase = col[3] == 0
        for px_ in range(lo, hi + 1):
            self.set(px_, y, col, erase=erase)

    def vline(self, x, y0, y1, col):
        lo, hi = min(int(y0), int(y1)), max(int(y0), int(y1))
        erase = col[3] == 0
        for py in range(lo, hi + 1):
            self.set(x, py, col, erase=erase)

    def box(self, x, y, w, h, col):
        erase = col[3] == 0
        for py in range(y, y + h):
            for px_ in range(x, x + w):
                self.set(px_, py, col, erase=erase)

    def rbox(self, x, y, w, h, r, col):
        erase = col[3] == 0
        for py in range(y, y + h):
            for px_ in range(x, x + w):
                dx = max(0, (x + r) - px_, px_ - (x + w - 1 - r))
                dy = max(0, (y + r) - py, py - (y + h - 1 - r))
                if dx * dx + dy * dy <= r * r + 0.25:
                    self.set(px_, py, col, erase=erase)

    def shaded_rbox(self, x, y, w, h, r, ramp):
        deep, dark, mid, light, peak = ramp
        self.rbox(x, y, w, h, r, mid)
        for py in range(y, y + h):
            for px_ in range(x, x + w):
                if self.get(px_, py)[3] == 0:
                    continue
                if py == y or px_ == x:
                    self.set(px_, py, light)
                elif py == y + h - 1 or px_ == x + w - 1:
                    self.set(px_, py, dark)
                elif px_ + py <= x + y + 2 and (py == y + 1 or px_ == x + 1):
                    self.set(px_, py, peak)
                elif px_ >= x + w - 2 and py >= y + h - 2:
                    self.set(px_, py, deep)

    def shaded_box(self, x, y, w, h, ramp):
        self.shaded_rbox(x, y, w, h, 0, ramp)

    def disc(self, cx, cy, r, col):
        r2 = (r + 0.15) ** 2
        for py in range(max(0, int(cy - r - 1)), min(32, int(cy + r + 2))):
            for px_ in range(max(0, int(cx - r - 1)), min(32, int(cx + r + 2))):
                if (px_ - cx) ** 2 + (py - cy) ** 2 <= r2:
                    self.set(px_, py, col)

    def ellipse(self, cx, cy, rx, ry, col):
        for py in range(max(0, int(cy - ry - 1)), min(32, int(cy + ry + 2))):
            for px_ in range(max(0, int(cx - rx - 1)), min(32, int(cx + rx + 2))):
                if ((px_ - cx) / max(0.5, rx)) ** 2 + ((py - cy) / max(0.5, ry)) ** 2 <= 1.04:
                    self.set(px_, py, col)

    def shaded_disc(self, cx, cy, r, ramp):
        deep, dark, mid, light, peak = ramp
        r2 = (r + 0.15) ** 2
        for py in range(max(0, int(cy - r - 1)), min(32, int(cy + r + 2))):
            for px_ in range(max(0, int(cx - r - 1)), min(32, int(cx + r + 2))):
                d2 = (px_ - cx) ** 2 + (py - cy) ** 2
                if d2 <= r2:
                    nx, ny = (px_ - cx) / max(1.0, r), (py - cy) / max(1.0, r)
                    lit = -0.58 * nx - 0.58 * ny
                    if math.sqrt(d2) > r - 1.1 and lit < -0.15:
                        col = deep
                    elif lit > 0.62 and (px_ - cx + r * 0.35) ** 2 + (py - cy + r * 0.35) ** 2 <= max(1.5, (r * 0.36) ** 2):
                        col = peak
                    elif lit > 0.18:
                        col = light
                    elif lit > -0.24:
                        col = mid
                    else:
                        col = dark
                    self.set(px_, py, col)

    def shaded_ellipse(self, cx, cy, rx, ry, ramp):
        deep, dark, mid, light, peak = ramp
        for py in range(max(0, int(cy - ry - 1)), min(32, int(cy + ry + 2))):
            for px_ in range(max(0, int(cx - rx - 1)), min(32, int(cx + rx + 2))):
                nx, ny = (px_ - cx) / max(0.5, rx), (py - cy) / max(0.5, ry)
                d = nx * nx + ny * ny
                if d <= 1.04:
                    lit = -0.58 * nx - 0.58 * ny
                    if d > 0.72 and lit < -0.15:
                        col = deep
                    elif d < 0.32 and lit > 0.32:
                        col = peak
                    elif lit > 0.18:
                        col = light
                    elif lit > -0.25:
                        col = mid
                    else:
                        col = dark
                    self.set(px_, py, col)

    def ring(self, cx, cy, r_out, r_in, col):
        for py in range(max(0, int(cy - r_out - 1)), min(32, int(cy + r_out + 2))):
            for px_ in range(max(0, int(cx - r_out - 1)), min(32, int(cx + r_out + 2))):
                d = math.hypot(px_ - cx, py - cy)
                if r_in - 0.2 <= d <= r_out + 0.15:
                    self.set(px_, py, col)

    def shaded_ring(self, cx, cy, r_out, r_in, ramp):
        deep, dark, mid, light, peak = ramp
        for py in range(max(0, int(cy - r_out - 1)), min(32, int(cy + r_out + 2))):
            for px_ in range(max(0, int(cx - r_out - 1)), min(32, int(cx + r_out + 2))):
                d = math.hypot(px_ - cx, py - cy)
                if r_in - 0.2 <= d <= r_out + 0.15:
                    nx, ny = (px_ - cx) / max(1.0, r_out), (py - cy) / max(1.0, r_out)
                    lit = -0.58 * nx - 0.58 * ny
                    col = peak if lit > 0.55 else light if lit > 0.15 else mid if lit > -0.25 else dark if lit > -0.5 else deep
                    self.set(px_, py, col)

    def line(self, x0, y0, x1, y1, col, thickness=2):
        radius = (thickness - 1) * 0.5 + 0.35
        vx, vy = x1 - x0, y1 - y0
        l2 = vx * vx + vy * vy
        for py in range(max(0, int(min(y0, y1) - thickness - 1)), min(32, int(max(y0, y1) + thickness + 2))):
            for px_ in range(max(0, int(min(x0, x1) - thickness - 1)), min(32, int(max(x0, x1) + thickness + 2))):
                if l2 == 0:
                    d = math.hypot(px_ - x0, py - y0)
                else:
                    t = max(0.0, min(1.0, ((px_ - x0) * vx + (py - y0) * vy) / l2))
                    d = math.hypot(px_ - (x0 + t * vx), py - (y0 + t * vy))
                if d <= radius:
                    self.set(px_, py, col)

    def poly(self, pts, col):
        n = len(pts)
        minx = max(0, int(min(p[0] for p in pts)) - 1)
        maxx = min(31, int(max(p[0] for p in pts)) + 1)
        miny = max(0, int(min(p[1] for p in pts)) - 1)
        maxy = min(31, int(max(p[1] for p in pts)) + 1)
        for py in range(miny, maxy + 1):
            y = py + 0.15
            nodes = []
            j = n - 1
            for i in range(n):
                xi, yi = pts[i]
                xj, yj = pts[j]
                if (yi < y <= yj) or (yj < y <= yi):
                    nodes.append(xi + (y - yi) / (yj - yi) * (xj - xi))
                j = i
            nodes.sort()
            for k in range(0, len(nodes) - 1, 2):
                x_s = max(minx, int(math.ceil(nodes[k] - 0.5)))
                x_e = min(maxx, int(math.floor(nodes[k + 1] + 0.5)))
                for px_ in range(x_s, x_e + 1):
                    self.set(px_, py, col)

    def heart(self, cx, cy, rx, ry, ramp):
        deep, dark, mid, light, peak = ramp
        for py in range(1, 31):
            for px_ in range(1, 31):
                nx = (px_ - cx) / rx
                ny = -(py - cy) / ry + 0.15
                val = (nx * nx + ny * ny - 1.0) ** 3 - nx * nx * (ny ** 3)
                if val <= 0.0:
                    lit = -0.5 * nx + 0.5 * ny
                    if nx < -0.18 and ny > 0.28 and nx * nx + (ny - 0.45) ** 2 < 0.22:
                        col = peak
                    elif lit > 0.18:
                        col = light
                    elif lit > -0.25:
                        col = mid
                    elif val > -0.14:
                        col = deep
                    else:
                        col = dark
                    self.set(px_, py, col)

    def star(self, cx, cy, r_out, r_in, points, ramp, rot=-math.pi / 2):
        pts = []
        for i in range(points * 2):
            ang = rot + i * math.pi / points
            r = r_out if i % 2 == 0 else r_in
            pts.append((cx + math.cos(ang) * r, cy + math.sin(ang) * r))
        self.poly(pts, ramp[2])
        for py in range(1, 31):
            for px_ in range(1, 31):
                if self.get(px_, py)[3] > 0:
                    if (px_ - cx) + (py - cy) < -1.5:
                        self.set(px_, py, ramp[3] if math.hypot(px_ - cx, py - cy) > r_in * 0.6 else ramp[4])
                    elif (px_ - cx) + (py - cy) > r_out * 0.45:
                        self.set(px_, py, ramp[1])

    def outline(self, col=IC_OUTLINE):
        src = [row[:] for row in self.buf]
        for y in range(32):
            for x in range(32):
                if src[y][x][3] == 0:
                    for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                        nx, ny = x + dx, y + dy
                        if 0 <= nx < 32 and 0 <= ny < 32 and src[ny][nx][3] > 0:
                            self.buf[y][x] = col
                            break
        return self

    def merge(self, other):
        for y in range(32):
            for x in range(32):
                col = other.buf[y][x]
                if col[3] > 0:
                    self.buf[y][x] = col
        return self

    def draw_into(self, atlas, col_idx, row_idx):
        ox, oy = col_idx * 32, row_idx * 32
        for y in range(32):
            for x in range(32):
                c_ = self.buf[y][x]
                if c_[3] > 0:
                    atlas.putpixel((ox + x, oy + y), c_)


def icon_compose(*layers):
    out = Layer32()
    for fn in layers:
        l = Layer32()
        fn(l)
        l.outline(IC_OUTLINE)
        out.merge(l)
    return out


def draw_scroll(l, x, y, w, h, seal_ramp=None):
    l.shaded_box(x + 2, y + 3, w - 4, h - 6, R_PAPER)
    l.shaded_rbox(x, y, w, 5, 2, R_PAPER)
    l.box(x + 1, y + 1, 2, 3, R_GOLD[2])
    l.box(x + w - 3, y + 1, 2, 3, R_GOLD[2])
    l.shaded_rbox(x, y + h - 5, w, 5, 2, R_PAPER)
    l.box(x + 1, y + h - 4, 2, 3, R_GOLD[2])
    l.box(x + w - 3, y + h - 4, 2, 3, R_GOLD[2])
    l.hline(x + 3, x + w - 4, y + 4, R_PAPER[0])
    l.hline(x + 3, x + w - 4, y + h - 5, R_PAPER[0])
    if seal_ramp:
        l.shaded_disc(x + w - 5, y + h - 7, 3.5, seal_ramp)


def draw_shield(l, cx=16, cy=16, rx=10, ry=12, outer_ramp=R_GOLD, inner_ramp=R_PEWTER):
    def pts(sx, sy):
        return [
            (cx - sx, cy - sy + 1), (cx, cy - sy - 1), (cx + sx, cy - sy + 1),
            (cx + sx - 1, cy + sy * 0.2), (cx, cy + sy), (cx - sx + 1, cy + sy * 0.2),
        ]
    l.poly(pts(rx, ry), outer_ramp[2])
    l.poly(pts(rx - 2.5, ry - 2.5), inner_ramp[2])
    for py in range(max(1, int(cy - ry)), min(31, int(cy + ry))):
        for px_ in range(max(1, int(cx - rx)), cx):
            col = l.get(px_, py)
            if col == inner_ramp[2]:
                l.set(px_, py, inner_ramp[3])
            elif col == outer_ramp[2] and py < cy:
                l.set(px_, py, outer_ramp[4])


def generate_icons():
    """256x256 (8x8 grid of crisp 32x32 Stoneborn icons, rows 0..3 populated = 32 icons, zero blue)."""
    atlas = new_img(256, 256)
    painters = {}

    def reg(col, row):
        def deco(fn):
            painters[(col, row)] = fn
            return fn
        return deco

    # Row 0: PURSE, SHACKLES, MAGNIFIER, HANDSHAKE, WARNING, EYE, GAVEL, HOURGLASS
    @reg(0, 0)
    def _():
        def p(l):
            l.poly([(11, 6), (21, 6), (18, 12), (14, 12)], R_LEATHER[2])
            l.shaded_disc(16, 19, 8.5, R_LEATHER)
            l.box(11, 11, 10, 2, R_GOLD[3])
            l.shaded_disc(16, 19, 3.5, R_GOLD)
        return icon_compose(p)

    @reg(1, 0)
    def _():
        def p(l):
            l.shaded_ring(9, 19, 5.5, 2.8, R_PEWTER)
            l.shaded_ring(23, 19, 5.5, 2.8, R_PEWTER)
            l.line(11, 13, 21, 13, R_PEWTER[2], 2)
            l.box(15, 11, 2, 4, R_PEWTER[3])
        return icon_compose(p)

    @reg(2, 0)  # MAGNIFIER (warm glass — zero cyan)
    def _():
        def p(l):
            l.line(7, 25, 14, 18, R_WOOD[2], 3)
            l.shaded_ring(19, 13, 8, 5, R_GOLD)
            l.disc(19, 13, 5, R_PAPER[3])
            l.line(16, 10, 18, 10, R_PAPER[4], 1.5)
        return icon_compose(p)

    @reg(3, 0)  # HANDSHAKE
    def _():
        def p(l):
            l.line(6, 14, 13, 17, R_PAPER[3], 4)
            l.line(26, 14, 19, 17, R_LEATHER[3], 4)
            l.shaded_rbox(10, 13, 12, 8, 3, R_GOLD)
            l.line(13, 15, 13, 20, IC_INK, 1.3)
            l.line(16, 15, 16, 20, IC_INK, 1.3)
            l.line(19, 15, 19, 20, IC_INK, 1.3)
        return icon_compose(p)

    @reg(4, 0)  # WARNING
    def _():
        def p(l):
            l.poly([(16, 4), (28, 26), (4, 26)], R_AMBER[2])
            l.poly([(16, 7), (25, 24), (7, 24)], R_AMBER[3])
            l.box(15, 11, 2, 8, IC_OUTLINE)
            l.box(15, 21, 2, 2, IC_OUTLINE)
        return icon_compose(p)

    @reg(5, 0)  # EYE
    def _():
        def p(l):
            l.shaded_ellipse(16, 16, 11, 6.5, R_PAPER)
            l.shaded_disc(16, 16, 4.5, R_EMERALD)
            l.disc(16, 16, 2.0, IC_OUTLINE)
            l.box(14, 14, 1, 1, R_PAPER[4])
        return icon_compose(p)

    @reg(6, 0)  # GAVEL
    def _():
        def p(l):
            l.line(8, 25, 21, 12, R_WOOD[2], 3)
            l.shaded_rbox(15, 6, 11, 6, 2, R_BRONZE)
            l.box(16, 7, 2, 4, R_GOLD[3])
            l.shaded_rbox(7, 24, 18, 4, 1, R_WOOD)
        return icon_compose(p)

    @reg(7, 0)  # HOURGLASS (warm parchment glass + gold sand — zero cyan)
    def _():
        def p(l):
            l.shaded_rbox(7, 4, 18, 4, 1, R_BRONZE)
            l.shaded_rbox(7, 24, 18, 4, 1, R_BRONZE)
            l.poly([(9, 8), (23, 8), (17, 16), (15, 16)], R_PAPER[2])
            l.poly([(15, 16), (17, 16), (23, 24), (9, 24)], R_PAPER[2])
            l.poly([(13, 20), (19, 20), (22, 24), (10, 24)], R_GOLD[3])
            l.box(15, 15, 2, 6, R_GOLD[4])
        return icon_compose(p)

    # Row 1: LIGHTNING, SHIELD, SCROLL, QUILL, SEAL, JAIL_BARS, MASK, LOCKPICK
    @reg(0, 1)  # LIGHTNING
    def _():
        def p(l):
            l.poly([(18, 4), (9, 16), (15, 16), (12, 28), (23, 14), (17, 14)], R_AMBER[3])
            l.poly([(17, 6), (11, 15), (16, 15), (18, 8)], R_GOLD[4])
        return icon_compose(p)

    @reg(1, 1)  # SHIELD (gold trim & verdigris/pewter heraldic face — zero cyan)
    def _():
        return icon_compose(lambda l: draw_shield(l, outer_ramp=R_GOLD, inner_ramp=R_VERDIGRIS))

    @reg(2, 1)  # SCROLL
    def _():
        def p(l):
            draw_scroll(l, 5, 4, 20, 24)
            l.hline(9, 19, 11, IC_INK)
            l.hline(9, 18, 15, IC_INK)
            l.hline(9, 16, 19, IC_INK)
        return icon_compose(p)

    @reg(3, 1)  # QUILL
    def _():
        def p(l):
            l.poly([(9, 22), (15, 8), (26, 4), (24, 15), (14, 21)], R_PAPER[3])
            l.poly([(10, 22), (16, 9), (26, 4), (20, 13)], R_GOLD[3])
            l.line(6, 26, 25, 5, R_WOOD[1], 1.8)
        return icon_compose(p)

    @reg(4, 1)  # SEAL
    def _():
        def p(l):
            l.poly([(11, 18), (9, 28), (14, 25), (15, 28)], R_GOLD[2])
            l.poly([(21, 18), (23, 28), (18, 25), (17, 28)], R_GOLD[2])
            l.shaded_disc(16, 13, 8.5, R_RUBY)
            l.star(16, 13, 4.5, 2, 5, R_GOLD)
        return icon_compose(p)

    @reg(5, 1)  # JAIL_BARS
    def _():
        def p(l):
            l.shaded_rbox(5, 5, 22, 22, 1, R_CHARCOAL)
            for bx in (9, 14, 19, 23):
                l.box(bx, 6, 2, 20, R_PEWTER[3])
            l.hline(5, 26, 12, R_PEWTER[2])
            l.hline(5, 26, 20, R_PEWTER[2])
        return icon_compose(p)

    @reg(6, 1)  # MASK
    def _():
        def p(l):
            l.poly([(4, 12), (12, 10), (16, 13), (20, 10), (28, 12), (25, 21), (18, 20), (16, 17), (14, 20), (7, 21)], R_CHARCOAL[2])
            l.ellipse(10, 15, 3, 2, R_PAPER[4])
            l.ellipse(22, 15, 3, 2, R_PAPER[4])
        return icon_compose(p)

    @reg(7, 1)  # LOCKPICK
    def _():
        def p(l):
            l.line(6, 25, 22, 9, R_PEWTER[3], 2)
            l.line(22, 9, 25, 11, R_PEWTER[4], 2)
            l.line(25, 25, 9, 9, R_GOLD[3], 2)
            l.line(9, 9, 7, 12, R_GOLD[4], 2)
        return icon_compose(p)

    # Row 2: BADGE, BELL, CHECK, QUESTION, PADLOCK, HEART, CROWN, COIN
    @reg(0, 2)  # BADGE (gold sheriff star & warm crimson jewel center — zero cyan)
    def _():
        def p(l):
            l.star(16, 16, 11, 5.2, 6, R_GOLD)
            l.shaded_disc(16, 16, 3.5, R_RUBY)
        return icon_compose(p)

    @reg(1, 2)  # BELL
    def _():
        def p(l):
            l.poly([(16, 6), (22, 10), (25, 22), (7, 22), (10, 10)], R_GOLD[2])
            l.poly([(16, 6), (11, 11), (9, 21), (16, 21)], R_GOLD[3])
            l.shaded_rbox(5, 21, 22, 3, 1, R_GOLD)
            l.shaded_disc(16, 26, 2.5, R_BRONZE)
        return icon_compose(p)

    @reg(2, 2)  # CHECK
    def _():
        def p(l):
            l.shaded_disc(16, 16, 10.5, R_EMERALD)
            l.line(10, 16, 14, 21, R_PAPER[4], 3.0)
            l.line(14, 21, 22, 11, R_PAPER[4], 3.0)
        return icon_compose(p)

    @reg(3, 2)  # QUESTION
    def _():
        def p(l):
            l.shaded_rbox(6, 4, 20, 24, 2, R_PAPER)
            l.ring(16, 12, 3.8, 1.6, R_BRONZE[0])
            l.box(12, 12, 3, 4, R_PAPER[2])
            l.box(15, 15, 2, 2, R_BRONZE[0])
            l.box(15, 19, 2, 2, R_BRONZE[0])
        return icon_compose(p)

    @reg(4, 2)  # PADLOCK
    def _():
        def p(l):
            l.ring(16, 12, 6, 3.3, R_PEWTER[3])
            l.shaded_rbox(7, 13, 18, 14, 2, R_GOLD)
            l.disc(16, 18, 2.0, IC_OUTLINE)
            l.box(15, 19, 2, 4, IC_OUTLINE)
        return icon_compose(p)

    @reg(5, 2)  # HEART
    def _():
        return icon_compose(lambda l: l.heart(16, 16, 10, 10, R_RUBY))

    @reg(6, 2)  # CROWN (ruby/emerald gems — zero cyan)
    def _():
        def p(l):
            l.poly([(4, 23), (3, 10), (9, 16), (16, 7), (23, 16), (29, 10), (28, 23)], R_GOLD[2])
            l.shaded_rbox(4, 21, 24, 5, 1, R_GOLD)
            l.shaded_disc(16, 17, 2.2, R_RUBY)
            l.box(7, 22, 3, 2, R_EMERALD[3])
            l.box(22, 22, 3, 2, R_EMERALD[3])
            l.disc(16, 7, 1.5, R_GOLD[4])
        return icon_compose(p)

    @reg(7, 2)  # COIN
    def _():
        def p(l):
            l.shaded_disc(16, 16, 10, R_GOLD)
            l.ring(16, 16, 7.5, 6.2, R_GOLD[1])
            l.box(14, 11, 4, 10, R_GOLD[4])
        return icon_compose(p)

    # Row 3: SKULL, COMPASS, CHAIN, BOOT, SPEECH, HAND_STOP, STAR, BOOK
    @reg(0, 3)  # SKULL
    def _():
        def p(l):
            l.shaded_rbox(7, 5, 18, 17, 4, R_RUBY)
            l.box(11, 21, 10, 5, R_RUBY[1])
            l.box(10, 11, 4, 4, IC_OUTLINE)
            l.box(18, 11, 4, 4, IC_OUTLINE)
            l.box(15, 16, 2, 2, IC_OUTLINE)
            for tx in (12, 15, 18):
                l.box(tx, 22, 2, 3, R_PAPER[4])
        return icon_compose(p)

    @reg(1, 3)  # COMPASS (crimson + pewter needle — zero cyan)
    def _():
        def p(l):
            l.shaded_disc(16, 16, 11, R_GOLD)
            l.shaded_disc(16, 16, 8, R_PAPER)
            l.poly([(16, 8), (19, 16), (13, 16)], R_RUBY[2])
            l.poly([(16, 24), (19, 16), (13, 16)], R_PEWTER[2])
            l.disc(16, 16, 1.5, R_GOLD[4])
        return icon_compose(p)

    @reg(2, 3)  # CHAIN
    def _():
        def l1(l):
            l.shaded_ring(12, 20, 6, 3.2, R_PEWTER)
        def l2(l):
            l.shaded_ring(20, 12, 6, 3.2, R_GOLD)
        return icon_compose(l1, l2)

    @reg(3, 3)  # BOOT
    def _():
        def p(l):
            l.shaded_rbox(7, 6, 9, 14, 1, R_LEATHER)
            l.shaded_rbox(7, 18, 16, 6, 2, R_LEATHER)
            l.box(7, 23, 16, 3, R_CHARCOAL[1])
            l.box(7, 6, 9, 3, R_GOLD[2])
        return icon_compose(p)

    @reg(4, 3)  # SPEECH (warm parchment bubble — zero cyan)
    def _():
        def p(l):
            l.shaded_rbox(5, 6, 22, 15, 4, R_PAPER)
            l.poly([(8, 20), (14, 20), (7, 26)], R_PAPER[1])
            for dx in (11, 16, 21):
                l.box(dx - 1, 13, 2, 2, IC_INK)
        return icon_compose(p)

    @reg(5, 3)  # HAND_STOP
    def _():
        def p(l):
            l.shaded_rbox(9, 13, 14, 13, 3, R_PAPER)
            for fx, fy, fh in [(9, 6, 9), (13, 4, 11), (17, 5, 10), (21, 7, 8)]:
                l.shaded_rbox(fx, fy, 3, fh, 1, R_PAPER)
            l.shaded_rbox(5, 15, 5, 6, 1, R_PAPER)
        return icon_compose(p)

    @reg(6, 3)  # STAR
    def _():
        return icon_compose(lambda l: l.star(16, 16, 11, 4.8, 5, R_GOLD))

    @reg(7, 3)  # BOOK
    def _():
        def p(l):
            l.shaded_rbox(5, 4, 21, 24, 2, R_LEATHER)
            l.vline(9, 5, 26, R_LEATHER[0])
            l.box(8, 24, 17, 3, R_PAPER[2])
            l.shaded_rbox(22, 12, 5, 6, 1, R_GOLD)
            l.box(13, 8, 8, 5, R_PAPER[2])
        return icon_compose(p)

    assert len(painters) == 32, f"expected 32 icons, got {len(painters)}"
    for (col_idx, row_idx), fn in painters.items():
        fn().draw_into(atlas, col_idx, row_idx)
    return atlas


def build_all():
    return {
        "panel_frame.png": generate_panel_frame(),
        "crest_scales.png": generate_crest_scales(),
        "title_banner.png": generate_title_banner(),
        "panel_parchment.png": generate_panel_parchment(),
        "portrait_frame.png": generate_portrait_frame(),
        "section_well.png": generate_section_well(),
        "row_idle.png": generate_row_plate(ROW_IDLE_BG, ROW_IDLE_RIM, ROW_IDLE_INNER, ROW_IDLE_SHADOW),
        "row_hover.png": generate_row_plate(ROW_HOVER_BG, ROW_HOVER_RIM, ROW_HOVER_INNER, OBSIDIAN),
        "row_pressed.png": generate_row_plate(ROW_PRESSED_BG, ROW_PRESSED_RIM, ROW_PRESSED_INNER, OBSIDIAN),
        "row_disabled.png": generate_row_plate(ROW_DISABLED_BG, ROW_DISABLED_RIM, ROW_DISABLED_INNER, OBSIDIAN),
        "row_selected_cyan.png": generate_row_selected_cyan(),
        "button_idle.png": generate_button_plate(CHARCOAL_MID, GOLD_LIGHT, BRONZE_DARK, CHARCOAL_SOFT, GOLD_HIGHLIGHT),
        "button_hover.png": generate_button_plate(ROW_HOVER_BG, ACCENT_BRIGHT, ACCENT_MID, ROW_HOVER_INNER, ACCENT_WHITE),
        "button_pressed.png": generate_button_plate(ROW_PRESSED_BG, GOLD_MID, BRONZE_DEEP, ROW_PRESSED_INNER, GOLD_LIGHT),
        "button_disabled.png": generate_button_plate(ROW_DISABLED_BG, ROW_DISABLED_RIM, OBSIDIAN, ROW_DISABLED_INNER, ROW_DISABLED_RIM),
        "button_danger.png": generate_button_plate(BTN_DANGER_BG, CRIMSON_BRIGHT, CRIMSON_DARK, BTN_DANGER_INNER, CRIMSON_SPEC),
        "tab_idle.png": generate_tab_plate("idle"),
        "tab_active.png": generate_tab_plate("active"),
        "tab_hover.png": generate_tab_plate("hover"),
        "hud_plate.png": generate_hud_plate(),
        "toast_plate.png": generate_toast_plate(),
        "ornaments.png": generate_ornaments(),
        "icons.png": generate_icons(),
    }


def write_preview(textures, preview_path):
    scale = 3
    cols = 4
    pad = 24
    label_h = 16
    items = list(textures.items())
    cell_w = 256 * 2 + pad
    cell_h = 256 * 1 + pad + label_h
    rows = (len(items) + cols - 1) // cols
    sheet = Image.new("RGBA", (cols * cell_w + pad, rows * cell_h + pad), (24, 19, 15, 255))
    draw = ImageDraw.Draw(sheet)
    for idx, (name, img) in enumerate(items):
        r, c_idx = divmod(idx, cols)
        x = pad + c_idx * cell_w
        y = pad + r * cell_h
        z = 1 if name == "icons.png" else scale
        up = img.resize((img.width * z, img.height * z), Image.Resampling.NEAREST)
        sheet.paste(up, (x, y + label_h), up)
        draw.text((x, y), f"{name} ({img.width}x{img.height})", fill=(235, 220, 190, 255))
    Path(preview_path).parent.mkdir(parents=True, exist_ok=True)
    sheet.save(preview_path, "PNG")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="Verify generated PNGs match disk bytes.")
    parser.add_argument("--preview", help="Write nearest-neighbor inspection contact sheet.")
    args = parser.parse_args()

    textures = build_all()
    if args.preview:
        write_preview(textures, args.preview)

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    if args.check:
        mismatches = []
        for name, img in textures.items():
            target = OUT_DIR / name
            if not target.exists():
                mismatches.append(f"missing: {target}")
                continue
            buf = io.BytesIO()
            img.save(buf, "PNG")
            if buf.getvalue() != target.read_bytes():
                mismatches.append(f"stale: {target}")
        if mismatches:
            print("\n".join(mismatches), file=sys.stderr)
            return 1
        print(f"OK: {len(textures)} CINEMATIC crime textures match generator output.")
        return 0

    for name, img in textures.items():
        img.save(OUT_DIR / name, "PNG")
    print(f"Generated {len(textures)} CINEMATIC crime textures in {OUT_DIR}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
