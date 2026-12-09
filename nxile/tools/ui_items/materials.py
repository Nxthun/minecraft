"""Awakening material icons (Phase 16), 16x16 pixel art drawn by code in the Nxile palette, plus a preview sheet.
Usage (needs Pillow): python3 materials.py <out dir>
Writes rift_ember.png, abyssal_core.png, sovereign_sigil.png and materials-preview.png (16x scale, dark and light)."""
import os
import sys

from PIL import Image, ImageDraw

T = (0, 0, 0, 0)
OUT = (11, 10, 16, 255)


def grid(rows, pal):
    im = Image.new("RGBA", (16, 16), T)
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch != ".":
                im.putpixel((x, y), pal[ch])
    return im


# Rift Ember: a violet crystal shard with a hot amber core, the C-rank rift's spark
EMBER = grid([
    "................",
    ".......o........",
    "......oLo.......",
    "......oLLo......",
    ".....oLAlo......",
    ".....oLAalo.....",
    "....oLAYAalo....",
    "....oLAYYAlo....",
    "...oLAYWYAalo...",
    "...oLAYYYAalo...",
    "....oLAYAalo....",
    "....oDLAAldo....",
    ".....oDLldo.....",
    "......oDdo......",
    ".......oo.......",
    "................",
], {"o": OUT, "L": (215, 198, 255, 255), "l": (168, 118, 255, 255), "a": (106, 43, 217, 255), "A": (255, 160, 70, 255),
    "Y": (255, 200, 87, 255), "W": (255, 248, 220, 255), "D": (60, 24, 120, 255), "d": (42, 15, 79, 255)})

# Abyssal Core: a dark orb ringed in cyan, a deep blue eye inside
CORE = grid([
    "................",
    ".....oooooo.....",
    "....oCCccCCo....",
    "...oCbbbbbbCo...",
    "..oCbbBBBBbbCo..",
    "..oCbBBNNBBbco..",
    ".oCbBBNWWNBBbCo.",
    ".oCbBNWWWWNBbco.",
    ".oCbBNWWWWNBbco.",
    ".oCbBBNWWNBBbCo.",
    "..oCbBBNNBBbco..",
    "..ocbbBBBBbbco..",
    "...ocbbbbbbco...",
    "....occCCcco....",
    ".....oooooo.....",
    "................",
], {"o": OUT, "C": (127, 211, 255, 255), "c": (60, 198, 231, 255), "b": (20, 18, 40, 255), "B": (30, 40, 90, 255),
    "N": (60, 120, 220, 255), "W": (190, 235, 255, 255)})

# Sovereign Sigil: a gold crown-ring with a violet gem, the S-rank seal
SIGIL = grid([
    "................",
    "..o...o..o...o..",
    ".oGo.oGooGo.oGo.",
    ".oGGoGGGGGGoGGo.",
    "..oGGGGGGGGGGo..",
    ".oGggggggggggGo.",
    ".oGgoooooooogGo.",
    ".oGgoLLaalaogGo.",
    ".oGgoLaaaadogGo.",
    ".oGgooaaadoogGo.",
    ".oGgoooddooogGo.",
    "..oGgoooooogGo..",
    "...oGGggggGGo...",
    "....ooGGGGoo....",
    "......oooo......",
    "................",
], {"o": OUT, "G": (255, 200, 87, 255), "g": (200, 140, 40, 255), "L": (215, 198, 255, 255), "l": (168, 118, 255, 255),
    "a": (106, 43, 217, 255), "d": (42, 15, 79, 255)})

ITEMS = [("rift_ember", "Rift Ember", EMBER), ("abyssal_core", "Abyssal Core", CORE), ("sovereign_sigil", "Sovereign Sigil", SIGIL)]


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    for name, _, im in ITEMS:
        im.save(os.path.join(out, name + ".png"))
    s = 16
    sheet = Image.new("RGBA", (len(ITEMS) * (16 * s + 40) + 40, 2 * (16 * s + 40) + 70), (11, 10, 16, 255))
    d = ImageDraw.Draw(sheet)
    for i, (_, label, im) in enumerate(ITEMS):
        x = 40 + i * (16 * s + 40)
        d.text((x, 12), label, fill=(215, 198, 255))
        for j, bg in enumerate([(20, 18, 28, 255), (198, 198, 198, 255)]):   # Nxile panel and vanilla slot grey
            y = 40 + j * (16 * s + 30)
            d.rectangle([x, y, x + 16 * s - 1, y + 16 * s - 1], fill=bg)
            big = im.resize((16 * s, 16 * s), Image.NEAREST)
            sheet.alpha_composite(big, (x, y))
    sheet.save(os.path.join(out, "materials-preview.png"))
    print("wrote", len(ITEMS), "icons and materials-preview.png")


if __name__ == "__main__":
    main()
