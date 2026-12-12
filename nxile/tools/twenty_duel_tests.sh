#!/usr/bin/env bash
# Twenty in game, run on altair after `NAME=NxileTestA bash ingame_check.sh up`: the portal, the stake window, real clicks
# on the cards and buttons, refusals, the turn clock, a win, a loss, a forfeit, the reward cap, server tick time, and last
# a kick in mid-match (the player is gone after it). Screenshots: lclient/shots/twenty-*.png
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
info(){ R "nxile twenty info $A" | grep -v '^>'; }
field(){ info | grep -oE "$1=[^ ]*" | head -1 | cut -d= -f2; }
gems(){ R "clear $A minecraft:diamond 0" | grep -oE '[0-9]+ matching' | cut -d' ' -f1 | grep . || echo 0; }
K(){ CL key "$1" --hold "${2:-0.1}" >/dev/null; sleep 0.4; }
shot(){ CL screenshot twenty-$1.png >/dev/null; }
begin(){ R "clear $A" "item replace entity $A weapon.mainhand with minecraft:diamond 64" >/dev/null; sleep 0.3; R "nxile twenty start $A" >/dev/null; sleep 0.8; }
myturn(){ local i; for i in $(seq 1 120); do info | grep -qE "phase=YOUR_TURN|duel=none" && return; sleep 0.2; done; }
# a real click at x y on the 480x270 layout, from where the client says the table is
at(){ CL click $(python3 -c '
import sys; x,y,w,h,a,b=map(float,sys.argv[1:7]); print("%.4f %.4f" % (x+a/480*w, y+b/270*h))' $(grep -a "nxile-twenty\] screen at" $ALOG | tail -1 | sed 's/.*screen at//; s/size//') $1 $2) >/dev/null; sleep 0.3; }
card(){ at $((41 + $1 * 36)) 198; }
hand(){ field hand | tr -d '[]' | cut -d, -f$1; }

CL wait-ready --expect-load 10 >/dev/null
echo "=== the portal and the stake window"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" "gamerule sendCommandFeedback true" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null; sleep 1
R "$OW tp $A 428.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile twenty level $A 0" "nxile minigame expire $A" >/dev/null; sleep 3
CL wait-ready >/dev/null 2>&1; sleep 2
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile minigame open $A twenty" >/dev/null; sleep 2
P=$(since $LOG $L | grep -a "portal .* (twenty" | tail -1); check "a Twenty portal opens" "(twenty, " "$P"
read -r px py pz <<< "$(echo "$P" | grep -oE -- '-?[0-9]+ -?[0-9]+ -?[0-9]+$')"
R "item replace entity $A hotbar.0 with minecraft:diamond 64" "$OW tp $A $px.5 $py $((pz+3)).5 180 5" >/dev/null; sleep 3; shot portal
CL click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "a right-click on the portal opens the stake window" "ante open" "$(since $ALOG $AL)"; shot ante
CL click 0.331 0.804 --shift >/dev/null; sleep 0.5; same "shift-click stakes the diamonds" 0 "$(gems)"; R "nxile combatlog tag $A" >/dev/null; sleep 0.3; K ENTER; sleep 1
same "a fight that starts while the window is open refuses the challenge" "none 64" "$(field duel) $(gems)"
K ESC; K ESC; sleep 17   # (the fight is over)
AL=$(lines $ALOG); CL click 0.5 0.5 --button right --no-move >/dev/null; sleep 2; check "after the fight the portal opens the window again" "ante open" "$(since $ALOG $AL)"
K ENTER; sleep 1; shot start
check "Challenge starts a match at level 0" "challenges .* (level 0, stake 0" "$(since $LOG $L)"

ms(){ since $LOG $L | grep -a -m1 "$1" | grep -oE '[0-9]+:[0-9]+:[0-9.]+' | head -1 | awk -F: '{printf "%d", ($1*3600+$2*60+$3)*1000}'; }
sleep 1; D=$(( $(ms "closed: the duel started") - $(ms "challenges .* (level") )); [ "${D#-}" -le 40 ] && echo "PASS the portal closes with the challenge (${D} ms)" || { echo "FAIL the portal stays open for $D ms: the deal can be drawn again"; FAILS=$((FAILS+1)); }

[ "${ONLY:-}" = portal ] && { echo "PORTAL DONE, $FAILS failed"; exit; }
echo "=== real clicks"
same "the first card is yours" "1 YOUR_TURN" "$(field cards) $(field phase)"
R "nxile twenty cards $A 1 2 1 2 1 2 1 2" >/dev/null; L2=$(lines $LOG)
at 227 209; R "nxile twenty act $A 0" >/dev/null; check "an action out of turn is refused" "refused .*not their turn" "$(since $LOG $L2)"
check "Draw gives the boss its card" "boss=[1-9]" "$(info)"; shot bossturn
myturn; same "the next turn brings a card" 2 "$(field cards)"; sleep 0.5; shot playing
C=$(hand 1); V=$(( C % 8 )); [ $((C / 8)) = 1 ] && V=$(( -V )); N=$(field you)
card 0; same "a clicked hand card leaves the hand" 0 "$(hand 1)"; same "lands on the row" 3 "$(field cards)"; same "and counts ($V)" $((N+V)) "$(field you)"; shot played
H2=$(hand 2); card 1; same "only one hand card a turn" "$H2" "$(hand 2)"
H=$(R "data get entity $A Health" | tail -1); R "damage $A 6" >/dev/null; sleep 0.5; same "the player can't be hurt in a match" "$H" "$(R "data get entity $A Health" | tail -1)"
L2=$(lines $LOG); R "nxile twenty act $A 99" "nxile twenty act $A -1" "nxile twenty act $A 2" >/dev/null; sleep 0.2
same "actions that don't exist and a used card are refused" 3 "$(since $LOG $L2 | grep -ac 'refused')"
N=$(field you); at 295 209; check "Stand passes to the boss and keeps the row" "phase=BOSS_TURN .*you=$N " "$(info)"
L2=$(lines $LOG); sleep 1; for i in $(seq 1 100); do info | grep -q "round=2" && break; sleep 0.2; done; myturn
check "round 2 begins" "round=[2-9]" "$(info)"; R "nxile twenty time $A 800" >/dev/null; sleep 2
check "out of time means stand" "out of time, stands" "$(since $LOG $L2)"
L=$(lines $LOG); CL key ESC --hold 2 >/dev/null; sleep 0.5; check "holding Esc doesn't forfeit" "duel=[0-9]" "$(info)"
sleep 3; K ESC; CL key ESC --hold 2 >/dev/null; sleep 0.5; check "Esc twice forfeits" "$A: forfeit" "$(since $LOG $L)"; shot forfeit; K ESC; sleep 0.5

echo "=== the stake becomes cards, a forfeit gives back half"
begin; same "64 diamonds give the wild card" 28 "$(hand 1)"; myturn; sleep 0.4; shot wild
K ESC; K ESC; sleep 1; same "a forfeit gives back half" 32 "$(gems)"; K ESC

echo "=== a win and a loss, 64 diamonds at stake"
R "nxile twenty level $A 0" >/dev/null; L=$(lines $LOG); begin; ( sleep 5; shot round ) & python3 -I $T/twenty_play.py $T/rcon.py $A win; wait
check "clean 20s win the match" "$A: win" "$(since $LOG $L)"; sleep 2.5; shot win
same "the stake is back" 64 "$(gems)"; same "the ladder goes up one" 1 "$(field level)"; K ESC
T0=$(field trophies); L=$(lines $LOG); begin; python3 -I $T/twenty_play.py $T/rcon.py $A lose
check "going over 20 every round loses" "$A: lose" "$(since $LOG $L)"; sleep 2.5; shot lose
same "the stake is gone" 0 "$(gems)"; same "it is the boss's trophy" $((T0+1)) "$(field trophies)"; same "the ladder stays" 1 "$(field level)"; K ESC

echo "=== a big stake's reward is capped (level 1)"
AL=$(lines $ALOG); R "nxile twenty level $A 1" "clear $A" "item replace entity $A hotbar.0 with minecraft:enchanted_golden_apple 64" "nxile twenty ante $A" >/dev/null; sleep 2
CL click 0.331 0.804 --shift >/dev/null; sleep 1; since $ALOG $AL | grep -aoE "ante shows.*"; shot cap
check "the reward counts 2,000 Shards of the stake at most" "value 16384 reward 1205$" "$(since $ALOG $AL | grep -a "ante shows" | tail -1)"; K ESC; sleep 0.5
AL=$(lines $ALOG); R "clear $A" "item replace entity $A hotbar.0 with minecraft:diamond_block 64" "nxile twenty ante $A" >/dev/null; sleep 2; CL click 0.331 0.804 --shift >/dev/null; sleep 1
check "a diamond block counts as nine diamonds" "value 13824 reward 1205$" "$(since $ALOG $AL | grep -a "ante shows" | tail -1)"; K ESC; sleep 0.5; R "clear $A" >/dev/null

echo "=== level 10 and server time"
tick(){ R "tick query" | grep -aoE 'P50: [0-9.]+ms|P95: [0-9.]+ms|P99: [0-9.]+ms|[Aa]verage[^:]*: [0-9.]+' | tr '\n' ' '; }
sleep 5; echo "before: $(tick)"; R "nxile twenty level $A 10" >/dev/null; L=$(lines $LOG); begin; python3 -I $T/twenty_play.py $T/rcon.py $A lose; echo "during: $(tick)"
check "a level 10 match ends" "$A: \(lose\|win\)" "$(since $LOG $L)"; sleep 2; K ESC
echo "\"behind\" lines in the whole run: $(grep -ac "Can't keep up" $LOG)"

echo "=== kicked in mid-match"
begin; L=$(lines $LOG); R "kick $A" >/dev/null; sleep 3
check "leaving is a forfeit" "$A: forfeit" "$(since $LOG $L)"
same "errors of ours in the server log" 0 "$(grep -aE 'the boss tried|Exception.*nxile|at dev\.nxile' $LOG | wc -l)"
same "errors of ours in the client log" 0 "$(grep -aE 'at .*dev\.nxile' $ALOG | wc -l)"
R "$OW forceload remove all" >/dev/null
echo "TWENTY DONE, $FAILS failed"
