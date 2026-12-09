#!/usr/bin/env python3
"""Phase 10 stress area (2026-12-09): a factory from the post-Create tech mods, built by rcon on the altair test server.

Inside the area phase9_measure.sh force-loads (1184..1320 x 1184..1304), on a deck at y 160:
  - 24 Mekanism loop cells: crusher (gravel -> sand) at y outputs TOP into a logistical transporter that feeds an
    enrichment chamber (sand -> gravel) at y+2 from below; the chamber outputs TOP into a transporter that runs over
    and down a separate column back into the crusher's bottom. IE creative capacitors (north side) power both.
  - 12 cells of the same shape with crusher (stone -> cobblestone) and energized smelter (cobblestone -> stone).
  - Each cell is seeded with 3 stacks through a hopper into its return column, so transporters always carry items.
  - Idle but ticking networks: Refined Storage 2 (creative controller, cables, disk drives, importers, exporters) and
    PneumaticCraft (creative compressor, pressure tubes, air compressors).
Mekanism side config set by NBT: component_config config0 = energy, config3 = items, sides FRONT LEFT RIGHT BACK TOP
BOTTOM, values are DataType ordinals (INPUT 1, OUTPUT 4); energy sides are INPUT (1).
    python3 stress_build_tech.py            build, then check that the loops run
    python3 stress_build_tech.py --check    only the check
    python3 stress_build_tech.py --clear    remove everything"""
import os, re, socket, sys, time

sys.path.insert(0, os.path.expanduser("~/nxile-test"))
from rcon import PW, pkt, read

X0, Z0, Y = 1200, 1200, 160
COLS, ROWS, DX, DZ = 6, 6, 5, 4          # 36 cells, 5 blocks apart in x, 4 in z
AREA = (X0 - 8, Z0 - 8, X0 + 48, Z0 + ROWS * DZ + 40)   # cells, then the RS/PNC rows south (tubes reach X0 + 40)
TR = "mekanism:basic_logistical_transporter"
CFG = "{component_config:{config0:[I;1,1,1,1,1,1],config3:[I;1,1,1,1,4,1],eject3:1b}}"
O = "execute in minecraft:overworld run "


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


def cells():
    for k in range(COLS * ROWS):
        x, z = X0 + (k % COLS) * DX, Z0 + (k // COLS) * DZ
        kind = "sand" if k < 24 else "stone"
        yield k, x, z, kind


def clear(r):
    x0, z0, x1, z1 = AREA
    for zz in range(z0, z1, 8):      # fill is capped at 32768 blocks per call
        r(O + f"fill {x0} {Y - 4} {zz} {x1} {Y + 8} {min(zz + 7, z1)} minecraft:air")
    r(O + f"kill @e[type=minecraft:item,x={x0},y={Y - 6},z={z0},dx={x1 - x0},dy=20,dz={z1 - z0}]")


def pregen_and_load(r):
    x0, z0, x1, z1 = AREA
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
            data = f.read()
        if b"Task finished for minecraft:overworld" in data or b"No tasks" in data:
            break
    print(f"pregen radius {rad}: {time.time() - t0:.0f} s")
    r(O + f"forceload add {x0} {z0} {x1} {z1}")
    t0 = time.time()
    while time.time() - t0 < 600:
        if all("passed" in r(f"execute in minecraft:overworld if loaded {x} {Y} {z}").lower()
               for x in range(x0, x1 + 1, 16) for z in range(z0, z1 + 1, 16)):
            break
        time.sleep(5)


def build(r):
    x0, z0, x1, z1 = AREA
    clear(r)
    for zz in range(z0, z1, 16):
        r(O + f"fill {x0} {Y - 3} {zz} {x1} {Y - 3} {min(zz + 15, z1)} minecraft:smooth_stone")
    for k, x, z, kind in cells():
        a, b = ("mekanism:crusher", "mekanism:enrichment_chamber") if kind == "sand" else \
               ("mekanism:crusher", "mekanism:energized_smelter")
        for cmd in (f"setblock {x} {Y} {z} {a}", f"setblock {x} {Y + 2} {z} {b}",
                    f"setblock {x} {Y} {z - 1} immersiveengineering:capacitor_creative",
                    f"setblock {x} {Y + 2} {z - 1} immersiveengineering:capacitor_creative",
                    f"setblock {x} {Y + 1} {z} {TR}", f"setblock {x} {Y + 3} {z} {TR}",
                    f"setblock {x + 1} {Y + 3} {z} {TR}", f"fill {x + 2} {Y - 1} {z} {x + 2} {Y + 3} {z} {TR}",
                    f"setblock {x + 1} {Y - 1} {z} {TR}", f"setblock {x} {Y - 1} {z} {TR}",
                    f"data merge block {x} {Y} {z} {CFG}", f"data merge block {x} {Y + 2} {z} {CFG}",
                    f"setblock {x + 2} {Y + 4} {z} minecraft:hopper[facing=down]"):
            r(O + cmd)
        seed = "minecraft:gravel" if kind == "sand" else "minecraft:stone"
        for slot in range(3):
            r(O + f"item replace block {x + 2} {Y + 4} {z} container.{slot} with {seed} 64")
    # RS2: two networks of a creative controller, a cable run, 4 disk drives, 4 importers, 4 exporters
    # PneumaticCraft: creative compressor + 40 pressure tubes + 4 air compressors on the tube
    zr = Z0 + ROWS * DZ + 6
    for n in range(2):
        z = zr + n * 6
        r(O + f"setblock {X0} {Y} {z} refinedstorage:creative_controller")
        r(O + f"fill {X0 + 1} {Y} {z} {X0 + 28} {Y} {z} refinedstorage:cable")
        for i in range(4):
            r(O + f"setblock {X0 + 3 + i * 6} {Y} {z + 1} refinedstorage:disk_drive")
            r(O + f"setblock {X0 + 4 + i * 6} {Y} {z + 1} refinedstorage:importer")
            r(O + f"setblock {X0 + 5 + i * 6} {Y} {z + 1} refinedstorage:exporter")
            r(O + f"setblock {X0 + 4 + i * 6} {Y} {z + 2} minecraft:chest")
    z = zr + 14
    r(O + f"setblock {X0} {Y} {z} pneumaticcraft:creative_compressor")
    r(O + f"fill {X0 + 1} {Y} {z} {X0 + 40} {Y} {z} pneumaticcraft:pressure_tube")
    for i in range(4):
        r(O + f"setblock {X0 + 5 + i * 9} {Y} {z + 1} pneumaticcraft:air_compressor")
    print(f"built {COLS * ROWS} loop cells, 2 RS2 networks, 1 PneumaticCraft network; area {AREA}")


def state(r, x, y, z):
    d = r(O + f"data get block {x} {y} {z}")
    m = re.search(r"progress: (\d+)", d)
    items = sum(int(c) for c in re.findall(r"count: (\d+)", d))
    return (int(m.group(1)) if m else -1), items


def check(r, wait=2):
    """A cell runs if its crusher or second machine changed progress or contents between two reads. A basic machine
    takes 200 ticks per item and a loop settles into a fixed item split, so reads a whole number of 10 s cycles apart
    look the same: the reads are kept well inside one cycle (2 s plus the time to read all cells, a few seconds)."""
    first = {k: (state(r, x, Y, z), state(r, x, Y + 2, z)) for k, x, z, _ in cells()}
    time.sleep(wait)
    run = 0
    for k, x, z, kind in cells():
        now = (state(r, x, Y, z), state(r, x, Y + 2, z))
        if now != first[k]:
            run += 1
        else:
            print(f"cell {k} ({kind}) at {x} {z} did not change: {now}")
    print(f"loops running: {run}/{COLS * ROWS}")
    return run


def main():
    r = Rcon()
    if "--clear" in sys.argv:
        clear(r)
        r(O + "forceload remove {} {} {} {}".format(*AREA))
        print("cleared")
        return
    if "--check" not in sys.argv:
        pregen_and_load(r)
        build(r)
        time.sleep(60)      # hoppers empty into the loops
    check(r)


if __name__ == "__main__":
    main()
