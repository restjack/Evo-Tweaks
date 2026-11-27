"""Field Crystal + Crystal Catalyst slab textures and block models (the 2026-11-27 Draconic restyle).

Usage: python -I tools/make_slab_assets.py
Reads DE's Core Monitor side texture (dark machined metal, light rim, purple strip) from the Draconic fork and writes:
  textures/block/field_crystal_side_<tier>.png   strip recoloured to the tier
  textures/block/field_crystal_top_<tier>.png    strip removed, dark socket, one pip per tier in the corners
  textures/block/field_crystal_bottom.png        strip removed
  textures/block/crystal_catalyst_side.png       DE purple strip kept
  textures/block/crystal_catalyst_top.png        socket, no pips
  models/block/field_crystal.json (+ one child per tier) and models/block/crystal_catalyst.json
The renderers add the crystal on top; see FieldCrystalModel / CatalystModel.
"""
import json
import os
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "src", "main", "resources", "assets", "evotweaks")
DE_SIDE = r"E:\Modding\Draconic-Evolution\src\main\resources\assets\draconicevolution\textures\block\core_monitor\core_monitor_side.png"

PURPLE = (0x88, 0x00, 0xFF)
# DE tier colours: Draconium silver, Wyvern purple, Draconic orange, Chaotic red
TIERS = {"basic": (0xC9, 0xCE, 0xD8), "wyvern": PURPLE, "draconic": (0xFF, 0x6A, 0x00), "chaotic": (0xE0, 0x14, 0x3C)}
STRIP_ROW = 12
RIM, RECESS, SCREEN = (0x6C, 0x6C, 0x78), (0x26, 0x26, 0x2E), (0x0B, 0x07, 0x10)
PIPS = [(2, 2), (13, 2), (13, 13), (2, 13)]


def recolour(img, frm, to):
    out = img.copy()
    px = out.load()
    for y in range(16):
        for x in range(16):
            if px[x, y][:3] == frm:
                px[x, y] = to + (255,)
    return out


def no_strip(img):
    out = img.copy()
    out.paste(img.crop((0, STRIP_ROW - 1, 16, STRIP_ROW)), (0, STRIP_ROW))
    return out


def top(img, pips, colour):
    out = no_strip(img)
    px = out.load()
    for y in range(4, 12):
        for x in range(4, 12):
            px[x, y] = (RECESS if x in (4, 11) or y in (4, 11) else SCREEN) + (255,)
    for x, y in [(4, 4), (11, 4), (4, 11), (11, 11)]:
        px[x, y] = RIM + (255,)
    for x, y in PIPS[:pips]:
        px[x, y] = colour + (255,)
    return out


def slab_model(textures):
    side = {"uv": [0, 11, 16, 16], "texture": "#side"}
    return {
        "parent": "minecraft:block/block",
        "textures": dict(textures, particle="#side"),
        "elements": [{
            "from": [0, 0, 0], "to": [16, 5, 16],
            "faces": {
                "north": dict(side, cullface="north"), "south": dict(side, cullface="south"),
                "east": dict(side, cullface="east"), "west": dict(side, cullface="west"),
                "up": {"uv": [0, 0, 16, 16], "texture": "#top"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#bottom", "cullface": "down"},
            },
        }],
    }


def save_json(path, data):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


def main():
    base = Image.open(DE_SIDE).convert("RGBA")
    tex = os.path.join(ASSETS, "textures", "block")
    models = os.path.join(ASSETS, "models", "block")
    no_strip(base).save(os.path.join(tex, "field_crystal_bottom.png"))
    for i, (name, colour) in enumerate(TIERS.items()):
        recolour(base, PURPLE, colour).save(os.path.join(tex, f"field_crystal_side_{name}.png"))
        top(base, i + 1, colour).save(os.path.join(tex, f"field_crystal_top_{name}.png"))
        save_json(os.path.join(models, f"{name}_field_crystal.json"), {
            "parent": "evotweaks:block/field_crystal",
            "textures": {"side": f"evotweaks:block/field_crystal_side_{name}", "top": f"evotweaks:block/field_crystal_top_{name}"}})
    base.save(os.path.join(tex, "crystal_catalyst_side.png"))
    top(base, 0, PURPLE).save(os.path.join(tex, "crystal_catalyst_top.png"))
    save_json(os.path.join(models, "field_crystal.json"), slab_model({
        "side": "evotweaks:block/field_crystal_side_basic", "top": "evotweaks:block/field_crystal_top_basic",
        "bottom": "evotweaks:block/field_crystal_bottom"}))
    save_json(os.path.join(models, "crystal_catalyst.json"), {
        "parent": "evotweaks:block/field_crystal",
        "textures": {"side": "evotweaks:block/crystal_catalyst_side", "top": "evotweaks:block/crystal_catalyst_top"}})

    # self-check: tier strip is where the side face's UV window sees it, and the top has the right pip count
    s = Image.open(os.path.join(tex, "field_crystal_side_draconic.png")).convert("RGB")
    assert 11 <= STRIP_ROW < 16 and s.getpixel((8, STRIP_ROW)) == TIERS["draconic"]
    t = Image.open(os.path.join(tex, "field_crystal_top_chaotic.png")).convert("RGB")
    assert sum(t.getpixel(p) == TIERS["chaotic"] for p in PIPS) == 4
    print("ok")


if __name__ == "__main__":
    main()
