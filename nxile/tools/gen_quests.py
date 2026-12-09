"""Writes the FTB Quests starter chapter into pack-src/overrides/config/ftbquests/quests.

Rewards call the nxile mod: /nxile pay <player> <spurs> (from the treasury, scaled by its payout factor) and
/nxile xp <player> <amount> (Hunter XP). Ids are fixed (hash of the key) so re-running keeps player progress.
"""
import hashlib
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "pack-src" / "overrides" / "config" / "ftbquests" / "quests"


def qid(key):
    return hashlib.sha1(("nxile:" + key).encode()).hexdigest()[:16].upper()


def s(v):
    return '"' + v.replace("\\", "\\\\").replace('"', '\\"') + '"'


def item(i, n=1):
    return f'{{ id: {s(i)}, count: 1 }}', n


# key, title, subtitle, description lines, x, y, deps, task, (spurs, xp), icon
QUESTS = [
    ("welcome", "Welcome, Hunter", "Read me first",
     ["Nxile is a hunter RPG. You earn &6Hunter XP&r by hunting monsters, and a little from mining, farming and exploring.",
      "Every level gives one &bskill point&r. Open the skill tree with &eK&r.",
      "Coins are the money here. They only come from the server treasury: quests, bounties and your daily claim."],
     0, 0, [], ("checkmark", None), (128, 50), "minecraft:compass"),
    ("daily", "The Daily Claim", "Type /nxile daily",
     ["Once a day (resets at midnight Eastern) type &e/nxile daily&r for coins.",
      "Your streak never resets; missed days just pause it."],
     2, -1, ["welcome"], ("checkmark", None), (0, 25), "minecraft:clock"),
    ("profile", "Know Yourself", "Type /nxile profile",
     ["&e/nxile profile&r shows your Hunter level, rank, XP and rested bonus.",
      "Ranks go E, D, C, B, A, S: every ten levels."],
     2, 1, ["welcome"], ("checkmark", None), (0, 25), "minecraft:name_tag"),
    ("tools", "Stone Age", "Craft a stone pickaxe",
     ["Every hunt starts with tools."],
     4, 0, ["welcome"], ("item", "minecraft:stone_pickaxe"), (32, 40), "minecraft:stone_pickaxe"),
    ("first_hunt", "First Blood", "Hunt 5 zombies",
     ["Combat is where Hunter XP really comes from.", "Only kills you make yourself count.", "Reward: the &bHunter's Blade&r, a weapon that evolves as you hunt."],
     6, -1, ["tools"], ("kill", "minecraft:zombie", 5), (64, 100), "minecraft:iron_sword"),
    ("iron", "Iron Will", "Smelt 8 iron ingots",
     ["Iron gear is &aRank D&r. Every ranked item shows its rank in the tooltip."],
     6, 1, ["tools"], ("item", "minecraft:iron_ingot", 8), (64, 60), "minecraft:iron_ingot"),
    ("skills", "Choose a Path", "Spend a skill point",
     ["Open the skill tree (&eK&r) and spend your first point.",
      "Four paths: Blade, Arcane, Survival, Fortune. You can't finish all four, so choose."],
     8, 0, ["first_hunt", "iron"], ("checkmark", None), (64, 50), "minecraft:crossbow"),
    ("night", "Night Shift", "Hunt 10 skeletons",
     ["Skeletons hit harder than they look. Bring a shield."],
     10, -1, ["skills"], ("kill", "minecraft:skeleton", 10), (128, 200), "minecraft:bow"),
    ("diamond", "Rank C", "Find a diamond",
     ["Diamond gear is &bRank C&r."],
     10, 1, ["skills"], ("item", "minecraft:diamond", 1), (256, 150), "minecraft:diamond"),
]

# Tech chapter (owner 2026-12-08: Create and AE2 removed; beginner -> expert ladder).
# Column 0-4 Immersive Engineering + Pipez + Tom's Storage, 6-8 Oritech + Refined Storage 2, 10-12 Mekanism, 14 PneumaticCraft.
TECH = [
    ("t_hammer", "The Engineer's Hammer", "Craft an Engineer's Hammer",
     ["Tech in Nxile starts with &6Immersive Engineering&r: big machines you build block by block and hit with the hammer.",
      "Open the &eEngineer's Manual&r for every structure's layout."],
     0, 0, [], ("item", "immersiveengineering:hammer"), (32, 40), "immersiveengineering:hammer"),
    ("t_coke", "Black Gold", "Make 8 Coal Coke",
     ["Build a &eCoke Oven&r (3x3x3 of coke bricks, hit the middle with the hammer) and bake coal into coke.",
      "Coke feeds the blast furnace that makes steel."],
     2, -1, ["t_hammer"], ("item", "immersiveengineering:coal_coke", 8), (48, 50), "immersiveengineering:coal_coke"),
    ("t_steel", "Forged in Fire", "Make a Steel Ingot",
     ["The &eBlast Furnace&r turns iron into steel with coke as fuel. Steel unlocks every later machine."],
     4, -1, ["t_coke"], ("item", "immersiveengineering:ingot_steel"), (64, 80), "immersiveengineering:ingot_steel"),
    ("t_power", "Spin It Up", "Craft a Kinetic Dynamo",
     ["A &eWater Wheel&r or &eWindmill&r on a &eKinetic Dynamo&r makes your first power.",
      "Run it through &eLV wire&r into a capacitor."],
     2, 1, ["t_hammer"], ("item", "immersiveengineering:dynamo"), (48, 50), "immersiveengineering:dynamo"),
    ("t_pipes", "Moving Things", "Craft 8 Item Pipes",
     ["&6Pipez&r pipes move items, fluids and power. Shift-click a side with the wrench to choose what goes in and out."],
     4, 1, ["t_power"], ("item", "pipez:item_pipe", 8), (32, 40), "pipez:item_pipe"),
    ("t_toms", "A Place for Everything", "Craft a Storage Terminal",
     ["&6Tom's Simple Storage&r links your chests to one terminal. Cheap and good until Refined Storage."],
     4, 3, ["t_pipes"], ("item", "toms_storage:storage_terminal"), (32, 40), "toms_storage:storage_terminal"),
    ("t_ori_core", "Machine Age", "Craft a Primitive Machine Core",
     ["&6Oritech&r machines are animated multiblocks: each needs machine cores around it.",
      "Start with a &ePulverizer&r and a &eBasic Generator&r."],
     6, 0, ["t_steel", "t_pipes"], ("item", "oritech:machine_core_1"), (96, 100), "oritech:machine_core_1"),
    ("t_ori_pulv", "Double Your Ore", "Craft a Pulverizer",
     ["Ore in, two dusts out. Smelt the dust for twice the ingots."],
     8, -1, ["t_ori_core"], ("item", "oritech:pulverizer_block"), (96, 80), "oritech:pulverizer_block"),
    ("t_rs", "Refined Storage", "Craft a Controller",
     ["&6Refined Storage 2&r keeps every item on disks, searchable from one grid. Add a &eDisk Drive&r and a disk next.",
      "The controller needs power: wire it to your generators."],
     8, 1, ["t_ori_core", "t_toms"], ("item", "refinedstorage:controller"), (128, 120), "refinedstorage:controller"),
    ("t_rs_grid", "Everything at Hand", "Craft a Crafting Grid",
     ["Craft straight from your network."],
     8, 3, ["t_rs"], ("item", "refinedstorage:crafting_grid"), (96, 80), "refinedstorage:crafting_grid"),
    ("t_mek_infuser", "Enter Mekanism", "Craft a Metallurgic Infuser",
     ["&6Mekanism&r is the late game: ore tripling, gases, digital storage and much more.",
      "The &eMetallurgic Infuser&r makes the alloys every Mekanism machine needs."],
     10, 0, ["t_ori_pulv", "t_rs"], ("item", "mekanism:metallurgic_infuser"), (192, 150), "mekanism:metallurgic_infuser"),
    ("t_mek_osmium", "Osmium", "Smelt 16 Osmium Ingots",
     ["Osmium is Mekanism's core metal. It spawns as ore underground."],
     12, -1, ["t_mek_infuser"], ("item", "mekanism:ingot_osmium", 16), (128, 100), "mekanism:ingot_osmium"),
    ("t_mek_enrich", "Ore Doubling, Mekanism Style", "Craft an Enrichment Chamber",
     ["The first step of Mekanism's ore line. Later steps take ore to three, four and five ingots."],
     12, 1, ["t_mek_infuser"], ("item", "mekanism:enrichment_chamber"), (192, 150), "mekanism:enrichment_chamber"),
    ("t_qio", "Quantum Storage", "Craft a QIO Drive Array",
     ["&eQIO&r is wireless digital storage for your whole base. It is the end game of storage in Nxile."],
     12, 3, ["t_mek_enrich", "t_rs_grid"], ("item", "mekanism:qio_drive_array"), (384, 300), "mekanism:qio_drive_array"),
    ("t_pnc", "Under Pressure", "Craft an Air Compressor",
     ["&6PneumaticCraft&r is the expert sandbox: pressure, drones you program, and assembly lines.",
      "Burn fuel in the compressor and pipe the air with pressure tubes."],
     14, 0, ["t_mek_osmium"], ("item", "pneumaticcraft:air_compressor"), (192, 150), "pneumaticcraft:air_compressor"),
    ("t_pnc_iron", "Compressed Iron", "Make 8 Compressed Iron",
     ["Drop iron ingots next to an explosion (or use a pressure chamber) to compress them."],
     14, -2, ["t_pnc"], ("item", "pneumaticcraft:ingot_iron_compressed", 8), (128, 100), "pneumaticcraft:ingot_iron_compressed"),
    ("t_drone", "Your Own Drone", "Craft a Drone",
     ["Drones dig, farm and carry for you, following the program you write in the Programmer."],
     16, 0, ["t_pnc", "t_pnc_iron"], ("item", "pneumaticcraft:drone"), (512, 400), "pneumaticcraft:drone"),
    ("t_plane", "Take to the Sky", "Craft a Biplane",
     ["&6Immersive Aircraft&r: planes, gyrodynes and airships. Fuel them with coal or blaze powder.",
      "Steel and engines come from your workshop."],
     6, 3, ["t_steel"], ("item", "immersive_aircraft:biplane"), (192, 150), "immersive_aircraft:biplane"),
    ("t_airship", "Lighter than Air", "Craft an Airship",
     ["Slow but steady, with room for cargo and a friend."],
     6, 5, ["t_plane"], ("item", "immersive_aircraft:airship"), (256, 200), "immersive_aircraft:airship"),
]


def task(key, t):
    tid = qid(key + ":task")
    if t[0] == "checkmark":
        return f'{{ id: {s(tid)}, type: "checkmark" }}'
    if t[0] == "item":
        n = t[2] if len(t) > 2 else 1
        return f'{{ id: {s(tid)}, type: "item", item: {{ id: {s(t[1])}, count: 1 }}, count: {n}L }}'
    if t[0] == "kill":
        return f'{{ id: {s(tid)}, type: "kill", entity: {s(t[1])}, value: {t[2]}L }}'
    raise ValueError(t)


def rewards(key, spurs, xp):
    out = []
    if spurs:
        out.append(f'{{ id: {s(qid(key + ":pay"))}, type: "command", command: "/nxile pay {{p}} {spurs}", '
                   f'elevate_perms: true, silent: true, player_command: false }}')
    if xp:
        out.append(f'{{ id: {s(qid(key + ":xp"))}, type: "command", command: "/nxile xp {{p}} {xp}", '
                   f'elevate_perms: true, silent: true, player_command: false }}')
    if key == "first_hunt":   # the evolving Hunter's Blade, bound to the player
        out.append(f'{{ id: {s(qid(key + ":blade"))}, type: "command", command: "/nxile blade {{p}}", '
                   f'elevate_perms: true, silent: true, player_command: false }}')
    return out


def chapter_text(name, title, icon, order, quests):
    qs = []
    for key, qtitle, sub, desc, x, y, deps, t, (spurs, xp), qicon in quests:
        lines = [
            "\t\t{",
            f"\t\t\tid: {s(qid(key))}",
            f"\t\t\ttitle: {s(qtitle)}",
            f"\t\t\tsubtitle: {s(sub)}",
            "\t\t\tdescription: [" + " ".join(s(d) for d in desc) + "]",
            f"\t\t\ticon: {{ id: {s(qicon)}, count: 1 }}",
            f"\t\t\tx: {x:.1f}d",
            f"\t\t\ty: {y:.1f}d",
            "\t\t\tdependencies: [" + " ".join(s(qid(d)) for d in deps) + "]",
            "\t\t\ttasks: [" + task(key, t) + "]",
            "\t\t\trewards: [" + " ".join(rewards(key, spurs, xp)) + "]",
            "\t\t}",
        ]
        qs.append("\n".join(lines))
    return "\n".join([
        "{",
        '\tdefault_hide_dependency_lines: false',
        '\tdefault_quest_shape: ""',
        f'\tfilename: {s(name)}',
        '\tgroup: ""',
        f'\ticon: {{ id: {s(icon)}, count: 1 }}',
        f"\tid: {s(qid('chapter:' + name))}",
        f"\torder_index: {order}",
        "\tquest_links: [ ]",
        "\tquests: [",
        "\n".join(qs),
        "\t]",
        f'\ttitle: {s(title)}',
        "}",
        "",
    ])


def main():
    (OUT / "chapters").mkdir(parents=True, exist_ok=True)
    # welcome.snbt was hand-edited after generation (Ultimine, Into the Wilds ...): written only when missing
    welcome = OUT / "chapters" / "welcome.snbt"
    if not welcome.exists():
        welcome.write_text(chapter_text("welcome", "Welcome to Nxile", "minecraft:compass", 0, QUESTS), encoding="utf-8", newline="\n")
    (OUT / "chapters" / "tech.snbt").write_text(chapter_text("tech", "Workshop", "immersiveengineering:hammer", 1, TECH),
                                                 encoding="utf-8", newline="\n")
    data = "\n".join([
        "{",
        '\tdefault_autoclaim_rewards: "disabled"',
        "\tdefault_consume_items: false",
        '\tdefault_quest_shape: "circle"',
        "\tdefault_reward_team: false",
        "\tdisable_gui: false",
        "\tdrop_loot_crates: false",
        "\temergency_items_cooldown: 300",
        "\tgrid_scale: 0.5d",
        '\tlock_message: ""',
        "\tpause_game: false",
        '\tprogression_mode: "linear"',
        '\ttitle: "Nxile"',
        "\tversion: 13",
        "}",
        "",
    ])
    (OUT / "data.snbt").write_text(data, encoding="utf-8", newline="\n")
    print("quests:", len(QUESTS), "tech:", len(TECH))


if __name__ == "__main__":
    main()
