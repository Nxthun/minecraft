"""Placeholder Divergent texture (step 6a): a 64x64 humanoid (zombie layout) in near-black, cracked ash, with a pale
featureless mask, hollow eyes and a faint red glow in them. Writes assets/nxile/textures/entity/divergent.png and a 8x
preview next to this file. Run (needs Pillow; Vega has none, so run on altair): python3 -I gen_divergent_texture.py [OUT_PNG]
"""
import random
import sys
from pathlib import Path

from PIL import Image

OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else \
    Path(__file__).resolve().parent.parent / "mod" / "src" / "main" / "resources" / "assets" / "nxile" / "textures" / "entity" / "divergent.png"
OUT.parent.mkdir(parents=True, exist_ok=True)
rng = random.Random(13)


def hx(h, a=255):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)


img = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
body = [hx(c) for c in ("#121016", "#17141C", "#1C1822", "#0E0C11", "#211C27")]


def fill(x0, y0, x1, y1, pal, crack=0.0):
    for y in range(y0, y1):
        for x in range(x0, x1):
            c = pal[int(rng.random() * len(pal))]
            if rng.random() < crack:
                c = hx("#3A3340")   # ash cracks
            img.putpixel((x, y), c)


# base layer: head, body, right arm, right leg (the left limbs mirror these in the zombie model)
fill(0, 0, 32, 16, body, 0.04)
fill(16, 16, 40, 32, body, 0.06)
fill(40, 16, 56, 32, body, 0.05)
fill(0, 16, 16, 32, body, 0.05)

# the mask: the whole front of the head, pale bone, no mouth
mask = [hx(c) for c in ("#CFC8BD", "#C6BFB3", "#D8D2C8", "#BDB5A8")]
fill(8, 8, 16, 16, mask, 0.0)
for x, y in ((9, 11), (10, 11), (13, 11), (14, 11), (9, 12), (14, 12)):   # hollow eyes
    img.putpixel((x, y), hx("#050406"))
img.putpixel((10, 12), hx("#8A0F1A"))
img.putpixel((13, 12), hx("#8A0F1A"))
for y in range(13, 16):   # a crack down the mask
    img.putpixel((12, y), hx("#8E8678"))

# long pale fingers at the ends of the arms
for x in range(40, 56):
    for y in range(29, 32):
        img.putpixel((x, y), mask[(x + y) % len(mask)])
# a seam of ribs on the chest
for y in (22, 24, 26):
    for x in range(21, 27):
        img.putpixel((x, y), hx("#2E2834"))

img.save(OUT)
img.resize((512, 512), Image.NEAREST).save(Path(__file__).resolve().parent / "divergent_preview.png")
print("wrote", OUT)
