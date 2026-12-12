"""The Divergent's body: boxes and painted faces for its base forms, its five adaptations and the ring, with pictures of them.

    python3 -I gen_divergent.py sheet <out dir> [font.ttf]     pictures for the owner (needs PIL)
    python3 -I gen_divergent.py mod <form> <out dir>           DivergentShape.java, divergent.png, divergent_glow.png (needs PIL)

Units are Minecraft model units: y points down, the ground is y = 24, it looks towards -z. Every face is painted pixel by
pixel here; nothing is copied from anywhere.
"""
import math
import random
import sys
import zlib

BONE, FLESH, DARK = (203, 194, 176), (148, 138, 136), (25, 22, 31)
RED, AMBER, YELLOW = (255, 54, 48), (255, 170, 54), (255, 226, 92)
STONE, KELP, STRAW, STEEL = (104, 104, 110), (52, 96, 58), (196, 164, 84), (150, 156, 168)


def mul(c, f): return tuple(max(0, min(255, int(v * f))) for v in c[:3])


class Model:
    """parts: name -> (parent, pivot, rotation in degrees); cubes: (part, origin, size, inflate, faces)"""

    def __init__(self): self.parts, self.cubes, self.group, self.of = {"root": (None, (0, 0, 0), (0, 0, 0))}, [], "", {"root": ""}

    def part(self, name, parent, pivot, rot=(0, 0, 0)): self.parts[name] = (parent, pivot, rot); self.of[name] = self.group

    def cube(self, part, o, s, paint, inflate=0.0):
        """paint(face, x, y, w, h, rnd) -> (r, g, b) | (r, g, b, 'glow') | None; faces: n front, s back, e, w, u top, d bottom"""
        w, h, d = (max(1, round(v)) if v else 0 for v in s)
        faces = {}
        for f, (fw, fh) in {"n": (w, h), "s": (w, h), "e": (d, h), "w": (d, h), "u": (w, d), "d": (w, d)}.items():
            if fw == 0 or fh == 0: continue
            rnd = random.Random(zlib.crc32(f"{part}{o}{s}{f}".encode()))
            faces[f] = [[paint(f, x, y, fw, fh, rnd) for x in range(fw)] for y in range(fh)]
        self.cubes.append((part, o, s, inflate, faces, self.group))


# ---- paint ---------------------------------------------------------------------------------------------------------------

def plain(c, rough=0.14, fade=0.25):
    return lambda f, x, y, w, h, r: mul(c, 1 + r.uniform(-rough, rough) - (fade * y / max(1, h - 1) if f in "nsew" else 0))


def cloth(c=DARK, rag=0):
    """Cloth with folds; rag: how many pixels of its lower edge are torn away."""
    def p(f, x, y, w, h, r):
        if f in "nsew" and rag and y >= h - rag and (x * 7 + y * 3 + w) % 5 < (y - h + rag + 1) * 5 / rag: return None
        if f == "d" and rag: return None
        return mul(c, (1.35 if x % 4 == 1 else 0.8 if x % 4 == 3 else 1) * r.uniform(0.85, 1.15))
    return p


def mask(f, x, y, w, h, r):
    if f != "n": return mul(BONE, 0.55)
    if y >= h - 3 and (x < y - h + 4 or x > w - 5 + h - y): return None            # the chin narrows
    if y == 0 and x in (0, w - 1): return None
    if x in (2, 6) and 4 <= y <= 6: return (RED + ("glow",)) if y == 5 else (8, 6, 10)
    if x in (1, 3, 5, 7) and y in (4, 5): return (14, 10, 16)
    if x in (2, 6) and 7 <= y <= 9: return (40, 30, 34)                             # tears
    if x == 4 and y >= 8 or (x, y) in ((4, 0), (5, 1), (4, 2), (5, 3)): return (58, 48, 46)   # mouth, crack
    return mul(BONE, r.uniform(0.88, 1.04) - 0.02 * y)


def hood(f, x, y, w, h, r): return None if f in "nd" else cloth()(f, x, y, w, h, r)


def maw(f, x, y, w, h, r):
    """No face: the head is split from crown to chin, teeth along the split."""
    if f == "n":
        if x == 3: return (120, 14, 18, "glow") if 2 <= y < h - 1 else (30, 8, 12)
        if x in (2, 4) and 1 <= y < h: return (226, 218, 196) if (y + x // 4) % 2 else (40, 10, 14)
        if x in (1, 5) and 2 <= y < h - 1: return (96, 62, 64)
    if f == "u" and x in (2, 3, 4): return (60, 18, 22)
    return mul(FLESH, r.uniform(0.86, 1.06) * (0.8 if (x + 2 * y) % 7 == 0 else 1))


def ribs(f, x, y, w, h, r):
    if f in "ns":
        mid = w // 2
        if x in (mid, mid - 1): return mul(BONE, 0.8 if y % 2 else 0.95)
        if y % 2: return (110, 16, 20, "glow") if f == "n" and abs(x - mid + .5) < 3 else (28, 10, 14)
    elif f in "ew" and y % 2: return (28, 12, 16)
    return mul(BONE, r.uniform(0.72, 0.86))


SKIN, HAIR, SHIRT, JEANS = (172, 140, 122), (52, 42, 40), (62, 108, 112), (48, 52, 84)


def crack(c):
    """Their skin, gone grey, with dark cracks that glow at the bottom."""
    def p(f, x, y, w, h, r):
        if f in "nsew":   # veins that wander down and fork
            a = (w * 3 + h + ord(f)) % max(1, w - 1) + round(1.3 * math.sin(y * .9 + w)) + (y // 4) % 2
            if w > 2 and (x == a and y % 9 < 6 or y % 9 == 5 and a < x <= a + 2) and f in "nse": return (150, 22, 26, "glow") if y % 9 in (2, 3) else (26, 12, 16)
        g = sum(c) / 3
        return mul(tuple(.62 * v + .38 * g for v in c), r.uniform(0.74, 0.9))
    return p


def twin(f, x, y, w, h, r):
    """A player's face without eyes: black hollows that run down, and a mouth pulled too wide."""
    if f == "u" or f == "s" and y < 6 or f in "ew" and y < 4 or f == "n" and (y < 2 or y == 2 and x in (0, 7)): return mul(HAIR, r.uniform(.8, 1.1))
    if f == "n":
        if x in (1, 2, 5, 6) and y in (3, 4): return (230, 230, 226, "glow") if y == 4 and x in (2, 5) else (6, 5, 8)
        if x in (1, 6) and y in (5, 6) or x in (2, 5) and y == 5: return (20, 16, 22)
        if y == 6 and 2 <= x <= 5: return (206, 200, 186) if x % 2 else (30, 12, 16)
        if y == 7 and 1 <= x <= 6: return (30, 12, 16)
    return crack(SKIN)(f, x, y, w, h, r) if f != "n" else mul(SKIN, r.uniform(.66, .78))


def stone(ore=AMBER, n=9):
    def p(f, x, y, w, h, r):
        if f in "nsewu" and (x * 3 + y * 5) % n == 0 and r.random() < .7: return ore + ("glow",)
        return mul(STONE, r.choice((0.62, 0.8, 0.95, 1.1)))
    return p


def chain(f, x, y, w, h, r):
    if f not in "ns": return None
    d = y - x * (h - 1) / (w - 1)
    if abs(d) >= 2: return None
    return (30, 28, 34) if abs(d) < .6 and x % 3 == 1 else mul(STEEL, 1.15 if d < -.5 else .6 if d > 1 else .9)


def kelp(f, x, y, w, h, r):
    if f not in "ns": return None
    c = round(1.5 + 1.2 * math.sin(y * .8))
    if y > h - 3 and x != c or abs(x - c) > 1 or x != c and y % 4 == 3: return None
    return mul(KELP, (1.1 if x == c else .7) * (1 - .4 * y / h))


def eye(c=YELLOW):
    def p(f, x, y, w, h, r):
        if f != "n": return (30, 24, 30)
        if x == w // 2 and abs(y - (h - 1) / 2) <= max(.6, h / 2 - 1): return (10, 6, 10)
        return c + ("glow",)
    return p


def arrow(f, x, y, w, h, r): return mul((122, 92, 60), r.uniform(.85, 1.1))
def feather(f, x, y, w, h, r): return None if f not in "ns" else mul((216, 214, 220), .75 if (x + y) % 2 else 1)
def straw(f, x, y, w, h, r): return None if f in "nsew" and y >= h - 2 and (x + y) % 3 == 0 else mul(STRAW, r.choice((.7, .9, 1.05)))
def root(f, x, y, w, h, r): return mul((92, 68, 46), r.choice((.7, .9, 1.1)))


def blade(f, x, y, w, h, r):
    if f in "ns" and y == h - 1 and x: return None
    return mul(STEEL, (1.2 if x == 0 else .85) * r.uniform(.9, 1.05) * (.6 if (x + 3 * y) % 11 == 0 else 1))


def edge(f, x, y, w, h, r): return mul(BONE, (1.1 if y == h - 1 else .82) * r.uniform(.92, 1.05))
def tooth(lit):
    def p(f, x, y, w, h, r):
        if not lit: return mul(BONE, .5 * r.uniform(.85, 1.1))
        return (255, 214, 190, "glow") if f in "ns" and x == 1 and 1 < y < h - 1 else (mul(RED, 1 - .1 * y) + ("glow",))
    return p


# ---- the body --------------------------------------------------------------------------------------------------------------

FORMS = {"mask": "A  Mask", "hollow": "B  Hollow", "twin": "C  Twin"}
TRAITS = ["miner", "archer", "sailor", "fighter", "farmer"]
WORDS = {"miner": "Burrowing", "archer": "Far-Sighted", "sailor": "Drowned", "fighter": "Many-Handed", "farmer": "Reaping"}


def build(form, traits=(), pose=None):
    m = Model()
    P, C = m.part, m.cube
    P("hips", "root", (0, 2, 0))
    P("torso", "hips", (0, 0, 0), (10 if form != "twin" else 4, 0, 0))
    P("head", "torso", (0, -14, -1), (6, 0, 14) if form == "twin" else (-2, 0, 0) if form == "mask" else (4, 0, -5))
    for s, n in ((-1, "r"), (1, "l")):
        wide = {"mask": 6, "hollow": 6.5, "twin": 5.5}[form]
        P(n + "_arm", "torso", (s * wide, -12.5, 0), (-8, 0, -s * 5))
        P(n + "_fore", n + "_arm", (0, 12, 0), (-14, 0, s * 3))
        P(n + "_leg", "hips", (s * 2.2, 0, 0), (-4, 0, -s * 1.5))
        P(n + "_shin", n + "_leg", (0, 11, 0), (6, 0, 0))
    if form == "mask":
        C("head", (-3.5, -9, -3.5), (7, 9, 7), plain((34, 28, 36)))
        C("head", (-4.5, -10, -5), (9, 12, 1), mask)
        C("head", (-5, -10.5, -4), (10, 11, 9), hood)
        C("torso", (-5, -14, -2.5), (10, 14, 5), cloth())
        C("torso", (-6, -14, -3), (12, 5, 6), cloth((34, 30, 42), 3), .2)
        C("hips", (-4.5, -1, -3), (9, 17, 6), cloth(DARK, 6))
        for n in "rl":
            C(n + "_arm", (-1.5, -1, -1.5), (3, 13, 3), cloth())
            C(n + "_arm", (-2, 6, -2), (4, 7, 4), cloth((34, 30, 42), 4))
            C(n + "_fore", (-1, 0, -1), (2, 12, 2), plain(BONE, .1, .4))
            C(n + "_leg", (-1.5, 0, -1.5), (3, 11, 3), cloth()); C(n + "_shin", (-1.5, 0, -1.5), (3, 11, 3), plain((58, 50, 54)))
    elif form == "hollow":
        C("head", (-3.5, -10, -3.5), (7, 11, 7), maw)
        C("torso", (-5, -14, -3), (10, 9, 6), ribs)
        C("torso", (-1.5, -6, -.5), (3, 6, 3), plain(BONE, .2, .1))
        C("torso", (-6, -15, -2), (12, 2, 4), plain(FLESH))
        C("hips", (-4, -1, -2), (8, 3, 4), plain(FLESH))
        for i in range(4): C("torso", (-.5, -13 + i * 3, 2.5), (1, 1, 3 - i % 2), plain(BONE))
        for n in "rl":
            C(n + "_arm", (-1, -1, -1), (2, 13, 2), plain(FLESH)); C(n + "_fore", (-1, 0, -1), (2, 12, 2), plain(FLESH, .14, .5))
            C(n + "_leg", (-1.5, 0, -1.5), (3, 11, 3), plain(FLESH)); C(n + "_shin", (-1, 0, -1), (2, 11, 2), plain(FLESH, .14, .5))
    else:
        C("head", (-4, -8, -4), (8, 8, 8), twin)
        C("torso", (-4, -14, -2), (8, 14, 4), crack(SHIRT))
        for n in "rl":
            C(n + "_arm", (-1.5, -1, -1.5), (3, 5, 3), crack(SHIRT), .2); C(n + "_arm", (-1.5, 4, -1.5), (3, 8, 3), crack(SKIN))
            C(n + "_fore", (-1.5, 0, -1.5), (3, 12, 3), crack(SKIN))
            C(n + "_leg", (-2, 0, -2), (4, 11, 4), crack(JEANS)); C(n + "_shin", (-2, 0, -2), (4, 11, 4), crack(mul(JEANS, .8)))
    col = {"mask": BONE, "hollow": mul(FLESH, .7), "twin": mul(SKIN, .6)}[form]
    for n in "rl":
        for i in range(3): C(n + "_fore", (-1.5 + i * 1.1, 12, -1.2 + (i % 2) * .8), (1, 5 - i % 2, 1), plain(col, .1, .6), -.1)
    if "ring" in traits or any(t in traits for t in TRAITS):
        m.group = "ring"; P("ring", "torso", (0, -20, 5.5))
        lit = sum(t in traits for t in TRAITS)
        for i in range(8):
            P(f"tooth{i}", "ring", (0, 0, 0), (0, 0, i * 45 + (6 if i == 5 else 0)))
            if "mod" in traits: m.group = f"dark{i}"; C(f"tooth{i}", (-1.5, -15 + (i == 5), 0), (3, 6, 1), tooth(False)); m.group = f"lit{i}"
            C(f"tooth{i}", (-1.5, -15 + (i == 5), 0), (3, 6, 1), tooth(i < lit or "mod" in traits)); m.group = "ring"
            if i not in (3, 6):
                P(f"arc{i}", "ring", (0, 0, 0), (0, 0, i * 45 + 22.5)); C(f"arc{i}", (-4, -10, .1), (8, 1, 1), plain(mul(BONE, .5)), -.1)
    m.group = "miner"
    if "miner" in traits:
        C("r_fore", (-2.5, 1, -2.5), (5, 10, 5), stone())
        for i, (x, z) in enumerate(((-2.2, -2), (.4, -2.4), (-.8, .4))): C("r_fore", (x, 10, z), (2, 8 - i, 2), stone(AMBER, 13))
        P("rock", "r_arm", (-.5, -1, 0), (8, 0, -14)); C("rock", (-3.5, -3, -3.5), (6, 6, 7), stone()); C("rock", (-2.5, -6, -1), (3, 3, 3), stone(AMBER, 5))
    m.group = "archer"
    if "archer" in traits:
        y = {"mask": -11.2, "hollow": -9, "twin": -8.6}[form]; z = {"mask": -5.6, "hollow": -4, "twin": -4.6}[form]
        C("head", (-1.5, y, z), (3, 3, 1), eye()); C("head", (-4.4, y + 2, z + .2), (2, 2, 1), eye()); C("head", (2.4, y + 2, z + .2), (2, 2, 1), eye())
        for i, (x, rx, rz) in enumerate(((-4, -38, -32), (-1.5, -48, -12), (2, -42, 16), (4.5, -34, 36))):
            P(f"arrow{i}", "torso", (x, -11 + i % 2 * 3, 2), (rx, 0, rz)); C(f"arrow{i}", (-.5, -15, -.5), (1, 15, 1), arrow, -.15)
            C(f"arrow{i}", (-1.5, -16, 0), (3, 4, 0), feather)
    m.group = "sailor"
    if "sailor" in traits:
        C("torso", (-5.2, -13, -3.2), (10, 13, 6), chain, .3)
        for x, yy, zz, s in ((3.6, -15, -3, 3), (5.4, -13.5, -1, 2), (2.4, -12.6, -4, 2), (4.6, -11.4, -3.6, 2)):
            C("torso", (x, yy, zz), (s, s, 2), lambda f, x, y, w, h, r: (44, 46, 50) if w > 1 and x == w // 2 and y == h // 2 and f in "nu" else mul((168, 176, 166), r.uniform(.75, 1)))
        for i, (p, x, yy, z) in enumerate((("l_arm", -1, -1, -2), ("l_fore", 0, 1, -1.8), ("torso", -5, -13, -3.4), ("torso", 1.5, -8, -3.6), ("r_arm", -2, 0, -1.8))):
            P(f"kelp{i}", p, (x, yy, z), (-4, 0, 5 - i * 3)); C(f"kelp{i}", (-1.5, 0, 0), (4, 15 - i % 3 * 2, 0), kelp)
    m.group = "fighter"
    if "fighter" in traits:
        for s, n in ((-1, "r"), (1, "l")):
            P(n + "_arm2", "torso", (s * 4, -10, 2), (-14, 0, -s * (112 if s < 0 else 100))); P(n + "_fore2", n + "_arm2", (0, 12, 0), (-16, 0, -s * (48 if s < 0 else 66)))
            C(n + "_arm2", (-1, 0, -1), (2, 13, 2), plain(mul(col, .75))); C(n + "_fore2", (-1, 0, -1), (2, 11, 2), plain(mul(col, .85)))
            C(n + "_fore2", (-2.5, 12, -1), (5, 1, 2), plain((70, 54, 44))); C(n + "_fore2", (-1, 13, -.5), (2, 12 if s < 0 else 8, 1), blade)
    m.group = "farmer"
    if "farmer" in traits:
        C("l_fore", (-1.5, 4, -1.5), (3, 8, 3), straw, .3)
        P("scythe", "l_fore", (0, 12, 0), (6, -62, 0)); C("scythe", (-.5, -2, -5), (1, 5, 8), edge)
        P("scythe2", "scythe", (0, -1.5, -5), (22, 0, 0)); C("scythe2", (-.5, 0, -8), (1, 4, 8), edge)
        P("scythe3", "scythe2", (0, 0, -8), (28, 0, 0)); C("scythe3", (-.5, 0, -8), (1, 3, 8), edge)
        P("scythe4", "scythe3", (0, 0, -8), (30, 0, 0)); C("scythe4", (-.5, 0, -5), (1, 2, 5), edge)
        C("torso", (-6.5, -15.5, -4), (13, 4, 8), straw)
        for i, (p, x, rz) in enumerate((("r_shin", -1, 8), ("l_shin", 1, -8))): P(f"root{i}", p, (x, 1, -1.8), (0, 0, rz)); C(f"root{i}", (-.5, 0, 0), (1, 10, 1), root); C(f"root{i}", (-1.5, 5, .2), (3, 1, 1), root)
    for k, r in (pose or {}).items():
        par, piv, rot = m.parts[k]; m.parts[k] = (par, piv, tuple(a + b for a, b in zip(rot, r)))
    return m


# ---- drawing it ------------------------------------------------------------------------------------------------------------

def mat(rot):
    (a, b, c) = (math.radians(v) for v in rot)
    ca, sa, cb, sb, cc, sc = math.cos(a), math.sin(a), math.cos(b), math.sin(b), math.cos(c), math.sin(c)
    return ((cc * cb, cc * sb * sa - sc * ca, cc * sb * ca + sc * sa), (sc * cb, sc * sb * sa + cc * ca, sc * sb * ca - cc * sa), (-sb, cb * sa, cb * ca))


def app(M, v): return tuple(sum(M[i][j] * v[j] for j in range(3)) for i in range(3))
def mm(A, B): return tuple(tuple(sum(A[i][k] * B[k][j] for k in range(3)) for j in range(3)) for i in range(3))


def draw(img, m, cx, ground, scale, yaw=24, pitch=-6, dim=1.0):
    """Straight-on drawing with a depth buffer, into an RGB image; glowing pixels are not shaded."""
    W, H = img.size
    px, z = img.load(), {}
    V = mm(mat((pitch, 0, 0)), mat((0, yaw, 0)))
    world = {}

    def place(n):
        if n not in world:
            par, piv, rot = m.parts[n]
            if par is None: world[n] = (mat(rot), piv)
            else:
                M, t = place(par); q = app(M, piv)
                world[n] = (mm(M, mat(rot)), tuple(t[i] + q[i] for i in range(3)))
        return world[n]

    for part, o, s, inf, faces, _ in m.cubes:
        M, t = place(part)
        x0, y0, z0 = (v - inf for v in o); x1, y1, z1 = (o[i] + s[i] + inf for i in range(3))
        quads = {"n": ((x0, y0, z0), (x1, y0, z0), (x0, y1, z0)), "s": ((x1, y0, z1), (x0, y0, z1), (x1, y1, z1)), "w": ((x0, y0, z1), (x0, y0, z0), (x0, y1, z1)),
                 "e": ((x1, y0, z0), (x1, y0, z1), (x1, y1, z0)), "u": ((x0, y0, z1), (x1, y0, z1), (x0, y0, z0)), "d": ((x0, y1, z0), (x1, y1, z0), (x0, y1, z1))}
        for f, tex in faces.items():
            if f == "s" and not s[2]: continue
            a, b, c = (app(V, tuple(p + q for p, q in zip(app(M, v), t))) for v in quads[f])
            u, v = tuple(b[i] - a[i] for i in range(3)), tuple(c[i] - a[i] for i in range(3))
            n = (u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
            ln = math.sqrt(sum(k * k for k in n)) or 1
            det = u[0] * v[1] - u[1] * v[0]
            if abs(det) < 1e-6: continue
            light = dim * (.62 + .38 * max(0, (-n[1] * .7 - n[2] * .55 - n[0] * .35) / ln * (-1 if n[2] > 0 else 1)))
            tw, th = len(tex[0]), len(tex)
            xs = [cx + scale * k for k in (a[0], b[0], c[0], b[0] + v[0])]; ys = [ground + scale * (k - 24) for k in (a[1], b[1], c[1], b[1] + v[1])]
            for Y in range(max(0, int(min(ys))), min(H, int(max(ys)) + 2)):
                for X in range(max(0, int(min(xs))), min(W, int(max(xs)) + 2)):
                    dx, dy = (X + .5 - cx) / scale - a[0], (Y + .5 - ground) / scale + 24 - a[1]
                    p, q = (dx * v[1] - dy * v[0]) / det, (dy * u[0] - dx * u[1]) / det
                    if not (0 <= p < 1 and 0 <= q < 1): continue
                    col = tex[int(q * th)][int(p * tw)]
                    if col is None: continue
                    dep = a[2] + p * u[2] + q * v[2]
                    if z.get((X, Y), 1e9) <= dep: continue
                    z[(X, Y)] = dep
                    px[X, Y] = tuple(col[:3]) if len(col) == 4 else mul(col, light)


def sheet(out, font):
    from PIL import Image, ImageDraw, ImageFont
    F = lambda s: ImageFont.truetype(font, s) if font else ImageFont.load_default()

    def canvas(w, h):
        i = Image.new("RGB", (w, h)); d = ImageDraw.Draw(i)
        for y in range(h): d.line((0, y, w, y), fill=(20 + y * 22 // h, 23 + y * 23 // h, 34 + y * 24 // h))
        return i, d

    def label(d, x, y, s, size, col=(232, 236, 244)): d.text((x - d.textlength(s, font=F(size)) / 2, y), s, font=F(size), fill=col)
    i, d = canvas(1950, 900)
    for k, (f, n) in enumerate(FORMS.items()):
        cx = 325 + k * 650
        d.rectangle((cx - 310, 796, cx + 310, 800), fill=(64, 70, 88))
        draw(i, build(f), cx - 160, 796, 13, yaw=20); draw(i, build(f, ("miner", "archer", "ring")), cx + 150, 796, 13, yaw=-24)
        label(d, cx, 818, n, 30); label(d, cx, 860, "new, and after two adaptations", 16, (148, 156, 176))
    i.save(out + "/forms.png")
    for f in FORMS:
        i, d = canvas(2100, 900)
        for k, t in enumerate(TRAITS):
            cx = 180 + k * 340
            draw(i, build(f, (t,)), cx, 780, 11, yaw=22 if t != "farmer" else -24); label(d, cx, 800, WORDS[t], 22); label(d, cx, 836, t, 16, (148, 156, 176))
        draw(i, build(f, TRAITS), 1900, 780, 11, yaw=18); label(d, 1900, 800, "all five", 22)
        i.save(f"{out}/traits-{f}.png")


def export(form, out):
    """One model with everything on it: a box that belongs to a trait sits in a part of its own, so the game can hide it."""
    from PIL import Image
    m = build(form, TRAITS + ["mod"])
    parts, cubes = dict(m.parts), {}
    owner = {n: g for n, g in m.of.items() if g and not g.startswith(("dark", "lit"))}
    for part, o, s, inf, faces, g in m.cubes:
        if g != m.of[part]:
            n = f"{part}_{g}"
            if n not in parts: parts[n] = (part, (0, 0, 0), (0, 0, 0)); owner[n] = g
            part = n
        cubes.setdefault(part, []).append((o, s, inf, faces))
    W = H = 256
    tex, glow = Image.new("RGBA", (W, H)), Image.new("RGBA", (W, H))
    x = y = row = 0
    at = {}
    for h, n, i in sorted(((c[1][1] + c[1][2], n, i) for n, l in cubes.items() for i, c in enumerate(l)), key=lambda t: (-t[0], t[1], t[2])):
        o, (w, hh, d), inf, faces = cubes[n][i]
        if x + 2 * (w + d) > W: x, y, row = 0, y + row, 0
        assert y + h <= H, "the texture is full"
        at[n, i] = (x, y); row = max(row, h)
        for f, (fx, fy) in {"u": (d, 0), "d": (d + w, 0), "w": (0, d), "n": (d, d), "e": (d + w, d), "s": (2 * d + w, d)}.items():
            for ty, line in enumerate(faces.get(f, ())):
                for tx, c in enumerate(line):
                    if c is None: continue
                    tex.putpixel((x + fx + tx, y + fy + ty), tuple(c[:3]) + (255,))
                    if len(c) == 4: glow.putpixel((x + fx + tx, y + fy + ty), tuple(c[:3]) + (255,))
        x += 2 * (w + d)
    tex.save(out + "/divergent.png"); glow.save(out + "/divergent_glow.png")
    num = lambda v: f"{round(v, 3):g}F"
    b = ["package dev.nxile.client.divergent;", "", *(f"import net.minecraft.client.model.geom.{c};" for c in ("PartPose", "builders.CubeDeformation", "builders.CubeListBuilder", "builders.LayerDefinition", "builders.MeshDefinition", "builders.PartDefinition")),
         "", "import java.util.Map;", "", f"/** Written by tools/gen_divergent.py (form: {form}); change that, not this. */", "final class DivergentShape {", "    private DivergentShape() {}", "",
         "    /** Parts that only show with a trait (or the ring: with any trait; lit0.. / dark0..: the ring's teeth). */", "    static final Map<String, String> OWNER = Map.ofEntries("]
    b.append(",\n".join(f'            Map.entry("{n}", "{g}")' for n, g in owner.items()) + ");")
    b += ["", "    static LayerDefinition create() {", "        MeshDefinition mesh = new MeshDefinition();", "        PartDefinition root = mesh.getRoot();"]
    done = {"root"}
    while len(done) < len(parts):
        for n, (par, piv, rot) in parts.items():
            if n in done or par not in done: continue
            done.add(n)
            c = "".join(f"\n                .texOffs({at[n, i][0]}, {at[n, i][1]}).addBox({', '.join(num(v) for v in (*o, *s))}" + (f", new CubeDeformation({num(inf)})" if inf else "") + ")" for i, (o, s, inf, _) in enumerate(cubes.get(n, ())))
            b.append(f'        PartDefinition {n} = {par}.addOrReplaceChild("{n}", CubeListBuilder.create(){c}, PartPose.offsetAndRotation({", ".join(num(v) for v in (*piv, *(math.radians(a) for a in rot)))}));')
    b += [f"        return LayerDefinition.create(mesh, {W}, {H});", "    }", "}", ""]
    open(out + "/DivergentShape.java", "w", encoding="utf8", newline="\n").write("\n".join(b))
    print(len(parts), "parts,", sum(map(len, cubes.values())), "boxes, texture filled to", y + row)


if __name__ == "__main__":
    if sys.argv[1] == "mod": export(sys.argv[2], sys.argv[3])
    if sys.argv[1] == "sheet": sheet(sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None)
