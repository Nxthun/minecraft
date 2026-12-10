#!/usr/bin/env python3
"""List an untrusted jar/zip without extracting: flags anything that is not class/json/asset/meta data.
Usage: python3 -I domains_jarlist.py file.jar [file.zip ...]"""
import sys, zipfile, collections

OK_EXT = (".class", ".json", ".png", ".mcmeta", ".nbt", ".lang", ".ogg", ".toml", ".MF", ".txt", ".md",
          ".accesswidener", ".cfg", ".properties", ".snbt", ".fsh", ".vsh", ".glsl", ".jpg", ".SF", ".RSA")
for path in sys.argv[1:]:
    z = zipfile.ZipFile(path)
    names = [i.filename for i in z.infolist() if not i.is_dir()]
    tops = collections.Counter(n.split("/")[0] for n in names)
    exts = collections.Counter(("." + n.rsplit(".", 1)[1]) if "." in n.rsplit("/", 1)[-1] else "(none)" for n in names)
    print(f"== {path}: {len(names)} files, {sum(i.file_size for i in z.infolist())} bytes uncompressed")
    print("  top dirs:", dict(tops.most_common(20)))
    print("  exts:", dict(exts.most_common(30)))
    odd = [n for n in names if not n.endswith(OK_EXT)]
    print("  unusual:", odd[:60])
    nested = [n for n in names if n.endswith((".jar", ".so", ".dll", ".dylib", ".sh", ".exe", ".bat", ".py", ".jnilib", ".zip"))]
    print("  nested jars/natives/scripts:", nested)
    for n in names:
        if n.endswith(("mods.toml", "neoforge.mods.toml", "MANIFEST.MF", "pack.mcmeta")) or n.endswith(".mixins.json") or (n.count("/") == 0 and n.endswith(".json")):
            data = z.read(n).decode("utf-8", "replace")
            print(f"  --- {n} ({len(data)} chars)")
            print("    " + data[:1500].replace("\n", "\n    "))
