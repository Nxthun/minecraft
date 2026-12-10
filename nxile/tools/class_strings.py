"""Print short string constants of jar classes whose name contains a text. Usage: python3 -I class_strings.py <jar glob dir> <name part>"""
import re, sys, zipfile
from pathlib import Path

for jar in sorted(Path(sys.argv[1]).glob("*.jar")):
    z = zipfile.ZipFile(jar)
    for n in z.namelist():
        if n.endswith(".class") and sys.argv[2] in n:
            d = z.read(n)
            s = sorted(set(m.decode() for m in re.findall(rb"[A-Za-z_][A-Za-z0-9_ ]{2,30}", d)))
            print(jar.name, n, [x for x in s if not x[0].isupper() or len(x) < 12][:80])
