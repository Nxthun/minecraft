"""Draws the Haven gate textures (new art, made by code) into the mod's assets, per gate colour:
  gate_core_<g>   animated vortex (128 px, 48 frames): log-spiral filaments falling into a black eye, star specks, hot rim
  gate_veil_<g>   animated outer filaments with a hole (turns the other way, floats in front of the core for depth)
  gate_ring<a|b|c>_<g>  energy rings: a comet ribbon with rune boxes, a double band, a dashed rune ring
  gate_rune<0-3>_<g>    glowing rune tiles (they orbit the gate, always facing the player)
  gate_ground_<g> animated rune circle for the floor (pulses), gate_glow_<g> a soft light pool under it
--preview <png> writes a still of the core and veil over a stone backdrop.

Usage: python -I gen_gate_textures.py [--preview out.png]
"""
import math
import random
import struct
import sys
import zlib
from pathlib import Path

OUT = Path(__file__).resolve().parents[1] / 'mod/src/main/resources/assets/nxile/textures/item'

# deep, dark body, body, bright, hot, accent
PALETTES = {
    'wilds': [(1, 1, 10), (18, 14, 92), (36, 84, 255), (118, 205, 255), (235, 250, 255), (150, 92, 255)],
    'farm': [(1, 8, 3), (8, 62, 26), (36, 196, 70), (150, 255, 140), (240, 255, 225), (40, 220, 190)],
}

# 5x5 rune glyphs (made up, no real script)
GLYPHS = [
    ['00100', '01110', '10101', '00100', '00100'], ['11111', '10001', '10101', '10001', '11111'],
    ['10001', '01010', '00100', '01010', '10001'], ['01110', '10000', '11110', '00001', '11110'],
    ['10101', '10101', '11111', '00100', '00100'], ['00100', '01010', '11111', '01010', '00100'],
    ['11100', '00100', '01110', '00100', '00111'], ['10000', '11000', '10100', '10010', '11111'],
]


def png(path, w, h, px):
    raw = b''.join(b'\x00' + bytes(row) for row in px)
    def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


rng = random.Random(11)
P = 32
GRID = [[rng.random() for _ in range(P)] for _ in range(P)]


def noise(x, y, p=P):
    """value noise, period p (a divisor of 32) in x and y"""
    x0, y0 = math.floor(x), math.floor(y)
    fx, fy = x - x0, y - y0
    fx, fy = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy)
    x0, y0 = int(x0) % p, int(y0) % p
    x1, y1 = (x0 + 1) % p, (y0 + 1) % p
    a = GRID[y0][x0] + (GRID[y0][x1] - GRID[y0][x0]) * fx
    b = GRID[y1][x0] + (GRID[y1][x1] - GRID[y1][x0]) * fx
    return a + (b - a) * fy


def fbm(x, y, o=3, p=P):
    """octaves at period p, 2p, ... (each octave stays seamless when x spans one period p)"""
    s, a, f = 0.0, 0.5, 1
    for _ in range(o):
        s += a * noise(x * f, y * f, min(P, p * f))
        a *= 0.5
        f *= 2
    return s / (1 - 0.5 ** o)


def mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return [a[i] + (b[i] - a[i]) * t for i in range(3)]


def add(c, d, k):
    return [min(255.0, c[i] + d[i] * k) for i in range(3)]


def put(row, c, a):
    row += bytes((int(max(0, min(255, c[0]))), int(max(0, min(255, c[1]))), int(max(0, min(255, c[2]))), int(max(0, min(255, a)))))


def vortex(pal, n, frames, veil=False):
    """log-spiral flow: phi = theta + K ln r turns inward as t grows; every term is periodic so the loop is seamless"""
    deep, dark, body, bright, hot, acc = pal
    K = 2.4
    out = []
    for k in range(frames):
        t = k / frames
        for y in range(n):
            row = bytearray()
            for x in range(n):
                u, v = (x + 0.5) / n * 2 - 1, (y + 0.5) / n * 2 - 1
                r = math.hypot(u, v) + 1e-6
                th = math.atan2(v, u)
                if r > 1:
                    put(row, (0, 0, 0), 0)
                    continue
                spin = -1 if veil else 1
                phi = (th + spin * (K * math.log(r) - 2 * math.pi * t * (1 if veil else 2))) % (2 * math.pi)
                X = phi / (2 * math.pi) * 8                    # one period (8) around the circle
                Y = math.log(r) * 2.2 + t * 8 * (1 if veil else 2)
                n1 = fbm(X, Y, 3, 8)
                warp = (n1 - 0.5) * 1.6
                ridge = (1 - abs(2 * fbm(X * 2 + 3, Y * 1.5 + 5, 2, 16) - 1)) ** 8     # bright streaks along the flow
                arms = (0.5 + 0.5 * math.cos(3 * phi + warp)) ** 3                    # three smooth main arms
                edge = 0.86 + 0.07 * (fbm(th / (2 * math.pi) * P + 3, t * P, 2) - 0.5)
                if veil:
                    hole = max(0.0, min(1.0, (r - 0.3) / 0.25))
                    lum = (ridge * 1.3 + arms * 0.25 * n1) * hole
                    if r > edge:
                        lum *= max(0.0, 1 - (r - edge) / 0.12)
                    c = mix(body, bright, ridge)
                    c = mix(c, acc, 0.35 * (1 - n1))
                    put(row, c, 255 * min(1.0, lum * 0.9))
                    continue
                depth = min(1.0, r / 0.82)
                c = mix(deep, dark, depth ** 1.4)
                c = mix(c, body, (arms * 0.85 + 0.15) * depth ** 1.5)
                c = add(c, bright, (ridge * 0.8 + arms ** 2 * 0.35) * depth ** 1.3)
                c = add(c, acc, (1 - arms) * 0.3 * depth ** 2)
                # star specks drifting inward with the flow
                h = (int(X * 12) * 73856093 ^ int(Y * 8) * 19349663) & 0xffff
                if h < 1400 and r > 0.12:
                    tw = 0.5 + 0.5 * math.sin(h + t * 2 * math.pi * 3)
                    fx, fy = (X * 12) % 1, (Y * 8) % 1
                    if abs(fx - 0.5) < 0.18 and abs(fy - 0.5) < 0.22:
                        c = mix(c, hot, 0.6 + 0.4 * tw)
                # hot rim and the glow beyond it
                if r > edge - 0.1:
                    g = max(0.0, 1 - abs(r - edge) / 0.1)
                    c = add(c, hot, g ** 2 * 1.2)
                if r <= edge:
                    a = 255
                else:
                    a = 255 * max(0.0, 1 - (r - edge) / (1 - edge)) ** 1.5
                    c = mix(bright, hot, max(0.0, 1 - (r - edge) / 0.06))
                put(row, c, a)
            out.append(row)
    return out


def glyph_dots(cx, cy, gi, cell):
    """the lit cells of glyph gi drawn at (cx, cy), one dot per cell of size cell (texture pixels)"""
    g = GLYPHS[gi % len(GLYPHS)]
    pts = []
    for j in range(5):
        for i in range(5):
            if g[j][i] == '1':
                pts.append((cx + (i - 2) * cell, cy + (j - 2) * cell))
    return pts


def ring(pal, n, kind):
    deep, dark, body, bright, hot, acc = pal
    buf = [[[0.0, 0.0, 0.0, 0.0] for _ in range(n)] for _ in range(n)]
    def plot(x, y, c, a):
        if 0 <= x < n and 0 <= y < n and a > buf[y][x][3]:
            buf[y][x] = [c[0], c[1], c[2], a]
    R = 0.9
    for y in range(n):
        for x in range(n):
            u, v = (x + 0.5) / n * 2 - 1, (y + 0.5) / n * 2 - 1
            r, th = math.hypot(u, v), (math.atan2(v, u)) % (2 * math.pi)
            f = th / (2 * math.pi)
            if kind == 'a':     # comet ribbon: bright head, long fading tail
                tail = f ** 2.2
                d = abs(r - R)
                core = max(0.0, 1 - d / 0.032)
                glow = max(0.0, 1 - d / 0.11) ** 2
                a = min(255, (core * 255 + glow * 190) * tail * 1.15)
                c = mix(bright, hot, core)
            elif kind == 'b':   # two thin bands, softly flickering
                d1, d2 = abs(r - R), abs(r - (R - 0.07))
                core = max(0.0, 1 - d1 / 0.022) + 0.7 * max(0.0, 1 - d2 / 0.016)
                glow = max(0.0, 1 - min(d1, d2) / 0.09) ** 2
                fl = 0.55 + 0.45 * noise(f * P * 2, 3)
                a = min(255, (core * 255 + glow * 110) * fl)
                c = mix(body, hot, min(1, core))
            else:               # dashed ring
                d = abs(r - R)
                dash = 1.0 if (f * 24) % 1 < 0.62 else 0.0
                core = max(0.0, 1 - d / 0.028) * dash
                glow = max(0.0, 1 - d / 0.1) ** 2 * (0.4 + 0.6 * dash)
                a = core * 255 + glow * 120
                c = mix(acc, hot, core)
            if a > 2:
                plot(x, y, c, a)
    # rune boxes riding the ring (a: on the head half, c: all around)
    count = 6 if kind == 'a' else 0
    for i in range(count):
        f = (0.45 + 0.5 * i / count) if kind == 'a' else i / count + 0.02
        th = f * 2 * math.pi
        cx, cy = (math.cos(th) * R + 1) / 2 * n, (math.sin(th) * R + 1) / 2 * n
        s = 4
        for e in range(-s, s + 1):          # box outline
            for (bx, by) in ((cx + e, cy - s), (cx + e, cy + s), (cx - s, cy + e), (cx + s, cy + e)):
                plot(int(bx), int(by), hot, 255)
        for (gx, gy) in glyph_dots(cx, cy, i + (3 if kind == 'c' else 0), 1.3):
            plot(int(gx), int(gy), hot, 255)
        for e in range(-s + 1, s):          # dark plate behind the glyph
            for e2 in range(-s + 1, s):
                px, py = int(cx + e), int(cy + e2)
                if 0 <= px < n and 0 <= py < n and buf[py][px][3] < 120:
                    buf[py][px] = list(dark) + [110]
        for (gx, gy) in glyph_dots(cx, cy, i + (3 if kind == 'c' else 0), 1.3):
            plot(int(gx), int(gy), hot, 255)
            buf[int(gy)][int(gx)] = list(hot) + [255]
    rows = []
    for y in range(n):
        row = bytearray()
        for x in range(n):
            c = buf[y][x]
            put(row, c, c[3])
        rows.append(row)
    return rows


def rune_tile(pal, gi, n=32):
    deep, dark, body, bright, hot, acc = pal
    rows = []
    pts = {(int(x), int(y)) for x, y in glyph_dots(n / 2, n / 2, gi, 3.2)}
    for y in range(n):
        row = bytearray()
        for x in range(n):
            u, v = abs(x + 0.5 - n / 2) / (n / 2), abs(y + 0.5 - n / 2) / (n / 2)
            m = max(u, v)
            near = any(abs(x - px) <= 1 and abs(y - py) <= 1 for px, py in pts)
            on = any(abs(x - px) <= 0 and abs(y - py) <= 0 for px, py in pts) or near and any(abs(x - px) + abs(y - py) <= 1 for px, py in pts)
            if 0.78 < m < 0.9:
                put(row, hot, 255)                                   # frame
            elif m >= 0.9:
                put(row, bright, 255 * max(0, 1 - (m - 0.9) / 0.1) * 0.6)   # glow out of the frame
            elif on:
                put(row, hot, 255)
            elif near:
                put(row, bright, 200)
            else:
                put(row, dark, 55)                                   # faint glass inside
        rows.append(row)
    return rows


def ground(pal, n, frames):
    deep, dark, body, bright, hot, acc = pal
    out = []
    marks = []                                                       # rune dots on the band between two circles
    for i in range(12):
        th = i / 12 * 2 * math.pi
        cx, cy = (math.cos(th) * 0.84 + 1) / 2 * n, (math.sin(th) * 0.84 + 1) / 2 * n
        marks += [(int(x), int(y)) for x, y in glyph_dots(cx, cy, i, 1.4)]
    marks = set(marks)
    for k in range(frames):
        pulse = 0.55 + 0.45 * math.sin(k / frames * 2 * math.pi)
        for y in range(n):
            row = bytearray()
            for x in range(n):
                u, v = (x + 0.5) / n * 2 - 1, (y + 0.5) / n * 2 - 1
                r, th = math.hypot(u, v), math.atan2(v, u)
                a = 0.0
                for rr, w in ((0.97, 0.014), (0.73, 0.012), (0.5, 0.01), (0.3, 0.008)):
                    a = max(a, max(0.0, 1 - abs(r - rr) / w))
                if 0.3 < r < 0.73 and abs(((th / (2 * math.pi) * 8) % 1) - 0.5) < 0.03:   # spokes
                    a = max(a, 0.7)
                if 0.5 < r < 0.73 and abs((th * 3 + r * 18) % (2 * math.pi) - math.pi) < 0.12:   # spiral hatching
                    a = max(a, 0.5)
                if (x, y) in marks:
                    a = 1.0
                glow = max(0.0, 1 - abs(r - 0.85) / 0.2) * 0.25
                c = mix(bright, hot, a)
                put(row, c, 255 * min(1.0, (a + glow) * pulse) if r < 1 else 0)
            out.append(row)
    return out


def glow(pal, n=64):
    deep, dark, body, bright, hot, acc = pal
    rows = []
    for y in range(n):
        row = bytearray()
        for x in range(n):
            u, v = (x + 0.5) / n * 2 - 1, (y + 0.5) / n * 2 - 1
            r = math.hypot(u, v)
            put(row, body, 150 * max(0.0, 1 - r) ** 2)
        rows.append(row)
    return rows


def anim(path, rows, w, frames, ft):
    png(path, w, w * frames, rows)
    path.with_name(path.name + '.mcmeta').write_text('{"animation": {"frametime": %d, "interpolate": true}}\n' % ft)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob('gate_halo_*'):
        old.unlink()
    for g, pal in PALETTES.items():
        anim(OUT / f'gate_core_{g}.png', vortex(pal, 128, 48), 128, 48, 2)
        anim(OUT / f'gate_veil_{g}.png', vortex(pal, 128, 32, veil=True), 128, 32, 2)
        for kind in 'abc':
            png(OUT / f'gate_ring{kind}_{g}.png', 128, 128, ring(pal, 128, kind))
        for i in range(4):
            png(OUT / f'gate_rune{i}_{g}.png', 32, 32, rune_tile(pal, i * 2 + (g == 'farm')))
        anim(OUT / f'gate_ground_{g}.png', ground(pal, 128, 16), 128, 16, 3)
        png(OUT / f'gate_glow_{g}.png', 64, 64, glow(pal))
        print('wrote gate textures for', g)
    if '--preview' in sys.argv:
        preview(Path(sys.argv[sys.argv.index('--preview') + 1]))


def read_rgba(path, w, frame=0):
    """reads one frame of a PNG this script wrote (8-bit RGBA, filter 0)"""
    d = path.read_bytes()
    i, idat = 8, b''
    while i < len(d):
        ln = struct.unpack('>I', d[i:i + 4])[0]
        if d[i + 4:i + 8] == b'IDAT':
            idat += d[i + 8:i + 8 + ln]
        i += 12 + ln
    raw = zlib.decompress(idat)
    st = w * 4 + 1
    return [[tuple(raw[(frame * w + y) * st + 1 + x * 4:(frame * w + y) * st + 5 + x * 4]) for x in range(w)] for y in range(w)]


def preview(dst):
    S = 3
    tiles = []
    for g in PALETTES:
        for f in (0, 24):
            tiles.append([(read_rgba(OUT / f'gate_core_{g}.png', 128, f), 1.0), (read_rgba(OUT / f'gate_ringa_{g}.png', 128), 1.35),
                          (read_rgba(OUT / f'gate_veil_{g}.png', 128, f // 2), 1.0)])
    cw = int(128 * 1.4 * S)
    canvas = [[[80 + (x // 40 + y // 40) % 2 * 12] * 3 for x in range(cw * len(tiles))] for y in range(cw)]
    for ti, layers in enumerate(tiles):
        for tex, sc in layers:
            tw = int(128 * sc * S)
            o = ti * cw + (cw - tw) // 2, (cw - tw) // 2
            for py in range(tw):
                for px in range(tw):
                    r, g_, b, a = tex[py * 128 // tw][px * 128 // tw]
                    if a:
                        bg = canvas[o[1] + py][o[0] + px]
                        al = a / 255
                        canvas[o[1] + py][o[0] + px] = [bg[i] * (1 - al) + (r, g_, b)[i] * al for i in range(3)]
    raw = b''.join(b'\x00' + bytes(int(v) for p in row for v in p) for row in canvas)
    def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    dst.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', cw * len(tiles), cw, 8, 2, 0, 0, 0))
                    + chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))
    print('preview', dst)


if __name__ == '__main__':
    main()
