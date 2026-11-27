"""Draw the Field Crystal screen's button icons (16x16, transparent, Draconic palette, dark outline).

Usage: python -I tools/make_field_icons.py [out dir]
Default out dir: src/main/resources/assets/evotweaks/textures/gui/field_crystal

Each icon is a 12x12 pixel map placed at (2, 2), then given a 1 px dark outline (4-neighbour) so it reads on both the
green "on" and the grey "off" button faces. Row icons (locate_small) are 8x8 with no outline.
"""
import os
import sys
from PIL import Image

PAL = {
    "T": (0x4F, 0xF0, 0xE0), "t": (0x1E, 0x9C, 0x94),  # teal: Field Crystal identity
    "O": (0xFF, 0x9A, 0x1F), "Y": (0xFF, 0xE0, 0x66),  # Draconic orange / hot yellow
    "R": (0xE8, 0x2A, 0x2A), "r": (0x6A, 0x10, 0x10),  # red, unlit red
    "P": (0xA8, 0x50, 0xFF), "p": (0x5A, 0x2A, 0x9A),  # chaotic purple
    "W": (0xF2, 0xF2, 0xF6), "M": (0xB8, 0xB8, 0xC6), "g": (0x60, 0x60, 0x6C),  # white, metal, dark metal
}
OUTLINE = (0x14, 0x14, 0x1A)

ICONS = {
    # Show area: selection-box corners around a crystal
    "area": """
TTTT....TTTT
T..........T
T..........T
T....TT....T
....TWWT....
...TWPPWT...
...TWPPWT...
....TWWT....
T....TT....T
T..........T
T..........T
TTTT....TTTT""",
    # Power arcs: Draconic lightning bolt
    "arcs": """
.......OOOO.
......OYYO..
.....OYYO...
....OYYO....
...OYYOOOOO.
..OYYYYYYYO.
..OOOOOYYO..
.....OYYO...
....OYYO....
...OYYO.....
..OYO.......
..OO........""",
    # Redstone ignored: plain dust dot inside a metal ring (signal does not matter)
    "red_0": """
...MMMMMM...
..M......M..
.M........M.
M...rRRr...M
M..rRRRRr..M
M..RRRRRR..M
M..RRRRRR..M
M..rRRRRr..M
M...rRRr...M
.M........M.
..M......M..
...MMMMMM...""",
    # Needs a signal: lit dust with rays
    "red_1": """
.....YY.....
..Y..YY..Y..
...Y....Y...
.....RR.....
....RYYR....
YY.RYWWYR.YY
YY.RYWWYR.YY
....RYYR....
.....RR.....
...Y....Y...
..Y..YY..Y..
.....YY.....""",
    # Needs no signal: unlit dust, struck through
    "red_2": """
..........RR
.........RR.
....rrrrRR..
...rrrrRRr..
..rrrrRRrrr.
..rrrRRrrrr.
..rrRRrrrrr.
..rRRrrrrrr.
..RRrrrrrr..
.RRrrrrrr...
RR..........
R...........""",
    # List mode All: every machine
    "mode_all": """
TTT.TTT.TTT.
TWT.TWT.TWT.
TTT.TTT.TTT.
............
TTT.TTT.TTT.
TWT.TWT.TWT.
TTT.TTT.TTT.
............
TTT.TTT.TTT.
TWT.TWT.TWT.
TTT.TTT.TTT.
............""",
    # Allow list: list lines with a teal tick
    "mode_allow": """
............
MMMMM.......
..........TT
MMMMM....TT.
........TT..
MMMMM..TT...
.T....TT....
.TT..TT.....
..TTTT......
...TT.......
............
............""",
    # Deny list: list lines with a red cross
    "mode_deny": """
............
MMMMM.......
............
MMMMM.RR..RR
.......RRRR.
MMMMM...RR..
.......RRRR.
......RR..RR
............
MMMMM.......
............
............""",
    # Sort nearest first: target rings around the crystal
    "sort_near": """
....OOOO....
..OO....OO..
.O........O.
.O..TTTT..O.
O..T....T..O
O..T.PP.T..O
O..T.PP.T..O
O..T....T..O
.O..TTTT..O.
.O........O.
..OO....OO..
....OOOO....""",
    # Sort emptiest first: fill bars, emptiest on the left
    "sort_empty": """
.........TTT
.........TWT
.........TWT
.....OOO.TWT
.....OYO.TWT
.....OYO.TWT
.....OYO.TWT
.RRR.OYO.TWT
.RWR.OYO.TWT
.RRR.OOO.TTT
............
MMMMMMMMMMMM""",
}

SMALL = {
    # Per-row locate button: an eye (drawn dim when off, full colour when highlighting)
    "locate_small": """
........
..WWWW..
.W.TT.W.
W.TPPT.W
W.TPPT.W
.W.TT.W.
..WWWW..
........""",
}


def grid(art):
    rows = [r for r in art.strip("\n").split("\n")]
    w = len(rows[0])
    assert all(len(r) == w for r in rows), "ragged rows"
    return rows


def draw(art, size, at, outline):
    rows = grid(art)
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    filled = set()
    for y, row in enumerate(rows):
        for x, c in enumerate(row):
            if c != ".":
                img.putpixel((x + at, y + at), PAL[c] + (255,))
                filled.add((x + at, y + at))
    if outline:
        for (x, y) in filled:
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                p = (x + dx, y + dy)
                if p not in filled and 0 <= p[0] < size and 0 <= p[1] < size:
                    img.putpixel(p, OUTLINE + (255,))
    return img


def main(out):
    os.makedirs(out, exist_ok=True)
    for name, art in ICONS.items():
        assert len(grid(art)) == 12 and len(grid(art)[0]) == 12, name
        draw(art, 16, 2, True).save(os.path.join(out, name + ".png"))
    for name, art in SMALL.items():
        draw(art, 8, 0, False).save(os.path.join(out, name + ".png"))
    # contact sheet at 8x for a quick look (not shipped)
    names = list(ICONS) + list(SMALL)
    sheet = Image.new("RGBA", (len(names) * 18 * 8, 2 * 18 * 8), (0x2A, 0x2A, 0x2A, 255))
    for i, n in enumerate(names):
        icon = Image.open(os.path.join(out, n + ".png"))
        for j, bg in enumerate(((0x40, 0xC0, 0x40, 255), (0x6A, 0x6A, 0x6A, 255))):
            tile = Image.new("RGBA", (16, 16), bg)
            tile.alpha_composite(icon, ((16 - icon.width) // 2, (16 - icon.height) // 2))
            sheet.paste(tile.resize((128, 128), Image.NEAREST), (i * 144 + 8, j * 144 + 8))
    sheet_path = os.environ.get("ICON_SHEET")
    if sheet_path:
        sheet.save(sheet_path)
    print("wrote", len(names), "icons to", out)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources",
                                                            "assets", "evotweaks", "textures", "gui", "field_crystal"))
