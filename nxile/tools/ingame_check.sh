#!/usr/bin/env bash
# Nxile in-game check on altair (local test server + headless client, 127.0.0.1 only).
#   bash ingame_check.sh up     sync pack to server + client, boot server (KEEP), launch client, wait until joined
#   bash ingame_check.sh down   stop client, Xvfb and server
# Everything else is driven with rcon.py and client_linux.py between up and down.
set -u
T=~/nxile-test; S=$T/server; C=$T/lclient
export NX_NEOFORGE=21.1.268 NX_DISPLAY=79 ALSOFT_DRIVERS=null   # no sound card here: OpenAL Soft null output still plays and keeps time
CL="python3 $C/client_linux.py"
log(){ echo "[$(date +%T)] $*"; }

case "${1:-}" in
up)
  # placeholder Haven town (kept out of the repo): the mod pastes it on first start
  [ -f $T/haven.schem ] && mkdir -p $S/world/nxile && cp -f $T/haven.schem $S/world/nxile/haven.schem
  KEEP=1 bash $T/altair_boot.sh || { log "server boot failed"; exit 4; }
  # a hunter without a house gets the house card over the game at login: it would cover every picture and take the keys
  [ -z "${NOHOUSE:-}" ] && python3 $T/rcon.py "nxile look testset NxileTestA NXA 2 Ashford" "nxile look testset NxileTestB NXB 5 Seven" "nxile look testset ${NAME:-NxileTest} NXT 3 Testers" > /dev/null
  log "syncing client (fresh options, as a new player would have)"
  rm -f $C/game/options.txt $C/game/config/defaultoptions/knownkeys.txt
  python3 -m http.server 25943 --bind 127.0.0.1 -d $T/pack > /dev/null 2>&1 & HTTP=$!
  sleep 1
  (cd $C/game && java -jar $T/packwiz-installer-bootstrap.jar --bootstrap-no-update -g -s client http://127.0.0.1:25943/pack.toml > packwiz.log 2>&1)
  PW=$?; kill $HTTP
  # Default Options writes its options.txt only when none exists; the harness writes one, so seed it first
  [ -f $C/game/config/defaultoptions/options.txt ] && cp $C/game/config/defaultoptions/options.txt $C/game/options.txt
  [ $PW -ne 0 ] && { log "client packwiz failed"; tail -20 $C/game/packwiz.log; exit 3; }
  $CL install > /dev/null || exit 3
  # CLIENT_PRESTART="commands": run after install (which resets options and shaders), before launch
  [ -n "${CLIENT_PRESTART:-}" ] && { bash -c "$CLIENT_PRESTART" && log "client prestart done" || log "client prestart failed"; }
  $CL launch --name ${NAME:-NxileTest} --server 127.0.0.1:25941 --xmx ${XMX:-6G} || exit 5
  $CL wait-title --timeout 1200 || exit 5
  $CL wait-joined --timeout 900 || exit 5
  python3 $T/rcon.py "op ${NAME:-NxileTest}" "gamemode survival ${NAME:-NxileTest}" "time set day" "weather clear" "nxile rift auto off"
  log "joined"
  ;;
down)
  $CL stop
  # only a pid whose working dir is our test server: a reused pid could belong to the live server under /srv
  PID=$(cat $S/server.pid 2>/dev/null)
  if [ -n "$PID" ] && [ "$(readlink /proc/$PID/cwd 2>/dev/null)" = "$(readlink -f $S)" ]; then
    python3 $T/rcon.py stop > /dev/null 2>&1
    for i in $(seq 1 30); do kill -0 $PID 2>/dev/null || break; sleep 2; done
    [ "$(readlink /proc/$PID/cwd 2>/dev/null)" = "$(readlink -f $S)" ] && kill -9 $PID
  fi
  log "all stopped"
  ;;
*) echo "usage: ingame_check.sh up|down"; exit 1;;
esac
