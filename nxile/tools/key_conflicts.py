#!/usr/bin/env python3
"""List key-binding clashes that matter in a client options.txt (Phase 11, 2026-12-09).

Groups key_* lines by (key, modifier) and prints groups where two or more actions can fire in the same situation.
Actions that only work inside a screen (quest editor, storage grids, tooltips, trade screen, inventory GUIs) or only
while riding / wearing something rarely worn together are tagged, so a group of in-world actions shows as a clash.
    python3 key_conflicts.py <options.txt>        exit code 1 if an in-world clash is found"""
import re, sys
from collections import defaultdict

# substrings of action names that only act inside a screen or a narrow context (not while walking around)
SCREEN = ("ftbquests.gui", "refinedstorage.clear_crafting", "refinedstorage.focus_search", "trashslot", "simplytooltips",
          "libtooltips", "legendarytooltips", "jade.show_details", "apotheosis.compare", "apotheosis.link_item",
          "sophisticatedcore.", "backpack_side_gui", "trade_cycling", "mekanism.details", "mekanism.description",
          "relics.research", "starcatcher.expand_tournament", "starcatcher.minigame", "cinematic_respawn", "xaero_open_settings",
          "xaero_minimap_settings")
RIDING = ("immersive_aircraft.", "ec_ad.mount_", "beehemoth", "deeperdarker.boost")
# keys shared on purpose (curated preset, Phase 11): the in-world/riding actions allowed on the key, and why they never
# fight. Any other in-world action added to one of these keys is still reported as a clash.
INTENDED = {
    ("key.keyboard.space", ""): ({"key.jump", "pneumaticcraft.boots.jet_boots", "key.aether.gravitite_jump_ability.desc",
                                  "key.the_bumblezone.beehemoth_up"},
                                 "jump; jet boots / gravitite jump extend it; beehemoth up only while riding"),
    ("key.keyboard.left.shift", ""): ({"key.sneak"}, "sneak; the rest are hold-for-details in tooltips"),
    ("key.keyboard.left.control", ""): ({"key.sprint", "key.mekanism.key_boost", "key.immersive_aircraft.boost"},
                                        "sprint; Mekanism boost is the MekaSuit sprint boost; aircraft boost only in a plane, where sprint does nothing"),
    ("key.keyboard.left.alt", ""): ({"keybindings.spell_engine.bypass_spell_hotbar", "key.irons_spellbooks.spell_bar_modifier",
                                     "key.relics.active_abilities_list", "key.immersive_aircraft.free_look"},
                                    "hold-to-modify for spells (Spell Engine, Iron's); Relics list is a read-only overlay; aircraft free look only in a plane"),
    ("key.keyboard.r", ""): ({"keybinds.combat_roll.roll", "key.immersive_aircraft.dismount"},
                             "combat roll; aircraft dismount only in a plane, where you cannot roll"),
    ("key.keyboard.grave.accent", ""): ({"key.ftbultimine", "key.immersive_aircraft.mouse_control"},
                                        "Ultimine (hold while mining); aircraft mouse control only in a plane"),
    ("key.keyboard.x", "CONTROL"): ({"pneumaticcraft.boots.kick", "key.legendary_monsters.fiery_boots_ability"},
                                    "two boot abilities (PneumaticCraft, Legendary Monsters): one pair of boots at a time"),
    ("key.mouse.middle", ""): ({"key.pickItem", "key.immersiveengineering.railgunZoom"},
                               "pick block; railgun zoom only while holding a railgun"),
    ("key.mouse.left", ""): ({"key.attack", "ec_ad.mount_primary_attack"}, "attack; mount attack only while riding"),
    ("key.mouse.right", ""): ({"key.use", "ec_ad.mount_special_attack"}, "use; mount special attack only while riding"),
}


def context(name):
    if any(s in name for s in SCREEN):
        return "screen"
    if any(s in name for s in RIDING):
        return "riding"
    return "world"


def main(path):
    groups = defaultdict(list)
    for line in open(path, encoding="utf8", errors="replace"):
        m = re.match(r"key_(.+?):(key\.(?:keyboard|mouse)\.[^:\s]+)(?::(\w+))?\s*$", line.strip())
        if not m or m.group(2) == "key.keyboard.unknown":
            continue
        groups[(m.group(2), m.group(3) or "")].append(m.group(1))
    bad = 0
    for (key, mod), names in sorted(groups.items()):
        if len(names) < 2:
            continue
        ctx = defaultdict(list)
        for n in names:
            ctx[context(n)].append(n)
        allowed = INTENDED.get((key, mod), (set(), ""))[0]
        live = set(ctx["world"]) | set(ctx["riding"])
        clash = (len(ctx["world"]) > 1 or bool(ctx["world"] and ctx["riding"])) and not live <= allowed
        tag = "CLASH" if clash else ("ok*  " if (key, mod) in INTENDED else "ok   ")
        bad += clash
        print(f"{tag} {mod + '+' if mod else ''}{key.split('.', 2)[2]}: " +
              "; ".join(f"{c}: {', '.join(v)}" for c, v in ctx.items()))
    for (key, mod), (_, why) in INTENDED.items():
        if len(groups.get((key, mod), [])) > 1:
            print(f"  * {mod + '+' if mod else ''}{key.split('.', 2)[2]}: {why}")
    print(f"{bad} clash(es) in {sum(len(v) for v in groups.values())} bound keys")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
