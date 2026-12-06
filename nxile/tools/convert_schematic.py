"""Converts an old MCEdit .schematic (numeric block ids) to a Sponge .schem v2 that the nxile mod pastes.

Block ids go through WorldEdit's legacy.json map ("id:data" -> "minecraft:block[props]"). Block entities and
entities are dropped (placeholder hub). Pure stdlib; reads only NBT data, runs nothing from the download.

Usage: python -I convert_schematic.py <in.schematic> <legacy.json> <out.schem>
"""
import gzip
import io
import json
import struct
import sys

END, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, BARR, STR, LIST, COMP, IARR, LARR = range(13)


def read_tag(f, t):
    if t == BYTE: return struct.unpack(">b", f.read(1))[0]
    if t == SHORT: return struct.unpack(">h", f.read(2))[0]
    if t == INT: return struct.unpack(">i", f.read(4))[0]
    if t == LONG: return struct.unpack(">q", f.read(8))[0]
    if t == FLOAT: return struct.unpack(">f", f.read(4))[0]
    if t == DOUBLE: return struct.unpack(">d", f.read(8))[0]
    if t == BARR:
        n = struct.unpack(">i", f.read(4))[0]
        return f.read(n)
    if t == STR:
        n = struct.unpack(">H", f.read(2))[0]
        return f.read(n).decode("utf-8", "replace")
    if t == LIST:
        et = f.read(1)[0]
        n = struct.unpack(">i", f.read(4))[0]
        return [read_tag(f, et) for _ in range(n)]
    if t == COMP:
        d = {}
        while True:
            ct = f.read(1)[0]
            if ct == END:
                return d
            name = read_tag(f, STR)
            d[name] = read_tag(f, ct)
    if t == IARR:
        n = struct.unpack(">i", f.read(4))[0]
        return list(struct.unpack(f">{n}i", f.read(4 * n)))
    if t == LARR:
        n = struct.unpack(">i", f.read(4))[0]
        return list(struct.unpack(f">{n}q", f.read(8 * n)))
    raise ValueError(t)


def w_name(out, t, name):
    out.write(bytes([t]))
    b = name.encode()
    out.write(struct.pack(">H", len(b)) + b)


def varint(v):
    b = bytearray()
    while True:
        if v & ~0x7F == 0:
            b.append(v)
            return bytes(b)
        b.append((v & 0x7F) | 0x80)
        v >>= 7


RENAMES = {"minecraft:grass": "minecraft:short_grass", "minecraft:wall_sign": "minecraft:oak_wall_sign",
           "minecraft:sign": "minecraft:oak_sign", "minecraft:grass_path": "minecraft:dirt_path"}


def modernize(st):
    """Fixes the few names and properties WorldEdit's legacy map still gives in pre-1.16/1.20 form."""
    name, _, props = st.partition("[")
    props = props.rstrip("]")
    name = RENAMES.get(name, name)
    kv = dict(p.split("=", 1) for p in props.split(",")) if props else {}
    if name.endswith("_wall") and kv:
        for side in ("north", "south", "east", "west"):
            if kv.get(side) in ("true", "false"):
                kv[side] = "low" if kv[side] == "true" else "none"
    if name == "minecraft:cauldron" and "level" in kv:
        lvl = kv.pop("level")
        if lvl != "0":
            name, kv = "minecraft:water_cauldron", {"level": lvl}
    return name + ("[" + ",".join(f"{k}={v}" for k, v in kv.items()) + "]" if kv else "")


def main():
    src, legacy, dst = sys.argv[1:4]
    m = json.load(open(legacy, encoding="utf-8"))["blocks"]
    f = io.BytesIO(gzip.open(src).read())
    assert f.read(1)[0] == COMP
    read_tag(f, STR)
    root = read_tag(f, COMP)
    W, H, L = root["Width"] & 0xFFFF, root["Height"] & 0xFFFF, root["Length"] & 0xFFFF
    blocks, data = root["Blocks"], root["Data"]
    add = root.get("AddBlocks")
    print(f"legacy schematic {W}x{H}x{L}, materials {root.get('Materials')}, tile entities {len(root.get('TileEntities', []))}")
    palette = {"minecraft:air": 0}
    out_idx = bytearray()
    missing = {}
    solid = 0
    cache = {}
    for i in range(W * H * L):
        bid = blocks[i]
        if add:
            nib = add[i >> 1]
            bid |= ((nib & 0x0F) if i % 2 == 0 else (nib >> 4)) << 8   # WorldEdit: low nibble for even indexes
        dv = data[i] & 0x0F
        key = (bid, dv)
        st = cache.get(key)
        if st is None:
            st = m.get(f"{bid}:{dv}") or m.get(f"{bid}:0")
            if st is None:
                missing[key] = missing.get(key, 0) + 1
                st = "minecraft:air"
            st = modernize(st)
            cache[key] = st
        if st != "minecraft:air":
            solid += 1
        p = palette.get(st)
        if p is None:
            p = palette[st] = len(palette)
        out_idx += varint(p)
    # Sponge index order is the same as MCEdit: (y * Length + z) * Width + x
    buf = io.BytesIO()
    w_name(buf, COMP, "Schematic")
    for name, v in (("Width", W), ("Height", H), ("Length", L)):
        w_name(buf, SHORT, name); buf.write(struct.pack(">h", v if v < 32768 else v - 65536))
    w_name(buf, INT, "Version"); buf.write(struct.pack(">i", 2))
    w_name(buf, INT, "DataVersion"); buf.write(struct.pack(">i", 3955))
    w_name(buf, INT, "PaletteMax"); buf.write(struct.pack(">i", len(palette)))
    w_name(buf, COMP, "Palette")
    for st, p in palette.items():
        w_name(buf, INT, st); buf.write(struct.pack(">i", p))
    buf.write(bytes([END]))
    w_name(buf, BARR, "BlockData"); buf.write(struct.pack(">i", len(out_idx)) + out_idx)
    buf.write(bytes([END]))
    with gzip.open(dst, "wb") as g:
        g.write(buf.getvalue())
    print(f"wrote {dst}: palette {len(palette)}, non-air blocks {solid}, unmapped {sum(missing.values())} {sorted(missing)[:20]}")


if __name__ == "__main__":
    main()
