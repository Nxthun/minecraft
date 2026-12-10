#!/usr/bin/env python3
"""Nether layer generator (Domains P0, worldgen-plan-v1 decision 5): a datapack dimension `nxile:<layer>` whose terrain
and biome layout differ from the Upper Nether (minecraft:the_nether) without a seed mixin.

It copies Incendium's nether noise settings and every density function and noise they reach into `nxile:<layer>/...`
ids. Vanilla seeds each noise from its id (RandomState: random.fromHashOf(noise key)), so renamed noises give new terrain
and a new climate (biome) layout from the same world seed. Shape, biomes and structures stay Incendium's.

Not for the repo or the pack until Incendium's licence is checked: run it on altair into a world's datapacks folder.
Usage: python3 -I nether_layer_gen.py <Incendium jar> <vanilla data jar (server-*-extra.jar)> <layer> <out datapack dir>
"""
import json
import os
import sys
import zipfile

inc_jar, van_jar, layer, out = sys.argv[1:5]
zips = [zipfile.ZipFile(inc_jar), zipfile.ZipFile(van_jar)]   # Incendium first: it overrides vanilla files


def read(kind, rid):
    ns, path = rid.split(":", 1)
    name = f"data/{ns}/worldgen/{kind}/{path}.json"
    for z in zips:
        if name in z.namelist():
            return json.loads(z.read(name))
    return None


def new_id(rid):
    ns, path = rid.split(":", 1)
    return f"nxile:{layer}/{ns}/{path}"


todo, done = [], {}   # (kind, old id) -> renamed json
stats = {"density_function": 0, "noise": 0}


def ref(kind, rid):
    if (kind, rid) not in done:
        done[(kind, rid)] = None
        todo.append((kind, rid))
    return new_id(rid)


def walk(o, parent_type=None):
    if isinstance(o, dict):
        t = o.get("type")
        res = {}
        for k, v in o.items():
            if isinstance(v, str) and ":" in v and k != "type":
                if k == "noise" or (k == "argument" and t in ("minecraft:shift_a", "minecraft:shift_b", "minecraft:shift")):
                    res[k] = ref("noise", v) if read("noise", v) is not None else v
                    continue
                if read("density_function", v) is not None:
                    res[k] = ref("density_function", v)
                    continue
            res[k] = walk(v, t)
        return res
    if isinstance(o, list):
        return [walk(v, parent_type) for v in o]
    return o


settings = read("noise_settings", "minecraft:nether")
if settings.get("legacy_random_source"):
    # legacy mode seeds the base terrain and the temperature/vegetation/shift noises by seed, not by id: renaming would not
    # give new terrain (RandomState.NoiseWiringHelper). Incendium 5.4.4 has it off.
    sys.exit("nether noise settings use legacy_random_source: renamed noises would not change the terrain")
router = settings["noise_router"]
for k, v in list(router.items()):   # router entries are density functions, as ids or inline
    if isinstance(v, str) and read("density_function", v) is not None:
        router[k] = ref("density_function", v)
    else:
        router[k] = walk(v)
settings["surface_rule"] = walk(settings["surface_rule"])

while todo:
    kind, rid = todo.pop()
    src = read(kind, rid)
    if kind == "density_function" and isinstance(src, str):   # a file that is only another function's id
        done[(kind, rid)] = ref("density_function", src) if read("density_function", src) is not None else src
    else:
        done[(kind, rid)] = src if kind == "noise" else walk(src)
    stats[kind] += 1


def write(kind, rid, obj):
    ns, path = rid.split(":", 1)
    p = os.path.join(out, "data", ns, "worldgen", kind, path + ".json") if kind != "dimension" else os.path.join(out, "data", ns, "dimension", path + ".json")
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=1)


for (kind, rid), obj in done.items():
    write(kind, new_id(rid), obj)
write("noise_settings", f"nxile:{layer}", settings)

dim = json.loads(zips[0].read("data/minecraft/dimension/the_nether.json"))
dim["generator"]["settings"] = f"nxile:{layer}"
write("dimension", f"nxile:{layer}", dim)
mc = os.path.join(out, "pack.mcmeta")
if not os.path.exists(mc):
    with open(mc, "w") as f:
        json.dump({"pack": {"pack_format": 48, "description": "Nxile nether layers (P0 prototype, altair only)"}}, f)
print(f"nxile:{layer}: {stats['density_function']} density functions, {stats['noise']} noises renamed; dimension written")
