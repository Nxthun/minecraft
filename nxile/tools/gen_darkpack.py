"""Writes the Nxile dark resource pack base (phase 6) into <out>/nxile-dark.

Every texture is drawn here from the Nxile palette (planning/palette); nothing is copied or recoloured from
Mojang or NxEterna art. Covers the menu chrome that 1.21.1 draws from sprites: buttons, sliders, text fields,
menu backgrounds and separators, hotbar. Container screens and tooltips (Legendary Tooltips) come later.

Usage (needs Pillow, run on altair): python3 -I gen_darkpack.py <out dir>
"""
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw

VOID, PANEL, ECLIPSE, PURPLE, AETHER = (11, 10, 16), (20, 18, 28), (42, 15, 79), (106, 43, 217), (168, 118, 255)
STONE, MIST, DREAM = (79, 91, 110), (184, 186, 198), (215, 198, 255)


def img(w, h, col=(0, 0, 0, 0)):
    im = Image.new("RGBA", (w, h), col)
    return im, ImageDraw.Draw(im)


def box(w, h, fill, edge, hi=None, lo=None):
    """1 px void outline, 1 px edge, flat fill; optional top highlight / bottom shade inside the edge."""
    im, d = img(w, h)
    d.rectangle([0, 0, w - 1, h - 1], fill=VOID)
    d.rectangle([1, 1, w - 2, h - 2], fill=edge)
    d.rectangle([2, 2, w - 3, h - 3], fill=fill)
    if hi:
        d.line([2, 2, w - 3, 2], fill=hi)
    if lo:
        d.line([2, h - 3, w - 3, h - 3], fill=lo)
    return im


def nine(w, h, border):
    return {"gui": {"scaling": {"type": "nine_slice", "width": w, "height": h, "border": border}}}


def main():
    root = Path(sys.argv[1]) / "nxile-dark"
    tex = root / "assets" / "minecraft" / "textures" / "gui"
    spr = tex / "sprites"

    def save(rel, im, meta=None):
        p = (spr if not rel.startswith("@") else tex) / rel.lstrip("@")
        p.parent.mkdir(parents=True, exist_ok=True)
        im.save(p)
        if meta:
            p.with_name(p.name + ".mcmeta").write_text(json.dumps(meta) + "\n", encoding="utf-8")

    b = nine(200, 20, 3)
    save("widget/button.png", box(200, 20, PANEL, STONE, hi=(34, 31, 46), lo=VOID), b)
    save("widget/button_highlighted.png", box(200, 20, (30, 24, 48), AETHER, hi=ECLIPSE, lo=VOID), b)
    save("widget/button_disabled.png", box(200, 20, (14, 13, 19), (34, 36, 46)), b)
    save("widget/slider.png", box(200, 20, (14, 13, 19), STONE), b)
    save("widget/slider_highlighted.png", box(200, 20, (14, 13, 19), AETHER), b)
    h = nine(8, 20, 2)
    save("widget/slider_handle.png", box(8, 20, STONE, MIST), h)
    save("widget/slider_handle_highlighted.png", box(8, 20, PURPLE, DREAM), h)
    t = nine(200, 20, 2)
    save("widget/text_field.png", box(200, 20, VOID, STONE), t)
    save("widget/text_field_highlighted.png", box(200, 20, VOID, AETHER), t)

    # hotbar: 9 slots of 20 px in a 182x22 strip, selection frame 24x23 (vanilla sizes so the HUD lines up)
    im, d = img(182, 22)
    d.rectangle([0, 0, 181, 21], fill=VOID)
    d.rectangle([1, 1, 180, 20], fill=STONE)
    for i in range(9):
        x = 1 + i * 20
        d.rectangle([x + 1, 2, x + 19, 19], fill=(16, 14, 23, 220))
    save("hud/hotbar.png", im)
    im, d = img(24, 23)
    d.rectangle([0, 0, 23, 22], outline=VOID)
    d.rectangle([1, 1, 22, 21], outline=AETHER)
    d.rectangle([2, 2, 21, 20], outline=DREAM)
    save("hud/hotbar_selection.png", im)

    # menu backgrounds: tiled 16x16, a quiet two-tone dither so large screens are not a flat slab
    for name, base, dot, a in (("menu_background", PANEL, (24, 21, 34), 255), ("inworld_menu_background", PANEL, (24, 21, 34), 190),
                               ("menu_list_background", VOID, (16, 14, 23), 255), ("inworld_menu_list_background", VOID, (16, 14, 23), 170)):
        im, d = img(16, 16, base + (a,))
        for y in range(16):
            for x in range(16):
                if (x * 7 + y * 11) % 13 == 0:
                    d.point((x, y), fill=dot + (a,))
        save("@" + name + ".png", im)
    for name, top, bot in (("header_separator", ECLIPSE, VOID), ("footer_separator", VOID, ECLIPSE),
                           ("inworld_header_separator", ECLIPSE, VOID), ("inworld_footer_separator", VOID, ECLIPSE)):
        im, d = img(32, 2)
        d.line([0, 0, 31, 0], fill=top)
        d.line([0, 1, 31, 1], fill=bot)
        save("@" + name + ".png", im)

    icon, d = img(64, 64, VOID + (255,))
    d.rectangle([4, 4, 59, 59], outline=ECLIPSE)
    d.polygon([(32, 10), (52, 32), (32, 54), (12, 32)], fill=PURPLE)
    d.polygon([(32, 18), (44, 32), (32, 46), (20, 32)], fill=AETHER)
    icon.save(root / "pack.png")
    (root / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 34, "description": "Nxile dark UI (base)"}}, indent=2) + "\n",
                                      encoding="utf-8")
    n = sum(1 for p in root.rglob("*.png"))
    print(f"wrote {root}: {n} textures")


if __name__ == "__main__":
    main()
