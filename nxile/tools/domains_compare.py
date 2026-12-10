#!/usr/bin/env python3
"""Comparison sheet per seed: A map left, B map right, then the client shots in A|B pairs, with the pregen numbers.
Usage: python3 -I domains_compare.py <out dir (~/nxile-domains/out)> <seed index 1..3> <seed> <sheet.png>"""
import json, os, re, sys
from PIL import Image, ImageDraw, ImageFont

out, n, seed, dest = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
try:
    F = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 26)
    f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 17)
except Exception:
    F = f = ImageFont.load_default()
NAMES = {"A": "A  Tectonic + Terralith + RU (current pack)", "B": "B  ReTerraForged 0.0.37 + Terralith + RU (no Tectonic)"}
SHOTS = [("spawn-aerial", "world spawn, aerial (45 deg down, looking east)"), ("spawn-ground", "world spawn, ground level (looking north)"),
         ("seacliff", "sea cliff: nearest land >= y78 with ocean 6-12 blocks off (seen from the sea)"),
         ("valley", "river valley: nearest river with >= 20 blocks of relief within 48"),
         ("woods", "deep woods: nearest dark / old-growth forest (ground level)"), ("plains", "open plains: nearest plains / prairie / meadow"),
         ("origin-aerial", "x 0 z 0, aerial (same coordinates in A and B)")]
# archetype spots are searched only inside the mapped (pregenerated) 1024 x 1024 area around spawn

def info(v):
    d = os.path.join(out, f"{v}{n}"); t = {}
    for fn in ("pregen.txt", "size.txt", "boot.txt"):
        p = os.path.join(d, fn)
        if os.path.exists(p):
            for line in open(p):
                for w in line.split():
                    if "=" in w: k, _, val = w.partition("="); t[k] = val
    try: t["map"] = json.load(open(os.path.join(d, "map.json")))
    except Exception: pass
    # same rule as domains_table.py: Chunky's own Total time, MSPT only from samples inside that window
    p = os.path.join(d, "pregen.txt")
    if os.path.exists(p) and t.get("pregen_s", "").isdigit():
        mt = re.search(r"Total time: (\d+):(\d+):(\d+)", open(p).read())
        if mt:
            tot = int(mt.group(1)) * 3600 + int(mt.group(2)) * 60 + int(mt.group(3)); start = int(t["pregen_s"]) - tot
            t["pregen_s"] = str(tot); ms = []
            for line in open(os.path.join(d, "mspt.txt")):
                s = line.split(" ", 1); a = re.search(r"Average time per tick: ([0-9.]+)ms", line)
                if s[0].isdigit() and int(s[0]) >= start + 5 and a: ms.append(float(a.group(1)))
            if ms: t["mspt_avg"] = f"{sum(ms) / len(ms):.1f}"; t["mspt_max_sample"] = f"{max(ms):.1f}"
    loc = {}
    p = os.path.join(d, "shots.txt")
    if os.path.exists(p):
        for line in open(p):
            s = line.split()
            if len(s) >= 4: loc[s[0]] = f"{s[1]} {s[2]} {s[3]}"
    t["loc"] = loc
    return d, t

W = 1024; GAP = 16
dA, tA = info("A"); dB, tB = info("B")
rows = []
for key, title in SHOTS:
    a = os.path.join(dA, f"shot-{key}.png"); b = os.path.join(dB, f"shot-{key}.png")
    if os.path.exists(a) or os.path.exists(b): rows.append((key, title, a, b))
SH = 576  # 1280x720 shots scaled to 1024 wide
H = 70 + 1064 + 90 + len(rows) * (SH + 40) + 20
img = Image.new("RGB", (2 * W + GAP, H), (18, 18, 22)); d = ImageDraw.Draw(img)
d.text((10, 10), f"Seed {n}: {seed}   A left, B right   (maps: 1024 x 1024 blocks centred on each world spawn, same scale)", fill=(240, 240, 240), font=F)
for col, (v, dd, t) in enumerate((("A", dA, tA), ("B", dB, tB))):
    x = col * (W + GAP)
    d.text((x + 6, 44), NAMES[v], fill=(255, 210, 120), font=f)
    p = os.path.join(dd, "map.png")
    if os.path.exists(p): img.paste(Image.open(p).convert("RGB").resize((W, 1064)), (x, 70))
    else: d.text((x + 20, 400), "no map (run failed)", fill=(255, 90, 90), font=F)
    m = t.get("map", {})
    lines = [f"pregen r512: {t.get('pregen_s', '?')} s, mspt avg {t.get('mspt_avg', '?')} (max sample {t.get('mspt_max_sample', '?')}), first boot {t.get('boot_s', '?')} s",
             f"region {int(t.get('region_bytes', 0)) / 1e6:.0f} MB, log errors {t.get('errors', '?')} warns {t.get('warns', '?')}; land y p10/p50/p90/p99 {m.get('land_p10_p50_p90_p99')}; water {m.get('water_share')}",
             f"peak {m.get('peak')}  spawn {m.get('spawn')}  biomes in area {m.get('biomes')}"]
    for i, s in enumerate(lines): d.text((x + 6, 70 + 1064 + 6 + i * 24), s, fill=(220, 220, 220), font=f)
y = 70 + 1064 + 90
for key, title, a, b in rows:
    d.text((10, y + 8), title, fill=(240, 240, 240), font=f)
    for col, (p, t) in enumerate(((a, tA), (b, tB))):
        x = col * (W + GAP)
        if os.path.exists(p): img.paste(Image.open(p).convert("RGB").resize((W, SH)), (x, y + 36))
        else: d.text((x + 20, y + 200), "none inside the 1024 x 1024 area around spawn (or no shot)", fill=(255, 90, 90), font=f)
        l = t["loc"].get(key)
        if l: d.text((x + W - 260, y + 8), f"at x y z {l}", fill=(170, 170, 170), font=f)
    y += SH + 40
img.save(dest)
print(dest, img.size)
