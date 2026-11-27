"""Crystal Catalyst screen icons (16x16). Block textures: make_slab_assets.py (hologram and band retired 2026-11-27).

Usage: python -I tools/make_catalyst_assets.py
Writes into src/main/resources/assets/evotweaks/textures/gui/catalyst/*.png.
Same icon style as make_field_icons.py: 12x12 pixel art at (2, 2) with a 1 px dark outline.
"""
import os
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources", "assets", "evotweaks", "textures")

PAL = {
    "G": (0x6F, 0xF0, 0x8A), "g": (0x2F, 0x9E, 0x4F),  # Catalyst green
    "W": (0xF2, 0xF2, 0xF6), "M": (0xB8, 0xB8, 0xC6), "d": (0x60, 0x60, 0x6C),
    "Y": (0xFF, 0xE0, 0x66), "O": (0xFF, 0x9A, 0x1F), "R": (0xE8, 0x2A, 0x2A), "r": (0x6A, 0x10, 0x10),
}
OUTLINE = (0x14, 0x14, 0x1A)

ICONS = {
    # Graph: three nodes and their links
    "graph": """
.........GG.
........GGGG
.......gGGGG
......g..GG.
GG...g......
GGGGg.......
GGGG........
.GG.g.......
.....g...GG.
......g.GGGG
.......gGGGG
.........GG.""",
    # Crystals list: dots and lines
    "nodes": """
............
GG.WWWWWWWW.
GG.MMMMMMMM.
............
GG.WWWWWWWW.
GG.MMMMMMMM.
............
GG.WWWWWWWW.
GG.MMMMMMMM.
............
GG.WWWWWWWW.
GG.MMMMMMMM.""",
    # Machines: a machine block with a lit core
    "machines": """
MMMMMMMMMMMM
M..........M
M.dddddddd.M
M.d......d.M
M.d.GGGG.d.M
M.d.GGGG.d.M
M.d.GGGG.d.M
M.d.GGGG.d.M
M.d......d.M
M.dddddddd.M
M..........M
MMMMMMMMMMMM""",
    # Alerts: warning triangle
    "alerts": """
.....YY.....
.....YY.....
....YYYY....
....YrrY....
...YYrrYY...
...YYrrYY...
..YYYrrYYY..
..YYYrrYYY..
.YYYYYYYYYY.
.YYYYrrYYYY.
YYYYYYYYYYYY
YYYYYYYYYYYY""",
    # World overlay: an eye with a green iris
    "overlay": """
............
............
....WWWW....
..WW....WW..
.W...GG...W.
W...GgGG...W
W...GGgG...W
.W...GG...W.
..WW....WW..
....WWWW....
............
............""",
    # Units per tick: "/t"
    "unit_t": """
.........W..
........W...
.......W....
......W.....
.....W..GG..
....W...GG..
...W..GGGGGG
..W.....GG..
.W......GG..
W.......GG..
........GG.G
.........GG.""",
    # Units per second: "/s"
    "unit_s": """
.........W..
........W...
.......W....
......W.....
.....W.GGGG.
....W.GG....
...W..GG....
..W....GGG..
.W.......GG.
W........GG.
......GGGG..
............""",
    # Only problems: exclamation mark
    "problems": """
.....RR.....
.....RR.....
.....RR.....
.....RR.....
.....RR.....
.....RR.....
.....RR.....
.....RR.....
............
............
.....RR.....
.....RR.....""",
    # Redstone off: unlit dust in a ring
    "red_0": """
...MMMMMM...
..M......M..
.M........M.
M...rrrr...M
M..rrrrrr..M
M..rrrrrr..M
M..rrrrrr..M
M..rrrrrr..M
M...rrrr...M
.M........M.
..M......M..
...MMMMMM...""",
    # Redstone: signal while charge is low (lit dust over a low bar)
    "red_1": """
....RRRR....
...RRRRRR...
...RRRRRR...
....RRRR....
............
MMMMMMMMMMMM
M..........M
MRR........M
MRR........M
MRR........M
M..........M
MMMMMMMMMMMM""",
    # Redstone: signal on alert (lit dust next to a warning mark)
    "red_2": """
.......YY...
.......YY...
.......YY...
.......YY...
.......YY...
............
.......YY...
..RRRR......
.RRRRRR.....
.RRRRRR.....
.RRRRRR.....
..RRRR......""",
}


def grid(art):
    rows = art.strip("\n").split("\n")
    assert all(len(r) == 12 for r in rows) and len(rows) == 12, art
    return rows


def icon(art):
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    filled = set()
    for y, row in enumerate(grid(art)):
        for x, c in enumerate(row):
            if c != ".":
                img.putpixel((x + 2, y + 2), PAL[c] + (255,))
                filled.add((x + 2, y + 2))
    for (x, y) in list(filled):
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            p = (x + dx, y + dy)
            if p not in filled and 0 <= p[0] < 16 and 0 <= p[1] < 16:
                img.putpixel(p, OUTLINE + (255,))
    return img


def main():
    gui = os.path.join(ROOT, "gui", "catalyst")
    os.makedirs(gui, exist_ok=True)
    for name, art in ICONS.items():
        icon(art).save(os.path.join(gui, name + ".png"))
    print("wrote", len(ICONS), "icons")


if __name__ == "__main__":
    main()
