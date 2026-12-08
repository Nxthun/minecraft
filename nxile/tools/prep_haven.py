"""Prepares a downloaded Sponge .schem (v2/v3) as the Haven town: crops it to the blocks it really uses, cleans the
block entities (no items, loot tables or books, so the Haven can't be looted; sign and banner looks are kept),
writes a Sponge v3 file the nxile mod pastes, and renders a top-down map (PNG, 1 pixel per block, grid every
16 blocks) to choose the spawn plaza. Pure stdlib; reads only NBT data, runs nothing from the download.

Usage: python -I prep_haven.py <in.schem> <out.schem> <map.png> [--signs] [--spawn X Y Z] [--layout layout.json]
--spawn: the Haven spawn, in block coordinates of the cropped schematic: the air block players stand in (feet).
--layout: {"spawn": [x,y,z], "stations": {"bank": [x,y,z], ...}, "portals": {"farm": [x,y,z,"N"], ...}}, all in
  cropped-schematic coordinates: a station's y is the air block it stands in (like the spawn); a portal's y is its
  floor block and the letter is the way it faces (the side players walk in from). Types left out are placed around the spawn.
"""
import array
import json
import collections
import gzip
import io
import struct
import sys
import zlib
from pathlib import Path

END, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, BARR, STR, LIST, COMP, IARR, LARR = range(13)


def read_tag(f, t):
    if t == BYTE: return ('b', struct.unpack(">b", f.read(1))[0])
    if t == SHORT: return ('s', struct.unpack(">h", f.read(2))[0])
    if t == INT: return ('i', struct.unpack(">i", f.read(4))[0])
    if t == LONG: return ('l', struct.unpack(">q", f.read(8))[0])
    if t == FLOAT: return ('f', struct.unpack(">f", f.read(4))[0])
    if t == DOUBLE: return ('d', struct.unpack(">d", f.read(8))[0])
    if t == BARR: n = struct.unpack(">i", f.read(4))[0]; return ('B', f.read(n))
    if t == STR: n = struct.unpack(">H", f.read(2))[0]; return ('S', f.read(n).decode("utf-8", "replace"))
    if t == LIST:
        et = f.read(1)[0]; n = struct.unpack(">i", f.read(4))[0]
        return ('L', et, [read_tag(f, et) for _ in range(n)])
    if t == COMP:
        d = {}
        while True:
            ct = f.read(1)[0]
            if ct == END: return ('C', d)
            name = read_tag(f, STR)[1]
            d[name] = (ct, read_tag(f, ct))
    if t == IARR: n = struct.unpack(">i", f.read(4))[0]; return ('I', list(struct.unpack(">%di" % n, f.read(4 * n))))
    if t == LARR: n = struct.unpack(">i", f.read(4))[0]; return ('J', list(struct.unpack(">%dq" % n, f.read(8 * n))))
    raise ValueError(t)


def write_tag(o, t, v):
    k = v[0]
    if t == BYTE: o.write(struct.pack(">b", v[1]))
    elif t == SHORT: o.write(struct.pack(">h", v[1]))
    elif t == INT: o.write(struct.pack(">i", v[1]))
    elif t == LONG: o.write(struct.pack(">q", v[1]))
    elif t == FLOAT: o.write(struct.pack(">f", v[1]))
    elif t == DOUBLE: o.write(struct.pack(">d", v[1]))
    elif t == BARR: o.write(struct.pack(">i", len(v[1])) + v[1])
    elif t == STR: b = v[1].encode("utf-8"); o.write(struct.pack(">H", len(b)) + b)
    elif t == LIST:
        o.write(bytes([v[1]]) + struct.pack(">i", len(v[2])))
        for e in v[2]: write_tag(o, v[1], e)
    elif t == COMP:
        for name, (ct, cv) in v[1].items():
            o.write(bytes([ct])); write_tag(o, STR, ('S', name)); write_tag(o, ct, cv)
        o.write(bytes([END]))
    elif t == IARR: o.write(struct.pack(">i", len(v[1])) + struct.pack(">%di" % len(v[1]), *v[1]))
    elif t == LARR: o.write(struct.pack(">i", len(v[1])) + struct.pack(">%dq" % len(v[1]), *v[1]))
    else: raise ValueError((t, k))


def C(d): return ('C', d)
def g(c, key, default=None):
    """payload of a compound entry: the value for scalars/arrays, the dict for compounds, the whole tuple for lists"""
    if key not in c[1]: return default
    v = c[1][key][1]
    return v if v[0] == 'L' else v[1]


def varints(data, n):
    out = array.array('H', bytes(2 * n)); pos = 0
    for i in range(n):
        v = 0; s = 0
        while True:
            b = data[pos]; pos += 1
            v |= (b & 0x7F) << s; s += 7
            if not b & 0x80: break
        out[i] = v
    return out


def enc_varints(vals):
    o = bytearray()
    for v in vals:
        while v & ~0x7F:
            o.append((v & 0x7F) | 0x80); v >>= 7
        o.append(v)
    return bytes(o)


# rough map colours by block name
COLS = [('water', (52, 92, 196)), ('lava', (220, 90, 20)), ('leaves', (58, 120, 40)), ('grass_block', (96, 150, 60)),
        ('moss', (90, 130, 50)), ('sand', (219, 207, 163)), ('snow', (240, 240, 240)), ('dirt', (130, 95, 65)), ('path', (150, 125, 75)),
        ('log', (100, 75, 45)), ('wood', (100, 75, 45)), ('plank', (160, 125, 80)), ('stairs', (140, 130, 120)), ('slab', (150, 140, 128)),
        ('deepslate', (70, 70, 75)), ('blackstone', (45, 40, 45)), ('brick', (150, 90, 80)), ('stone', (125, 125, 125)), ('cobble', (115, 115, 115)),
        ('andesite', (130, 130, 130)), ('tuff', (110, 112, 105)), ('calcite', (220, 220, 215)), ('terracotta', (160, 95, 70)), ('copper', (110, 160, 140)),
        ('glass', (190, 220, 230)), ('wool', (200, 200, 200)), ('lantern', (255, 200, 90)), ('flower', (220, 120, 160)), ('gravel', (130, 125, 120))]


def colour(name):
    for k, c in COLS:
        if k in name: return c
    return (150, 140, 130)


def png(path, w, h, rows):
    raw = b''.join(b'\x00' + bytes(r) for r in rows)
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))


def main():
    src, dst, mapf = sys.argv[1:4]
    f = io.BytesIO(gzip.open(src).read())
    t = f.read(1)[0]; read_tag(f, STR); root = read_tag(f, t)
    s = C(g(root, 'Schematic')) if 'Schematic' in root[1] else root
    W, H, L = g(s, 'Width') & 0xFFFF, g(s, 'Height') & 0xFFFF, g(s, 'Length') & 0xFFFF
    blocks = C(g(s, 'Blocks')) if 'Blocks' in s[1] else s
    pal = g(blocks, 'Palette'); data = g(blocks, 'Data') if 'Data' in blocks[1] else g(blocks, 'BlockData')
    names = {v[1]: k for k, (_, v) in pal.items()}
    vals = varints(data, W * H * L)
    air = {i for i, n in names.items() if n.split('[')[0] in ('minecraft:air', 'minecraft:cave_air', 'minecraft:void_air', 'minecraft:structure_void')}
    x0 = y0 = z0 = 1 << 30; x1 = y1 = z1 = -1
    WL = W * L
    for y in range(H):
        base = y * WL
        row = vals[base:base + WL]
        if all(v in air for v in row): continue
        y0 = min(y0, y); y1 = max(y1, y)
        for i, v in enumerate(row):
            if v not in air:
                x = i % W; z = i // W
                if x < x0: x0 = x
                if x > x1: x1 = x
                if z < z0: z0 = z
                if z > z1: z1 = z
    nw, nh, nl = x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1
    print(f'offset of the crop in the original: {x0} {y0} {z0}')
    print(f'size {W}x{H}x{L} -> used box x {x0}..{x1} y {y0}..{y1} z {z0}..{z1} = {nw}x{nh}x{nl}')
    out = array.array('H', bytes(2 * nw * nh * nl))
    for y in range(nh):
        for z in range(nl):
            si = (y + y0) * WL + (z + z0) * W + x0
            di = (y * nl + z) * nw
            out[di:di + nw] = vals[si:si + nw]
    # top-down map: highest non-air block per column, shaded by height
    top = [[None] * nw for _ in range(nl)]
    for y in range(nh - 1, -1, -1):
        for z in range(nl):
            r = top[z]; base = (y * nl + z) * nw
            for x in range(nw):
                if r[x] is None:
                    v = out[base + x]
                    if v not in air: r[x] = (v, y)
    rows = []
    for z in range(nl):
        row = bytearray()
        for x in range(nw):
            c = top[z][x]
            if c is None: rgb = (20, 20, 30)
            else:
                k = 0.55 + 0.45 * c[1] / max(1, nh - 1); b = colour(names[c[0]])
                rgb = tuple(min(255, int(ch * k)) for ch in b)
            if x % 16 == 0 or z % 16 == 0: rgb = tuple(min(255, ch + 40) for ch in rgb)
            row += bytes(rgb)
        rows.append(row)
    png(mapf, nw, nl, rows)
    print(f'map {mapf} ({nw}x{nl}); pixel (x, z) = schematic block (x, z); the mod pastes the centre at Haven x 0, z 0')
    # block entities: shift into the crop, drop contents that could be looted
    bes = g(blocks, 'BlockEntities', []) if 'BlockEntities' in blocks[1] else ('L', COMP, [])
    kept = []; dropped = collections.Counter(); signs = []
    for be in (bes[2] if isinstance(bes, tuple) else bes):
        pos = g(be, 'Pos'); x, y, z = pos[0] - x0, pos[1] - y0, pos[2] - z0
        if not (0 <= x < nw and 0 <= y < nh and 0 <= z < nl): continue
        d = dict(be[1])
        if 'Data' in be[1]:
            dat = C(dict(g(be, 'Data', {})))
        else:   # Sponge v2 keeps the block entity's own fields next to Pos and Id: move them into Data (v3)
            dat = C({k: v for k, v in be[1].items() if k not in ('Pos', 'Id')})
            d = {k: v for k, v in be[1].items() if k in ('Pos', 'Id')}
        if True:
            for key in ('Items', 'LootTable', 'LootTableSeed', 'Book', 'item', 'RecordItem', 'bees', 'flower_pos'):
                if key in dat[1]: dropped[key] += 1; del dat[1][key]
            txt = ' / '.join(str(dat[1][k][1][1]) for k in ('Text1', 'Text2', 'Text3', 'Text4')
                             if k in dat[1] and dat[1][k][1][1] not in ('""', '{"text":""}', ''))   # pre-1.20 signs
            for side in ('front_text', 'back_text'):
                if side in dat[1]:
                    msgs = g(C(g(dat, side)), 'messages', ('L', STR, []))
                    txt += ' / '.join(m[1] for m in msgs[2] if m[1] not in ('""', '{"text":""}', ''))
            if txt:
                # keep the builder's English direction signs; blank the rest (their own server's prices and rules, in French)
                keep = '====' in txt or '<==' in txt or '==>' in txt
                signs.append(f"{'KEEP ' if keep else 'blank'} at {x} {y} {z}: {txt}")
                if not keep:
                    for side in ('front_text', 'back_text', 'Text1', 'Text2', 'Text3', 'Text4'): dat[1].pop(side, None)
                    dropped['sign text'] += 1
            d['Data'] = (COMP, dat)
        d['Pos'] = (IARR, ('I', [x, y, z]))
        kept.append(('C', d))
    print(f'block entities kept {len(kept)}; contents removed: {dict(dropped)}')
    if '--signs' in sys.argv:
        print('sign texts:'); [print('  ', t[:160]) for t in signs]
    newblocks = {'Palette': (COMP, ('C', {k: v for k, v in pal.items()})), 'Data': (BARR, ('B', enc_varints(out))),
                 'BlockEntities': (LIST, ('L', COMP, kept))}
    meta = {}
    if '--spawn' in sys.argv:
        k = sys.argv.index('--spawn'); meta['NxileSpawn'] = (IARR, ('I', [int(v) for v in sys.argv[k + 1:k + 4]]))
    if '--layout' in sys.argv:
        lay = json.loads(Path(sys.argv[sys.argv.index('--layout') + 1]).read_text())
        if 'spawn' in lay:
            meta['NxileSpawn'] = (IARR, ('I', [int(v) for v in lay['spawn']]))
        meta['NxileStations'] = (COMP, ('C', {k: (IARR, ('I', [int(v) for v in p[:3]])) for k, p in lay.get('stations', {}).items()}))
        face = {'S': 0, 'W': 1, 'N': 2, 'E': 3}
        meta['NxilePortals'] = (COMP, ('C', {k: (IARR, ('I', [int(v) for v in p[:3]] + [face[p[3]]])) for k, p in lay.get('portals', {}).items()}))
    doc = {'Version': (INT, ('i', 3)), 'Metadata': (COMP, ('C', meta)), 'DataVersion': (INT, ('i', g(s, 'DataVersion', 3953))),
           'Width': (SHORT, ('s', nw)), 'Height': (SHORT, ('s', nh)), 'Length': (SHORT, ('s', nl)),
           'Offset': (IARR, ('I', [0, 0, 0])), 'Blocks': (COMP, ('C', newblocks))}
    buf = io.BytesIO(); buf.write(bytes([COMP])); write_tag(buf, STR, ('S', '')); write_tag(buf, COMP, ('C', {'Schematic': (COMP, ('C', doc))}))
    with gzip.open(dst, 'wb') as o: o.write(buf.getvalue())
    print(f'wrote {dst}')


if __name__ == '__main__':
    main()
