"""Chat icon font (UI pass, Dec 9): 9x9 pixel icons used in chat tags, as a bitmap font nxile:icons.
Characters U+E100.. map to the icons in ICONS order. Writes mod resources assets/nxile/font/icons.json and
assets/nxile/textures/font/icons.png. Run: python -I nxile/tools/gen_chat_icons.py
"""
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent / "mod" / "src" / "main" / "resources" / "assets" / "nxile"

# '#' main colour, '+' highlight, '.' shade, ' ' transparent
ICONS = {
    "rift": ("#8c5cff", "#d9c8ff", "#4a2a99", [
        "   ###   ",
        "  #...#  ",
        " #.+++.# ",
        "#.+...+.#",
        "#.+.#.+.#",
        "#.+...+.#",
        " #.+++.# ",
        "  #...#  ",
        "   ###   "]),
    "hunter": ("#e8b84a", "#fff1c4", "#8a6420", [
        "       +#",
        "      +# ",
        "     +#  ",
        "    +#   ",
        " .  #    ",
        "  .#     ",
        "  #.     ",
        " #  .    ",
        "#        "]),
    "shard": ("#5ee6c8", "#d4fff5", "#2a8f86", [
        "    #    ",
        "   #+#   ",
        "  #++.#  ",
        "  #++.#  ",
        " #++#..# ",
        "  #+..#  ",
        "  #+..#  ",
        "   #.#   ",
        "    #    "]),
    "title": ("#ff7ac8", "#ffd6ee", "#a0306e", [
        "    #    ",
        "   #+#   ",
        "   #+#   ",
        "####+####",
        " #+++++# ",
        "  #+.+#  ",
        " #+.#.+# ",
        " #.# #.# ",
        " ##   ## "]),
    "party": ("#5fd068", "#c8f5cc", "#2a7a33", [
        "  ##   ##",
        " #++# #++",
        " #++# #++",
        "  ##   ##",
        " ####  ##",
        "#++++##++",
        "#++++##++",
        "#....##..",
        "         "]),
    "system": ("#a8b0c0", "#e6ebf5", "#5c6475", [
        "  #####  ",
        " #+++++# ",
        "#++#+#++#",
        "#+++++++#",
        "#++###++#",
        "#+++#+++#",
        "#+++#+++#",
        " #+###+# ",
        "  #####  "]),
    "warn": ("#ff6b6b", "#ffd0d0", "#9a2a2a", [
        "    #    ",
        "   #+#   ",
        "   #+#   ",
        "  #+#+#  ",
        "  #+#+#  ",
        " #++#++# ",
        " #+++++# ",
        "#+++#+++#",
        "#########"]),
    "breach": ("#ff4d5e", "#ffd0d4", "#8a1a26", [
        "#########",
        "#.......#",
        "#..+#...#",
        "#...+#..#",
        "#..#+...#",
        "#...#+..#",
        "#..+#...#",
        "#.......#",
        "#########"]),
}


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5)) + (255,)


def main():
    n = len(ICONS)
    img = Image.new("RGBA", (9 * n, 9), (0, 0, 0, 0))
    for i, (name, (main_c, hi, sh, rows)) in enumerate(ICONS.items()):
        assert len(rows) == 9 and all(len(r) == 9 for r in rows), name
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                c = {"#": main_c, "+": hi, ".": sh}.get(ch)
                if c:
                    img.putpixel((9 * i + x, y), rgb(c))
    (ROOT / "textures" / "font").mkdir(parents=True, exist_ok=True)
    (ROOT / "font").mkdir(parents=True, exist_ok=True)
    img.save(ROOT / "textures" / "font" / "icons.png")
    chars = "".join(chr(0xE100 + i) for i in range(n))
    font = {"providers": [{"type": "bitmap", "file": "nxile:font/icons.png", "ascent": 8, "height": 9, "chars": [chars]}]}
    (ROOT / "font" / "icons.json").write_text(json.dumps(font, ensure_ascii=True, indent=1), encoding="utf-8", newline="\n")
    big = img.resize((img.width * 12, img.height * 12), Image.NEAREST)
    big.save(Path(__file__).resolve().parent.parent.parent.parent / "ui-layout" / "chat" / "icons-preview.png")
    print({name: hex(0xE100 + i) for i, name in enumerate(ICONS)})


if __name__ == "__main__":
    main()
