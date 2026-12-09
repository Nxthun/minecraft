#!/usr/bin/env bash
# Rolls chest loot tables N times through /loot (global loot modifiers apply, like a real chest) and counts the
# Relics relics and RPG Series gear in what comes out. Phase 19 (locked line 69). Prints one line per table:
#   <table> rolls <N> relics <n> rpg <n> items <n>
# Usage on altair with the test server up and NxileTestA online (Relics only rolls for a player): bash loot_measure.sh [N] [table ...]
set -u
T=~/nxile-test
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
N=${1:-200}; shift || true
TABLES=${*:-"minecraft:chests/simple_dungeon minecraft:chests/desert_pyramid minecraft:chests/jungle_temple minecraft:chests/bastion_treasure minecraft:chests/stronghold_library minecraft:chests/ancient_city"}
O="execute in minecraft:overworld run"; X=-430; Y=200; Z=370
RPG="wizards|paladins|rogues|archers|jewelry|rpg_series|relics_rpg|arsenal|skill_tree"   # RPG Series item namespaces
R "$O forceload add $X $Z" >/dev/null; sleep 2
for t in $TABLES; do
  out=""
  for i in $(seq 1 $((N / 10))); do
    args=()
    for j in 1 2 3 4 5 6 7 8 9 10; do
      args+=("$O setblock $X $Y $Z minecraft:air" "$O setblock $X $Y $Z minecraft:barrel" "execute as NxileTestA in minecraft:overworld positioned $X $Y $Z run loot insert $X $Y $Z loot $t" "$O data get block $X $Y $Z Items")
    done
    out="$out
$(R "${args[@]}" | grep -o 'id: "[a-z0-9_.-]*:[a-z0-9_/.-]*"')"
  done
  ids=$(printf '%s\n' "$out" | sed -n 's/id: "\(.*\)"/\1/p')
  rel=$(printf '%s\n' "$ids" | grep -c '^relics:')
  rpg=$(printf '%s\n' "$ids" | grep -E -c "^($RPG):")
  echo "$t rolls $N relics $rel rpg $rpg items $(printf '%s\n' "$ids" | grep -c .)"
done
R "$O setblock $X $Y $Z minecraft:air" "$O forceload remove $X $Z" >/dev/null
