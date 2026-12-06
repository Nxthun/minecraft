"""Write the packwiz pack in nxile/pack/ from pack-src/resolved.json.

Usage: python write_pack.py
- Modrinth mods: url + sha512 from the API (nothing downloaded).
- CurseForge mods: packwiz needs the sha1, so the jar is fetched once from the CurseForge CDN into
  C:/claude/nxile/cache/cf (outside the repo) and hashed.
- Side: from Modrinth's client_side/server_side, overridden by side=client|both in mods.txt (server-only is written as both).
- Files under pack-src/overrides/ (configs, kubejs, ...) are copied into the pack as-is.
"""
import hashlib, json, re, shutil, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "pack-src" / "resolved.json"
OVR = ROOT / "pack-src" / "overrides"
PACK = ROOT / "pack"
CACHE = Path("C:/claude/nxile/cache/cf")
UA = {"User-Agent": "nxile-pack-tool/0.1"}
MC, NEOFORGE, VERSION = "1.21.1", "21.1.268", "0.1.0"


def tq(v):
    return json.dumps(v, ensure_ascii=False)  # TOML basic string == JSON string for our content


def side_of(r):
    s = r.get("flags", {}).get("side")
    if s:
        if s not in ("client", "server", "both"):
            raise SystemExit(f"bad side flag {s!r} for {r.get('slug')}")
        return "client" if s == "client" else "both"  # "server" -> both: singleplayer needs it too
    c, sv = r.get("client_side"), r.get("server_side")
    if sv == "unsupported":
        return "client"
    # Server-only mods (worldgen, structures) stay "both": singleplayer must work too (locked decision 1).
    return "both"


def cf_sha1(r):
    fid, name = int(r["file_id"]), r["file"]
    p = CACHE / f"{fid}-{name}"  # keyed by file id: a re-upload under the same name gets a new id
    if not p.exists():
        CACHE.mkdir(parents=True, exist_ok=True)
        url = f"https://mediafilez.forgecdn.net/files/{fid // 1000}/{fid % 1000}/{urllib.request.quote(name)}"
        with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=120) as resp:
            p.write_bytes(resp.read())
    return hashlib.sha1(p.read_bytes()).hexdigest()


def meta(r):
    out = [f"name = {tq(r['title'])}", f"filename = {tq(r['file'])}", f"side = {tq(side_of(r))}", ""]
    if r["source"] == "modrinth":
        out += ["[download]", f"url = {tq(r['url'])}", 'hash-format = "sha512"', f"hash = {tq(r['sha512'])}", "",
                "[update]", "[update.modrinth]", f"mod-id = {tq(r['project_id'])}", f"version = {tq(r['version_id'])}"]
    else:
        out += ["[download]", 'hash-format = "sha1"', f"hash = {tq(cf_sha1(r))}", 'mode = "metadata:curseforge"', "",
                "[update]", "[update.curseforge]", f"file-id = {int(r['file_id'])}", f"project-id = {int(r['project_id'])}"]
    return "\n".join(out) + "\n"


def main():
    res = json.loads(RES.read_text(encoding="utf-8"))
    bad = {k: r["status"] for k, r in res.items() if r["status"] in ("not-found", "no-1.21.1-neoforge")}
    if bad:
        raise SystemExit(f"unresolved mods, fix mods.txt first: {bad}")
    if PACK.exists():
        shutil.rmtree(PACK)
    files = {}
    for k, r in sorted(res.items()):
        slug = re.sub(r"[^a-z0-9_.-]", "-", r["slug"].lower())
        files[f"mods/{slug}.pw.toml"] = meta(r).encode("utf-8")
    if OVR.exists():
        for p in sorted(OVR.rglob("*")):
            if p.is_file():
                files[p.relative_to(OVR).as_posix()] = p.read_bytes()
    for rel, data in files.items():
        dst = PACK / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_bytes(data)
    idx = ['hash-format = "sha256"', ""]
    for rel in sorted(files):
        idx += ["[[files]]", f"file = {tq(rel)}", f'hash = "{hashlib.sha256(files[rel]).hexdigest()}"']
        if rel.endswith(".pw.toml"):
            idx.append("metafile = true")
        idx.append("")
    index = "\n".join(idx).encode("utf-8")
    (PACK / "index.toml").write_bytes(index)
    pack = "\n".join([f'name = "Nxile"', f'version = "{VERSION}"', 'pack-format = "packwiz:1.1.0"', "",
                      "[index]", 'file = "index.toml"', 'hash-format = "sha256"', f'hash = "{hashlib.sha256(index).hexdigest()}"', "",
                      "[versions]", f'minecraft = "{MC}"', f'neoforge = "{NEOFORGE}"', ""])
    (PACK / "pack.toml").write_bytes(pack.encode("utf-8"))
    sides = {}
    for r in res.values():
        sides[side_of(r)] = sides.get(side_of(r), 0) + 1
    print(f"pack written: {len(res)} mods {sides}, {len(files) - len(res)} override files, NeoForge {NEOFORGE}")


if __name__ == "__main__":
    main()
