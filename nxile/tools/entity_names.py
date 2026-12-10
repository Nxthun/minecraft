"""List entity ids and English names from mod lang files (entity.<ns>.<path>), filtered by words.
Usage on altair: python3 -I entity_names.py <mods dir> word... Read-only; jars are data."""
import json, re, sys, zipfile
from pathlib import Path

words = [w.lower() for w in sys.argv[2:]]
for jar in sorted(Path(sys.argv[1]).glob("*.jar")):
    try:
        z = zipfile.ZipFile(jar)
    except Exception:
        continue
    for n in z.namelist():
        if n.endswith("lang/en_us.json"):
            try:
                d = json.loads(z.read(n).decode("utf-8", "replace"))
            except Exception:
                continue
            for k, v in d.items():
                m = re.fullmatch(r"entity\.([a-z0-9_]+)\.([a-z0-9_/]+)", k)
                if m and isinstance(v, str) and any(w in (k + " " + v).lower() for w in words):
                    print(f"{m.group(1)}:{m.group(2)}\t{v}")
