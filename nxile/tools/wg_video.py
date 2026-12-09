#!/usr/bin/env python3
"""Render the world-gen x shaders comparison video from wg_compare.sh output. Runs on altair (PIL + ffmpeg).
Shaders-off/on wipes for four camera spots per world generator, a split-screen fly-through, a grid and a stats table.
Usage: python3 wg_video.py [out.mp4]"""
import os, subprocess, sys
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

T = os.environ.get("NX_WG_ROOT") or os.path.expanduser("~/nxile-test")
OUT = os.path.join(T, "wg")
SHOTS = os.path.join(T, "lclient", "shots")
W, H, FPS = 1280, 720, 30
DST = sys.argv[1] if len(sys.argv) > 1 else os.path.join(OUT, "nxile_worldgen_shaders.mp4")
FONTS = "/usr/share/fonts/truetype/dejavu/"
FACES = ("DejaVuSans-Bold.ttf", "DejaVuSans.ttf")
if not os.path.isdir(FONTS):   # local layout preview on Windows
    FONTS, FACES = "C:/Windows/Fonts/", ("segoeuib.ttf", "segoeui.ttf")
_fc = {}


def font(size, bold=True):
    k = (size, bold)
    if k not in _fc:
        _fc[k] = ImageFont.truetype(FONTS + FACES[0 if bold else 1], size)
    return _fc[k]


GOLD = (242, 181, 68)
GREY = (205, 210, 218)
WHITE = (255, 255, 255)
INK = (12, 14, 18)
SHADER = "Complementary Reimagined r5.8.1"

CANDS = [
    ("A_current", "Bigger Tectonic", "Current pack: Tectonic + Terralith + Regions Unexplored, height 320"),
    ("B_tect_tall", "Tectonic Tall", "Max height 640, vertical scale 2.0, elevation boost 0.25"),
    ("C_tect_wide", "Tectonic Wide", "Bigger continents, gentler erosion and ridges, vertical scale 1.4"),
    ("D_jjthunder", "JJThunder To The Max", "0.6.0 datapack, 2096-block-tall world, Tectonic removed"),
    ("E_terralith", "Terralith Only", "Terralith + Regions Unexplored, Tectonic removed"),
]
SPOTS = [("peak", "Highest peak"), ("land", "Typical land"), ("overview", "Overview from above"), ("sunset", "Sunset")]

ff = subprocess.Popen(["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
                       "-r", str(FPS), "-i", "-", "-c:v", "libx264", "-preset", "medium", "-crf", "19",
                       "-pix_fmt", "yuv420p", "-movflags", "+faststart", DST], stdin=subprocess.PIPE)
BLACK = Image.new("RGB", (W, H), INK)
nframes = 0


def emit(img):
    global nframes
    ff.stdin.write(img.tobytes())
    nframes += 1


def ease(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3 - 2 * t)


def fade(img, f, n, k=8):
    """Fade in over the first k frames and out over the last k."""
    a = min(1.0, (f + 1) / k, (n - f) / k)
    return img if a >= 1 else Image.blend(BLACK, img, a)


def load(path):
    if not os.path.exists(path):
        return None
    im = Image.open(path).convert("RGB")
    return im if im.size == (W, H) else im.resize((W, H), Image.LANCZOS)


def zoomed(img, z, cx=0.5, cy=0.5):
    if z <= 1.0001:
        return img.copy()
    w, h = W / z, H / z
    x0 = (W - w) * cx
    y0 = (H - h) * cy
    return img.resize((W, H), Image.BILINEAR, box=(x0, y0, x0 + w, y0 + h))


def text(d, xy, s, size, fill=WHITE, bold=True, anchor="la", shadow=True):
    f = font(size, bold)
    if shadow:
        d.text((xy[0] + 2, xy[1] + 2), s, font=f, fill=(0, 0, 0), anchor=anchor)
    d.text(xy, s, font=f, fill=fill, anchor=anchor)


def pill(d, x, y, s, size, fg=WHITE, bg=(0, 0, 0, 150), pad=(14, 7), anchor="l"):
    f = font(size)
    w = d.textlength(s, font=f)
    if anchor == "r":
        x -= w + 2 * pad[0]
    box = (x, y, x + w + 2 * pad[0], y + size + 2 * pad[1])
    d.rounded_rectangle(box, radius=(size + 2 * pad[1]) // 2, fill=bg)
    d.text((x + pad[0], y + pad[1] - 1), s, font=f, fill=fg)
    return box


def overlay(base, draw_fn):
    o = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    draw_fn(ImageDraw.Draw(o))
    return Image.alpha_composite(base.convert("RGBA"), o).convert("RGB")


def backdrop(img):
    return Image.blend(BLACK, img.filter(ImageFilter.GaussianBlur(14)), 0.42)


def stats(v):
    p = os.path.join(OUT, f"stats-{v}.txt")
    if not os.path.exists(p):
        return None
    out = {}
    for line in open(p):
        if "=" in line:
            k, val = line.rstrip("\n").split("=", 1)
            out[k] = val.strip()
    return out


def pct(s):
    try:
        a, b = s.split("/")
        return f"{round(100 * int(a) / int(b))}%"
    except Exception:
        return "?"


def chips(st):
    if not st:
        return []
    tick = (st.get("tick_ms") or "?").split()
    return [f"Boot {st.get('boot', '?')} s",
            f"Pregen {st.get('chunks', '?')} chunks in {st.get('pregen_s', '?')} s",
            f"Peak Y {st.get('peak', '?')}",
            f"Ocean {pct(st.get('water', ''))}",
            f"Tick {tick[0] if tick else '?'} ms"]


# ---------- segments ----------

def seg_intro(bg):
    n = int(4.5 * FPS)
    back = backdrop(bg) if bg else BLACK
    for f in range(n):
        t = f / FPS
        img = zoomed(back, 1 + 0.04 * f / n)

        def dr(d):
            a = ease(t / 0.8)
            y = 270 + int(30 * (1 - a))
            text(d, (W // 2, y), "WORLD GEN", 84, anchor="mm")
            text(d, (W // 2, y + 90), "× SHADERS", 84, fill=GOLD, anchor="mm")
            if t > 0.9:
                text(d, (W // 2, y + 170), "Nxile  ·  5 world generators  ·  same seed  ·  " + SHADER, 22,
                     fill=GREY, bold=False, anchor="mm")
        emit(fade(overlay(img, dr), f, n))


def seg_card(i, name, desc, bg, st, note=None):
    n = int(3.6 * FPS)
    back = backdrop(bg) if bg else BLACK
    cs = chips(st)
    for f in range(n):
        t = f / FPS

        def dr(d):
            a = ease(t / 0.6)
            x = 110 - int(60 * (1 - a))
            text(d, (x, 210), f"{i:02d}", 40, fill=GOLD)
            text(d, (x, 260), name, 72)
            text(d, (x + 4, 352), desc, 24, fill=GREY, bold=False)
            cx, cy = 112, 420
            for k, c in enumerate(cs):
                if t < 0.5 + 0.12 * k:
                    break
                b = pill(d, cx, cy, c, 22, bg=(255, 255, 255, 38))
                cx = b[2] + 12
                if cx > W - 300:
                    cx, cy = 112, cy + 52
            if note:
                text(d, (x + 4, 430), note, 26, fill=(255, 120, 110))
        emit(fade(overlay(back, dr), f, n))


def seg_wipe(off, on, name, caption):
    n = int(4.4 * FPS)
    for f in range(n):
        t = f / FPS
        z = 1 + 0.05 * f / n
        a, b = zoomed(off, z), zoomed(on, z)
        x = int(W * (1 - ease((t - 0.7) / 2.6)))   # divider sweeps right to left: ON is revealed on its right side
        x = max(0, min(W, x))
        frame = a.copy()
        if x < W:
            frame.paste(b.crop((x, 0, W, H)), (x, 0))

        def dr(d):
            pill(d, 28, 26, name.upper(), 18, fg=GOLD)
            pill(d, 28, 66, caption, 22)
            if x > 160:
                pill(d, 28, H - 70, "SHADERS OFF", 22)
            if x < W - 160:
                pill(d, W - 28, H - 70, "SHADERS ON", 22, fg=INK, bg=GOLD + (235,), anchor="r")
            if 0 < x < W:
                d.rectangle((x - 2, 0, x + 1, H), fill=(255, 255, 255, 230))
                d.ellipse((x - 22, H // 2 - 22, x + 22, H // 2 + 22), fill=(255, 255, 255, 240))
                c = H // 2
                d.polygon([(x - 13, c), (x - 4, c - 8), (x - 4, c + 8)], fill=INK)
                d.polygon([(x + 13, c), (x + 4, c - 8), (x + 4, c + 8)], fill=INK)
        emit(fade(overlay(frame, dr), f, n))


def frames_of(path, size=(W, H), start=0):
    w, h = size
    p = subprocess.Popen(["ffmpeg", "-loglevel", "error", "-i", path, "-f", "rawvideo", "-pix_fmt", "rgb24",
                          "-s", f"{w}x{h}", "-"], stdout=subprocess.PIPE)
    n = w * h * 3
    i = 0
    while True:
        buf = p.stdout.read(n)
        if len(buf) < n:
            break
        if i >= start:
            yield Image.frombytes("RGB", (w, h), buf)
        i += 1
    p.stdout.close()
    p.wait()


def motion_start(path):
    """(index of the first frame that differs clearly from the one before, i.e. the camera starts moving; frame count)"""
    prev, start, i = None, None, -1
    for i, im in enumerate(frames_of(path, (160, 90))):
        g = im.convert("L")
        if start is None and prev is not None and sum(ImageChops.difference(g, prev).getdata()) / (160 * 90) > 2.0:
            start = i
        prev = g
    return start or 0, i + 1


def seg_fly(offp, onp, name):
    if not (os.path.exists(offp) and os.path.exists(onp)):
        return
    lead = 10   # frames of standing still before the move
    (mo, co), (mn, cn) = motion_start(offp), motion_start(onp)
    so, sn = max(0, mo - lead), max(0, mn - lead)
    n = min(int(7.5 * FPS), co - so, cn - sn)
    for f, a, b in zip(range(n), frames_of(offp, start=so), frames_of(onp, start=sn)):
        frame = a.copy()
        frame.paste(b.crop((W // 2, 0, W, H)), (W // 2, 0))

        def dr(d):
            pill(d, 28, 26, name.upper(), 18, fg=GOLD)
            pill(d, 28, 66, "Fly-through", 22)
            pill(d, 28, H - 70, "SHADERS OFF", 22)
            pill(d, W - 28, H - 70, "SHADERS ON", 22, fg=INK, bg=GOLD + (235,), anchor="r")
            d.rectangle((W // 2 - 2, 0, W // 2 + 1, H), fill=(255, 255, 255, 230))
        emit(fade(overlay(frame, dr), f, n))


def seg_grid(cells):
    n = int(6 * FPS)
    cw, ch, gap = 400, 225, 20
    x0, y0 = (W - 3 * cw - 2 * gap) // 2, 96
    for f in range(n):
        t = f / FPS
        img = BLACK.copy()
        d = ImageDraw.Draw(img)
        text(d, (W // 2, 48), "Side by side: highest peak, shaders on", 32, anchor="mm")
        for k, (name, im) in enumerate(cells):
            if t < 0.15 * k:
                continue
            cx, cy = x0 + (k % 3) * (cw + gap), y0 + (k // 3) * (ch + gap + 40)
            if im is not None:
                img.paste(im.resize((cw, ch), Image.LANCZOS), (cx, cy))
            else:
                d.rectangle((cx, cy, cx + cw, cy + ch), outline=(80, 80, 80), width=2)
                text(d, (cx + cw // 2, cy + ch // 2), "no picture", 22, fill=(150, 150, 150), anchor="mm")
            text(d, (cx + 4, cy + ch + 8), name, 22)
        k = len(cells)
        cx, cy = x0 + (k % 3) * (cw + gap), y0 + (k // 3) * (ch + gap + 40)
        text(d, (cx + 10, cy + 70), SHADER, 22, fill=GOLD)
        text(d, (cx + 10, cy + 104), "seed nxile-test-1, noon, clear", 20, fill=GREY, bold=False)
        text(d, (cx + 10, cy + 132), "camera aimed at each world's own", 20, fill=GREY, bold=False)
        text(d, (cx + 10, cy + 158), "highest point within 384 blocks", 20, fill=GREY, bold=False)
        emit(fade(img, f, n))


def seg_table(rows):
    n = int(8 * FPS)
    cols = [("World generator", 60), ("Boot", 430), ("Pregen", 540), ("Peak Y", 720), ("Land Y", 840),
            ("Ocean", 960), ("Tick avg / p95", 1070)]
    for f in range(n):
        img = BLACK.copy()
        d = ImageDraw.Draw(img)
        text(d, (60, 70), "The numbers", 40)
        text(d, (60, 122), "Fresh world per generator · Chunky pregen radius 320 · 81-point surface scan", 20,
             fill=GREY, bold=False)
        y = 200
        for label, x in cols:
            text(d, (x, y), label, 20, fill=GOLD, shadow=False)
        d.line((60, y + 34, W - 60, y + 34), fill=(70, 74, 82), width=2)
        for k, (name, st) in enumerate(rows):
            if f < 10 + 8 * k:
                continue
            yy = y + 56 + 70 * k
            text(d, (60, yy), name, 24, shadow=False)
            if not st:
                text(d, (430, yy), "did not start", 22, fill=(255, 120, 110), shadow=False)
                continue
            tick = (st.get("tick_ms") or "? ?").split() + ["?"]
            vals = [f"{st.get('boot', '?')} s", f"{st.get('chunks', '?')} / {st.get('pregen_s', '?')} s",
                    st.get("peak", "?"), st.get("land_median", "?"), pct(st.get("water", "")),
                    f"{tick[0]} / {tick[1]} ms"]
            for (label, x), v in zip(cols[1:], vals):
                text(d, (x, yy), v, 22, fill=WHITE, bold=False, shadow=False)
        emit(fade(img, f, n))


# ---------- assemble ----------

def shot(v, spot, state):
    return load(os.path.join(SHOTS, f"wg2-{v}-{spot}-{state}.png"))


first = next((shot(c[0], "peak", "on") for c in CANDS if shot(c[0], "peak", "on") is not None), None)
seg_intro(first)
for i, (v, name, desc) in enumerate(CANDS, 1):
    st = stats(v)
    bg = shot(v, "peak", "on")
    if bg is None:
        bg = shot(v, "peak", "off")
    if st is None and bg is None:
        why = None
        sp = os.path.join(OUT, "summary2.txt")
        if os.path.exists(sp) and any(l.startswith(v + " | up failed") for l in open(sp)):
            why = "Server did not start"
        seg_card(i, name, desc, None, None, note=why or "Not captured")
        continue
    seg_card(i, name, desc, bg, st)
    for spot, label in SPOTS:
        a, b = shot(v, spot, "off"), shot(v, spot, "on")
        if a is None or b is None:
            continue
        if spot == "peak" and st:
            label = f"{label} · Y {st.get('peak', '?')}"
        seg_wipe(a, b, name, label)
    seg_fly(os.path.join(OUT, "clips", f"{v}-fly-off.mp4"), os.path.join(OUT, "clips", f"{v}-fly-on.mp4"), name)
seg_grid([(name, shot(v, "peak", "on")) for v, name, _ in CANDS])
seg_table([(name, stats(v)) for v, name, _ in CANDS])
ff.stdin.close()
ff.wait()
print(f"wrote {DST}: {nframes} frames, {nframes / FPS:.1f} s")
