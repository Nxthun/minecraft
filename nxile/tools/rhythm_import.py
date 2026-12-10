#!/usr/bin/env python3
"""Builds the rhythm duel's song folder from NxOsu's generated maps (runs on altair, where the maps live).

The owner's osu! songs are private: this writes them only to the server's nxile-rhythm folder, never into the repo or
the pack. One map per song (the candidate with the median requested difficulty), spread over the difficulty range;
audio converted to Ogg Vorbis (ffmpeg). --test adds "test-metronome": a click track with circles on every beat, for
the in-game test. Writes index.json (id, title, artist, version, stars, length_ms, map, audio, sha1, size).

  python3 -I rhythm_import.py --src ~/nxosu-gen --dst ~/nxile-test/server/nxile-rhythm --count 12 --test
"""
import argparse
import hashlib
import json
import math
import os
import re
import struct
import subprocess
import sys
import tempfile
import wave
import zipfile


def parse_osu(text):
    meta, diff, objs, section = {}, {}, [], ""
    for line in text.splitlines():
        line = line.strip().lstrip("﻿")
        if not line or line.startswith("//"):
            continue
        if line.startswith("[") and line.endswith("]"):
            section = line
            continue
        if section in ("[Metadata]", "[Difficulty]", "[General]") and ":" in line:
            k, v = line.split(":", 1)
            (meta if section != "[Difficulty]" else diff)[k.strip()] = v.strip()
        elif section == "[HitObjects]":
            f = line.split(",")
            if len(f) >= 4:
                try:
                    objs.append((float(f[0]), float(f[1]), int(float(f[2])), int(float(f[3]))))
                except ValueError:
                    pass
    return meta, diff, objs


def requested_difficulty(meta):
    m = re.search(r"difficulty=([0-9.]+)", meta.get("Tags", ""))
    return float(m.group(1)) if m else None


def approx_stars(diff, objs):
    """A rough star rating when the map doesn't carry one: object density and jump distance."""
    if len(objs) < 2:
        return 0.0
    secs = max(1.0, (objs[-1][2] - objs[0][2]) / 1000)
    dens = len(objs) / secs
    jumps = sum(math.hypot(b[0] - a[0], b[1] - a[1]) / max(30, b[2] - a[2]) for a, b in zip(objs, objs[1:])) / (len(objs) - 1)
    return round(min(10.0, 0.9 * dens + 6 * jumps + 0.15 * float(diff.get("OverallDifficulty", 5))), 2)


def slug(s):
    s = re.sub(r"[^a-z0-9]+", "-", s.lower()).strip("-")
    return s[:40] or "song"


def sha1(path):
    h = hashlib.sha1()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def to_ogg(src, dst):
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", src, "-vn", "-map_metadata", "-1", "-ac", "2", "-ar", "44100",
                    "-c:a", "libvorbis", "-q:a", "4", dst], check=True)


def collect(src):
    songs = {}
    for root, _dirs, files in os.walk(src):
        for name in files:
            if not name.endswith(".osz"):
                continue
            path = os.path.join(root, name)
            try:
                z = zipfile.ZipFile(path)
                osu = [n for n in z.namelist() if n.endswith(".osu")]
                if not osu:
                    continue
                meta, diff, objs = parse_osu(z.read(osu[0]).decode("utf-8", "replace"))
            except (zipfile.BadZipFile, OSError, KeyError):
                continue
            if meta.get("Mode", "0").strip() not in ("0", "") or len(objs) < 30:
                continue
            audio = meta.get("AudioFilename", "")
            if audio not in z.namelist():
                continue
            key = (meta.get("Artist", "").lower(), meta.get("Title", "").lower())
            if key[0] in ("", "various artists") or re.match(r"p\d+", key[1]):
                continue   # NxOsu's experiment renders (clips titled p19s-..., p22-...), not songs
            stars = requested_difficulty(meta) or approx_stars(diff, objs)
            songs.setdefault(key, []).append({"path": path, "osu": osu[0], "audio": audio, "meta": meta, "stars": stars,
                                              "length": objs[-1][2]})
    picks = []
    for cands in songs.values():
        cands.sort(key=lambda c: (c["stars"], c["path"]))
        picks.append(cands[len(cands) // 2])
    return picks


def spread(picks, count):
    picks.sort(key=lambda c: (c["stars"], c["path"]))
    if len(picks) <= count:
        return picks
    return [picks[round(i * (len(picks) - 1) / (count - 1))] for i in range(count)]


def metronome(dst):
    """test-metronome: 22 s of 880 Hz clicks, a circle on each one (OD 0: the widest windows)."""
    times = list(range(3000, 21000, 1000))
    with tempfile.TemporaryDirectory() as tmp:
        wav = os.path.join(tmp, "m.wav")
        rate = 44100
        frames = bytearray()
        for i in range(22 * rate):
            ms = i * 1000 / rate
            on = any(0 <= ms - t < 60 for t in times)
            v = int(9000 * math.sin(2 * math.pi * 880 * i / rate)) if on else 0
            frames += struct.pack("<h", v)
        with wave.open(wav, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(rate)
            w.writeframes(bytes(frames))
        to_ogg(wav, os.path.join(dst, "test-metronome.ogg"))
    lines = ["osu file format v14", "", "[General]", "AudioFilename: audio.ogg", "AudioLeadIn: 0", "Mode: 0", "",
             "[Metadata]", "Title:Metronome", "Artist:Nxile test", "Version:test", "Creator:Nxile", "",
             "[Difficulty]", "HPDrainRate:2", "CircleSize:2", "OverallDifficulty:0", "ApproachRate:5", "SliderMultiplier:1.4",
             "SliderTickRate:1", "", "[TimingPoints]", "0,1000,4,2,0,60,1,0", "", "[HitObjects]"]
    for i, t in enumerate(times):
        lines.append(f"256,192,{t},{5 if i == 0 else 1},0,0:0:0:0:")
    with open(os.path.join(dst, "test-metronome.osu"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    a = os.path.join(dst, "test-metronome.ogg")
    return {"id": "test-metronome", "title": "Metronome", "artist": "Nxile test", "version": "test", "stars": 0.0,
            "length_ms": times[-1], "map": "test-metronome.osu", "audio": "test-metronome.ogg", "sha1": sha1(a), "size": os.path.getsize(a)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--dst", required=True)
    ap.add_argument("--count", type=int, default=12)
    ap.add_argument("--test", action="store_true")
    a = ap.parse_args()
    src, dst = os.path.expanduser(a.src), os.path.expanduser(a.dst)
    os.makedirs(dst, exist_ok=True)
    out = []
    if a.test:
        out.append(metronome(dst))
    picks = spread(collect(src), a.count)
    for c in picks:
        m = c["meta"]
        sid = slug(m.get("Artist", "") + "-" + m.get("Title", "")) + "-" + hashlib.sha1(c["path"].encode()).hexdigest()[:6]
        z = zipfile.ZipFile(c["path"])
        with open(os.path.join(dst, sid + ".osu"), "wb") as f:
            f.write(z.read(c["osu"]))
        with tempfile.TemporaryDirectory() as tmp:
            raw = os.path.join(tmp, "in" + os.path.splitext(c["audio"])[1])
            with open(raw, "wb") as f:
                f.write(z.read(c["audio"]))
            try:
                to_ogg(raw, os.path.join(dst, sid + ".ogg"))
            except subprocess.CalledProcessError:
                print("skip (audio):", sid, file=sys.stderr)
                continue
        ogg = os.path.join(dst, sid + ".ogg")
        out.append({"id": sid, "title": m.get("Title", ""), "artist": m.get("Artist", ""), "version": m.get("Version", ""),
                    "stars": round(c["stars"], 2), "length_ms": c["length"], "map": sid + ".osu", "audio": sid + ".ogg",
                    "sha1": sha1(ogg), "size": os.path.getsize(ogg)})
    with open(os.path.join(dst, "index.json"), "w", encoding="utf-8") as f:
        json.dump({"songs": out}, f, ensure_ascii=False, indent=1)
    print(f"{len(out)} songs in {dst}: " + ", ".join(f"{s['id']} ({s['stars']}*)" for s in out))


if __name__ == "__main__":
    main()
