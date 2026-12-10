#!/usr/bin/env python3
"""Top-down map of a 1.21 world's overworld from its region files (stdlib + Pillow, no numpy).
Colour = surface block (WORLD_SURFACE heightmap), grass/leaves tinted by biome family, water by depth;
hillshade + elevation brightness from MOTION_BLOCKING_NO_LEAVES on a fixed height scale, so maps are comparable.
Usage: python3 -I domains_map.py <world dir> <out.png> [--label TEXT] [--cx 0 --cz 0 --size 1024] [--json stats.json]
Prints a short stats summary (land height percentiles, water share, peak, top surface blocks and biomes)."""
import argparse, json, math, os, struct, sys, zlib, gzip
from array import array
from collections import Counter
from PIL import Image, ImageDraw, ImageFont

# ---------------- NBT ----------------
class R:
    __slots__ = ("b", "p")
    def __init__(self, b): self.b = b; self.p = 0

def _str(r):
    n = struct.unpack_from(">H", r.b, r.p)[0]; r.p += 2
    s = r.b[r.p:r.p + n].decode("utf-8", "replace"); r.p += n; return s

def _payload(r, t):
    b = r.b
    if t == 1: v = struct.unpack_from(">b", b, r.p)[0]; r.p += 1; return v
    if t == 2: v = struct.unpack_from(">h", b, r.p)[0]; r.p += 2; return v
    if t == 3: v = struct.unpack_from(">i", b, r.p)[0]; r.p += 4; return v
    if t == 4: v = struct.unpack_from(">q", b, r.p)[0]; r.p += 8; return v
    if t == 5: v = struct.unpack_from(">f", b, r.p)[0]; r.p += 4; return v
    if t == 6: v = struct.unpack_from(">d", b, r.p)[0]; r.p += 8; return v
    if t == 7:
        n = struct.unpack_from(">i", b, r.p)[0]; r.p += 4; v = b[r.p:r.p + n]; r.p += n; return v
    if t == 8: return _str(r)
    if t == 9:
        et, n = struct.unpack_from(">bi", b, r.p); r.p += 5
        return [_payload(r, et) for _ in range(n)]
    if t == 10:
        d = {}
        while True:
            tt = b[r.p]; r.p += 1
            if tt == 0: return d
            k = _str(r); d[k] = _payload(r, tt)
    if t == 11:
        n = struct.unpack_from(">i", b, r.p)[0]; r.p += 4
        a = array("i"); a.frombytes(b[r.p:r.p + 4 * n]); r.p += 4 * n
        if sys.byteorder == "little": a.byteswap()
        return a
    if t == 12:
        n = struct.unpack_from(">i", b, r.p)[0]; r.p += 4
        a = array("q"); a.frombytes(b[r.p:r.p + 8 * n]); r.p += 8 * n
        if sys.byteorder == "little": a.byteswap()
        return a
    raise ValueError(f"bad nbt tag {t}")

def nbt(data):
    r = R(data); t = data[0]; r.p = 1; _str(r); return _payload(r, t)

def unpack(longs, bits, count):
    per = 64 // bits; mask = (1 << bits) - 1; out = []
    for L in longs:
        L &= 0xFFFFFFFFFFFFFFFF
        for _ in range(per):
            out.append(L & mask); L >>= bits
            if len(out) == count: return out
    return out

# ---------------- colours ----------------
BASE = [  # (substring, rgb) first match wins; matched against the block id path
    ("water", None), ("bubble_column", None), ("lava", (230, 100, 20)),
    ("powder_snow", (245, 248, 252)), ("snow", (240, 244, 250)), ("blue_ice", (120, 160, 230)), ("packed_ice", (150, 185, 235)),
    ("ice", (170, 200, 240)), ("red_sand", (190, 105, 40)), ("suspicious_sand", (215, 200, 150)), ("sandstone", (205, 190, 135)),
    ("sand", (220, 207, 160)), ("gravel", (135, 128, 125)), ("clay", (160, 166, 178)),
    ("white_terracotta", (210, 178, 160)), ("orange_terracotta", (162, 84, 38)), ("yellow_terracotta", (186, 133, 35)),
    ("brown_terracotta", (77, 51, 35)), ("red_terracotta", (143, 61, 46)), ("light_gray_terracotta", (135, 107, 98)),
    ("terracotta", (152, 94, 67)), ("mycelium", (112, 96, 110)), ("podzol", (106, 76, 40)), ("coarse_dirt", (120, 86, 60)),
    ("rooted_dirt", (130, 95, 70)), ("mud", (60, 52, 50)), ("dirt", (134, 96, 67)), ("farmland", (110, 75, 45)),
    ("moss", (90, 115, 45)), ("mossy", (95, 115, 80)), ("calcite", (222, 224, 220)), ("dripstone", (130, 105, 85)),
    ("deepslate", (80, 80, 85)), ("tuff", (108, 109, 102)), ("basalt", (75, 75, 80)), ("blackstone", (45, 40, 45)),
    ("granite", (150, 105, 85)), ("diorite", (190, 190, 190)), ("andesite", (135, 135, 135)), ("obsidian", (30, 20, 45)),
    ("magma", (150, 70, 30)), ("prismarine", (90, 160, 150)), ("amethyst", (140, 100, 190)),
    ("cobblestone", (120, 120, 120)), ("stone", (125, 125, 125)), ("ore", (125, 125, 125)), ("bedrock", (60, 60, 60)),
    ("pumpkin", (200, 120, 30)), ("melon", (110, 150, 40)), ("hay", (200, 170, 50)), ("bee_nest", (200, 160, 70)),
    ("glass", (200, 220, 230)), ("planks", (160, 130, 85)), ("slab", (150, 130, 100)), ("stairs", (150, 130, 100)),
    ("wool", (220, 220, 220)), ("brick", (150, 85, 70)), ("lantern", (220, 180, 90)), ("torch", (220, 180, 90)),
]
LEAF = {"dark_oak": (40, 70, 25), "spruce": (50, 80, 55), "pine": (50, 80, 55), "birch": (110, 145, 70), "jungle": (45, 130, 25),
        "acacia": (95, 125, 30), "cherry": (230, 170, 200), "mangrove": (60, 110, 30), "azalea": (80, 120, 45),
        "maple": (190, 80, 40), "redwood": (55, 95, 45), "willow": (75, 115, 40), "magnolia": (230, 200, 220),
        "eucalyptus": (90, 130, 90), "palm": (70, 140, 40), "baobab": (90, 120, 40), "blackwood": (35, 45, 35),
        "silver_birch": (130, 160, 110), "alpha": (70, 140, 40), "pink": (230, 160, 200), "red": (180, 60, 40),
        "orange": (210, 120, 40), "yellow": (210, 190, 60), "white": (230, 230, 220), "golden": (200, 170, 60),
        "flowering": (150, 160, 120), "enchanted": (120, 100, 180), "brimwood": (170, 70, 30), "kapok": (45, 120, 30)}

def biome_family(b):
    p = b.split(":")[-1]
    for keys, fam in ((("frozen", "snowy", "ice", "glacial", "tundra", "alpine", "polar", "winter", "wintry", "icy"), "snow"),
                      (("desert", "badlands", "mesa", "outback", "joshua", "saguaro", "canyon", "ancient_sands", "red_oasis"), "dry"),
                      (("savanna", "arid", "steppe", "bushland", "shrubland", "brushland", "baobab", "prairie"), "savanna"),
                      (("jungle", "tropic", "rainforest", "bamboo", "amethyst_rainforest"), "jungle"),
                      (("swamp", "bayou", "marsh", "fen", "bog", "mangrove", "wetland"), "swamp"),
                      (("taiga", "spruce", "pine", "boreal", "coniferous", "grove", "redwood", "siberian"), "taiga"),
                      (("cherry", "sakura", "lavender", "blooming", "flower", "magnolia", "wisteria", "poppy"), "floral"),
                      (("mushroom", "mycotoxic"), "mush"), (("ocean", "river", "beach", "shore"), "water")):
        if any(k in p for k in keys): return fam
    return "temperate"

GRASS = {"snow": (150, 175, 150), "dry": (170, 160, 80), "savanna": (165, 165, 70), "jungle": (60, 175, 40), "swamp": (95, 115, 60),
         "taiga": (95, 140, 95), "floral": (115, 175, 75), "mush": (112, 96, 110), "water": (110, 165, 80), "temperate": (100, 160, 60)}
PLANT_KEYS = ("grass", "fern", "flower", "tulip", "poppy", "dandelion", "orchid", "allium", "bluet", "daisy", "cornflower",
              "lily", "rose", "bush", "sapling", "vine", "sugar_cane", "lilac", "peony", "petals", "clover", "sprout", "roots",
              "dead_bush", "wild", "mint", "marigold", "azalea", "dripleaf", "cactus", "bamboo", "kelp", "seagrass", "pad", "mushroom", "barley", "cattail", "reeds", "tassel", "spore")

_cache = {}
UNKNOWN = set()
def block_rgb(name, fam):
    key = (name, fam)
    c = _cache.get(key)
    if c is not None: return c
    p = name.split(":")[-1]
    if "leaves" in p or p.endswith("_leaf") or "foliage" in p:
        c = None
        for k, v in LEAF.items():
            if k in p: c = v; break
        if c is None:
            g = GRASS[fam]; c = (int(g[0] * 0.6), int(g[1] * 0.68), int(g[2] * 0.55))
    elif p in ("grass_block", "short_grass", "tall_grass") or "grass_block" in p:
        c = GRASS[fam]
    elif p.endswith("_log") or p.endswith("_wood") or p.endswith("_stem"):
        c = (95, 75, 50)
    else:
        c = "?"
        for k, v in BASE:
            if k in p:
                c = v; break
        if c == "?":
            if "snow" in p: c = (240, 244, 250)
            elif any(k in p for k in PLANT_KEYS): g = GRASS[fam]; c = (int(g[0] * 0.9), int(g[1] * 0.95), int(g[2] * 0.9))
            else: c = (140, 140, 130); UNKNOWN.add(name)
    _cache[key] = c
    return c

def water_rgb(depth):
    t = min(depth, 40) / 40.0
    return (int(70 - 45 * t), int(120 - 70 * t), int(215 - 90 * t))

# ---------------- world read ----------------
def read_chunks(world, cx0, cz0, cx1, cz1):
    """yields chunk dicts for chunk coords in [cx0,cx1) x [cz0,cz1)"""
    regdir = os.path.join(world, "region")
    for rx in range(cx0 >> 5, ((cx1 - 1) >> 5) + 1):
        for rz in range(cz0 >> 5, ((cz1 - 1) >> 5) + 1):
            fn = os.path.join(regdir, f"r.{rx}.{rz}.mca")
            if not os.path.exists(fn): continue
            data = open(fn, "rb").read()
            if len(data) < 8192: continue
            for i in range(1024):
                off = int.from_bytes(data[i * 4:i * 4 + 3], "big"); cnt = data[i * 4 + 3]
                if off == 0 or cnt == 0: continue
                ccx = rx * 32 + (i & 31); ccz = rz * 32 + (i >> 5)
                if not (cx0 <= ccx < cx1 and cz0 <= ccz < cz1): continue
                o = off * 4096
                ln = struct.unpack_from(">i", data, o)[0]; ct = data[o + 4]
                raw = data[o + 5:o + 4 + ln]
                if ct == 2: raw = zlib.decompress(raw)
                elif ct == 1: raw = gzip.decompress(raw)
                elif ct == 3: pass
                else: raise SystemExit(f"chunk compression {ct} not supported (set region-file-compression=deflate)")
                yield ccx, ccz, nbt(raw)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("world"); ap.add_argument("out")
    ap.add_argument("--label", default=""); ap.add_argument("--cx", type=int, default=0); ap.add_argument("--cz", type=int, default=0)
    ap.add_argument("--size", type=int, default=1024); ap.add_argument("--json", default="")
    ap.add_argument("--hmin", type=int, default=40); ap.add_argument("--hmax", type=int, default=280)
    ap.add_argument("--print-spawn", action="store_true", help="print 'SpawnX SpawnZ' from level.dat and exit")
    ap.add_argument("--arche", default="", help="also write the nearest spawn-archetype spots to this file")
    a = ap.parse_args()
    if a.print_spawn:
        lvl = nbt(gzip.decompress(open(os.path.join(a.world, "level.dat"), "rb").read()))["Data"]
        print(lvl["SpawnX"], lvl["SpawnZ"]); return
    S = a.size; x0 = a.cx - S // 2; z0 = a.cz - S // 2
    H = array("i", [-9999]) * (S * S)        # terrain top (no leaves), y
    RGB = [None] * (S * S)
    WD = array("i", [0]) * (S * S)           # water depth, 0 = land
    blocks = Counter(); biomes = Counter(); status = Counter(); missing_bits = Counter()
    BI = array("H", [65535]) * (S * S); BIDS = {}   # surface biome per column
    nchunks = 0
    for ccx, ccz, ch in read_chunks(a.world, x0 >> 4, z0 >> 4, (x0 + S + 15) >> 4, (z0 + S + 15) >> 4):
        status[ch.get("Status", "?")] += 1
        if ch.get("Status") not in ("minecraft:full", "full"): continue
        nchunks += 1
        secs = {}
        for s in ch.get("sections", []):
            if "block_states" in s: secs[s["Y"]] = s
        if not secs: continue
        miny = min(secs) * 16; height = (max(secs) - min(secs) + 1) * 16
        bits = max(1, math.ceil(math.log2(height + 1)))
        hm = ch.get("Heightmaps", {})
        def hmap(name):
            v = hm.get(name)
            if v is None: missing_bits[name] += 1; return None
            return unpack(v, bits, 256)
        ws = hmap("WORLD_SURFACE"); mb = hmap("MOTION_BLOCKING_NO_LEAVES"); of = hmap("OCEAN_FLOOR")
        if ws is None: continue
        dec = {}
        def section(sy):
            if sy in dec: return dec[sy]
            s = secs.get(sy)
            if s is None: dec[sy] = None; return None
            bs = s["block_states"]; pal = [p["Name"] for p in bs["palette"]]
            idx = None
            if len(pal) > 1:
                bb = max(4, math.ceil(math.log2(len(pal)))); idx = unpack(bs["data"], bb, 4096)
            bi = s.get("biomes", {}); bpal = bi.get("palette", ["?"]); bidx = None
            if len(bpal) > 1:
                bb = math.ceil(math.log2(len(bpal))); bidx = unpack(bi["data"], bb, 64)
            dec[sy] = (pal, idx, bpal, bidx); return dec[sy]
        for lz in range(16):
            pz = ccz * 16 + lz - z0
            if not (0 <= pz < S): continue
            for lx in range(16):
                px = ccx * 16 + lx - x0
                if not (0 <= px < S): continue
                k = lz * 16 + lx
                y = ws[k] - 1 + miny
                sec = section(y >> 4)
                if sec is None: continue
                pal, idx, bpal, bidx = sec
                name = pal[idx[((y & 15) << 8) | (lz << 4) | lx]] if idx else pal[0]
                bname = bpal[bidx[(((y & 15) >> 2) << 4) | ((lz >> 2) << 2) | (lx >> 2)]] if bidx else bpal[0]
                biomes[bname] += 1; blocks[name] += 1
                i = pz * S + px
                bid = BIDS.get(bname)
                if bid is None: bid = BIDS[bname] = len(BIDS)
                BI[i] = bid
                th = (mb[k] - 1 + miny) if mb else y
                H[i] = th
                if "water" in name or name.endswith(("kelp", "kelp_plant", "seagrass", "tall_seagrass")):
                    d = max(1, y - ((of[k] - 1 + miny) if of else y - 1)); WD[i] = d; RGB[i] = water_rgb(d)
                else:
                    RGB[i] = block_rgb(name, biome_family(bname))
    # ---- shade ----
    img = Image.new("RGB", (S, S), (0, 0, 0)); px = img.load()
    hspan = float(a.hmax - a.hmin)
    land = []
    for z in range(S):
        row = z * S
        for x in range(S):
            i = row + x; c = RGB[i]
            if c is None: px[x, z] = (0, 0, 0); continue
            h = H[i]
            hw = H[i - 1] if x > 0 and H[i - 1] > -9999 else h
            hn = H[i - S] if z > 0 and H[i - S] > -9999 else h
            if WD[i]:
                f = 1.0
            else:
                land.append(h)
                # light from north-west: brighter where terrain rises toward NW... standard: slope toward light
                sh = (h - hw) + (h - hn)
                f = 1.0 + max(-0.45, min(0.45, sh * 0.09))
                e = (h - a.hmin) / hspan
                f *= 0.80 + 0.40 * max(0.0, min(1.0, e))
            px[x, z] = (min(255, int(c[0] * f)), min(255, int(c[1] * f)), min(255, int(c[2] * f)))
    # ---- frame: label, scale bar, spawn marker ----
    spawn = None
    try:
        lvl = nbt(gzip.decompress(open(os.path.join(a.world, "level.dat"), "rb").read()))["Data"]
        spawn = (lvl.get("SpawnX"), lvl.get("SpawnZ")); seed = lvl.get("WorldGenSettings", {}).get("seed")
    except Exception as e:
        seed = None; print("level.dat:", e)
    d = ImageDraw.Draw(img)
    if spawn and 0 <= spawn[0] - x0 < S and 0 <= spawn[1] - z0 < S:
        sx, sz = spawn[0] - x0, spawn[1] - z0
        d.ellipse((sx - 7, sz - 7, sx + 7, sz + 7), outline=(255, 40, 40), width=3)
    cx, cz = a.cx - x0, a.cz - z0
    d.line((cx - 10, cz, cx + 10, cz), fill=(255, 255, 255), width=1); d.line((cx, cz - 10, cx, cz + 10), fill=(255, 255, 255), width=1)
    try: font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 22); small = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 15)
    except Exception: font = small = ImageFont.load_default()
    out = Image.new("RGB", (S, S + 40), (24, 24, 28)); out.paste(img, (0, 40)); d = ImageDraw.Draw(out)
    d.text((10, 8), a.label, fill=(240, 240, 240), font=font)
    note = f"x {x0}..{x0 + S - 1}  z {z0}..{z0 + S - 1}  1 px = 1 block  N up"
    d.text((S - 10 - d.textlength(note, font=small), 12), note, fill=(200, 200, 200), font=small)
    d.rectangle((S - 230, S + 40 - 26, S - 230 + 200, S + 40 - 20), fill=(255, 255, 255))
    d.text((S - 230, S + 40 - 46), "200 blocks", fill=(255, 255, 255), font=small)
    out.save(a.out)
    # ---- stats ----
    land.sort(); n = len(land)
    pct = lambda q: land[min(n - 1, int(q * n))] if n else None
    peak_i = max(range(S * S), key=lambda i: H[i] if not WD[i] else -9999)
    tot = sum(1 for c in RGB if c is not None)
    st = {"chunks_full": nchunks, "status": dict(status), "columns": tot, "water_share": round(sum(1 for w in WD if w) / max(1, tot), 3),
          "land_p10_p50_p90_p99": [pct(.1), pct(.5), pct(.9), pct(.99)], "peak": [peak_i % S + x0, H[peak_i], peak_i // S + z0],
          "spawn": spawn, "seed": seed, "biomes": len(biomes),
          "top_biomes": [(b.split(":")[-1], round(c / max(1, tot), 3)) for b, c in biomes.most_common(12)],
          "top_blocks": [(b.split(":")[-1], round(c / max(1, tot), 3)) for b, c in blocks.most_common(10)],
          "unknown_colour": sorted(UNKNOWN)[:20], "missing_heightmaps": dict(missing_bits)}
    print(json.dumps(st))
    if a.json: json.dump(st, open(a.json, "w"), indent=1)
    if a.arche: find_archetypes(a, S, x0, z0, H, WD, BI, BIDS)


ARCH = {
    "seacliff": ("stony_shore", "cliffs", "chalk_cliffs", "white_cliffs", "basalt_cliffs", "granite_cliffs", "yosemite_cliffs"),
    "valley": ("river", "muddy_river", "cold_river", "tropical_river", "warm_river"),
    "woods": ("dark_forest", "old_growth_spruce_taiga", "old_growth_pine_taiga", "old_growth_forest", "old_growth_birch_forest",
              "redwoods", "old_growth_boreal_taiga", "old_growth_golden_boreal_taiga", "old_growth_bayou"),
    "plains": ("plains", "prairie", "grassland", "meadow", "sunflower_plains", "clover_plains", "barley_fields", "flower_fields"),
}

def find_archetypes(a, S, x0, z0, H, WD, BI, BIDS):
    """Nearest spot to the map centre per spawn archetype, inside the mapped (pregenerated) area, from the column data.
    seacliff: land >= 15 above sea with deep-ish water 6-12 blocks away in a cardinal direction (cliff biome as tiebreak);
    valley: river column with >= 20 blocks of relief within 48; woods/plains: nearest column of those biomes.
    Writes lines 'name x z kind [dx dz]' (dx dz = direction from the cliff to the water) to --arche."""
    ids = {k: {i for b, i in BIDS.items() if b.split(":")[-1] in v} for k, v in ARCH.items()}
    ocean = {i for b, i in BIDS.items() if "ocean" in b}   # the water below a sea cliff must be sea, not a lake or river
    cx, cz = S // 2, S // 2
    best = {}
    def consider(key, d2, val):
        if key not in best or d2 < best[key][0]: best[key] = (d2, val)
    for z in range(8, S - 8, 2):
        row = z * S
        for x in range(8, S - 8, 2):
            i = row + x
            h = H[i]
            if h <= -9999: continue
            d2 = (x - cx) ** 2 + (z - cz) ** 2
            b = BI[i]
            if not WD[i]:
                if h >= 78:
                    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                        for r in (6, 9, 12):
                            j = (z + dz * r) * S + (x + dx * r)
                            if 0 <= j < S * S and WD[j] >= 4 and BI[j] in ocean:
                                consider("seacliff", d2 - (40000 if b in ids["seacliff"] else 0), (x, z, dx, dz)); break
                        else: continue
                        break
                if b in ids["woods"]: consider("woods", d2, (x, z, 0, 0))
                if b in ids["plains"]: consider("plains", d2, (x, z, 0, 0))
            if b in ids["valley"]:
                rel = 0
                for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    for r in (16, 32, 48):
                        xx, zz = x + dx * r, z + dz * r
                        if 0 <= xx < S and 0 <= zz < S: rel = max(rel, H[zz * S + xx] - h)
                if rel >= 20: consider("valley", d2, (x, z, 0, 0))
                else: consider("valley_flat", d2, (x, z, 0, 0))
    if "valley" not in best and "valley_flat" in best: best["valley"] = best["valley_flat"]
    kinds = {"seacliff": "cliff", "valley": "aerial", "woods": "ground", "plains": "aerial"}
    with open(a.arche, "w") as f:
        for k in ("seacliff", "valley", "woods", "plains"):
            if k in best:
                x, z, dx, dz = best[k][1]
                f.write(f"{k} {x + x0} {z + z0} {kinds[k]} {dx} {dz}\n")
    print("archetypes:", open(a.arche).read().replace("\n", "; "))

if __name__ == "__main__":
    main()
