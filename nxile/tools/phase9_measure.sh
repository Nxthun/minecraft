#!/usr/bin/env bash
# Phase 9/10 measurements on altair (main test world; stress area inside 1184..1320 x 1184..1304: Create machines from
# stress_build.py for the Dec 8 baseline, the tech factory from stress_build_tech.py since Dec 9).
# Server: tick ms with the stress area unloaded (S0), loaded (S1), and loaded + 3 more force-loaded areas + a
# spectator flying through new terrain (S2, "4 players"). Client: F3 screenshots (FPS + memory) at spawn, the
# stress area and a mountain, with DH on, DH off (F6) and DH + shaders (F9). Output: wg/p9-*-$TAG.txt, shots p9-*.png.
# TAG=<name> labels the run (e.g. base, perfmods).
set -u
T=~/nxile-test; S=$T/server; G=$T/lclient/game; OUT=$T/wg; SP=ComplementaryReimagined_r5.10.1.zip
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; O="execute in minecraft:overworld run"
RES=$OUT/p9-results-${TAG:-run}.txt; : > $RES
note(){ echo "$*" | tee -a $RES; }
ticks(){ # label: three tick queries 10 s apart
  local s=""; for k in 1 2 3; do sleep 10; s="$s $(R "tick query" | grep -oE "Average time per tick: [0-9.]+ms|P95: [0-9.]+ms|P99: [0-9.]+ms" | grep -oE "[0-9.]+ms" | tr '\n' '/')"; done
  note "$1 | tick avg/p95/p99 x3:$s | entities $(R "neoforge entity list" | grep -o "Total: [0-9]*")"; }

# client: shader pack selected but off, F9 = Iris toggle, DH debug keys (F6 = LOD rendering), FPS uncapped
source <(grep "^CLIENT_PREP=" $T/wg_compare.sh)
PREP="$CLIENT_PREP && sed -i 's/^maxFps:.*/maxFps:260/' $G/options.txt && sed -i 's/enableDebugKeybindings = false/enableDebugKeybindings = true/' $G/config/DistantHorizons.toml && sed -i 's/rendererMode = .*/rendererMode = \"DEFAULT\"/' $G/config/DistantHorizons.toml"   # F6 cycles DEFAULT, DEBUG_TRIANGLE (black sky), DISABLED and is saved
NAME=$A bash $T/ingame_check.sh down >/dev/null 2>&1
CLIENT_PRESTART="$PREP" NAME=$A bash $T/ingame_check.sh up > $OUT/p9-up.log 2>&1 || { note "up failed"; tail -3 $OUT/p9-up.log; exit 1; }
R "gamemode spectator $A" "time set 6000" "weather clear" "gamerule doDaylightCycle false" "gamerule doWeatherCycle false" "kill @e[type=minecraft:item]" >/dev/null

# ---- server ----
R "$O forceload remove 1184 1184 1320 1304" >/dev/null
R "$O tp $A 0 140 0" >/dev/null; sleep 50
ticks "S0 spawn, stress area unloaded"
R "$O forceload add 1184 1184 1320 1304" >/dev/null; sleep 50
ticks "S1 spawn, stress area force-loaded"
# three more player-sized areas, generated first with Chunky (forceload on new land trips the watchdog)
for c in "-1500 0" "0 -1500" "-1500 -1500"; do
  set -- $c; M=$(stat -c %s $S/logs/latest.log)
  R "chunky world minecraft:overworld" "chunky shape square" "chunky center $1 $2" "chunky radius 48" "chunky start" >/dev/null
  for k in $(seq 1 120); do sleep 5; tail -c +$M $S/logs/latest.log | grep -q "Task finished for minecraft:overworld" && break; done
  R "$O forceload add $(($1-40)) $(($2-40)) $(($1+40)) $(($2+40))" >/dev/null
done
sleep 30
ticks "S1b stress area + 3 more loaded areas (player still at spawn)"
python3 $T/jfr_top.py 40 > $OUT/p9-jfr-${TAG:-run}.txt 2>&1
R "$O tp $A 3000 160 3000 facing 3000 160 4000" >/dev/null; sleep 15
python3 $T/rcon_fly.py $A 1300 0.55 > $OUT/p9-fly.txt & FL=$!
sleep 15; ticks "S2 + spectator flying 11 b/s through new terrain (4-player load)"
wait $FL

# ---- client ----
CLA key F3 >/dev/null 2>&1   # debug overlay on (HUD stays on: F1 would hide it)
spot(){ # name x y z tx ty tz
  R "$O tp $A $2 $3 $4 facing $5 $6 $7" >/dev/null; sleep 2; CLA wait-ready --settle 20 >/dev/null; }
shotset(){ # preset
  spot spawn 0 120 40 0 90 -60; CLA screenshot p9-$1-spawn.png >/dev/null
  spot stress 1215 178 1290 1215 160 1228; CLA screenshot p9-$1-stress.png >/dev/null
  spot mountain 0 260 400 0 120 0; CLA screenshot p9-$1-mountain.png >/dev/null; }
shotset dh_on
CLA key F6 >/dev/null; sleep 2; CLA key F6 >/dev/null; sleep 5; shotset dh_off
CLA key F6 >/dev/null; sleep 5; CLA key F9 >/dev/null; sleep 30; shotset dh_shaders
CLA key F9 F3 >/dev/null
GC=$(ls -t $G/logs/gc*.log* 2>/dev/null | head -1); [ -n "$GC" ] && note "client gc: $(grep -oE "Pause Young.*[0-9]+M->[0-9]+M\([0-9]+M\)" $GC | tail -1)"
R "$O forceload remove -1540 -40 -1460 40" "$O forceload remove -40 -1540 40 -1460" "$O forceload remove -1540 -1540 -1460 -1460" >/dev/null
NAME=$A bash $T/ingame_check.sh down >/dev/null 2>&1
note "p9 done"
