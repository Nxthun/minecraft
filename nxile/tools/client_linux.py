#!/usr/bin/env python3
"""Nxile copy of megapack/tools/client_linux.py (Dec 6 2026). Run with NX_NEOFORGE=<pack version> NX_DISPLAY=79,
from ~/nxile-test/lclient. Game folder = packwiz client install of nxile/pack.

Offline test client for the NxEterna pack on altair (Linux counterpart of tools/client.py; stdlib only).

Runs ON altair. A real NeoForge client is started WITHOUT a launcher and WITHOUT a Microsoft account (offline
identity) on a private virtual display (Xvfb :77, 1280x720x24) and rendered on the RTX 3090 through VirtualGL's
EGL back end (vglrun -d egl). Input goes through xdotool, screenshots through ImageMagick import, both on that
display only. Everything lives under the folder this script is in (~/nxeterna-staging/lclient):
  game/    the game directory (mods, config, kubejs, resourcepacks, options.txt; logs end up here)
  cache/   libraries, versions, assets (official downloads only, 2 MB/s, sha1 checked), install.log
  run/     client.pid, xvfb.pid, launch state, client.out, command line
  shots/   screenshots given as a bare file name
Every process is started with `nice -n 19 ionice -c3`: the live server is on this machine.

Use from the Windows PC (Vega):
  one-time content copy, from C:\\claude\\megapack\\work\\v22\\client (Git Bash; shader packs are left out):
    tar -cf - mods config kubejs resourcepacks options.txt | ssh altair "tar -xf - -C ~/nxeterna-staging/lclient/game"
  deploy this tool:   scp C:\\claude\\megapack\\tools\\client_linux.py altair:nxeterna-staging/lclient/
  then every command is:  ssh altair "python3 ~/nxeterna-staging/lclient/client_linux.py <command> ..."
    install [--max-fps 30]             downloads Minecraft 1.21.1 + NeoForge + Linux libraries + assets (first run
                                       ~10 min at 2 MB/s), then prepares game/: test options, shaders off,
                                       shaderpacks/ and Crash Assistant removed
    launch --name NxTest1 [--server 127.0.0.1:25891] [--xmx 6G] [--render gpu|software]
                                       refuses when more than 20 GB of VRAM is in use, when a client is already
                                       running, and for any server that is not loopback or is the live port 25580
    wait-title [--timeout 900]         loading finished (title screen, or "Connecting to" with --server)
    wait-ready [--timeout 120] [--settle 3]  no Loading terrain screen (after joins and dimension changes)
    wait-joined [--timeout 600]        the client is in a world (and stayed connected --stable seconds)
    screenshot title.png               -> ~/nxeterna-staging/lclient/shots/title.png (absolute paths are kept)
    key E | key ESC | key F3 | key text:hello | key F3+B | key W --hold 2
    click 0.5 0.45 [--button right] [--double] [--shift] [--hover] [--no-move]   (fractions of the game window)
    status                             running/stopped, PID, RAM, renderer line from the log
    stop                               closes the client, then this tool's Xvfb
  fetch a screenshot:
    scp altair:nxeterna-staging/lclient/shots/title.png C:\\claude\\megapack\\reports\\look\\linux-client\\

`stop` only ever signals the PID recorded in run/client.pid (checked: its working directory is game/) and the Xvfb
recorded in run/xvfb.pid (checked: it is an Xvfb on this tool's display). Nothing else on the machine is touched.
One test client at a time; the gate server is not started or stopped by this tool.
"""
import argparse
import fnmatch
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import zipfile

ROOT = os.environ.get("NX_LCLIENT") or os.path.dirname(os.path.abspath(__file__))
GAME = os.path.join(ROOT, "game")
CACHE = os.path.join(ROOT, "cache")
MCCLIENT = os.path.join(CACHE, "mcclient")       # launcher-style root: libraries/, versions/, natives/
LIBS = os.path.join(MCCLIENT, "libraries")
ASSETS = os.path.join(CACHE, "assets")
RUN = os.path.join(ROOT, "run")
SHOTS = os.path.join(ROOT, "shots")
DL_LOG = os.path.join(ROOT, "downloads.log")
INSTALL_LOG = os.path.join(CACHE, "install.log")
JAVA = os.environ.get("NX_JAVA") or "/usr/bin/java"
MC = "1.21.1"
NEO = os.environ.get("NX_NEOFORGE") or "21.1.266"
VID = f"neoforge-{NEO}"
INSTALLER = os.path.join(CACHE, f"neoforge-{NEO}-installer.jar")
DISP = os.environ.get("NX_DISPLAY") or "77"       # this tool's own X display number
SCREEN = "1280x720"
# Test processes are also pinned to three physical cores (CPUs 7-9 and their siblings 17-19 on altair's i9-10850K):
# unpinned, a client plus the gate took the live server from 34 to 56 ms per tick with four players on (2026-12-01).
NICE = ["nice", "-n", "19", "ionice", "-c3", "taskset", "-c", os.environ.get("NX_TEST_CPUS", "7-9,17-19")]
RATE = "2000k"                                    # download cap: the owner plays on this connection
VRAM_LIMIT_MIB = 20000
LIVE_PORT = 25580
UA = "pack-test-client/1.0"
PIDFILE = os.path.join(RUN, "client.pid")
XPIDFILE = os.path.join(RUN, "xvfb.pid")
STATE = os.path.join(RUN, "client_launch.json")

ALLOWED_HOSTS = ("https://libraries.minecraft.net/", "https://maven.neoforged.net/", "https://piston-meta.mojang.com/",
                 "https://piston-data.mojang.com/", "https://resources.download.minecraft.net/")
MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

TITLE_PATTERNS = [r"Game took [\d.]+ seconds to start", r"Connecting to [\w.\-]+, \d+"]
CONNECT_PATTERN = r"Connecting to [\w.\-]+, \d+"
JOIN_PATTERNS = [r"\]: (\[System\] )?\[CHAT\] ", r"ChunkBuilder/\]: Started \d+ worker threads", r"Loaded \d+ advancements"]
DISCONNECT_PATTERNS = [r"Client disconnected with reason", r"Exception caught in connection", r"Failed encoding custom payload",
                       r"Couldn't connect to server"]
RENDERER_PATTERNS = [r"GL info: .*", r"OpenGL Renderer: .*", r"Renderer: .*GL.*"]
TS_RE = re.compile(r"^\[(\d\d\w{3}\d{4} \d\d:\d\d:\d\d)\.(\d{3})\]")

# Test-only options laid over the copied options.txt: windowed, keeps rendering unfocused, silent, low frame cap
# (the frame cap keeps the load on altair down; it is not what players get).
TEST_OPTIONS = {"fullscreen": "false", "pauseOnLostFocus": "false", "onboardAccessibility": "false",
                "skipMultiplayerWarning": "true", "joinedFirstServer": "true", "tutorialStep": "none",
                "narrator": "0", "realmsNotifications": "false", "soundCategory_master": "0.0",
                "enableVsync": "false"}


# ---------------------------------------------------------------- small helpers
def sha1_of(path):
    h = hashlib.sha1()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def log_download(url, dest, size, sha1):
    with open(DL_LOG, "a", encoding="utf8") as f:
        f.write(f"{time.strftime('%Y-%m-%d %H:%M:%S')}\t{url}\t{dest}\t{size}\t{sha1}\n")


def curl_batch(items, what):
    """items: (url, dest, sha1 or None). ONE curl process, one transfer at a time, capped at 2 MB/s, official hosts
    only. Each file lands as dest.part and is renamed only after its sha1 matched (when the manifest gives one)."""
    todo = [(u, d, s) for u, d, s in items if not os.path.exists(d)]
    if not todo:
        return 0
    for u, _, _ in todo:
        if not u.startswith(ALLOWED_HOSTS):
            sys.exit(f"refusing download from non-official host: {u}")
    os.makedirs(RUN, exist_ok=True)
    cfg = os.path.join(RUN, "curl-batch.cfg")
    with open(cfg, "w", encoding="utf8") as f:
        for u, d, _ in todo:
            os.makedirs(os.path.dirname(d), exist_ok=True)
            q = (d + ".part").replace("\\", "\\\\").replace('"', '\\"')
            f.write(f'url = "{u}"\noutput = "{q}"\n')
    print(f"[download] {what}: {len(todo)} file(s) at <= 2 MB/s ...", flush=True)
    subprocess.run(NICE + ["curl", "-sS", "--fail", "--proto", "=https", "--limit-rate", RATE, "--retry", "3",
                           "--retry-delay", "2", "--connect-timeout", "30", "-A", UA, "-K", cfg])
    total = 0
    for u, d, s in todo:
        part = d + ".part"
        if not os.path.exists(part):
            sys.exit(f"download failed: {u}")
        got = sha1_of(part)
        if s and got != s:
            os.remove(part)
            sys.exit(f"sha1 mismatch for {u}: got {got}, manifest says {s}")
        os.replace(part, d)
        size = os.path.getsize(d)
        total += size
        log_download(u, d, size, got if s else got + " (no manifest hash)")
    os.remove(cfg)
    print(f"[download] {what}: {len(todo)} file(s), {total / 1e6:.1f} MB, sha1 ok", flush=True)
    return total


def read_int(path):
    try:
        return int(open(path).read().strip())
    except Exception:
        return None


def read_state():
    try:
        return json.load(open(STATE, encoding="utf8"))
    except Exception:
        return {}


def proc_cmdline(pid):
    try:
        return open(f"/proc/{pid}/cmdline", "rb").read().decode("utf8", "replace").split("\0")
    except OSError:
        return []


def client_alive(pid):
    """True only for a live process whose working directory is OUR game folder (never a stranger with a reused PID)."""
    if not pid:
        return False
    try:
        return os.readlink(f"/proc/{pid}/cwd") == os.path.realpath(GAME)
    except OSError:
        return False


def xvfb_alive(pid):
    c = proc_cmdline(pid) if pid else []
    return bool(c) and os.path.basename(c[0]) == "Xvfb" and f":{DISP}" in c


def need_pid():
    pid = read_int(PIDFILE)
    if not client_alive(pid):
        sys.exit(f"client is not running (no live PID recorded in {PIDFILE})")
    return pid


def xenv():
    e = dict(os.environ, DISPLAY=f":{DISP}")
    e.pop("WAYLAND_DISPLAY", None)
    e.pop("XAUTHORITY", None)
    return e


def xdo(*args, check=True):
    r = subprocess.run(["xdotool", *[str(a) for a in args]], env=xenv(), capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f"xdotool {' '.join(str(a) for a in args)}: {r.stderr.strip()}")
    return r.stdout.strip()


# ---------------------------------------------------------------- runtime (Minecraft, NeoForge, libraries, assets)
def rules_ok(rules):
    if not rules:
        return True
    ok = False
    for r in rules:
        match = True
        o = r.get("os") or {}
        if "name" in o and o["name"] != "linux":
            match = False
        if "arch" in o and o["arch"] not in ("x86_64", "x64", "amd64"):
            match = False
        if "features" in r:
            match = False
        if match:
            ok = r["action"] == "allow"
    return ok


def load_version(vid):
    j = json.load(open(os.path.join(MCCLIENT, "versions", vid, vid + ".json"), encoding="utf8"))
    if "inheritsFrom" in j:
        base = load_version(j["inheritsFrom"])
        merged = dict(base)
        merged.update({k: v for k, v in j.items() if k not in ("libraries", "arguments")})
        merged["libraries"] = base["libraries"] + j["libraries"]
        a, b = base.get("arguments", {}), j.get("arguments", {})
        merged["arguments"] = {"jvm": a.get("jvm", []) + b.get("jvm", []), "game": a.get("game", []) + b.get("game", [])}
        return merged
    return j


def maven_path(coord):
    """group:artifact:version[:classifier][@ext] -> path under libraries/."""
    ext = "jar"
    if "@" in coord:
        coord, ext = coord.split("@", 1)
    p = coord.split(":")
    name = f"{p[1]}-{p[2]}" + (f"-{p[3]}" if len(p) > 3 else "") + "." + ext
    return os.path.join(LIBS, *p[0].split("."), p[1], p[2], name)


def lib_items(libraries):
    """(url, dest, sha1) for every library the rules allow on Linux; entries without a URL ship inside the installer."""
    out, seen = [], set()
    for lib in libraries:
        if not rules_ok(lib.get("rules")):
            continue
        art = (lib.get("downloads") or {}).get("artifact")
        if not art:
            continue
        dest = os.path.join(LIBS, *art["path"].split("/"))
        if dest in seen:
            continue
        seen.add(dest)
        if art.get("url"):
            out.append((art["url"], dest, art.get("sha1")))
        elif not os.path.exists(dest):
            sys.exit(f"library without a download URL is missing: {art['path']}")
    return out


def run_processors(profile, vanilla):
    """The NeoForge installer's client processors, run here instead of by the installer so that the one download
    among them (Mojang's client mappings) goes through the rate-limited, hash-checked curl path."""
    client_jar = os.path.join(MCCLIENT, "versions", MC, MC + ".jar")
    tmp = os.path.join(CACHE, "installer-data")
    os.makedirs(tmp, exist_ok=True)
    data = {"SIDE": "client", "MINECRAFT_JAR": client_jar, "MINECRAFT_VERSION": MC, "ROOT": MCCLIENT,
            "INSTALLER": INSTALLER, "LIBRARY_DIR": LIBS}
    with zipfile.ZipFile(INSTALLER) as z:
        for k, v in (profile.get("data") or {}).items():
            v = v["client"]
            if v.startswith("[") and v.endswith("]"):
                data[k] = maven_path(v[1:-1])
            elif v.startswith("'") and v.endswith("'"):
                data[k] = v[1:-1]
            else:
                dst = os.path.join(tmp, os.path.basename(v))
                with z.open(v.lstrip("/")) as src, open(dst, "wb") as f:
                    shutil.copyfileobj(src, f)
                data[k] = dst

    def sub(s):
        if s.startswith("[") and s.endswith("]"):
            return maven_path(s[1:-1])
        if s.startswith("'") and s.endswith("'"):
            return s[1:-1]
        return re.sub(r"\{(\w+)\}", lambda m: data[m.group(1)], s)

    procs = [p for p in profile.get("processors", []) if "sides" not in p or "client" in p["sides"]]
    with open(INSTALL_LOG, "a", encoding="utf8") as log:
        for i, p in enumerate(procs, 1):
            args = [sub(a) for a in p["args"]]
            outs = {sub(k): sub(v) for k, v in (p.get("outputs") or {}).items()}
            if outs and all(os.path.exists(k) and sha1_of(k) == v for k, v in outs.items()):
                continue
            task = args[args.index("--task") + 1] if "--task" in args else ""
            if task == "DOWNLOAD_MOJMAPS":
                out = args[args.index("--output") + 1]
                m = vanilla["downloads"]["client_mappings"]
                curl_batch([(m["url"], out, m["sha1"])], "client mappings (Mojang)")
                continue
            jar = maven_path(p["jar"])
            with zipfile.ZipFile(jar) as z:
                mf = z.read("META-INF/MANIFEST.MF").decode("utf8", "replace").replace("\r\n ", "").replace("\n ", "")
            main = re.search(r"^Main-Class:\s*(\S+)", mf, re.M).group(1)
            cp = ":".join([jar] + [maven_path(c) for c in p.get("classpath", [])])
            print(f"[install] processor {i}/{len(procs)}: {os.path.basename(jar)} {task}", flush=True)
            log.write(f"\n=== processor {i}: {main} {' '.join(args)}\n")
            log.flush()
            r = subprocess.run(NICE + [JAVA, "-cp", cp, main] + args, cwd=MCCLIENT, stdout=log, stderr=subprocess.STDOUT)
            if r.returncode != 0:
                sys.exit(f"processor {i} failed (exit {r.returncode}); see {INSTALL_LOG}")
            for k, v in outs.items():
                if not os.path.exists(k) or sha1_of(k) != v:
                    sys.exit(f"processor {i} output does not match the installer's hash: {k}")


def install_runtime():
    os.makedirs(MCCLIENT, exist_ok=True)
    vdir = os.path.join(MCCLIENT, "versions", MC)
    vjson = os.path.join(vdir, MC + ".json")
    if not os.path.exists(vjson):
        man = os.path.join(CACHE, "version_manifest_v2.json")
        if os.path.exists(man):
            os.remove(man)
        curl_batch([(MANIFEST_URL, man, None)], "Mojang version manifest")
        ent = [v for v in json.load(open(man, encoding="utf8"))["versions"] if v["id"] == MC][0]
        curl_batch([(ent["url"], vjson, ent["sha1"])], f"Minecraft {MC} version json")
    vanilla = json.load(open(vjson, encoding="utf8"))
    c = vanilla["downloads"]["client"]
    curl_batch([(c["url"], os.path.join(vdir, MC + ".jar"), c["sha1"])], f"Minecraft {MC} client jar")
    if not os.path.exists(INSTALLER):
        base = f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{NEO}/neoforge-{NEO}-installer.jar"
        sidecar = INSTALLER + ".sha1"
        if os.path.exists(sidecar):
            os.remove(sidecar)
        curl_batch([(base + ".sha1", sidecar, None)], "NeoForge installer sha1")
        curl_batch([(base, INSTALLER, open(sidecar).read().split()[0].strip())], f"NeoForge {NEO} installer")
    with zipfile.ZipFile(INSTALLER) as z:
        profile = json.loads(z.read("install_profile.json"))
        nvdir = os.path.join(MCCLIENT, "versions", VID)
        os.makedirs(nvdir, exist_ok=True)
        with open(os.path.join(nvdir, VID + ".json"), "wb") as f:
            f.write(z.read("version.json"))
        for n in z.namelist():      # artifacts the installer carries itself
            if n.startswith("maven/") and not n.endswith("/"):
                dst = os.path.join(LIBS, *n.split("/")[1:])
                if not os.path.exists(dst):
                    os.makedirs(os.path.dirname(dst), exist_ok=True)
                    with z.open(n) as src, open(dst, "wb") as f:
                        shutil.copyfileobj(src, f)
    j = load_version(VID)
    curl_batch(lib_items(profile.get("libraries", [])), "installer tool libraries")
    curl_batch(lib_items(j["libraries"]), "game libraries (Linux)")
    run_processors(profile, vanilla)
    os.makedirs(os.path.join(MCCLIENT, "natives"), exist_ok=True)
    open(os.path.join(MCCLIENT, f".installed-{VID}"), "w").write(time.strftime("%Y-%m-%d %H:%M:%S"))
    return j


def install_assets(j):
    idx_id = j["assetIndex"]["id"]
    marker = os.path.join(ASSETS, f".complete-{idx_id}")
    if os.path.exists(marker):
        return
    idx = os.path.join(ASSETS, "indexes", idx_id + ".json")
    curl_batch([(j["assetIndex"]["url"], idx, j["assetIndex"].get("sha1"))], f"asset index {idx_id}")
    hashes = sorted({o["hash"] for o in json.load(open(idx, encoding="utf8"))["objects"].values()})
    curl_batch([(f"https://resources.download.minecraft.net/{h[:2]}/{h}", os.path.join(ASSETS, "objects", h[:2], h), h)
                for h in hashes], f"assets ({len(hashes)} objects)")
    open(marker, "w").write(time.strftime("%Y-%m-%d %H:%M:%S"))


def classpath(j):
    cp, seen = [], set()
    for lib in j["libraries"]:
        if not rules_ok(lib.get("rules")):
            continue
        art = (lib.get("downloads") or {}).get("artifact")
        if not art:
            continue
        p = os.path.join(LIBS, *art["path"].split("/"))
        if os.path.basename(p) in seen:
            continue
        seen.add(os.path.basename(p))
        if not os.path.exists(p):
            sys.exit(f"library missing (run install): {p}")
        cp.append(p)
    return cp


def offline_uuid(name):
    b = bytearray(hashlib.md5(("OfflinePlayer:" + name).encode("utf8")).digest())
    b[6] = (b[6] & 0x0F) | 0x30
    b[8] = (b[8] & 0x3F) | 0x80
    h = bytes(b).hex()
    return f"{h[:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:]}"


def build_cmd(name, server, xmx, size):
    if not os.path.exists(os.path.join(MCCLIENT, f".installed-{VID}")):
        sys.exit("runtime not installed (run install first)")
    j = load_version(VID)
    idx_id = j["assetIndex"]["id"]
    if not os.path.exists(os.path.join(ASSETS, f".complete-{idx_id}")):
        sys.exit("assets not installed (run install first)")
    cp = classpath(j)
    vars_ = {
        "${auth_player_name}": name, "${version_name}": VID, "${game_directory}": GAME,
        "${assets_root}": ASSETS, "${assets_index_name}": idx_id, "${auth_uuid}": offline_uuid(name),
        "${auth_access_token}": "0", "${clientid}": "0", "${auth_xuid}": "0", "${user_type}": "legacy",
        "${version_type}": "release", "${launcher_name}": "nxile-test", "${launcher_version}": "1",
        "${natives_directory}": os.path.join(MCCLIENT, "natives"), "${library_directory}": LIBS,
        "${classpath_separator}": ":",
        # NeoForge supplies its own patched Minecraft; the vanilla client jar stays off the classpath.
        "${classpath}": ":".join(cp),
    }

    def expand(args):
        out = []
        for a in args:
            if isinstance(a, dict):
                if not rules_ok(a.get("rules")):
                    continue
                v = a["value"]
                a = v if isinstance(v, list) else [v]
            else:
                a = [a]
            for s in a:
                for k, v in vars_.items():
                    s = s.replace(k, v)
                out.append(s)
        return out

    jvm = expand(j["arguments"]["jvm"])
    game = expand(j["arguments"]["game"])
    if server:
        game += ["--quickPlayMultiplayer", server]
    w, h = size.lower().split("x")
    game += ["--width", w, "--height", h]
    heap = ["-Xms2G", f"-Xmx{xmx}", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50", "-XX:+ParallelRefProcEnabled",
            "-Xlog:gc:file=logs/gc-client.log:time,uptime"]
    return [JAVA] + heap + jvm + [j["mainClass"]] + game


# ---------------------------------------------------------------- install
def patch_options(text, overrides):
    seen, out = set(), []
    for line in text.splitlines():
        k = line.split(":", 1)[0]
        if k in overrides:
            line = f"{k}:{overrides[k]}"
            seen.add(k)
        out.append(line)
    out += [f"{k}:{v}" for k, v in overrides.items() if k not in seen]
    return "\n".join(out) + "\n"


def prepare_game(max_fps):
    """Test settings for the copied game folder: windowed, silent, shaders off, no shader packs, no Crash Assistant."""
    mods = os.path.join(GAME, "mods")
    if not os.path.isdir(mods):
        sys.exit(f"no mods in {GAME}: copy mods, config, kubejs, resourcepacks and options.txt there first (see --help)")
    dropped = []
    for f in sorted(os.listdir(mods)):
        if fnmatch.fnmatch(f, "CrashAssistant-*.jar"):   # its helper process opens dialogs; client-only mod
            os.remove(os.path.join(mods, f))
            dropped.append(f)
    sp = os.path.join(GAME, "shaderpacks")
    if os.path.isdir(sp):
        shutil.rmtree(sp)
        dropped.append("shaderpacks/")
    opt = os.path.join(GAME, "options.txt")
    text = open(opt, encoding="utf8").read() if os.path.exists(opt) else "version:3955\n"
    over = dict(TEST_OPTIONS, maxFps=str(max_fps))
    open(opt, "w", encoding="utf8").write(patch_options(text, over))
    iris = os.path.join(GAME, "config", "iris.properties")
    lines = open(iris, encoding="utf8").read().splitlines() if os.path.exists(iris) else []
    lines = [l for l in lines if not l.startswith(("enableShaders=", "shaderPack="))] + ["enableShaders=false"]
    os.makedirs(os.path.dirname(iris), exist_ok=True)
    open(iris, "w", encoding="utf8").write("\n".join(lines) + "\n")
    n = len([f for f in os.listdir(mods) if f.endswith(".jar")])
    print(f"[install] game folder ready: {n} mods, shaders off, maxFps {max_fps}" + (f", removed {', '.join(dropped)}" if dropped else ""))


def cmd_install(a):
    for d in (CACHE, RUN, SHOTS, GAME):
        os.makedirs(d, exist_ok=True)
    if client_alive(read_int(PIDFILE)):
        sys.exit("client is running; stop it before install")
    j = install_runtime()
    install_assets(j)
    print(f"[install] runtime ready: {VID}, {len(classpath(j))} libraries on the class path, asset index {j['assetIndex']['id']}")
    prepare_game(a.max_fps)


# ---------------------------------------------------------------- display, launch, wait, stop
def vram_used_mib():
    r = subprocess.run(["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        sys.exit("nvidia-smi failed; not launching: " + r.stderr.strip()[:200])
    return max(int(x) for x in r.stdout.split())


def ensure_xvfb():
    pid = read_int(XPIDFILE)
    sock = f"/tmp/.X11-unix/X{DISP}"
    if xvfb_alive(pid):
        return pid
    if os.path.exists(sock) or os.path.exists(f"/tmp/.X{DISP}-lock"):
        sys.exit(f"display :{DISP} exists but was not started by this tool; not touching it (set NX_DISPLAY to another number)")
    log = open(os.path.join(RUN, "xvfb.log"), "wb")
    p = subprocess.Popen(NICE + ["Xvfb", f":{DISP}", "-screen", "0", SCREEN + "x24", "-nolisten", "tcp"],
                         stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
    open(XPIDFILE, "w").write(str(p.pid))
    for _ in range(50):
        if os.path.exists(sock):
            return p.pid
        if p.poll() is not None:
            break
        time.sleep(0.1)
    sys.exit(f"Xvfb did not start on :{DISP}; see {RUN}/xvfb.log")


def stop_xvfb():
    pid = read_int(XPIDFILE)
    if xvfb_alive(pid):
        os.kill(pid, signal.SIGTERM)
        for _ in range(50):
            if not xvfb_alive(pid):
                break
            time.sleep(0.1)
        print(f"[stop] own Xvfb {pid} on :{DISP} stopped")
    if os.path.exists(XPIDFILE):
        os.remove(XPIDFILE)


def cmd_launch(a):
    if not os.path.isdir(os.path.join(GAME, "mods")):
        sys.exit("no game folder (copy the content and run install first)")
    old = read_int(PIDFILE)
    if client_alive(old):
        sys.exit(f"client already running (pid {old}); stop it first")
    if not re.fullmatch(r"[A-Za-z0-9_]{3,16}", a.name):
        sys.exit("offline name must be 3-16 characters of A-Z a-z 0-9 _")
    if a.server:
        m = re.fullmatch(r"(127\.0\.0\.1|localhost)(?::(\d+))?", a.server)
        if not m:
            sys.exit("--server must be 127.0.0.1:<port> (offline test identity; never a public address)")
        if int(m.group(2) or 25565) == LIVE_PORT:
            sys.exit(f"refusing port {LIVE_PORT}: that is the LIVE server")
    used = vram_used_mib()
    if used > VRAM_LIMIT_MIB:
        sys.exit(f"not launching: {used} MiB of VRAM in use (limit {VRAM_LIMIT_MIB})")
    cmd = build_cmd(a.name, a.server, a.xmx, SCREEN)
    os.makedirs(os.path.join(GAME, "logs"), exist_ok=True)
    for n in ("latest.log", "debug.log", "gc-client.log"):
        p = os.path.join(GAME, "logs", n)
        if os.path.exists(p):
            os.replace(p, os.path.join(GAME, "logs", f"prev-{int(time.time())}-{n}"))
    xpid = ensure_xvfb()
    env = xenv()
    if a.render == "gpu":
        wrap = ["vglrun", "-d", "egl"]       # VirtualGL: GLX calls rendered off screen on the NVIDIA EGL device
    else:
        wrap = []                            # Mesa llvmpipe inside Xvfb
        env.update(LIBGL_ALWAYS_SOFTWARE="1", __GLX_VENDOR_LIBRARY_NAME="mesa")
    out = open(os.path.join(RUN, "client.out"), "wb")
    t0 = time.time()
    # nice, ionice and vglrun all exec their command, so this PID becomes the java process itself
    p = subprocess.Popen(NICE + wrap + cmd, cwd=GAME, env=env, stdin=subprocess.DEVNULL, stdout=out,
                         stderr=subprocess.STDOUT, start_new_session=True)
    open(PIDFILE, "w").write(str(p.pid))
    json.dump({"pid": p.pid, "t0": t0, "name": a.name, "server": a.server, "xmx": a.xmx, "render": a.render,
               "display": f":{DISP}", "xvfb_pid": xpid, "vram_used_before_mib": used}, open(STATE, "w"), indent=1)
    open(os.path.join(RUN, "client_cmd.txt"), "w", encoding="utf8").write("\n".join(NICE + wrap + cmd))
    print(f"[launch] started pid {p.pid} name={a.name} xmx={a.xmx} render={a.render} display=:{DISP} "
          f"server={a.server or '-'} (VRAM in use before: {used} MiB)", flush=True)


def _line_time(line, fallback):
    m = TS_RE.match(line)
    if not m:
        return fallback
    try:
        return time.mktime(time.strptime(m.group(1), "%d%b%Y %H:%M:%S")) + int(m.group(2)) / 1000.0
    except ValueError:
        return fallback


def find_event(patterns, last=False):
    """First (or last) log line matching any pattern -> (epoch seconds, line) or None."""
    hit = None
    try:
        with open(os.path.join(GAME, "logs", "latest.log"), encoding="utf8", errors="replace") as f:
            for line in f:
                for p in patterns:
                    if re.search(p, line):
                        hit = (_line_time(line, time.time()), line.strip())
                        if not last:
                            return hit
    except FileNotFoundError:
        pass
    return hit


def wait_event(patterns, timeout, fail_patterns=()):
    st = read_state()
    pid, t0 = st.get("pid"), st.get("t0", time.time())
    end = time.time() + timeout
    while True:
        ev = find_event(patterns)
        if ev:
            return ev, t0
        lost = find_event(fail_patterns) if fail_patterns else None
        if lost:    # refused before ever getting in (mod or registry mismatch, server not up)
            print(f"[wait] DISCONNECTED before joining: {lost[1][-400:]}")
            sys.exit(4)
        if not client_alive(pid):
            cr = os.path.join(GAME, "crash-reports")
            crashes = sorted(os.listdir(cr)) if os.path.isdir(cr) else []
            print("[wait] client process exited" + (f"; newest crash report: {crashes[-1]}" if crashes else "")
                  + f"; see {RUN}/client.out")
            sys.exit(2)
        if time.time() > end:
            print(f"[wait] TIMEOUT after {timeout}s")
            sys.exit(3)
        time.sleep(0.5)


def cmd_wait_title(a):
    (ts, line), t0 = wait_event(TITLE_PATTERNS, a.timeout)
    print(f"[wait-title] loading finished {ts - t0:.1f}s after launch: {line[-120:]}")


def cmd_wait_joined(a):
    (ts, line), t0 = wait_event(JOIN_PATTERNS, a.timeout, DISCONNECT_PATTERNS)
    con = find_event([CONNECT_PATTERN])
    extra = f", {ts - con[0]:.1f}s after connect" if con else ""
    wait = ts + a.stable - time.time()   # a join followed by an immediate kick is not a join
    if wait > 0:
        time.sleep(wait)
    lost = find_event(DISCONNECT_PATTERNS)
    if lost:
        print(f"[wait-joined] DISCONNECTED after joining: {lost[1][-300:]}")
        sys.exit(4)
    print(f"[wait-joined] in world {ts - t0:.1f}s after launch{extra}: {line[-120:]}")


def proc_mem_mib(pid):
    out = {}
    try:
        for line in open(f"/proc/{pid}/status"):
            if line.startswith(("VmRSS:", "VmHWM:")):
                out[line.split(":")[0]] = round(int(line.split()[1]) / 1024)
    except OSError:
        pass
    return out


def cmd_status(a):
    pid = read_int(PIDFILE)
    if not client_alive(pid):
        print("stopped", pid, f"(own Xvfb on :{DISP}: {'running' if xvfb_alive(read_int(XPIDFILE)) else 'not running'})")
        return
    st = read_state()
    m = proc_mem_mib(pid)
    print(f"running pid {pid} name={st.get('name')} server={st.get('server') or '-'} render={st.get('render')} "
          f"display=:{DISP} up {time.time() - st.get('t0', time.time()):.0f}s "
          f"RSS {m.get('VmRSS', '?')} MiB (peak {m.get('VmHWM', '?')} MiB)")
    for pat in RENDERER_PATTERNS:
        ev = find_event([pat])
        if ev:
            print("renderer:", re.search(pat, ev[1]).group(0)[:200])
            break
    else:
        print("renderer: not logged yet")


def cmd_stop(a):
    pid = read_int(PIDFILE)
    if not client_alive(pid):
        print("[stop] client not running")
    else:
        t = time.time()
        if not a.force:
            # SIGTERM runs the JVM's shutdown hooks (there is no window manager here to deliver a close request).
            os.killpg(pid, signal.SIGTERM)           # the client is the leader of its own process group
            end = t + a.wait
            while time.time() < end and client_alive(pid):
                time.sleep(0.5)
        if client_alive(pid):
            os.killpg(pid, signal.SIGKILL)
            time.sleep(1)
            print(f"[stop] force-killed own pid {pid}")
        else:
            print(f"[stop] client {pid} exited in {time.time() - t:.1f}s")
    if os.path.exists(PIDFILE):
        os.remove(PIDFILE)
    if not a.keep_display:
        stop_xvfb()


# ---------------------------------------------------------------- window, input, capture (xdotool / import)
def find_window(pid):
    """The game window on our display: largest visible window of our PID, else largest one titled Minecraft."""
    best = None
    for query in (["--pid", pid], ["--name", "Minecraft"]):
        ids = xdo("search", "--onlyvisible", *query, check=False).split()
        for w in ids:
            g = geometry(w)
            if g and (best is None or g[2] * g[3] > best[1]):
                best = (w, g[2] * g[3])
        if best:
            return best[0]
    return None


def geometry(wid):
    out = xdo("getwindowgeometry", "--shell", wid, check=False)
    d = dict(l.split("=", 1) for l in out.splitlines() if "=" in l)
    try:
        return int(d["X"]), int(d["Y"]), int(d["WIDTH"]), int(d["HEIGHT"])
    except (KeyError, ValueError):
        return None


def need_window():
    wid = find_window(need_pid())
    if not wid:
        raise RuntimeError(f"no visible game window on :{DISP} yet")
    return wid


def focus(wid):
    # No window manager on this display: set the input focus directly. Bounce it through the root window first:
    # the game only takes mouse buttons once GLFW has seen a FocusIn, and setting focus to the already-focused
    # window sends none (clicks were silently ignored while keys still worked).
    root = subprocess.run(["xdotool", "search", "--maxdepth", "0", ""], env=xenv(), capture_output=True, text=True).stdout.split()
    if root:
        xdo("windowfocus", root[0], check=False)
        time.sleep(0.15)
    xdo("windowfocus", wid, check=False)
    time.sleep(0.2)


def cmd_screenshot(a):
    path = a.file if os.path.isabs(a.file) else os.path.join(SHOTS, a.file)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    wid = need_window()
    time.sleep(0.4)
    r = subprocess.run(["import", "-display", f":{DISP}", "-window", wid, path], env=xenv(), capture_output=True, text=True)
    if r.returncode != 0 or not os.path.exists(path):
        sys.exit("screenshot failed: " + r.stderr.strip()[:300])
    g = geometry(wid)
    print(f"[screenshot] saved {path} ({g[2]}x{g[3]})")


LOADING_BOX = (500, 200, 780, 245)   # where "Loading terrain..." sits at 1280x720, GUI scale as installed


def loading_screen(path):
    """True if the screenshot shows the Loading terrain screen (white glyphs with dark shadows matching loading_ref.png)."""
    from PIL import Image
    ref = Image.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "loading_ref.png")).convert("L")
    img = Image.open(path).convert("L")
    if img.size != (1280, 720):
        return False
    img = img.crop(LOADING_BOX)
    mask = [(x, y) for y in range(ref.height) for x in range(ref.width) if ref.getpixel((x, y)) > 200]
    ms = set(mask)
    white = sum(1 for q in mask if img.getpixel(q) > 200) / len(mask)
    shadow = [(x + 2, y + 2) for x, y in mask if (x + 2, y + 2) not in ms and x + 2 < ref.width and y + 2 < ref.height]
    dark = sum(1 for q in shadow if img.getpixel(q) < 140) / max(1, len(shadow))
    return white > 0.8 and dark > 0.8


def cmd_wait_ready(a):
    """Wait until the client shows the world: no Loading terrain screen in two shots in a row, then --settle seconds."""
    wid = need_window()
    tmp = os.path.join(ROOT, "run", "ready.png")
    os.makedirs(os.path.dirname(tmp), exist_ok=True)
    t0, ok = time.time(), 0
    while a.expect_load and time.time() - t0 < a.expect_load:   # a dimension change: let the loading screen appear first
        r = subprocess.run(["import", "-display", f":{DISP}", "-window", wid, tmp], env=xenv(), capture_output=True)
        if r.returncode == 0 and loading_screen(tmp):
            break
        time.sleep(0.5)
    while time.time() - t0 < a.timeout:
        r = subprocess.run(["import", "-display", f":{DISP}", "-window", wid, tmp], env=xenv(), capture_output=True)
        ok = ok + 1 if r.returncode == 0 and not loading_screen(tmp) else 0
        if ok >= 2:
            time.sleep(a.settle)
            print(f"[wait-ready] world shown after {time.time() - t0:.1f}s")
            return
        time.sleep(1)
    print(f"[wait-ready] still loading after {a.timeout}s")
    sys.exit(3)


XK = {"ESC": "Escape", "ENTER": "Return", "TAB": "Tab", "SPACE": "space", "BACKSPACE": "BackSpace", "SHIFT": "Shift_L",
      "CTRL": "Control_L", "ALT": "Alt_L", "UP": "Up", "DOWN": "Down", "LEFT": "Left", "RIGHT": "Right",
      "SLASH": "slash", "GRAVE": "grave", "DELETE": "Delete"}
XK.update({f"F{i}": f"F{i}" for i in range(1, 13)})


def keysym(k):
    if k.upper() in XK:
        return XK[k.upper()]
    if len(k) == 1 and k.isalnum():
        return k.lower()
    raise RuntimeError(f"unknown key {k!r}")


def cmd_key(a):
    focus(need_window())
    for k in a.keys:
        if k.lower().startswith("text:"):
            xdo("type", "--delay", "30", k[5:])
        else:
            syms = [keysym(p) for p in k.split("+")] if "+" in k and len(k) > 1 else [keysym(k)]
            try:
                for s in syms:
                    xdo("keydown", s)
                    time.sleep(0.05)
                time.sleep(a.hold if a.hold else 0.06)
            finally:
                for s in reversed(syms):
                    xdo("keyup", s, check=False)
        time.sleep(0.15)
    print("[key] sent", " ".join(a.keys))


def cmd_click(a):
    wid = need_window()
    focus(wid)
    if not a.no_move:
        x, y, w, h = geometry(wid)
        xdo("mousemove", x + int(w * a.fx), y + int(h * a.fy))
        time.sleep(0.25)
    if not a.hover:
        btn = "3" if a.button == "right" else "1"
        held = (["Shift_L"] if a.shift else []) + ([keysym(a.with_key)] if a.with_key else [])
        for k in held:
            xdo("keydown", k)
            time.sleep(0.6)   # the 4 fps test client must see the key down before the click (sneak, Ultimine)
        try:
            for _ in range(2 if a.double else 1):
                xdo("mousedown", btn)
                time.sleep(a.hold)
                xdo("mouseup", btn)
                time.sleep(0.08)
        finally:
            for k in reversed(held):
                xdo("keyup", k, check=False)
    print(f"[click] {'hover' if a.hover else a.button} at {'cursor' if a.no_move else '%.3f,%.3f' % (a.fx, a.fy)}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sp = ap.add_subparsers(dest="sub", required=True)
    s = sp.add_parser("install")
    s.add_argument("--max-fps", type=int, default=30, help="frame cap written to options.txt (keeps altair's load down)")
    s.set_defaults(f=cmd_install)
    s = sp.add_parser("launch")
    s.add_argument("--name", required=True)
    s.add_argument("--server", default="")
    s.add_argument("--xmx", default="6G")
    s.add_argument("--render", choices=["gpu", "software"], default="gpu")
    s.set_defaults(f=cmd_launch)
    s = sp.add_parser("wait-title")
    s.add_argument("--timeout", type=int, default=900)
    s.set_defaults(f=cmd_wait_title)
    s = sp.add_parser("wait-joined")
    s.add_argument("--timeout", type=int, default=600)
    s.add_argument("--stable", type=float, default=10, help="seconds the connection must survive")
    s.set_defaults(f=cmd_wait_joined)
    s = sp.add_parser("wait-ready")
    s.add_argument("--timeout", type=int, default=120)
    s.add_argument("--settle", type=float, default=3)
    s.add_argument("--expect-load", type=float, default=0, help="first wait up to this long for the loading screen to appear")
    s.set_defaults(f=cmd_wait_ready)
    s = sp.add_parser("screenshot")
    s.add_argument("file")
    s.set_defaults(f=cmd_screenshot)
    s = sp.add_parser("key")
    s.add_argument("keys", nargs="+")
    s.add_argument("--hold", type=float, default=None, help="keep each key down this many seconds (default: a tap)")
    s.set_defaults(f=cmd_key)
    s = sp.add_parser("click")
    s.add_argument("fx", type=float)
    s.add_argument("fy", type=float)
    s.add_argument("--button", choices=["left", "right"], default="left")
    s.add_argument("--double", action="store_true")
    s.add_argument("--hold", type=float, default=0.05, help="seconds the button stays down (mining needs a few ticks)")
    s.add_argument("--no-move", action="store_true", help="click at the current pointer position (in-world use/attack)")
    s.add_argument("--hover", action="store_true", help="move the pointer only")
    s.add_argument("--shift", action="store_true", help="hold Shift during the click")
    s.add_argument("--with-key", default=None, help="hold this key during the click (e.g. grave for the Ultimine key)")
    s.set_defaults(f=cmd_click)
    s = sp.add_parser("status")
    s.set_defaults(f=cmd_status)
    s = sp.add_parser("stop")
    s.add_argument("--wait", type=int, default=30)
    s.add_argument("--force", action="store_true")
    s.add_argument("--keep-display", action="store_true", help="leave this tool's Xvfb running")
    s.set_defaults(f=cmd_stop)
    a = ap.parse_args()
    try:
        a.f(a)
    except RuntimeError as e:
        sys.exit(str(e))


if __name__ == "__main__":
    main()
