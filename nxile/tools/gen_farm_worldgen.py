"""Generate the farm realm's terrain data (nxile:farm_realm) from vanilla 1.21.1's overworld generator.

Copies minecraft:overworld noise settings and its density functions into nxile:farm/*, then makes the land always
inland (continents = constant), so there are hills, valleys with streams and mountains, but never oceans. Biomes are a
short pleasant list (meadow, cherry grove, plains, flower forest, forest, birch forest, dark forest, snowy and stony
peaks). Structures are blocked in code (FarmTerrain + ChunkGeneratorMixin).

Usage: python -I nxile/tools/gen_farm_worldgen.py [--jar <vanilla 1.21.1 client jar>]
Writes into nxile/mod/src/main/resources/data/nxile/.
"""
import argparse
import json
import pathlib
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE.parent / "mod" / "src" / "main" / "resources" / "data" / "nxile"
DEF_JAR = r"C:\claude\megapack\work\cache\mcclient\versions\1.21.1\1.21.1.jar"
SRC = "data/minecraft/worldgen/density_function/overworld/"
CONTINENTS = 0.5   # vanilla: below -0.19 ocean, 0.3+ mid/far inland


def rewrite(node):
    """Point every minecraft:overworld/<x> reference at nxile:farm/<x>."""
    if isinstance(node, str):
        return "nxile:farm/" + node[len("minecraft:overworld/"):] if node.startswith("minecraft:overworld/") else node
    if isinstance(node, list):
        return [rewrite(n) for n in node]
    if isinstance(node, dict):
        return {k: rewrite(v) for k, v in node.items()}
    return node


def rng(a, b):
    return [a, b]


def biome(name, temp, hum, ero):
    return {"biome": name, "parameters": {"temperature": temp, "humidity": hum, "continentalness": rng(-1.0, 1.0),
                                          "erosion": ero, "weirdness": rng(-1.0, 1.0), "depth": 0.0, "offset": 0.0}}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--jar", default=DEF_JAR)
    a = ap.parse_args()
    z = zipfile.ZipFile(a.jar)

    df_out = OUT / "worldgen" / "density_function" / "farm"
    n = 0
    for name in z.namelist():
        if not name.startswith(SRC) or not name.endswith(".json"):
            continue
        rel = name[len(SRC):]
        data = rewrite(json.loads(z.read(name)))
        if rel == "continents.json":
            data = CONTINENTS
        p = df_out / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(data, indent=1) + "\n", encoding="utf-8", newline="\n")
        n += 1

    s = rewrite(json.loads(z.read("data/minecraft/worldgen/noise_settings/overworld.json")))
    s["ore_veins_enabled"] = False   # no giant copper/iron veins in a farm world
    p = OUT / "worldgen" / "noise_settings" / "farm.json"
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(s, indent=1) + "\n", encoding="utf-8", newline="\n")

    low, mid = rng(-1.0, -0.375), rng(-0.375, 1.0)
    biomes = [
        biome("minecraft:jagged_peaks", rng(-1.0, -0.15), rng(-1.0, 1.0), rng(-1.0, -0.6)),
        biome("minecraft:stony_peaks", rng(-0.15, 1.0), rng(-1.0, 1.0), rng(-1.0, -0.6)),
        biome("minecraft:meadow", rng(-1.0, 1.0), rng(-1.0, 1.0), rng(-0.6, -0.375)),
        biome("minecraft:cherry_grove", rng(-1.0, -0.45), rng(-1.0, 1.0), mid),
        biome("minecraft:meadow", rng(-0.45, -0.15), rng(-1.0, 1.0), mid),
        biome("minecraft:plains", rng(-0.15, 0.2), rng(-1.0, 0.0), mid),
        biome("minecraft:flower_forest", rng(-0.15, 0.2), rng(0.0, 1.0), mid),
        biome("minecraft:forest", rng(0.2, 0.55), rng(-1.0, 0.1), mid),
        biome("minecraft:birch_forest", rng(0.2, 0.55), rng(0.1, 1.0), mid),
        biome("minecraft:sunflower_plains", rng(0.55, 1.0), rng(-1.0, 0.0), mid),
        biome("minecraft:dark_forest", rng(0.55, 1.0), rng(0.0, 1.0), mid),
    ]
    dim = {
        "type": "nxile:farm_realm",
        "generator": {
            "type": "minecraft:noise",
            "settings": "nxile:farm",
            "biome_source": {"type": "minecraft:multi_noise", "biomes": biomes},
        },
    }
    (OUT / "dimension" / "farm_realm.json").write_text(json.dumps(dim, indent=2) + "\n", encoding="utf-8", newline="\n")

    dt_path = OUT / "dimension_type" / "farm_realm.json"
    dt = json.loads(dt_path.read_text(encoding="utf-8"))
    dt.update({"min_y": -64, "height": 384, "logical_height": 384})
    dt_path.write_text(json.dumps(dt, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"farm worldgen: {n} density functions, noise settings, dimension with {len(biomes)} biome points")


if __name__ == "__main__":
    main()
