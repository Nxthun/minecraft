#!/usr/bin/env python3
"""World-gen freeze fix (Dec 10): copy every data JSON in the Regions Unexplored jar that uses Lithostitched's
`lithostitched:in_structure` block predicate into the pack's kubejs/data (which overrides mod data), with the type
switched to `nxile:in_structure` (same fields; dev.nxile.worldgen.SafeInStructure reads only chunks the world-gen region
holds, so it cannot block on the server thread). Nothing else in the files changes.

Re-run after updating Regions Unexplored (the overrides pin RU 0.6.3's versions of these files).
Usage: python3 -I ru_instructure_fix.py <regions-unexplored jar> <pack-src/overrides/kubejs/data dir>
"""
import json
import os
import sys
import zipfile

OLD, NEW = "lithostitched:in_structure", "nxile:in_structure"


def swap(o):
    n = 0
    if isinstance(o, dict):
        if o.get("type") == OLD:
            o["type"] = NEW
            n += 1
        for v in o.values():
            n += swap(v)
    elif isinstance(o, list):
        for v in o:
            n += swap(v)
    return n


def main(jar, out):
    total = files = 0
    with zipfile.ZipFile(jar) as z:
        for name in sorted(z.namelist()):
            if not (name.startswith("data/") and name.endswith(".json")):
                continue
            raw = z.read(name)
            if OLD.encode() not in raw:
                continue
            o = json.loads(raw)
            c = swap(o)
            if not c:
                sys.exit(f"{name}: mentions {OLD} outside a predicate type; check it by hand")
            dest = os.path.join(out, name[len("data/"):])
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "w", encoding="utf-8", newline="\n") as f:
                json.dump(o, f, indent=2)
                f.write("\n")
            print(f"{name}: {c} predicate(s)")
            total += c
            files += 1
    print(f"{files} files, {total} predicates switched to {NEW}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
