#!/usr/bin/env python3
"""Builds a Prism Launcher instance zip of the Nxile pack for the owner to play-test on Vega (run on altair, python3 -I).

Mods: the altair test client's packwiz-installed mods (the whole pack, client mods included) with the Nxile jar
replaced by the given one, plus any extra jars (e.g. a mod on trial and its dependencies). Config, kubejs and
resource packs: the given pack folder (nxile/pack, copied over). No saves, logs, caches or test options.
Usage: play_instance.py <name> <game dir with mods/> <pack dir> <nxile jar> <out zip> [extra jar ...]
JOIN=host:port in the environment: the instance joins that server when it starts.
"""
import json
import os
import sys
import uuid
import zipfile

name, game, pack, nxile_jar, out = sys.argv[1:6]
extras = sys.argv[6:]

MMC = {"formatVersion": 1, "components": [
    {"uid": "org.lwjgl3", "version": "3.3.3", "dependencyOnly": True, "cachedName": "LWJGL 3", "cachedVersion": "3.3.3", "cachedVolatile": True},
    {"uid": "net.minecraft", "version": "1.21.1", "important": True, "cachedName": "Minecraft", "cachedVersion": "1.21.1",
     "cachedRequires": [{"uid": "org.lwjgl3", "suggests": "3.3.3"}]},
    {"uid": "net.neoforged", "version": "21.1.268", "cachedName": "NeoForge", "cachedVersion": "21.1.268",
     "cachedRequires": [{"uid": "net.minecraft", "equals": "1.21.1"}]}]}
CFG = f"""[General]
InstanceType=OneSix
name={name}
ConfigVersion=1.3
OverrideMemory=true
MinMemAlloc=2048
MaxMemAlloc=12288
OverrideJavaArgs=true
JvmArgs="-XX:+UseG1GC -Dorg.lwjgl.system.allocator=system"
uuid={uuid.uuid4().hex}
AutomaticJava=true
"""
if os.environ.get("JOIN"):
    CFG += f"JoinServerOnLaunch=true\nJoinServerOnLaunchAddress={os.environ['JOIN']}\n"

root = name + "/"
n_mods = 0
with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED, allowZip64=True) as z:
    z.writestr(root + "instance.cfg", CFG)
    z.writestr(root + "mmc-pack.json", json.dumps(MMC, indent=4))
    mods = os.path.join(game, "mods")
    for f in sorted(os.listdir(mods)):
        if f.endswith(".jar") and not f.startswith("nxile-"):
            z.write(os.path.join(mods, f), root + "minecraft/mods/" + f)
            n_mods += 1
    for j in [nxile_jar] + extras:
        z.write(j, root + "minecraft/mods/" + os.path.basename(j))
        n_mods += 1
    for top in ("config", "kubejs", "resourcepacks"):
        for d, _, files in os.walk(os.path.join(pack, top)):
            for f in files:
                if f.endswith(".pw.toml"):
                    continue
                p = os.path.join(d, f)
                z.write(p, root + "minecraft/" + os.path.relpath(p, pack).replace(os.sep, "/"))
    rp = os.path.join(game, "resourcepacks")   # packwiz-downloaded resource packs
    for f in sorted(os.listdir(rp)) if os.path.isdir(rp) else []:
        if f.endswith(".zip"):
            z.write(os.path.join(rp, f), root + "minecraft/resourcepacks/" + f)
    for d in ("shaderpacks", "saves"):
        z.writestr(root + "minecraft/" + d + "/", "")
print(f"{out}: {n_mods} mods, {os.path.getsize(out) // 1048576} MB")
