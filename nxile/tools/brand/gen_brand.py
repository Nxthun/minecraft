"""Final brand assets from the round-44 picks (icon: gate portal; wordmark: title stone), written into the pack sources.

Usage (Pillow needed; run where it is installed, e.g. altair): python3 gen_brand.py <fonts dir> <nxile dir>
  <nxile dir>/pack-src/overrides/resourcepacks/nxile-dark/pack.png          resource pack icon (64)
  .../nxile-dark/assets/minecraft/textures/gui/title/minecraft.png          title screen logo (256x64, drawn 256x44)
  .../nxile-dark/assets/minecraft/textures/gui/title/edition.png            blank (no "Java Edition" under it)
  <nxile dir>/pack-src/overrides/config/fancymenu/assets/nxile_loading_*.png loading screens with the new wordmark
  <nxile dir>/mod/src/main/resources/nxile_logo.png                          the mod list logo
  <nxile dir>/brand/icon.png, icon-{16,32,64,128}.png, wordmark.png      launcher / export icon, wordmark
"""
import os
import sys
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "ui_loading"))

FONTS, ROOT = sys.argv[1], Path(sys.argv[2])
import brand_art  # noqa: E402

icon = brand_art.gate_portal()          # 32x32 native pixels
word = brand_art.wm_title()             # native pixels, transparent around the letters


def crop(im):
    return im.crop(im.getbbox())


def scaled(im, k):
    return im.resize((im.width * k, im.height * k), Image.NEAREST)


def save(im, path):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    im.save(path)
    print("wrote", path.relative_to(ROOT), im.size)


rp = ROOT / "pack-src/overrides/resourcepacks/nxile-dark"
save(scaled(icon, 2), rp / "pack.png")

# title screen: vanilla draws the top 256x44 of a 256x64 texture
w = crop(word)
k = min(256 // w.width, 44 // w.height)
logo = Image.new("RGBA", (256, 64), (0, 0, 0, 0))
big = scaled(w, k)
logo.alpha_composite(big, ((256 - big.width) // 2, (44 - big.height) // 2))
save(logo, rp / "assets/minecraft/textures/gui/title/minecraft.png")
save(Image.new("RGBA", (128, 16), (0, 0, 0, 0)), rp / "assets/minecraft/textures/gui/title/edition.png")

# mod list logo and launcher icons
save(scaled(w, 4), ROOT / "mod/src/main/resources/nxile_logo.png")
save(scaled(w, 8), ROOT / "brand/wordmark.png")
save(scaled(icon, 8), ROOT / "brand/icon.png")
for s in (16, 32, 64, 128):
    save(icon.resize((s, s), Image.NEAREST), ROOT / f"brand/icon-{s}.png")

# loading screens: the scene and tips as before, the title-stone wordmark in place of the old serif title
sys.argv = [sys.argv[0], FONTS, str(ROOT / "pack-src/overrides/config/fancymenu/assets")]
import loading  # noqa: E402  (reads its fonts/out dirs from argv)


def stone_title(im, cx, y, font=None):
    k2 = 2
    t = scaled(w, k2).convert("RGBA")
    base = im.convert("RGBA")
    base.alpha_composite(t, (cx - t.width // 2, y - 4))
    im.paste(base.convert(im.mode))


loading.title = stone_title
loading.build_assets(str(ROOT / "pack-src/overrides/config/fancymenu/assets"))
