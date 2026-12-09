"""Phase 19 (locked line 69): halve RPG Series gear rolls in structure chests (Lootr gives every player a roll),
including the fallback that covers chest tables without their own entry. Leave alone: entity drops (bosses), boss
reward chests and vaults (earned by a fight, and vaults already roll per player), so the best gear comes from
bosses and rifts.
Usage: python -I rpg_loot_tune.py <mod-generated loot_equipment_v2.json> <out file>"""
import json
import sys

FACTOR = 0.5
KEEP = ("boss", "vault", "trial_chambers/reward", "dungeon_reward", "gauntlet", "obsidilith", "dragon_trial",
        "undead_arena", "nether_trial_treasure", "chest_reward", "general_treasure")


def structure_chest(key):
    """Every table that is not an entity drop, a gameplay table or a boss/vault reward."""
    return not any(w in key for w in ("entities/", "gameplay/", "archaeology/") + KEEP)


def halve(e):
    e["rolls"] = round(e.get("rolls", 1.0) * FACTOR, 3)
    e["bonus_rolls"] = round(e.get("bonus_rolls", 0.0) * FACTOR, 3)


d = json.load(open(sys.argv[1], encoding="utf-8"))
halved, kept = 0, []
for key, e in list(d["injectors"].items()) + list(d.get("regex_injectors", {}).items()):
    if structure_chest(key):
        halve(e)
        halved += 1
    elif "entities/" not in key:
        kept.append(key)
d["fallback"]["rolls_multiplier"] = round(d["fallback"]["rolls_multiplier"] * FACTOR, 3)
open(sys.argv[2], "w", encoding="utf-8", newline="\n").write(json.dumps(d, indent=2) + "\n")
print("halved", halved, "chest injectors and the fallback; kept", len(kept), "boss/vault chests:")
print("\n".join("  " + k for k in kept))
