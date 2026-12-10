"""Phone textures (step 2, Deepslate pixel style, owner round 44): deepslate bezel tile, acrylic grain tile and
the six 12x12 app icons. Writes into mod resources assets/nxile/textures/gui/phone/ and a preview next to this file.
Run (needs Pillow; Vega has none, so run on altair): python3 -I gen_phone_textures.py [RESOURCES_ASSETS_NXILE]
"""
import random
import sys
from pathlib import Path

from PIL import Image

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else \
    Path(__file__).resolve().parent.parent / "mod" / "src" / "main" / "resources" / "assets" / "nxile"
OUT = ROOT / "textures" / "gui" / "phone"
OUT.mkdir(parents=True, exist_ok=True)


def hx(h, a=255):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)


# deepslate tile 32x32, seamless enough: noise plus horizontal strata every 4 rows
rng = random.Random(7)
ds = [hx(c) for c in ("#2E2E36", "#34343D", "#3B3B45", "#292930", "#41414C")]
tile = Image.new("RGBA", (32, 32))
for y in range(32):
    for x in range(32):
        c = ds[int(rng.random() * len(ds))]
        if y % 4 == 0 and rng.random() < 0.5:
            c = hx("#24242B")
        tile.putpixel((x, y), c)
tile.save(OUT / "deepslate.png")

# acrylic grain 64x64: sparse light and dark specks at low alpha, drawn over the tinted screen
grain = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
for y in range(64):
    for x in range(64):
        v = rng.random()
        if v < 0.10:
            grain.putpixel((x, y), (255, 255, 255, 14 + rng.randrange(10)))
        elif v < 0.20:
            grain.putpixel((x, y), (0, 0, 0, 22 + rng.randrange(14)))
grain.save(OUT / "grain.png")

# app icons, 12x12 each: '#' main, '+' light, 'b' body, '.' clear
ICONS = [
    ("system", ("#8FB8FF", "#E8F0FF", "#3D5A8F"), [
        "............",
        "....####....",
        "..##++++##..",
        ".#++bbbb++#.",
        "#++bb++bb++#",
        "#+bb+##+bb+#",
        "#+bb+##+bb+#",
        "#++bb++bb++#",
        ".#++bbbb++#.",
        "..##++++##..",
        "....####....",
        "............"]),
    ("messages", ("#7EE08A", "#D8FFDD", "#2F7A3A"), [
        "............",
        "............",
        "############",
        "#++bbbbbb++#",
        "#b++bbbb++b#",
        "#bb++bb++bb#",
        "#bbb++++bbb#",
        "#bbbb++bbbb#",
        "#bbbbbbbbbb#",
        "#bbbbbbbbbb#",
        "############",
        "............"]),
    ("alerts", ("#FF4D5E", "#FFD0D4", "#8A1A26"), [
        ".....##.....",
        "....#++#....",
        "...#++bb#...",
        "..#++bbbb#..",
        "..#+bbbbb#..",
        "..#+bbbbb#..",
        "..#+bbbbb#..",
        ".#++bbbbbb#.",
        "############",
        "............",
        ".....##.....",
        "............"]),
    ("map", ("#B18CFF", "#E9E0FF", "#5A3596"), [
        "....####....",
        "...#++bb#...",
        "..#++bbbb#..",
        "..#+b##bb#..",
        "..#+b##bb#..",
        "..#bbbbbb#..",
        "...#bbbb#...",
        "....#bb#....",
        ".....##.....",
        ".....##.....",
        "............",
        "............"]),
    ("bank", ("#5EE6C8", "#D4FFF5", "#2A8F86"), [
        ".....##.....",
        "....#++#....",
        "...#++b+#...",
        "...#++bb#...",
        "..#++#bbb#..",
        "..#+b#bbb#..",
        "...#+bbb#...",
        "...#+bb#....",
        "....#b#.....",
        ".....#......",
        "............",
        "............"]),
    ("camera", ("#FF8FD0", "#FFE0F2", "#8A3A66"), [
        "............",
        "...####.....",
        "############",
        "#++bbbbbbbb#",
        "#+bb####bbb#",
        "#bb#++bb#bb#",
        "#bb#+bbb#bb#",
        "#bb#bbbb#bb#",
        "#bbb####bbb#",
        "#bbbbbbbbbb#",
        "############",
        "............"]),
]
sheet = Image.new("RGBA", (12 * len(ICONS), 12), (0, 0, 0, 0))
for i, (name, (main, light, body), rows) in enumerate(ICONS):
    assert len(rows) == 12 and all(len(r) == 12 for r in rows), name
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            c = {"#": main, "+": light, "b": body}.get(ch)
            if c:
                sheet.putpixel((12 * i + x, y), hx(c))
sheet.save(OUT / "apps.png")
sheet.resize((sheet.width * 10, sheet.height * 10), Image.NEAREST).save(Path(__file__).resolve().parent / "phone-apps-preview.png")
print("ok", [n for n, _, _ in ICONS])
