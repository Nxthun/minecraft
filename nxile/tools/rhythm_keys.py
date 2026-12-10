#!/usr/bin/env python3
"""Plays a rhythm duel map with real key presses at the right times (altair test client, xdotool).

Reads the client log for the duel's "song clock started at <epoch ms>" line, puts the mouse on the playfield centre
(where the test-metronome circles are), then presses Z at song time t for each t in --times. Uses lclient's own
window and focus helpers. The test client renders at about 4 fps, so the game sees each press up to ~250 ms late.

  NX_DISPLAY=79 python3 -I rhythm_keys.py --lclient ~/nxile-test/lclient --log <client latest.log> --times 3000,4000
"""
import argparse
import re
import sys
import time


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lclient", required=True)
    ap.add_argument("--log", required=True)
    ap.add_argument("--times", required=True)
    ap.add_argument("--lead", type=int, default=2000)
    ap.add_argument("--key", default="z")
    ap.add_argument("--wait", type=float, default=90)
    ap.add_argument("--skip", type=int, default=0, help="log lines to ignore (an earlier duel's clock line)")
    a = ap.parse_args()
    sys.path.insert(0, a.lclient)
    import client_linux as c

    start = None
    deadline = time.time() + a.wait
    while time.time() < deadline and start is None:
        with open(a.log, encoding="utf-8", errors="replace") as f:
            hits = re.findall(r"song clock started at (\d+) \(epoch ms\)", "".join(f.readlines()[a.skip:]))
        if hits:
            start = int(hits[-1])
        else:
            time.sleep(0.2)
    if start is None:
        print("[keys] no song clock line in the client log")
        return 1
    wid = c.need_window()
    c.focus(wid)
    x, y, w, h = c.geometry(wid)
    c.xdo("mousemove", x + w // 2, y + int(h * 0.53))
    sent = 0
    for t in [int(v) for v in a.times.split(",") if v.strip()]:
        at = (start + a.lead + t) / 1000.0
        wait = at - time.time()
        if wait < -0.15:
            continue   # already past this one
        if wait > 0:
            time.sleep(wait)
        c.xdo("keydown", a.key)
        time.sleep(0.05)
        c.xdo("keyup", a.key, check=False)
        sent += 1
    print(f"[keys] pressed {a.key} {sent} times")
    return 0


if __name__ == "__main__":
    sys.exit(main())
