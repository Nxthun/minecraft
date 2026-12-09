#!/usr/bin/env python3
"""BASELINE ONLY (2026-12-08): places Create GameTest machines, so it needs the pre-swap pack with Create.
Create was removed the same night; the Phase 10 stress test needs a new factory built from the new tech mods.

Build the Phase 9 stress area on the altair test server from Create's own GameTest structures (working machines
with creative motors and crates, belts, arms, a mixer, an elevator, a minecart harvester, a train contraption).
Each structure is placed COPIES times on a stone deck, then its levers are switched on (GameTests flip them in code).
Chunks are force-loaded so the machines keep running. Run on altair with the server up:
    python3 stress_build.py [x0 z0 y]     (default 1200 1200 160)
    python3 stress_build.py --clear [x0 z0 y]"""
import gzip, io, os, struct, sys, time, zipfile

sys.path.insert(0, os.path.expanduser("~/nxile-test"))
import socket
from rcon import PW, pkt, read

MODS = os.path.expanduser("~/nxile-test/server/mods")
JAR = next(os.path.join(MODS, f) for f in sorted(os.listdir(MODS)) if f.startswith("create-1.21.1-"))
G = "gametest/"
PICK = ["items/belt_coaster", "processing/brass_mixing", "items/arm_multi_output", "processing/crushing_wheel_crafting",
        "fluids/steam_engine", "fluids/large_waterwheel", "contraptions/elevator", "contraptions/crop_farming",
        "contraptions/ploughing", "contraptions/train_observer", "items/fan_processing", "processing/wheat_milling",
        "items/brass_tunnel_round_robin", "processing/iron_compacting"]
COPIES, STEP, COLS = 3, 16, 7


def nbt(f, t):
    u = struct.unpack
    if t == 1: return f.read(1)[0]
    if t == 2: return u(">h", f.read(2))[0]
    if t == 3: return u(">i", f.read(4))[0]
    if t == 4: return u(">q", f.read(8))[0]
    if t == 5: return u(">f", f.read(4))[0]
    if t == 6: return u(">d", f.read(8))[0]
    if t == 7: return f.read(u(">i", f.read(4))[0])
    if t == 8: return f.read(u(">H", f.read(2))[0]).decode("utf8", "replace")
    if t == 9:
        et = f.read(1)[0]
        return [nbt(f, et) for _ in range(u(">i", f.read(4))[0])]
    if t == 10:
        d = {}
        while True:
            tt = f.read(1)[0]
            if tt == 0: return d
            k = nbt(f, 8)
            d[k] = nbt(f, tt)
    if t == 11:
        n = u(">i", f.read(4))[0]; return u(">%di" % n, f.read(4 * n))
    if t == 12:
        n = u(">i", f.read(4))[0]; return u(">%dq" % n, f.read(8 * n))
    raise ValueError(t)


def structure(z, name):
    f = io.BytesIO(gzip.decompress(z.read(f"data/create/structure/{G}{name}.nbt")))
    f.read(1); nbt(f, 8)
    d = nbt(f, 10)
    pal = d["palette"]
    levers = []
    for b in d["blocks"]:
        st = pal[b["state"]]
        if st["Name"] == "minecraft:lever":
            props = dict(st.get("Properties", {}), powered="true")
            levers.append((b["pos"], "minecraft:lever[" + ",".join(f"{k}={v}" for k, v in props.items()) + "]"))
    return d["size"], levers


class Rcon:
    def __init__(self):
        self.s = socket.create_connection(("127.0.0.1", 25942), timeout=900)
        pkt(self.s, 1, 3, PW)
        if read(self.s)[0] == -1:
            sys.exit("rcon auth failed")
        self.i = 1

    def __call__(self, cmd):
        self.i += 1
        pkt(self.s, self.i, 2, cmd)
        return read(self.s)[1]


def main():
    args = [a for a in sys.argv[1:] if a != "--clear"]
    clear = "--clear" in sys.argv
    x0, z0, y = (int(a) for a in args) if len(args) == 3 else (1200, 1200, 160)
    rows = -(-len(PICK) * COPIES // COLS)
    x1, z1 = x0 + COLS * STEP + 8, z0 + rows * STEP + 8
    r = Rcon()
    o = "execute in minecraft:overworld run "
    if clear:
        print(r(o + f"forceload remove {x0 - 8} {z0 - 8} {x1} {z1}"))
        for zz in range(z0 - 8, z1, 16):   # fill is capped at 32768 blocks per call: one 16-deep slab at a time
            r(o + f"fill {x0 - 8} {y} {zz} {x1} {y + 14} {min(zz + 15, z1)} minecraft:air")
        r(o + f"kill @e[type=!minecraft:player,x={x0 - 8},y={y - 2},z={z0 - 8},dx={x1 - x0 + 8},dy=20,dz={z1 - z0 + 8}]")
        print("cleared")
        return
    # forceload generates missing chunks on the main thread: 63 new chunks here outlasted the 60 s watchdog and
    # crashed the server. Pre-generate the area with Chunky (worker threads) first.
    log = os.path.expanduser("~/nxile-test/server/logs/latest.log")
    mark = os.path.getsize(log)
    cx, cz, rad = (x0 + x1) // 2, (z0 + z1) // 2, max(x1 - x0, z1 - z0) // 2 + 24
    for c in ("chunky world minecraft:overworld", "chunky shape square", f"chunky center {cx} {cz}",
              f"chunky radius {rad}", "chunky start"):
        r(c)
    t0 = time.time()
    while time.time() - t0 < 1200:
        time.sleep(5)
        with open(log, "rb") as f:
            f.seek(mark)
            if b"Task finished for minecraft:overworld" in f.read():
                break
    print(f"pregen radius {rad} around {cx},{cz}: {time.time() - t0:.0f} s")
    print(r(o + f"forceload add {x0 - 8} {z0 - 8} {x1} {z1}"))
    t0 = time.time()   # forceload queues the chunks (new ones are generated first): wait until every one is loaded
    while True:
        missing = [(cx, cz) for cx in range(x0 - 8, x1 + 1, 16) for cz in range(z0 - 8, z1 + 1, 16)
                   if "passed" not in r(f"execute in minecraft:overworld if loaded {cx} {y} {cz}").lower()]
        if not missing or time.time() - t0 > 900:
            break
        time.sleep(5)
    print(f"chunks loaded after {time.time() - t0:.0f} s" + (f", still missing {len(missing)}" if missing else ""))
    for zz in range(z0 - 8, z1, 16):
        r(o + f"fill {x0 - 8} {y - 1} {zz} {x1} {y - 1} {min(zz + 15, z1)} minecraft:smooth_stone")
        r(o + f"fill {x0 - 8} {y} {zz} {x1} {y + 14} {min(zz + 15, z1)} minecraft:air")
    z = zipfile.ZipFile(JAR)
    placed, on = 0, 0
    for k in range(len(PICK) * COPIES):
        name = PICK[k % len(PICK)]
        size, levers = structure(z, name)
        px, pz = x0 + (k % COLS) * STEP, z0 + (k // COLS) * STEP
        out = r(o + f"place template create:{G}{name} {px} {y} {pz}")
        if "loaded template" not in out.lower():
            print(f"{name} at {px} {pz}: {out[:120]}")
            continue
        placed += 1
        for (lx, ly, lz), state in levers:
            r(o + f"setblock {px + lx} {y + ly} {pz + lz} {state}")
            on += 1
    print(f"placed {placed}/{len(PICK) * COPIES} machines, {on} levers on, area {x0 - 8},{z0 - 8} to {x1},{z1} at y {y}")


if __name__ == "__main__":
    main()
