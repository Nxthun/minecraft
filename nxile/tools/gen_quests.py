"""Writes the FTB Quests starter chapter into pack-src/overrides/config/ftbquests/quests.

Rewards call the nxile mod: /nxile pay <player> <spurs> (from the treasury, scaled by its payout factor) and
/nxile xp <player> <amount> (Hunter XP). Ids are fixed (hash of the key) so re-running keeps player progress.
"""
import hashlib
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "pack-src" / "overrides" / "config" / "ftbquests" / "quests"


def qid(key):
    # top bit clear: FTB Quests' command argument parses ids as signed longs (Phase 25: 8000... and up were refused)
    return "%016X" % (int(hashlib.sha1(("nxile:" + key).encode()).hexdigest()[:16], 16) & 0x7FFFFFFFFFFFFFFF)


def s(v):
    return '"' + v.replace("\\", "\\\\").replace('"', '\\"') + '"'


def item(i, n=1):
    return f'{{ id: {s(i)}, count: 1 }}', n


# key, title, subtitle, description lines, x, y, deps, task, (spurs, xp), icon
QUESTS = [
    ("welcome", "Welcome, Hunter", "Read me first",
     ["Nxile is a hunter RPG. You earn &6Hunter XP&r by hunting monsters, and a little from mining, farming and exploring.",
      "Every level gives one &bskill point&r. Open the skill tree with &eK&r.",
      "Shards are the money here. They only come from the server treasury: quests, bounties and your daily claim."],
     0, 0, [], ("checkmark", None), (128, 50), "minecraft:compass"),
    ("daily", "The Daily Claim", "Type /nxile daily",
     ["Once a day (resets at midnight Eastern) type &e/nxile daily&r for Shards.",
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


def tasks(key, t):
    """One task tuple, or a list of them (ids: key:task, key:task2, ...)."""
    ts = t if isinstance(t, list) else [t]
    return " ".join(task(key, x, "" if i == 0 else str(i + 1)) for i, x in enumerate(ts))


def task(key, t, n=""):
    tid = qid(key + ":task" + n)
    if t[0] == "advancement":   # nxile:rift/clear_<r>, nxile:rank/<r>, nxile:mount/chosen (granted by the mod)
        return f'{{ id: {s(tid)}, type: "advancement", advancement: {s(t[1])}, criterion: "" }}'
    if t[0] == "dimension":
        return f'{{ id: {s(tid)}, type: "dimension", dimension: {s(t[1])} }}'
    if t[0] == "checkmark":
        return f'{{ id: {s(tid)}, type: "checkmark" }}'
    if t[0] == "item":
        n = t[2] if len(t) > 2 else 1
        return f'{{ id: {s(tid)}, type: "item", item: {{ id: {s(t[1])}, count: 1 }}, count: {n}L }}'
    if t[0] == "kill":
        return f'{{ id: {s(tid)}, type: "kill", entity: {s(t[1])}, value: {t[2]}L }}'
    raise ValueError(t)


def rewards(key, spurs, xp, cmds=()):
    out = []
    for i, c in enumerate(cmds):   # e.g. "/nxile title grant {p} rank_d"
        out.append(f'{{ id: {s(qid(key + ":cmd" + str(i)))}, type: "command", command: {s(c)}, '
                   f'elevate_perms: true, silent: true, player_command: false }}')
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
    for key, qtitle, sub, desc, x, y, deps, t, rw, qicon in quests:
        spurs, xp, cmds = (rw + ((),))[:3]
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
            "\t\t\ttasks: [" + tasks(key, t) + "]",
            "\t\t\trewards: [" + " ".join(rewards(key, spurs, xp, cmds)) + "]",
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


# Main story (design/questline-v1.md, Phase 25). Rank titles come from the Reassessment quests; a chapter pays
# about 10 % of its rank's Hunter XP, so quests guide rather than carry.
def reassess(key, rank, nxt, x, y, deps, spurs):
    r = nxt.lower()
    return (key, f"Reassessment: Rank {nxt}", f"Reach Rank {nxt} and clear a Rank {nxt} rift",
            [f"The Association reassesses every hunter who reaches Hunter Level {10 * 'EDCBAS'.index(nxt)}.",
             f"Prove it: clear one &eRank {nxt}&r rift (with a party you can enter up to two ranks above your own).",
             f"Reward: the title &e{nxt}-Rank Hunter&r, announced to the whole server."],
            x, y, deps, [("advancement", f"nxile:rank/{r}"), ("advancement", f"nxile:rift/clear_{r}")],
            (spurs, 0, (f"/nxile title grant {{p}} rank_{r}",)), "minecraft:nether_star")


STORY_E = [
    ("e_awakened", "Awakened", "Your story starts here",
     ["You woke up as a &7Rank E&r hunter, the lowest there is.",
      "Hunters climb by hunting: every ten Hunter Levels is a new rank, E, D, C, B, A, S.",
      "Reward: the title &7E-Rank Hunter&r. Wear it with &e/nxile title&r."],
     0, 0, [], ("checkmark", None), (64, 50, ("/nxile title grant {p} rank_e",)), "minecraft:compass"),
    ("e_gate", "Gate Hunter", "Clear an E-rank rift",
     ["Rifts open in the wilds; the &bRift Board&r in the Nexus and your map show where.",
      "Clear the waves and the boss inside 15 minutes, then loot the chest."],
     2, 0, ["e_awakened"], ("advancement", "nxile:rift/clear_e"), (96, 150), "minecraft:ender_eye"),
    ("e_bonescaller", "The Bonescaller", "Defeat the Bonescaller",
     ["The boss of the E-rank crypts raises the dead around it. Kill the summoner first, not the summons."],
     4, -1, ["e_gate"], ("kill", "born_in_chaos_v1:bonescaller", 1), (96, 250), "minecraft:bone"),
    ("e_forge", "Forge Ahead", "Craft an iron chestplate",
     ["Iron gear is &aRank D&r. Gear above your rank works, but the next rank's monsters hit hard: dress for them."],
     4, 1, ["e_gate"], ("item", "minecraft:iron_chestplate"), (64, 100), "minecraft:iron_chestplate"),
    ("e_twilight", "Into the Twilight", "Enter the Twilight Forest",
     ["Build a ring of flowers around a 2x2 pool of water and throw in a diamond.",
      "The Twilight Forest is open from Rank E. Its own chapter lists its bosses."],
     6, -1, ["e_bonescaller"], ("dimension", "twilightforest:twilight_forest"), (64, 100), "minecraft:oak_sapling"),
    ("e_naga", "Serpent of the Courtyard", "Defeat the Naga",
     ["A giant serpent guards a ruined courtyard in the Twilight Forest. It charges in straight lines: step aside."],
     8, -1, ["e_twilight"], ("kill", "twilightforest:naga", 1), (128, 300), "minecraft:scute"),
    reassess("e_reassess", "E", "D", 8, 1, ["e_forge", "e_naga"], 256),
]

STORY_D = [
    ("d_undergarden", "Below the Stone", "Enter the Undergarden",
     ["Light a frame of stone bricks with a &ecatalyst&r to open the Undergarden, a cavern world under the world.",
      "It opens at Rank D."],
     0, 0, [], ("dimension", "undergarden:undergarden"), (96, 300), "minecraft:stone_bricks"),
    ("d_guardian", "The Forgotten Guardian", "Defeat the Forgotten Guardian",
     ["An ancient stone construct guards the Undergarden's catacombs. It is slow; never let it corner you."],
     2, -1, ["d_undergarden"], ("kill", "undergarden:forgotten_guardian", 1), (192, 900), "minecraft:mossy_stone_bricks"),
    ("d_nether", "Through the Fire", "Enter the Nether",
     ["The Nether opens at Rank D. Bring fire resistance; respawn anchors work, beds explode."],
     2, 1, ["d_undergarden"], ("dimension", "minecraft:the_nether"), (96, 300), "minecraft:netherrack"),
    ("d_gate", "Plague Pits", "Clear a D-rank rift",
     ["D-rank rifts are plague pits: bruisers, barrel zombies and hounds. Fight in the open."],
     4, 0, ["d_guardian", "d_nether"], ("advancement", "nxile:rift/clear_d"), (192, 600), "minecraft:ender_eye"),
    ("d_brood", "The Brood Mother", "Defeat the Brood Mother",
     ["The D-rank rift boss. Burn her nests and her brood stops coming."],
     6, -1, ["d_gate"], ("kill", "born_in_chaos_v1:mother_spider", 1), (192, 900), "minecraft:cobweb"),
    ("d_wroughtnaut", "Iron Colossus", "Defeat the Ferrous Wroughtnaut",
     ["A living suit of armour sleeps in a hidden cave hall. Its axe swings wide: dodge, then hit its back."],
     6, 1, ["d_gate"], ("kill", "mowziesmobs:ferrous_wroughtnaut", 1), (192, 900), "minecraft:iron_axe"),
    ("d_lich", "Tower of the Lich", "Defeat the Twilight Lich",
     ["The Lich waits on top of its tower in the Twilight Forest. Hit it back with its own fireballs."],
     8, 0, ["d_brood", "d_wroughtnaut"], ("kill", "twilightforest:lich", 1), (256, 1200), "minecraft:golden_sword"),
    reassess("d_reassess", "D", "C", 10, 0, ["d_lich"], 512),
]

TWILIGHT = [
    ("tf_enter", "The Twilight Forest", "Enter the Twilight Forest",
     ["A forest of endless dusk, opened by a diamond thrown into a flower-ringed pool.",
      "Its bosses unlock its regions one by one. Clear them all for a title."],
     0, 0, [], ("dimension", "twilightforest:twilight_forest"), (32, 50), "minecraft:oak_sapling"),
    ("tf_naga", "The Naga", "Defeat the Naga", ["The serpent of the courtyard."],
     2, 0, ["tf_enter"], ("kill", "twilightforest:naga", 1), (64, 100), "minecraft:scute"),
    ("tf_lich", "The Lich", "Defeat the Lich", ["The sorcerer of the tower."],
     4, 0, ["tf_naga"], ("kill", "twilightforest:lich", 1), (96, 200), "minecraft:golden_sword"),
    ("tf_minoshroom", "The Minoshroom", "Defeat the Minoshroom", ["Deep in the labyrinth under the swamp."],
     6, -1, ["tf_lich"], ("kill", "twilightforest:minoshroom", 1), (128, 400), "minecraft:red_mushroom"),
    ("tf_hydra", "The Hydra", "Defeat the Hydra",
     ["Three heads in the fire swamp. Cut the heads; the body follows. Rank C or a strong party."],
     8, 0, ["tf_minoshroom"], ("kill", "twilightforest:hydra", 1), (256, 1200), "minecraft:fire_charge"),
    ("tf_title", "Thornbreaker", "Clear the forest's first four bosses",
     ["Naga, Lich, Minoshroom and Hydra are down.", "Reward: the title &2Thornbreaker&r."],
     10, 0, ["tf_hydra"], ("checkmark", None), (128, 0, ("/nxile title grant {p} thornbreaker",)), "minecraft:vine"),
]

# filename, title, icon, order, quests (Welcome is 0 and hand-edited; Workshop is 4)
STORY = [
    ("story_e", "Rank E: Awakened", "minecraft:compass", 1, STORY_E),
    ("story_d", "Rank D: Iron and Ash", "minecraft:iron_sword", 2, STORY_D),
    ("twilight", "Twilight Forest", "minecraft:oak_sapling", 3, TWILIGHT),
]


def main():
    (OUT / "chapters").mkdir(parents=True, exist_ok=True)
    # welcome.snbt was hand-edited after generation (Ultimine, Into the Wilds ...): written only when missing
    welcome = OUT / "chapters" / "welcome.snbt"
    if not welcome.exists():
        welcome.write_text(chapter_text("welcome", "Welcome to Nxile", "minecraft:compass", 0, QUESTS), encoding="utf-8", newline="\n")
    for name, title, icon, order, qs in STORY:
        (OUT / "chapters" / f"{name}.snbt").write_text(chapter_text(name, title, icon, order, qs), encoding="utf-8", newline="\n")
    (OUT / "chapters" / "tech.snbt").write_text(chapter_text("tech", "Workshop", "immersiveengineering:hammer", 4, TECH),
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
    print("quests:", len(QUESTS), "tech:", len(TECH), "story:", {n: len(q) for n, _, _, _, q in STORY})


if __name__ == "__main__":
    main()
