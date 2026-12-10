#!/usr/bin/env bash
# Nxile boot test on altair: install NeoForge + the pack as a server, start it, wait for "Done" or a crash, stop it.
# Run from Vega:  scp -r nxile/pack altair:~/nxile-test/ && scp nxile/tools/altair_boot.sh altair:~/nxile-test/ && ssh altair 'bash ~/nxile-test/altair_boot.sh'
# Local test only: binds 127.0.0.1, ports 25941 (game) 25942 (rcon) 25943 (pack http). Never touches /srv.
set -u
T=~/nxile-test; S=$T/server; NEO=$(sed -n 's/^neoforge = "\(.*\)"/\1/p' $T/pack/pack.toml)
mkdir -p $S; cd $S
log(){ echo "[$(date +%T)] $*"; }

if [ ! -f "libraries/net/neoforged/neoforge/$NEO/unix_args.txt" ]; then
  log "installing NeoForge $NEO server"
  curl -sSfL -o neoforge-installer.jar "https://maven.neoforged.net/releases/net/neoforged/neoforge/$NEO/neoforge-$NEO-installer.jar" || exit 2
  java -jar neoforge-installer.jar --installServer > install.log 2>&1 || { tail -20 install.log; exit 2; }
  rm -f neoforge-installer.jar run.bat
fi

log "syncing pack (server side)"
python3 -m http.server 25943 --bind 127.0.0.1 -d $T/pack > /dev/null 2>&1 & HTTP=$!
sleep 1
java -jar $T/packwiz-installer-bootstrap.jar --bootstrap-no-update -g -s server http://127.0.0.1:25943/pack.toml > packwiz.log 2>&1
PW=$?; kill $HTTP
[ $PW -ne 0 ] && { log "packwiz failed ($PW)"; tail -30 packwiz.log; exit 3; }
# EXCLUDE="pattern1 pattern2": move matching jars out for this run (packwiz puts them back next sync)
mkdir -p $T/held; mv $T/held/*.jar mods/ 2>/dev/null
for pat in ${EXCLUDE:-}; do for j in mods/$pat*; do [ -f "$j" ] && mv "$j" $T/held/ && log "excluded $(basename "$j")"; done; done
[ "${FRESH:-0}" = 1 ] && rm -rf world && log "fresh world"
# PRESTART="commands": run in the server folder after the sync, before the start (config tweaks, world datapacks)
[ -n "${PRESTART:-}" ] && { bash -c "$PRESTART" && log "prestart done" || log "prestart failed"; }
log "mods on disk: $(ls mods | wc -l)"

echo "eula=true" > eula.txt   # local test server only
[ -f rcon.pw ] || head -c 12 /dev/urandom | base64 | tr -dc A-Za-z0-9 > rcon.pw
cat > server.properties <<EOF
server-ip=127.0.0.1
server-port=25941
online-mode=false
enable-rcon=true
rcon.port=25942
rcon.password=$(cat rcon.pw)
level-seed=nxile-test-1
motd=Nxile test
view-distance=8
simulation-distance=6
spawn-protection=0
max-tick-time=${MAXTICK:-60000}
allow-flight=true
broadcast-rcon-to-ops=false
broadcast-console-to-ops=false
EOF
echo "-Xms4G -Xmx10G" > user_jvm_args.txt

log "starting server"
if ss -ltn 2>/dev/null | grep -q ':25941 '; then log "port 25941 busy (an earlier KEEP=1 server?): run ingame_check.sh down first"; exit 3; fi
rm -f logs/latest.log
START=$(date +%s)
nohup java @user_jvm_args.txt @libraries/net/neoforged/neoforge/$NEO/unix_args.txt nogui > console.log 2>&1 < /dev/null & PID=$!
echo $PID > server.pid
RESULT=timeout
for i in $(seq 1 360); do
  sleep 5
  if grep -q 'Done (' logs/latest.log 2>/dev/null; then RESULT=done; break; fi
  if ! kill -0 $PID 2>/dev/null; then RESULT=exited; break; fi
done
log "result: $RESULT after $(( $(date +%s) - START )) s"
grep -m1 'Done (' logs/latest.log 2>/dev/null
echo "errors: $(grep -c -E '/ERROR\]|Exception' logs/latest.log 2>/dev/null)"
[ "$RESULT" != done ] && { tail -40 console.log; ls crash-reports 2>/dev/null; }
echo "${KEEP:-0}" | grep -q 1 && [ "$RESULT" = done ] && { log "KEEP=1: leaving server running (pid $PID)"; exit 0; }
kill $PID 2>/dev/null   # SIGTERM = clean shutdown
for i in $(seq 1 30); do kill -0 $PID 2>/dev/null || break; sleep 2; done
kill -9 $PID 2>/dev/null
log "stopped"
[ "$RESULT" = done ] || exit 4
