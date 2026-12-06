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


def main():
    (OUT / "chapters").mkdir(parents=True, exist_ok=True)
    qs = []
    for key, title, sub, desc, x, y, deps, t, (spurs, xp), icon in QUESTS:
        lines = [
            "\t\t{",
            f"\t\t\tid: {s(qid(key))}",
            f"\t\t\ttitle: {s(title)}",
            f"\t\t\tsubtitle: {s(sub)}",
            "\t\t\tdescription: [" + " ".join(s(d) for d in desc) + "]",
            f"\t\t\ticon: {{ id: {s(icon)}, count: 1 }}",
            f"\t\t\tx: {x:.1f}d",
            f"\t\t\ty: {y:.1f}d",
            "\t\t\tdependencies: [" + " ".join(s(qid(d)) for d in deps) + "]",
            "\t\t\ttasks: [" + task(key, t) + "]",
            "\t\t\trewards: [" + " ".join(rewards(key, spurs, xp)) + "]",
            "\t\t}",
        ]
        qs.append("\n".join(lines))
    chapter = "\n".join([
        "{",
        '\tdefault_hide_dependency_lines: false',
        '\tdefault_quest_shape: ""',
        '\tfilename: "welcome"',
        '\tgroup: ""',
        '\ticon: { id: "minecraft:compass", count: 1 }',
        f"\tid: {s(qid('chapter:welcome'))}",
        "\torder_index: 0",
        "\tquest_links: [ ]",
        "\tquests: [",
        "\n".join(qs),
        "\t]",
        '\ttitle: "Welcome to Nxile"',
        "}",
        "",
    ])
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
    (OUT / "chapters" / "welcome.snbt").write_text(chapter, encoding="utf-8", newline="\n")
    (OUT / "data.snbt").write_text(data, encoding="utf-8", newline="\n")
    print("quests:", len(QUESTS))


if __name__ == "__main__":
    main()
