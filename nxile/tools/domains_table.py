#!/usr/bin/env python3
"""Markdown numbers table for the Domains world-gen prototype. Usage: python3 -I domains_table.py ~/nxile-domains/out"""
import json, os, re, sys

out = sys.argv[1]
SEEDS = {"1": "20261210", "2": "8675309", "3": "4815162342"}

def kv(d, fn):
    t = {}
    p = os.path.join(d, fn)
    if os.path.exists(p):
        for line in open(p):
            for w in line.split():
                if "=" in w:
                    k, _, v = w.partition("="); t[k] = v
            m = re.search(r"Processed: (\d+) chunks", line)
            if m: t["chunks"] = m.group(1)
    return t

print("| World | Seed | First boot s | Pregen s (r512, 4225 ch) | Chunks/s | MSPT avg / max sample | P95 avg / max | Idle MSPT | Region MB | World MB | Log ERROR / WARN | Land y p10/p50/p90/p99 | Water | Peak y | Biomes | Spawn |")
print("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
for v in "AB":
    for n in "123":
        d = os.path.join(out, f"{v}{n}")
        if not os.path.isdir(d):
            print(f"| {v}{n} | {SEEDS[n]} | not run |"); continue
        t = {}; [t.update(kv(d, f)) for f in ("boot.txt", "pregen.txt", "size.txt")]
        idle = ""
        p = os.path.join(d, "pregen.txt")
        if os.path.exists(p):
            m = re.search(r"idle: Average time per tick: ([0-9.]+)ms", open(p).read()); idle = m.group(1) if m else ""
        try: m = json.load(open(os.path.join(d, "map.json")))
        except Exception: m = {}
        ps = t.get("pregen_s", "?"); ch = t.get("chunks", "")
        # Chunky's own "Total time" wins (A1's task started late by hand); MSPT only from samples inside that window
        if os.path.exists(p):
            mt = re.search(r"Total time: (\d+):(\d+):(\d+)", open(p).read())
            if mt and ps.isdigit():
                tot = int(mt.group(1)) * 3600 + int(mt.group(2)) * 60 + int(mt.group(3)); start = int(ps) - tot; ps = str(tot)
                ms, p95 = [], []
                for line in open(os.path.join(d, "mspt.txt")):
                    s = line.split(" ", 1)
                    if not s[0].isdigit() or int(s[0]) < start + 5: continue
                    a = re.search(r"Average time per tick: ([0-9.]+)ms", line); b = re.search(r"P95: ([0-9.]+)ms", line)
                    if a: ms.append(float(a.group(1)))
                    if b: p95.append(float(b.group(1)))
                if ms: t["mspt_avg"] = f"{sum(ms) / len(ms):.1f}"; t["mspt_max_sample"] = f"{max(ms):.1f}"
                if p95: t["p95_avg"] = f"{sum(p95) / len(p95):.1f}"; t["p95_max"] = f"{max(p95):.1f}"
        cps = f"{int(ch) / int(ps):.1f}" if ch and ps.isdigit() and int(ps) else "?"
        mb = lambda k: f"{int(t[k]) / 1e6:.0f}" if k in t else "?"
        print(f"| {v}{n} | {SEEDS[n]} | {t.get('boot_s', '?')} | {ps} | {cps} | {t.get('mspt_avg', '?')} / {t.get('mspt_max_sample', '?')} | "
              f"{t.get('p95_avg', '?')} / {t.get('p95_max', '?')} | {idle} | {mb('region_bytes')} | {mb('world_bytes')} | "
              f"{t.get('errors', '?')} / {t.get('warns', '?')} | {m.get('land_p10_p50_p90_p99', '?')} | {m.get('water_share', '?')} | "
              f"{(m.get('peak') or [None, '?'])[1]} | {m.get('biomes', '?')} | {m.get('spawn', '?')} |")
