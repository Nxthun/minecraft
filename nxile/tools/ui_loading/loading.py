"""Nxile loading screen: option B (left column, echoes the v14 menu) and the layers for the in-game build.

Option A is mock.py's loading() (centered, the Dec 6 draft). Everything is drawn from code at the 480x270 grid and
scaled 4x nearest-neighbour. Usage: python3 loading.py <fonts dir> <out dir>
"""
import os
import random
import sys

from PIL import Image, ImageDraw

import mock
from mock import C, H, R, P, W, SILK, dark, crystals, dusk_scene, frame, gem, text, tint, title, tw


def progress(d, x0, x1, y, frac):
    """Thin crystal bar with a travelling gem (same as option A)."""
    R(d, x0 - 1, y - 1, x1 + 1, y + 4, C['void'])
    R(d, x0, y, x1, y + 3, C['eclipse'])
    fx = x0 + int((x1 - x0) * frac)
    R(d, x0, y, fx, y + 3, C['purple'])
    d.line([x0, y, fx, y], fill=C['aether'])
    gem(d, fx, y - 1, C['dream'])
    for i in range(1, 4):
        P(d, fx + 3 + i * 3, y + 1, C['aether'] if i < 2 else C['eclipse'])


def sparkles(d, seed, box):
    rr = random.Random(seed)
    for _ in range(14):
        x, yy = rr.randrange(box[0], box[2]), rr.randrange(box[1], box[3])
        P(d, x, yy, C['dream'])
        if rr.random() < 0.4:
            for dx, dy in [(-1, 0), (1, 0), (0, -1), (0, 1)]:
                P(d, x + dx, yy + dy, C['aether'])


def background(left):
    """Scene, shading and crystal silhouettes; no title, bar or text (those are separate in-game elements)."""
    im = tint(dusk_scene(5), a=0.42)
    if left:   # dark left column like the v14 menu, plus the bottom band
        dark(im, lambda x, y: max(0, (190 - x) / 190) * 0.9 + max(0, (y - 170) / 200))
    else:
        dark(im, lambda x, y: max(0, (y - 150) / 150) + max(0, (abs(x - 240) - 140) / 260))
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    crystals(d)
    R(d, 0, H - 6, W, H, C['void'])
    return im


def option_b():
    im = background(True)
    title(im, 92, 46)
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    x0, x1, y = 30, 160, 112
    progress(d, x0, x1, y, 0.62)
    text(d, (x0, y + 10), "LOADING MODS  166 / 268", SILK, C['mist'])
    hint = "TIP: RIFTS OPEN NEAR HUNTERS EVERY 20 MINUTES."
    hw = tw(d, hint, SILK)
    frame(d, 22, 232, 22 + hw + 24, 250)
    gem(d, 29, 238, C['astral'])
    text(d, (36, 237), hint, SILK, C['dream'])
    sparkles(d, 9, (200, 14, 470, 120))   # open sky only, clear of the text
    mock.save(im, "loading-optB.png")




def sheet(out):
    """A and B side by side at half size, labelled, for the owner."""
    from PIL import ImageFont
    a = Image.open(os.path.join(out, "loading-v1.png")).resize((960, 540), Image.NEAREST)
    b = Image.open(os.path.join(out, "loading-optB.png")).resize((960, 540), Image.NEAREST)
    s = Image.new("RGB", (1940, 600), C['void'])
    s.paste(a, (0, 60)); s.paste(b, (980, 60))
    d = ImageDraw.Draw(s)
    f = ImageFont.truetype(os.path.join(sys.argv[1], "CinzelDecorative-Bold.ttf"), 30)
    d.text((10, 12), "A  centered (recommended)", font=f, fill=C['dream'])
    d.text((990, 12), "B  left column, like the menu", font=f, fill=C['dream'])
    s.save(os.path.join(out, "loading-options.png"))


TIPS = ["TIP: RIFT RANK GROWS WITH DISTANCE FROM SPAWN.",
        "TIP: ENTER RIFTS 1 RANK ABOVE YOURS ALONE, 2 IN A PARTY.",
        "TIP: CLAIM YOUR DAILY COINS EACH DAY TO GROW YOUR STREAK.",
        "TIP: YOUR GRAVE KEEPS YOUR ITEMS, AND ONLY YOU CAN OPEN IT."]
BAR_Y = 150   # option A: top of the 4 px fill on the 480x270 grid; the bar is centred horizontally


def build_assets(out):
    """In-game layers for option A: one full background per tip (scene, title, tip card), plus the bar trough."""
    for i, hint in enumerate(TIPS, 1):
        im = background(False)
        title(im, 240, 70)
        d = ImageDraw.Draw(im)
        d.fontmode = "1"
        hw = tw(d, hint, SILK)
        frame(d, 240 - hw // 2 - 12, 206, 240 + hw // 2 + 12, 224)
        gem(d, 240 - hw // 2 - 5, 212, C['astral'])
        text(d, (240 - hw // 2 + 2, 211), hint, SILK, C['dream'])
        sparkles(d, 9, (60, 20, 420, 130))
        im.resize((W * 4, H * 4), Image.NEAREST).save(os.path.join(out, f"nxile_loading_{i}.png"))
    # bar trough: its own element, the same 164x8 GUI px box as the live bar laid over it (drawn 4x). The bar
    # draws a 1 px frame at the box edge and fills 160x4 two px inside it; the trough gives that fill a dark bed.
    t = Image.new("RGB", (164, 8), C['void'])
    ImageDraw.Draw(t).rectangle([2, 2, 161, 5], fill=C['eclipse'])
    t.resize((164 * 4, 8 * 4), Image.NEAREST).save(os.path.join(out, "nxile_loading_trough.png"))
    print("wrote", len(TIPS), "backgrounds and the trough")


if __name__ == "__main__":
    os.makedirs(mock.OUT, exist_ok=True)
    mock.loading()          # option A
    option_b()
    sheet(mock.OUT)
    build_assets(mock.OUT)
