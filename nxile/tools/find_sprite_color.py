"""Find small GUI PNGs in mod jars and resource packs that contain a given colour (UI pass: who draws the purple
slot arrow?). Usage on altair: python3 -I find_sprite_color.py <game dir> 176 24 192 [tolerance]. Read-only."""
import io, sys, zipfile
from pathlib import Path
from PIL import Image

game, r, g, b = Path(sys.argv[1]), *map(int, sys.argv[2:5])
tol = int(sys.argv[5]) if len(sys.argv) > 5 else 6


def hit(data):
    try:
        im = Image.open(io.BytesIO(data))
        if im.width > 64 or im.height > 64:
            return 0
        im = im.convert("RGBA")
        return sum(1 for p in im.getdata() if p[3] > 200 and abs(p[0] - r) <= tol and abs(p[1] - g) <= tol and abs(p[2] - b) <= tol)
    except Exception:
        return 0


for jar in sorted((game / "mods").glob("*.jar")):
    try:
        z = zipfile.ZipFile(jar)
    except Exception:
        continue
    for n in z.namelist():
        if n.endswith(".png") and "/textures/" in n:
            c = hit(z.read(n))
            if c:
                print(jar.name, n, c)
