#!/usr/bin/env bash
# Domains world-gen prototype on altair (throwaway): A = pack as is (Tectonic+Terralith+RU), B = Tectonic out,
# ReTerraForged 0.0.37 in (+ its preset datapack in world/datapacks before first start).
# Usage (on altair, niced by the caller or here):  bash domains_run.sh world A 1 [shots]   (one world end to end)
#                                                  bash domains_run.sh down               (stop client + server)
# Server dirs ~/nxile-domains/srvA|srvB, worlds w1..w3 inside them, output ~/nxile-domains/out/<V><n>/.
# Ports 25941 (game) 25942 (rcon), 127.0.0.1 only. Stops only PIDs it recorded itself.
set -u
D=~/nxile-domains; TOOLS=$D/tools; O=minecraft:overworld; P=DomTest
SEEDS=(x 20261210 8675309 4815162342 20261210 20261210 20261210)   # 6: Domains P0   # 4, 5: world-gen freeze fix checks (wgfix), seed 1 again
export NX_NEOFORGE=21.1.268 NX_DISPLAY=${NX_DISPLAY:-83} NX_LCLIENT=$D/lclient ALSOFT_DRIVERS=null
NICE="nice -n 19 ionice -c3"
log(){ echo "[$(date +%T)] $*"; }
CL(){ $NICE python3 $D/lclient/client_linux.py "$@"; }
R(){ DR_SRV=$SRV timeout 300 python3 $TOOLS/domains_rcon.py "$@" | tr -d '\r'; }

srv_pid_ok(){ # recorded pid alive and its cwd is one of our server dirs
  local pid; pid=$(cat $D/server.pid 2>/dev/null) || return 1
  [ -n "$pid" ] || return 1
  case "$(readlink /proc/$pid/cwd 2>/dev/null)" in $D/srvA|$D/srvB) return 0;; *) return 1;; esac; }

down(){
  [ -f $D/lclient/run/client.pid ] && CL stop >/dev/null 2>&1
  if srv_pid_ok; then
    local pid; pid=$(cat $D/server.pid); SRV=$(readlink /proc/$pid/cwd)
    if [ "${STALLED:-0}" = 1 ]; then kill $pid
    else timeout 120 bash -c "DR_SRV=$SRV python3 $TOOLS/domains_rcon.py 'save-all flush' stop" >/dev/null 2>&1; fi
    for i in $(seq 1 60); do kill -0 $pid 2>/dev/null || break; sleep 2; done
    srv_pid_ok && { log "server $pid did not stop: kill -9"; kill -9 $pid; sleep 2; }
  fi
  rm -f $D/server.pid; log "down"; }

up(){ # V n
  V=$1; N=$2; SRV=$D/srv$V; W=w$N; OUT=$D/out/${OUTPFX:-}$V$N; mkdir -p $OUT
  if ss -ltn | grep -qE ':(25941|25942) '; then log "port 25941/25942 busy: not starting"; return 3; fi
  cd $SRV
  echo eula=true > eula.txt
  [ -f rcon.pw ] || head -c 12 /dev/urandom | base64 | tr -dc A-Za-z0-9 > rcon.pw
  cat > server.properties <<EOF
server-ip=127.0.0.1
server-port=25941
online-mode=false
enable-rcon=true
rcon.port=25942
rcon.password=$(cat rcon.pw)
enable-query=false
level-name=$W
level-seed=${SEEDS[$N]}
level-type=minecraft\:normal
motd=Nxile domains prototype
view-distance=12
simulation-distance=6
spawn-protection=0
max-tick-time=-1
allow-flight=true
broadcast-rcon-to-ops=false
broadcast-console-to-ops=false
sync-chunk-writes=false
EOF
  echo "-Xms4G -Xmx8G" > user_jvm_args.txt
  if [ ! -d $W ]; then
    FIRST=1
    mkdir -p $W/datapacks
    # both variants: RU in_structure predicates off (Lithostitched 1.8.1 deadlock in pregen, see domains_fixpack.py)
    [ "${NOFIX:-0}" = 1 ] || cp -r $D/fixpack $W/datapacks/domains-fix
    if [ $V = B ]; then cp $D/dl/reterraforged-preset-1.21.1.zip $W/datapacks/; fi
    [ -n "${EXTRA_DP:-}" ] && cp -r "$EXTRA_DP" $W/datapacks/
  else FIRST=0; fi
  rm -f logs/latest.log
  START=$(date +%s)
  $NICE java @user_jvm_args.txt @libraries/net/neoforged/neoforge/21.1.268/unix_args.txt nogui > console.log 2>&1 < /dev/null &
  PID=$!; echo $PID > $D/server.pid; log "server $V$N pid $PID seed ${SEEDS[$N]} first=$FIRST"
  RESULT=timeout
  for i in $(seq 1 360); do
    sleep 5
    grep -q 'Done (' logs/latest.log 2>/dev/null && { RESULT=done; break; }
    kill -0 $PID 2>/dev/null || { RESULT=exited; break; }
  done
  BOOT=$(( $(date +%s) - START ))
  log "boot $RESULT after $BOOT s"
  [ $FIRST = 1 ] && echo "boot_s=$BOOT" > $OUT/boot.txt
  if [ $RESULT != done ]; then tail -40 console.log > $OUT/boot-fail.txt; ls crash-reports 2>/dev/null | tail -2 >> $OUT/boot-fail.txt; cp logs/latest.log $OUT/latest-bootfail.log 2>/dev/null; down; return 4; fi
  R "gamerule doDaylightCycle false" "gamerule doWeatherCycle false" "time set 6000" "weather clear" >/dev/null
  R "datapack list enabled" > $OUT/datapacks.txt
  return 0; }

getspawn(){ # world spawn from level.dat (after a flush) -> SX SZ, also out/spawn.txt
  R "save-all flush" >/dev/null; sleep 2
  read SX SZ < <(python3 -I $TOOLS/domains_map.py $SRV/$W /dev/null --print-spawn)
  echo "$SX $SZ" > $OUT/spawn.txt; log "spawn $SX $SZ"; }

pregen(){ # after up
  local t0 t1 mon
  getspawn
  R "chunky world $O" "chunky center $SX $SZ" "chunky radius 512" "chunky shape square" > /dev/null
  # "confirm": a task left over from an aborted run makes "start" ask for confirmation (A1, Dec 10)
  t0=$(date +%s); R "chunky start" "chunky confirm" > $OUT/chunky-start.txt
  : > $OUT/mspt.txt
  ( while sleep 10; do echo "$(( $(date +%s) - t0 )) $(R 'tick query' | tr '\n' ' ')" >> $OUT/mspt.txt; done ) & mon=$!
  local last="" lastt=$t0 cur
  until grep -q "Task finished for $O" logs/latest.log 2>/dev/null; do
    sleep 5; [ $(( $(date +%s) - t0 )) -gt 3000 ] && { log "pregen timeout"; echo "pregen_timeout=1" >> $OUT/stall.txt; break; }
    srv_pid_ok || { log "server died during pregen"; break; }
    cur=$(grep -o "Processed: [0-9]* chunks" logs/latest.log | tail -1)
    if [ "$cur" != "$last" ]; then last=$cur; lastt=$(date +%s)
    elif [ $(( $(date +%s) - lastt )) -gt 240 ]; then
      log "pregen stalled at $cur for 240 s: thread dump"; echo "stalled_at=\"$cur\"" >> $OUT/stall.txt
      jcmd $(cat $D/server.pid) Thread.print > $OUT/stall-threads.txt 2>&1; STALLED=1; break
    fi
  done
  t1=$(date +%s); kill $mon 2>/dev/null; wait $mon 2>/dev/null
  [ "${STALLED:-0}" = 1 ] && { echo "pregen_s=STALLED after $(( t1 - t0 )) s, $last" > $OUT/pregen.txt; return 1; }
  sleep 15; R "tick query" > $OUT/tick-idle.txt
  R "save-all flush" >/dev/null
  { echo "pregen_s=$(( t1 - t0 ))"
    grep -o "Task finished for $O. Processed: [0-9]* chunks.*" logs/latest.log | tail -1 | sed 's/^/chunky: /'
    grep -oE "Average time per tick: [0-9.]+ms" $OUT/mspt.txt | grep -oE "[0-9.]+" | awk '{s+=$1; if($1>m)m=$1; n++} END {printf "mspt_avg=%.1f mspt_max_sample=%.1f samples=%d\n", s/n, m, n}'
    grep -oE "P95: [0-9.]+ms" $OUT/mspt.txt | grep -oE "[0-9.]+" | awk '{s+=$1; if($1>m)m=$1; n++} END {printf "p95_avg=%.1f p95_max=%.1f\n", s/n, m}'
    echo "idle: $(grep -oE 'Average time per tick: [0-9.]+ms' $OUT/tick-idle.txt)"
  } > $OUT/pregen.txt
  cat $OUT/pregen.txt; }

collect(){ # after down: logs, sizes, errors
  cp $SRV/logs/latest.log $OUT/latest.log 2>/dev/null
  { echo "region_bytes=$(du -sb $SRV/$W/region | cut -f1)"; echo "world_bytes=$(du -sb $SRV/$W | cut -f1)"
    echo "errors=$(grep -c '/ERROR\]' $OUT/latest.log) warns=$(grep -c '/WARN\]' $OUT/latest.log)"; } > $OUT/size.txt
  grep -E '/(ERROR|WARN)\]' $OUT/latest.log | sed -E 's/^\[[^]]*\] //; s/[0-9]+/N/g' | cut -c1-200 | sort | uniq -c | sort -rn | head -40 > $OUT/errs.txt
  grep -iE 'reterraforged|tectonic' $OUT/latest.log | cut -c1-250 | head -40 > $OUT/gen-mod-lines.txt
  cat $OUT/size.txt; }

# ---- client shots ----
over(){ # x z  -> sets SY (surface y of motion_blocking_no_leaves), player left there
  R "execute in $O run tp $P $1 330 $2" >/dev/null
  for k in $(seq 1 15); do sleep 1
    R "execute in $O positioned $1 0 $2 positioned over motion_blocking_no_leaves run tp $P ~ ~ ~" | grep -q "not loaded" || break; done
  SY=$(R "data get entity $P Pos[1]" | grep -oE '[-0-9.]+d?$' | grep -oE '^-?[0-9]+' ); }
shot(){ # name x z kind(aerial|ground)
  local nm=$1 x=$2 z=$3
  over $x $z
  if [ $4 = aerial ]; then R "execute in $O run tp $P $((x-90)) $((SY+90)) $z facing $x $SY $z" >/dev/null
  elif [ $4 = cliff ]; then # from 70 out over the water, 30 up, looking back at the cliff top
    R "execute in $O run tp $P $((x+${5:-1}*70)) $((SY+30)) $((z+${6:-0}*70)) facing $x $SY $z" >/dev/null
  else # ground: 4 above the top block incl. leaves and buildings (2 above the terrain put the camera inside walls)
    R "execute in $O positioned $x 0 $z positioned over motion_blocking run tp $P ~ ~4 ~ 180 6" >/dev/null; fi
  sleep ${EXTRA:-3}; CL wait-ready --settle 20 >/dev/null 2>&1; CL screenshot $OUT/shot-$nm.png >/dev/null
  echo "$nm $x $SY $z $4" >> $OUT/shots.txt; }
locate(){ # archetype biome... -> best "x z dist biome" within 2500
  local best="" bd=999999
  for b in "$@"; do
    local r; r=$(R "execute in $O positioned $SX 64 $SZ run locate biome $b")
    local x z d; x=$(echo "$r" | sed -n 's/.*at \[\(-\?[0-9]*\), [^,]*, \(-\?[0-9]*\)\] (\([0-9]*\) blocks.*/\1/p')
    z=$(echo "$r" | sed -n 's/.*at \[\(-\?[0-9]*\), [^,]*, \(-\?[0-9]*\)\] (\([0-9]*\) blocks.*/\2/p')
    d=$(echo "$r" | sed -n 's/.*at \[\(-\?[0-9]*\), [^,]*, \(-\?[0-9]*\)\] (\([0-9]*\) blocks.*/\3/p')
    [ -n "$d" ] && [ "$d" -lt "$bd" ] && [ "$d" -le 2500 ] && { bd=$d; best="$x $z $d $b"; }
  done; echo "$best"; }

shots(){ # after pregen: client joins in spectator; common views at 0,0 then archetypes
  : > $OUT/shots.txt
  local m; m=$(nvidia-smi --query-gpu=memory.used --format=csv,noheader,nounits | head -1)
  [ "$m" -gt 16000 ] && { log "GPU busy ($m MiB): skip shots"; return 1; }
  CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-launch.txt 2>&1 || { log "client launch failed"; return 1; }
  CL wait-title --timeout 900 >> $OUT/client-launch.txt 2>&1 || { log "client title timeout"; return 1; }
  CL wait-joined --timeout 600 >> $OUT/client-launch.txt 2>&1 || { log "client join failed"; return 1; }
  R "gamemode spectator $P" "effect clear $P" "nxile rift auto off" "time set 6000" "weather clear" >/dev/null
  sleep 5; CL wait-ready --settle 5 >/dev/null 2>&1; CL key F1 >/dev/null
  [ -n "${SX:-}" ] || read SX SZ < $OUT/spawn.txt
  shot spawn-aerial $SX $SZ aerial; shot spawn-ground $SX $SZ ground
  # archetypes: nearest spots inside the pregenerated 1024 area, found from the region files (arche.txt, domains_map.py).
  # /locate biome ran on the server thread for up to 68 s in A1 and timed the client out.
  local nm x z k dx dz
  while read nm x z k dx dz; do shot $nm $x $z $k $dx $dz; done < $OUT/arche.txt
  EXTRA=30 shot origin-aerial 0 0 aerial   # last: far from spawn in B, needs fresh generation
  cp $D/lclient/game/logs/latest.log $OUT/client-latest.log 2>/dev/null
  CL stop >/dev/null 2>&1; log "shots done: $(wc -l < $OUT/shots.txt)"; }

mapit(){
  $NICE python3 -I $TOOLS/domains_map.py $SRV/$W $OUT/map.png --json $OUT/map.json --arche $OUT/arche.txt --cx $SX --cz $SZ \
    --label "$V   seed ${SEEDS[$N]}" > $OUT/map.txt 2>&1; tail -c 600 $OUT/map.txt; }

client_variant(){ # put the right worldgen jars in the client's mods for V
  local M=$D/lclient/game/mods
  if [ $1 = B ]; then
    [ -f $M/tectonic-3.0.28-neoforge-21.1.jar ] && mv $M/tectonic-3.0.28-neoforge-21.1.jar $D/held-tectonic-client.jar
    cp -n $D/dl/reterraforged-0.0.37-neoforge-1.21.1.jar $M/
  else
    rm -f $M/reterraforged-0.0.37-neoforge-1.21.1.jar
    [ -f $D/held-tectonic-client.jar ] && mv $D/held-tectonic-client.jar $M/tectonic-3.0.28-neoforge-21.1.jar
  fi; }

case "${1:-}" in
world)
  V=$2; N=$3; SH=${4:-}
  log "=== world $V$N"
  up $V $N || exit $?
  pregen || SH=""
  mapit   # after pregen's save-all flush: map + archetype spots for the shots
  if [ "$SH" = shots ]; then client_variant $V; shots || CL stop >/dev/null 2>&1; fi
  down; collect
  log "=== world $V$N finished";;
shotsonly) # existing world: (re)map offline, boot, client shots, stop (pregen numbers and logs of the first run are kept)
  V=$2; N=$3; SRV=$D/srv$V; W=w$N; OUT=$D/out/$V$N
  log "=== shots $V$N"
  read SX SZ < $OUT/spawn.txt; mapit
  up $V $N || exit $?
  client_variant $V; shots || CL stop >/dev/null 2>&1
  down; log "=== shots $V$N finished";;
wgfix) # world-gen freeze fix (Dec 10): A, world N (4 = fixed pack, 5 = Lithostitched as is; 1 = the prototype world, scan only),
       # no prototype workaround datapack. srvA/kubejs/data/regions_unexplored (the fix overrides) is set up by the caller.
  V=A; N=$2; export NOFIX=1 OUTPFX=wgfix-
  log "=== wgfix A$N"
  up A $N || exit $?
  R "nxile wgaudit" > $OUT/wgaudit.txt; cat $OUT/wgaudit.txt
  if [ "${3:-}" != scanonly ]; then pregen || true; fi
  [ "${STALLED:-0}" = 1 ] || { R "nxile wgaudit scan 480" > $OUT/wgscan.txt; cat $OUT/wgscan.txt; }
  [ "${STALLED:-0}" = 1 ] || { R "nxile wgaudit" > $OUT/wgaudit-after.txt; cat $OUT/wgaudit-after.txt; }
  down; collect
  log "=== wgfix A$N finished";;
p0) # Domains P0 (worldgen-plan-v1) on world A6: srvA/kubejs/data has the RU fix; EXTRA_DP = Lower Nether datapack
  V=A; N=6; export NOFIX=1 OUTPFX=p0-
  log "=== p0 boot 1"
  up A 6 || exit $?
  OW=minecraft:overworld; DA=nxile:domain/a; DB=nxile:domain/b
  rss(){ ps -o rss= -p $(cat $D/server.pid) | awk '{printf "%d MB", $1/1024}'; }
  mspt(){ sleep 30; R "tick query" | grep -oE "Average time per tick: [0-9.]+ms" | head -1; }
  { echo "rss after boot: $(rss)"
    R "nxile domain create a 0 0" "nxile domain create b 50000 50000" "nxile domain list"
    echo "-- identical generation (Domain vs overworld, same x/z):"
    R "nxile domain compare $DA $OW 60000 60000 3" "nxile domain compare $DB $OW 50000 50000 3"
    echo "-- lower nether vs upper nether:"
    R "nxile domain compare nxile:lower_nether minecraft:the_nether 0 0 3" "nxile domain compare nxile:lower_nether minecraft:the_nether 2000 -1500 3"
    echo "-- structures in the lower nether:"
    for st in minecraft:fortress minecraft:bastion_remnant; do t=$(date +%s%N); r=$(R "execute in nxile:lower_nether run locate structure $st"); echo "$st: $r ($(( ($(date +%s%N)-t)/1000000 )) ms)"; done
    echo "-- scout (worker thread), MSPT during:"
    R "nxile domain scout b minecraft:sunflower_plains 30000" "nxile domain scout b #regions_unexplored:all_overworld 30000" "nxile domain scout b #minecraft:is_ocean 30000"
    R "tick query" | grep -oE "Average time per tick: [0-9.]+ms|P95: [0-9.]+ms" | tr '\n' ' '; echo
    sleep 20; grep -a "\[domain\] scout" logs/latest.log | sed 's/.*\[domain\] //'
    echo "-- load: 13x13 force-loaded chunks per area"
    echo "idle: $(mspt) rss $(rss)"
    R "execute in $OW run forceload add -96 -96 96 96" >/dev/null; echo "overworld area: $(mspt) rss $(rss)"
    R "execute in $DA run forceload add -96 -96 96 96" "execute in $DB run forceload add 49904 49904 50096 50096" >/dev/null
    echo "overworld + 2 Domain areas: $(mspt) rss $(rss)"
    R "execute in $OW run forceload remove all" "execute in $DA run forceload remove all" "execute in $DB run forceload remove all" >/dev/null
    R "execute in $DB run setblock 50000 250 50000 minecraft:gold_block"
  } 2>&1 | tee $OUT/p0-1.txt
  # Chunky r512 in Domain b
  t0=$(date +%s); R "chunky world $DB" "chunky center 50000 50000" "chunky radius 512" "chunky shape square" "chunky start" "chunky confirm" >/dev/null
  until grep -q "Task finished for $DB" logs/latest.log 2>/dev/null; do sleep 5; [ $(( $(date +%s) - t0 )) -gt 1500 ] && { echo "chunky timeout"; break; }; done
  echo "chunky in $DB: $(( $(date +%s) - t0 )) s; $(grep -o "Task finished for $DB. Processed: [0-9]* chunks.*" logs/latest.log | tail -1)" | tee -a $OUT/p0-1.txt
  # a real client enters a Domain
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    R "op $P" "nxile domain tp b $P" | tee -a $OUT/p0-1.txt
    sleep 10; CL wait-ready --settle 10 >> $OUT/client.txt 2>&1; CL screenshot $OUT/p0-client-domain.png >/dev/null
    R "execute as $P run data get entity @s Dimension" "list" | tee -a $OUT/p0-1.txt
    sleep 20; R "list" | tee -a $OUT/p0-1.txt
    grep -aciE "exception|disconnect" $D/lclient/game/logs/latest.log | sed 's/^/client log exception|disconnect lines: /' | tee -a $OUT/p0-1.txt
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $OUT/p0-1.txt; CL stop >/dev/null 2>&1; fi
  down; cp $SRV/logs/latest.log $OUT/latest-1.log
  log "=== p0 boot 2 (restart)"
  up A 6 || exit $?
  { R "nxile domain list"
    R "execute in $DB if block 50000 250 50000 minecraft:gold_block"
    R "nxile domain compare $DA $OW 60000 60000 2"
    R "nxile domain scout b #regions_unexplored:all_overworld 30000"; sleep 15
    grep -a "\[domain\] scout" logs/latest.log | sed 's/.*\[domain\] //'
    grep -a "\[domain\] rebuilt" logs/latest.log | sed 's/.*\[domain\] //'
  } 2>&1 | tee $OUT/p0-2.txt
  down; cp $SRV/logs/latest.log $OUT/latest-2.log
  grep -aE "/ERROR\]" $OUT/latest-1.log $OUT/latest-2.log | grep -aiE "domain|nxile|lower_nether|dimension" | cut -c1-300 | head -20 > $OUT/p0-errors.txt
  log "=== p0 finished";;
p0persist) # P0: a block placed in Domain b survives a restart (chunk saved and reloaded, not regenerated)
  V=A; N=6; export NOFIX=1 OUTPFX=p0-; DB=nxile:domain/b
  up A 6 || exit $?
  { R "execute in $DB run forceload add 50000 50000" "execute in $DB run setblock 50000 250 50000 minecraft:gold_block" \
      "execute in $DB if block 50000 250 50000 minecraft:gold_block" "save-all flush"; } 2>&1 | tee $OUT/p0-persist.txt
  down
  up A 6 || exit $?
  # the force-load mark is saved with the Domain: after a restart its chunk must be loaded again without re-adding it
  { R "nxile domain list"; sleep 10
    R "execute in $DB if block 50000 250 50000 minecraft:gold_block" "execute in $DB run forceload remove all"; } 2>&1 | tee -a $OUT/p0-persist.txt
  down; log "=== p0persist finished";;
p1) # Domains P1 on world A6 with a non-op survival client and an offline owner "$OWN": see each "##" step in out/p1-A6/p1.txt
  V=A; N=6; export NOFIX=1 OUTPFX=p1-; OWN=Zq9xNoAcct7
  up A 6 || exit $?
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); F=$OUT/p1.txt; : > $F
  t(){ echo "## $*" | tee -a $F; }
  who(){ sleep ${1:-3}; R "nxile domain who $P" | tee -a $F; }
  t "0 setup: enable, the owner's Domain at 100000 0"
  R "deop $P" "nxile domain enable" "nxile domain assign $OWN 100000 0" "nxile domain unguest $OWN $P" "gamerule doImmediateRespawn true" "gamerule keepInventory true" | tee -a $F   # earlier modes may leave the client a guest
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p1.txt 2>&1; then
    R "gamemode survival $P" "time set 6000" "weather clear" > /dev/null
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    t "1 first login: the player's own Domain is made"; who 1
    t "2 a move into minecraft:overworld lands in the own Domain"; R "execute in $O run tp $P 100 120 100" >/dev/null; who
    t "3 travel guard: console tp into the owner's Domain is stopped"; R "execute in $BOB run tp $P 100000 200 0" | tee -a $F; who
    t "4 visit without an invite (from the Nexus) is refused"; R "execute as $P run hub" >/dev/null; sleep 4; R "execute as $P run domain visit $OWN" >/dev/null; who 2
    CL screenshot $OUT/p1-refused.png >/dev/null
    t "5 invited (visit level): the visit works"; R "nxile domain guest $OWN $P 0 visit" | tee -a $F; R "execute as $P run domain visit $OWN" >/dev/null; who
    t "6 a visit-level guest cannot break a block (expect: Test passed = dirt still there)"
    R "execute in $BOB run setblock 100000 199 0 minecraft:barrier" "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run tp $P 100000.5 201 0.5 0 90" >/dev/null
    sleep 4; CL click 640 360 --no-move --hold 2.5 >/dev/null; sleep 1; R "execute in $BOB if block 100000 200 0 minecraft:dirt" | tee -a $F
    t "7 a visit-level guest cannot open a chest (screenshot p1-chest-visit.png: no chest screen)"
    R "execute in $BOB run setblock 100000 200 0 minecraft:chest" >/dev/null; sleep 1; CL click 640 360 --no-move --button right >/dev/null; sleep 2
    CL screenshot $OUT/p1-chest-visit.png >/dev/null; CL key Escape >/dev/null
    t "8 containers level: the chest opens (p1-chest-full.png) and the guest can break (expect: Test passed = air)"
    R "nxile domain guest $OWN $P 0 containers" | tee -a $F; sleep 1; CL click 640 360 --no-move --button right >/dev/null; sleep 2
    CL screenshot $OUT/p1-chest-full.png >/dev/null; CL key Escape >/dev/null; sleep 1
    R "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run tp $P 100000.5 201 0.5 0 90" >/dev/null; sleep 2
    CL click 640 360 --no-move --hold 0.2 >/dev/null; sleep 1; CL click 640 360 --no-move --hold 3 >/dev/null; sleep 1   # first click re-grabs the mouse after the chest screen
    R "execute in $BOB if block 100000 200 0 minecraft:air" | tee -a $F
    t "9 removed by the owner (op unguest): sent to the Nexus"; R "nxile domain unguest $OWN $P" | tee -a $F; who
    t "10 a 1-minute invite ends while inside: sent to the Nexus"; R "nxile domain guest $OWN $P 1 visit" | tee -a $F
    R "execute as $P run domain visit $OWN" >/dev/null; who 2
    R "execute in $BOB run setblock 100000 199 0 minecraft:barrier" "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run tp $P 100000.5 201 0.5 0 90" >/dev/null
    sleep 70; who 1
    t "11 Domain gate from the Nexus returns to where the player left their Domain"
    R "nxile domain home $P" | tee -a $F; R "execute as $P at $P run tp $P ~37 ~ ~11" >/dev/null; who 2
    R "execute as $P run hub" >/dev/null; sleep 3; R "execute as $P run domain home" >/dev/null; who
    t "12 death with the respawn point set in minecraft:overworld: respawn in the own Domain"
    R "execute in $O run spawnpoint $P 0 100 0" "kill $P" | tee -a $F; who 6
    CL screenshot $OUT/p1-home.png >/dev/null
    R "nxile domain guest $OWN $P 0 build" | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; cp $SRV/logs/latest.log $OUT/server-p1-run1.log
  t "13 after a restart: both player Domains and the owner's trusted guest are still there"
  up A 6 || exit $?; R "nxile domain list" | tee -a $F; down
  log "=== p1 finished";;
p1fix) # review fixes on world A6, run once per jar (TAG=before|after): bucket as a visit guest, invite vs trust, op tp of a non-guest
  V=A; N=6; export NOFIX=1 OUTPFX=p1-; OWN=Zq9xNoAcct7
  up A 6 || exit $?
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOBU=${BOBU_OVERRIDE:-$(ou $OWN)}; BOB=nxile:domain/$BOBU; F=$OUT/p1fix-$TAG.txt; : > $F   # the pre-fix jar resolved the name differently
  t(){ echo "## $*" | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile domain assign $OWN 100000 0" "nxile domain unguest $OWN $P" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p1fix.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p1fix.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p1fix.txt 2>&1; then
    R "gamemode survival $P" "time set 6000" > /dev/null; sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    t "A a visit-level guest pours a lava bucket (pass: no lava at 100000 201 0)"
    R "execute as $P run hub" >/dev/null; sleep 3; R "nxile domain guest $OWN $P 0 visit" >/dev/null; R "execute as $P run domain visit $OWN" >/dev/null; sleep 3
    R "execute in $BOB run setblock 100000 199 0 minecraft:barrier" "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run setblock 100002 201 0 minecraft:air" \
      "execute in $BOB run tp $P 100000.5 201 0.5 0 90" "item replace entity $P weapon.mainhand with minecraft:lava_bucket" >/dev/null
    sleep 3; CL click 640 360 --no-move --button right >/dev/null; sleep 2
    R "execute in $BOB unless block 100000 201 0 minecraft:lava" | tee -a $F
    R "execute in $BOB run fill 99997 200 -3 100003 203 3 minecraft:air replace minecraft:lava" "item replace entity $P weapon.mainhand with minecraft:air" >/dev/null
    t "A2 control, build level with the same clicks: lava placed (Test passed), then the dirt broken (Test passed)"
    R "nxile domain guest $OWN $P 0 build" "effect give $P minecraft:fire_resistance 120" "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run tp $P 100000.5 201 0.5 0 90" \
      "item replace entity $P weapon.mainhand with minecraft:lava_bucket" >/dev/null
    sleep 2; CL click 640 360 --no-move --button right >/dev/null; sleep 1; R "execute in $BOB if block 100000 201 0 minecraft:lava" | tee -a $F
    R "execute in $BOB run fill 99997 200 -3 100003 203 3 minecraft:air replace minecraft:lava" "item replace entity $P weapon.mainhand with minecraft:air" \
      "execute in $BOB run setblock 100000 200 0 minecraft:dirt" "execute in $BOB run tp $P 100000.5 201 0.5 0 90" "extinguish $P" "effect give $P minecraft:instant_health 1 5" >/dev/null
    sleep 2; CL click 640 360 --no-move --hold 3 >/dev/null; sleep 1; R "execute in $BOB if block 100000 200 0 minecraft:air" | tee -a $F
    t "B trusted (containers) plus a 1-minute invite: both kept (pass: trusted 1, invites 1), still inside after the invite ends"
    R "nxile domain guest $OWN $P 0 containers" "nxile domain guest $OWN $P 1 visit" >/dev/null; R "nxile domain list" | tee -a $F
    sleep 70; R "nxile domain who $P" | tee -a $F
    t "C op tp of a non-guest stays (pass: still in the owner's Domain after 8 s)"
    R "nxile domain unguest $OWN $P" >/dev/null; sleep 3; R "nxile domain tp $BOBU $P" | tee -a $F; sleep 25; R "nxile domain who $P" | tee -a $F
    t "D first visit to a never-generated Domain spawn (pass: no new Can't-keep-up line, player arrives)"
    FRESH=Zq9xFresh$TAG; FX=$([ "$TAG" = before ] && echo 150000 || echo 200000)
    R "nxile domain unguest $OWN $P" "execute as $P run hub" >/dev/null; sleep 3
    R "nxile domain assign $FRESH $FX 0" "nxile domain guest $FRESH $P 0 visit" | tee -a $F
    N0=$(grep -c "Can't keep up" $SRV/logs/latest.log); R "execute as $P run domain visit $FRESH" >/dev/null; sleep 25
    N1=$(grep -c "Can't keep up" $SRV/logs/latest.log); echo "new Can't-keep-up lines: $((N1-N0))" | tee -a $F; R "nxile domain who $P" | tee -a $F
    grep -a "Can't keep up" $SRV/logs/latest.log | tail -$((N1-N0)) | cut -c1-160 | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== p1fix $TAG finished";;
p1fix2) # second review's fixes on world A6, per jar (TAG=before|after): op-move allowance after a death, invite of a never-joined name, a visit guest's arrow
  V=A; N=6; export NOFIX=1 OUTPFX=p1-; OWN=Zq9xNoAcct7
  up A 6 || exit $?
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  ia(){ python3 -c 'import uuid,sys;v=uuid.UUID(sys.argv[1]).int;print(",".join(str(((v>>(96-32*i))&0xffffffff)-(1<<32 if (v>>(96-32*i))&0x80000000 else 0)) for i in range(4)))' "$1"; }
  BOBU=$(ou $OWN); BOB=nxile:domain/$BOBU; F=$OUT/p1fix2-$TAG.txt; : > $F
  t(){ echo "## $*" | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile domain unguest $OWN $P" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p1fix2.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p1fix2.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p1fix2.txt 2>&1; then
    R "gamemode survival $P" "time set 6000" "gamerule doImmediateRespawn true" "gamerule keepInventory true" > /dev/null; sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    t "E op tp of a non-guest, then death: no visit afterwards (pass: in nxile:haven)"
    R "nxile domain tp $BOBU $P" >/dev/null; sleep 25; R "kill $P" >/dev/null; sleep 6; R "execute as $P run hub" >/dev/null; sleep 3
    R "execute as $P run domain visit $OWN" >/dev/null; sleep 8; R "nxile domain who $P" | tee -a $F
    t "F invite of a name that never joined, wrong case (pass: 0 invite lines)"
    N0=$(grep -c "\[domain\] zq9xnobody invited" $SRV/logs/latest.log); R "execute as $P run domain invite zq9xnobody" >/dev/null; sleep 1
    echo "invite lines: $(( $(grep -c "\[domain\] zq9xnobody invited" $SRV/logs/latest.log) - N0 ))" | tee -a $F
    t "G a visit guest's arrow at the owner's cow (pass: Health 10.0)"
    R "execute as $P run hub" >/dev/null; sleep 2; R "nxile domain guest $OWN $P 0 visit" >/dev/null; R "execute as $P run domain visit $OWN" >/dev/null; sleep 4
    R "execute in $BOB run setblock 100000 199 0 minecraft:barrier" "execute in $BOB run tp $P 100000.5 200 0.5 0 0" "execute in $BOB run kill @e[type=cow,tag=p1t]" \
      "execute in $BOB run summon cow 100006.5 201 0.5 {NoAI:1b,NoGravity:1b,Tags:[\"p1t\"]}" >/dev/null; sleep 1
    R "execute in $BOB run summon arrow 100002.5 201.4 0.5 {Motion:[2.0d,0.0d,0.0d],NoGravity:1b,Owner:[I;$(ia $(ou $P))]}" >/dev/null; sleep 3
    R "execute in $BOB run data get entity @e[type=cow,tag=p1t,limit=1] Health" | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== p1fix2 $TAG finished";;
p2portal) # P2: Nether portals between Domains and their owners' Nether regions (client walks through op-built portals)
  V=A; N=6; export NOFIX=1 OUTPFX=p2-; OWN=Zq9xNoAcct7
  up A 6 || exit $?
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  ME=nxile:domain/$(ou $P); BOB=nxile:domain/$(ou $OWN); F=$OUT/p2portal.txt; : > $F
  t(){ echo "## $*" | tee -a $F; }
  who(){ sleep ${1:-3}; R "nxile domain who $P" | sed 's/; own Domain.*//' | tee -a $F; }
  portal(){ # dim x y z: obsidian frame on the x axis with portal blocks, barrier floor; then the client stands in it
    R "execute in $1 run fill $(($2-1)) $(($3-1)) $(($4-1)) $(($2+4)) $(($3-1)) $(($4+1)) minecraft:barrier" "execute in $1 run fill $2 $3 $4 $(($2+3)) $(($3+4)) $4 minecraft:obsidian" \
      "execute in $1 run fill $(($2+1)) $(($3+1)) $4 $(($2+2)) $(($3+3)) $4 minecraft:air" "execute in $1 run setblock $(($2+1)) $(($3+1)) $4 minecraft:fire" \
      "execute in $1 run fill $2 $3 $(($4+1)) $(($2+3)) $3 $(($4+1)) minecraft:barrier" "execute in $1 run fill $2 $(($3+1)) $(($4+1)) $(($2+3)) $(($3+3)) $(($4+1)) minecraft:air" >/dev/null   # lit like flint and steel; walkway
    sleep 1; R "execute in $1 if block $(($2+1)) $(($3+2)) $4 minecraft:nether_portal" | sed 's/^/portal lit: /' | tee -a $F; }
  # dim x y z (z: inside the portal plane): stand one block south facing north, then walk in like a player (a command
  # teleport into the portal leaves the player standing still, and vanilla never counted that as being in the portal)
  enter(){ R "execute in $1 run tp $P $2 $3 $(echo "$4 + 1" | bc) 180 0" >/dev/null; sleep 12; CL key w --hold 0.3 >/dev/null; }
  NP(){ enter minecraft:the_nether -618.5 61 -619.5; }   # into the fixed Upper Nether portal
  R "deop $P" "nxile domain enable" "nxile domain unguest $OWN $P" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p2.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p2.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p2.txt 2>&1; then
    R "gamemode survival $P" "time set 6000" "effect give $P minecraft:fire_resistance 1000" "effect give $P minecraft:resistance 1000 4" "nxile level $P 10" > /dev/null; sleep 15   # RankLocks: the Nether needs D; CL wait-ready --settle 5 >/dev/null 2>&1
    t "1 own Domain (spawn -50000,-50000, region offset -600,-600) portal at -49984 → expect the_nether near -598 -600"
    R "nxile domain home $P" >/dev/null; sleep 15; portal $ME -49985 200 -50000; enter $ME -49983.5 201 -49999.5; who 12
    R "execute in minecraft:the_nether run forceload add -630 -630 -610 -610" >/dev/null; portal minecraft:the_nether -620 60 -620
    t "2 through an Upper Nether portal at -619,-620 → expect the own Domain near -50150 -50160"; NP
    ( for i in 1 2 3 4 5 6 7 8; do sleep 4; jstack $(cat $D/server.pid) 2>/dev/null | grep -A28 '^"Server thread"' | sed "s/^/[$i] /"; done > $OUT/p2-stack.txt 2>&1 ) &
    who 45
    t "3 as a guest in the owner's Domain (spawn 100000,0, offset 1200,0), portal at 100016 → expect the_nether near 1202 0"
    R "nxile domain guest $OWN $P 0 visit" "execute as $P run hub" >/dev/null; sleep 3; R "execute as $P run domain visit $OWN" >/dev/null; sleep 5
    portal $BOB 100015 200 0; enter $BOB 100016.5 201 0.5; who 12
    t "4 the guest through the same Upper Nether portal → expect the guest's OWN Domain, not the owner's"; NP; who 45
    t "5 a dropped item (no player) in an Upper Nether portal → expect it stays in the_nether (Test passed there, Test failed in the overworld)"
    R "execute in minecraft:the_nether run summon minecraft:item -618.5 61 -619.5 {Item:{id:\"minecraft:stone\",count:1},PickupDelay:32767,Tags:[\"p2pig\"]}" >/dev/null; sleep 8
    R "execute in minecraft:the_nether if entity @e[tag=p2pig,distance=0..]" "execute in minecraft:overworld if entity @e[tag=p2pig,distance=0..]" | sed 's/^/pig: /' | tee -a $F
    R "kill @e[tag=p2pig]" >/dev/null
    t "6 a far exit: Upper Nether portal at 700,700 → own Domain at its border edge near -40000 -40000 (25 new chunks to generate; up to 120 s)"
    R "execute in minecraft:the_nether run forceload add 690 690 710 710" >/dev/null; portal minecraft:the_nether 700 90 700; enter minecraft:the_nether 701.5 91 700.5; who 120
    R "execute in minecraft:the_nether run forceload remove all" >/dev/null
    CL screenshot $OUT/p2-portal-back.png >/dev/null
    R "nxile domain unguest $OWN $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  echo "server stalls (Can't keep up): $(grep -ac "Can.t keep up" $SRV/logs/latest.log)" | tee -a $F
  down; log "=== p2portal finished";;
p2red) # P2c: red Rifts in the Abyss (opt-in, hoard on death, grave reclaim, take back on clear) and a normal rift unchanged
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  rm -f $D/srvA/w6/data/nxile_red_hoards.dat   # clean start: earlier runs leave a hoard and a used reclaim behind
  up A 6 || exit $?
  F=$OUT/p2red.txt; : > $F; X=-900; Z=-900; AB="execute in nxile:abyss run"
  t(){ echo "## $*" | tee -a $F; }
  who(){ sleep ${1:-3}; R "nxile domain who $P" | sed 's/; own Domain.*//;s/^/  /' | tee -a $F; }
  has(){ R "clear $P minecraft:$1 0" | sed "s/^/  $1: /" | tee -a $F; }
  hoard(){ R "nxile rift hoard $P" | cut -c1-200 | sed 's/^/  hoard: /' | tee -a $F; }
  face(){ R "execute as $P at $P as @e[type=interaction,tag=$1,distance=..64,sort=nearest,limit=1] at @s run tp $P ~ ~ ~2.5 180 25" >/dev/null; sleep 2; }   # 2.5 south of it, looking at it
  click(){ R "ride $P dismount" >/dev/null 2>&1; CL click 640 360 --no-move --button right >/dev/null; sleep ${1:-2}; }
  buff(){ R "effect give $P minecraft:fire_resistance 10000" "effect give $P minecraft:resistance 10000 4" >/dev/null; }   # a rift death clears effects
  calm(){ R "execute as $P at $P run kill @e[distance=..48,type=!player,type=!interaction,type=!text_display,type=!item_display,type=!block_display,type=!marker,type=!item]" >/dev/null; }   # Abyss mobs push the player off the marker
  R "deop $P" "nxile domain disable" "nxile rift closeall" >/dev/null   # closeall: leftovers from earlier runs
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p2r.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p2r.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p2r.txt 2>&1; then
    R "gamemode survival $P" "effect give $P minecraft:fire_resistance 10000" "effect give $P minecraft:resistance 10000 4" "clear $P" "nxile level $P 50" "difficulty normal" > /dev/null
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "$AB tp $P $X 70 $Z" >/dev/null; sleep 12
    R "$AB fill $((X-4)) 69 $((Z-4)) $((X+4)) 74 $((Z+4)) minecraft:air" "$AB fill $((X-4)) 69 $((Z-4)) $((X+4)) 69 $((Z+4)) minecraft:blackstone" "$AB tp $P $X 70 $Z 180 0" >/dev/null
    R "give $P minecraft:diamond_sword" "item replace entity $P armor.chest with minecraft:iron_chestplate" "give $P minecraft:golden_apple 5" >/dev/null
    t "1 open a red Rift at the player in the Abyss"; R "execute as $P at $P run nxile rift open red" | cut -c1-160 | tee -a $F; R "nxile rift list" | grep -i "red\|abyss\| S" | cut -c1-160 | tee -a $F
    t "2 first click warns (expect still nxile:abyss)"; calm; face nxile_rift; R "execute as $P at $P run tp $P ~ ~ ~2 180 10" >/dev/null; sleep 3; CL screenshot $OUT/p2-red-marker.png >/dev/null; calm; face nxile_rift; click; who
    t "3 second click within 10 s enters (expect nxile:rifts)"; click 6; who
    t "4 death inside → expect back in nxile:abyss, sword and chestplate gone, hoard holds them, reclaim open"
    R "kill $P" >/dev/null; buff; who 5; has diamond_sword; has iron_chestplate; has golden_apple; hoard
    t "5 re-enter (two clicks), click the grave → expect items back, reclaim used"
    calm; face nxile_rift; click; click 8; who; sleep 3
    R "execute in nxile:rifts run kill @e[tag=nxile_rift_mob]" >/dev/null; face nxile_red_grave; R "execute in nxile:rifts run kill @e[tag=nxile_rift_mob]" >/dev/null
    CL screenshot $OUT/p2-red-grave.png >/dev/null; click 3; has diamond_sword; has iron_chestplate; has golden_apple; hoard
    t "6 die inside again, re-enter, clear the rift without the grave → expect 'took back' and the items back"
    R "kill $P" >/dev/null; buff; who 5; has diamond_sword; hoard
    calm; face nxile_rift; click; click 8; who
    if [ -n "${RED_FULL:-}" ]; then   # review fix: a full inventory on clear; before, the rest was dropped in the room and wiped
      R "give $P minecraft:dirt 2304" >/dev/null; t "6b inventory full of dirt at the clear → expect the items to stay in the hoard (before: lost)"; fi
    c0=$(grep -ac "cleared by" $SRV/logs/latest.log)
    for i in $(seq 1 60); do R "execute in nxile:rifts run kill @e[tag=nxile_rift_mob]" >/dev/null; sleep 4; [ "$(grep -ac "cleared by" $SRV/logs/latest.log)" -gt "$c0" ] && break; done
    sleep 3; has diamond_sword; has iron_chestplate; hoard
    if [ -n "${RED_FULL:-}" ]; then R "clear $P minecraft:dirt" >/dev/null; sleep 130; t "6c after the room closed: hoard still holds them?"; hoard; fi
    grep -a "took back\|\[nxile-rift\]" $SRV/logs/latest.log | tail -5 | cut -c60-220 | tee -a $F
    sleep 125   # loot time after a clear, then everyone is sent out
    t "7 a normal rift in the overworld: one click enters, death keeps items"
    R "clear $P" "give $P minecraft:diamond_sword" "execute in minecraft:overworld run tp $P 0 200 300" >/dev/null; sleep 10
    R "execute in minecraft:overworld run fill -4 199 296 4 199 304 minecraft:barrier" "execute in minecraft:overworld run tp $P 0 200 300 180 0" >/dev/null
    R "execute as $P at $P run nxile rift open E" | cut -c1-160 | tee -a $F
    face nxile_rift; click 6; who; R "kill $P" >/dev/null; buff; who 5; has diamond_sword
    t "8 a plain death outside rifts (YIGD logged 'no cached death handler' earlier) → expect a grave block where the player died"
    R "execute in minecraft:overworld run tp $P 0 200 300" "give $P minecraft:dirt 5" >/dev/null; sleep 3
    g0=$(grep -ac "Did not find cached death handler" $SRV/logs/latest.log)
    R "kill $P" >/dev/null; sleep 5
    for y in 199 200 201; do R "execute in minecraft:overworld if block 0 $y 300 yigd:grave" | sed "s/^/  grave at y $y: /" | tee -a $F; done
    echo "  YIGD 'no cached death handler' lines during this death: $(( $(grep -ac "Did not find cached death handler" $SRV/logs/latest.log) - g0 ))" | tee -a $F
    has dirt
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== p2red finished";;
scout) # P4: area scout for the 4 questionnaire answers on the launch grid slots; server only. Maps + txt in $OUT/scout/
  V=A; N=6; export NOFIX=1 OUTPFX=p4-
  up A 6 || exit $?
  F=$OUT/scout.txt; : > $F; RG=${SCOUT_RANGE:-4000}
  rm -rf $SRV/nxile-scout
  L=$(wc -l < $SRV/logs/latest.log)
  R "nxile domain scoutarea valley kylie -50000 -50000 $RG" "nxile domain scoutarea seacliff og3 -50000 0 $RG" \
    "nxile domain scoutarea coastmount papajohns401 -50000 50000 $RG" "nxile domain scoutarea rivervalley nxthun 0 -50000 $RG" | tee -a $F
  for i in $(seq 1 180); do sleep 5; [ "$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -ac "\[domain\] took \|\[domain\] failed")" -ge 4 ] && break; done
  tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "\[domain\] \(scout\|#\|took\|failed\)" | cut -c60-400 | tee -a $F
  tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "Can't keep up" | wc -l | sed 's/^/  server "can'"'"'t keep up" lines during the scout: /' | tee -a $F
  rm -rf $OUT/scout; cp -r $SRV/nxile-scout $OUT/scout 2>/dev/null; ls $OUT/scout | tr '\n' ' ' | tee -a $F; echo | tee -a $F
  down; log "=== scout finished";;
b1) # Breaches B1 on the offline owner's Domain with the client as a non-owner guest inside it
  V=A; N=6; export NOFIX=1 OUTPFX=b1-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN)
  up A 6 || exit $?
  F=$OUT/b1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  st(){ R "nxile breach status $OWN" | cut -c1-260 | sed 's/^/  /' | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile rift closeall" "nxile rift auto off" "difficulty normal" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "nxile breach instability $OWN 0" "nxile breach test $OWN fresh" "nxile breach close $OWN" >/dev/null
    t "1 fresh owner → expect 'owner has played 0 of 120 min'"; st
    t "2 a Rift in the Domain expires uncleared → expect Instability 1.0"
    R "nxile domain guest $OWN $P 0 visit" "execute as $P run domain visit $OWN" >/dev/null; sleep 10
    R "execute in $BOB run forceload add 99984 -16 100015 15" >/dev/null; sleep 6
    R "execute in $BOB run fill 99996 199 -4 100004 199 4 minecraft:barrier" "execute in $BOB run tp $P 100000 200 0" "gamemode creative $P" >/dev/null; sleep 3
    L=$(wc -l < $SRV/logs/latest.log); R "execute as $P at $P run nxile rift open E" "nxile rift expireall" >/dev/null; sleep 8
    g $L "opened #\|expired uncleared"; st
    t "3 owner has played, Instability 50 (2% x 50 = 100%), roll now → expect BREACHED, the guest warned, anchor 1000-5000 from spawn, Instability 25"
    L=$(wc -l < $SRV/logs/latest.log); R "nxile breach test $OWN played" "nxile breach test $OWN nocooldown" "nxile breach instability $OWN 50" "nxile breach test $OWN rollnow" >/dev/null
    for i in $(seq 1 30); do sleep 5; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "BREACHED\|warned" && break; done; sleep 5
    g $L "hourly roll\|BREACHED\|warned"; CL screenshot $OUT/b1-warning.png >/dev/null; st
    t "4 close; then the 20 h cooldown blocks the next roll → expect 'last Breach 0 h ago'"
    R "nxile breach close $OWN" "nxile breach instability $OWN 50" "nxile breach test $OWN rollnow" >/dev/null; st
    t "5 odds by forced values: Instability 10 with one player online → expect 20%"
    R "nxile breach test $OWN nocooldown" "nxile breach instability $OWN 10" >/dev/null; st
    t "6 owner in the first 2 play hours → expect 'owner has played'"; R "nxile breach test $OWN fresh" >/dev/null; st
    t "7 no non-owner online (client gone) → expect 'no non-owner online'"
    R "nxile breach test $OWN played" "nxile domain unguest $OWN $P" "gamemode survival $P" >/dev/null; CL stop >/dev/null 2>&1; sleep 8; st
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  t "8 Domains off → expect 'Domains are off'"; R "nxile domain disable" >/dev/null; st
  R "chunky cancel" "nxile rift closeall" "nxile domain enable" "nxile breach instability $OWN 0" "nxile breach close $OWN" >/dev/null 2>&1
  R "execute in $BOB run forceload remove 99984 -16 100015 15" >/dev/null
  down; log "=== b1 finished";;
b1fix) # B1 review fixes, once per jar (TAG, BX): (1) a Breach during a queued pregen must not end that pregen;
  # (2) a Breach can't open on a Domain being deleted; (3) a re-created Domain starts with Instability 0
  V=A; N=6; export NOFIX=1 OUTPFX=b1-; B=B1Fix${TAG:-x}; C=B1Del${TAG:-x}
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  up A 6 || exit $?
  F=$OUT/b1fix-${TAG:-x}.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-280 | head -${3:-8} | sed 's/^/  log: /' | tee -a $F; }
  R "nxile domain enable" "nxile domain pregen cancel" >/dev/null
  R "nxile domain assign $B ${BX:-620000} 420000" "nxile domain assign $C $(( ${BX:-620000} + 100000 )) 420000" | sed 's/^/  /' | tee -a $F
  t "1 pregen r1200 of $B starts, then a Breach opens there → expect no 'pregen finished' for $B while/after the zone is done (before: the zone's completion ends the r1200 job)"
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain pregen $B 1200" >/dev/null
  for i in $(seq 1 12); do sleep 5; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "pregen of .* started" && break; done; sleep 15
  R "nxile breach open $B" | sed 's/^/  /' | tee -a $F
  for i in $(seq 1 100); do sleep 6; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "Task finished for nxile:domain/$(ou $B)\|pregen finished for $(ou $B)" && break; done; sleep 20
  R "nxile domain pregen status" | sed 's/^/  /' | tee -a $F
  t "1b close the Breach → expect the r1200 pregen to start over"
  R "nxile breach close $B" >/dev/null; sleep 20
  g $L "pregen\|BREACHED\|Breach closed\|Task \(finished\|stopped\|cancelled\)" 16; R "nxile domain pregen cancel" >/dev/null
  t "2+3 Instability 7 on $C; delete confirm and breach open at once → expect 'not opened' (before: BREACHED); after a restart and re-assign expect Instability 0.0"
  R "nxile breach instability $C 7" >/dev/null; L=$(wc -l < $SRV/logs/latest.log)
  R "nxile domain delete $C confirm" "nxile breach open $C" | sed 's/^/  /' | tee -a $F; sleep 30
  g $L "BREACHED\|deleted\|no Breach" 6
  down; up A 6 || exit $?
  R "nxile domain assign $C $(( ${BX:-620000} + 100000 )) 420000" >/dev/null; R "nxile breach status $C" | cut -c1-200 | sed 's/^/  /' | tee -a $F
  R "nxile domain delete $B confirm" "nxile domain delete $C confirm" >/dev/null; sleep 30
  down; log "=== b1fix finished";;
b1orphan) # B1: Breach state of a Domain that no longer exists must be forgotten (before: zone retried every 5 s forever)
  V=A; N=6; export NOFIX=1 OUTPFX=b1-
  up A 6 || exit $?
  L=$(wc -l < $SRV/logs/latest.log); sleep 60
  F=$OUT/b1orphan-${TAG:-x}.txt
  { echo "  zone retry lines in 60 s: $(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -ac 'zone pregen .* not started')";
    grep -a "forgot the Breach state" $SRV/logs/latest.log | cut -c60-200 | sed 's/^/  log: /'; } | tee $F
  down; log "=== b1orphan finished";;
b2) # Breaches B2: the client is the raider into the offline owner's Domain
  V=A; N=6; export NOFIX=1 OUTPFX=b2-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN)
  up A 6 || exit $?
  F=$OUT/b2.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  pos(){ R "data get entity $P Pos" | grep -o "\[.*\]" | head -1; }
  dimof(){ R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1; }
  openb(){ L=$(M); R "nxile breach close $OWN" "nxile breach test $OWN played" "nxile breach test $OWN nocooldown" "nxile breach open $OWN" >/dev/null
    W $L "portal for $P at" 40; PL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "portal for $P at" | tail -1 | sed 's/.*portal for [^ ]* at //'); read PD PX PY PZ <<< "$PL"
    AL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "anchor marker at" | tail -1 | sed 's/.*anchor marker at //'); read AX AY AZ <<< "$AL"; }   # the pad's surface
  face(){ R "execute in $PD run fill $(( PX - 1 )) $PY $(( PZ - 3 )) $(( PX + 1 )) $(( PY + 2 )) $(( PZ - 1 )) minecraft:air" "execute in $PD run tp $P $(python3 -c "print($PX+0.5, $PY, $PZ-1.5)") 0 15" >/dev/null; sleep 3; }   # 3 blocks north of the portal, looking at it
  rc(){ CL click 640 360 --no-move --button right >/dev/null; sleep 3; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b2.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b2.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b2.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "execute in nxile:domain/$(ou $P) run spreadplayers -50000 -50000 0 8 false $P" >/dev/null; sleep 5   # start in their own Domain
    t "1 Breach opens → a portal near the raider, anchor 150-400 from the Domain spawn (100000 0)"
    openb; echo "  portal: $PD $PX $PY $PZ; anchor: $AX $AY $AZ; anchor distance: $(python3 -c "import math;print(round(math.hypot($AX-100000,$AZ-0)))")" | tee -a $F
    face; CL screenshot $OUT/b2-portal.png >/dev/null
    t "2 right-click during prep → expect 'opens in'"; L=$(M); rc; g $L "refused\|entered" 3
    t "3 prep skipped, right-click → expect entered, in $BOB within 32 of the anchor"
    R "nxile breach test $OWN skipprep" >/dev/null; L=$(M); rc; g $L "refused\|entered" 3; sleep 2
    echo "  now in $(dimof) at $(pos)" | tee -a $F; CL screenshot $OUT/b2-inside.png >/dev/null
    t "4 /hub and a cross-dimension tp while raiding → expect both refused, still in $BOB"
    L=$(M); R "execute as $P run hub" "execute in minecraft:the_nether run tp $P 0 100 0" >/dev/null; sleep 2; g $L "refused" 3; echo "  in $(dimof)" | tee -a $F
    t "5 tp 300 blocks east of the anchor → expect 'put back inside the zone', x within 256 of the anchor"
    L=$(M); R "execute in $BOB run tp $P $(( AX + 300 )) 150 $AZ" >/dev/null; sleep 3; g $L "put back" 2; echo "  at $(pos) (anchor x $AX)" | tee -a $F
    t "6 stand at the anchor and crouch 5 s → expect 'left through the anchor', back in $PD"
    R "execute in $BOB run tp $P $(( AX + 1 )) $AY $(( AZ + 1 ))" >/dev/null; sleep 3; L=$(M); CL key Shift_L --hold 6 >/dev/null; sleep 2; g $L "left \|anchor" 4; CL screenshot $OUT/b2-anchor.png >/dev/null
    if [ "$(dimof)" = "\"$BOB\"" ]; then echo "  the client's held Shift did not reach the server: crouch set server-side" | tee -a $F
      L=$(M); R "nxile breach crouch $P true" >/dev/null; sleep 5; R "nxile breach crouch $P false" >/dev/null; g $L "left \|crouching" 3; fi; echo "  in $(dimof) at $(pos)" | tee -a $F
    t "7 right-click the same portal again → expect 'One entry each'"; face; L=$(M); rc; g $L "refused\|entered" 2
    t "8 a new Breach: enter, 5 min 30 s left → glowing; 2 s left → 'time ran out'"
    openb; R "nxile breach test $OWN skipprep" >/dev/null; face; L=$(M); rc; g $L "refused\|entered" 2
    R "nxile breach raidtime $P 290" >/dev/null; sleep 3; echo "  glowing: $(R "data get entity $P active_effects" | grep -c glowing)" | tee -a $F
    L=$(M); R "nxile breach raidtime $P 2" >/dev/null; sleep 5; g $L "left " 2
    t "9 a third Breach: enter, then the Breach closes → expect extracted and the portal entities gone"
    openb; R "nxile breach test $OWN skipprep" >/dev/null; face; L=$(M); rc; g $L "entered" 1
    L=$(M); R "nxile breach close $OWN" >/dev/null; sleep 4; g $L "left \|Breach closed" 3
    echo "  breach entities left near the portal: $(R "execute in $PD if entity @e[tag=nxile_breach,x=$PX,y=$PY,z=$PZ,distance=..8]" | tr -d '\n' | cut -c1-80)" | tee -a $F
    R "gamemode survival $P" >/dev/null; CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "chunky cancel" "difficulty normal" >/dev/null 2>&1
  down; log "=== b2 finished";;
b3a) # Breaches B3a: deaths, bounty, kill feed, raid record, spawn bubble, logout penalty, zone holds the base
  V=A; N=6; export NOFIX=1 OUTPFX=b3a-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/b3a.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  pos(){ R "data get entity $P Pos" | grep -o "\[.*\]" | head -1; }
  dimof(){ R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1; }
  cnt(){ local n; n=$(R "clear $P $1 0" | grep -o "Found [0-9]*" | grep -o "[0-9]*"); echo ${n:-0}; }   # how many of item $1 the player holds
  wal(){ R "nxile wallet $P" | tr -d '\n' | cut -c1-80; }
  openb(){ L=$(M); R "nxile breach close $OWN" "nxile breach test $OWN played" "nxile breach test $OWN nocooldown" "nxile breach open $OWN" >/dev/null
    W $L "portal for $P at" 40; PL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "portal for $P at" | tail -1 | sed 's/.*portal for [^ ]* at //'); read PD PX PY PZ <<< "$PL"
    AL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "anchor marker at" | tail -1 | sed 's/.*anchor marker at //'); read AX AY AZ <<< "$AL"; }
  face(){ R "execute in $PD run fill $(( PX - 1 )) $PY $(( PZ - 3 )) $(( PX + 1 )) $(( PY + 2 )) $(( PZ - 1 )) minecraft:air" "execute in $PD run tp $P $(python3 -c "print($PX+0.5, $PY, $PZ-1.5)") 0 15" >/dev/null; sleep 3; }
  rc(){ CL click 640 360 --no-move --button right >/dev/null; sleep 3; }
  enter(){ openb; R "nxile breach test $OWN skipprep" >/dev/null; face; L=$(M); rc; g $L "refused\|entered" 2; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b3a.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b3a.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b3a.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "execute in $MINE run spreadplayers -50000 -50000 0 8 false $P" >/dev/null; sleep 5
    t "1 enter a Breach → arrival resistance; the zone holds the base: at the Domain spawn (100000 0) → expect not put back"
    enter; echo "  resistance on arrival: $(R "data get entity $P active_effects" | grep -c resistance)" | tee -a $F
    echo "  anchor $AX $AZ, distance $(python3 -c "import math;print(round(math.hypot($AX-100000,$AZ)))")" | tee -a $F
    R "execute in $BOB run tp $P 100005.5 90 0.5" >/dev/null; sleep 4   # load the spawn chunks before filling
    R "execute in $BOB run fill 99997 62 -3 100003 62 3 minecraft:stone" "execute in $BOB run fill 99997 63 -3 100003 66 3 minecraft:air" \
      "execute in $BOB run fill 100008 62 -1 100012 62 4 minecraft:stone" "execute in $BOB run fill 100008 63 -1 100012 66 4 minecraft:air" >/dev/null
    L=$(M); R "execute in $BOB run tp $P 100000.5 63 2.5 180 45" "execute in $BOB run setblock 100000 62 0 minecraft:dirt" >/dev/null; sleep 3; g $L "put back" 1; echo "  at $(pos)" | tee -a $F
    t "2 spawn bubble: place dirt and break stone at the spawn → expect refused; 10 blocks out → placed"
    R "clear $P" "give $P minecraft:dirt 4" >/dev/null; sleep 1; L=$(M); rc; CL click 640 360 --no-move --hold 3 >/dev/null; sleep 2; g $L "protected" 2
    echo "  at spawn: block above $(R "execute in $BOB if block 100000 63 0 minecraft:dirt" | tr -d '\n'), floor dirt $(R "execute in $BOB if block 100000 62 0 minecraft:dirt" | tr -d '\n') (break: the rig's held click may not register)" | tee -a $F
    R "clear $P" "give $P minecraft:lava_bucket 1" >/dev/null; sleep 1; L=$(M); rc; g $L "protected" 1
    echo "  lava bucket at spawn: lava placed $(R "execute in $BOB if block 100000 63 0 minecraft:lava" | tr -d '\n') (expect failed)" | tee -a $F
    R "execute in $BOB run fill 100000 63 0 100000 63 0 minecraft:air" "clear $P" "give $P minecraft:dirt 4" >/dev/null
    R "execute in $BOB run tp $P 100010.5 63 2.5 180 45" >/dev/null; sleep 3; rc
    echo "  10 out: dirt placed $(R "execute in $BOB if block 100010 63 0 minecraft:dirt" | tr -d '\n')" | tee -a $F
    t "3 the owner kills the raider → expect the raider's items dropped at the death spot, the Hunter's Blade kept, feed line, defender bounty, raid over"
    R "clear $P" "give $P minecraft:diamond 5" "give $P minecraft:iron_sword 1" "nxile blade $P" >/dev/null; sleep 1; DP=$(pos); echo "  death spot $DP" | tee -a $F
    R "execute in $BOB run forceload add 100010 2" >/dev/null; L=$(M); R "nxile breach testkill $P $OWN" >/dev/null; sleep 4; g $L "\[raid\]\|raid-feed" 5
    echo "  dropped items near the death spot: $(R "execute in $BOB if entity @e[type=item,x=100010,y=63,z=2,distance=..8]" | tr -d '\n'); diamonds on the ground: $(R "execute in $BOB as @e[type=item,x=100010,y=63,z=2,distance=..8] run data get entity @s Item.id" | grep -c diamond); diamonds still carried: $(cnt minecraft:diamond); blades carried: $(R "data get entity $P Inventory" | grep -o nxile_evolving | wc -l) (expect 1); now in $(dimof)" | tee -a $F
    R "execute in $BOB run forceload remove 100010 2" >/dev/null
    R "nxile raids $P" >/dev/null; t "4 extract through the anchor → expect Shards bounty (+32 spurs) and a feed line"
    R "execute in $MINE run spreadplayers -50000 -50000 0 8 false $P" >/dev/null; sleep 4; W0=$(wal); enter
    R "execute in $BOB run tp $P $(( AX + 1 )) $AY $(( AZ + 1 ))" >/dev/null; sleep 3; L=$(M); R "nxile breach crouch $P true" >/dev/null; sleep 5; R "nxile breach crouch $P false" >/dev/null; g $L "left \|raid-feed" 3
    echo "  wallet before: $W0 / after: $(wal)" | tee -a $F
    t "5 log out mid-raid carrying 3 diamonds, away past the grace (5 s for the test) → expect dropped at the logout spot, feed line, out"
    R "nxile breach grace 5" >/dev/null; enter; R "give $P minecraft:diamond 3" >/dev/null; sleep 1; echo "  logout at $(pos)" | tee -a $F
    L=$(M); CL stop >/dev/null 2>&1; sleep 15
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b3a.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b3a.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b3a.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1; g $L "away\|raid-feed\|left " 4; echo "  after relog in $(dimof); diamonds carried: $(cnt minecraft:diamond)" | tee -a $F
    fi
    R "nxile breach grace 120" "nxile breach close $OWN" >/dev/null
    t "6 the owner dies in their own Breached Domain → expect everything kept and given back at the respawn"
    R "execute in $MINE run spreadplayers -50000 -50000 0 8 false $P" "nxile breach test $P played" "nxile breach test $P nocooldown" "nxile breach open $P" >/dev/null; sleep 6
    R "clear $P" "give $P minecraft:gold_ingot 7" >/dev/null; echo "  setup: $(R "item replace entity $P armor.chest with minecraft:iron_chestplate[unbreakable={}]" "item replace entity $P weapon.offhand with minecraft:torch" | tr '\n' ' ' | cut -c1-160)" | tee -a $F
    sleep 1; echo "  before the death: chest $(R "execute if items entity $P armor.chest minecraft:iron_chestplate" | tr -d '\n'), offhand $(R "execute if items entity $P weapon.offhand minecraft:torch" | tr -d '\n')" | tee -a $F; L=$(M); R "nxile breach testkill $P $OWN" >/dev/null; sleep 5; g $L "\[raid\]\|raid-feed" 4
    echo "  gold after the respawn: $(cnt minecraft:gold_ingot) (gave 7); chestplate worn again: $(R "execute if items entity $P armor.chest minecraft:iron_chestplate" | tr -d '\n'); torch in the offhand again: $(R "execute if items entity $P weapon.offhand minecraft:torch" | tr -d '\n'); in $(dimof)" | tee -a $F
    R "nxile breach close $P" >/dev/null
    t "7 raid record (adds to earlier runs) → expect this run: raids +3, got out +1, deaths +3 (killed, logout, owner death)"
    L=$(M); R "nxile raids $P" >/dev/null; sleep 1; tail -n +1 $SRV/logs/latest.log | grep -a "DomTest's raid record" | tail -2 | cut -c60-300 | sed 's/^/  log: /' | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "nxile breach close $P" "chunky cancel" "difficulty normal" "gamerule doImmediateRespawn false" >/dev/null 2>&1
  down; log "=== b3a finished";;
b5) # Breaches B5: dormant Domains, late portals (after a Rift, after login)
  V=A; N=6; export NOFIX=1 OUTPFX=b5-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/b5.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  cnt(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -ac "$2"; }
  dimof(){ R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" >/dev/null
  t "1 dormancy: the owner away 14 days → expect status 'dormant'; back → not dormant"
  R "nxile breach close $OWN" "nxile breach test $OWN played" "nxile breach test $OWN nocooldown" "nxile breach test $OWN away" >/dev/null
  echo "  away: $(R "nxile breach status $OWN" | tr -d '\n' | grep -o "dormant[^,)]*\|hourly chance [^,]*" | head -2 | tr '\n' ' ')" | tee -a $F
  R "nxile breach test $OWN back" >/dev/null
  echo "  back: $(R "nxile breach status $OWN" | tr -d '\n' | grep -o "dormant[^,)]*\|hourly chance [^,]*" | head -2 | tr '\n' ' ')" | tee -a $F
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b5.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b5.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b5.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "effect give $P minecraft:resistance 600 4 true" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 5
    t "2 $P is in a Rift when $OWN's Breach opens → expect no portal then; a late portal once they leave the Rift (before the change: none)"
    R "difficulty easy" >/dev/null; L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 6; g $L "Rift of\|enter" 1; echo "  now in $(dimof)" | tee -a $F
    L=$(M); R "nxile breach open $OWN" >/dev/null; sleep 4; echo "  portals for $P at the open: $(cnt $L "portal for $P")" | tee -a $F
    L=$(M); R "execute as $P run nxile rift leave" >/dev/null; sleep 6; g $L "portal for $P" 2; echo "  now in $(dimof)" | tee -a $F
    sleep 6; echo "  portal lines for $P after 12 s: $(cnt $L "portal for $P") (expect 1)" | tee -a $F
    echo "  portal label near $P: $(R "execute as $P at @s if entity @e[type=minecraft:text_display,tag=nxile_breach,distance=..40]" | tr -d '\n') (before the label fix: failed)" | tee -a $F
    R "difficulty peaceful" >/dev/null
    t "3 $P logs out, a Breach opens, $P logs back in → expect a late portal after login (before: none)"
    R "nxile breach close $OWN" >/dev/null; CL stop >/dev/null 2>&1; sleep 10; R "nxile breach test $OWN nocooldown" "nxile breach open $OWN" >/dev/null; sleep 3
    L=$(M)
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b5.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b5.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b5.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1; g $L "portal for $P" 2; echo "  portal lines for $P: $(cnt $L "portal for $P") (expect 1)" | tee -a $F
      grep -a "\[CHAT\].*Breach portal" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-200 | sed 's/^/  chat: /' | tee -a $F
    fi
    CL stop >/dev/null 2>&1
    t "4 the server restarts during the open Breach and $P comes back → expect no second portal (before the fix: a second one)"
    R "save-all flush" >/dev/null; sleep 3; down; sleep 5; up A 6 || exit $?; R "difficulty peaceful" >/dev/null
    L=$(M)
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b5.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b5.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b5.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1; echo "  portal lines for $P after the restart: $(cnt $L "portal for $P") (expect 0)" | tee -a $F
      echo "  breach still open: $(R "nxile breach status $OWN" | tr -d '\n' | grep -o "OPEN at[^,]*" | head -1)" | tee -a $F
    fi
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "nxile breach test $OWN back" "difficulty normal" >/dev/null 2>&1
  down; log "=== b5 finished";;
b6) # Breaches B6: combat-log body (Foolproof 12)
  V=A; N=6; export NOFIX=1 OUTPFX=b6-
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/b6.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  cnt(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -ac "$2"; }
  bodies(){ R "execute in $MINE if entity @e[type=minecraft:zombie,tag=nxile_body]" | tr -d '\n'; }
  join(){ CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b6.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b6.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b6.txt 2>&1; }
  place(){ R "gamemode survival $P" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty easy" "execute in $MINE run forceload add -50016 -50016 -49984 -49984" >/dev/null
  if join; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; place
    if [ "${B6PART:-all}" = all ]; then
    t "A $P quits without a PvP tag → expect no body"
    L=$(M); CL stop >/dev/null 2>&1; sleep 6; echo "  body lines: $(cnt $L "combatlog\] .*body up") (expect 0); zombies tagged: $(bodies)" | tee -a $F
    join; sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; place
    t "B tagged, quits → expect a body for 30 s; a non-player hit does nothing; then it goes; relog → no death (before: no body)"
    R "nxile combatlog tag $P" >/dev/null; L=$(M); CL stop >/dev/null 2>&1; sleep 5
    g $L "combatlog" 3; echo "  zombies tagged: $(bodies)" | tee -a $F
    R "nxile combatlog testmobhit $P" >/dev/null; sleep 1; g $L "non-player hit" 1
    echo "  status: $(R "nxile combatlog status" | tr -d '\n' | cut -c1-160)" | tee -a $F
    sleep 32; g $L "removed" 1; echo "  zombies tagged after 37 s: $(bodies)" | tee -a $F
    L=$(M); join; sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1; echo "  deaths on login: $(cnt $L "dies on login") (expect 0)" | tee -a $F
    place
    t "C tagged, the connection times out (testcrash) → expect no body yet (2 min grace); back in time → nothing"
    R "nxile combatlog tag $P" "nxile combatlog testcrash $P" >/dev/null; L=$(M); CL stop >/dev/null 2>&1; sleep 5
    g $L "combatlog" 2; echo "  zombies tagged: $(bodies) (expect none)" | tee -a $F
    echo "  status: $(R "nxile combatlog status" | tr -d '\n' | cut -c1-160)" | tee -a $F
    T0=$(date +%s); join; sleep 10; echo "  back after $(( $(date +%s) - T0 )) s" | tee -a $F; g $L "removed\|body up" 2
    CL wait-ready --settle 5 >/dev/null 2>&1; place
    t "D tagged, quits; a player kills the body → expect death on the next login, with a message (before: nothing)"
    R "nxile combatlog tag $P" >/dev/null; L=$(M); CL stop >/dev/null 2>&1; sleep 5
    R "nxile combatlog testkill $P" >/dev/null; sleep 1; g $L "test kill\|killed by" 2; echo "  zombies tagged: $(bodies)" | tee -a $F
    L=$(M); join; sleep 25; CL wait-ready --settle 5 >/dev/null 2>&1
    g $L "dies on login" 1; echo "  deaths on login: $(cnt $L "dies on login") (expect 1)" | tee -a $F
    grep -a "\[CHAT\].*body\|\[CHAT\].*was killed\|\[CHAT\].*died" $D/lclient/game/logs/latest.log | tail -2 | cut -d']' -f4- | cut -c1-200 | sed 's/^/  chat: /' | tee -a $F
    CL stop >/dev/null 2>&1; join; sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    fi
    place; R "execute as $P run respawn" >/dev/null 2>&1
    t "E body killed, and the login lands in the Haven (testhaven, as a revoked guest pass does) → expect the death anyway (before the fix: alive, record lost)"
    R "nxile combatlog tag $P" >/dev/null; L=$(M); CL stop >/dev/null 2>&1; sleep 5
    R "nxile combatlog testkill $P" "nxile combatlog testhaven $P" >/dev/null; sleep 1
    L=$(M); join; sleep 25; CL wait-ready --settle 5 >/dev/null 2>&1
    g $L "dies on login" 3; echo "  killed records left: $(R "nxile combatlog status" | tr -d '\n' | grep -o "killed: .*")" | tee -a $F
    echo "  $P dimension: $(R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1); health: $(R "execute as $P run data get entity @s Health" | grep -o '[0-9.]*f' | tail -1)" | tee -a $F
    CL stop >/dev/null 2>&1; join; sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; place
    t "F the look: a body 3 blocks in front of $P (screenshot b6-body.png)"
    R "time set noon" "tp $P -50000 70 -50000 0 10" >/dev/null; sleep 3; R "execute in $MINE run spreadplayers -50000 -50000 0 1 false $P" "execute as $P at @s run tp @s ~ ~ ~ 0 15" >/dev/null; sleep 3
    R "nxile combatlog testbody $P" >/dev/null; sleep 4; CL screenshot $OUT/b6-body.png >/dev/null; echo "  shot: $(ls $OUT/b6-body.png 2>/dev/null)" | tee -a $F
    t "G timed out with nobody near (no forceload): the body spawns into an unloaded chunk; after its 30 s, load the chunk → expect no body left (before the fix: it stays for good)"
    R "execute in $MINE run forceload remove -50016 -50016 -49984 -49984" "nxile combatlog tag $P" "nxile combatlog testcrash $P" >/dev/null; L=$(M); CL stop >/dev/null 2>&1
    sleep 160; g $L "body up\|removed\|could not" 3
    R "execute in $MINE run forceload add -50016 -50016 -49984 -49984" >/dev/null; sleep 8
    echo "  zombies tagged after loading the chunk: $(bodies) (expect none)" | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "execute in $MINE run forceload remove -50016 -50016 -49984 -49984" "difficulty normal" >/dev/null 2>&1
  down; log "=== b6 finished";;
m1) # Minigame portals M1 (rounds 19, 35, 36; Foolproof 17)
  V=A; N=6; export NOFIX=1 OUTPFX=m1-
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/m1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  cnt(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -ac "$2"; }
  pieces(){ R "execute in $MINE if entity @e[tag=nxile_mgportal]" | tr -d '\n'; }
  st(){ echo "  status: $(R "nxile minigame status $P" | tr -d '\n' | cut -c1-230)" | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "time set noon" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-m1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-m1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-m1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "gamemode survival $P" "effect give $P minecraft:resistance 900 4 true" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 40
    R "nxile minigame later $P" "nxile minigame expire $P" >/dev/null; sleep 4   # a portal left open, or one due, from an earlier run
    t "1 a portal due, $P home and quiet → expect a portal 16-40 blocks away, 4 pieces, chat with the boss name (before: no such thing)"
    R "nxile minigame quiet $P" >/dev/null; st
    L=$(M); R "nxile minigame due $P" >/dev/null; sleep 4; g $L "\[minigame\]" 2; echo "  pieces: $(pieces)" | tee -a $F
    grep -a "\[CHAT\].*has opened a portal" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-200 | sed 's/^/  chat: /' | tee -a $F
    XYZ=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "\[minigame\] portal .* for $P at" | tail -1 | grep -o '[-0-9]* [-0-9]* [-0-9]*$')
    if [ -n "$XYZ" ]; then set -- $XYZ; R "execute as $P at @s run tp @s ~ ~ ~ facing $1 $(( $2 + 2 )) $3" >/dev/null; sleep 4; CL screenshot $OUT/m1-portal.png >/dev/null; echo "  shot m1-portal.png" | tee -a $F
      R "execute in $MINE run tp $P $(( $1 + 4 )) $2 $(( $3 + 4 ))" >/dev/null; sleep 3; R "execute as $P at @s run tp @s ~ ~ ~ facing $1 $(( $2 + 1 )) $3" >/dev/null; sleep 3
      L2=$(M); for k in 1 2 3 4; do CL click 640 360 --no-move --button right >/dev/null; sleep 3; [ $(cnt $L2 "uses portal") -gt 0 ] && break; R "execute as $P at @s run tp @s ~ ~ ~ facing $1 $(( $2 + k % 3 )) $3" >/dev/null; sleep 2; done; g $L2 "uses portal" 1; CL screenshot $OUT/m1-ante.png >/dev/null; CL key Escape >/dev/null; echo "  shot m1-ante.png" | tee -a $F; fi
    echo "  hunts: $(R "nxile divergent info $P" | tr -d '\n' | grep -o "quiet=[a-z]*")  (expect recent: hunts wait 10 min after the portal)" | tee -a $F
    t "2 time is up → expect the pieces gone"
    L=$(M); R "nxile minigame later $P" "nxile minigame expire $P" >/dev/null; sleep 4; g $L "closed" 1; echo "  pieces: $(pieces) (expect none)" | tee -a $F
    t "3 due again right away → expect no portal (10 min since the last event); PvP tag → no portal; then quiet → a portal"
    L=$(M); R "nxile minigame due $P" >/dev/null; sleep 4; st; echo "  portals opened: $(cnt $L "\[minigame\] portal .* for")" | tee -a $F
    R "nxile minigame quiet $P" "nxile combatlog tag $P" >/dev/null; sleep 4; st; echo "  portals opened: $(cnt $L "\[minigame\] portal .* for") (expect 0)" | tee -a $F
    sleep 14; R "nxile minigame quiet $P" >/dev/null; sleep 4; echo "  portals opened after the tag ran out: $(cnt $L "\[minigame\] portal .* for") (expect 1)" | tee -a $F
    t "5 a portal is open and a Breach opens on $P's Domain, or $P is PvP-tagged → expect the portal to refuse (before the fix: a duel, i.e. a way out)"
    R "nxile minigame later $P" "nxile minigame expire $P" >/dev/null; sleep 3; R "nxile minigame quiet $P" "nxile minigame due $P" >/dev/null; sleep 4
    R "nxile breach test $P played" "nxile breach test $P nocooldown" "nxile breach open $P" >/dev/null; sleep 3
    L=$(M); R "nxile minigame use $P" >/dev/null; sleep 2; g $L "refused\|uses portal" 1; CL key Escape >/dev/null
    R "nxile breach close $P" "nxile combatlog tag $P" >/dev/null; sleep 2
    L=$(M); R "nxile minigame use $P" >/dev/null; sleep 2; g $L "refused\|uses portal" 1; CL key Escape >/dev/null
    sleep 14; L=$(M); R "nxile minigame use $P" >/dev/null; sleep 2; g $L "refused\|uses portal" 1; echo "  (after the tag ran out: expect uses portal)" | tee -a $F; CL key Escape >/dev/null
    t "4 $P away from home (in the Nexus) when due → expect no portal"
    R "nxile minigame later $P" "nxile minigame expire $P" >/dev/null; sleep 3; R "execute in nxile:haven run tp $P 0 100 0" >/dev/null; sleep 8
    echo "  $P now in $(R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1)" | tee -a $F
    L=$(M); R "nxile minigame quiet $P" "nxile minigame due $P" >/dev/null; sleep 5; st; echo "  portals opened: $(cnt $L "\[minigame\] portal .* for") (expect 0)" | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "difficulty normal" >/dev/null 2>&1
  down; log "=== m1 finished";;
u1) # Domain upkeep U1 (round 38, Foolproof 20)
  V=A; N=6; export NOFIX=1 OUTPFX=u1-
  up A 6 || exit $?
  F=$OUT/u1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  st(){ echo "  status: $(R "nxile upkeep status $P" | tr -d '\n' | cut -c1-200)" | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-u1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-u1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-u1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "nxile upkeep testclear $P" >/dev/null 2>&1; sleep 1
    t "1 $P (rank D: 7 x 7 = 49 free) claims 60 chunks around the gate; Bank 1000; upkeep due → expect 11 x 2 = 22 Shards paid, 60 kept (before: nothing)"
    echo "  $(R "nxile upkeep testclaims $P 60" | tr -d '\n')" | tee -a $F; R "nxile upkeep testbank $P 1000" >/dev/null; st
    L=$(M); R "nxile upkeep testdue $P" >/dev/null; sleep 22; g $L "\[upkeep\]" 2; st
    grep -a "\[CHAT\].*upkeep" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-200 | sed 's/^/  chat: /' | tee -a $F
    t "2 Bank 10 (pays 5 chunks); due → expect 6 chunks unclaimed from the edge, the gate kept, 54 left"
    R "nxile upkeep testbank $P 10" >/dev/null; L=$(M); R "nxile upkeep testdue $P" >/dev/null; sleep 22; g $L "\[upkeep\]" 2; st
    grep -a "\[CHAT\].*upkeep" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-220 | sed 's/^/  chat: /' | tee -a $F
    t "3 not due again → expect no charge for the next 40 s"
    L=$(M); sleep 40; echo "  upkeep lines: $(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -ac "\[upkeep\]") (expect 0)" | tee -a $F
    t "4 /nxile upkeep as the player (screenshot u1-status.png)"
    R "execute as $P run nxile upkeep" >/dev/null; sleep 3; CL screenshot $OUT/u1-status.png >/dev/null
    grep -a "\[CHAT\].*Domain upkeep" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-220 | sed 's/^/  chat: /' | tee -a $F
    R "nxile upkeep testclear $P" >/dev/null 2>&1
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== u1 finished";;
r1) # Public Rifts R1 (round 37, Foolproof 15)
  V=A; N=6; export NOFIX=1 OUTPFX=r1-; OW=twilightforest:twilight_forest; RD=nxile:rifts
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/r1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  st(){ echo "  status: $(R "nxile rift testpub $P status" | tr -d '\n' | cut -c1-260)" | tee -a $F; }
  hp(){ R "data get entity $P Health" | grep -o "[0-9.]\+f" | tail -1; }
  cnt(){ R "execute in $1 if entity @e[type=minecraft:item,tag=nxile_rift_drop]" | grep -o "count: [0-9]*\|failed" | head -1; }
  chat(){ grep -a "\[CHAT\].*$1" $D/lclient/game/logs/latest.log | tail -1 | cut -d']' -f4- | cut -c1-240 | sed 's/^/  chat: /' | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "nxile rift closeall" "difficulty easy" >/dev/null
  R "execute in $OW run kill @e[type=minecraft:item,tag=nxile_rift_drop]" >/dev/null 2>&1
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-r1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-r1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-r1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "execute in $OW run forceload add -32 -32 32 32" >/dev/null
    R "gamemode survival $P" "effect give $P minecraft:resistance 600 4 true" "execute in $OW run spreadplayers 0 0 0 4 false $P" >/dev/null; sleep 5
    t "1 an E Rift opens in the shared Twilight Forest; $P enters → expect 'public Rift: PvP on...' (before: 'no building, no PvP')"
    L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 2; g $L "instance [0-9]* for rift" 1; chat "15 min"; st
    R "effect clear $P minecraft:resistance" "effect give $P minecraft:regeneration 1 0 true" >/dev/null; sleep 1; R "effect clear $P" >/dev/null
    t "2 a player hit (fake player, 6) inside → expect health down 6 (before: no damage)"
    R "effect give $P minecraft:instant_health 1 5 true" >/dev/null; sleep 1
    H0=$(hp); R "nxile rift fakehit $P" >/dev/null; sleep 1; echo "  health $H0 -> $(hp)" | tee -a $F
    R "effect give $P minecraft:resistance 600 4 true" "effect give $P minecraft:regeneration 600 4 true" >/dev/null
    t "3 the 30 s window: newcomer allowed now; aged 31 s → refused"
    st; R "nxile rift testpub $P age 31" >/dev/null; st
    t "4 skip to the warden; $P kills it → expect 'killed the warden', the chest is $P's; another killer → chest refused for $P"
    sleep 8; R "nxile rift testpub $P toboss" >/dev/null; L=$(M); W $L "warden\|boss\|wave" 10; sleep 4
    L=$(M); for i in $(seq 1 40); do R "execute in $RD run damage @e[tag=nxile_rift_boss,limit=1] 60 minecraft:player_attack by $P" >/dev/null; sleep 0.7; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "killed the warden" && break; done
    echo "  hits: $i" | tee -a $F; R "execute in $RD run kill @e[tag=nxile_rift_mob]" >/dev/null; W $L "cleared by" 10; g $L "killed the warden\|cleared by\|chest loot" 3; chat "Rift cleared"; st
    R "nxile rift testpub $P killer Rival" >/dev/null; st
    echo "  (fix check: the killer Rival is not inside → chest open for $P; before the fix: refused, locked for everyone)" | tee -a $F
    t "4b the drop alone ($P stays inside) → expect the dropped item's Age -32768 (no despawn) (before the fix: 0, despawns after 5 min)"
    R "give $P minecraft:diamond 2" >/dev/null; R "nxile rift testpub $P drop" >/dev/null; sleep 1
    echo "  age: $(R "execute in $RD run data get entity @e[type=minecraft:item,tag=nxile_rift_drop,x=-100,y=0,z=-100,dx=200,dy=200,dz=200,limit=1] Age" | tr -d '\n' | cut -c1-120)" | tee -a $F
    t "5 $P dies inside carrying 5 diamonds → expect the items dropped (not kept) and, when the room closes, carried out to the door in the Twilight Forest (before: kept)"
    R "clear $P minecraft:diamond" "give $P minecraft:diamond 5" "effect clear $P" >/dev/null; sleep 1
    L=$(M); R "kill $P" "execute in $OW run spreadplayers 60 60 0 4 false $P" >/dev/null; sleep 3
    echo "  diamonds still carried: $(R "execute if entity @a[name=$P,nbt={Inventory:[{id:\"minecraft:diamond\"}]}]" | tr -d '\n' | cut -c1-60)" | tee -a $F
    W $L "carried" 10; sleep 2; g $L "died in a public\|carried" 3
    echo "  at the overworld door: $(cnt $OW)" | tee -a $F; chat "fell in a public\|overwhelmed"
    t "6 a Rift in $P's own Domain → expect not public: 'no building, no PvP', a hit does nothing"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 5
    R "effect clear $P" >/dev/null; L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 2; g $L "instance [0-9]* for rift" 1; chat "15 min"; st
    H0=$(hp); R "nxile rift fakehit $P" >/dev/null; sleep 1; echo "  health $H0 -> $(hp)" | tee -a $F
    R "execute as $P run nxile rift leave" "nxile rift closeall" "clear $P minecraft:diamond" "execute in $OW run kill @e[type=minecraft:item,tag=nxile_rift_drop]" >/dev/null 2>&1
    t "7 natural spawns with $P in the Twilight Forest → expect a Rift there (before: Domains only, none)"
    R "execute in $OW run spreadplayers 0 0 0 4 false $P" >/dev/null; sleep 8
    L=$(M); for i in 1 2 3 4 5; do R "nxile rift natural" >/dev/null; sleep 2; done; g $L "opened #" 3
    chat "Rank rift.*opened"; echo "  (fix check: the news names the world, 'in the Twilight Forest'; before: no world)" | tee -a $F
    t "8 $P logs out PvP-tagged inside a public Rift carrying 3 diamonds → expect the items dropped (before the fix: kept)"
    R "nxile rift closeall" "clear $P minecraft:diamond" >/dev/null; R "execute in $OW run kill @e[type=minecraft:item]" >/dev/null 2>&1
    L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 2; R "give $P minecraft:diamond 3" "nxile combatlog tag $P" >/dev/null; sleep 1
    CL stop >/dev/null 2>&1; sleep 5; g $L "logged out in combat\|carried" 3
    echo "  at the door: $(cnt $OW)" | tee -a $F
    R "execute in $OW run forceload remove -32 -32 32 32" "execute in $OW run kill @e[type=minecraft:item]" >/dev/null 2>&1
    R "nxile rift closeall" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== r1 finished";;
q1) # Q1 first-join questionnaire (design L372-382, Foolproof Day 1 item 1)
  V=A; N=6; export NOFIX=1 OUTPFX=q1-
  STAMP=$(date +%H%M%S); NEW=QnA$STAMP; PRE=QnB$STAMP
  up A 6 || exit $?
  F=$OUT/q1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-330 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  chat(){ grep -a "\[CHAT\].*$1" $D/lclient/game/logs/latest.log | tail -${2:-1} | cut -d']' -f4- | cut -c1-260 | sed 's/^/  chat: /' | tee -a $F; }
  R "nxile domain enable" "nxile rift auto off" >/dev/null
  t "1 a new player ($NEW) joins with no answers → expect question 1/4 in chat and no Domain yet (before: the Domain is made at once)"
  L=$(M)
  if CL launch --name $NEW --server 127.0.0.1:25941 --xmx 6G > $OUT/client-q1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-q1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-q1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; sleep 10
    g $L "questionnaire\] asked $NEW\|made the Domain of $NEW" 3; chat "1/4\|Before your Domain"  2
    CL screenshot $OUT/q1-ask.png >/dev/null
    echo "  question 1 sent $(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -ac "asked $NEW question 1") time(s) at login (fix check: 1)" | tee -a $F
    t "1b /domain home before answering → expect 'Answer the questions in chat first' (before the fix: 'still being made')"
    R "execute as $NEW run domain home" >/dev/null; sleep 2; chat "Answer the questions\|still being made"
    t "2 $NEW answers deep woods, then the owner sets all four (deep woods / snow and wind / mountains / grab a weapon) mid-questionnaire → expect the Domain made at once, matched 'spot, climate and view' (before the fix: no Domain until a relog)"
    L=$(M); R "execute as $NEW run nxile ask 1 3" >/dev/null; sleep 1; R "nxile domain answers $NEW 3 3 1 3" >/dev/null
    W $L "made the Domain of $NEW" 30; g $L "answered\|answers for\|made the Domain of $NEW" 6
    chat "Thank you"
    t "3 an old click (question 1 again) → expect ignored; /nxile kingdom Frostholm → expect the word kept"
    L=$(M); R "execute as $NEW run nxile ask 1 4" "execute as $NEW run nxile kingdom Frostholm" >/dev/null; sleep 2; g $L "answered" 2; chat "Your kingdom\|already made"
    CL stop >/dev/null 2>&1; sleep 8
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  t "4 the owner sets $PRE's Discord answers (sea cliff / sun / ocean / surprise) before the first join → expect no questions, the Domain made from them"
  L=$(M); R "nxile domain answers $PRE 1 1 2 0" >/dev/null; sleep 1; g $L "answers for $PRE" 1
  if CL launch --name $PRE --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-q1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-q1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-q1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    W $L "made the Domain of $PRE" 30; g $L "asked $PRE\|made the Domain of $PRE" 3
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== q1 finished";;
f1) # F1 first-hour guided path (design L338, L517-521)
  V=A; N=6; export NOFIX=1 OUTPFX=f1-
  STAMP=$(date +%H%M%S); NEW=QnF$STAMP
  up A 6 || exit $?
  F=$OUT/f1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  adv(){ R "execute if entity @a[name=$NEW,advancements={nxile:$1=true}]" | tr -d '\n' | cut -c1-40; }
  R "nxile domain enable" "nxile rift auto off" >/dev/null
  echo "  quest load errors: $(grep -aic "ftbquests.*\(error\|exception\|failed\)" $SRV/logs/latest.log)" | tee -a $F
  if CL launch --name $NEW --server 127.0.0.1:25941 --xmx 6G > $OUT/client-f1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-f1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-f1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    t "1 $NEW answers (owner command), the Domain is made, they go home → expect nxile:domain/arrived (quest 'Into the Wilds') (before: none)"
    L=$(M); R "nxile domain answers $NEW 3 2 3 1" >/dev/null; W $L "made the Domain of $NEW" 30; sleep 3
    R "execute as $NEW run domain home" >/dev/null; sleep 8; g $L "made the Domain of $NEW\|earned nxile:domain\|overworld quests completed for $NEW" 4
    echo "  (fix check: no 'overworld quests completed' line, which force-completed Into the Wilds in any Domain, a friend's too)" | tee -a $F
    echo "  arrived: $(adv domain/arrived)   claimed: $(adv domain/claimed)" | tee -a $F
    t "2 $NEW claims 3 chunks → expect nxile:domain/claimed within 2 min (quest 'First Shelter') (before: none)"
    L=$(M); R "nxile upkeep testclaims $NEW 3" >/dev/null; W $L "earned nxile:domain/claimed" 70; g $L "earned nxile:domain" 2
    echo "  claimed: $(adv domain/claimed)" | tee -a $F
    R "nxile upkeep testclear $NEW" >/dev/null 2>&1
    CL stop >/dev/null 2>&1; sleep 8
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  t "3 Domains off (singleplayer, or before /nxile domain enable): a new player goes to the overworld → expect nxile:domain/arrived (before the fix: never, the whole chain stayed locked)"
  NEW=QnG$STAMP; R "nxile domain disable" >/dev/null
  if CL launch --name $NEW --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-f1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-f1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-f1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    L=$(M); R "execute in minecraft:overworld run tp $NEW 0 120 0" >/dev/null; sleep 4; g $L "earned nxile:domain" 1
    echo "  arrived: $(adv domain/arrived)" | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile domain enable" >/dev/null
  down; log "=== f1 finished";;
f2) # F2 /farm in the Domain (design L91-104, L443, L484)
  V=A; N=6; export NOFIX=1 OUTPFX=f2-
  STAMP=$(date +%H%M%S); NEW=QnJ$STAMP
  up A 6 || exit $?
  F=$OUT/f2.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  FARM(){ L=$(M); R "execute as $NEW run $1" | tr -d '\n' | cut -c1-120 | sed 's/^/  rcon: /' | tee -a $F; sleep 3; g $L "\[farm\]\|Unknown or incomplete\|farm_realm" 3; }
  pos(){ R "data get entity $NEW Pos" | grep -o "\[.*\]" | tr -d 'd' | sed 's/^/  pos: /' | tee -a $F; }
  R "nxile domain enable" "nxile rift auto off" >/dev/null
  if CL launch --name $NEW --server 127.0.0.1:25941 --xmx 6G > $OUT/client-f2.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-f2.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-f2.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    L=$(M); R "nxile domain answers $NEW 3 2 3 1" >/dev/null; W $L "made the Domain of $NEW" 30; sleep 3
    R "execute as $NEW run domain home" >/dev/null; sleep 8
    t "1 /nxile farm in the Domain with no Farmstead → after: 'no Farmstead yet' (before: sent to the Farm Realm)"
    FARM "nxile farm"; sleep 5
    echo "  in the Farm Realm: $(R "execute in nxile:farm_realm if entity @a[name=$NEW,distance=0..]" | tr -d '\n' | cut -c1-30)" | tee -a $F
    R "execute as $NEW run domain home" >/dev/null; sleep 8
    t "2 Farmstead before any claim → refused; after testclaims 3 → set + nxile:farm/set"
    FARM "nxile farmstead testset $NEW"; R "nxile farmstead testset $NEW" | tr -d '\n' | cut -c1-80 | sed 's/^/  rcon: /' | tee -a $F
    R "nxile upkeep testclaims $NEW 3" >/dev/null; sleep 2
    L=$(M); R "nxile farmstead testset $NEW" >/dev/null; sleep 2; g $L "\[farm\]" 2
    echo "  farm/set: $(R "execute if entity @a[name=$NEW,advancements={nxile:farm/set=true}]" | tr -d '\n' | cut -c1-30)" | tee -a $F
    XYZ=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -ao "set a Farmstead at -\?[0-9]* -\?[0-9]* -\?[0-9]*" | tail -1 | awk '{print $5, $6, $7}')
    read FX FY FZ <<< "$XYZ"; echo "  Farmstead at $FX $FY $FZ" | tee -a $F
    AWAY(){ R "execute at $NEW run setblock $((FX+40)) $((FY+20)) $FZ minecraft:glass" "execute at $NEW run tp $NEW $((FX+40)).5 $((FY+21)) $FZ.5" >/dev/null; sleep 3; }
    AWAY
    t "3 /farm with no crops → refused (needs 24 crops or 8 animals)"
    FARM "farm"
    if [ -n "$FX" ]; then   # sealed glass room (any terrain, water too): grass floor, 35 berry bushes (no light needed), 8 still cows
      R "execute at $NEW run fill $((FX-5)) $((FY-2)) $((FZ-7)) $((FX+5)) $((FY+4)) $((FZ+9)) minecraft:glass hollow" \
        "execute at $NEW run fill $((FX-4)) $((FY-1)) $((FZ-6)) $((FX+4)) $((FY-1)) $((FZ+8)) minecraft:grass_block" \
        "execute at $NEW run setblock $FX $FY $FZ nxile:farmstead" \
        "execute at $NEW run fill $((FX-3)) $FY $((FZ+2)) $((FX+3)) $FY $((FZ+6)) minecraft:sweet_berry_bush[age=1]" | tr -d '\n' | cut -c1-240 | sed 's/^/  fill: /' | tee -a $F
    fi
    t "4 35 berry bushes; carrying a diamond sword → refused (combat item)"
    R "give $NEW minecraft:diamond_sword" >/dev/null; FARM "farm"
    R "clear $NEW minecraft:diamond_sword" >/dev/null
    t "5 a stone block on top of the Farmstead → fix check: refused 'clear the two blocks above' (before the fix: warps into the stone)"
    R "execute at $NEW run setblock $FX $((FY+1)) $FZ minecraft:stone" >/dev/null; FARM "farm"; pos
    R "execute at $NEW run setblock $FX $((FY+1)) $FZ minecraft:air" >/dev/null; AWAY
    t "5b clear above → /farm warps to the Farmstead"
    pos; FARM "farm"; pos
    t "6 /farm again at once → cooldown"
    FARM "farm"
    t "6b animals only: bushes gone, 8 cows → after cooldown, warps (cows counted)"
    R "execute at $NEW run fill $((FX-3)) $FY $((FZ+2)) $((FX+3)) $FY $((FZ+6)) minecraft:air" >/dev/null
    for k in 1 2 3 4 5 6 7 8; do R "execute at $NEW run summon minecraft:cow $((FX-3+k%7)).5 $FY $((FZ+3+k%3)).5 {NoAI:1b,PersistenceRequired:1b}" >/dev/null; done
    AWAY; sleep 55; FARM "farm"; pos
    R "execute at $NEW run kill @e[type=minecraft:cow,x=$((FX-6)),y=$((FY-2)),z=$((FZ-2)),dx=12,dy=6,dz=12]" >/dev/null
    t "7 combat-tagged → refused; fix check: the wait shows ~15 s (before the fix: 1 s)"
    R "nxile combatlog tag $NEW" >/dev/null; FARM "farm"
    t "8 from the Nexus → only from inside your own Domain"
    R "execute as $NEW run hub" >/dev/null; sleep 6; FARM "farm"
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== f2 finished";;
o1) # O1 op-command log + whitelist reminder (design L497, L555)
  V=A; N=6; export NOFIX=1 OUTPFX=o1-
  up A 6 || exit $?
  F=$OUT/o1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  OL=$SRV/logs/nxile-ops.log; B=$(cat $OL 2>/dev/null | wc -l)
  t "1 whitelist off on a dedicated server → start-up warning (before: none)"
  echo "  $(grep -ac "whitelist is off" $SRV/logs/latest.log) warning line(s)" | tee -a $F
  t "2 RCON runs 'say o1-$$' → logs/nxile-ops.log gets a line (before: no file / no line)"
  R "say o1-$$" >/dev/null; sleep 1
  echo "  new lines: $(( $(cat $OL 2>/dev/null | wc -l) - B ))" | tee -a $F; tail -2 $OL 2>/dev/null | sed 's/^/  file: /' | tee -a $F
  t "2b fix checks: RCON 'list' poll and 'tell' private text → poll not logged, message text hidden (before the fix: both logged word for word)"
  B=$(cat $OL | wc -l); R "list" "tell DomTest secret-o1-$$" >/dev/null; sleep 1
  echo "  new lines: $(( $(cat $OL | wc -l) - B )); secret text in file: $(grep -c "secret-o1-$$" $OL)" | tee -a $F; tail -1 $OL | sed 's/^/  file: /' | tee -a $F
  t "3 /nxile oplog 2 → shows the last entries (before: unknown command)"
  R "nxile oplog 2" | tr -d '\n' | cut -c1-260 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F
  down; log "=== o1 finished";;
k1) # K1 repair kits (design L336)
  V=A; N=6; export NOFIX=1 OUTPFX=k1-
  up A 6 || exit $?
  F=$OUT/k1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  P=DomTest
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-k1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-k1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-k1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "clear $P" "effect give $P minecraft:resistance 600 4 true" >/dev/null
    t "1 buy with no Shards → refused (before: unknown command)"
    echo "  wallet: $(R "execute as $P run nxile wallet" | tr -d '\n' | cut -c1-80)" | tee -a $F
    for i in $(seq 1 150); do L=$(M); R "execute as $P run nxile repairkit buy 16" >/dev/null; sleep 0.3; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "could not pay\|Unknown or incomplete\|Incorrect argument" && break; R "clear $P nxile:repair_kit" >/dev/null; done
    echo "  drained after $i buys" | tee -a $F; R "execute as $P run nxile repairkit buy 1" | tr -d '\n' | cut -c1-100 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F
    L=$(M); R "execute as $P run nxile repairkit buy 16" >/dev/null; sleep 1; g $L "\[repair\]" 2
    t "2 pay 100 Shards, buy 2 → 2 kits, 80 Shards taken"
    R "nxile pay $P 100" >/dev/null; TB=$(R "nxile treasury" | grep -o "Treasury: [0-9]*" | grep -o "[0-9]*")
    L=$(M); R "execute as $P run nxile repairkit buy 2" >/dev/null; sleep 1; g $L "\[repair\]" 2
    TA=$(R "nxile treasury" | grep -o "Treasury: [0-9]*" | grep -o "[0-9]*"); echo "  fix check: Treasury $TB -> $TA (expect +80; before the fix: +0)" | tee -a $F
    echo "  kits: $(R "clear $P nxile:repair_kit 0" | tr -d '\n' | cut -c1-60)" | tee -a $F
    t "3 damaged diamond sword in the offhand, kit in hand → mended by half"
    R "item replace entity $P weapon.offhand with minecraft:diamond_sword[damage=1500]" "item replace entity $P weapon.mainhand with nxile:repair_kit 2" >/dev/null
    L=$(M); R "nxile repairkit testuse $P" >/dev/null; sleep 1; g $L "\[repair\]" 2
    t "4 at once again → cooldown (no mend); after 3 s, worn damaged boots (offhand cleared) → mended"
    L=$(M); R "nxile repairkit testuse $P" | tr -d '\n' | cut -c1-60 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F; g $L "\[repair\]" 1
    sleep 3; R "item replace entity $P weapon.offhand with minecraft:air" "item replace entity $P armor.feet with minecraft:iron_boots[damage=150]" >/dev/null
    L=$(M); R "nxile repairkit testuse $P" >/dev/null; sleep 1; g $L "\[repair\]" 2
    echo "  kits left: $(R "clear $P nxile:repair_kit 0" | tr -d '\n' | cut -c1-60)" | tee -a $F
    R "clear $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== k1 finished";;
p1m) # P1 phone Messages polish + party map pins (owner Dec 11)
  V=A; N=6; export NOFIX=1 OUTPFX=p1m-; CLOG=$D/lclient/game/logs/latest.log
  up A 6 || exit $?
  F=$OUT/p1m.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  gc(){ grep -a "$1" $CLOG | cut -c50-300 | tail -${2:-3} | sed 's/^/  client: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  K(){ CL key "$@" --hold 0.35 >/dev/null; sleep 0.8; }
  WC(){ for i in $(seq 1 ${2:-15}); do [ $(grep -ac "$1" $CLOG) -ge ${3:-1} ] && return 0; sleep 1; done; echo "  (no '$1' in the client log)" | tee -a $F; return 1; }
  # open the phone app A (grid position N from System) and wait for it
  app(){ local n0=$(grep -ac "phone\] app $1" $CLOG); K UP; for i in $(seq 1 $2); do K RIGHT; done; K ENTER; WC "phone\] app $1" 15 $((n0 + 1)); sleep 1; }
  R "deop $P" "nxile look testset $P DOM 2 Ashford" "nxile look testset Zq9xNoAcct7 ASX 5 Testers" "nxile phone testseen 60" "nxile phone testclear $P" "nxile phone testclear Zq9xNoAcct7" >/dev/null
  R "nxile look testset Seen007 SVN 5 Seven" | tail -1 | sed 's/^/  /' 
  rm -f $D/lclient/game/config/nxile-pins.uploaded.txt; : > $D/lclient/game/config/nxile-pins.txt
  for i in 10 9 8 7 6 5 4 3 2 1; do echo "Old $i|nxile:haven|$((i*3))|64|$((i*-3))" >> $D/lclient/game/config/nxile-pins.txt; done
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p1m.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p1m.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p1m.txt 2>&1; then
    sleep 30; R "gamemode survival $P" "op $P" >/dev/null; sleep 2   # the client lags for a while after joining
    t "1 a message to an offline hunter waits"
    L=$(M); R "nxile phone send $P Seen007 hello from the house" >/dev/null; sleep 2; g $L "message $P -> Seen007" 1
    t "2 Messages list: + New message first; the thread row wears the house colour + crest"
    app Messages 1; sleep 1; CL screenshot $OUT/p1m-list.png >/dev/null; gc "dm list" 1
    t "3 + New message lists every hunter seen (60 fake offline + test accounts: past the old 42-row cut); Enter opens a thread"
    K ENTER; sleep 1; CL screenshot $OUT/p1m-new.png >/dev/null
    K ENTER; sleep 2; CL screenshot $OUT/p1m-thread-empty.png >/dev/null
    t "4 type a message from the phone to that offline hunter"
    L=$(M); K t; CL key "text:hi from the new list" >/dev/null; sleep 0.5; K ENTER; sleep 2; g $L "message $P -> " 2
    CL screenshot $OUT/p1m-thread.png >/dev/null
    K ESC; K ESC; sleep 2; CL screenshot $OUT/p1m-list2.png >/dev/null
    t "5 map pins: 10 old local pins upload once (all 10: the rate limit used to drop one); Zq9x (offline party member) has 2"
    R "execute in nxile:haven run nxile phone testpin Zq9xNoAcct7 Camp 10 64 10" "execute in nxile:haven run nxile phone testpin Zq9xNoAcct7 Ore 40 30 -20" | tail -2 | sed 's/^/  /' | tee -a $F
    R "nxile rift testparty $P Zq9xNoAcct7 true" | tr '\n' ' ' | sed 's/^/  party: /' | tee -a $F; echo | tee -a $F
    L=$(M); K ESC; K ESC; app "Map pins" 2; sleep 2; gc "uploaded\|pins \|offline houses" 4; grep -a "pins for" $SRV/logs/latest.log | tail -1 | cut -c60-200 | tee -a $F; echo "  server pins added: $(tail -n +$((L+1)) $SRV/logs/latest.log | grep -ac 'pin Old')" | tee -a $F
    CL screenshot $OUT/p1m-pins.png >/dev/null
    t "6 the cap: an 11th pin is refused; Del removes one of mine"
    L=$(M); K ENTER; sleep 2; echo "  pins after an 11th: $(grep -a 'pins ' $CLOG | tail -1 | sed 's/.*pins //')" | tee -a $F
    K DOWN; K DELETE; sleep 2; g $L "removed by" 1; gc "pins " 1
    ls $D/lclient/game/config/ | grep -a "nxile-pins" | sed 's/^/  config: /' | tee -a $F
    t "7 relog: pins come from the server, the removed one stays removed (no second upload)"
    K ESC; K ESC; CL stop >/dev/null 2>&1; sleep 5; N0=$(grep -ac "uploaded" $CLOG 2>/dev/null)
    CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-p1m.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p1m.txt 2>&1
    sleep 30; app "Map pins" 3; sleep 2; gc "pins " 1; echo "  uploads this session: $(grep -ac 'uploaded' $CLOG)" | tee -a $F
    CL screenshot $OUT/p1m-pins2.png >/dev/null
    R "nxile rift testparty $P Zq9xNoAcct7 false" "nxile look testreset $P" "nxile look testreset Zq9xNoAcct7" "deop $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== p1m finished";;
p1t) # P1 with two online clients (DomTest + DomPal): read receipt, party pins live in both directions
  V=A; N=6; export NOFIX=1 OUTPFX=p1t-; Q=DomPal; D2=$D/lclient2
  # LIVE=1: both clients and the server are already up from a p1t run whose script was stopped
  if [ "${LIVE:-0}" = 1 ]; then V=A; SRV=$D/srvA; OUT=$D/out/${OUTPFX}A6; else up A 6 || exit $?; fi
  F=$OUT/p1t.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  CB(){ NX_DISPLAY=84 NX_LCLIENT=$D2 $NICE python3 $D/lclient/client_linux.py "$@"; }
  LA=$D/lclient/game/logs/latest.log; LB=$D2/game/logs/latest.log
  K(){ local c=$1; shift; $c key "$@" --hold 0.3 >/dev/null; sleep 1.2; }
  app(){ local c=$1 l=$2 n0; n0=$(grep -ac "phone\] app $3" $l); K $c UP; for i in $(seq 1 $4); do K $c RIGHT; done; K $c ENTER   # client log app steps
    for i in $(seq 1 20); do [ $(grep -ac "phone\] app $3" $l) -gt $n0 ] && { sleep 2; return 0; }; sleep 1; done; echo "  ($3 did not open)" | tee -a $F; return 1; }
  ok(){ if [ "$2" = "$3" ]; then echo "  PASS $1 ($3)" | tee -a $F; else echo "  FAIL $1: wanted '$2' got '$3'" | tee -a $F; fi; }
  pins(){ grep -a 'phone\] pins ' $1 | tail -1 | sed 's/.*pins //'; }
  if [ "${LIVE:-0}" != 1 ]; then
  mkdir -p $D2/run $D2/shots
  rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots --exclude 'config/nxile-pins*' $D/lclient/game/ $D2/game/
  rm -f $D/lclient/game/config/nxile-pins* $D2/game/config/nxile-pins*; ln -sfn $D/lclient/cache $D2/cache
  CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/a.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/a.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/a.txt 2>&1 \
    && CB launch --name $Q --server 127.0.0.1:25941 --xmx 6G > $OUT/b.txt 2>&1 && CB wait-title --timeout 900 >> $OUT/b.txt 2>&1 && CB wait-joined --timeout 600 >> $OUT/b.txt 2>&1
  else true; fi
  if [ $? = 0 ]; then
    [ "${LIVE:-0}" = 1 ] || sleep 45; R "nxile look testset $P DOM 2 Ashford" "nxile look testset $Q SVN 5 Seven" "nxile phone testclear $P" "nxile phone testclear $Q" "gamemode survival $P" "gamemode survival $Q" >/dev/null
    R "execute in nxile:haven run tp $P 0.5 41 0.5" "execute in nxile:haven run tp $Q 8.5 41 8.5" "nxile rift testparty $P $Q true" | tail -1 | sed 's/^/  /' | tee -a $F; sleep 3
    # a hunter without a house gets the house card over the game: shut it once, only where it is open
    shut(){ for i in 1 2 3; do [ "$(grep -ao 'identity\] card \(open\|closed\)' $2 | tail -1)" = 'identity] card open' ] || return 0; K $1 ESC; sleep 1; done; }; shut CL $LA; shut CB $LB; CB screenshot $OUT/0-b.png >/dev/null; CL screenshot $OUT/0-a.png >/dev/null
    t "1 A messages B (both online); B opens the thread; A sees Read"
    R "nxile phone send $P $Q are you there" >/dev/null; sleep 2
    app CL $LA Messages 1; K CL DOWN; K CL ENTER; sleep 2; CL screenshot $OUT/1-a-before.png >/dev/null
    app CB $LB Messages 1; CB screenshot $OUT/1-b-list.png >/dev/null; K CB DOWN; K CB ENTER; sleep 3
    CB screenshot $OUT/1-b-thread.png >/dev/null; CL screenshot $OUT/1-a-read.png >/dev/null
    t "2 B pins a spot while A has Map pins open: A sees it at once; then the other way round"
    K CL ESC; K CL ESC; K CL ESC; app CL $LA "Map pins" 2
    K CB ESC; K CB ESC; K CB ESC; app CB $LB "Map pins" 2
    K CB ENTER; sleep 3; ok "A sees B's pin" "1 (0 mine)" "$(pins $LA)"; CL screenshot $OUT/2-a-pins.png >/dev/null
    K CL ENTER; sleep 3; ok "B sees A's pin" "2 (1 mine)" "$(pins $LB)"; CB screenshot $OUT/2-b-pins.png >/dev/null
    t "3 A removes their own pin: gone for B; B leaves the party: A no longer sees B's pin"
    K CL DOWN; K CL DELETE; sleep 3; ok "B after A's removal" "1 (1 mine)" "$(pins $LB)"
    CB stop >/dev/null 2>&1; sleep 4; K CL ESC; K CL ESC; app CL $LA "Map pins" 0; sleep 2; ok "A still sees offline B's pin" "1 (0 mine)" "$(pins $LA)"
    R "nxile rift testparty $P $Q false" >/dev/null; sleep 5; ok "A after the party ended, nothing reopened" "0 (0 mine)" "$(pins $LA)"
    CL screenshot $OUT/3-a-pins.png >/dev/null
    R "nxile phone testclear $P" "nxile phone testclear $Q" "nxile look testreset $P" "nxile look testreset $Q" >/dev/null
  else echo "a client could not join" | tee -a $F; fi
  CB stop >/dev/null 2>&1; CL stop >/dev/null 2>&1
  down; log "=== p1t finished";;
mm) # eyes-on minimap (owner Dec 11, design/minimap-eyes-on-v1.md): land only where the player looked, "?" structures
  V=A; N=6; export NOFIX=1 OUTPFX=mm-; CLOG=$D/lclient/game/logs/latest.log; GM=$D/lclient/game
  # p0/xaero = pack-src/overrides/config/xaero: the settings we ship (round map, server-forced radar and cave rules)
  mkdir -p $GM/config/xaero $D/srvA/config/xaero; cp -r $D/p0/xaero/. $GM/config/xaero/; cp -r $D/p0/xaero/. $D/srvA/config/xaero/
  up A 6 || exit $?
  F=$OUT/mm.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  gc(){ grep -a "$1" $CLOG | cut -c50-260 | tail -${2:-3} | sed 's/^/  client: /' | tee -a $F; }
  S(){ CL screenshot $OUT/$1.png >/dev/null; }
  TP(){ R "execute in minecraft:overworld run tp $P $*" >/dev/null; }
  rm -rf $GM/nxile-sight; find $GM/xaero -maxdepth 2 -iname '*127.0.0.1*' -prune -exec rm -rf {} + 2>/dev/null   # a map and sight from zero
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    sleep 30; R "op $P" "gamemode creative $P" "gamerule doDaylightCycle false" "time set 6000" "weather clear" "nxile phone testclear $P" >/dev/null
    V1=$(R "execute in minecraft:overworld run locate structure #minecraft:village" | grep -o '\[-\?[0-9]*, ~, -\?[0-9]*\]' | head -1 | tr -d '[]~, ' ); V1=$(R "execute in minecraft:overworld run locate structure #minecraft:village" | grep -o '\[-\?[0-9]*, ~, -\?[0-9]*\]' | head -1)
    VX=$(echo "$V1" | tr -d '[]~ ' | cut -d, -f1); VZ=$(echo "$V1" | tr -d '[]~ ' | cut -d, -f3); echo "  village at $VX $VZ" | tee -a $F
    t "1 in open land, looking one way for 60 s (village 110 blocks behind)"
    X=$VX; Z=$((VZ + 110)); R "execute in minecraft:overworld run forceload add $X $Z" >/dev/null; sleep 5
    R "execute in minecraft:overworld positioned $X 0 $Z positioned over motion_blocking run tp $P ~ ~3 ~ 0 10" >/dev/null; sleep 60; S 1-ahead
    t "2 then a turn: the land behind fills in, the village shows as ?"
    for a in 45 90 135 180; do R "execute as $P at @s run tp @s ~ ~ ~ $a 10" >/dev/null; sleep 6; done; S 2-turned
    R "execute as $P at @s run tp @s ~ ~25 ~ 180 20" "ability $P mayfly true" >/dev/null; sleep 10; S 2-above; gc "nxile-map. \(landmark\|seen\|found\|frame\|sight\)" 8
    t "3 walking up to the village: icon and land"
    shut(){ for i in 1 2 3; do [ "$(grep -ao 'identity\] card \(open\|closed\)' $CLOG | tail -1)" = 'identity] card open' ] || return 0; CL key ESC --hold 0.3 >/dev/null; sleep 1; done; }
    grep -ah "nxile-map. landmark" $SRV/logs/debug.log | grep -o "landmark .* to" | sort -u | sed 's/^/  sent: /' | head -30 | tee -a $F
    R "execute in minecraft:overworld positioned $VX 0 $((VZ + 30)) positioned over motion_blocking run tp $P ~ ~2 ~ 180 10" >/dev/null; sleep 15; S 3-village; gc "nxile-map. found" 3
    t "4 the full map shows the same land"
    CL key m --hold 0.3 >/dev/null; sleep 8; S 4-full; CL key ESC --hold 0.3 >/dev/null; sleep 2
    t "5 in a closed room 30 blocks down, 300 blocks away: the land above stays blank"
    CX=$((VX + 300)); R "execute in minecraft:overworld run forceload add $CX $VZ" >/dev/null; sleep 4
    R "execute in minecraft:overworld run fill $((CX-6)) 20 $((VZ-6)) $((CX+6)) 26 $((VZ+6)) stone" "execute in minecraft:overworld run fill $((CX-5)) 21 $((VZ-5)) $((CX+5)) 25 $((VZ+5)) air" "execute in minecraft:overworld run setblock $CX 21 $VZ glowstone" >/dev/null
    TP "$CX 22 $VZ 0 0"; sleep 8; for a in 90 180 270; do R "execute as $P at @s run tp @s ~ ~ ~ $a 0" >/dev/null; sleep 4; done; S 5-cave; R "execute at $P run summon minecraft:zombie ^ ^ ^3 {NoAI:1b,Silent:1b}" >/dev/null; sleep 4; S 5-radar; R "kill @e[type=zombie,nbt={NoAI:1b}]" >/dev/null
    CL key m --hold 0.3 >/dev/null; sleep 8; S 5-cave-full; CL key ESC --hold 0.3 >/dev/null
    t "5b in the Nether (roofed): cave mode still works there, and only seen parts show"
    R "execute in minecraft:the_nether run forceload add 0 0" "execute in minecraft:the_nether run fill 0 60 0 8 64 8 air" "execute in minecraft:the_nether run tp $P 4 60 4 0 0" "effect give $P minecraft:fire_resistance 600 0 true" >/dev/null; sleep 15; S 5-nether; R "execute in minecraft:the_nether run forceload remove all" >/dev/null
    t "6 relog at the village: seen land and the icon are still there"
    R "execute in minecraft:overworld run forceload add $((VX-16)) $((VZ-16)) $((VX+16)) $((VZ+48))" >/dev/null; sleep 6
    R "execute in minecraft:overworld positioned $VX 0 $((VZ + 30)) positioned over motion_blocking run tp $P ~ ~2 ~ 180 10" >/dev/null; sleep 25; R "nxile phone testpin $P Camp $VX 70 $((VZ - 20))" >/dev/null
    gc "nxile-map. sight:" 2; ls -R $GM/nxile-sight 2>/dev/null | head -20 | sed 's/^/  /' | tee -a $F
    CL stop >/dev/null 2>&1; sleep 4
    CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1
    sleep 40; shut; CL key m --hold 0.3 >/dev/null; sleep 8; S 6-relog-full; CL key ESC --hold 0.3 >/dev/null; sleep 2; S 6-relog
    gc "nxile-map" 6; grep -a "nxile-map.*\(off\|can't\)\|MapWriterMixin\|MinimapFrameMixin" $CLOG | head -5 | cut -c1-220 | sed 's/^/  ! /' | tee -a $F
    t "7 leaves drift down under trees, none over a menu"
    for d in "0 4" "4 8" "-4 8" "0 12"; do set -- $d; R "execute in minecraft:overworld positioned $((VX + $1)) 0 $((VZ + 40 + $2)) positioned over motion_blocking_no_leaves run place feature minecraft:cherry" >/dev/null; done
    R "execute in minecraft:overworld positioned $VX 0 $((VZ + 40)) positioned over motion_blocking_no_leaves run tp $P ~ ~ ~ 0 -10" >/dev/null; sleep 20; S 7-leaves; CL key e --hold 0.3 >/dev/null; sleep 6; S 7-menu; CL key ESC --hold 0.3 >/dev/null
    R "execute in minecraft:overworld run forceload remove all" "deop $P" "gamerule doDaylightCycle true" >/dev/null
  else echo "client could not join" | tee -a $F; fi
  CL stop >/dev/null 2>&1
  down; log "=== mm finished";;
dr) # Deep Rift tiers (owner Dec 11, design/deep-rift-tiers-v1.md)
  V=A; N=6; export NOFIX=1 OUTPFX=dr-; RD=nxile:rifts; CLOG=$D/lclient/game/logs/latest.log
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/dr.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 1; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  hp(){ R "data get entity $P Health" | grep -o "[0-9.]\+f" | tail -1; }
  chat(){ grep -a "\[CHAT\].*$1" $CLOG | tail -${2:-1} | cut -d']' -f4- | cut -c1-200 | sed 's/^/  chat: /' | tee -a $F; }
  # a hunter without a house gets the house card over the game: shut it, only where it is open
  shut(){ for i in 1 2 3 4; do [ "$(grep -ao 'identity\] card \(open\|closed\)' $CLOG | tail -1)" = 'identity] card open' ] || return 0; CL key ESC --hold 0.3 >/dev/null; sleep 1; done; echo '  ! the house card is still open' | tee -a $F; }
  S(){ CL screenshot $OUT/$1.png >/dev/null; }
  home(){ R "execute as $P run nxile rift leave" "nxile rift closeall" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 3; R "nxile rift closeall" "execute as $P at $P run nxile rift open E" >/dev/null; sleep 1; }
  go(){ for k in 1 2 3; do home; L=$(M); if [ $1 = 0 ]; then R "nxile breach testrift $P" >/dev/null; else R "execute as $P at $P run nxile rift deep $1" >/dev/null; fi; W $L "instance [0-9]* for rift" 4 && break; done; g $L "instance [0-9]* for rift\|refused" 1; }
  attr(){ R "execute in $RD as @e[tag=nxile_rift_mob,type=!player,limit=1,x=-100,y=0,z=-100,dx=9000,dy=200,dz=200] run attribute @s $1 get" | tr -d '\n' | cut -c1-120; }
  clear(){ for k in $(seq 1 14); do R "nxile rift testdeep $P next" >/dev/null; sleep 1; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "cleared by" && return 0; done; return 1; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "nxile rift closeall" "difficulty easy" "execute in $MINE run forceload add -50000 -50000" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    sleep 25; shut; R "gamemode survival $P" "effect give $P minecraft:resistance 100000 4 true" >/dev/null
    for rk in 0 1 2 3 4 5; do R "nxile rift testdeep $P best $rk 0" >/dev/null; done; R "nxile title revoke $P deep_5" "nxile title revoke $P deep_10" >/dev/null 2>&1
    t "1 sneak + use on an E Rift → expect tiers 1-1 offered; tier 2 refused; tier 1 opens with mobs at 1.5x health"
    home; L=$(M)
    for k in 1 2 3; do
      R "execute as $P at $P as @e[type=interaction,tag=nxile_rift,distance=..64,sort=nearest,limit=1] at @s run tp $P ~ ~ ~2.5 180 25" >/dev/null; sleep 2
      CL click 0.5 0.5 --no-move --button right --shift --hold 0.3 >/dev/null; W $L "offered" 3 && break
    done; g $L "offered" 1; chat "Tier"; S 1-offer
    R "execute as $P at $P run nxile rift deep 2" >/dev/null; sleep 1; g $L "refused" 1
    go 0; L=$(M); W $L "wave 1" 15; g $L "wave 1" 1; echo "  normal: health $(attr minecraft:generic.max_health)" | tee -a $F
    L=$(M); clear $L; g $L "cleared by\|rift tokens\|chest loot" 4
    go 1; chat "min ·" ; L=$(M); W $L "wave 1" 15; echo "  deep 1: health $(attr minecraft:generic.max_health)" | tee -a $F; S 1-hud
    R "effect clear $P" "effect give $P minecraft:resistance 100000 4 true" "effect give $P minecraft:saturation 1 20 true" "damage $P 10 minecraft:out_of_world" >/dev/null; H=$(hp); sleep 8; echo "  food heals: $H -> $(hp) (expect up)" | tee -a $F
    L=$(M); clear $L; g $L "cleared\|second chest" 4
    t "2 tier 2 → food no longer heals; tier 3 → 50% more mobs and 1.3x pay"
    go 2; L=$(M); W $L "wave 1" 15; R "effect give $P minecraft:saturation 1 20 true" "damage $P 10 minecraft:out_of_world" >/dev/null; H=$(hp); sleep 8; echo "  food heals: $H -> $(hp) (expect the same)" | tee -a $F
    L=$(M); clear $L; g $L "cleared tier" 1
    go 3; L=$(M); W $L "wave 1" 15; g $L "wave 1" 1; L=$(M); clear $L; g $L "cleared\|rift tokens\|second chest" 5
    t "3 tier 10 (best set to 9): 10 min, dark, fast, halved healing, bursts, two bosses"
    R "nxile rift testdeep $P best 0 9" >/dev/null; go 10; chat "min ·"; chat "One Breath"; S 3-rules
    L=$(M); W $L "wave 1" 15; echo "  speed $(attr minecraft:generic.movement_speed); damage $(attr minecraft:generic.attack_damage)" | tee -a $F
    R "effect clear $P minecraft:saturation" "effect give $P minecraft:instant_health 1 5 true" >/dev/null; sleep 1; R "damage $P 14 minecraft:out_of_world" >/dev/null; sleep 1; H=$(hp); R "effect give $P minecraft:instant_health 1 0 true" >/dev/null; sleep 1; echo "  heal of 4: $H -> $(hp) (expect +2)" | tee -a $F
    W $L "gloom" 20; sleep 1; R "data get entity $P active_effects" | grep -o "minecraft:darkness" | head -1 | sed 's/^/  effect: /' | tee -a $F; S 3-gloom
    R "effect clear $P minecraft:resistance" "effect give $P minecraft:instant_health 1 5 true" "gamemode adventure $P" >/dev/null; R "execute in $RD as @e[tag=nxile_rift_mob,limit=1] at @s run tp $P ~ ~ ~" >/dev/null; H=$(hp); R "nxile rift testdeep $P next" >/dev/null; sleep 1; g $L "burst.*hit 1" 1; echo "  health $H -> $(hp) (expect down)" | tee -a $F
    R "effect give $P minecraft:resistance 100000 4 true" "effect give $P minecraft:instant_health 1 5 true" >/dev/null
    for k in $(seq 1 10); do tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq " boss " && break; R "nxile rift testdeep $P next" >/dev/null; sleep 1; done
    sleep 1; echo "  bosses: $(R "execute in $RD if entity @e[tag=nxile_rift_boss]" | tr -d '\n' | cut -c1-60)" | tee -a $F; S 3-bosses
    L=$(M); clear $L; g $L "cleared\|second chest\|earned title" 6; R "nxile rift testdeep $P show" | sed 's/^/  /' | tee -a $F; chat "New best"
    t "4 tier 10, then a death → expect the run ended"
    go 10; L=$(M); W $L "wave 1" 15; R "effect clear $P" "kill $P" >/dev/null; sleep 2; g $L "overwhelmed\|one breath" 2; sleep 6; g $L "wiped\|closed\|instance" 3
    t "5 the cosmetics and the plaque; after a relog the best tier is still there"
    R "effect give $P minecraft:resistance 100000 4 true" "execute in nxile:haven run tp $P 0 100 0" "execute as $P run nxile title equip deep_10" >/dev/null; sleep 6
    CL key F5 --hold 0.2 >/dev/null; sleep 1; CL key F5 --hold 0.2 >/dev/null; sleep 4; S 5-embers; R "tellraw @a [{\"selector\":\"$P\"},\" name check\"]" >/dev/null; sleep 1; S 5-name; CL key F5 --hold 0.2 >/dev/null
    CL stop >/dev/null 2>&1; sleep 8
    CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; sleep 25; shut
    R "nxile rift testdeep $P show" | sed 's/^/  after relog: /' | tee -a $F
    R "nxile hall rebuild" >/dev/null; sleep 12; R "execute in nxile:haven run tp $P 44.5 60 24.5 0 0" >/dev/null; sleep 10; S 5-hall
    grep -a "FoodDataMixin\|nxile.*Exception" $SRV/logs/latest.log | head -3 | cut -c1-200 | sed 's/^/  ! /' | tee -a $F
  else echo "client could not join" | tee -a $F; fi
  CL stop >/dev/null 2>&1; R "nxile rift closeall" "execute in $MINE run forceload remove -50000 -50000" >/dev/null
  down; log "=== dr finished";;
cam) # Camera: Photos, who is in them, the Nexus gallery wall; the phone's Domain and raid tabs (design/camera-gallery-v1.md)
  V=A; N=6; export NOFIX=1 OUTPFX=cam-; Q=DomPal; D2=$D/lclient2
  # LIVE=1: both clients and the server are already up from a p1t run whose script was stopped
  if [ "${LIVE:-0}" = 1 ]; then V=A; SRV=$D/srvA; OUT=$D/out/${OUTPFX}A6; else up A 6 || exit $?; fi
  F=$OUT/cam.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  CB(){ NX_DISPLAY=84 NX_LCLIENT=$D2 $NICE python3 $D/lclient/client_linux.py "$@"; }
  LA=$D/lclient/game/logs/latest.log; LB=$D2/game/logs/latest.log
  K(){ local c=$1; shift; $c key "$@" --hold 0.3 >/dev/null; sleep 1.2; }
  app(){ local c=$1 l=$2 n0; n0=$(grep -ac "phone\] app $3" $l); K $c UP; for i in $(seq 1 $4); do K $c RIGHT; done; K $c ENTER   # client log app steps
    for i in $(seq 1 20); do [ $(grep -ac "phone\] app $3" $l) -gt $n0 ] && { sleep 2; return 0; }; sleep 1; done; echo "  ($3 did not open)" | tee -a $F; return 1; }
  ok(){ if [ "$2" = "$3" ]; then echo "  PASS $1 ($3)" | tee -a $F; else echo "  FAIL $1: wanted '$2' got '$3'" | tee -a $F; fi; }
  pins(){ grep -a 'phone\] pins ' $1 | tail -1 | sed 's/.*pins //'; }
  if [ "${LIVE:-0}" != 1 ]; then
  mkdir -p $D2/run $D2/shots
  rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots --exclude 'config/nxile-pins*' $D/lclient/game/ $D2/game/
  rm -f $D/lclient/game/config/nxile-pins* $D2/game/config/nxile-pins*; ln -sfn $D/lclient/cache $D2/cache
  CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/a.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/a.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/a.txt 2>&1 \
    && CB launch --name $Q --server 127.0.0.1:25941 --xmx 6G > $OUT/b.txt 2>&1 && CB wait-title --timeout 900 >> $OUT/b.txt 2>&1 && CB wait-joined --timeout 600 >> $OUT/b.txt 2>&1
  else true; fi
  if [ $? = 0 ]; then
    [ "${LIVE:-0}" = 1 ] || sleep 45; R "nxile look testset $P DOM 2 Ashford" "nxile look testset $Q SVN 5 Seven" "nxile phone testclear $P" "nxile phone testclear $Q" "gamemode survival $P" "gamemode survival $Q" >/dev/null
    R "execute in nxile:haven run tp $P 0.5 41 0.5" "execute in nxile:haven run tp $Q 8.5 41 8.5" "nxile rift testparty $P $Q true" | tail -1 | sed 's/^/  /' | tee -a $F; sleep 3
    # a hunter without a house gets the house card over the game: shut it once, only where it is open
    shut(){ for i in 1 2 3; do [ "$(grep -ao 'identity\] card \(open\|closed\)' $2 | tail -1)" = 'identity] card open' ] || return 0; K $1 ESC; sleep 1; done; }; shut CL $LA; shut CB $LB; CB screenshot $OUT/0-b.png >/dev/null; CL screenshot $OUT/0-a.png >/dev/null
    SL=$SRV/logs/latest.log; g(){ grep -a "$1" $SL | tail -${2:-1} | cut -c60-300 | sed 's/^/  log: /' | tee -a $F; }
    home(){ K CL ESC; K CL ESC; K CL ESC; }   # out of a photo, out of the app, phone away
    R "nxile gallery clear" "nxile gallery testready $P" "nxile gallery testready $Q" >/dev/null; rm -f $D/lclient/game/screenshots/phone_* $D2/game/screenshots/phone_*
    HV=nxile:haven; R "execute in $HV run fill -12 60 -60 12 72 -40 air" "execute in $HV run fill -12 60 -60 12 60 -40 smooth_stone" "execute in $HV run fill -12 61 -60 12 70 -60 polished_blackstone_bricks" "nxile gallery set -8 62 -59 south" | tail -1 | sed 's/^/  /' | tee -a $F
    R "execute in $HV run tp $P 0.5 61 -44.5 180 0" "execute in $HV run tp $Q 2.5 61 -50.5 0 0" "time set noon" >/dev/null; sleep 12
    t "1 A takes a photo of B in front of the wall -> 'with DomPal', 'the Nexus'"
    app CL $LA Camera 5; K CL ENTER; sleep 4; g "gallery\] shot"; ls $D/lclient/game/screenshots/phone_* | wc -l | sed 's/^/  photos on disk: /' | tee -a $F
    app CL $LA Camera 0; CL screenshot $OUT/1-camera.png >/dev/null; K CL DOWN; K CL DOWN; K CL ENTER; sleep 3; CL screenshot $OUT/1-photo.png >/dev/null
    t "2 Hang in the Nexus -> on the wall for both"
    K CL ENTER; sleep 6; g "gallery\] .*hung\|gallery\] wall" 2; home; sleep 2; CL screenshot $OUT/2-wall-a.png >/dev/null; R "execute in $HV run tp $Q -6.5 61 -54.5 180 -8" >/dev/null; sleep 5; CB screenshot $OUT/2-wall-b.png >/dev/null
    R "nxile gallery status" | sed 's/^/  /' | tee -a $F
    t "3 again within a minute -> refused; after it -> replaces the first (still 1 photo, 8 pieces)"
    app CL $LA Camera 0; K CL DOWN; K CL DOWN; K CL ENTER; sleep 2; K CL ENTER; sleep 5; g "gallery\] refused"; R "nxile gallery testready $P" >/dev/null; K CL ENTER; sleep 6; g "gallery\] .*hung"; home; R "nxile gallery status" | sed 's/^/  /' | tee -a $F
    t "4 B hangs one too, then a server restart later shows both once"
    app CB $LB Camera 5; K CB ENTER; sleep 4; app CB $LB Camera 0; K CB DOWN; K CB DOWN; K CB ENTER; sleep 2; K CB ENTER; sleep 6; g "gallery\] .*hung"; K CB ESC; K CB ESC; K CB ESC; sleep 2; CL screenshot $OUT/4-two.png >/dev/null
    t "4b a Deep title keeps the house crest in the name"
    R "nxile title grant $P deep_5" "execute as $P run nxile title equip deep_5" >/dev/null; ok "crest in the name" 1 "$(R "nxile title of $P" | grep -o 'wearing deep_5.*' | grep -c 'nxile:crest')"
    R "execute as $P run say the crest is still here" >/dev/null; sleep 2; CL screenshot $OUT/4-crest.png >/dev/null; R "nxile title revoke $P deep_5" >/dev/null
    t "5 the System app: Identity, Domain and Raids tabs"
    R "nxile rift testdeep $P best 2 6" >/dev/null; app CL $LA System 1; sleep 2; CL screenshot $OUT/5-spawn.png >/dev/null; K CL RIGHT; CL screenshot $OUT/5-identity.png >/dev/null; K CL RIGHT; CL screenshot $OUT/5-domain.png >/dev/null; K CL RIGHT; CL screenshot $OUT/5-raids.png >/dev/null
    K CL LEFT; K CL ENTER; sleep 12; R "nxile domain who $P" | sed 's/^/  after Go home: /' | cut -c1-160 | tee -a $F
    R "nxile rift testdeep $P best 2 0" "nxile look testreset $P" "nxile look testreset $Q" >/dev/null
    CB stop >/dev/null 2>&1; CL stop >/dev/null 2>&1; down; up A 6; R "execute in $HV run forceload add -16 -64 16 -40" >/dev/null; sleep 10; t "6 after a restart"; R "nxile gallery status" | sed 's/^/  /' | tee -a $F
    R "nxile gallery clear" "execute in $HV run forceload remove -16 -64 16 -40" >/dev/null; sleep 3; R "nxile gallery status" | head -1 | sed 's/^/  cleared: /' | tee -a $F
  else echo "a client could not join" | tee -a $F; fi
  CB stop >/dev/null 2>&1; CL stop >/dev/null 2>&1
  down; log "=== cam finished";;
hop) # Distant Horizons unloads a world from two threads when the player is back just as its clean-up runs (crash Dec 12, DhUnloadMixin)
  V=A; N=6; export NOFIX=1 OUTPFX=hop-; GM=$D/lclient/game
  up A 6 || exit $?
  F=$OUT/hop.txt; : > $F; C0=$(ls $GM/crash-reports 2>/dev/null | wc -l)
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    sleep 25; R "gamemode spectator $P" >/dev/null
    for r in $(seq 1 ${HOPS:-120}); do
      R "execute in nxile:haven run tp $P 0 100 0" >/dev/null; sleep 0.$((r % 10)); sleep $((r % 4)); R "execute in minecraft:overworld run tp $P 0 200 0" >/dev/null; sleep 1.$((r * 7 % 10)); R "execute in minecraft:the_nether run tp $P 0 100 0" >/dev/null; sleep 1
      [ "$(ls $GM/crash-reports 2>/dev/null | wc -l)" -gt $C0 ] && { echo "  crashed at hop $r: $(grep -m1 Exception $GM/crash-reports/$(ls -t $GM/crash-reports | head -1) | cut -c1-160)" | tee -a $F; break; }
    done
    echo "  hops $r, crash reports new: $(($(ls $GM/crash-reports 2>/dev/null | wc -l) - C0)); unloads by the clean-up thread: $(grep -ac 'TickCleanup.*Unloading level' $GM/logs/latest.log), caught: $(grep -ac 'had already unloaded that world' $GM/logs/latest.log)" | tee -a $F
    echo "  guard mixed in: $(grep -ac 'Mixing DhUnloadMixin' $GM/logs/debug.log); sign errors: $(grep -ac 'Display entityNot' $SRV/logs/latest.log)" | tee -a $F
  else echo "client could not join" | tee -a $F; fi
  CL stop >/dev/null 2>&1; down; log "=== hop finished";;
fresh) # a brand-new world and a brand-new player with no admin command at all (Dec 12): before, Domains stayed off until an op enabled them
  # KEEP=1: start the world of the last run again (an older world must keep its setting), no client
  V=A; N=8; SEEDS[8]=20261212; export NOFIX=1 OUTPFX=fresh-; CLOG=$D/lclient/game/logs/latest.log
  [ "${KEEP:-0}" = 1 ] || rm -rf "$D/srvA/w8"
  up A 8 || exit $?
  F=$OUT/fresh.txt; [ "${KEEP:-0}" = 1 ] || : > $F; echo "# $(date +%T) jar $(sha1sum $SRV/mods/nxile-0.1.0.jar | cut -c1-8) keep=${KEEP:-0}" >> $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  WC(){ for i in $(seq 1 ${2:-15}); do sleep 2; [ $(grep -ac "$1" $CLOG) -ge ${3:-1} ] && return 0; done; return 1; }
  fx(){ grep -a "layout main " $CLOG | tail -1 | sed "s/.*layout main //" | tr ' ' '\n' | awk -v k="$1" 'f==1{print; c++; if(c==2) exit} $0==k{f=1}' | paste -sd' '; }
  chat(){ grep -a "\[System\] \[CHAT\]" $CLOG | tail -${1:-8} | cut -d']' -f4- | cut -c1-220 | sed 's/^/  chat: /' | tee -a $F; }
  say(){ CL key t >/dev/null; sleep 1; CL key "text:$1" Enter >/dev/null; sleep 2; }
  dim(){ echo "  $1: $(R "data get entity $P Dimension" | grep -o '"[^"]*"' | tail -1)" | tee -a $F; }
  t "server start, first=$FIRST (new world: expect 'Domains enabled' and the Nexus ready; older world: neither)"
  g 0 "new world: Domains\|nxile-haven\] ready" 4
  if [ "${KEEP:-0}" = 1 ]; then down; log "=== fresh finished"; exit 0; fi
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    t "1 join: the house card"
    WC "layout main" 40; sleep 2; CL screenshot $OUT/1-card.png >/dev/null; dim "in"
    read HX HY <<< "$(fx house)"; read TX TY <<< "$(fx tag)"; read OKX OKY <<< "$(fx confirm)"
    CL click $HX $HY >/dev/null; CL key text:Fresh >/dev/null; CL click $TX $TY >/dev/null; CL key text:FRE >/dev/null; sleep 1
    L=$(M); CL click $OKX $OKY >/dev/null; sleep 5; g $L "\[identity\]\|questionnaire" 4; CL screenshot $OUT/2-after-card.png >/dev/null; chat 8
    t "2 the four questions, typed like a click does → expect the Domain made and the player sent there"
    L=$(M); for a in "1 3" "2 3" "3 1" "4 3"; do say "/nxile ask $a"; done; CL screenshot $OUT/3-answered.png >/dev/null
    W $L "made the Domain of $P" 60; g $L "questionnaire\|made the Domain" 8; chat 8
    sleep 40; CL wait-ready --settle 5 >/dev/null 2>&1; dim "after the questions"; CL screenshot $OUT/4-after.png >/dev/null
    t "3 /hub, then /domain home"
    say "/hub"; sleep 8; dim "after /hub"; CL screenshot $OUT/5-hub.png >/dev/null; say "/domain home"; sleep 12; CL wait-ready --settle 5 >/dev/null 2>&1; dim "after /domain home"; CL screenshot $OUT/6-home.png >/dev/null; chat 4
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  t "errors of ours in the server log; sign errors: $(grep -ac "Not a string" $SRV/logs/latest.log) (before: one per sign)"; grep -a "ERROR" $SRV/logs/latest.log | grep -ai nxile | cut -c1-200 | sort | uniq -c | head -5 | tee -a $F
  down; log "=== fresh finished";;
tags) # KubeJS stages kick: worlds changed and tags added in the same tick, 40 times; before KubeStagesMixin the player is kicked
  V=A; N=6; export NOFIX=1 OUTPFX=tags-
  up A 6 || exit $?
  F=$OUT/tags.txt; : > $F; DP=$SRV/w$N/datapacks/nxtags; FN=$DP/data/nxtags/function; mkdir -p $FN
  echo '{"pack":{"pack_format":48,"description":"test"}}' > $DP/pack.mcmeta
  { for r in 1 2 3 4; do echo "execute in nxile:haven run tp $P 0 100 0"; for i in $(seq 1 300); do echo "tag $P add nxt$i"; done; echo "execute in minecraft:overworld run tp $P 0 200 0"; for i in $(seq 1 300); do echo "tag $P remove nxt$i"; done; done; } > $FN/go.mcfunction
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client.txt 2>&1; then
    sleep 25; R "gamemode spectator $P" "reload" >/dev/null; sleep 15
    for k in $(seq 1 10); do R "function nxtags:go" | tail -1 | cut -c1-80; sleep 2; done
    echo "  kicks: $(grep -ac 'lost connection: Internal Exception' $SRV/logs/latest.log) (expect 0 after the fix); online: $(R list | tr -d '\n' | tail -c 60)" | tee -a $F
  else echo "client could not join" | tee -a $F; fi
  CL stop >/dev/null 2>&1; rm -rf $DP; down; log "=== tags finished";;

j2) # J2 house card v2: custom colour, Crest Workshop (32x32), crest in chat / Domain card / Hall (owner Dec 11)
  V=A; N=6; export NOFIX=1 OUTPFX=j2-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P); UP=$(ou $P); CLOG=$D/lclient/game/logs/latest.log; HV=nxile:haven
  up A 6 || exit $?
  F=$OUT/j2.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  gc(){ grep -a "$1" $CLOG | cut -c50-300 | tail -${2:-3} | sed 's/^/  client: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  WC(){ for i in $(seq 1 ${2:-15}); do sleep 2; [ $(grep -ac "$1" $CLOG) -ge ${3:-1} ] && return 0; done; return 1; }
  # fx VIEW KEY: the control's centre as window fractions, from the newest "layout VIEW" line
  fx(){ grep -a "layout $1 " $CLOG | tail -1 | sed "s/.*layout $1 //" | tr ' ' '\n' | awk -v k="$2" 'f==1{print; c++; if(c==2) exit} $0==k{f=1}' | paste -sd' '; }
  add(){ python3 -c "print(round($1+$2*$3,5))"; }
  R "deop $P" "gamerule doImmediateRespawn true" "nxile look testreset $P" "nxile look testset $OWN ASX 5 Testers" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-j2.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-j2.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-j2.txt 2>&1; then
    t "1 first join: arrival, then card v2"
    WC "card open" 20; WC "arrival done" 10; WC "layout main" 15; sleep 1; R "gamemode survival $P" >/dev/null
    gc "card open\|arrival done\|starter crest" 4; CL screenshot $OUT/j2-card.png >/dev/null
    read HX HY <<< "$(fx main house)"; read TX TY <<< "$(fx main tag)"; read CUX CUY <<< "$(fx main custom)"; read DRX DRY <<< "$(fx main draw)"
    read S0X S0Y <<< "$(fx main starter0)"; SS=$(fx main starterstep | cut -d' ' -f1); read NX NY <<< "$(fx main nexus)"; read OKX OKY <<< "$(fx main confirm)"
    echo "  layout: house $HX $HY custom $CUX $CUY confirm $OKX $OKY" | tee -a $F
    CL click $HX $HY >/dev/null; CL key text:Ashford >/dev/null; CL click $TX $TY >/dev/null; CL key text:ASH >/dev/null; CL click $NX $NY >/dev/null
    t "2 custom colour: picker, a hue and a shade by clicks"
    N0=$(grep -ac "layout colour" $CLOG); CL click $CUX $CUY >/dev/null; WC "layout colour" 8 $((N0 + 1))
    read H0X H0Y <<< "$(fx colour hue0)"; HS=$(fx colour huestepy | cut -d' ' -f1); read Q0X Q0Y <<< "$(fx colour shade00)"; QS=$(fx colour shadestep | cut -d' ' -f1); QSY=$(fx colour shadestepy | cut -d' ' -f1)
    read UX UY <<< "$(fx colour use)"
    CL click $H0X $(add $H0Y 30 $HS) >/dev/null   # hue band 30 of 44 (about 245 deg, blue-violet)
    CL click $(add $Q0X 14 $QS) $(add $Q0Y 2 $QSY) >/dev/null              # saturation 14/21, value 19/21
    sleep 1; CL screenshot $OUT/j2-colour.png >/dev/null
    CL click $UX $UY >/dev/null; sleep 1
    t "3 Crest Workshop: a starter, then paint (mirror on), fill, use"
    N0=$(grep -ac "layout editor" $CLOG); CL click $DRX $DRY >/dev/null; WC "layout editor" 8 $((N0 + 1))
    read C0X C0Y <<< "$(fx editor cell00)"; CS=$(fx editor cellstep | cut -d' ' -f1); CSY=$(fx editor cellstepy | cut -d' ' -f1); read P0X P0Y <<< "$(fx editor pal0)"; PS=$(fx editor palstep | cut -d' ' -f1); PSY=$(fx editor palstepy | cut -d' ' -f1)
    read FLX FLY <<< "$(fx editor fill)"; read T0X T0Y <<< "$(fx editor tool0)"; read HCX HCY <<< "$(fx editor house)"; read EUX EUY <<< "$(fx editor use)"
    read ES0X ES0Y <<< "$(fx editor starter0)"; ESS=$(fx editor starterstep | cut -d' ' -f1)
    CL click $(add $ES0X 2 $ESS) $ES0Y >/dev/null; sleep 1                   # starter 2 (swords)
    CL click $HCX $HCY >/dev/null                                            # brush = house colour
    for c in 2 3 4 5 6; do CL click $(add $C0X $c $CS) $(add $C0Y 2 $CSY) >/dev/null; done   # a top bar, mirrored
    CL click $(add $P0X 2 $PS) $(add $P0Y 1 $PSY) >/dev/null; CL click $FLX $FLY >/dev/null; CL click $(add $C0X 1 $CS) $(add $C0Y 30 $CSY) >/dev/null   # fill a corner
    sleep 1; CL screenshot $OUT/j2-editor.png >/dev/null
    CL click $EUX $EUY >/dev/null; sleep 1; CL screenshot $OUT/j2-filled.png >/dev/null
    t "4 a too-dark colour is refused (hex #101010), card comes back with the error"
    N0=$(grep -ac "layout colour" $CLOG); CL click $CUX $CUY >/dev/null; WC "layout colour" 8 $((N0 + 1)); read XX XY <<< "$(fx colour hex)"
    CL click $XX $XY >/dev/null; CL key ctrl+a >/dev/null; CL key text:#101010 >/dev/null; CL click $UX $UY >/dev/null; sleep 1
    L=$(M); N1=$(grep -ac "card open" $CLOG); CL click $OKX $OKY >/dev/null; WC "card open" 8 $((N1 + 1)); g $L "refused" 1; CL screenshot $OUT/j2-refused.png >/dev/null
    t "5 back to the blue-violet colour, confirm → house set with the custom colour and the crest"
    N0=$(grep -ac "layout colour" $CLOG); CL click $CUX $CUY >/dev/null; WC "layout colour" 8 $((N0 + 1))
    CL click $H0X $(add $H0Y 30 $HS) >/dev/null; CL click $(add $Q0X 14 $QS) $(add $Q0Y 2 $QSY) >/dev/null; CL click $UX $UY >/dev/null; sleep 1
    L=$(M); CL click $OKX $OKY >/dev/null; sleep 3; g $L "\[identity\]" 4; gc "confirm\|houses synced" 2
    t "6 chat: crest icon before [ASH] DomTest"
    L=$(M); CL key t >/dev/null; sleep 1; CL key "text:hello from the house" Enter >/dev/null; sleep 2; g $L "hello from the house" 1; CL screenshot $OUT/j2-chat.png >/dev/null
    grep -ac "ChatCrestMixin\|Mixin.*nxile.*client" $CLOG | sed 's/^/  client mixin lines: /' | tee -a $F
    t "7 entering the Domain → client-drawn arrival card with the crest; Traveler's Titles hidden while it shows"
    R "execute in $HV run tp $P 0 80 0" >/dev/null; sleep 10
    N0=$(grep -ac "arrival card shown" $CLOG); R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; WC "arrival card shown" 10 $((N0 + 1))
    sleep 0.4; CL screenshot $OUT/j2-domaincard.png >/dev/null; sleep 0.6; CL screenshot $OUT/j2-domaincard2.png >/dev/null; sleep 1.2; CL screenshot $OUT/j2-domaincard3.png >/dev/null; gc "arrival card" 2
    t "8 the Hall: rank rock pile, banner wall with the crest (3x3 maps), braziers, one-line plaque"
    L=$(M); R "nxile hall set 44 60 30 north" >/dev/null; sleep 2; R "nxile hall rebuild" >/dev/null; sleep 4; g $L "\[hall\]" 3
    grep -a "\[hall\] statue of" $SRV/logs/latest.log | tail -3 | sed 's/^.*\[hall\]/  hall:/' | tee -a $F
    R "execute in $HV run tp $P 41.5 64 17.5 0 12" "time set noon" >/dev/null; sleep 6; CL screenshot $OUT/j2-hall.png >/dev/null
    R "execute in $HV run tp $P 44.5 63 23.5 0 -8" >/dev/null; sleep 4; CL screenshot $OUT/j2-hall-close.png >/dev/null
    R "nxile look testreset $P" "nxile look testreset $OWN" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== j2 finished";;
j1) # J1 first join + house card (owner pick Dec 11)
  V=A; N=6; export NOFIX=1 OUTPFX=j1-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P); UP=$(ou $P); CLOG=$D/lclient/game/logs/latest.log
  up A 6 || exit $?
  F=$OUT/j1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  gc(){ grep -a "$1" $CLOG | cut -c50-300 | tail -${2:-3} | sed 's/^/  client: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  WC(){ for i in $(seq 1 ${2:-15}); do sleep 2; [ $(grep -ac "$1" $CLOG) -ge ${3:-1} ] && return 0; done; return 1; }
  fx(){ grep -a "layout house" $CLOG | tail -1 | sed 's/.*layout //' | tr ' ' '\n' | awk -v k="$1" 'f==1{print; c++; if(c==2) exit} $0==k{f=1}' | paste -sd' '; }
  R "deop $P" "gamerule doImmediateRespawn true" "nxile look testreset $P" "nxile look testset $OWN ASX 5 Testers" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-j1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-j1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-j1.txt 2>&1; then
    t "1 a player without a house joins → the arrival (black fade, one line), then the card (before: nothing)"
    WC "card open" 20; CL screenshot $OUT/j1-arrival.png >/dev/null; sleep 1; CL screenshot $OUT/j1-arrival2.png >/dev/null
    WC "arrival done" 10; WC "layout house" 15; sleep 1; R "gamemode survival $P" >/dev/null; gc "card open\|arrival done" 2; CL screenshot $OUT/j1-card.png >/dev/null
    t "2 fill the card by clicks and typing: Ashford [ASX] (taken by $OWN) → refused, card back with the error"
    read HX HY <<< "$(fx house)"; read TX TY <<< "$(fx tag)"; read C0X C0Y <<< "$(fx colour0)"; CS=$(fx colourstep | cut -d' ' -f1)
    read K0X K0Y <<< "$(fx crest0)"; KS=$(fx creststep | cut -d' ' -f1); read NX NY <<< "$(fx nexus)"; read OKX OKY <<< "$(fx confirm)"
    echo "  layout: house $HX $HY confirm $OKX $OKY" | tee -a $F
    CL click $HX $HY >/dev/null; CL key text:Ashford >/dev/null; CL click $TX $TY >/dev/null; CL key text:ASX >/dev/null
    CL click $(python3 -c "print($C0X+3*$CS)") $C0Y >/dev/null; CL click $(python3 -c "print($K0X+2*$KS)") $K0Y >/dev/null; CL click $NX $NY >/dev/null
    sleep 1; CL screenshot $OUT/j1-filled.png >/dev/null
    L=$(M); CL click $OKX $OKY >/dev/null; sleep 3; g $L "\[identity\]" 3; gc "card open" 1; CL screenshot $OUT/j1-refused.png >/dev/null
    t "3 change the tag to ASH and confirm → house set, team prefix, OPAC claim colour"
    CL click $TX $TY >/dev/null; CL key ctrl+a >/dev/null; CL key text:ASH >/dev/null
    L=$(M); CL click $OKX $OKY >/dev/null; sleep 3; g $L "\[identity\]" 4
    echo "  team: $(R "team list nxh_$(echo $UP | cut -c1-12)" | tr -d '\n' | cut -c1-120)" | tee -a $F
    t "4 chat shows [ASH]"
    L=$(M); CL key t >/dev/null; sleep 1; CL key "text:hello from the house" Enter >/dev/null; sleep 2; g $L "hello from the house" 1; CL screenshot $OUT/j1-chat.png >/dev/null
    t "5 respawn without a bed → the chosen start, the Nexus (before: the Domain)"
    R "kill $P" >/dev/null; sleep 6; echo "  respawned in: $(R "data get entity $P Dimension" | grep -o '"[^"]*"' | tail -1)" | tee -a $F
    t "6 entering the Domain → title card with crest + house (before: none)"
    L=$(M); R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 3; g $L "arrival card" 1; CL screenshot $OUT/j1-domaincard.png >/dev/null
    t "7 /nxile look reopens the card (no arrival); Esc shuts it"
    N0=$(grep -ac "card open" $CLOG); CL key t >/dev/null; sleep 1; CL key "text:/nxile look" Enter >/dev/null; WC "card open" 8 $((N0 + 1)); gc "card open" 1
    CL key Esc >/dev/null; sleep 1; gc "card closed" 1
    R "nxile look testreset $P" "nxile look testreset $OWN" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== j1 finished";;
j1f) # J1 review fixes: fail before (j1a), pass after
  V=A; N=6; export NOFIX=1 OUTPFX=j1f-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  MINE=nxile:domain/$(ou $P); CLOG=$D/lclient/game/logs/latest.log
  up A 6 || exit $?
  F=$OUT/j1f.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  WC(){ for i in $(seq 1 ${2:-15}); do sleep 2; [ $(grep -ac "$1" $CLOG) -ge ${3:-1} ] && return 0; done; return 1; }
  fx(){ grep -a "layout house" $CLOG | tail -1 | sed 's/.*layout //' | tr ' ' '\n' | awk -v k="$1" 'f==1{print; c++; if(c==2) exit} $0==k{f=1}' | paste -sd' '; }
  pos(){ R "data get entity $P Pos" | grep -o "data: \[.*\]" | sed 's/data: //' | tr -d '[]d' | tr ',' ' ' | awk '{printf "%d %d %d", $1, $2, $3}'; }
  look(){ N0=$(grep -ac "layout house" $CLOG); CL key t >/dev/null; sleep 1; CL key "text:/nxile look" Enter >/dev/null; WC "layout house" 15 $((N0 + 1)); sleep 1; }
  R "deop $P" "gamerule doImmediateRespawn true" "nxile look testreset $P" "nxile look testreset $OWN" >/dev/null
  t "5 testset with a 70-character house name → refused (before: stored, and the card packet would kick)"
  echo "  rcon: $(R "nxile look testset $OWN ZZ 1 $(printf 'x%.0s' $(seq 1 70))" | tr -d '\n' | cut -c1-80)" | tee -a $F
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-j1f.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-j1f.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-j1f.txt 2>&1; then
    WC "arrival done" 30; sleep 2; R "gamemode survival $P" >/dev/null
    t "3 the card is replaced by the loading screen of a dimension change → counts as closed (before: nothing sent)"
    L=$(M); R "execute in nxile:haven run tp $P 0 140 0" >/dev/null; sleep 5
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; W $L "closed the card" 12; g $L "closed the card" 1
    t "1 standing in their own Domain, a player makes their first house with 'My Domain' → stays put (before: sent to the Domain spawn)"
    P0=$(pos); echo "  before: $P0" | tee -a $F; look
    read HX HY <<< "$(fx house)"; read TX TY <<< "$(fx tag)"; read OKX OKY <<< "$(fx confirm)"; read NX NY <<< "$(fx nexus)"
    CL click $HX $HY >/dev/null; CL key text:Stayhere >/dev/null; CL click $TX $TY >/dev/null; CL key text:STY >/dev/null
    L=$(M); CL click $OKX $OKY >/dev/null; sleep 5; g $L "set house" 1; P1=$(pos); echo "  after: $P1" | tee -a $F
    python3 -c "import sys;a=list(map(int,sys.argv[1].split()));b=list(map(int,sys.argv[2].split()));print('  moved', int(((a[0]-b[0])**2+(a[2]-b[2])**2)**.5), 'blocks')" "$P0" "$P1" | tee -a $F
    t "2 start = Nexus, then the owner dies in their own Domain during an open Breach → respawns in the Domain (before: the Nexus)"
    look; CL click $NX $NY >/dev/null; L=$(M); CL click $OKX $OKY >/dev/null; sleep 3; g $L "set house" 1
    L=$(M); R "nxile breach close $P" "nxile breach test $P played" "nxile breach test $P nocooldown" "nxile breach open $P" >/dev/null; W $L "portal for\|OPEN" 20; g $L "OPEN\|portal for" 1
    R "kill $P" >/dev/null; sleep 6; echo "  respawned in: $(R "data get entity $P Dimension" | grep -o '"[^"]*"' | tail -1)" | tee -a $F
    R "nxile breach close $P" >/dev/null
    t "2b same start, no Breach, death in the Domain → the Nexus"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 3; R "kill $P" >/dev/null; sleep 6
    echo "  respawned in: $(R "data get entity $P Dimension" | grep -o '"[^"]*"' | tail -1)" | tee -a $F
    t "4 in a vanilla team, a house applies → the player stays in that team (before: moved to the house team)"
    R "team add vt" "team join vt $P" >/dev/null; L=$(M); R "nxile look testset $P QQ 2 Teamtest" >/dev/null; sleep 1; g $L "house prefix not applied" 1
    echo "  team vt: $(R "team list vt" | tr -d '\n' | cut -c1-100)" | tee -a $F
    R "team leave $P" "team remove vt" "nxile look testreset $P" "nxile look testreset $OWN" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== j1f finished";;
g1) # G1 gear mastery (design L115)
  V=A; N=6; export NOFIX=1 OUTPFX=g1-
  up A 6 || exit $?
  F=$OUT/g1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  at(){ echo "damage $(R "attribute $P minecraft:generic.attack_damage get" | grep -o "[0-9.]*$" | head -1), max health $(R "attribute $P minecraft:generic.max_health get" | grep -o "[0-9.]*$" | head -1)"; }
  R "deop $P" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-g1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-g1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-g1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "clear $P" >/dev/null; sleep 3
    t "1 start"; echo "  $(at)" | tee -a $F
    t "2 a real kill with an iron sword adds mastery (zombie 20 hp → 10)"
    R "item replace entity $P weapon.mainhand with minecraft:iron_sword" "difficulty easy" >/dev/null; sleep 1
    R "execute at $P run summon minecraft:zombie ~3 ~ ~ {Tags:[g1z],NoAI:1b}" >/dev/null; sleep 1
    R "damage @e[type=minecraft:zombie,tag=g1z,limit=1] 1000 minecraft:player_attack by $P" >/dev/null; sleep 2
    L=$(M); R "nxile mastery testadd $P 1" | tr -d '\n' | cut -c1-120 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F; sleep 1; g $L "\[mastery\]" 2
    t "3 iron sword to 1000 → mastered, damage x1.01"
    L=$(M); R "nxile mastery testadd $P 989" >/dev/null; sleep 1; g $L "\[mastery\]" 3; echo "  $(at)" | tee -a $F
    t "4 an iron helmet to 1000 → +0.5 max health"
    R "item replace entity $P weapon.mainhand with minecraft:iron_helmet" >/dev/null
    L=$(M); R "nxile mastery testadd $P 1000" >/dev/null; sleep 1; g $L "\[mastery\]" 3; echo "  $(at)" | tee -a $F
    t "5 armour: 3 hits taken in a diamond chestplate, then one zombie kill (fix: hits give 0, the kill gives 10; before: 3 from hits)"
    R "item replace entity $P armor.chest with minecraft:diamond_chestplate" "item replace entity $P weapon.mainhand with minecraft:diamond_chestplate" >/dev/null
    for i in 1 2 3; do R "execute at $P run summon minecraft:zombie ~2 ~ ~ {Tags:[g1h],NoAI:1b}" "damage $P 1 minecraft:mob_attack by @e[type=minecraft:zombie,tag=g1h,limit=1]" "kill @e[type=minecraft:zombie,tag=g1h]" >/dev/null; sleep 1; done
    L=$(M); R "nxile mastery testadd $P 1" >/dev/null; sleep 1; g $L "\[mastery\]" 1
    R "item replace entity $P weapon.mainhand with minecraft:stone_sword" "execute at $P run summon minecraft:zombie ~3 ~ ~ {Tags:[g1z],NoAI:1b}" >/dev/null; sleep 1
    R "damage @e[type=minecraft:zombie,tag=g1z,limit=1] 1000 minecraft:player_attack by $P" >/dev/null; sleep 2
    R "item replace entity $P weapon.mainhand with minecraft:diamond_chestplate" >/dev/null
    L=$(M); R "nxile mastery testadd $P 1" >/dev/null; sleep 1; g $L "\[mastery\]" 1
    t "5b a hoe is not a weapon: hoe to 1000 (fix: no mastery, damage stays; before: mastered)"
    R "item replace entity $P weapon.mainhand with minecraft:iron_hoe" >/dev/null
    L=$(M); R "nxile mastery testadd $P 1000" >/dev/null; sleep 1; g $L "\[mastery\]" 2
    R "item replace entity $P weapon.mainhand with minecraft:air" >/dev/null; sleep 1; echo "  $(at)" | tee -a $F
    t "6 death and respawn keep the bonuses, and respawn at full health (before: 20 of 20.5)"
    R "kill $P" >/dev/null; sleep 6; echo "  after respawn: $(at), health $(R "data get entity $P Health" | grep -oE "[0-9.]+f" | head -1)" | tee -a $F
    R "clear $P" "difficulty peaceful" "kill @e[type=minecraft:zombie,tag=g1z]" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== g1 finished";;
t1) # T1 trophies bound to their owner (Foolproof 17)
  V=A; N=6; export NOFIX=1 OUTPFX=t1-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/t1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  openb(){ L=$(M); R "nxile breach close $1" "nxile breach test $1 played" "nxile breach test $1 nocooldown" "nxile breach open $1" >/dev/null; W $L "portal for\|OPEN" 20; }
  HEAD='@e[type=minecraft:item,nbt={Item:{id:"minecraft:player_head"}},limit=1]'
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-t1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-t1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-t1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "clear $P" >/dev/null; sleep 3
    t "1 $P raids $OWN and $OWN kills them → the dropped head is bound to $OWN and marked a trophy (before: plain head)"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; openb $OWN
    L=$(M); R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4; g $L "entered" 1
    XYZ=$(R "data get entity $P Pos" | grep -o "\[.*\]" | tr -d '[]d,' ); read PX PY PZ <<< "$XYZ"; PX=${PX%.*}; PY=${PY%.*}; PZ=${PZ%.*}
    echo "  raider at $PX $PY $PZ" | tee -a $F; R "execute in $BOB run forceload add $PX $PZ" >/dev/null
    HEAD="@e[type=minecraft:item,x=$PX,y=$PY,z=$PZ,distance=..12,nbt={Item:{id:\"minecraft:player_head\"}},limit=1]"
    L=$(M); R "nxile breach testkill $P $OWN" | tr -d '\n' | cut -c1-160 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F; sleep 5; g $L "trophy\|died\|test kill" 3
    echo "  head data: $(R "execute in $BOB run data get entity $HEAD Item.components.\"minecraft:custom_data\"" | tr -d '\n' | cut -c1-220)" | tee -a $F
    t "2 $P (not the owner) stands on the head for 5 s → it stays on the ground (before: $P picks it up)"
    R "nxile breach close $OWN" >/dev/null; sleep 2
    R "execute in $BOB run tp $P $PX $PY $PZ" >/dev/null; sleep 6
    echo "  head on the ground: $(R "execute in $BOB if entity $HEAD" | tr -d '\n' | cut -c1-30)   heads on $P: $(R "clear $P minecraft:player_head 0" | tr -d '\n' | cut -c1-50)" | tee -a $F
    R "clear $P" >/dev/null
    t "3 fix check: $P carries a head bound to themself into a raid and dies → it comes back at the respawn (before the fix: dropped where only they could pick it up)"
    UI=$(python3 -c 'import uuid,sys;u=uuid.UUID(sys.argv[1]).int;print(",".join(str(((u>>s)&0xffffffff)-(1<<32) if (u>>s)&0x80000000 else (u>>s)&0xffffffff) for s in (96,64,32,0)))' "$(ou $P)")
    R "give $P minecraft:player_head[custom_data={nxile_bind:{bound:[I;$UI],bound_name:\"$P\"},nxile_trophy:1b}]" >/dev/null
    echo "  before the raid: $(R "clear $P minecraft:player_head 0" | tr -d '\n' | cut -c1-50)" | tee -a $F
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; openb $OWN
    L=$(M); R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4; g $L "entered" 1
    L=$(M); R "nxile breach testkill $P $OWN" | tr -d '\n' | cut -c1-160 | sed 's/^/  rcon: /' | tee -a $F; echo | tee -a $F; sleep 5; g $L "died\|test kill" 3
    echo "  after death + respawn: $(R "clear $P minecraft:player_head 0" | tr -d '\n' | cut -c1-50)" | tee -a $F
    R "nxile breach close $OWN" "clear $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  [ -n "$PX" ] && R "execute in $BOB run forceload remove $PX $PZ" >/dev/null
  down; log "=== t1 finished";;
h1) # Nexus Hall H1: a statue per player, plaque, rank pedestal, trophy shelf
  V=A; N=6; export NOFIX=1 OUTPFX=h1-; OWN=Zq9xNoAcct7; HV=nxile:haven
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P); UP=$(ou $P); UO=$(ou $OWN)
  up A 6 || exit $?
  F=$OUT/h1.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  ents(){ for k in armor_stand text_display item_display; do printf "%s %s  " $k "$(R "execute in $HV if entity @e[type=minecraft:$k,tag=nxile_statue_$1]" | grep -o "count: [0-9]*\|failed" | head -1)"; done; }
  openb(){ L=$(M); R "nxile breach close $1" "nxile breach test $1 played" "nxile breach test $1 nocooldown" "nxile breach open $1" >/dev/null; W $L "portal for\|OPEN" 20; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  t "1 place the Hall row in the Nexus (44 60 30, facing north) before $P joins → expect status 'placed'"
  R "execute in $HV run forceload add 0 16 48 40" >/dev/null; sleep 3
  R "execute in $HV run fill 0 59 16 48 59 40 minecraft:polished_deepslate" "execute in $HV run fill 0 60 16 48 66 40 minecraft:air" >/dev/null
  R "nxile hall set 44 60 30 north" >/dev/null; L=$(M); R "nxile hall status" >/dev/null; sleep 1; g $L "\[hall\]" 1
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-h1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-h1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-h1.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" >/dev/null; sleep 3
    t "2 $P joined → expect their statue: pedestal, armour stand, plaque (name, rank, level, raid record)"
    L=$(M); sleep 2; g $L "\[hall\]" 2; echo "  $P: $(ents $UP)" | tee -a $F
    echo "  plaque: $(R "execute in $HV run data get entity @e[type=minecraft:text_display,tag=nxile_statue_$UP,limit=1] text" | tr -d '\n' | cut -c1-400)" | tee -a $F
    echo "  pedestal: $(R "execute in $HV if block 44 60 30 minecraft:smooth_stone" | tr -d '\n') smooth stone (rank E) / iron (rank D) $(R "execute in $HV if block 44 60 30 minecraft:iron_block" | tr -d "\n")" | tee -a $F
    t "3 $P raids $OWN and $OWN kills them → expect a second statue ($OWN) with $P's head on its shelf"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; openb $OWN
    L=$(M); R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4; g $L "entered" 1
    R "execute in $BOB run spreadplayers 100010 2 0 2 false $P" >/dev/null; sleep 3
    L=$(M); R "nxile breach testkill $P $OWN" >/dev/null; sleep 5; g $L "trophy\|\[hall\]" 4
    echo "  $OWN: $(ents $UO)" | tee -a $F
    echo "  shelf head: $(R "execute in $HV run data get entity @e[type=minecraft:item_display,tag=nxile_statue_$UO,limit=1] item.components" | tr -d '\n' | cut -c1-200)" | tee -a $F
    R "nxile breach close $OWN" >/dev/null
    t "4 $P relogs (snapshot unchanged or changed) → expect still one figure, one plaque each (no doubles)"
    CL stop >/dev/null 2>&1; sleep 10
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-h1.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-h1.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-h1.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1
      echo "  $P: $(ents $UP)" | tee -a $F; echo "  $OWN: $(ents $UO)" | tee -a $F
      t "5 look at the row from the front → screenshot"
      R "execute in $HV run tp $P 40.5 60 22.5 0 5" "time set noon" >/dev/null; sleep 6; CL screenshot $OUT/h1-hall.png >/dev/null
      R "execute in $HV run tp $P 42 61 27.5 0 15" >/dev/null; sleep 4; CL screenshot $OUT/h1-hall-close.png >/dev/null
    fi
    t "6 move the row (20 60 20 facing south) → expect the old spot cleared, statues rebuilt at the new one"
    R "nxile hall set 20 60 20 south" >/dev/null; sleep 4
    echo "  old pedestal 44 60 30 now air: $(R "execute in $HV if block 44 60 30 minecraft:air" | tr -d '\n'); $P: $(ents $UP)" | tee -a $F
    L=$(M); R "nxile hall status" >/dev/null; sleep 1; g $L "\[hall\]" 1
    near(){ R "execute in $HV positioned $1 if entity @e[tag=nxile_statue,distance=..7]" | grep -o "count: [0-9]*\|failed" | head -1; }
    t "7 rebuild twice while nobody is in the Nexus (chunks not loaded), then visit → expect one figure each (before the fix: copies)"
    R "execute in $HV run forceload remove 0 16 48 40" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 40
    R "nxile hall rebuild" >/dev/null; sleep 15; R "nxile hall rebuild" >/dev/null; sleep 15
    R "execute in $HV run tp $P 20.5 60 14.5 0 0" >/dev/null; sleep 10
    echo "  $P: $(ents $UP)" | tee -a $F; echo "  $OWN: $(ents $UO)" | tee -a $F
    t "8 with nobody there, put the row on the floor (44 59 30), then move it away (20 60 20) and visit the old spot → expect nothing left there and the floor block back (before: leftovers, a hole)"
    R "execute in $HV run tp $P 44.5 60 24.5 0 0" >/dev/null; sleep 5; R "nxile hall set 44 59 30 north" >/dev/null; sleep 8
    echo "  on the floor: $P pedestal at 44 59 30 iron $(R "execute in $HV if block 44 59 30 minecraft:iron_block" | tr -d '\n')" | tee -a $F
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 40; R "nxile hall set 20 60 20 south" >/dev/null; sleep 15
    L=$(M); R "execute in $HV run tp $P 44.5 60 24.5 0 0" >/dev/null; sleep 10
    echo "  statue pieces near the old spot: $(near "44 60 30") (expect failed); floor 44 59 30 deepslate again: $(R "execute in $HV if block 44 59 30 minecraft:polished_deepslate" | tr -d '\n')" | tee -a $F
    g $L "stale" 2
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "execute in $HV run forceload remove 0 16 48 40" "difficulty normal" "gamerule doImmediateRespawn false" >/dev/null 2>&1
  down; log "=== h1 finished";;
b4) # Breaches B4: kill feed on the HUD (top right), raid trophy heads
  V=A; N=6; export NOFIX=1 OUTPFX=b4-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P); CLOG=$D/lclient/game/logs/latest.log
  up A 6 || exit $?
  F=$OUT/b4.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  gc(){ tail -n +$(( $1 + 1 )) $CLOG | grep -a "$2" | cut -c50-300 | head -${3:-6} | sed 's/^/  client: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  MC(){ wc -l < $CLOG; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  pos(){ R "data get entity $P Pos" | grep -o "\[.*\]" | head -1; }
  head_at(){ R "execute in $1 positioned $2 run data get entity @e[type=minecraft:item,limit=1,sort=nearest,distance=..6,nbt={Item:{id:\"minecraft:player_head\"}}] Item.components" | tr -d '\n' | cut -c1-400; }
  openb(){ L=$(M); R "nxile breach close $1" "nxile breach test $1 played" "nxile breach test $1 nocooldown" "nxile breach open $1" >/dev/null; W $L "portal for\|Breach opened\|OPEN" 20; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b4.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b4.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b4.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "effect clear $P" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 5
    t "1 a raider enters $OWN's Domain and the owner kills them → expect a kill line on the client HUD, $P's head at the death spot (named, taken by $OWN)"
    openb $OWN; L=$(M); R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4; g $L "entered" 1
    R "execute in $BOB run spreadplayers 100010 2 0 2 false $P" "effect give $P minecraft:resistance 30 4 true" >/dev/null; sleep 3
    DP=$(R "data get entity $P Pos" | grep -o "\[.*\]" | tr -d '[]d' | tr ',' ' '); read DX DY DZ <<< "$DP"; echo "  death spot $DX $DY $DZ" | tee -a $F
    R "execute in $BOB run forceload add ${DX%.*} ${DZ%.*}" >/dev/null; L=$(M); LC=$(MC); R "nxile breach testkill $P $OWN" >/dev/null; sleep 5; CL screenshot $OUT/b4-feed-kill.png >/dev/null
    g $L "raid-hud\|trophy" 3; gc $LC "hud-feed" 2
    echo "  head item: $(head_at $BOB "$DX $DY $DZ")" | tee -a $F
    R "execute in $BOB run forceload remove ${DX%.*} ${DZ%.*}" >/dev/null
    t "2 $P's own Domain is Breached and $OWN, who is NOT raiding it, kills $P there → expect a kill line, no head (before the fix: a head)"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; openb $P
    DP=$(R "data get entity $P Pos" | grep -o "\[.*\]" | tr -d '[]d' | tr ',' ' '); read DX DY DZ <<< "$DP"; echo "  death spot $DX $DY $DZ" | tee -a $F
    R "execute in $MINE run forceload add ${DX%.*} ${DZ%.*}" >/dev/null; L=$(M); LC=$(MC); R "nxile breach testkill $P $OWN" >/dev/null; sleep 4
    g $L "raid-hud\|trophy\|owner) died" 3; gc $LC "hud-feed" 2
    echo "  head item: $(head_at $MINE "$DX $DY $DZ")" | tee -a $F
    R "execute in $MINE run forceload remove ${DX%.*} ${DZ%.*}" "execute in $MINE run kill @e[type=minecraft:item,distance=..8,x=${DX%.*},y=${DY%.*},z=${DZ%.*}]" "nxile breach close $P" >/dev/null
    t "3 only a bad potion icon showing, the raider (7 diamonds, 5 bread, a worn chestplate, the Blade) gets out → expect 'got out with 12 items' (before: 14) under the icon row (before: on it)"
    R "clear $P" "give $P minecraft:diamond 7" "give $P minecraft:bread 5" "item replace entity $P armor.chest with minecraft:iron_chestplate" "nxile blade $P" >/dev/null
    openb $OWN; L=$(M); R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4; g $L "entered" 1
    R "effect clear $P" "effect give $P minecraft:slowness 60 0" >/dev/null; sleep 2
    L=$(M); LC=$(MC); R "nxile breach close $OWN" >/dev/null; sleep 2; CL screenshot $OUT/b4-feed-out.png >/dev/null; sleep 2
    g $L "raid-hud\|left 8854" 2; gc $LC "hud-feed" 2
    t "4 a raider dies with no killer (/kill) → expect a skull line, no head"
    R "effect clear $P" >/dev/null; openb $OWN; R "nxile breach test $OWN skipprep" "nxile breach testenter $P $OWN" >/dev/null; sleep 4
    L=$(M); LC=$(MC); R "kill $P" >/dev/null; sleep 4; g $L "raid-hud\|trophy" 2; gc $LC "hud-feed" 1; R "nxile breach close $OWN" >/dev/null
    t "5 four lines at once → expect all 4 on the client, newest (the kill) on top"
    sleep 9; LC=$(MC); R "nxile breach testfeed Kaito Mira" >/dev/null; sleep 1
    CL screenshot $OUT/b4-feed-stack.png >/dev/null; gc $LC "hud-feed" 5
    R "effect clear $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "nxile breach close $P" "difficulty normal" "gamerule doImmediateRespawn false" >/dev/null 2>&1
  down; log "=== b4 finished";;
b3b) # Breaches B3b: claims vs raiders, raider steals a Rift, pets flee, the vault
  V=A; N=6; export NOFIX=1 OUTPFX=b3b-; OWN=Zq9xNoAcct7
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  ia(){ python3 -c 'import uuid,sys,struct;b=uuid.UUID(sys.argv[1]).bytes;print("[I;"+",".join(str(x) for x in struct.unpack(">4i",b))+"]")' "$1"; }
  BOB=nxile:domain/$(ou $OWN); MINE=nxile:domain/$(ou $P)
  up A 6 || exit $?
  F=$OUT/b3b.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  pos(){ R "data get entity $P Pos" | grep -o "\[.*\]" | head -1; }
  dimof(){ R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1; }
  cnt(){ local n; n=$(R "clear $P $1 0" | grep -o "Found [0-9]*" | grep -o "[0-9]*"); echo ${n:-0}; }
  openb(){ L=$(M); R "nxile breach close $OWN" "nxile breach test $OWN played" "nxile breach test $OWN nocooldown" "nxile breach open $OWN" >/dev/null
    W $L "portal for $P at" 40; PL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "portal for $P at" | tail -1 | sed 's/.*portal for [^ ]* at //'); read PD PX PY PZ <<< "$PL"
    AL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "anchor marker at" | tail -1 | sed 's/.*anchor marker at //'); read AX AY AZ <<< "$AL"; }
  face(){ R "execute in $PD run fill $(( PX - 1 )) $PY $(( PZ - 3 )) $(( PX + 1 )) $(( PY + 2 )) $(( PZ - 1 )) minecraft:air" "execute in $PD run tp $P $(python3 -c "print($PX+0.5, $PY, $PZ-1.5)") 0 15" >/dev/null; sleep 3; }
  rc(){ CL click 640 360 --no-move --button right >/dev/null; sleep 3; }
  enter(){ openb; R "nxile breach test $OWN skipprep" >/dev/null; face; L=$(M); rc
    if ! tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "$P entered"; then face; rc; fi; if ! tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "$P entered"; then echo "  (portal click missed twice: entering by command)" | tee -a $F; R "nxile breach testenter $P $OWN" >/dev/null; sleep 3; fi; g $L "refused\|entered" 2; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" "gamerule doImmediateRespawn true" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b3b.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b3b.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b3b.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 5
    R "execute in $MINE run nxile breach testunclaim -49900 -50000" "execute in $MINE run nxile breach testunclaim -49990 -49992" \
      "execute in $MINE run kill @e[type=minecraft:donkey]" "execute in $BOB run forceload add 100010 2" >/dev/null; sleep 2
    R "execute in $BOB run kill @e[type=minecraft:donkey,x=100010,y=63,z=2,distance=..30]" "execute in $BOB run kill @e[type=minecraft:item,x=100010,y=63,z=2,distance=..30]" "execute in $BOB run forceload remove 100010 2" >/dev/null
    t "0 control: in their own Domain, not raiding, DomTest places dirt on a chunk claimed by $OWN → expect refused by the claim"
    R "execute in $MINE run tp $P -49990.5 120 -49990.5" >/dev/null; sleep 4
    R "execute in $MINE run fill -49992 119 -49996 -49988 119 -49988 minecraft:stone" "execute in $MINE run fill -49992 120 -49996 -49988 124 -49988 minecraft:air" >/dev/null
    echo "  $(R "execute in $MINE run nxile breach testclaimhere $OWN -49990 -49992" | tr -d '\n')" | tee -a $F
    R "execute in $MINE run tp $P -49989.5 120 -49989.5 180 45" "clear $P" "give $P minecraft:dirt 4" >/dev/null; sleep 3; rc
    echo "  dirt placed on $OWN's claim (not raiding): $(R "execute in $MINE if block -49990 120 -49991 minecraft:dirt" | tr -d '\n'), on $(R "execute in $MINE if block -49990 120 -49992 minecraft:dirt" | tr -d '\n') (expect both failed)" | tee -a $F
    R "execute in $MINE run fill -49972 119 -49996 -49968 119 -49988 minecraft:stone" "execute in $MINE run fill -49972 120 -49996 -49968 124 -49988 minecraft:air" "execute in $MINE run tp $P -49969.5 120 -49989.5 180 45" >/dev/null; sleep 3; rc
    echo "  unclaimed spot, same aim: dirt placed $(R "execute in $MINE if block -49970 120 -49992 minecraft:dirt" | tr -d '\n') (expect passed)" | tee -a $F
    t "1 claims: the owner's claimed chunk 10 blocks from the spawn; the raider places dirt there → expect placed (full pass)"
    enter; R "execute in $BOB run tp $P 100005.5 90 0.5" >/dev/null; sleep 4
    R "execute in $BOB run fill 100008 62 -1 100012 62 4 minecraft:stone" "execute in $BOB run fill 100008 63 -1 100012 66 4 minecraft:air" >/dev/null
    L=$(M); echo "  $(R "nxile breach testclaim $OWN 100010 0" | tr -d '\n')" | tee -a $F
    R "execute in $BOB run tp $P 100010.5 63 2.5 180 45" "clear $P" "give $P minecraft:dirt 4" >/dev/null; sleep 3; rc; g $L "full pass\|test claim" 3
    echo "  dirt placed in the claim: $(R "execute in $BOB if block 100010 63 0 minecraft:dirt" | tr -d '\n')" | tee -a $F
    t "2 the raider dies with a chested donkey beside them → expect its gear dropped, the donkey at their own Domain spawn"
    R "execute in $BOB run summon minecraft:donkey 100011.5 63 3.5 {Tame:1b,ChestedHorse:1b,Owner:$(ia $(ou $P)),SaddleItem:{id:\"minecraft:saddle\",count:1},Items:[{Slot:2b,id:\"minecraft:diamond\",count:3}]}" "execute in $BOB run forceload add 100010 2" >/dev/null; sleep 2
    echo "  donkeys owned here before: $(R "execute in $BOB if entity @e[type=minecraft:donkey,x=100010,y=63,z=2,distance=..8]" | tr -d '\n')" | tee -a $F
    L=$(M); R "nxile breach testkill $P $OWN" >/dev/null; sleep 5; g $L "pet\|raider) died" 3
    echo "  donkeys left here: $(R "execute in $BOB if entity @e[type=minecraft:donkey,x=100010,y=63,z=2,distance=..8]" | tr -d '\n'); at home (tame, chest gone): $(R "execute in $MINE if entity @e[type=minecraft:donkey,nbt={Tame:1b,ChestedHorse:0b},x=-50000,y=100,z=-50000,distance=..200]" | tr -d '\n'); saddled at home (expect failed): $(R "execute in $MINE if entity @e[type=minecraft:donkey,nbt={SaddleItem:{id:\"minecraft:saddle\"}},x=-50000,y=100,z=-50000,distance=..200]" | tr -d '\n')" | tee -a $F
    echo "  items near the death spot: $(R "execute in $BOB as @e[type=item,x=100010,y=63,z=2,distance=..8] run data get entity @s Item.id" | tr '\n' ' ' | grep -o 'minecraft:[a-z_]*' | sort | uniq -c | tr '\n' ' ')" | tee -a $F
    R "execute in $BOB run forceload remove 100010 2" >/dev/null
    t "3 a raider steals a Rift in the Domain (Instability set to 3) → expect in and out of the room, Instability 2, raid still on"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; enter
    R "nxile breach instability $OWN 3" "difficulty easy" "effect give $P minecraft:resistance 600 4 true" "effect give $P minecraft:regeneration 600 4 true" >/dev/null
    L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 6; g $L "Rift of\|refused" 2
    for i in $(seq 1 40); do R "execute in nxile:rifts run kill @e[type=!minecraft:player,type=!minecraft:item,type=!minecraft:experience_orb,type=!minecraft:interaction,type=!minecraft:text_display,type=!minecraft:block_display,type=!minecraft:item_display,type=!minecraft:marker,type=!minecraft:armor_stand]" >/dev/null; sleep 3
      tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "cleared a Rift" && break; done
    g $L "cleared a Rift\|stole" 2; sleep 5; R "execute as $P run nxile rift leave" >/dev/null; W $L "comes back from" 20; g $L "comes back from\|left 8854" 2
    echo "  now in $(dimof); still raiding: $(R "nxile breach status $OWN" | tr -d '\n' | cut -c1-160)" | tee -a $F
    t "3b log out inside a stolen Rift, away past the grace (5 s) → expect dropped where the rift sends them back, out (before: no penalty)"
    R "nxile breach close $OWN" >/dev/null; sleep 3; R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; enter
    R "nxile breach grace 5" "effect give $P minecraft:resistance 600 4 true" "give $P minecraft:gold_ingot 4" >/dev/null; L=$(M); R "nxile breach testrift $P" >/dev/null; sleep 6; g $L "Rift of" 1
    L=$(M); CL stop >/dev/null 2>&1; sleep 15
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b3b.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b3b.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b3b.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1; g $L "away\|left 8854\|comes back" 4; echo "  after relog in $(dimof); gold carried: $(cnt minecraft:gold_ingot)" | tee -a $F
    fi
    R "nxile breach grace 120" "difficulty peaceful" "nxile breach close $OWN" >/dev/null; sleep 3
    t "4 the vault: in own Domain near spawn (no claims) → opens; put 3 emeralds in; 6 chunks out → refused"
    R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" "clear $P" "give $P minecraft:emerald 3" >/dev/null; sleep 4
    L=$(M); R "execute as $P run nxile vault" >/dev/null; sleep 2; R "nxile breach vaultput $P" >/dev/null; sleep 1; g $L "vault\]" 3; CL screenshot $OUT/b3b-vault.png >/dev/null
    CL key Escape >/dev/null; echo "  emeralds carried after the put: $(cnt minecraft:emerald)" | tee -a $F
    L=$(M); R "execute in $MINE run spreadplayers -49900 -50000 0 1 false $P" "execute as $P run nxile vault" >/dev/null; sleep 2; g $L "vault\]" 2
    t "5 after a relog the vault still holds them; once a chunk is claimed elsewhere the spawn area no longer counts, the claim does"
    CL stop >/dev/null 2>&1; sleep 10
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b3b.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b3b.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b3b.txt 2>&1; then
      sleep 20; CL wait-ready --settle 5 >/dev/null 2>&1
      L=$(M); R "execute in $MINE run spreadplayers -50000 -50000 0 4 false $P" >/dev/null; sleep 4; R "execute as $P run nxile vault" >/dev/null; sleep 2; CL key Escape >/dev/null; g $L "vault\]" 2
      R "nxile breach testclaim $P -49900 -50000" >/dev/null; L=$(M); R "execute as $P run nxile vault" >/dev/null; sleep 2; CL key Escape >/dev/null; g $L "vault\]" 2
      R "execute in $MINE run spreadplayers -49900 -50000 0 1 false $P" >/dev/null; sleep 2; L=$(M); R "execute as $P run nxile vault" >/dev/null; sleep 2; CL key Escape >/dev/null; g $L "vault\]" 2
      t "5b open the vault in the claim, walk 12 chunks away with it open, put an item → expect the menu closed (before: still works)"
      R "give $P minecraft:emerald 2" >/dev/null; R "execute as $P run nxile vault" >/dev/null; sleep 2; R "execute in $MINE run spreadplayers -49700 -50000 0 1 false $P" >/dev/null; sleep 3
      echo "  put after walking away: $(R "nxile breach vaultput $P" | tr -d '\n' | cut -c1-60) (expect no vault open)" | tee -a $F; CL key Escape >/dev/null
    fi
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "chunky cancel" "difficulty normal" "gamerule doImmediateRespawn false" >/dev/null 2>&1
  down; log "=== b3b finished";;
b2fix) # B2 review fixes, once per jar (TAG): (2) an old Breach's portal must not let anyone in; (3) deleting a Domain
  # sends its raiders back; (7) a raider who logs out comes back where they entered from
  V=A; N=6; export NOFIX=1 OUTPFX=b2-; OWN=B2Own${TAG:-x}; DEL=B2Del${TAG:-x}   # spawns on land (P4 scout picks): OX OZ, DX DZ
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  up A 6 || exit $?
  F=$OUT/b2fix-${TAG:-x}.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-300 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  M(){ wc -l < $SRV/logs/latest.log; }
  W(){ for i in $(seq 1 ${3:-30}); do sleep 2; tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -aq "$2" && return 0; done; return 1; }
  pos(){ R "data get entity $P Pos" | grep -o "\[.*\]" | head -1; }
  dimof(){ R "execute as $P run data get entity @s Dimension" | grep -o '"[^"]*"' | tail -1; }
  openb(){ L=$(M); R "nxile breach close $1" "nxile breach test $1 played" "nxile breach test $1 nocooldown" "nxile breach open $1" >/dev/null
    W $L "portal for $P at" 40; PL=$(tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "portal for $P at" | tail -1 | sed 's/.*portal for [^ ]* at //'); read PD PX PY PZ <<< "$PL"; }
  face(){ R "execute in $PD run fill $(( PX - 1 )) $PY $(( PZ - 3 )) $(( PX + 1 )) $(( PY + 2 )) $(( PZ - 1 )) minecraft:air" "execute in $PD run tp $P $(python3 -c "print($PX+0.5, $PY, $PZ-1.5)") 0 15" >/dev/null; sleep 4; }
  rc(){ CL click 640 360 --no-move --button right >/dev/null; sleep 3; }
  R "deop $P" "nxile domain enable" "nxile rift auto off" "difficulty peaceful" >/dev/null
  R "nxile domain assign $OWN $OX $OZ" "nxile domain assign $DEL $DX $DZ" | sed 's/^/  /' | tee -a $F
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-b2fix.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b2fix.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b2fix.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode survival $P" "execute in nxile:domain/$(ou $P) run spreadplayers -50000 -50000 0 8 false $P" >/dev/null; sleep 5   # start in their own Domain
    t "2 portal of Breach A, raider walks 3000 away (portal unloads), A closes, Breach B opens; right-click A's old portal → expect refused 'closed' (before: entered)"
    openb $OWN; OD=$PD; OX=$PX; OY=$PY; OZ=$PZ; echo "  old portal $OD $OX $OY $OZ" | tee -a $F
    R "execute in $OD run tp $P $(( OX + 3000 )) 200 $OZ" >/dev/null; sleep 20
    R "nxile breach close $OWN" >/dev/null; sleep 3; openb $OWN; R "nxile breach test $OWN skipprep" >/dev/null
    PD=$OD; PX=$OX; PY=$OY; PZ=$OZ; face; L=$(M); rc; g $L "refused\|entered" 2; echo "  in $(dimof)" | tee -a $F
    R "nxile breach close $OWN" >/dev/null; sleep 4
    t "3 a raider inside $DEL's Domain when it is deleted → expect sent back out (before: kept inside)"
    openb $DEL; R "nxile breach test $DEL skipprep" >/dev/null; face; L=$(M); rc; g $L "entered" 1
    L=$(M); R "nxile domain delete $DEL confirm" >/dev/null; sleep 15; g $L "left \|refused\|deleted" 4; echo "  in $(dimof) at $(pos)" | tee -a $F
    t "7 a raider logs out inside and back in → expect back at the portal they used (before: elsewhere, e.g. the Nexus)"
    openb $OWN; R "nxile breach test $OWN skipprep" >/dev/null; face; echo "  entered from $PD $PX $(( PZ - 3 ))" | tee -a $F; L=$(M); rc; g $L "entered" 1
    CL stop >/dev/null 2>&1; sleep 10
    if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G >> $OUT/client-b2fix.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-b2fix.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-b2fix.txt 2>&1; then
      sleep 20; g $L "left \|logged out\|evict" 4; echo "  after relog in $(dimof) at $(pos)" | tee -a $F
    fi
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile breach close $OWN" "chunky cancel" "difficulty normal" >/dev/null 2>&1
  down; log "=== b2fix finished";;
scoutshots) # P4: an in-game look at each top scout pick (overworld = same terrain as a Domain there); PICKS="label:x:z ..."
  V=A; N=6; export NOFIX=1 OUTPFX=p4-
  up A 6 || exit $?
  F=$OUT/scoutshots.txt; : > $F; mkdir -p $OUT/shots
  R "nxile domain disable" "op $P" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-shots.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-shots.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-shots.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1; R "gamemode spectator $P" "time set 6000" "weather clear" "gamerule doDaylightCycle false" >/dev/null
    for pk in $PICKS; do IFS=: read lb x z <<< "$pk"
      R "execute in minecraft:overworld run tp $P $((x - 60)) 150 $((z + 60)) -135 25" >/dev/null; sleep 50   # from the south-west, looking at the pick
      CL screenshot $OUT/shots/$lb.png >/dev/null; echo "  $lb at $x $z: $(ls $OUT/shots/$lb.png 2>/dev/null)" | tee -a $F
    done
    R "gamerule doDaylightCycle true" "gamemode survival $P" "deop $P" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile domain enable" >/dev/null; down; log "=== scoutshots finished";;
admin) # P4 admin tools on fresh offline owners far from the others: pregen (Chunky), backup, stats, move, delete; restart
  V=A; N=6; export NOFIX=1 OUTPFX=p4-; A1=P4Ada; A2=P4Bee
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  up A 6 || exit $?
  F=$OUT/admin.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  U1=$(ou $A1); U2=$(ou $A2); DIR1=$SRV/$W/dimensions/nxile/domain/$U1; DIR2=$SRV/$W/dimensions/nxile/domain/$U2
  wl(){ local L=$1 pat=$2 n=${3:-60}; for i in $(seq 1 $n); do sleep 5; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "$pat" && break; done
        tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -a "$pat\|\[domain\] \(pregen\|backup\|stats\|deleted\|moved\)" | cut -c60-300 | head -12 | sed 's/^/  log: /' | tee -a $F; }
  R "nxile domain enable" "nxile domain pregen cancel" >/dev/null
  t "1 two fresh Domains far out"; R "nxile domain assign $A1 400000 400000" "nxile domain assign $A2 400000 -400000" | sed 's/^/  /' | tee -a $F
  t "2 pregen $A1 radius 160 → expect 'started' then 'finished', and the chunk count up in stats"
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain pregen $A1 160" "nxile domain pregen status" | sed 's/^/  /' | tee -a $F
  wl $L "pregen finished" 120
  t "3 stats"; L=$(wc -l < $SRV/logs/latest.log); R "nxile domain stats" >/dev/null; wl $L "stats total on disk" 12
  t "4 backup $A1 → a zip in backups/domains with the region files"
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain backup $A1" >/dev/null; wl $L "backup of" 24
  Z=$(ls -t $SRV/backups/domains/$A1-*.zip 2>/dev/null | head -1); echo "  zip: $Z $(python3 -c 'import zipfile,sys;z=zipfile.ZipFile(sys.argv[1]);n=z.namelist();print(len(n),"entries,",sum(1 for x in n if x.endswith(".mca")),"region files,","domain-entry.snbt" in n)' $Z 2>&1)" | tee -a $F
  t "5 move $A1 without confirm (summary only), then a clash with $A2, then with confirm"
  R "nxile domain move $A1 400000 440000" "nxile domain move $A1 400000 -390000 confirm" | cut -c1-220 | sed 's/^/  /' | tee -a $F
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain move $A1 400000 440000 confirm" >/dev/null; wl $L "moved " 24
  R "nxile domain list" | cut -c1-300 | sed 's/^/  /' | tee -a $F
  t "6 delete $A2 without confirm (summary), with confirm; folder still there until the restart"
  R "execute in nxile:domain/$U2 run forceload add 400000 -400000" >/dev/null; sleep 5; R "execute in nxile:domain/$U2 run forceload remove 400000 -400000" "save-all flush" >/dev/null; sleep 3
  R "nxile domain delete $A2" | cut -c1-260 | sed 's/^/  /' | tee -a $F
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain delete $A2 confirm" >/dev/null; wl $L "deleted " 24
  echo "  folder of $A2 before restart: $([ -d $DIR2 ] && echo present || echo gone)" | tee -a $F
  t "7 pregen $A1 radius 640 (new spawn), restart while it runs → expect it to go on after the restart and finish"
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain pregen $A1 640" >/dev/null; wl $L "pregen of .* started" 12; sleep 40
  R "nxile domain pregen status" | sed 's/^/  /' | tee -a $F
  down; up A 6 || exit $?
  L=$(grep -an "Done (" $SRV/logs/latest.log | head -1 | cut -d: -f1)
  grep -a "removed the folder\|rebuilt" $SRV/logs/latest.log | cut -c60-240 | sed 's/^/  log: /' | tee -a $F
  echo "  folder of $A2 after restart: $([ -d $DIR2 ] && echo present || echo gone)" | tee -a $F
  L=$(wc -l < $SRV/logs/latest.log); wl $L "pregen finished" 180
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain stats" >/dev/null; wl $L "stats total on disk" 12
  R "nxile domain pregen cancel" >/dev/null
  down; log "=== admin finished";;
admin2) # P4 review blockers, once per jar: (8) a player joining pauses the pregen, which must go on after they leave
  # (before: the pause counted as "finished"); (9) a stop during a delete's backup keeps the Domain (before: folder wiped)
  V=A; N=6; export NOFIX=1 OUTPFX=p4-; A3=P4Cal${TAG:-x}
  ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
  up A 6 || exit $?
  F=$OUT/admin2-${TAG:-x}.txt; : > $F; t(){ echo "## $*" | tee -a $F; }
  U3=$(ou $A3); DIR3=$SRV/$W/dimensions/nxile/domain/$U3
  g(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-260 | head -${3:-6} | sed 's/^/  log: /' | tee -a $F; }
  R "nxile domain enable" "nxile domain pregen cancel" >/dev/null
  R "nxile domain assign $A3 ${A3X:-420000} 420000" | sed 's/^/  /' | tee -a $F
  t "8 pregen r1200 starts; a player joins → expect 'paused' and no 'finished'; they leave → expect 'continued'"
  L=$(wc -l < $SRV/logs/latest.log); R "nxile domain pregen $A3 1200" >/dev/null
  for i in $(seq 1 12); do sleep 5; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "pregen of .* started" && break; done; sleep 20
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-admin2.txt 2>&1 && CL wait-joined --timeout 900 >> $OUT/client-admin2.txt 2>&1; then
    sleep 45; R "nxile domain pregen status" | sed 's/^/  /' | tee -a $F
    CL stop >/dev/null 2>&1; sleep 30
    R "nxile domain pregen status" | sed 's/^/  /' | tee -a $F
  else echo "  client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  g $L "pregen\|Task \(paused\|stopped\)" 10
  t "9 delete $A3 confirm and stop at once → after the restart expect the entry AND the folder (before: folder removed, entry kept)"
  R "nxile domain pregen cancel" >/dev/null; sleep 3
  echo "  folder before: $(du -sm $DIR3 2>/dev/null | cut -f1) MB" | tee -a $F
  R "nxile domain delete $A3 confirm" "stop" >/dev/null; sleep 20
  down; up A 6 || exit $?
  grep -a "removed the folder\|marked deleted\|rebuilt" $SRV/logs/latest.log | cut -c60-240 | sed 's/^/  log: /' | tee -a $F
  R "nxile domain list" | grep -o "$U3[^ ]*" | sed 's/^/  entry: /' | tee -a $F
  echo "  folder after restart: $(du -sm $DIR3 2>/dev/null | cut -f1) MB (empty = gone)" | tee -a $F
  down; log "=== admin2 finished";;
p2ore) # P2b: ancient debris only below. Counts debris in the same fresh 4x4 chunks of each layer (replaced by barrier to count)
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  up A 6 || exit $?
  F=$OUT/p2ore.txt; : > $F; A0=${ORE_AT:-3008}; A1=$((A0+63))
  grep -a "nether-layers" $SRV/logs/latest.log | cut -c60-220 | tee -a $F
  for d in minecraft:the_nether nxile:lower_nether nxile:abyss; do R "execute in $d run forceload add $A0 $A0 $A1 $A1" >/dev/null; done
  sleep 90
  for d in minecraft:the_nether nxile:lower_nether nxile:abyss; do
    n=0; bad=0
    for y in $(seq 0 8 248); do
      o=$(R "execute in $d run fill $A0 $y $A0 $A1 $((y+7)) $A1 minecraft:barrier replace minecraft:ancient_debris")
      case "$o" in *"Successfully filled"*) n=$((n + $(echo "$o" | grep -o '[0-9]* block' | grep -o '[0-9]*')));; *"not loaded"*|*"out of the world"*) bad=$((bad+1));; esac
    done
    echo "$d ancient_debris in 4x4 chunks: $n (slices not loaded/outside: $bad)" | tee -a $F
    R "execute in $d run forceload remove all" >/dev/null
  done
  down; log "=== p2ore finished";;
p2dbg) # P2 diagnosis: why a command-built Upper Nether portal never sends the player anywhere
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  up A 6 || exit $?
  F=$OUT/p2dbg.txt; : > $F
  R "deop $P" "nxile domain enable" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p2d.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p2d.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p2d.txt 2>&1; then
    R "gamemode survival $P" "effect give $P minecraft:fire_resistance 1000" "effect give $P minecraft:resistance 1000 4" "nxile level $P 10" "difficulty peaceful" > /dev/null
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "execute in minecraft:the_nether run forceload add -630 -630 -610 -610" "execute in minecraft:the_nether run tp $P -618.5 61 -618.5" >/dev/null; sleep 20
    R "execute in minecraft:the_nether run tp $P -618.5 61 -619.5" >/dev/null; sleep 10
    for q in "data get entity $P PortalCooldown" "data get entity $P RootVehicle" "data get entity $P Pos" "execute in minecraft:the_nether run data get block -619 62 -620" \
      "execute in minecraft:the_nether if block -619 61 -620 minecraft:nether_portal" "execute in minecraft:the_nether if block -618 61 -620 minecraft:nether_portal" "gamerule playersNetherPortalDefaultDelay"; do
      echo "> $q" | tee -a $F; R "$q" | cut -c1-300 | tee -a $F; done
    CL screenshot $OUT/p2-dbg-in-portal.png >/dev/null; sleep 30
    R "nxile domain who $P" | sed 's/; own Domain.*//' | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "execute in minecraft:the_nether run forceload remove all" >/dev/null
  down; log "=== p2dbg finished";;
p2seal) # P2: Layer Seals between the Upper Nether, Lower Nether and Abyss, with the rank gates (Lower B, Abyss S)
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  up A 6 || exit $?
  F=$OUT/p2seal.txt; : > $F; X=-640; Z=-640
  t(){ echo "## $*" | tee -a $F; }
  who(){ sleep ${1:-3}; R "nxile domain who $P" | sed 's/; own Domain.*//' | tee -a $F; R "execute as $P at $P if block ~ ~-1 ~ nxile:layer_seal" | sed 's/^/seal under feet: /' | tee -a $F; }
  use(){ R "ride $P dismount" >/dev/null 2>&1; sleep 3; CL click 640 360 --no-move --button right ${1:-} >/dev/null; }
  grep -a "layer_seal\|biome_modifier" $SRV/logs/latest.log | grep -ai "error\|fail" | cut -c1-200 | tee -a $F
  R "deop $P" "nxile domain enable" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p2s.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p2s.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p2s.txt 2>&1; then
    R "gamemode survival $P" "effect give $P minecraft:fire_resistance 1000" "effect give $P minecraft:resistance 1000 4" "item replace entity $P weapon.mainhand with air" "item replace entity $P weapon.offhand with air" "nxile level $P 10" "difficulty peaceful" > /dev/null   # RankLocks: the Nether needs D
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "execute in minecraft:the_nether run tp $P $X 100 $Z 0 90" >/dev/null; sleep 10
    R "execute in minecraft:the_nether run fill $((X-2)) 99 $((Z-2)) $((X+2)) 104 $((Z+2)) minecraft:air" "execute in minecraft:the_nether run fill $((X-2)) 99 $((Z-2)) $((X+2)) 99 $((Z+2)) minecraft:barrier" \
      "execute in minecraft:the_nether run setblock $X 99 $Z nxile:layer_seal" "execute in minecraft:the_nether run tp $P $X 100 $Z 0 90" >/dev/null
    t "1 rank E uses the seal → expect still the_nether (refused)"; R "nxile level $P 5" >/dev/null; use; who
    CL screenshot $OUT/p2-seal-refused.png >/dev/null
    t "2 rank B → expect nxile:lower_nether near $X $Z, on a seal"; R "nxile level $P 30" >/dev/null; use; who 8
    t "3 rank B in the Lower Nether → expect refused (Abyss needs S)"; use; who
    t "4 rank S → expect nxile:abyss, on a seal"; R "nxile level $P 50" >/dev/null; use; who 8
    CL screenshot $OUT/p2-seal-abyss.png >/dev/null
    t "5 sneak-use → expect nxile:lower_nether"; use --shift; who 8
    t "7 the worldgen feature parses and places (expect a placed-feature message, not an error)"; R "execute as $P at $P run place feature nxile:layer_seal ~4 ~ ~4" | tee -a $F
    t "6 sneak-use holding a torch in the offhand → expect minecraft:the_nether"; R "item replace entity $P weapon.offhand with minecraft:torch" >/dev/null; use --shift; who 8
    R "item replace entity $P weapon.offhand with air" >/dev/null
    N1="execute in minecraft:the_nether run"; L1="execute in nxile:lower_nether run"; X2=-700; X3=-760
    # 8: a low seal (y 30) with a carved ledge under the roof in the same column; top-down arrival used to pick the ledge
    R "$N1 fill $((X2-2)) 30 $((Z-2)) $((X2+2)) 35 $((Z+2)) minecraft:air" "$N1 fill $((X2-2)) 30 $((Z-2)) $((X2+2)) 30 $((Z+2)) minecraft:barrier" "$N1 setblock $X2 30 $Z nxile:layer_seal" \
      "$N1 fill $((X2-1)) 115 $((Z-1)) $((X2+1)) 122 $((Z+1)) minecraft:air" "$N1 fill $((X2-1)) 114 $((Z-1)) $((X2+1)) 114 $((Z+1)) minecraft:netherrack" "$N1 tp $P $X2 31 $Z 0 90" >/dev/null
    t "8 down from a low seal and back up → expect minecraft:the_nether at $X2 31 $Z (the seal you came from), ledge at y 114 untouched"
    use; who 8; use --shift; who 8; R "execute in minecraft:the_nether if block $X2 114 $Z minecraft:netherrack" | sed 's/^/ledge untouched: /' | tee -a $F
    # 9: the only spot in the arrival column (under the roof) stands on a barrel; a seal used to replace it, contents and all
    R "$N1 fill $((X3-1)) 115 $((Z-1)) $((X3+1)) 122 $((Z+1)) minecraft:air" "$N1 fill $((X3-1)) 114 $((Z-1)) $((X3+1)) 114 $((Z+1)) minecraft:barrel" \
      "$N1 setblock $X3 113 $Z minecraft:netherrack" "$L1 tp $P $X3 61 $Z 0 90" >/dev/null; sleep 10
    R "$L1 fill $((X3-2)) 60 $((Z-2)) $((X3+2)) 64 $((Z+2)) minecraft:air" "$L1 fill $((X3-2)) 60 $((Z-2)) $((X3+2)) 60 $((Z+2)) minecraft:barrier" "$L1 setblock $X3 60 $Z nxile:layer_seal" "$L1 tp $P $X3 61 $Z 0 90" >/dev/null
    t "9 climb into a column whose top spot stands on a barrel → expect minecraft:the_nether, barrel at $X3 114 $Z kept"
    use --shift; who 8; R "execute in minecraft:the_nether if block $X3 114 $Z minecraft:barrel" | sed 's/^/barrel kept: /' | tee -a $F
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; log "=== p2seal finished";;
p2pack) # P2: the deep layers come from the mod's in-memory pack (built from the installed Incendium), not a world datapack
  V=A; N=6; export NOFIX=1 OUTPFX=p2-; F=$D/out/p2-A6/p2pack.txt; mkdir -p $D/out/p2-A6
  [ -d $D/srvA/w6/datapacks/dp ] && mv $D/srvA/w6/datapacks/dp $D/p0/w6-dp-moved   # the P0 copy would shadow the runtime pack
  up A 6 || exit $?; : > $F
  grep -a "\[nether-layers\]" $SRV/logs/latest.log | cut -c1-200 | tee -a $F
  R "datapack list enabled" | tr ',' '\n' | grep -i "nether_layers" | tee -a $F
  R "nxile domain compare nxile:lower_nether minecraft:the_nether 0 0 2" "nxile domain compare nxile:abyss nxile:lower_nether 0 0 2" "nxile domain compare nxile:abyss minecraft:the_nether 0 0 2" | tee -a $F
  down; log "=== p2pack finished";;
p0border) # P0: a client in Domain b sees the Domain's border (west edge x 40000), not the overworld's. TAG names the shot.
  V=A; N=6; export NOFIX=1 OUTPFX=p0-; DB=nxile:domain/b
  up A 6 || exit $?
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-border.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-border.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-border.txt 2>&1; then
    R "op $P" "gamemode spectator $P" "nxile domain tp b $P" "time set 6000" "weather clear" > /dev/null
    sleep 8; CL wait-ready --settle 5 >/dev/null 2>&1
    # 8 blocks inside the west edge (x 40000), 150 high, looking west and a little down: the border wall fills the view
    R "execute in $DB run tp $P 40008 150 50000 90 20" | tee $OUT/p0-border-$TAG.txt
    sleep 12; CL wait-ready --settle 8 >/dev/null 2>&1; CL key F1 >/dev/null; sleep 2
    CL screenshot $OUT/p0-border-$TAG.png >/dev/null
    R "nxile domain list" | tee -a $OUT/p0-border-$TAG.txt   # /worldborder only ever reports the overworld's border
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee $OUT/p0-border-$TAG.txt; CL stop >/dev/null 2>&1; fi
  down; log "=== p0border finished";;
cpm) # Avatars: CPM + looks mod in the rig, CPM size scaling locked, self-chosen models ignored, forced (approved) models still go on
  # NXJAR = the nxile jar to test (in p0/); CPM and looks-mod jars from p0/ are added for this run only and removed after
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  EXTRA="CustomPlayerModels-1.21-0.6.27a.jar nxile_looks-0.2.0.jar"
  for j in $EXTRA; do cp $D/p0/$j $D/srvA/mods/; cp $D/p0/$j $D/lclient/game/mods/; done
  cp $D/p0/${NXJAR:-nxile-cpm.jar} $D/srvA/mods/nxile-0.1.0.jar; cp $D/p0/${NXJAR:-nxile-cpm.jar} $D/lclient/game/mods/nxile-0.1.0.jar
  up A 6 || { for j in $EXTRA; do rm -f $D/srvA/mods/$j $D/lclient/game/mods/$j; done; exit 3; }
  F=$OUT/cpm-${NXJAR:-nxile-cpm.jar}.txt; : > $F
  t(){ echo "## $*" | tee -a $F; }
  t "1 server start: CPM size scaling locked (expect 6/6), looks mod loaded"
  grep -a "nxile-avatar\]\|nxile_looks\|Loading Customizable" $SRV/logs/latest.log | cut -c60-220 | head -6 | tee -a $F
  R "looks live" | cut -c1-160 | sed 's/^/  looks live: /' | tee -a $F
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-cpm.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-cpm.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-cpm.txt 2>&1; then
    R "gamemode creative $P" "execute in minecraft:overworld run tp $P 0 120 0 180 0" "effect give $P minecraft:resistance 10000 4" >/dev/null
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    t "2 the client asks to wear a model it picked (/cpmclient reset_model sends CPM's set-skin packet) → expect 'ignored' (before: nothing)"
    i0=$(grep -ac "ignored a self-chosen CPM model" $SRV/logs/latest.log)
    CL key slash >/dev/null; sleep 1; CL key c p m c l i e n t space r e s e t underscore m o d e l Return >/dev/null; sleep 4
    echo "  'ignored' lines: $(( $(grep -ac "ignored a self-chosen CPM model" $SRV/logs/latest.log) - i0 ))" | tee -a $F
    grep -a "\[CHAT\]" $OUT/client-cpm.txt $D/lclient/game/logs/latest.log 2>/dev/null | grep -ai "cpm\|skin\|model" | tail -2 | cut -d']' -f4- | cut -c1-160 | sed 's/^/  chat: /' | tee -a $F
    t "3 an approved avatar forced by the server (as the looks mod does) → expect 'Force set', red box on the head"
    R "cpm setskin -f $P $(cat $D/p0/test-avatar.b64)" | cut -c1-160 | sed 's/^/  /' | tee -a $F; sleep 4
    CL key F5 >/dev/null; sleep 1; CL key F5 >/dev/null; sleep 3; CL screenshot $OUT/cpm-forced.png >/dev/null; CL key F5 >/dev/null
    t "4 the lock command by hand: /cpm scaling hitbox_width enabled false → reply"; R "cpm scaling hitbox_width enabled false" | cut -c1-200 | sed 's/^/  /' | tee -a $F
    t "5 a plain death with keepInventory off (p2seal turned it on in w6; YIGD makes no grave then) → expect 1 grave, YIGD errors 0"
    OW="execute in minecraft:overworld run"
    R "gamerule keepInventory false" "gamemode survival $P" "effect clear $P" "$OW forceload add -16 284 16 316" "$OW fill -4 99 296 4 99 304 minecraft:stone" "$OW fill -4 100 296 4 104 304 minecraft:air" >/dev/null
    R "$OW tp $P 0 100 300" "give $P minecraft:dirt 5" >/dev/null; sleep 4
    g0=$(grep -ac "Did not find cached death handler" $SRV/logs/latest.log)
    R "kill $P" >/dev/null; sleep 6
    R "$OW fill -6 95 294 6 110 306 minecraft:air replace yigd:grave" | sed 's/^/  graves removed: /' | tee -a $F
    echo "  YIGD 'no cached death handler' lines: $(( $(grep -ac "Did not find cached death handler" $SRV/logs/latest.log) - g0 ))" | tee -a $F
    R "clear $P minecraft:dirt 0" | sed 's/^/  dirt still carried: /' | tee -a $F
    R "$OW forceload remove -16 284 16 316" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  down; for j in $EXTRA; do rm -f $D/srvA/mods/$j $D/lclient/game/mods/$j; done; log "=== cpm finished";;
p3) # Domains P3: rifts, ambushes, the wild portal and the welcome quest in the player's own Domain; Domains-off regression
  V=A; N=6; export NOFIX=1 OUTPFX=p2-
  up A 6 || exit $?
  F=$OUT/p3.txt; : > $F
  t(){ echo "## $*" | tee -a $F; }
  who(){ sleep ${1:-3}; R "nxile domain who $P" | sed 's/^/  /' | cut -c1-200 | tee -a $F; }
  since(){ tail -n +$(( $1 + 1 )) $SRV/logs/latest.log | grep -a "$2" | cut -c60-230 | head -${3:-3} | sed 's/^/  log: /' | tee -a $F; }
  R "deop $P" "nxile domain enable" "nxile rift closeall" "nxile rift auto off" "difficulty normal" "gamerule keepInventory false" >/dev/null
  if CL launch --name $P --server 127.0.0.1:25941 --xmx 6G > $OUT/client-p3.txt 2>&1 && CL wait-title --timeout 900 >> $OUT/client-p3.txt 2>&1 && CL wait-joined --timeout 600 >> $OUT/client-p3.txt 2>&1; then
    sleep 15; CL wait-ready --settle 5 >/dev/null 2>&1
    R "gamemode survival $P" "effect give $P minecraft:resistance 10000 4" "effect give $P minecraft:fire_resistance 10000" "nxile level $P 15" >/dev/null
    t "1 into the player's own Domain → expect 'overworld quests completed' (before: nothing)"
    # in by spreadplayers at the Domain spawn: /rtp may still be on cooldown from an earlier run, and 'domain home'
    # returns to the saved back spot, which the p2portal test left beside a Nether portal
    MINE=nxile:domain/$(R "nxile domain who $P" | sed -n 's/.*own Domain \([0-9a-f-]*\).*/\1/p')
    L=$(wc -l < $SRV/logs/latest.log); R "execute in nxile:haven run tp $P 0 100 0" >/dev/null; sleep 6
    for i in 1 2 3; do
      R "execute in $MINE run forceload add -50000 -50000" "execute in $MINE run spreadplayers -50000 -50000 0 8 false $P" >/dev/null
      for j in $(seq 1 10); do sleep 2; R "nxile domain who $P" | grep -q "$MINE" && break 2; done
    done
    R "execute in $MINE run forceload remove -50000 -50000" >/dev/null
    who 8; since $L "overworld quests completed\|could not complete quest"
    t "2 natural rift with the player in their Domain → expect 'opened ... in nxile:domain/...' (before: nothing)"
    L=$(wc -l < $SRV/logs/latest.log); R "nxile rift natural" | sed 's/^/  /' | tee -a $F; sleep 2
    since $L "natural spot\|opened #"; R "nxile rift list" | cut -c1-160 | sed 's/^/  list: /' | tee -a $F
    t "3 Divergent ambush at night in the Domain → expect 'lights out' (before: nothing)"
    R "nxile divergent reset $P" "nxile divergent test met $P 0" "nxile divergent test quiet $P 1" >/dev/null
    L=$(wc -l < $SRV/logs/latest.log); R "nxile divergent test ambushnow $P 1" "time set 18000" >/dev/null
    for i in $(seq 1 15); do sleep 2; tail -n +$(( L + 1 )) $SRV/logs/latest.log | grep -aq "lights out\|ambush could not start" && break; done
    since $L "lights out\|ambush could not start\|nxile-divergent"
    # the ambush leads into a duel, which blocks teleports: yield it (Escape twice, as divergent_hunt_tests.sh does)
    L2=$(wc -l < $SRV/logs/latest.log)
    for i in $(seq 1 20); do sleep 2; R "nxile divergent info $P" | grep -q "duel=none" || break; done
    for i in 1 2 3; do CL key Escape >/dev/null; sleep 1; done
    for i in $(seq 1 15); do sleep 2; R "nxile divergent info $P" | grep -q "duel=none" && break; done
    R "nxile divergent info $P" | grep -o "duel=[a-z0-9]*" | sed 's/^/  after yield: /' | tee -a $F
    sleep 3; R "nxile divergent reset $P" "time set day" >/dev/null; sleep 3
    t "4 /rtp from the Nexus → expect a spot 500-1000 blocks from the Domain spawn, in the Domain (before: the Domain spawn)"
    R "execute in nxile:haven run tp $P 0 100 0" >/dev/null; sleep 6
    L=$(wc -l < $SRV/logs/latest.log); R "execute as $P run rtp" | sed 's/^/  /' | tee -a $F
    for i in $(seq 1 45); do sleep 2; R "nxile domain who $P" | grep -q "nxile:domain/" && break; done
    who 3
    W=$(R "nxile domain who $P"); X=$(echo "$W" | sed -n 's/.* at \(-\?[0-9]*\) -\?[0-9]* \(-\?[0-9]*\);.*/\1/p'); Z=$(echo "$W" | sed -n 's/.* at -\?[0-9]* -\?[0-9]* \(-\?[0-9]*\);.*/\1/p')
    SX=$(echo "$W" | sed -n 's/.*spawn \(-\?[0-9]*\),\(-\?[0-9]*\).*/\1/p'); SZ=$(echo "$W" | sed -n 's/.*spawn \(-\?[0-9]*\),\(-\?[0-9]*\).*/\2/p')
    [ -n "$X" ] && [ -n "$SX" ] && echo "  distance from the Domain spawn: $(echo "sqrt(($X - $SX)^2 + ($Z - $SZ)^2)" | bc)" | tee -a $F
    t "6 rift entered from a friend's Domain, then the invite is removed; leave → expect the player's own Domain (before: stuck in nxile:rifts)"
    OWN=Zq9xNoAcct7; ou(){ python3 -c 'import hashlib,uuid,sys;h=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest());h[6]=h[6]&15|48;h[8]=h[8]&63|128;print(uuid.UUID(bytes=bytes(h)))' "$1"; }
    BOB=nxile:domain/$(ou $OWN)
    R "nxile rift closeall" "nxile domain assign $OWN 100000 0" "nxile domain guest $OWN $P 0 visit" | cut -c1-160 | sed 's/^/  /' | tee -a $F
    R "clear $P" "execute as $P run domain visit $OWN" >/dev/null; sleep 10; who 2
    R "execute in $BOB run forceload add 99984 -16 100015 15" >/dev/null; sleep 8   # load first, or the platform is not built
    R "execute in $BOB run fill 99996 199 -4 100004 199 4 minecraft:barrier" "execute in $BOB run tp $P 100000 200 0 180 0" | cut -c1-120 | sed 's/^/  /' | tee -a $F; sleep 4
    L=$(wc -l < $SRV/logs/latest.log); R "execute as $P at $P run nxile rift open E" >/dev/null; sleep 2; since $L "opened #" 1
    for k in 1 2 3; do
      R "execute as $P at $P run kill @e[distance=..48,type=!player,type=!interaction,type=!text_display,type=!item_display,type=!block_display,type=!marker,type=!item]" >/dev/null
      R "execute as $P at $P as @e[type=interaction,tag=nxile_rift,distance=..64,sort=nearest,limit=1] at @s run tp $P ~ ~ ~2.5 180 25" >/dev/null; sleep 2
      R "ride $P dismount" >/dev/null 2>&1; CL click 640 360 --no-move --button right >/dev/null   # one click enters an E rift
      for j in $(seq 1 8); do sleep 2; R "nxile domain who $P" | grep -q "nxile:rifts" && break 2; done
    done
    who 1
    R "execute in $BOB run forceload remove 99984 -16 100015 15" >/dev/null
    R "nxile domain unguest $OWN $P" | cut -c1-160 | sed 's/^/  /' | tee -a $F
    R "execute as $P run nxile rift leave" >/dev/null; who 8
    R "nxile rift closeall" >/dev/null
    t "5 Domains off: natural rift near a player in minecraft:overworld still opens there"
    R "nxile domain disable" "nxile rift closeall" "execute in minecraft:overworld run tp $P 0 120 0" >/dev/null; sleep 12
    L=$(wc -l < $SRV/logs/latest.log); R "nxile rift natural" | sed 's/^/  /' | tee -a $F; sleep 2
    since $L "natural spot\|opened #"
    R "nxile rift closeall" >/dev/null
    CL stop >/dev/null 2>&1
  else echo "client could not join" | tee -a $F; CL stop >/dev/null 2>&1; fi
  R "nxile domain disable" >/dev/null 2>&1; down; log "=== p3 finished";;
down) down;;
*) echo "usage: domains_run.sh world A|B 1|2|3 [shots] | wgfix 1|4|5 [scanonly] | down"; exit 1;;
esac
