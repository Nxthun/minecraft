"""Build the nxile mod with plain javac (no Gradle, nothing downloaded).

NeoForge 1.21.1 uses official Mojang names at runtime, so classes compiled against an installed client's
libraries load as-is. Output: nxile/pack-src/overrides/mods/nxile-<version>.jar (shipped with the pack).

Usage: python -I build.py [--libs <client libraries dir>] [--java-home <jdk21>]
"""
import argparse
import pathlib
import re
import shutil
import subprocess
import sys
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
NXILE = HERE.parent
DEF_LIBS = pathlib.Path(r"C:\claude\megapack\work\cache\mcclient\libraries")  # read-only use
DEF_JAVA = pathlib.Path(r"C:\Users\Nathan\AppData\Roaming\PrismLauncher\java\jdk-21.0.13.0.2+1")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--libs", default=str(DEF_LIBS))
    ap.add_argument("--java-home", default=str(DEF_JAVA))
    a = ap.parse_args()
    toml = (HERE / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8")
    version = re.search(r'^version\s*=\s*"([^"]+)"', toml, re.M).group(1)
    jars = sorted(pathlib.Path(a.libs).rglob("*.jar"))
    if not jars:
        sys.exit(f"no jars under {a.libs}")
    first = [j for j in jars if j.name.startswith("neoforge-") and j.name.endswith("-client.jar")]
    first += [j for j in jars if j.parent.parent.name == "client" and j.name.endswith("-srg.jar")]
    rest = [j for j in jars if j not in first and j.parent.parent.name != "client"]
    # compile-only jars for the mixin targets (AE2, Mekanism, Create): copied from the test server's mods
    extra = sorted((NXILE.parent.parent / "cache" / "compile").glob("*.jar"))
    cp = ";".join(str(j) for j in first + rest + extra)
    build = HERE / "build"
    classes = build / "classes"
    if classes.exists():
        shutil.rmtree(classes)
    classes.mkdir(parents=True)
    srcs = [str(p) for p in (HERE / "src/main/java").rglob("*.java")]
    argfile = build / "javac.args"
    argfile.write_text('-cp "%s"\n' % cp.replace("\\", "/"), encoding="utf-8")
    javac = pathlib.Path(a.java_home) / "bin" / "javac.exe"
    r = subprocess.run([str(javac), "--release", "21", "-proc:none", "-encoding", "UTF-8", "-Xlint:-options",
                        "-d", str(classes), "@" + str(argfile)] + srcs)
    if r.returncode:
        sys.exit(r.returncode)
    out = NXILE / "pack-src" / "overrides" / "mods" / f"nxile-{version}.jar"
    out.parent.mkdir(parents=True, exist_ok=True)
    for old in out.parent.glob("nxile-*.jar"):
        old.unlink()
    res = HERE / "src/main/resources"
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nAutomatic-Module-Name: nxile\r\n\r\n")
        for p in sorted(res.rglob("*")):
            if p.is_file():
                z.write(p, p.relative_to(res).as_posix())
        for p in sorted(classes.rglob("*.class")):
            z.write(p, p.relative_to(classes).as_posix())
    print("built", out, out.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
