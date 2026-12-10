#!/usr/bin/env bash
# Brand check on altair: sync the client from the pack, launch with no server, screenshot the loading screen while it
# loads, then the title screen, and print the window title. Leaves the client up for more shots; stop it with
#   python3 ~/nxile-test/lclient/client_linux.py stop
# Run niced: nice -n 19 ionice -c3 bash brand_shots.sh
set -u
T=~/nxile-test; C=$T/lclient
export NX_NEOFORGE=21.1.268 NX_DISPLAY=79 ALSOFT_DRIVERS=null
CL="python3 $C/client_linux.py"
log(){ echo "[$(date +%T)] $*"; }
rm -f $C/game/options.txt $C/game/config/defaultoptions/knownkeys.txt
python3 -m http.server 25943 --bind 127.0.0.1 -d $T/pack > /dev/null 2>&1 & HTTP=$!
sleep 1
(cd $C/game && java -jar $T/packwiz-installer-bootstrap.jar --bootstrap-no-update -g -s client http://127.0.0.1:25943/pack.toml > packwiz.log 2>&1)
PW=$?; kill $HTTP
[ $PW -ne 0 ] && { log "client packwiz failed"; tail -20 $C/game/packwiz.log; exit 3; }
[ -f $C/game/config/defaultoptions/options.txt ] && cp $C/game/config/defaultoptions/options.txt $C/game/options.txt
$CL install > /dev/null || exit 3
rm -f $C/shots/brand-load-*.png
$CL launch --name NxileBrand --xmx 6G || exit 5
log "launched"
( n=0; while [ $n -lt 40 ]; do sleep 12; n=$((n+1)); $CL screenshot brand-load-$n.png > /dev/null 2>&1; done ) & SHOOT=$!
$CL wait-title --timeout 1200; WT=$?
kill $SHOOT 2>/dev/null
log "wait-title exit $WT"
sleep 8
$CL screenshot brand-title.png
DISPLAY=:79 xdotool search --class java 2>/dev/null | while read w; do DISPLAY=:79 xprop -id $w WM_NAME 2>/dev/null; done | sort -u
ls $C/shots | grep -c brand-load
