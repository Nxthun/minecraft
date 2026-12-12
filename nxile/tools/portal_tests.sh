#!/usr/bin/env bash
# Nexus gates: placed on start, walking in travels (Farmstead -> your Domain, To the Wilds -> overworld),
# screenshots of both arches. Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
h(){ awk "BEGIN{print $1+0.5}"; }   # block centre; "$x.5" is the wrong block when x is negative
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; LOG=$S/logs/latest.log; FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
dimof(){ R "data get entity $1 Dimension"; }

R "execute as $A run hub" "effect give $A resistance 1200 4 true" "gamemode survival $A" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null; sleep 3
echo "=== both arches re-placed automatically: walkway clear of stations"
check "farm auto-placed" "portal placed at" "$(R "nxile haven portal farm auto")"
check "wilds auto-placed" "portal placed at" "$(R "nxile haven portal wilds auto")"
declare -A PX PY PZ PF
for t in farm wilds; do
  L=$(R "nxile haven portal list" | grep -o "portal $t at [-0-9]*, [-0-9]*, [-0-9]* facing [a-z]*")
  check "$t portal placed" "portal $t at" "$L"
  read PX[$t] PY[$t] PZ[$t] PF[$t] <<< "$(printf '%s' "$L" | sed 's/.* at \([-0-9]*\), \([-0-9]*\), \([-0-9]*\) facing \([a-z]*\)/\1 \2 \3 \4/')"
  echo "INFO $t at ${PX[$t]} ${PY[$t]} ${PZ[$t]} facing ${PF[$t]}"
done
# step of a facing, and the yaw that looks back at the arch from in front of it
step(){ case $1 in north) echo "0 -1 0";; south) echo "0 1 180";; east) echo "1 0 90";; west) echo "-1 0 -90";; esac; }
for t in farm wilds; do
  read SX SZ YAW <<< "$(step ${PF[$t]})"
  for d in 3 6; do
    check "$t: no station within 3 blocks of the walkway $d blocks out" "Test failed" "$(R "execute in nxile:haven positioned $(h $((PX[$t]+SX*d))) $((PY[$t]+1)) $(h $((PZ[$t]+SZ*d))) if entity @e[tag=nxile_station,distance=..3]")"
  done
done

R "execute as $A run hub" "effect give $A resistance 1200 4 true" "gamemode survival $A" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null
for t in farm wilds; do
  read SX SZ YAW <<< "$(step ${PF[$t]})"
  R "gamemode spectator $A" "execute in nxile:haven run tp $A $(h $((PX[$t]+SX*9))) $((PY[$t]+3)) $(h $((PZ[$t]+SZ*9))) $YAW 12" >/dev/null; sleep 2; CLA wait-ready --settle 6 >/dev/null
  CLA key F1 >/dev/null; CLA screenshot portal-$t.png >/dev/null; CLA key F1 >/dev/null
  check "$t gate has its vortex, halo, shards and name (22 displays)" "count: 22" "$(R "execute in nxile:haven if entity @e[tag=nxpt_$t]")"
done

echo "=== walk into the Farm Realm arch"
read SX SZ YAW <<< "$(step ${PF[farm]})"
R "gamemode survival $A" "execute in nxile:haven run tp $A $(h $((PX[farm]+SX*3))) $((PY[farm]+1)) $(h $((PZ[farm]+SZ*3))) $YAW 0" >/dev/null; sleep 1; CLA wait-ready >/dev/null
CLA key w --hold 2.5 >/dev/null; sleep 3
check "walked in: logged" "walked into farm" "$(grep "nxile-portal\] $A walked into farm" $LOG | tail -1)"
# the gate leads to the player's Domain since F2; this world has Domains off, so it must say so and leave A in the Nexus
check "farm gate, Domains off: says so" "Domains are not open yet" "$(grep -a "\[CHAT\]" $T/lclient/game/logs/latest.log | tail -4 | grep "Domain")"
check "farm gate, Domains off: A stays in the Nexus" "nxile:haven" "$(dimof $A)"

echo "=== walk into the To the Wilds arch"
R "execute as $A run hub" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null; sleep 8   # past the 10 s cooldown
read SX SZ YAW <<< "$(step ${PF[wilds]})"
R "execute in nxile:haven run tp $A $(h $((PX[wilds]+SX*3))) $((PY[wilds]+1)) $(h $((PZ[wilds]+SZ*3))) $YAW 0" >/dev/null; sleep 1; CLA wait-ready >/dev/null
CLA key w --hold 2.5 >/dev/null; sleep 4
check "wilds arch took A to the overworld" "minecraft:overworld" "$(dimof $A)"
R "execute as $A run hub" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null; sleep 8
echo "=== a fast pass (4 blocks in one tick) straight through the farm arch still counts"
N0=$(wc -l < $LOG)
read SX SZ YAW <<< "$(step ${PF[farm]})"
R "execute in nxile:haven run tp $A $(h $((PX[farm]+SX*2))) $((PY[farm]+1)) $(h $((PZ[farm]+SZ*2))) $YAW 0" >/dev/null; sleep 1
R "execute in nxile:haven run tp $A $(h $((PX[farm]-SX*2))) $((PY[farm]+1)) $(h $((PZ[farm]-SZ*2))) $YAW 0" >/dev/null; sleep 2
check "fast pass counts as walking in" "walked into farm" "$(tail -n +$((N0 + 1)) $LOG | grep "nxile-portal\] $A walked into farm")"
R "execute as $A run hub" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null; sleep 8
echo "=== a 10-block teleport across the farm arch is a teleport, not a walk"
R "execute in nxile:haven run tp $A $(h $((PX[farm]-SX*5))) $((PY[farm]+1)) $(h $((PZ[farm]-SZ*5))) $YAW 0" >/dev/null; sleep 2
R "execute in nxile:haven run tp $A $(h $((PX[farm]+SX*5))) $((PY[farm]+1)) $(h $((PZ[farm]+SZ*5))) $YAW 0" >/dev/null; sleep 3
check "teleport across the arch did not send A off" "nxile:haven" "$(dimof $A)"
echo "=== moving one arch onto the other is refused"
read SX SZ YAW <<< "$(step ${PF[wilds]})"
R "execute in nxile:haven run tp $A $(h $((PX[wilds]+SX*3))) $((PY[wilds]+1)) $(h $((PZ[wilds]+SZ*3))) $YAW 0" >/dev/null; sleep 1
n0=$(grep -c "nxile-portal\] placed farm" $LOG)
R "execute as $A run nxile haven portal farm" >/dev/null; sleep 1
eq "farm arch not moved next to the wilds arch" 0 $(( $(grep -c "nxile-portal\] placed farm" $LOG) - n0 ))
check "and A is still in the Haven" "nxile:haven" "$(dimof $A)"
R "execute as $A run hub" >/dev/null; sleep 11
echo "=== admin moves the farm arch onto themselves: they must not be sent off"
read SX SZ YAW <<< "$(step ${PF[farm]})"
# 12 ahead and 12 to the side, away from the wilds arch (a spot within 9 blocks of it is refused)
SIDE=$(( (PX[wilds]-PX[farm])*(-SZ) + (PZ[wilds]-PZ[farm])*SX > 0 ? -1 : 1 ))
MX=$((PX[farm]+SX*12-SZ*12*SIDE)); MZ=$((PZ[farm]+SZ*12+SX*12*SIDE))
R "execute in nxile:haven run tp $A $(h $MX) $((PY[farm]+1)) $(h $MZ) $YAW 0" >/dev/null; sleep 2
R "execute as $A run nxile haven portal farm" >/dev/null; sleep 4
check "admin still in the Haven after moving the arch" "nxile:haven" "$(dimof $A)"
check "move logged" "placed farm at .* (moved)" "$(grep "nxile-portal\] placed farm" $LOG | tail -1)"
check "moved farm gate still has its 22 displays" "count: 22" "$(R "execute in nxile:haven if entity @e[tag=nxpt_farm]")"
CLA screenshot portal-moved.png >/dev/null
echo "=== put the farm arch back where it was (the next run starts from the same Haven)"
case ${PF[farm]} in north) BY=0;; south) BY=180;; east) BY=90;; west) BY=-90;; esac   # stand facing away from the arch's front
R "execute in nxile:haven run tp $A $(h ${PX[farm]}) $((PY[farm]+1)) $(h ${PZ[farm]}) $BY 0" >/dev/null; sleep 1
R "execute as $A run nxile haven portal farm" >/dev/null; sleep 1
check "farm arch back at its old spot" "portal farm at ${PX[farm]}, ${PY[farm]}, ${PZ[farm]} facing ${PF[farm]}" "$(R "nxile haven portal list")"
check "standing in the arch after the move did not send A off" "nxile:haven" "$(dimof $A)"
R "execute as $A run hub" >/dev/null; sleep 3
check "/hub to the Haven spawn does not trigger an arch" "nxile:haven" "$(dimof $A)"
# placing a station again must still make its sign (an apostrophe in a hint broke the SNBT once)
fp=$(R "execute in nxile:haven run data get entity @e[tag=nxst_farm,type=interaction,limit=1] Pos" | grep "entity data" | grep -o '\[[-0-9].*\]' | tr -d '[]d ' )
if [ -n "$fp" ]; then
  IFS=, read fx fy fz <<< "$fp"
  # the station goes where A stands: wait until A is really there, or the station would land elsewhere
  R "execute in nxile:haven run tp $A $fx $fy $fz" >/dev/null; at=""
  for i in $(seq 1 15); do at=$(R "data get entity $A Pos" | grep "entity data" | grep -o '\[[-0-9].*\]' | tr -d '[]d '); [ "$at" = "$fp" ] && break; sleep 1; done
  if [ "$at" = "$fp" ]; then
    R "execute as $A at $A run nxile haven station farm" >/dev/null; sleep 1
    check "re-placed Farm Realm sign shows its text" "your Domain: /farm" "$(R "execute in nxile:haven run data get entity @e[tag=nxst_farm,type=text_display,limit=1] text")"
    check "the Farm Realm station stayed where it was" "$fp" "$(R "execute in nxile:haven run data get entity @e[tag=nxst_farm,type=interaction,limit=1] Pos" | grep "entity data" | grep -o '\[[-0-9].*\]' | tr -d '[]d ')"
  else echo "FAIL A never reached the Farm Realm station at $fp (at $at): sign not re-placed"; FAILS=$((FAILS+1)); fi
  R "execute as $A run hub" >/dev/null; sleep 2
else echo "FAIL no Farm Realm station found to re-place"; FAILS=$((FAILS+1)); fi
echo "done: $FAILS failed check(s)"
