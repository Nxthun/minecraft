#!/usr/bin/env python3
"""Prototype-only workaround datapack: Regions Unexplored 0.6.3 placed features that use Lithostitched 1.8.1's
`lithostitched:in_structure` predicate (search_range 4 -> it reads chunks outside the WorldGenRegion through the live
ServerLevel, which deadlocked Chunky pregen on Dec 10). Each such predicate is replaced by a constant false
(not(true)), so `not(in_structure)` becomes always true: the feature still places, it just no longer avoids structures.
Usage: python3 -I domains_fixpack.py <regions-unexplored jar> <out datapack dir>"""
import json, os, sys, zipfile

jar, out = sys.argv[1], sys.argv[2]
FALSE = {"type": "minecraft:not", "predicate": {"type": "minecraft:true"}}

def fix(o):
    n = 0
    if isinstance(o, dict):
        for k, v in list(o.items()):
            if isinstance(v, dict) and v.get("type") == "lithostitched:in_structure":
                o[k] = FALSE; n += 1
            else:
                n += fix(v)
    elif isinstance(o, list):
        for i, v in enumerate(o):
            if isinstance(v, dict) and v.get("type") == "lithostitched:in_structure":
                o[i] = FALSE; n += 1
            else:
                n += fix(v)
    return n

z = zipfile.ZipFile(jar); total = 0
for name in z.namelist():
    if name.startswith("data/") and name.endswith(".json"):
        raw = z.read(name)
        if b"lithostitched:in_structure" not in raw: continue
        o = json.loads(raw); c = fix(o); total += c
        p = os.path.join(out, name); os.makedirs(os.path.dirname(p), exist_ok=True)
        json.dump(o, open(p, "w"), indent=1); print(f"{name}: {c} predicate(s) replaced")
os.makedirs(out, exist_ok=True)
json.dump({"pack": {"pack_format": 48, "description": "Domains prototype: RU in_structure predicates off (deadlock workaround)"}},
          open(os.path.join(out, "pack.mcmeta"), "w"))
print("total", total)
