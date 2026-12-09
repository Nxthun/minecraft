#!/usr/bin/env bash
# Hostile density (Phase 21, locked FIX line 67): NxileTestA stands in survival at night at a few overworld spots;
# /nxile spawnstats is sampled every 30 s. Prints the samples and a summary line:
#   SPAWN max <n> avg <n> (vanilla: about 70 hostiles around a lone player at most)
# Run on altair with the test server up and NxileTestA online.
set -u
T=~/nxile-test
R(){ python3 $T/rcon.py "$@" | tr -d '\r' | grep -v "^>" | grep .; }
A=NxileTestA
SPOTS=${SPOTS:-"1500 2500 -2200 1800 3000 -3000"}
MIN=${MIN:-4}
# remember what this changes and put it back on exit (as hud_tests.sh does)
DIFF0=$(R "difficulty" | sed -n 's/.*difficulty is \([A-Za-z]*\).*/\1/p' | tr A-Z a-z)
TIME0=$(R "time query daytime" | sed -n 's/.*time is \([0-9]*\).*/\1/p')
CYC0=$(R "gamerule doDaylightCycle" | sed -n 's/.*set to: \([a-z]*\).*/\1/p')
GM0=$(R "data get entity $A playerGameType" | sed -n 's/.*: \([0-9]\).*/\1/p'); GMS=(survival creative adventure spectator)
restore(){ R "gamerule doDaylightCycle ${CYC0:-true}" "time set ${TIME0:-6000}" "difficulty ${DIFF0:-normal}" "weather clear" \
  "gamemode ${GMS[${GM0:-0}]} $A" "effect clear $A" >/dev/null; }
trap restore EXIT
R "gamerule doDaylightCycle false" "time set 18000" "weather clear" "difficulty normal" "gamemode survival $A" \
  "effect give $A minecraft:resistance infinite 255 true" "effect give $A minecraft:regeneration infinite 255 true" \
  "effect give $A minecraft:saturation infinite 255 true" >/dev/null
set -- $SPOTS
all=""
while [ $# -ge 2 ]; do
  x=$1; z=$2; shift 2
  R "execute in minecraft:overworld run spreadplayers $x $z 0 1 false $A" "execute at $A run kill @e[type=!player,type=!item_frame,type=!painting,type=!item,distance=..200]" >/dev/null 2>&1
  for i in $(seq 1 $((MIN * 2))); do
    sleep 30
    s=$(R "nxile spawnstats" | tail -1)
    n=$(printf '%s' "$s" | sed -n 's/.*hostile \([0-9]*\) categories.*/\1/p')
    echo "spot $x,$z t=$((i * 30))s ${s#spawnstats: }"
    all="$all ${n:-0}"
  done
done
# the summary counts only the second half of each spot's samples (after spawning has had 2 minutes to fill up)
echo "$all" | tr ' ' '\n' | grep . | awk -v per=$((MIN * 2)) '{ i = (NR - 1) % per; if (i >= per / 2) { s += $1; c++; if ($1 > m) m = $1 } } END { printf "SPAWN max %d avg %.0f (settled samples %d)\n", m, (c ? s / c : 0), c }'
