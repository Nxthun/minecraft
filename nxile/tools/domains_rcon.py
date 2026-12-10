#!/usr/bin/env python3
"""RCON for the Domains world-gen prototype servers on altair (127.0.0.1:25942, stdlib only).
Usage: DR_SRV=~/nxile-domains/srvA python3 domains_rcon.py "cmd" ...   (password from $DR_SRV/rcon.pw)
Prints each reply on its own (no command echo) unless -v."""
import os, socket, struct, sys

SRV = os.path.expanduser(os.environ.get("DR_SRV", "~/nxile-domains/srvA"))
PW = open(os.path.join(SRV, "rcon.pw")).read().strip()


def pkt(s, rid, kind, body):
    data = struct.pack("<ii", rid, kind) + body.encode("utf-8") + b"\x00\x00"
    s.sendall(struct.pack("<i", len(data)) + data)


def recvn(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c:
            raise ConnectionError("rcon closed")
        b += c
    return b


def read(s):
    n = struct.unpack("<i", recvn(s, 4))[0]
    d = recvn(s, n)
    rid, _ = struct.unpack("<ii", d[:8])
    return rid, d[8:-2].decode("utf-8", "replace")


def main():
    args = sys.argv[1:]
    verbose = bool(args) and args[0] == "-v"
    if verbose:
        args = args[1:]
    s = socket.create_connection(("127.0.0.1", 25942), timeout=900)
    pkt(s, 1, 3, PW)
    if read(s)[0] == -1:
        sys.exit("rcon auth failed")
    for i, cmd in enumerate(args, 2):
        pkt(s, i, 2, cmd)
        _, out = read(s)
        print(f"> {cmd}\n{out}" if verbose else out)


if __name__ == "__main__":
    main()
