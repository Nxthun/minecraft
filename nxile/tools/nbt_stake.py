"""Diamonds in a player's saved inventory, saved chess escrow and saved trophies: python3 nbt_stake.py <world> <uuid>"""
import gzip, io, struct, sys
NUM = {1: ">b", 2: ">h", 3: ">i", 4: ">q", 5: ">f", 6: ">d"}
def val(f, t):
    if t in NUM: return struct.unpack(NUM[t], f.read(struct.calcsize(NUM[t])))[0]
    n = lambda: struct.unpack(">i", f.read(4))[0]
    if t == 8: return f.read(struct.unpack(">H", f.read(2))[0]).decode("utf8", "replace")
    if t in (7, 11, 12): c = n(); return f.read(c * {7: 1, 11: 4, 12: 8}[t])
    if t == 9: k = f.read(1)[0]; return [val(f, k) for _ in range(n())]
    d = {}
    while (k := f.read(1)[0]): name = val(f, 8); d[name] = val(f, k)
    return d
def load(p): f = io.BytesIO(gzip.open(p).read()); f.read(1); val(f, 8); return val(f, 10)
count = lambda l: sum(i.get("count", 0) for i in l if i.get("id") == "minecraft:diamond")
w, u = sys.argv[1:3]
p = count(load(f"{w}/playerdata/{u}.dat").get("Inventory", []))
try: d = load(f"{w}/data/nxile_chess.dat")["data"]
except FileNotFoundError: d = {}
print(p, count(d.get("escrow", {}).get(u, [])), count(d.get("trophies", {}).get(u, [])))
