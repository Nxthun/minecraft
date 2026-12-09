"""Loading-bar check on F3+T screenshots (1280x720, GUI scale 3): the live fill must be seen part-way in some shot.
Samples the fill row of the centred 160x4 bar; passes if any shot has between 5 % and 95 % of it in the bar colour.
Usage: python3 check_bar.py shot.png ...   (needs Pillow; run on altair)"""
import sys
from PIL import Image

BAR = (0x6A, 0x2B, 0xD9)
best = []
for f in sys.argv[1:]:
    im = Image.open(f).convert("RGB")
    gw, gh = im.width / 3, im.height / 3
    y = round((gh / 2 + 15 + 2) * 3)                    # element y 13 below centre, fill 2 px in, sample its middle
    x0, x1 = round((gw / 2 - 80) * 3) + 3, round((gw / 2 + 80) * 3) - 3
    hit = sum(1 for x in range(x0, x1) if sum(abs(a - b) for a, b in zip(im.getpixel((x, y)), BAR)) < 60)
    frac = hit / (x1 - x0)
    best.append(0.05 < frac < 0.95)
    print(f"{f}: fill {frac:.2f}")
print("PASS: partial fill seen" if any(best) else "FAIL: bar never part-filled")
sys.exit(0 if any(best) else 1)
