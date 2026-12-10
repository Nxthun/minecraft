#!/usr/bin/env bash
# World-gen freeze fix checks on altair (Dec 10), seed 20261210 (the seed that hung), throwaway server ~/nxile-domains/srvA.
#   baseline  A1 (prototype world, RU in_structure filters switched off by the workaround datapack): scan only
#   fixed     A4: new nxile jar + kubejs/data overrides (nxile:in_structure), no workaround -> wgaudit 0/8, pregen must finish
#   before    A5: new nxile jar, no overrides (lithostitched:in_structure as shipped) -> wgaudit 8/0, pregen expected to hang
# ONLY=A4: rerun just the fixed world.
# Usage (on altair): nice -n 19 ionice -c3 bash wgfix_checks.sh <nxile jar> <overrides dir holding regions_unexplored/>
set -u
D=~/nxile-domains; S=$D/srvA; JAR=$1; OV=$2
log(){ echo "[$(date +%T)] $*"; }
[ -f $S/nxile-jar-prototype.jar ] || cp $S/mods/nxile-0.1.0.jar $S/nxile-jar-prototype.jar
cp "$JAR" $S/mods/nxile-0.1.0.jar
rm -rf $S/kubejs/data/regions_unexplored $S/w4 $D/out/wgfix-A4
[ "${ONLY:-}" = A4 ] || rm -rf $S/w5 $D/out/wgfix-A1 $D/out/wgfix-A5
[ "${ONLY:-}" = A4 ] || { log "baseline A1"; bash $D/tools/domains_run.sh wgfix 1 scanonly; }
cp -r "$OV/regions_unexplored" $S/kubejs/data/
log "fixed A4"; bash $D/tools/domains_run.sh wgfix 4
rm -rf $S/kubejs/data/regions_unexplored
[ "${ONLY:-}" = A4 ] || { log "before A5"; bash $D/tools/domains_run.sh wgfix 5; }
echo "== summary"
for w in A1 A4 A5; do
  echo "-- $w"; cat $D/out/wgfix-$w/wgaudit.txt $D/out/wgfix-$w/pregen.txt $D/out/wgfix-$w/stall.txt $D/out/wgfix-$w/wgscan.txt $D/out/wgfix-$w/wgaudit-after.txt 2>/dev/null | grep -v "^$"
done
ps -o pid,cmd -u "$(id -u)" | grep -E "java|Xvfb" | grep "nxile-domains" | grep -v grep || echo "nothing of ours running"
