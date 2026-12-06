# Nxile

NeoForge 1.21.1 hunter-RPG pack for a private 4-player server (singleplayer works too).

- `pack-src/mods.txt` is the mod list (one line per mod). Edit it, then:
  - `python -I tools/resolve.py` finds each mod's newest NeoForge 1.21.1 build and its required libraries (`pack-src/resolve-report.md`).
  - `python -I tools/write_pack.py` writes the packwiz pack in `pack/` (pinned files with hashes).
- `pack-src/overrides/` holds configs, KubeJS and other files copied into the pack.
- `tools/altair_boot.sh` boots the pack as a local test server on altair.
