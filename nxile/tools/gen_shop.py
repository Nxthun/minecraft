"""Writes mod/src/main/resources/nxile_shop_default.json, the treasury's buy list.

Owner, 2026-12-07: the treasury buys a lot of items, farm goods included but cheap and capped; anything not listed
is worth 0. Balance: boss parts, rare finds and rare fish are the real money; bulk goods (mob drops, ores, crops,
food, logs) pay 1-4 Nx Coins and each bulk group shares ONE daily limit per player, so a farm can't drain the
treasury. For scale: an E-rank rift pays 96, a C-rank 480, a banner pull 64-128, the daily claim 64+.

The list is first match wins: specific items first, broad tags last. Explicit ids are checked against an item dump
from the game (/nxile shop dump -> config/nxile/shop_dump.tsv) and unknown ones are dropped.

Usage: python -I tools/gen_shop.py <shop_dump.tsv>
"""
import csv
import json
import pathlib
import sys
from collections import Counter, defaultdict

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE.parent / "mod" / "src" / "main" / "resources" / "nxile_shop_default.json"

# raise when the default list changes: a server whose config/nxile/shop.json is older gets the new list (old file kept as a backup)
VERSION = 2

# group: daily cap per player (units, all items of the group together)
GROUPS = {
    "boss_trophy": 2,     # boss trophies and boss hearts
    "discs": 4, "books": 8, "trims": 4, "horse_armor": 4, "banner_patterns": 2, "trial_keys": 4, "relics": 4,
    "mob_common": 64, "mob_uncommon": 24, "mob_rare": 8,
    "mining_common": 64, "mining_rare": 8, "netherite": 1,
    "crops": 64, "animal": 32, "food": 48, "fish_common": 32, "logs": 64,
}

# never bought (price 0), listed first so a later tag can't catch them: cheap to make from worthless blocks
NEVER = [("create:andesite_alloy", 0, 1)]

# (id, price, cap or group)
BOSS = [
    # vanilla and existing picks (unchanged prices)
    ("minecraft:nether_star", 1024, 2), ("minecraft:dragon_head", 512, 16), ("minecraft:heavy_core", 384, 16),
    ("aquamirae:abyssal_amethyst", 160, 16), ("aquamirae:shell_horn", 192, 16), ("aquamirae:rune_of_the_storm", 128, 16),
    ("aquamirae:angler_fang", 48, 8), ("aquamirae:esca", 32, 8), ("aquamirae:fin", 32, 8),
    # Twilight Forest trophies (one per boss kill)
    ("twilightforest:naga_trophy", 256, "boss_trophy"), ("twilightforest:lich_trophy", 384, "boss_trophy"),
    ("twilightforest:minoshroom_trophy", 384, "boss_trophy"), ("twilightforest:hydra_trophy", 512, "boss_trophy"),
    ("twilightforest:knight_phantom_trophy", 512, "boss_trophy"), ("twilightforest:ur_ghast_trophy", 512, "boss_trophy"),
    ("twilightforest:alpha_yeti_trophy", 384, "boss_trophy"), ("twilightforest:snow_queen_trophy", 512, "boss_trophy"),
    ("twilightforest:quest_ram_trophy", 128, "boss_trophy"),
    ("twilightforest:naga_scale", 24, 16), ("twilightforest:fiery_blood", 48, 8), ("twilightforest:fiery_tears", 48, 8),
    # Bosses of Mass Destruction
    ("bosses_of_mass_destruction:soul_star", 256, 2), ("bosses_of_mass_destruction:blazing_eye", 256, 2),
    ("bosses_of_mass_destruction:obsidian_heart", 256, 2), ("bosses_of_mass_destruction:void_thorn", 256, 2),
    ("bosses_of_mass_destruction:obsidilith_rune", 192, 2),
    # Legendary Monsters: boss eyes and boss materials
    *[(f"legendary_monsters:eye_of_{n}", 192, 2) for n in
      ("many_ribs", "frost", "air", "moss", "shulker", "chorus", "magma", "bones", "soul", "ghost", "annihilation", "sandstorm")],
    *[(f"legendary_monsters:{n}", 96, 4) for n in
      ("frozen_rune", "air_rune", "chorus_crystal", "nature_crystal", "void_gem", "crystal_of_sandstorm", "corrupted_soul",
       "withered_horn", "primal_ice_shard", "enderitium_gem", "eye_crystal")],
    ("legendary_monsters:portal_shard", 64, 4), ("legendary_monsters:dinosaur_bone", 32, 8), ("legendary_monsters:withered_bone", 32, 8),
    # Deeper and Darker, Born in Chaos, Mowzie's, Alex's Mobs bosses, Illager Invasion
    ("deeperdarker:heart_of_the_deep", 256, 2), ("deeperdarker:warden_carapace", 96, 4),
    ("born_in_chaos_v1:krampus_horn", 192, 2), ("born_in_chaos_v1:fangofthe_hound_leader", 96, 4),
    ("born_in_chaos_v1:bone_heart", 64, 4), ("born_in_chaos_v1:nightmare_claw", 48, 8), ("born_in_chaos_v1:lifestealer_bone", 48, 8),
    ("born_in_chaos_v1:sea_terror_eye", 48, 8),
    ("mowziesmobs:ice_crystal", 192, 2), ("mowziesmobs:naga_fang", 64, 4),
    ("alexsmobs:void_worm_eye", 256, 2), ("alexsmobs:skreecher_soul", 64, 4),
    ("illagerinvasion:horn_of_sight", 64, 4), ("illagerinvasion:primal_essence", 48, 8), ("illagerinvasion:hallowed_gem", 32, 8),
    # The Bumblezone trial essences
    *[(f"the_bumblezone:essence_{n}", 96, 2) for n in ("raging", "knowing", "calming", "life", "radiance", "continuity")],
    ("aether:golden_feather", 64, 2),
]

FIND = [
    ("minecraft:heart_of_the_sea", 512, 16), ("minecraft:enchanted_golden_apple", 256, 16), ("minecraft:echo_shard", 96, 16),
    ("minecraft:disc_fragment_5", 48, 16), ("#minecraft:decorated_pot_sherds", 24, 16),
    ("minecraft:trident", 96, 2), ("minecraft:totem_of_undying", 64, 4), ("minecraft:goat_horn", 16, 2),
    ("minecraft:name_tag", 16, 4), ("minecraft:saddle", 16, 4), ("minecraft:sniffer_egg", 16, 2),
    ("minecraft:diamond_horse_armor", 32, "horse_armor"), ("minecraft:golden_horse_armor", 16, "horse_armor"),
    ("minecraft:iron_horse_armor", 8, "horse_armor"),
    ("minecraft:trial_key", 8, "trial_keys"), ("minecraft:ominous_trial_key", 24, "trial_keys"),
    ("minecraft:enchanted_book", 24, "books"),
    ("#minecraft:trim_templates", 64, "trims"),
    ("minecraft:piglin_banner_pattern", 16, "banner_patterns"), ("minecraft:globe_banner_pattern", 16, "banner_patterns"),
    ("minecraft:flow_banner_pattern", 16, "banner_patterns"), ("minecraft:guster_banner_pattern", 16, "banner_patterns"),
    ("#c:music_discs", 32, "discs"),
    ("aether:life_shard", 48, "relics"), ("deeperdarker:soul_elytra", 128, "relics"),
]

FISH = [  # rare Starcatcher fish (unchanged); other raw fish fall into fish_common below
    ("starcatcher:king_of_the_frost", 160, 16), ("starcatcher:elderscale", 96, 16), ("starcatcher:aurora", 96, 16),
    ("starcatcher:joel", 96, 16), ("starcatcher:twilight_koi", 64, 16), ("starcatcher:lightning_bass", 64, 16),
    ("starcatcher:crystalback_boreal", 64, 16), ("starcatcher:morganite", 64, 16),
]

MOB = [
    # rare heads and drops
    ("minecraft:wither_skeleton_skull", 48, "mob_rare"), ("minecraft:skeleton_skull", 16, "mob_rare"),
    ("minecraft:zombie_head", 16, "mob_rare"), ("minecraft:creeper_head", 16, "mob_rare"), ("minecraft:piglin_head", 16, "mob_rare"),
    ("alexsmobs:cachalot_whale_tooth", 48, "mob_rare"), ("alexsmobs:soul_heart", 32, "mob_rare"),
    ("alexsmobs:serrated_shark_tooth", 24, "mob_rare"), ("alexsmobs:bone_serpent_tooth", 16, "mob_rare"),
    ("alexsmobs:dropbear_claw", 16, "mob_rare"), ("alexsmobs:froststalker_horn", 16, "mob_rare"), ("alexsmobs:guster_eye", 16, "mob_rare"),
    ("deeperdarker:soul_crystal", 32, "mob_rare"), ("born_in_chaos_v1:permafrost_shard", 16, "mob_rare"),
    # uncommon
    ("minecraft:shulker_shell", 12, "mob_uncommon"), ("minecraft:ghast_tear", 8, "mob_uncommon"), ("minecraft:turtle_scute", 8, "mob_uncommon"),
    ("minecraft:phantom_membrane", 4, "mob_uncommon"), ("minecraft:breeze_rod", 4, "mob_uncommon"), ("minecraft:rabbit_foot", 4, "mob_uncommon"),
    ("minecraft:nautilus_shell", 4, "mob_uncommon"), ("minecraft:ender_pearl", 3, "mob_uncommon"), ("minecraft:blaze_rod", 3, "mob_uncommon"),
    ("minecraft:magma_cream", 3, "mob_uncommon"), ("minecraft:armadillo_scute", 3, "mob_uncommon"),
    ("alexsmobs:moose_antler", 8, "mob_uncommon"), ("alexsmobs:shark_tooth", 4, "mob_uncommon"), ("alexsmobs:gazelle_horn", 4, "mob_uncommon"),
    ("alexsmobs:raccoon_tail", 4, "mob_uncommon"), ("alexsmobs:blood_sac", 4, "mob_uncommon"),
    ("alexsmobs:crystalized_banana_slug_mucus", 4, "mob_uncommon"), ("alexsmobs:tarantula_hawk_wing", 8, "mob_uncommon"),
    ("deeperdarker:soul_dust", 4, "mob_uncommon"), ("deeperdarker:sculk_bone", 4, "mob_uncommon"),
    ("mowziesmobs:glowing_jelly", 4, "mob_uncommon"),
    # common
    *[(f"minecraft:{n}", p, "mob_common") for n, p in (
        ("gunpowder", 2), ("slime_ball", 2), ("glow_ink_sac", 2), ("rotten_flesh", 1), ("bone", 1), ("string", 1),
        ("spider_eye", 1), ("feather", 1), ("leather", 1), ("rabbit_hide", 1), ("ink_sac", 1),
        ("prismarine_shard", 1), ("prismarine_crystals", 1))],
    ("alexsmobs:kangaroo_hide", 1, "mob_common"), ("alexsmobs:roadrunner_feather", 1, "mob_common"),
    ("alexsmobs:emu_feather", 1, "mob_common"), ("alexsmobs:fish_bones", 1, "mob_common"),
]

MINING = [
    ("minecraft:netherite_ingot", 256, "netherite"),
    ("minecraft:ancient_debris", 64, "mining_rare"), ("minecraft:netherite_scrap", 64, "mining_rare"),
    ("minecraft:diamond", 24, "mining_rare"), ("minecraft:emerald", 8, "mining_rare"),
    *[(f"minecraft:{n}", p, "mining_common") for n, p in (
        ("gold_ingot", 3), ("raw_gold", 3), ("iron_ingot", 2), ("raw_iron", 2), ("copper_ingot", 1), ("raw_copper", 1),
        ("coal", 1), ("redstone", 1), ("lapis_lazuli", 1), ("quartz", 1), ("amethyst_shard", 1), ("flint", 1))],
    ("aether:zanite_gemstone", 3, "mining_common"), ("aether:ambrosium_shard", 1, "mining_common"),
    # every other ingot, raw ore and gem from mods (tin, lead, osmium, zinc, certus...): one cheap price, same shared limit
    ("#c:gems", 3, "mining_common"), ("#c:ingots", 2, "mining_common"), ("#c:raw_materials", 2, "mining_common"),
]

FARM = [
    ("minecraft:honeycomb", 2, "animal"), ("minecraft:honey_bottle", 2, "animal"),
    ("#c:eggs", 1, "animal"), ("#minecraft:wool", 1, "animal"), ("#c:foods/raw_meat", 1, "animal"),
    ("#c:crops", 1, "crops"), ("#c:vegetables", 1, "crops"), ("#c:foods/fruit", 1, "crops"), ("#c:foods/berry", 1, "crops"),
    ("#c:nuts", 1, "crops"), ("#c:mushrooms", 1, "crops"),
    ("minecraft:sugar_cane", 1, "crops"), ("minecraft:cocoa_beans", 1, "crops"), ("minecraft:pumpkin", 1, "crops"),
    ("minecraft:melon_slice", 1, "crops"), ("minecraft:cactus", 1, "crops"),
    ("#c:foods/soup", 3, "food"), ("#c:foods/cooked_meat", 2, "food"), ("#c:foods/cooked_fish", 2, "food"), ("#c:foods", 2, "food"),
]
FISH_COMMON = [("#c:foods/raw_fish", 2, "fish_common")]
NATURE = [("#minecraft:logs", 1, "logs")]


def entries():
    for kind, rows in (("other", NEVER), ("boss", BOSS), ("find", FIND), ("fish", FISH), ("mob", MOB), ("mining", MINING),
                       ("fish", FISH_COMMON), ("farm", FARM), ("nature", NATURE)):
        for spec, price, lim in rows:
            e = {"item": spec, "price": price, "kind": kind}
            if isinstance(lim, str):
                e["group"] = lim
            else:
                e["cap"] = lim
            yield e


def main():
    rows = list(csv.DictReader(open(sys.argv[1], encoding="utf8"), delimiter="\t"))
    ids = {r["id"] for r in rows}
    tags = defaultdict(set)
    for r in rows:
        for t in filter(None, r["tags"].split(",")):
            tags[t].add(r["id"])
    out, dropped, seen = [], [], set()
    for e in entries():
        s = e["item"]
        assert s not in seen, "listed twice: " + s
        seen.add(s)
        ok = s[1:] in tags if s.startswith("#") else s in ids
        (out if ok else dropped).append(e)
    for g in {e.get("group") for e in out} - {None}:
        assert g in GROUPS, g
    # what each item would sell for (first match wins), never coins or bound items (coins have no list entry)
    bought = Counter()
    sample = defaultdict(list)
    for r in rows:
        for e in out:
            s = e["item"]
            if (r["id"] in tags[s[1:]]) if s.startswith("#") else r["id"] == s:
                if e["price"] == 0:
                    break
                bought[e["kind"]] += 1
                if len(sample[e["kind"]]) < 6:
                    sample[e["kind"]].append(f'{r["id"]}={e["price"]}')
                break
    if any(r["id"].startswith("numismatics:") and any(
            (r["id"] in tags[e["item"][1:]]) if e["item"].startswith("#") else r["id"] == e["item"] for e in out) for r in rows):
        sys.exit("a coin item matched the list")
    doc = {
        "_about": "Treasury buy list (owner 2026-12-07: buys a lot, farm goods cheap and capped; anything not listed is worth 0). "
                  "First match wins. price = base x treasury factor (100% down to 25% as it runs low) x daily_step per unit "
                  "you already sold today of that entry or group (floor daily_floor). Each player sells at most the entry's cap, "
                  "or its group's cap shared by every item in the group, a day; resets at midnight Eastern. "
                  "Generated by tools/gen_shop.py; edit config/nxile/shop.json on a server, then /nxile shop reload.",
        "version": VERSION,
        "daily_step": 0.95, "daily_floor": 0.4, "daily_cap": 16,
        "groups": GROUPS,
        "items": out,
    }
    OUT.write_text(json.dumps(doc, indent=1) + "\n", encoding="utf8", newline="\n")
    print(f"wrote {OUT.name}: {len(out)} entries, dropped {len(dropped)} unknown: {[e['item'] for e in dropped]}")
    print(f"items bought: {sum(bought.values())} of {len(rows)}")
    for k, n in bought.most_common():
        print(f"  {k}: {n}  e.g. {', '.join(sample[k])}")


if __name__ == "__main__":
    main()
