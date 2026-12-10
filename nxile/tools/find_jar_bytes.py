"""List jar entries (classes, json, lang) containing a given UTF-8 text. Usage: python3 -I find_jar_bytes.py <mods dir> <text>..."""
import sys, zipfile
from pathlib import Path

mods = Path(sys.argv[1])
needles = [t.encode("utf-8") for t in sys.argv[2:]]
for jar in sorted(mods.glob("*.jar")):
    try:
        z = zipfile.ZipFile(jar)
    except Exception:
        continue
    for n in z.namelist():
        if n.endswith((".class", ".json", ".toml", ".js")):
            d = z.read(n)
            for t in needles:
                if t in d:
                    print(jar.name, n, t.decode())
