"""Nxile UI mockups (phase 6): loading screen, HUD, inventory + tooltip.

Drawn at the native 480x270 GUI grid and scaled 4x nearest-neighbour, in palette v2, matching the approved v14
main menu (Cinzel Decorative for titles only, Silkscreen for small text). Everything is drawn from code: no
ripped or NxEterna art. Game views behind the HUD are flat placeholders, not real screenshots.

Usage: python3 mock.py <fonts dir> <out dir>
"""
import math
import os
import random
import sys

from PIL import Image, ImageDraw, ImageFont

W, H, S = 480, 270, 4
C = dict(void=(11, 10, 16), panel=(20, 18, 28), eclipse=(42, 15, 79), purple=(106, 43, 217), aether=(168, 118, 255),
         dream=(215, 198, 255), astral=(127, 211, 255), nebula=(60, 198, 231), star=(255, 200, 87), stone=(79, 91, 110),
         mist=(184, 186, 198), pure=(248, 248, 255), moss=(78, 117, 80), mossl=(110, 148, 104), earth=(92, 67, 57),
         earthd=(59, 43, 47))
# rarity scale (items/tooltips only, never chrome): shape + colour
RARITY = [("Common", C['mist'], "o"), ("Uncommon", (110, 200, 120), "^"), ("Rare", C['astral'], "<>"),
          ("Epic", C['aether'], "*"), ("Legendary", C['star'], "+"), ("Mythic", (255, 110, 140), "#")]
BAYER = [[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]]

FD = sys.argv[1]
OUT = sys.argv[2]
F = lambda n, s: ImageFont.truetype(os.path.join(FD, n), s)
CD40 = F("CinzelDecorative-Regular.ttf", 40)
CD24 = F("CinzelDecorative-Regular.ttf", 24)
CDB13 = F("CinzelDecorative-Bold.ttf", 13)
CDB11 = F("CinzelDecorative-Bold.ttf", 11)
SILK = F("Silkscreen-Regular.ttf", 8)
SILKB = F("Silkscreen-Bold.ttf", 8)


def R(d, x0, y0, x1, y1, c):
    d.rectangle([min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1)], fill=c)


def P(d, x, y, c):
    d.point((x, y), fill=c)


def text(d, xy, s, font, col, shadow=C['void']):
    x, y = xy
    if shadow:
        d.text((x + 1, y + 1), s, font=font, fill=shadow)
    d.text((x, y), s, font=font, fill=col)


def tw(d, s, font):
    return int(d.textlength(s, font=font))


def dark(im, fn, levels=(0, 0.2, 0.38, 0.55, 0.68)):
    px = im.load()
    for y in range(H):
        for x in range(W):
            a = fn(x, y) * 4 + (BAYER[y % 4][x % 4] / 16 - 0.47) * 0.25
            lv = levels[max(0, min(4, int(a)))]
            if lv:
                c = px[x, y]
                px[x, y] = (int(c[0] * (1 - lv)), int(c[1] * (1 - lv)), int(c[2] * (1 - lv)))


def dusk_scene(seed=3):
    """Pixel dusk landscape in the v14 style (stands in for the live panorama)."""
    rr = random.Random(seed)
    im = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(im)
    sky = [(26, 16, 46), (34, 18, 60), (42, 20, 74), (52, 24, 88), (66, 30, 100), (86, 38, 104), (104, 46, 100)]
    for i, c in enumerate(sky):
        R(d, 0, i * 20, W, i * 20 + 20, c)
    R(d, 0, 140, W, H, sky[-1])
    for _ in range(90):
        P(d, rr.randrange(W), rr.randrange(110), C['dream'] if rr.random() < 0.3 else C['mist'])
    # moon
    for y in range(-9, 10):
        for x in range(-9, 10):
            if x * x + y * y <= 81:
                P(d, 392 + x, 58 + y, (214, 196, 196))
    # mountain layers
    for layer, (base, col, step) in enumerate([(92, (58, 40, 96), 10), (112, (48, 34, 82), 7), (150, (40, 30, 70), 5)]):
        h = base
        for x in range(0, W, step):
            h = max(base - 30, min(base + 20, h + rr.randint(-6, 6)))
            R(d, x, h, x + step - 1, H, col)
    # ground with moss lip and pixel trees
    gy = 190
    for x in range(0, W, 8):
        y = gy + rr.choice([0, 0, 4, -4, 8])
        R(d, x, y, x + 7, H, C['earth'])
        R(d, x, y, x + 7, y + 3, (78, 108, 84))
    for x in range(10, W, 34):
        tx = x + rr.randint(-6, 6)
        h = rr.randint(30, 46)
        R(d, tx + 4, gy - 6, tx + 5, gy, (36, 26, 38))
        for k in range(h):   # pine silhouette, stepped every 3 px so it stays pixel art
            hw = (k // 3) * 3 * 9 // h + 1
            R(d, tx + 4 - hw, gy - 6 - h + k, tx + 5 + hw, gy - 6 - h + k, (34, 40, 58))
    return im


def crystals(d):
    def shard(x, h, w, flip=1):
        d.polygon([(x, H), (x + flip * w // 2, H - h), (x + flip * w, H)], fill=C['void'])
    for x, h, w in [(0, 70, 22), (14, 110, 26), (34, 60, 18), (46, 40, 14)]:
        shard(x, h, w)
    for x, h, w in [(W, 80, 24), (W - 18, 120, 28), (W - 40, 64, 20), (W - 54, 36, 14)]:
        shard(x, h, w, -1)
    for k in range(110):
        P(d, 14 + 13 - k * 13 // 110, H - 110 + k, C['purple'] if k % 2 == 0 else C['eclipse'])
    for k in range(120):
        P(d, W - 18 - 14 + k * 14 // 120, H - 120 + k, C['aether'] if k < 6 else (C['purple'] if k % 2 == 0 else C['eclipse']))


def tint(im, col=(42, 15, 79), a=0.35):
    ov = Image.new("RGB", im.size, col)
    return Image.blend(im, ov, a)


def title(im, cx, y, font=CD40):
    from PIL import ImageFilter
    mask = Image.new("L", (W, H), 0)
    md = ImageDraw.Draw(mask)
    md.fontmode = "1"
    w = int(md.textlength("NXILE", font=font))
    md.text((cx - w // 2, y), "NXILE", font=font, fill=255)
    bb = mask.getbbox()
    for rad, col in [(3, C['eclipse']), (2, (70, 34, 130))]:
        g = mask.filter(ImageFilter.MaxFilter(rad * 2 + 1))
        im.paste(Image.new("RGB", (W, H), col), (0, 0), g)
    for dx, dy in [(-1, 0), (1, 0), (0, -1), (0, 1), (1, 1), (2, 2), (1, 2)]:
        im.paste(Image.new("RGB", (W, H), C['void']), (dx, dy), mask)
    grad = Image.new("RGB", (W, H))
    gd = ImageDraw.Draw(grad)
    bands = [C['pure'], C['dream'], C['dream'], C['aether'], C['aether'], C['purple']]
    hh = bb[3] - bb[1]
    for i, c in enumerate(bands):
        gd.rectangle([0, bb[1] + i * hh // len(bands), W, bb[1] + (i + 1) * hh // len(bands)], fill=c)
    im.paste(grad, (0, 0), mask)


def frame(d, x0, y0, x1, y1, fill=C['panel'], edge=C['stone'], hi=C['eclipse']):
    """System-window frame: void outline, stone edge, eclipse inner line, notched corners."""
    R(d, x0, y0, x1, y1, C['void'])
    R(d, x0 + 1, y0 + 1, x1 - 1, y1 - 1, edge)
    R(d, x0 + 2, y0 + 2, x1 - 2, y1 - 2, fill)
    d.line([x0 + 3, y0 + 2, x1 - 3, y0 + 2], fill=hi)
    for cx, cy in [(x0, y0), (x1, y0), (x0, y1), (x1, y1)]:
        P(d, cx, cy, (0, 0, 0, 0))


def gem(d, x, y, col=C['aether']):
    for dy, w in enumerate([1, 3, 5, 3, 1]):
        R(d, x - w // 2, y + dy, x + w // 2, y + dy, col)
    P(d, x, y + 1, C['pure'])


def rank_badge(d, x, y, letter, col):
    # diamond shape + letter: the rank reads without colour
    n = 19
    for dy in range(n):
        w = n - abs(n // 2 - dy) * 2
        R(d, x + n // 2 - w // 2, y + dy, x + n // 2 + w // 2, y + dy, C['void'])
    for dy in range(2, n - 2):
        w = n - 4 - abs(n // 2 - dy) * 2
        if w > 0:
            R(d, x + n // 2 - w // 2, y + dy, x + n // 2 + w // 2, y + dy, col)
    lw = tw(d, letter, SILKB)
    d.text((x + n // 2 - lw // 2 + 1, y + n // 2 - 4), letter, font=SILKB, fill=C['void'])


def bar(d, x, y, w, h, frac, col, back=C['void']):
    R(d, x, y, x + w, y + h, C['void'])
    R(d, x + 1, y + 1, x + w - 1, y + h - 1, (30, 26, 40))
    fw = int((w - 2) * frac)
    if fw > 0:
        R(d, x + 1, y + 1, x + fw, y + h - 1, col)
        d.line([x + 1, y + 1, x + fw, y + 1], fill=C['pure'] if col == C['aether'] else tuple(min(255, v + 50) for v in col))
    for k in range(1, 10):   # tick marks every 10%
        P(d, x + k * (w // 10), y + h - 1, C['void'])


def save(im, name):
    big = im.resize((W * S, H * S), Image.NEAREST)
    p = os.path.join(OUT, name)
    big.save(p)
    print("wrote", p)


# ---------------------------------------------------------------- 1. loading screen
def loading():
    im = tint(dusk_scene(5), a=0.42)
    dark(im, lambda x, y: max(0, (y - 150) / 150) + max(0, (abs(x - 240) - 140) / 260))
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    crystals(d)
    R(d, 0, H - 6, W, H, C['void'])
    title(im, 240, 70)
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    # progress: a thin crystal bar with a travelling gem
    x0, x1, y = 150, 330, 150
    R(d, x0 - 1, y - 1, x1 + 1, y + 4, C['void'])
    R(d, x0, y, x1, y + 3, C['eclipse'])
    fx = x0 + int((x1 - x0) * 0.62)
    R(d, x0, y, fx, y + 3, C['purple'])
    d.line([x0, y, fx, y], fill=C['aether'])
    gem(d, fx, y - 1, C['dream'])
    for i in range(1, 4):
        P(d, fx + 3 + i * 3, y + 1, C['aether'] if i < 2 else C['eclipse'])
    s = "LOADING MODS  166 / 268"
    text(d, (240 - tw(d, s, SILK) // 2, y + 10), s, SILK, C['mist'])
    # hint card (rotating tips), no lore text: plain play tips
    hint = "TIP: RIFTS OPEN NEAR HUNTERS EVERY 20 MINUTES."
    hw = tw(d, hint, SILK)
    frame(d, 240 - hw // 2 - 12, 206, 240 + hw // 2 + 12, 224)
    gem(d, 240 - hw // 2 - 5, 212, C['astral'])
    text(d, (240 - hw // 2 + 2, 211), hint, SILK, C['dream'])
    rr = random.Random(9)
    for _ in range(14):
        x, yy = rr.randrange(60, 420), rr.randrange(20, 190)
        P(d, x, yy, C['dream'])
        if rr.random() < 0.4:
            P(d, x - 1, yy, C['aether']); P(d, x + 1, yy, C['aether']); P(d, x, yy - 1, C['aether']); P(d, x, yy + 1, C['aether'])
    save(im, "loading-v1.png")


# ---------------------------------------------------------------- 2. HUD
def game_view(seed=11):
    """Flat stand-in for a first-person game view (not a screenshot)."""
    rr = random.Random(seed)
    im = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(im)
    R(d, 0, 0, W, H, (150, 186, 200))
    for i in range(14):
        R(d, 0, i * 8, W, i * 8 + 8, (96 + i * 4, 146 + i * 3, 214 - i * 2))
    h = 120
    for x in range(0, W, 16):
        h = max(100, min(140, h + rr.randint(-8, 8)))
        R(d, x, h, x + 15, H, (88, 128, 74))
        R(d, x, h, x + 15, h + 2, (110, 158, 90))
        R(d, x, h + 3, x + 15, H, (96, 70, 52) if x % 48 else (84, 120, 70))
    for x in range(30, W, 70):
        tx = x + rr.randint(-10, 10)
        R(d, tx + 6, 80, tx + 10, 120, (92, 64, 44))
        R(d, tx - 8, 56, tx + 24, 84, (64, 112, 60))
    # a rift portal in the distance
    R(d, 330, 96, 341, 118, (130, 60, 220))
    R(d, 332, 98, 339, 116, (190, 140, 255))
    R(d, 326, 118, 345, 120, (40, 20, 60))
    return im


def heart(d, x, y, full=True):
    pts = [(1, 0), (2, 0), (4, 0), (5, 0), (0, 1), (0, 2), (6, 1), (6, 2), (1, 3), (5, 3), (2, 4), (4, 4), (3, 5), (3, 1)]
    col = (210, 50, 70) if full else (60, 30, 40)
    for yy in range(5):
        for xx in range(7):
            inside = (yy == 0 and xx in (1, 2, 4, 5)) or (yy in (1, 2) and 0 <= xx <= 6) or (yy == 3 and 1 <= xx <= 5) or (yy == 4 and 2 <= xx <= 4) or (yy == 5 and xx == 3)
            if inside:
                P(d, x + xx, y + yy, col)
    P(d, x + 1, y + 1, (255, 170, 180) if full else col)


def hud():
    im = game_view()
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    # top-left: Hunter window (System style)
    frame(d, 4, 4, 134, 36)
    rank_badge(d, 8, 10, "D", (110, 200, 120))
    text(d, (32, 8), "HUNTER  LV 14", SILKB, C['pure'])
    bar(d, 32, 18, 96, 5, 0.58, C['aether'])
    text(d, (32, 26), "1,284 / 2,210 XP", SILK, C['mist'], shadow=None)
    R(d, 121, 26, 127, 32, C['void']); R(d, 122, 27, 126, 31, C['star'])   # rested marker
    # top-right: minimap slot (Xaero's), framed to match
    frame(d, W - 70, 4, W - 4, 70, fill=(36, 50, 40))
    md = ImageDraw.Draw(im)
    rr = random.Random(2)
    for _ in range(60):
        x, y = rr.randrange(W - 66, W - 8), rr.randrange(8, 66)
        R(md, x, y, x + 3, y + 3, rr.choice([(60, 90, 60), (70, 104, 66), (52, 76, 96)]))
    gem(d, W - 37, 34, C['pure'])
    rank_badge(d, W - 28, 10, "E", C['mist'])   # rift waypoint on map
    text(d, (W - 6 - tw(d, "E-RIFT 412M NE", SILK), 73), "E-RIFT 412M NE", SILK, C['dream'])
    # right: quest tracker
    frame(d, W - 128, 90, W - 4, 128)
    text(d, (W - 122, 94), "FIRST BLOOD", SILKB, C['star'])
    text(d, (W - 122, 104), "HUNT ZOMBIES  3 / 5", SILK, C['mist'], shadow=None)
    bar(d, W - 122, 114, 112, 4, 0.6, C['astral'])
    # system toast (top centre)
    frame(d, 150, 6, 330, 28, fill=C['void'], edge=C['purple'])
    text(d, (158, 9), "[SYSTEM]", SILKB, C['astral'])
    text(d, (158, 18), "AN E-RANK RIFT OPENED 412M NE", SILK, C['dream'], shadow=None)
    # crosshair
    for k in (-3, -2, 2, 3):
        P(d, 240 + k, 135, C['pure']); P(d, 240, 135 + k, C['pure'])
    # bottom: hearts, mana, hunger around a dark hotbar
    hx = 240 - 91
    frame(d, hx - 2, H - 24, hx + 184, H - 2, fill=(16, 14, 22))
    for i in range(9):
        x = hx + 1 + i * 20
        R(d, x, H - 21, x + 18, H - 5, (28, 24, 38))
        if i == 0:
            R(d, x - 1, H - 22, x + 19, H - 4, C['aether'])
            R(d, x, H - 21, x + 18, H - 5, (28, 24, 38))
    # hotbar contents: simple glyph icons
    R(d, hx + 5, H - 18, hx + 6, H - 8, (200, 220, 240)); R(d, hx + 3, H - 10, hx + 8, H - 9, (120, 80, 50))   # sword
    R(d, hx + 25, H - 17, hx + 33, H - 15, (170, 170, 180)); R(d, hx + 29, H - 15, hx + 29, H - 8, (120, 80, 50))   # pick
    R(d, hx + 46, H - 17, hx + 52, H - 9, (200, 60, 60))   # food
    for i in range(10):
        heart(d, hx + i * 8, H - 33, full=i < 8)
    bar(d, hx + 96, H - 33, 88, 5, 0.7, (80, 140, 255))    # Iron's mana

    save(im, "hud-v1.png")


# ---------------------------------------------------------------- 3. inventory + tooltip
def slot(d, x, y, hot=False):
    R(d, x, y, x + 17, y + 17, C['void'])
    R(d, x + 1, y + 1, x + 16, y + 16, (30, 27, 42) if not hot else (46, 34, 72))
    d.line([x + 1, y + 16, x + 16, y + 16], fill=(40, 36, 54))


def icon_sword(d, x, y, blade=(200, 220, 240)):
    for k in range(9):
        P(d, x + 4 + k, y + 12 - k, blade); P(d, x + 5 + k, y + 12 - k, blade)
    R(d, x + 3, y + 10, x + 7, y + 11, (180, 140, 60))
    R(d, x + 2, y + 12, x + 3, y + 14, (110, 70, 40))


def icon_armor(d, x, y, col):
    R(d, x + 3, y + 3, x + 13, y + 13, col); R(d, x + 6, y + 3, x + 10, y + 5, C['void'])
    R(d, x + 4, y + 4, x + 12, y + 4, tuple(min(255, v + 40) for v in col))


def icon_coin(d, x, y):
    for dy in range(-4, 5):
        for dx in range(-4, 5):
            if dx * dx + dy * dy <= 16:
                P(d, x + 8 + dx, y + 8 + dy, (226, 170, 60))
    R(d, x + 7, y + 6, x + 8, y + 10, (255, 220, 120))


def inventory():
    im = tint(dusk_scene(7), a=0.55)
    dark(im, lambda x, y: 0.6)
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    x0, y0, x1, y1 = 140, 40, 340, 232
    frame(d, x0, y0, x1, y1)
    text(d, (x0 + 8, y0 + 6), "INVENTORY", SILKB, C['dream'])
    # player preview pane + armor column
    R(d, x0 + 30, y0 + 18, x0 + 82, y0 + 92, C['void'])
    R(d, x0 + 31, y0 + 19, x0 + 81, y0 + 91, (24, 20, 36))
    R(d, x0 + 50, y0 + 26, x0 + 62, y0 + 38, (190, 150, 120))   # silhouette placeholder
    R(d, x0 + 47, y0 + 39, x0 + 65, y0 + 66, (90, 70, 140))
    R(d, x0 + 48, y0 + 67, x0 + 55, y0 + 86, (50, 50, 70)); R(d, x0 + 57, y0 + 67, x0 + 64, y0 + 86, (50, 50, 70))
    for i in range(4):
        slot(d, x0 + 8, y0 + 18 + i * 18)
    icon_armor(d, x0 + 9, y0 + 37, (120, 140, 160))
    slot(d, x0 + 86, y0 + 74)   # offhand
    # curios column
    for i in range(3):
        slot(d, x0 + 104, y0 + 18 + i * 18)
    text(d, (x0 + 124, y0 + 22), "CURIOS", SILK, C['mist'], shadow=None)
    # 2x2 crafting
    for i in range(2):
        for j in range(2):
            slot(d, x0 + 124 + i * 18, y0 + 40 + j * 18)
    text(d, (x0 + 162, y0 + 54), ">", SILKB, C['stone'], shadow=None)
    slot(d, x0 + 172, y0 + 49)
    # main grid + hotbar
    gx, gy = x0 + 19, y0 + 100
    for r in range(3):
        for c in range(9):
            slot(d, gx + c * 18, gy + r * 18)
    for c in range(9):
        slot(d, gx + c * 18, gy + 58, hot=(c == 0))
    icon_sword(d, gx + 1, gy + 59, (215, 198, 255))
    icon_coin(d, gx + 18 * 3 + 1, gy + 1)
    icon_coin(d, gx + 18 * 3 + 1 + 18, gy + 1)
    text(d, (gx + 18 * 3 + 10, gy + 10), "12", SILK, C['pure'])
    icon_armor(d, gx + 18 * 6 + 1, gy + 19, (120, 200, 255))
    # hover outline on the sword and its tooltip
    R(d, gx, gy + 58, gx + 17, gy + 58, C['pure']); R(d, gx, gy + 75, gx + 17, gy + 75, C['pure'])
    R(d, gx, gy + 58, gx, gy + 75, C['pure']); R(d, gx + 17, gy + 58, gx + 17, gy + 75, C['pure'])
    tooltip(d, gx + 22, gy - 30, [
        ("HUNTER'S BLADE", SILKB, C['pure']),
        ("<> RARE  -  EVOLVING WEAPON", SILKB, C['astral']),
        ("RANK D", SILKB, (110, 200, 120)),
        ("", SILK, C['mist']),
        ("8 ATTACK DAMAGE", SILK, C['pure']),
        ("1.7 ATTACK SPEED", SILK, C['pure']),
        ("", SILK, C['mist']),
        ("137 / 400 KILLS TO RANK C", SILK, C['mist']),
        ("BOUND TO YOU", SILK, C['stone']),
    ], RARITY[2][1], badge=("D", (110, 200, 120)))
    save(im, "inventory-tooltip-v1.png")


def tooltip(d, x, y, lines, rarity_col, badge=None):
    w = max(tw(d, s, f) for s, f, _ in lines) + 16 + (22 if badge else 0)
    h = 8 + sum(9 for _ in lines) + 3
    R(d, x, y, x + w, y + h, C['void'])
    R(d, x + 1, y + 1, x + w - 1, y + h - 1, rarity_col)          # rarity border: allowed on tooltips
    R(d, x + 2, y + 2, x + w - 2, y + h - 2, (14, 12, 20))
    d.line([x + 3, y + 2, x + w - 3, y + 2], fill=tuple(v // 2 for v in rarity_col))
    yy = y + 4
    for i, (s, f, col) in enumerate(lines):
        text(d, (x + 6, yy), s, f, col, shadow=None)
        yy += 9
        if i == 0:
            d.line([x + 6, yy, x + w - 24, yy], fill=(40, 36, 54))
            yy += 3
    if badge:
        rank_badge(d, x + w - 23, y + 4, badge[0], badge[1])


def rarity_strip():
    """The rarity scale proposed for palette-v2 (shape + colour)."""
    im = Image.new("RGB", (W, 60), C['void'])
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    for i, (name, col, shape) in enumerate(RARITY):
        x = 10 + i * 78
        R(d, x, 14, x + 70, 44, (20, 18, 28))
        R(d, x, 14, x + 70, 15, col)
        text(d, (x + 5, 20), shape + " " + name.upper(), SILKB, col, shadow=None)
        text(d, (x + 5, 32), "#%02X%02X%02X" % col, SILK, C['mist'], shadow=None)
    big = im.resize((W * S, 60 * S), Image.NEAREST)
    big.save(os.path.join(OUT, "rarity-scale-v1.png"))
    print("wrote rarity-scale-v1.png")


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    loading()
    hud()
    inventory()
    rarity_strip()
