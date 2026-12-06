#!/usr/bin/env python3
"""Tiny RCON client for the Nxile test server on altair (stdlib only).
Usage (on altair):  python3 rcon.py "command one" "command two" ...
Reads the password from ~/nxile-test/server/rcon.pw; port 25942 on 127.0.0.1 only.
"""
import os, socket, struct, sys

PW = open(os.path.expanduser("~/nxile-test/server/rcon.pw")).read().strip()


def pkt(s, rid, kind, body):
    data = struct.pack("<ii", rid, kind) + body.encode("utf-8") + b"\x00\x00"
    s.sendall(struct.pack("<i", len(data)) + data)


def read(s):
    n = struct.unpack("<i", recvn(s, 4))[0]
    d = recvn(s, n)
    rid, kind = struct.unpack("<ii", d[:8])
    return rid, d[8:-2].decode("utf-8", "replace")


def recvn(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c:
            raise ConnectionError("rcon closed")
        b += c
    return b


def main():
    s = socket.create_connection(("127.0.0.1", 25942), timeout=600)
    pkt(s, 1, 3, PW)
    rid, _ = read(s)
    if rid == -1:
        sys.exit("rcon auth failed")
    for i, cmd in enumerate(sys.argv[1:], 2):
        pkt(s, i, 2, cmd)
        _, out = read(s)
        print(f"> {cmd}\n{out}")


if __name__ == "__main__":
    main()
