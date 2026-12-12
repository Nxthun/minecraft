"""Plays the Divergent's swipe duel on the test client with real mouse drags (xdotool on its display): it reads the
client log, and for each telegraphed attack drags the right way shortly before the hit (left swing: drag right, right
swing: drag left, overhead: drag right, thrust: drag up); after a dodge or parry it slashes (drag and release) through
the opening. --mode idle does nothing (to lose). Exits at the duel's result line.
Run on altair: NX_DISPLAY=79 python3 -I divergent_bot.py --lclient ~/nxile-test/lclient --log <client log> --skip <lines>
"""
import argparse
import re
import sys
import time
from datetime import datetime

LINE = re.compile(r"^\[(\d{2}\w{3}\d{4} [\d:.]+)\].*\[nxile-divergent\] (.*)$")


def stamp(s):
    return datetime.strptime(s, "%d%b%Y %H:%M:%S.%f").timestamp()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lclient", required=True)
    ap.add_argument("--log", required=True)
    ap.add_argument("--skip", type=int, default=0)
    ap.add_argument("--mode", default="play", choices=["play", "idle"])
    ap.add_argument("--lead", type=int, default=900, help="ms before the hit to start the dodge (press, move and release each get their own frame)")
    ap.add_argument("--timeout", type=float, default=300)
    a = ap.parse_args()
    sys.path.insert(0, a.lclient)
    import client_linux as c

    wid = c.need_window()
    c.focus(wid)
    x, y, w, h = c.geometry(wid)
    # the middle of the part of the window that is on the virtual screen: a drag past the screen's edge goes nowhere
    sw, sh = (int(v) for v in c.SCREEN.split("x"))
    vx0, vy0, vx1, vy1 = max(x, 0), max(y, 0), min(x + w, sw), min(y + h, sh)
    # off the exact centre: the game puts the cursor there itself when a screen opens, and GLFW then drops every move to that
    # very spot, so the next drag would start where the last one ended and come out with no length (Dec 12)
    cx, cy = (vx0 + vx1) // 2 + 7, (vy0 + vy1) // 2 + 5
    print(f"[bot] window {x},{y} {w}x{h} on {sw}x{sh}: drags from {cx},{cy}", flush=True)
    c.xdo("mousemove", cx, cy)

    def drag(dx, dy):
        # The game reads a press at the cursor position of its last frame (the test client draws ~4 frames a second), so
        # every gesture starts from the centre and the cursor goes back there right after, a frame before the next one.
        c.xdo("mousedown", "3", "mousemove", cx + dx // 2, cy + dy // 2, "mousemove", cx + dx, cy + dy, "mouseup", "3",
              "mousemove", cx, cy, check=False)

    def defend(dx, dy):
        # A dodge or parry is sent while the button is held, on the frame after the cursor moves. Press, move and release
        # each get their own frame (~0.28 s apart at 4 fps): crammed into one frame, the game can see the press where
        # the cursor ends up and read the drag as no movement at all.
        # the press is read where the cursor was on the game's previous frame: centre it a frame before pressing
        c.xdo("mousemove", cx, cy, check=False)
        time.sleep(0.28)
        c.xdo("mousedown", "3", check=False)
        time.sleep(0.28)
        c.xdo("mousemove", cx + dx // 2, cy + dy // 2, "mousemove", cx + dx, cy + dy, check=False)
        time.sleep(0.28)
        c.xdo("mouseup", "3", "mousemove", cx, cy, check=False)

    plan = []          # (when, dx, dy)
    seen = a.skip
    deadline = time.time() + a.timeout
    counts = {"defend": 0, "slash": 0}
    side = 1
    while time.time() < deadline:
        with open(a.log, encoding="utf-8", errors="replace") as f:
            lines = f.readlines()
        for l in lines[seen:]:
            m = LINE.match(l.strip())
            if not m:
                continue
            t, msg = stamp(m.group(1)), m.group(2)
            if msg.startswith("result"):
                print(f"[bot] {msg} | drags {counts['defend']} slashes {counts['slash']}")
                return 0
            if a.mode != "play":
                continue
            am = re.match(r"attack \d+ (\w+) windup (\d+)", msg)
            if am:
                kind, wu = am.group(1), int(am.group(2))
                dx, dy = {"left": (140, 0), "right": (-140, 0), "overhead": (140, 0), "thrust": (0, -140)}[kind]
                plan.append((t + (wu - a.lead) / 1000.0, dx, dy, "defend"))
            em = re.match(r"event (dodge|parry) value (\d+)", msg)
            if em:
                end = t + int(em.group(2)) / 1000.0 - 0.15
                k = t + 0.05
                while k < end:
                    side = -side
                    plan.append((k, 140 * side, 0, "slash"))
                    k += 0.32
        seen = len(lines)
        now = time.time()
        plan.sort()
        while plan and plan[0][0] <= now:
            when, dx, dy, what = plan.pop(0)
            if now - when < 0.25:
                (defend if what == "defend" else drag)(dx, dy)
                counts[what] += 1
        time.sleep(0.03)
    print("[bot] timed out")
    return 1


if __name__ == "__main__":
    sys.exit(main())
