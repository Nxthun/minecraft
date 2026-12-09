"""Phase 20 (locked FIX line 66): Better Combat attributes for weapons its name-based fallback misses, found with
/nxile bcaudit. Writes data/<ns>/weapon_attributes/<item>.json into the nxile mod's resources (a mod's data is a
datapack, so they load in every world). Items that are tools or not swung (drills, a whip that pulls, a thrown
boomerang, an admin kill item) are skipped in WeaponAudit.SKIP instead.
Usage: python -I nxile/tools/bc_weapons.py"""
import json
import os

ROOT = os.path.join(os.path.dirname(__file__), "..", "mod", "src", "main", "resources", "data")
PRESETS = {
    "sword": ["aether:pig_slayer", "twilightforest:stale_bread", "legendary_monsters:chorus_blade",
              "legendary_monsters:void_sword", "legendary_monsters:somber_key", "aquamirae:dreadwake",
              "eternal_starlight:coldsnap", "block_factorys_bosses:undying_tentacle"],
    "claymore": ["eternal_starlight:bonemore", "legendary_monsters:shattered_greatsword"],
    "heavy_axe": ["eternal_starlight:flesh_grinder", "legendary_monsters:sharp_battle_axe"],
    "axe": ["illagerinvasion:platinum_infused_hatchet"] + [f"dungeonsdelight:{m}_cleaver" for m in (
        "flint", "iron", "golden", "diamond", "netherite", "stained", "ironwood", "steeleaf", "knightmetal",
        "fiery", "zanite", "gravitite", "steel")],
    "dagger": ["eternal_starlight:tentacle_spike", "farmers_spell:gospel"],
    "mace": ["ec_ad:lush_mace", "eternal_starlight:candlash", "farmers_spell:cherry_spoon",
             "netherman:manipulator_stick"],
    "trident": ["farmers_spell:iris_fork"],
}
n = 0
for preset, items in PRESETS.items():
    for item in items:
        ns, path = item.split(":")
        d = os.path.join(ROOT, ns, "weapon_attributes")
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, path + ".json"), "w", encoding="utf-8", newline="\n") as f:
            f.write(json.dumps({"parent": "bettercombat:" + preset}, indent=2) + "\n")
        n += 1
print("wrote", n, "weapon attribute files")
