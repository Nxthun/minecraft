"""Check every mod in pack-src/mods.txt for a NeoForge 1.21.1 build.

Usage: python resolve.py            -> writes pack-src/resolved.json and pack-src/resolve-report.md
       python resolve.py --update KEY [KEY ...]   also moves these mods (and libraries, by slug) to their newest build
       python resolve.py --update-all             moves every mod to its newest build (test the whole pack after!)
Versions are pinned: a mod already in resolved.json keeps its file unless named in --update, its flags in
mods.txt changed, or it had no usable build last time. Only new mods are looked up. (Dec 8: an unasked
update to Sodium 0.8.15 broke Iceberg and crashed the client.)
Modrinth first (public API); lines starting with cf: use the cfwidget mirror of CurseForge.
Picks the newest release build, else beta, else alpha (flagged). Follows required dependencies of Modrinth
mods only (cfwidget gives no dependency data: add CurseForge mods' libraries to mods.txt by hand).
"""
import json, re, sys, time, urllib.request, urllib.parse, urllib.error
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "pack-src" / "mods.txt"
OUT = ROOT / "pack-src" / "resolved.json"
REPORT = ROOT / "pack-src" / "resolve-report.md"
MR = "https://api.modrinth.com/v2"
UA = {"User-Agent": "nxile-pack-tool/0.1"}
MC, LOADER = "1.21.1", "neoforge"
RANK = {"release": 0, "beta": 1, "alpha": 2}
# Required deps that are wrong for 1.21.1 NeoForge (checked by hand):
# fQdwNxte = Fluid & Foolish, a 1.21.11+ resource pack that Punchy! Moves lists for every version.
# P7dR8mSH = Fabric API, listed by LambDynamicLights; on NeoForge that is Forgified Fabric API (in mods.txt).
SKIP_DEPS = {"fQdwNxte", "P7dR8mSH"}


def get(url, tries=4):
    for i in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            if e.code == 429 or e.code >= 500:
                time.sleep(2 + 3 * i); continue
            raise
        except (urllib.error.URLError, TimeoutError):
            time.sleep(2 + 3 * i)
    raise RuntimeError(f"failed: {url}")


def parse():
    mods = []
    for ln in SRC.read_text(encoding="utf-8").splitlines():
        ln = ln.strip()
        if not ln or ln.startswith("#"):
            continue
        parts = [p.strip() for p in ln.split("|")]
        flags = {}
        for f in parts[2:]:
            k, _, v = f.partition("=")
            flags[k] = v or True
        mods.append({"key": parts[0], "name": parts[1], "flags": flags})
    return mods


def pin_ok(pin, text):
    """pin=2.1.23 matches 2.1.23 but not 2.1.230; pin=2.1. matches any 2.1.x."""
    return re.search(re.escape(pin) + (r"" if pin.endswith(".") else r"(?!\d)"), text) is not None


def mr_versions(pid):
    q = urllib.parse.urlencode({"loaders": json.dumps([LOADER]), "game_versions": json.dumps([MC])})
    return get(f"{MR}/project/{pid}/version?{q}") or []


def pick(versions, pin=None):
    if pin:
        versions = [v for v in versions if pin_ok(pin, v["version_number"])]
    if not versions:
        return None
    # newest first within the best stability class
    best = min(RANK.get(v["version_type"], 3) for v in versions)
    cands = [v for v in versions if RANK.get(v["version_type"], 3) == best]
    return max(cands, key=lambda v: v["date_published"])


def search(name):
    facets = json.dumps([[f"categories:{LOADER}"], [f"versions:{MC}"], ["project_type:mod"]])
    q = urllib.parse.urlencode({"query": name, "facets": facets, "limit": 3})
    r = get(f"{MR}/search?{q}") or {"hits": []}
    return [f'{h["slug"]} ({h["title"]})' for h in r["hits"]]


def resolve_mr(key, name, pin):
    proj = get(f"{MR}/project/{key}")
    if not proj:
        return {"status": "not-found", "candidates": search(name)}
    if proj.get("project_type") != "mod":
        pass
    v = pick(mr_versions(proj["id"]), pin)
    base = {"source": "modrinth", "project_id": proj["id"], "slug": proj["slug"], "title": proj["title"],
            "client_side": proj["client_side"], "server_side": proj["server_side"]}
    if not v:
        return {**base, "status": "no-1.21.1-neoforge", "candidates": [] if pin else search(name)}
    f = next((x for x in v["files"] if x.get("primary")), v["files"][0])
    return {**base, "status": "ok" if v["version_type"] == "release" else v["version_type"],
            "version_id": v["id"], "version": v["version_number"], "date": v["date_published"][:10],
            "file": f["filename"], "url": f["url"], "sha512": f["hashes"]["sha512"], "sha1": f["hashes"]["sha1"],
            "size": f["size"],
            "deps": [d["project_id"] for d in v["dependencies"] if d["dependency_type"] == "required" and d.get("project_id") and d["project_id"] not in SKIP_DEPS]}


def resolve_cf(slug, name, pin):
    d = get(f"https://api.cfwidget.com/{slug}" if slug.isdigit() else f"https://api.cfwidget.com/minecraft/mc-mods/{slug}")
    if not d or "files" not in d:
        return {"status": "not-found", "source": "curseforge"}
    files = [f for f in d["files"] if MC in f.get("versions", []) and any(x.lower() == "neoforge" for x in f.get("versions", []))]
    # cfwidget lists files without hashes; the writer downloads once to hash (packwiz needs sha1 for CF metadata)
    if pin:
        files = [f for f in files if pin_ok(pin, f["name"]) or pin_ok(pin, f.get("display", ""))]
    base = {"source": "curseforge", "project_id": d["id"], "slug": d.get("urls", {}).get("curseforge", slug).rstrip("/").split("/")[-1], "title": d["title"]}
    if not files:
        return {**base, "status": "no-1.21.1-neoforge"}
    best = min(RANK.get(f["type"], 3) for f in files)
    f = max((f for f in files if RANK.get(f["type"], 3) == best), key=lambda f: f["uploaded_at"])
    return {**base, "status": "ok" if f["type"] == "release" else f["type"], "file_id": f["id"],
            "file": f["name"], "version": f.get("display", f["name"]), "date": f["uploaded_at"][:10], "deps": []}


BAD = ("not-found", "no-1.21.1-neoforge")


def args(argv):
    if "--update-all" in argv:
        return True, set()
    if "--update" in argv:
        keys = set(argv[argv.index("--update") + 1:])
        if not keys:
            sys.exit("--update needs at least one mods.txt key or library slug")
        return False, keys
    if len(argv) > 1:
        sys.exit(__doc__)
    return False, set()


def kept(old, key, flags, update_all, update):
    """The previous record for key, if it may be reused unchanged (pinned). flags=None: libraries, flags not compared."""
    o = old.get(key)
    if update_all or key in update or not o or o.get("status") in BAD or (flags is not None and o.get("flags", {}) != flags):
        return None
    return dict(o)


def main():
    update_all, update = args(sys.argv)
    old = json.loads(OUT.read_text(encoding="utf-8")) if OUT.exists() else {}
    # every old record, listed or not: a mod dropped from mods.txt but still required stays pinned as a library
    old_by_pid = {r["project_id"]: k for k, r in old.items() if r.get("project_id")}
    mods = parse()
    unknown = update - {m["key"] for m in mods} - set(old)
    if unknown:
        sys.exit(f"--update: not in mods.txt or resolved.json: {sorted(unknown)}")
    res, by_pid, moved = {}, {}, 0
    for i, m in enumerate(mods):
        key = m["key"]
        r = kept(old, key, m["flags"], update_all, update)
        if r is None:
            moved += 1
            r = resolve_cf(key[3:], m["name"], m["flags"].get("pin")) if key.startswith("cf:") else \
                resolve_mr(key, m["name"], m["flags"].get("pin"))
            time.sleep(0.15)
        r.update(name=m["name"], flags=m["flags"], listed=True)
        res[key] = r
        if r.get("project_id"):
            by_pid[r["project_id"]] = key
        print(f"[{i+1}/{len(mods)}] {key}: {r['status']} {r.get('version', '')}", flush=True)
    # required dependencies not in the list
    queue = [d for r in res.values() for d in r.get("deps", []) if d not in SKIP_DEPS]
    while queue:
        pid = queue.pop()
        if pid in by_pid:
            continue
        r = kept(old, old_by_pid[pid], None, update_all, update) if pid in old_by_pid else None
        if r is None:
            moved += 1
            r = resolve_mr(pid, pid, None)
            time.sleep(0.15)
        key = r.get("slug", pid)
        r.update(name=r.get("title", pid), flags={}, listed=False)
        res[key] = r; by_pid[pid] = key
        print(f"[dep] {key}: {r['status']} {r.get('version', '')}", flush=True)
        queue += [d for d in r.get("deps", []) if d not in SKIP_DEPS]
    for r in res.values():
        r["required_by"] = sorted(k for k, o in res.items() if r.get("project_id") in o.get("deps", []))
    OUT.write_text(json.dumps(res, indent=1, sort_keys=True, ensure_ascii=False), encoding="utf-8", newline="\n")

    groups = {}
    for k, r in res.items():
        groups.setdefault(r["status"], []).append((k, r))
    lines = [f"# Resolve report ({time.strftime('%Y-%m-%d %H:%M')}), NeoForge {MC}", "",
             f"Listed: {sum(r['listed'] for r in res.values())}, added libraries: {sum(not r['listed'] for r in res.values())}", ""]
    for st in ["not-found", "no-1.21.1-neoforge", "alpha", "beta", "ok"]:
        items = groups.get(st, [])
        lines += [f"## {st} ({len(items)})", ""]
        for k, r in sorted(items):
            extra = ""
            if r.get("candidates"):
                extra = " -> candidates: " + "; ".join(r["candidates"])
            if not r["listed"]:
                extra += " (library, needed by " + ", ".join(r["required_by"]) + ")"
            lines.append(f"- {k} | {r['name']} | {r.get('version', '')} {r.get('date', '')}{extra}")
        lines.append("")
    REPORT.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print({st: len(v) for st, v in groups.items()})
    print(f"looked up {moved}, kept pinned {len(res) - moved}")


if __name__ == "__main__":
    main()
