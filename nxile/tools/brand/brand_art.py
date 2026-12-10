# Brand art (owner round 44 picked gate-portal + wm-title). Copied from nxile's tools/gen_pixel_styles2.py, made importable.
"""Deepslate direction, round 2: three rift-gate icons, three wordmark letter styles and a
frosted (acrylic) panel over a pixel scene.

Usage: python3 gen_pixel_styles2.py OUTDIR
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image

OUT = Path(".")


def hx(h, a=255):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)


def shade(c, d):
    return tuple(max(0, min(255, c[i] + d)) for i in range(3)) + (c[3] if len(c) > 3 else 255,)


DS = [hx(c) for c in ("#2E2E36", "#34343D", "#3B3B45", "#292930", "#41414C")]
RIFT = [hx(c) for c in ("#1A0F33", "#2E1A5C", "#4A2C8F", "#6E45C4", "#9A7BEA", "#C6B2FF", "#E9E0FF", "#FFFFFF")]
TEAL = [hx(c) for c in ("#1E5A57", "#2C7F76", "#5EE6C8", "#B8FFF0")]


def ds_tex(rng, x, y, brick=False):
    c = DS[int(rng.random() * len(DS))]
    if brick:
        row = y // 4
        if y % 4 == 3:
            return hx("#1C1C22")
        if (x + (row % 2) * 3) % 6 == 5:
            return hx("#202027")
    elif y % 4 == 0 and rng.random() < 0.5:
        return hx("#24242B")
    return c


def night_bg(img, rng):
    px = img.load()
    W, H = img.size
    for y in range(H):
        for x in range(W):
            t = y / H
            px[x, y] = hx("#121A2A") if t < 0.45 and ((x + y) % 2 == 0 or t < 0.3) else hx("#0B0E14")
    for _ in range(6):
        px[rng.randrange(W), rng.randrange(H // 2)] = hx("#8A91A0")
    for y in range(H - 3, H):
        for x in range(W):
            px[x, y] = shade(ds_tex(rng, x, y), -10)


def bevel_frame(px, frame, W, H):
    """frame: set of pixels. Light where the pixel above/left is outside, dark where below/right is outside."""
    for (x, y) in frame:
        c = px[x, y]
        if (x, y - 1) not in frame or (x - 1, y) not in frame:
            c = shade(c, 34)
        elif (x, y + 1) not in frame or (x + 1, y) not in frame:
            c = shade(c, -22)
        px[x, y] = c
    for (x, y) in frame:
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            n = (x + dx, y + dy)
            if n not in frame and 0 <= n[0] < W and 0 <= n[1] < H and px[n][:3] != (0, 0, 0):
                pass


def vortex(px, inside, cx, cy, twist=0.55, arms=2):
    for (x, y) in inside:
        dx, dy = x - cx, y - cy
        r = math.hypot(dx, dy * 0.8)
        a = math.atan2(dy, dx)
        v = 0.5 + 0.5 * math.sin(arms * a + r * twist)
        v = v * max(0.25, 1 - r / 14) + max(0, 1 - r / 3.2) * 0.9
        i = max(0, min(len(RIFT) - 1, int(v * (len(RIFT) - 1))))
        c = RIFT[i]
        if 0.42 < (v % 0.5) < 0.46 and r > 3:
            c = TEAL[2]
        px[x, y] = c


def gate_portal():
    W = H = 32
    rng = random.Random(5)
    img = Image.new("RGBA", (W, H))
    night_bg(img, rng)
    px = img.load()
    frame, inside = set(), set()
    for y in range(3, 29):
        for x in range(6, 26):
            if 9 <= x <= 22 and 6 <= y <= 28:
                inside.add((x, y))
            else:
                frame.add((x, y))
    for p in frame:
        px[p] = ds_tex(rng, *p, brick=True)
    bevel_frame(px, frame, W, H)
    vortex(px, inside, 15.5, 17)
    for p in ((7, 4), (24, 4), (7, 27), (24, 27)):  # amethyst studs
        px[p] = hx("#C6B2FF")
    for x in range(5, 27):  # black outline
        px[x, 2] = hx("#000000")
    for y in range(2, 29):
        px[5, y] = px[26, y] = hx("#000000")
    for (x, y) in ((3, 10), (28, 14), (4, 20)):  # particles drifting out
        px[x, y] = RIFT[5]
    return img


def gate_tear():
    W = H = 32
    rng = random.Random(9)
    img = Image.new("RGBA", (W, H))
    night_bg(img, rng)
    px = img.load()
    frame, inside = set(), set()
    cx = 15.5
    for y in range(2, 29):
        for x in range(4, 28):
            # pointed arch: half-width grows from the top point down to y=12
            ho = 11.5 if y >= 12 else 11.5 * math.sqrt(max(0, (y - 2) / 10))
            hi = ho - 3.2
            d = abs(x - cx)
            if d <= hi and y >= 5:
                inside.add((x, y))
            elif d <= ho:
                frame.add((x, y))
    for p in frame:
        px[p] = ds_tex(rng, *p, brick=True)
    bevel_frame(px, frame, W, H)
    for p in inside:
        px[p] = hx("#07060F")
    # jagged vertical tear
    rng2 = random.Random(2)
    xo = 0
    for y in range(7, 28):
        xo = max(-2, min(2, xo + rng2.choice((-1, 0, 0, 1))))
        w = 1 if y < 10 or y > 25 else (2 if y < 13 or y > 22 else 3)
        for dx in range(-w - 2, w + 3):
            x = int(cx) + xo + dx
            if (x, y) not in inside:
                continue
            a = abs(dx)
            px[x, y] = RIFT[7] if a == 0 else RIFT[6] if a < w else RIFT[4] if a == w else TEAL[1] if a == w + 1 else RIFT[1]
    for (x, y) in ((10, 9), (21, 13), (11, 23), (20, 25)):
        if (x, y) in inside:
            px[x, y] = RIFT[5]
    px[int(cx), 2] = px[int(cx) + 1, 2] = hx("#C6B2FF")  # keystone gem
    return img


def gate_ring():
    W = H = 32
    rng = random.Random(13)
    img = Image.new("RGBA", (W, H))
    night_bg(img, rng)
    px = img.load()
    cx, cy = 15.5, 15.5
    frame, inside = set(), set()
    for y in range(H):
        for x in range(W):
            r = math.hypot(x - cx, y - cy)
            if r <= 10.2:
                inside.add((x, y))
            elif r <= 14.0:
                frame.add((x, y))
    for p in frame:
        x, y = p
        a = math.atan2(y - cy, x - cx)
        seg = int((a + math.pi) / (2 * math.pi) * 16)
        c = ds_tex(rng, x, y)
        if abs(((a + math.pi) / (2 * math.pi) * 16) - seg) < 0.12:
            c = hx("#1C1C22")  # block seams
        px[p] = c
    bevel_frame(px, frame, W, H)
    vortex(px, inside, cx, cy, twist=0.7, arms=3)
    for ang in (0, 90, 180, 270):
        a = math.radians(ang)
        x, y = int(round(cx + 12.2 * math.cos(a))), int(round(cy + 12.2 * math.sin(a)))
        px[x, y] = hx("#E9E0FF"); px[x + 1 if ang in (90, 270) else x, y + 1 if ang in (0, 180) else y] = hx("#9A7BEA")
    return img


# ---------------------------------------------------------------- letters
def rasterize(spec, w, h):
    s = set()
    for kind, *a in spec:
        if kind == "r":
            x0, y0, rw, rh = a
            for y in range(y0, y0 + rh):
                for x in range(x0, x0 + rw):
                    s.add((x, y))
        elif kind == "d":  # diagonal band: x0 at top to x1 at bottom, thickness t
            x0, x1, t = a
            for y in range(h):
                xs = round(x0 + (x1 - x0) * y / (h - 1))
                for x in range(xs, xs + t):
                    if 0 <= x < w:
                        s.add((x, y))
    return s


H13 = 13
BLOCK = {  # thick, square, Minecraft-title-like
    "N": (11, [("r", 0, 0, 3, 13), ("r", 8, 0, 3, 13), ("d", 1, 7, 3)]),
    "X": (11, [("d", 0, 8, 3), ("d", 8, 0, 3)]),
    "I": (9, [("r", 0, 0, 9, 3), ("r", 3, 0, 3, 13), ("r", 0, 10, 9, 3)]),
    "L": (9, [("r", 0, 0, 3, 13), ("r", 0, 10, 9, 3)]),
    "E": (9, [("r", 0, 0, 3, 13), ("r", 0, 0, 9, 3), ("r", 0, 5, 7, 3), ("r", 0, 10, 9, 3)]),
}


def glyph_set(spec_map, shear=0.0, cut=False):
    out = []
    for ch in "NXILE":
        w, spec = spec_map[ch]
        s = rasterize(spec, w, H13)
        if cut:  # angular: chip outer corners of every stroke end
            s = {p for p in s if not (
                ((p[0] - 1, p[1]) not in s and (p[0], p[1] - 1) not in s and (p[0] + 1, p[1] + 1) not in s) )}
        if shear:
            s = {(x + int(round((H13 - 1 - y) * shear)), y) for (x, y) in s}
            w += int(round((H13 - 1) * shear))
        out.append((w, s))
    return out


def compose(glyphs, gap=2, pad=6, extra_h=4):
    width = sum(w for w, _ in glyphs) + gap * (len(glyphs) - 1) + pad * 2
    pts = set()
    x0 = pad
    for w, s in glyphs:
        pts |= {(x + x0, y + pad) for (x, y) in s}
        x0 += w + gap
    return pts, width, H13 + pad * 2 + extra_h


def wm_title():
    """Thick chiselled deepslate, extruded 3 px down like the Minecraft title, amethyst cracks."""
    pts, W, H = compose(glyph_set(BLOCK))
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = img.load()
    rng = random.Random(21)
    for depth in range(3, 0, -1):
        for (x, y) in pts:
            n = (x, y + depth)
            if n not in pts:
                px[n] = hx(("#3A3A44", "#2A2A31", "#1A1A1F")[depth - 1])
    for (x, y) in pts:
        for dx, dy in ((1, 0), (-1, 0), (0, -1)):
            n = (x + dx, y + dy)
            if n not in pts and px[n][3] == 0:
                px[n] = hx("#000000")
    for (x, y) in pts:
        c = ds_tex(rng, x, y)
        c = shade(c, 78 - (y - 6) * 5)
        if (x, y - 1) not in pts:
            c = hx("#D2D2DC")
        elif (x - 1, y) not in pts:
            c = shade(c, 18)
        px[x, y] = c
    # amethyst cracks glowing through
    rng2 = random.Random(4)
    for _ in range(9):
        x, y = rng2.choice(sorted(pts))
        for k in range(rng2.randint(2, 4)):
            if (x, y) in pts and (x, y - 1) in pts:
                px[x, y] = hx("#B88AF0") if k else hx("#E9E0FF")
            x += rng2.choice((-1, 0, 1)); y += 1
    return img


RUNE = {  # thinner, angular, sheared
    "N": (9, [("r", 0, 0, 2, 13), ("r", 7, 0, 2, 13), ("d", 1, 6, 2)]),
    "X": (10, [("d", 0, 8, 2), ("d", 8, 0, 2)]),
    "I": (6, [("r", 0, 0, 6, 2), ("r", 2, 0, 2, 13), ("r", 0, 11, 6, 2)]),
    "L": (8, [("r", 0, 0, 2, 13), ("r", 0, 11, 8, 2), ("r", 6, 9, 2, 2)]),
    "E": (8, [("r", 0, 0, 2, 13), ("r", 0, 0, 8, 2), ("r", 0, 6, 6, 1), ("r", 0, 11, 8, 2), ("r", 6, 2, 2, 1), ("r", 6, 10, 2, 1)]),
}


def wm_runes():
    """Letters carved into a deepslate slab: dark recess, lit lower-right lip, violet glow at the bottom."""
    pts, W, H = compose(glyph_set(RUNE, shear=0.25, cut=True), gap=3, pad=7, extra_h=0)
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = img.load()
    rng = random.Random(33)
    for y in range(H):
        for x in range(W):
            px[x, y] = ds_tex(rng, x, y, brick=False)
    slab = {(x, y) for y in range(H) for x in range(W)}
    bevel_frame(px, slab, W, H)
    for x in range(W):
        px[x, 0] = px[x, H - 1] = hx("#000000")
    for y in range(H):
        px[0, y] = px[W - 1, y] = hx("#000000")
    for (x, y) in pts:
        depth_c = hx("#0D0B16")
        if (x - 1, y) not in pts or (x, y - 1) not in pts:
            depth_c = hx("#060509")  # inner shadow top-left
        px[x, y] = depth_c
        if (x, y + 1) not in pts:
            px[x, y] = hx("#6E45C4")  # glow pooling at the bottom of each cut
    for (x, y) in pts:
        for dx, dy in ((1, 0), (0, 1)):
            n = (x + dx, y + dy)
            if n not in pts and n in slab and 0 < n[0] < W - 1 and 0 < n[1] < H - 1:
                px[n] = hx("#8C8C99")  # lit lip
    return img


def wm_acrylic():
    """Translucent violet acrylic letters on a deepslate plate: tinted fill, bright top-left edge, gloss streak."""
    pts, W, H = compose(glyph_set(BLOCK), gap=2, pad=6, extra_h=0)
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = img.load()
    rng = random.Random(41)
    for y in range(H):
        for x in range(W):
            px[x, y] = shade(ds_tex(rng, x, y), -6)
    slab = {(x, y) for y in range(H) for x in range(W)}
    bevel_frame(px, slab, W, H)
    for x in range(W):
        px[x, 0] = px[x, H - 1] = hx("#000000")
    for y in range(H):
        px[0, y] = px[W - 1, y] = hx("#000000")
    for (x, y) in pts:  # soft shadow down-right onto the plate
        for n in ((x + 1, y + 1), (x + 2, y + 2)):
            if n not in pts and n in slab:
                px[n] = shade(px[n], -18)
    tint = hx("#8A5FD6")
    for (x, y) in pts:
        base = px[x, y]
        mix = tuple(int(base[i] * 0.35 + tint[i] * 0.65) for i in range(3)) + (255,)
        if (x, y - 1) not in pts or (x - 1, y) not in pts:
            mix = hx("#E9E0FF")
        elif (x, y + 1) not in pts or (x + 1, y) not in pts:
            mix = hx("#4A2C8F")
        px[x, y] = mix
    # diagonal gloss streak across the word
    for (x, y) in pts:
        if 0 <= (x - y * 1.2) % 24 < 2 and px[x, y] not in (hx("#E9E0FF"), hx("#4A2C8F")):
            px[x, y] = hx("#D9C8FF")
    return img


# ---------------------------------------------------------- frosted panel
def scene(W=200, H=100):
    rng = random.Random(77)
    img = Image.new("RGBA", (W, H))
    px = img.load()
    for y in range(H):
        for x in range(W):
            t = y / H
            sky = (int(70 + 60 * t), int(110 + 60 * t), int(190 - 20 * t), 255)
            px[x, y] = sky
    for x in range(W):
        hill = int(58 + 8 * math.sin(x / 13) + 4 * math.sin(x / 5.3))
        for y in range(hill, H):
            px[x, y] = (92, 150, 60, 255) if y == hill else ((78, 120, 50, 255) if y < hill + 4 else (110, 84, 58, 255))
        if rng.random() < 0.07:  # trees
            for y in range(hill - 9, hill):
                px[x, y] = (96, 70, 44, 255)
            for dy in range(-14, -7):
                for dx in range(-3, 4):
                    if 0 <= x + dx < W and abs(dx) + abs(dy + 10) < 6:
                        px[x + dx, hill + dy] = (52, 108, 46, 255)
    for (cx, cy) in ((40, 18), (130, 12)):
        for dx in range(-12, 13):
            for dy in range(-3, 3):
                px[cx + dx, cy + dy] = (232, 238, 245, 255)
    return img


def frosted(img, box):
    x0, y0, x1, y1 = box
    src = img.copy().load()
    px = img.load()
    rng = random.Random(5)
    tint = hx("#2B2B33")
    for y in range(y0, y1):
        for x in range(x0, x1):
            acc = [0, 0, 0]; n = 0
            for dy in range(-4, 5, 2):
                for dx in range(-4, 5, 2):
                    sx = min(img.width - 1, max(0, x + dx)); sy = min(img.height - 1, max(0, y + dy))
                    c = src[sx, sy]; acc[0] += c[0]; acc[1] += c[1]; acc[2] += c[2]; n += 1
            blur = [v / n for v in acc]
            g = rng.choice((-7, -3, 0, 0, 3, 7))  # acrylic grain
            px[x, y] = tuple(max(0, min(255, int(blur[i] * 0.42 + tint[i] * 0.58) + g)) for i in range(3)) + (255,)
    for x in range(x0, x1):
        px[x, y0] = shade(px[x, y0], 60)
        px[x, y1 - 1] = shade(px[x, y1 - 1], -40)
    for y in range(y0, y1):
        px[x0, y] = shade(px[x0, y], 45)
        px[x1 - 1, y] = shade(px[x1 - 1, y], -40)
    for y in range(y0 + 3, y1 - 3):  # Breach accent bar
        px[x0 + 3, y] = px[x0 + 4, y] = hx("#E0414E")
    return img


if __name__ == "__main__":   # the round-44 drafts
    OUT = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    OUT.mkdir(parents=True, exist_ok=True)
    icons = {"gate-portal": gate_portal(), "gate-tear": gate_tear(), "gate-ring": gate_ring()}
    for k, im in icons.items():
        im.resize((256, 256), Image.NEAREST).save(OUT / f"{k}-256.png")
        im.resize((64, 64), Image.NEAREST).save(OUT / f"{k}-64.png")
    for k, im in {"wm-title": wm_title(), "wm-runes": wm_runes(), "wm-acrylic": wm_acrylic()}.items():
        im.resize((im.width * 5, im.height * 5), Image.NEAREST).save(OUT / f"{k}-x5.png")
    sc = scene()
    sc.resize((sc.width * 4, sc.height * 4), Image.NEAREST).save(OUT / "scene-plain-x4.png")
    fr = frosted(scene(), (14, 12, 168, 40))
    fr.resize((fr.width * 4, fr.height * 4), Image.NEAREST).save(OUT / "scene-frosted-x4.png")
    print("ok")
