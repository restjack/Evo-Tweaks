"""Draw a quest-chapter title in the FTB Evolution 2 style: Minecraft's pixel font, solid colour, dark drop shadow.

Usage: python -I tools/make_logo.py <minecraft client jar> <out.png> <colour hex> <TEXT LINE> [<colour hex> <TEXT LINE> ...]
"""
import io
import sys
import zipfile
from PIL import Image

SCALE = 4


def glyphs(jar):
    sheet = Image.open(io.BytesIO(zipfile.ZipFile(jar).read("assets/minecraft/textures/font/ascii.png"))).convert("RGBA")
    cell = sheet.width // 16
    out = {}
    for code in range(32, 127):
        g = sheet.crop(((code % 16) * cell, (code // 16) * cell, (code % 16 + 1) * cell, (code // 16 + 1) * cell))
        cols = [x for x in range(cell) if any(g.getpixel((x, y))[3] for y in range(cell))]
        out[chr(code)] = g.crop((0, 0, max(cols) + 1 if cols else cell // 2, cell))
    return out, cell


def line(font, cell, text, rgb):
    w = sum(font[c].width + 1 for c in text)
    img = Image.new("RGBA", (w + 1, cell + 1))
    shadow = tuple(v // 4 for v in rgb)
    x = 0
    for c in text:
        mask = font[c].split()[3]
        img.paste(Image.new("RGBA", font[c].size, shadow + (255,)), (x + 1, 1), mask)
        img.paste(Image.new("RGBA", font[c].size, rgb + (255,)), (x, 0), mask)
        x += font[c].width + 1
    return img


def main(jar, out, *pairs):
    font, cell = glyphs(jar)
    lines = [line(font, cell, pairs[i + 1], tuple(bytes.fromhex(pairs[i]))) for i in range(0, len(pairs), 2)]
    w = max(l.width for l in lines)
    img = Image.new("RGBA", (w, sum(l.height for l in lines)))
    y = 0
    for l in lines:
        img.paste(l, ((w - l.width) // 2, y))
        y += l.height
    img.resize((img.width * SCALE, img.height * SCALE), Image.NEAREST).save(out)
    print(out, img.width * SCALE, img.height * SCALE)


if __name__ == "__main__":
    main(*sys.argv[1:])
