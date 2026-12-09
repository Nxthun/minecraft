"""Nxile HUD mockup (Phase 15, screen 2): the one System window at the left edge under the minimap, drawn at GUI
resolution (426x240 = 1280x720 at GUI scale Auto) and laid 3x over real in-game screenshots from the test client.
Hidden while nothing changes; four states shown. Run on altair (Pillow):
python3 hud.py <fonts dir> <out dir> <hud-bg-world.png> <hud-bg-rift.png>"""
import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.argv = [sys.argv[0], sys.argv[1], sys.argv[2]] + sys.argv[3:]
import mock  # noqa: E402  (palette, fonts, frame, gem, text)
from mock import C, R, P, SILK, SILKB, text, tw, frame, gem  # noqa: E402

GW, GH, S = 426, 240, 3
X0, Y0, WW = 4, 80, 106          # window: left edge, under the minimap + coords (ends y 75), 106 GUI px wide
RANK_COL = {"E": (170, 170, 170), "D": (85, 255, 85), "C": (85, 255, 255), "B": (255, 85, 255), "A": (255, 170, 0),
            "S": (255, 85, 85)}
GOOD, BAD = (126, 230, 140), (255, 110, 110)


def window(rows, head, tag=None, tag_col=None, timer=None):
    """rows: list of (left text, left colour, right text, right colour) or ('bar', frac, colour, label)."""
    img = Image.new("RGBA", (GW, GH), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.fontmode = "1"
    h = 14 + sum(11 if r[0] == "bar" else 9 for r in rows) + 5
    x1, y1 = X0 + WW, Y0 + h
    frame(d, X0, Y0, x1, y1)
    gem(d, X0 + 7, Y0 + 4, C['aether'])
    text(d, (X0 + 12, Y0 + 3), head, SILKB, C['dream'])
    if tag:
        tx = x1 - 4 - tw(d, tag, SILKB)
        text(d, (tx, Y0 + 3), tag, SILKB, tag_col or C['mist'])
    d.line([X0 + 3, Y0 + 12, x1 - 3, Y0 + 12], fill=C['eclipse'])
    y = Y0 + 15
    for r in rows:
        if r[0] == "bar":
            _, frac, col, label = r
            bx0, bx1 = X0 + 5, x1 - 5 - (tw(d, label, SILK) + 3 if label else 0)
            R(d, bx0, y + 2, bx1, y + 6, C['void'])
            R(d, bx0 + 1, y + 3, bx1 - 1, y + 5, (30, 26, 40))
            fw = int((bx1 - bx0 - 2) * frac)
            if fw > 0:
                R(d, bx0 + 1, y + 3, bx0 + fw, y + 5, col)
                d.line([bx0 + 1, y + 3, bx0 + fw, y + 3], fill=tuple(min(255, v + 60) for v in col))
            if label:
                text(d, (bx1 + 3, y), label, SILK, C['mist'])
            y += 11
        else:
            lt, lc, rt, rc = r
            text(d, (X0 + 5, y), lt, SILK, lc)
            if rt:
                text(d, (x1 - 4 - tw(d, rt, SILK), y), rt, SILK, rc)
            y += 9
    if timer is not None:   # violet bar along the bottom edge: time until the window slides away
        R(d, X0 + 3, y1 - 3, X0 + 3 + int((WW - 6) * timer), y1 - 3, C['purple'])
    return img


def compose(bg, hud):
    base = Image.open(bg).convert("RGBA")
    big = hud.resize((GW * S, GH * S), Image.NEAREST)
    base.alpha_composite(big)
    return base.convert("RGB")


STATES = [
    ("1  Hunting: XP from kills, merged", "world", lambda: window(
        [("+42 XP", GOOD, "ZOMBIE", C['mist']), ("+65 XP", GOOD, "SPIDER", C['mist']),
         ("bar", 0.62, C['purple'], "62%")], "LV 14", "D", RANK_COL["D"], timer=0.7)),
    ("2  Level up (replaces the big title)", "world", lambda: window(
        [("LEVEL 19 > 20", C['pure'], "", None), ("RANK C REACHED", RANK_COL["C"], "", None),
         ("+1 SKILL POINT", C['star'], "", None)], "LEVEL UP", "C", RANK_COL["C"], timer=0.4)),
    ("3  Rift alert (was a chat broadcast)", "world", lambda: window(
        [("D-RANK RIFT OPENED", C['dream'], "", None), ("412 M", C['pure'], "NE", C['astral']),
         ("YOU CAN ENTER", GOOD, "", None)], "SYSTEM", None, None, timer=0.85)),
    ("4  Inside a rift: pinned until you leave", "rift", lambda: window(
        [("WAVE 2 / 3", C['pure'], "11:42", C['mist']), ("bar", 0.55, BAD, "5 LEFT"),
         ("BROOD MOTHER", C['mist'], "NEXT", BAD)], "D-RIFT", "D", RANK_COL["D"])),
]


def main():
    out = mock.OUT
    bgs = {"world": sys.argv[3], "rift": sys.argv[4]}
    pw, ph, cap = 960, 540, 34
    cap_font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 18)
    sheet = Image.new("RGB", (pw * 2 + 30, (ph + cap) * 2 + 30 + 40), C['void'])
    d = ImageDraw.Draw(sheet)
    d.fontmode = "1"
    d.text((10, 8), "Nxile HUD: one System window at the left edge under the minimap, hidden until something happens"
           "  (real 1280x720 client shots, GUI scale Auto)", font=cap_font, fill=C['dream'])
    for i, (label, bg, make) in enumerate(STATES):
        shot = compose(bgs[bg], make())
        shot.save(os.path.join(out, f"hud-state-{i + 1}.png"))
        cx, cy = 10 + (i % 2) * (pw + 10), 40 + (i // 2) * (ph + cap + 10)
        d.text((cx, cy + 7), label, font=cap_font, fill=C['mist'])
        sheet.paste(shot.resize((pw, ph), Image.LANCZOS), (cx, cy + cap))
    sheet.save(os.path.join(out, "hud-options.png"))
    # 3x detail of each window, real size x3 = what a 1280x720 player sees, for reading the text
    det = Image.new("RGB", (4 * (WW + 8) * S + 10, 70 * S + 10), C['void'])
    for i, (_, bg, make) in enumerate(STATES):
        crop = compose(bgs[bg], make()).crop(((X0 - 2) * S, (Y0 - 2) * S, (X0 + WW + 6) * S, (Y0 + 68) * S))
        det.paste(crop, (5 + i * (WW + 8) * S, 5))
    det.save(os.path.join(out, "hud-detail.png"))
    print("wrote hud-options.png, hud-detail.png, hud-state-1..4.png")


if __name__ == "__main__":
    main()
