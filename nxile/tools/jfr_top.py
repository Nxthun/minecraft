#!/usr/bin/env python3
"""Where does the server tick go? Record a JFR CPU profile of the running test server and rank the mods/packages
that the Server thread spends its samples in (no upload anywhere, unlike spark's viewer).
Run on altair:  python3 jfr_top.py [seconds]   (default 60)"""
import collections, json, os, subprocess, sys, time

S = os.path.expanduser("~/nxile-test/server")
secs = int(sys.argv[1]) if len(sys.argv) > 1 else 60
pid = open(os.path.join(S, "server.pid")).read().strip()
out = f"/tmp/nx_server_{int(time.time())}.jfr"
subprocess.run(["jcmd", pid, "JFR.start", "name=nxstress", "settings=profile", f"duration={secs}s", f"filename={out}"],
               check=True, capture_output=True)
time.sleep(secs + 5)
for _ in range(30):
    if os.path.exists(out) and os.path.getsize(out) > 0:
        break
    time.sleep(2)
js = subprocess.run(["jfr", "print", "--json", "--events", "jdk.ExecutionSample", out], capture_output=True,
                    text=True, check=True).stdout
events = json.loads(js)["recording"]["events"]

BASE = ("java.", "jdk.", "sun.", "javax.", "it.unimi.", "com.google.", "org.objectweb.", "io.netty.", "cpw.mods.",
        "net.neoforged.fml.", "org.spongepowered.", "com.llamalad7.")
MC = ("net.minecraft.", "com.mojang.")


def owner(cls):
    parts = cls.split(".")
    return ".".join(parts[:3]) if len(parts) > 3 else cls


mods, mc, total = collections.Counter(), collections.Counter(), 0
for e in events:
    v = e["values"]
    if (v.get("sampledThread") or {}).get("javaName") != "Server thread":
        continue
    frames = [f["method"]["type"]["name"].replace("/", ".") + "." + f["method"]["name"]
              for f in (v.get("stackTrace") or {}).get("frames", [])]
    if not frames:
        continue
    total += 1
    who = None
    for fr in frames:   # innermost first: the first frame that belongs to a mod (not JDK, not Minecraft)
        cls = fr.rsplit(".", 1)[0]
        if not cls.startswith(BASE + MC) and "$$Lambda" not in cls:
            who = owner(cls)
            break
    mods[who or "minecraft/neoforge only"] += 1
    if who is None:   # pure vanilla work: name the innermost Minecraft frame
        mc[next((fr for fr in frames if fr.startswith(MC)), frames[0])] += 1
print(f"Server thread samples: {total} in {secs} s")
for k, n in mods.most_common(15):
    print(f"{100 * n / max(1, total):5.1f}%  {k}")
print("top vanilla frames:")
for k, n in mc.most_common(8):
    print(f"{100 * n / max(1, total):5.1f}%  {k}")
os.remove(out)
