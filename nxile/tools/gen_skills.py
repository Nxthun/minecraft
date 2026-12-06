"""Writes the Hunter skill tree (Pufferfish's Skills, config v3) into pack-src/overrides/config/puffish_skills.

Points come only from the nxile mod (1 per Hunter level, 59 at level 60), so experience.json is left out.
4 branches x 8 nodes; branch cost 17, all four 68 > 59, so a full build has to choose. Values are first-pass.
"""
import json
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "pack-src" / "overrides" / "config" / "puffish_skills"
COSTS = [1, 1, 1, 2, 2, 2, 3, 5]


def attr(a, v, op="addition"):
    return {"type": "puffish_skills:attribute", "data": {"attribute": a, "value": v, "operation": op}}


# (branch id, title, icon item, direction (dx, dy), nodes: (title, description, icon, [rewards]))
BRANCHES = [
    ("blade", "Blade", "minecraft:iron_sword", (0, -1), [
        ("Whetstone", "+1 attack damage", "minecraft:flint", [attr("minecraft:generic.attack_damage", 1)]),
        ("Keen Edge", "+3% crit chance", "minecraft:iron_sword", [attr("apothic_attributes:crit_chance", 0.03)]),
        ("Footwork", "+4% attack speed", "minecraft:feather", [attr("minecraft:generic.attack_speed", 0.04, "multiply_base")]),
        ("Heavy Hand", "+2 attack damage", "minecraft:iron_axe", [attr("minecraft:generic.attack_damage", 2)]),
        ("Bloodletter", "+2% life steal", "minecraft:redstone", [attr("apothic_attributes:life_steal", 0.02)]),
        ("Brutal Strike", "+15% crit damage", "minecraft:diamond_sword", [attr("apothic_attributes:crit_damage", 0.15)]),
        ("Reach", "+0.5 attack reach", "minecraft:trident", [attr("minecraft:player.entity_interaction_range", 0.5)]),
        ("Executioner", "+8% attack damage", "minecraft:netherite_sword", [attr("minecraft:generic.attack_damage", 0.08, "multiply_total")]),
    ]),
    ("arcane", "Arcane", "minecraft:enchanted_book", (1, 0), [
        ("Attunement", "+25 max mana", "minecraft:lapis_lazuli", [attr("irons_spellbooks:max_mana", 25)]),
        ("Focus", "+4% spell power", "minecraft:amethyst_shard", [attr("irons_spellbooks:spell_power", 0.04, "multiply_base")]),
        ("Flow", "+8% mana regen", "minecraft:glow_berries", [attr("irons_spellbooks:mana_regen", 0.08, "multiply_base")]),
        ("Deep Well", "+50 max mana", "minecraft:experience_bottle", [attr("irons_spellbooks:max_mana", 50)]),
        ("Quickening", "+5% cooldown reduction", "minecraft:clock", [attr("irons_spellbooks:cooldown_reduction", 0.05, "multiply_base")]),
        ("Ward", "+5% spell resist", "minecraft:shield", [attr("irons_spellbooks:spell_resist", 0.05, "multiply_base")]),
        ("Overchannel", "+6% spell power", "minecraft:blaze_powder", [attr("irons_spellbooks:spell_power", 0.06, "multiply_base")]),
        ("Archmage", "+10% spell power, +50 max mana", "minecraft:nether_star",
         [attr("irons_spellbooks:spell_power", 0.10, "multiply_base"), attr("irons_spellbooks:max_mana", 50)]),
    ]),
    ("survival", "Survival", "minecraft:shield", (0, 1), [
        ("Tough Skin", "+2 max health", "minecraft:apple", [attr("minecraft:generic.max_health", 2)]),
        ("Plated", "+1 armor", "minecraft:iron_chestplate", [attr("minecraft:generic.armor", 1)]),
        ("Second Wind", "+4 max health", "minecraft:golden_apple", [attr("minecraft:generic.max_health", 4)]),
        ("Steady", "+10% knockback resistance", "minecraft:anvil", [attr("minecraft:generic.knockback_resistance", 0.1)]),
        ("Hardened", "+2 armor toughness", "minecraft:diamond_chestplate", [attr("minecraft:generic.armor_toughness", 2)]),
        ("Fleet", "+4% movement speed", "minecraft:sugar", [attr("minecraft:generic.movement_speed", 0.04, "multiply_base")]),
        ("Bulwark", "+2 armor, +4 max health", "minecraft:netherite_chestplate",
         [attr("minecraft:generic.armor", 2), attr("minecraft:generic.max_health", 4)]),
        ("Unbroken", "+10% max health", "minecraft:totem_of_undying", [attr("minecraft:generic.max_health", 0.10, "multiply_total")]),
    ]),
    ("fortune", "Fortune", "minecraft:gold_ingot", (-1, 0), [
        ("Prospector", "+10% mining speed", "minecraft:iron_pickaxe", [attr("apothic_attributes:mining_speed", 0.10, "multiply_base")]),
        ("Lucky", "+1 luck", "minecraft:rabbit_foot", [attr("minecraft:generic.luck", 1)]),
        ("Wanderer", "+3% movement speed", "minecraft:leather_boots", [attr("minecraft:generic.movement_speed", 0.03, "multiply_base")]),
        ("Scholar", "+10% experience gained", "minecraft:experience_bottle", [attr("apothic_attributes:experience_gained", 0.10, "multiply_base")]),
        ("Long Arm", "+1 block reach", "minecraft:stick", [attr("minecraft:player.block_interaction_range", 1)]),
        ("Fortune's Favour", "+2 luck", "minecraft:emerald", [attr("minecraft:generic.luck", 2)]),
        ("Deep Delver", "+20% mining speed", "minecraft:diamond_pickaxe", [attr("apothic_attributes:mining_speed", 0.20, "multiply_base")]),
        ("Treasure Hunter", "+3 luck, +10% experience", "minecraft:heart_of_the_sea",
         [attr("minecraft:generic.luck", 3), attr("apothic_attributes:experience_gained", 0.10, "multiply_base")]),
    ]),
]


def item_icon(i):
    return {"type": "item", "data": {"item": i}}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    cat = OUT / "categories" / "hunter"
    cat.mkdir(parents=True, exist_ok=True)
    defs = {"origin": {"title": "Hunter's Oath", "description": "The start of every path. Free.",
                       "icon": item_icon("minecraft:compass"), "frame": {"type": "advancement", "data": {"frame": "goal"}},
                       "cost": 0, "rewards": []}}
    skills = {"origin": {"x": 0, "y": 0, "definition": "origin", "root": True}}
    conns = []
    step = 32
    for bid, _title, _icon, (dx, dy), nodes in BRANCHES:
        prev = "origin"
        for i, (t, desc, icon, rewards) in enumerate(nodes):
            did = f"{bid}_{i + 1}"
            frame = "challenge" if i == 7 else ("goal" if i in (3, 6) else "task")
            defs[did] = {"title": t, "description": desc + f"\nCost: {COSTS[i]}", "icon": item_icon(icon),
                         "frame": {"type": "advancement", "data": {"frame": frame}}, "cost": COSTS[i], "rewards": rewards}
            # a straight spoke with a small zig-zag so it reads as a path, not a ruler
            off = (8 if i % 2 else -8)
            x = dx * step * (i + 1) + (off if dx == 0 else 0)
            y = dy * step * (i + 1) + (off if dy == 0 else 0)
            skills[did] = {"x": x, "y": y, "definition": did}
            conns.append([prev, did])
            prev = did
    category = {"title": "Hunter", "description": "Spend the points you earn from Hunter levels.",
                "extra_description": "One point per level. Four paths; you can't finish them all.",
                "icon": item_icon("minecraft:crossbow"),
                "background": "minecraft:textures/block/deepslate_tiles.png",
                "unlocked_by_default": True, "starting_points": 0, "exclusive_root": False}
    w = lambda p, o: p.write_text(json.dumps(o, indent=2) + "\n", encoding="utf-8", newline="\n")
    w(OUT / "config.json", {"version": 3, "show_warnings": True, "categories": ["hunter"]})
    w(cat / "category.json", category)
    w(cat / "definitions.json", defs)
    w(cat / "skills.json", skills)
    w(cat / "connections.json", conns)
    print("skills:", len(skills), "connections:", len(conns))


if __name__ == "__main__":
    main()
