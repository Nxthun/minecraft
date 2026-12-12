"""Plays a Twenty match on the test rig by op commands with a stacked deck. Usage: twenty_play.py <rcon.py> <player> win|lose
win: every round the player gets a clean 20; lose: the player always goes over 20 and the boss gets a clean 20 when it can. Prints the hearts after every change."""
import re, subprocess, sys, time
rcon, who, want = sys.argv[1:4]
def r(*c): return subprocess.run(["python3", rcon, *c], capture_output=True, text=True).stdout
seen, end = [], time.time() + 150
while time.time() < end:
    i = r(f"nxile twenty info {who}")
    if "duel=none" in i: break
    f = dict(re.findall(r"(\w+)=(\S+)", i))
    if f.get("hearts") and (not seen or seen[-1] != f["hearts"]): seen.append(f["hearts"])
    if f.get("phase") == "YOUR_TURN":
        t, boss = int(f["you"]), [] if f["bossStood"] == "true" else [1]   # the boss draws first unless it stands
        if want == "win": c = boss + [20 - t if 20 - t <= 10 else 10]
        else:
            b = int(f["boss"])
            c = [20 - b if 10 <= b < 20 else 10 for _ in boss] + [9 if t == 10 else 10]   # never exactly 20 for the player
        if t > 20: r(f"nxile twenty act {who} 1")
        else: r(f"nxile twenty cards {who} {' '.join(map(str, c))}", f"nxile twenty act {who} 0")
    time.sleep(0.15)
print("hearts " + " ".join(seen))
