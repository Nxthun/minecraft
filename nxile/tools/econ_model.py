#!/usr/bin/env python3
"""Nxile economy model (Phase 12, 2026-12-09). Prints markdown: income per hour by rank, hours of play per goal,
and the treasury over 60 days for 4 / 10 / 20 active players.

Numbers from the code: rift pay 96 x (1 + 2r) x (1 + 0.25 mods) per player in the party (RiftRanks.spurs); rifts open
server-wide, one try every 20 min, at most 3 open, 4 players each (Rifts); daily claim 64 + 16 per streak day, bonus
capped at 9 (NxCommands); payout factor 100% down to 25% below half the 2,000,000 start (Treasury); banner pulls
128 / 128 / 64 / 512 (premium from rank C); farm upgrades (FarmRealm); warp 16.
Assumptions (change here): see ASSUME. Run: python3 econ_model.py [--scale-rifts] [--proposed]
  --scale-rifts: rifts spawn in proportion to players online; --proposed: rift pay 40 x (1 + 0.6r) (Phase 12 proposal)."""
import sys

RANKS = ["E", "D", "C", "B", "A", "S"]
ASSUME = {
    "hours_per_day": 2.0,            # active play per player per day
    "online_share": 0.35,            # share of active players online at the same time
    "party": 2.5,                    # average party size in a rift
    "rift_mods": [0, 0, 0, 0, 1, 2], # modifiers by rift rank (RiftRanks.roll)
    "rifts_per_hour_cap": 2.5,       # one player clears at most this many rifts an hour (15 min limit + travel)
    # boss and exploration finds sold to the treasury shop, coins per hour of play, by rank (estimate; caps apply)
    "shop_per_hour": [20, 60, 140, 240, 360, 480],
    "daily_streak_avg": 8,           # average streak day reached
    "spend_share": 0.8,              # share of income players spend on treasury sinks over time
}
SPAWN_PER_HOUR, MAX_OPEN, MAX_PARTY = 3, 3, 4
GOALS = [  # (rank where the goal fits, name, cost)
    ("E", "Wardrobe pull", 64), ("E", "Farm: biome change", 128), ("E", "10 warps", 160),
    ("D", "Armory or Companion pull", 128), ("D", "Farm: dig level 1", 256), ("D", "Farm: weather control", 384),
    ("C", "Premium pull", 512), ("C", "Farm: border 1", 768), ("C", "Farm: greenhouse", 1024),
    ("B", "Armory epic pity (20 pulls)", 20 * 128), ("B", "Farm: border 2", 2048),
    ("A", "Armory legendary pity (120 pulls)", 120 * 128), ("S", "Premium legendary pity (90 pulls)", 90 * 512),
]


def rift_pay(r):
    base = 40 * (1 + 0.6 * r) if "--proposed" in sys.argv else 96 * (1 + 2 * r)
    return round(base * (1 + 0.25 * ASSUME["rift_mods"][r]))


def rifts_per_player_hour(n_active, scale):
    online = max(1.0, n_active * ASSUME["online_share"])
    spawn = SPAWN_PER_HOUR * (max(1.0, online / 4) if scale else 1)
    seats = spawn * min(ASSUME["party"], MAX_PARTY)
    return min(ASSUME["rifts_per_hour_cap"], seats / online)


def daily_claim():
    return 64 + 16 * min(ASSUME["daily_streak_avg"] - 1, 9)


def income_per_hour(r, n_active, scale, factor=1.0):
    rifts = rifts_per_player_hour(n_active, scale) * rift_pay(r)
    shop = ASSUME["shop_per_hour"][r]
    daily = daily_claim() / ASSUME["hours_per_day"]
    return factor * (rifts + shop + daily), rifts, shop, daily


def treasury(n_active, scale, days=60):
    """Average rank climbs E -> S over the 60 days; players spend spend_share of what they earn back into sinks."""
    bal, out = 2_000_000.0, []
    for d in range(days):
        r = min(5, d // 10)
        f = max(0.25, min(1.0, bal / 1_000_000))
        inc = income_per_hour(r, n_active, scale, f)[0] * ASSUME["hours_per_day"] * n_active
        bal = max(0.0, bal - inc + inc * ASSUME["spend_share"])
        out.append((d + 1, round(bal), f))
    return out


def main():
    scale = "--scale-rifts" in sys.argv
    pay = "proposed rift pay" if "--proposed" in sys.argv else "rift pay as coded"
    print(f"## Income per hour of play by rank ({pay}; {'rifts scale with players' if scale else 'rift spawns as coded'})\n")
    print("Rift pay per player per clear: " + ", ".join(f"{RANKS[r]} {rift_pay(r)}" for r in range(6)) + "\n")
    print("| Players | " + " | ".join(RANKS) + " |\n|---|" + "---|" * len(RANKS))
    for n in (4, 10, 20):
        print(f"| {n} | " + " | ".join(f"{income_per_hour(r, n, scale)[0]:.0f}" for r in range(6)) + " |")
    print(f"\nRift share per hour (10 players): " + ", ".join(
        f"{RANKS[r]} {income_per_hour(r, 10, scale)[1]:.0f}" for r in range(6)) +
          f"; rifts per player-hour at 4/10/20 players: " +
          ", ".join(f"{rifts_per_player_hour(n, scale):.2f}" for n in (4, 10, 20)) + "\n")
    print("## Hours of play per goal (10 players, at the goal's rank)\n")
    print("| Rank | Goal | Cost | Hours |\n|---|---|---|---|")
    for rk, name, cost in GOALS:
        h = cost / income_per_hour(RANKS.index(rk), 10, scale)[0]
        print(f"| {rk} | {name} | {cost:,} | {h:.1f} |")
    print("\n## Treasury after 10 / 30 / 60 days (payout factor)\n")
    print("| Players | Day 10 | Day 30 | Day 60 |\n|---|---|---|---|")
    for n in (4, 10, 20):
        t = treasury(n, scale)
        print(f"| {n} | " + " | ".join(f"{t[d - 1][1]:,} ({t[d - 1][2]:.0%})" for d in (10, 30, 60)) + " |")


if __name__ == "__main__":
    main()
