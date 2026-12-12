#!/usr/bin/env bash
# The Rot in game, run on altair after `NAME=NxileTestA bash ingame_check.sh up`: the portal, the stake window, real keys,
# a win, a loss, a forfeit, forged inputs, a stutter, the shield, server tick time, and last a kick in mid-match (the
# player is gone after it). Screenshots: lclient/shots/rot-*.png
set -u
T=~/nxile-test; S=$T/server; A=NxileTestA
export NX_NEOFORGE=21.1.268
CL(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
LOG=$S/logs/latest.log; ALOG=$T/lclient/game/logs/latest.log; FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-220)"; FAILS=$((FAILS+1)); fi; }
same(){ if [ "$2" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $3"; FAILS=$((FAILS+1)); fi; }
lines(){ wc -l < "$1"; }
since(){ tail -n +$(( $2 + 1 )) "$1"; }
waitfor(){ local i; for i in $(seq 1 $(( $4 * 2 ))); do since "$1" "$2" | grep -a -m1 -- "$3" && return 0; sleep 0.5; done; return 1; }
OW="execute in minecraft:overworld run"
info(){ R "nxile rot info $A" | grep -v '^>'; }
field(){ info | grep -oE "$1=[^ ]*" | head -1 | cut -d= -f2; }
gems(){ R "clear $A minecraft:diamond 0" | grep -oE '[0-9]+ matching' | cut -d' ' -f1 | grep . || echo 0; }
K(){ CL key "$1" --hold "${2:-0.05}" >/dev/null; sleep 0.3; }
shot(){ CL screenshot rot-$1.png >/dev/null; }
stake(){ R "clear $A" "item replace entity $A weapon.mainhand with minecraft:diamond 64" >/dev/null; sleep 0.3; }
begin(){ stake; R "nxile rot start $A${1:+ $1}" >/dev/null; }
playing(){ local i; for i in $(seq 1 40); do [ "$(field step)" -gt 0 ] 2>/dev/null && return; sleep 0.25; done; }
# the same match on both sides: the last sum the client and the server logged
agree(){ same "client and server saw the same match" "$(grep -aoE 'nxile-rot\] over .*' $ALOG | tail -1)" "$(grep -aoE 'nxile-rot\] over .*' $LOG | tail -1)"; }

CL wait-ready --expect-load 10 >/dev/null
echo "=== the portal and the stake window"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" "gamerule sendCommandFeedback true" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null; sleep 1
R "$OW tp $A 428.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile rot level $A 0" "nxile minigame expire $A" >/dev/null; sleep 3
CL wait-ready >/dev/null 2>&1; sleep 2
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile minigame open $A rot" >/dev/null; sleep 2
P=$(since $LOG $L | grep -a "portal .* (rot" | tail -1); check "a Rot portal opens" "(rot, " "$P"
read -r px py pz <<< "$(echo "$P" | grep -oE -- '-?[0-9]+ -?[0-9]+ -?[0-9]+$')"
R "item replace entity $A hotbar.0 with minecraft:diamond 64" "$OW tp $A $px.5 $py $((pz+3)).5 180 5" >/dev/null; sleep 3; shot portal
CL click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "a right-click on the portal opens the stake window" "ante open" "$(since $ALOG $AL)"; shot ante
K ENTER; sleep 1; shot countdown
check "Challenge starts a match at level 0" "challenges .* (level 0, stake 0" "$(since $LOG $L)"

echo "=== real keys"
playing; X0=$(field x); K LEFT; sleep 0.3; same "a tap on Left moves one column" $((X0-1)) "$(field x)"
K RIGHT; sleep 0.3; same "a tap on Right moves back" "$X0" "$(field x)"
K LEFT 0.7; sleep 0.3; check "holding Left runs to the wall" "^\(0\|-1\)$" "$(field x)"
K C; sleep 0.3; check "C holds the piece" "^[1-7]$" "$(field hold)"
N=$(field turn); K UP; sleep 0.3; check "Up turns it" "^[$(( (N+1)%4 ))$( [ "$(field turn)" = 0 ] && echo 0)]$" "$(field turn)"
N=$(field placed); K SPACE; sleep 0.3; same "Space drops it" $((N+1)) "$(field placed)"; shot playing
check "the boss plays too" "^[1-9]" "$(field bossPlaced)"
H=$(R "data get entity $A Health" | tail -1); R "damage $A 6" >/dev/null; sleep 0.5; same "the player can't be hurt in a match" "$H" "$(R "data get entity $A Health" | tail -1)"
L=$(lines $LOG); CL key ESC --hold 2 >/dev/null; sleep 0.5; check "holding Esc doesn't forfeit" "duel=[0-9]" "$(info)"
sleep 3; K ESC; CL key ESC --hold 2 >/dev/null; sleep 0.5; check "Esc twice forfeits" "$A: forfeit" "$(since $LOG $L)"; shot forfeit   # (held: the result must still be on screen)
C=$(lines $ALOG); K ESC; check "the next Esc closes the result" "result closed" "$(since $ALOG $C)"; sleep 1

echo "=== forged inputs"
begin; playing; L=$(lines $LOG)
for f in "-1 200 8" "-1 5000 8" "1 1 8" "-1 1 12" "-1 1 24" "-1 0 8"; do R "nxile rot forge $A $f" >/dev/null; done; sleep 0.3
same "all six are refused" 6 "$(since $LOG $L | grep -ac 'refused (')"; since $LOG $L | grep -aoE 'refused \(.*' | sort | uniq -c
N=$(field step); sleep 1; check "and the real match goes on" "^[4-9][0-9]$\|^1[0-9][0-9]$" "$(( $(field step) - N ))"
P=$(pgrep -f "lclient/game" | head -1); B=$(field behind); kill -STOP $P; sleep 5; kill -CONT $P; sleep 2; D=$(field behind); check "a five second stutter only pauses the match" "duel=[0-9]" "$(info)"; echo "behind: $B, after the stutter $D steps"
K ESC; K ESC; sleep 1; same "a forfeit gives back half" 32 "$(gems)"; K ESC

echo "=== a win and a loss, 64 diamonds at stake"
V0=$(field level); L=$(lines $LOG); begin dummy
check "burying the boss wins" "$A: win after" "$(waitfor $LOG $L ': win' 40)"; sleep 1; shot win; agree
same "the stake is back" 64 "$(gems)"; same "the ladder goes up one" $((V0+1)) "$(field level)"; K ESC
T0=$(field trophies); V0=$(field level); L=$(lines $LOG); begin; playing
for i in $(seq 1 16); do K SPACE; done
check "stacking to the top loses" "$A: lose .*buried you" "$(waitfor $LOG $L ': lose' 10)"; sleep 1; shot lose; agree
same "the stake is gone" 0 "$(gems)"; same "it is the boss's trophy" $((T0+1)) "$(field trophies)"; same "the ladder stays" "$V0" "$(field level)"; K ESC
check "the client shows the loss" "result .*: lost" "$(tail -20 $ALOG | tr '\n' ' ')"

echo "=== a long match against level 10, and server time"
tick(){ R "tick query" | grep -aoE 'P50: [0-9.]+ms|P95: [0-9.]+ms|P99: [0-9.]+ms|[Aa]verage[^:]*: [0-9.]+' | tr '\n' ' '; }
sleep 6; echo "before: $(tick)"; R "nxile rot level $A 10" >/dev/null; L=$(lines $LOG); begin; playing
for i in $(seq 1 12); do K $( [ $((i%2)) = 0 ] && echo LEFT || echo RIGHT ) 0.5; K SPACE; [ $i = 8 ] && shot level10; done; echo "during: $(tick)"; info
waitfor $LOG $L 'nxile-rot.*\(lose\|win\)' 120 | cut -c1-240; agree; K ESC
echo "\"behind\" lines in the whole run: $(grep -ac "Can't keep up" $LOG)"

echo "=== kicked in mid-match"
begin; playing; L=$(lines $LOG); R "kick $A" >/dev/null; sleep 3
check "leaving is a forfeit" "$A: forfeit" "$(since $LOG $L)"
same "errors of ours in the server log" 0 "$(grep -aE 'Exception.*nxile|at dev\.nxile' $LOG | wc -l)"
same "errors of ours in the client log" 0 "$(grep -aE 'at .*dev\.nxile' $ALOG | wc -l)"
R "$OW forceload remove all" >/dev/null
echo "ROT DONE, $FAILS failed"
