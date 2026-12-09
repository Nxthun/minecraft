#!/usr/bin/env bash
# Hostile density guard (Phase 21, locked FIX line 67). Measured Dec 9 at night, 3 overworld spots, 4 min each:
# the monster category sat at its vanilla cap (71-74), all hostiles averaged 80 (max 87; the rest are modded hostiles
# outside the category). No spawn change was needed; this fails if a mod later spawns past the cap.
# Run on altair with the test server up and NxileTestA online.
set -u
T=~/nxile-test
FAILS=0
le(){ if [ "${2:-999}" -le "$3" ] 2>/dev/null; then echo "PASS $1 (${2:-none} <= $3)"; else echo "FAIL $1 (${2:-none} > $3)"; FAILS=$((FAILS+1)); fi; }
ge(){ if [ "${2:-0}" -ge "$3" ] 2>/dev/null; then echo "PASS $1 (${2:-none} >= $3)"; else echo "FAIL $1 (${2:-none} < $3)"; FAILS=$((FAILS+1)); fi; }
OUT=$(SPOTS="1500 2500" MIN=3 bash $T/spawn_measure.sh)
echo "$OUT" | sed 's/^/INFO /' | cut -c1-300
mon=$(echo "$OUT" | grep -o "monster=[0-9]*" | cut -d= -f2 | sort -n | tail -1)
avg=$(echo "$OUT" | sed -n 's/^SPAWN max [0-9]* avg \([0-9]*\).*/\1/p')
max=$(echo "$OUT" | sed -n 's/^SPAWN max \([0-9]*\).*/\1/p')
le "monster category stays at the vanilla cap (70, a few over while spawning)" "$mon" 80
le "all hostiles around a lone player at night, settled average (vanilla ~70, measured 80)" "$avg" 95
le "all hostiles, highest settled sample (measured 87)" "$max" 110
ge "night spawning works at all (settled average)" "$avg" 40
echo "SPAWN: $FAILS failures"
