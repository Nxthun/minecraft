#!/usr/bin/env python3
"""Fly a (spectator) player straight ahead at a steady speed by rcon, one teleport per server tick, keeping the
facing it already has. No keyboard or mouse, so two runs from the same start follow the same path.
Usage (on altair): python3 rcon_fly.py <player> <ticks> <blocks per tick>"""
import os, sys, time

sys.path.insert(0, os.path.expanduser("~/nxile-test"))
import socket
from rcon import PW, pkt, read

player, ticks, step = sys.argv[1], int(sys.argv[2]), float(sys.argv[3])
s = socket.create_connection(("127.0.0.1", 25942), timeout=30)
pkt(s, 1, 3, PW)
if read(s)[0] == -1:
    sys.exit("rcon auth failed")
cmd = f"execute as {player} at @s run tp @s ^ ^ ^{step}"
t0 = time.monotonic()
for i in range(ticks):
    pkt(s, i + 2, 2, cmd)
    read(s)
    delay = t0 + (i + 1) * 0.05 - time.monotonic()
    if delay > 0:
        time.sleep(delay)
print(f"flew {ticks} ticks x {step} blocks in {time.monotonic() - t0:.1f} s")
