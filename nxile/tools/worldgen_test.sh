#!/usr/bin/env bash
# Nxile worldgen timing on altair: same seed, Chunky radius R, with and without Regions Unexplored.
set -u
T=~/nxile-test; R=${R:-500}
for variant in with_ru without_ru; do
  EX=""; [ $variant = without_ru ] && EX="regions-unexplored"
  KEEP=1 FRESH=1 EXCLUDE="$EX" bash $T/altair_boot.sh 2>&1 | grep -E "result|excluded|fresh|Done \(" 
  S=$(date +%s)
  python3 $T/rcon.py "chunky world minecraft:overworld" "chunky center 0 0" "chunky radius $R" "chunky start" > /dev/null
  until grep -q "Task finished for minecraft:overworld" $T/server/logs/latest.log 2>/dev/null; do sleep 10; [ $(( $(date +%s) - S )) -gt 3600 ] && { echo "$variant: pregen timeout"; break; }; done
  E=$(( $(date +%s) - S ))
  CH=$(grep -o "Task finished for minecraft:overworld. Processed: [0-9]* chunks" $T/server/logs/latest.log | grep -o "[0-9]* chunks" | tail -1)
  echo "$variant: radius $R, $CH in ${E}s"
  python3 $T/rcon.py "spark tps" | tail -6
  # biome sample: what's at a ring of points
  python3 $T/rcon.py "locate biome #minecraft:is_overworld" > /dev/null
  P=$(cat $T/server/server.pid); [ "$(readlink /proc/$P/cwd)" = "$(readlink -f $T/server)" ] || exit 4; kill $P; for i in $(seq 1 60); do kill -0 $P 2>/dev/null || break; sleep 2; done; kill -9 $P 2>/dev/null
  # count biomes in region files is heavy; record the region folder size instead
  echo "$variant: region dir $(du -sh $T/server/world/region | cut -f1)"
  cp -r $T/server/world $T/world-$variant 2>/dev/null
done
