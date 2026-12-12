#!/usr/bin/env bash
# Debt in game, run on altair after `NAME=NxileTestA bash ingame_check.sh up`: the portal, the stake window, real clicks on
# the machine, refusals, the clock, paying early, charms, a win, a loss, a forfeit, the reward cap, server tick time, and
# last a kick in mid-match (the player is gone after it). Screenshots: lclient/shots/debt-*.png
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
info(){ R "nxile debt info $A" | grep -v '^>'; }
field(){ info | grep -oE "$1=[^ ]*" | head -1 | cut -d= -f2; }
gems(){ R "clear $A minecraft:diamond 0" | grep -oE '[0-9]+ matching' | cut -d' ' -f1 | grep . || echo 0; }
K(){ CL key "$1" --hold "${2:-0.1}" >/dev/null; sleep 0.4; }
shot(){ CL screenshot debt-$1.png >/dev/null; }
begin(){ R "clear $A" "item replace entity $A weapon.mainhand with minecraft:diamond 64" >/dev/null; sleep 0.3; R "nxile debt start $A" >/dev/null; sleep 0.8; }
# a real click at x y on the 480x270 layout, from where the client says the table is
at(){ CL click $(python3 -c '
import sys; x,y,w,h,a,b=map(float,sys.argv[1:7]); print("%.4f %.4f" % (x+a/480*w, y+b/270*h))' $(grep -a "nxile-debt\] screen at" $ALOG | tail -1 | sed 's/.*screen at//; s/size//') $1 $2) >/dev/null; sleep 0.3; }

CL wait-ready --expect-load 10 >/dev/null
echo "=== the portal and the stake window"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" "gamerule sendCommandFeedback true" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null; sleep 1
R "$OW tp $A 428.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile debt level $A 0" "nxile minigame expire $A" >/dev/null; sleep 3
CL wait-ready >/dev/null 2>&1; sleep 2
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile minigame open $A debt" >/dev/null; sleep 2
P=$(since $LOG $L | grep -a "portal .* (debt" | tail -1); check "a Debt portal opens" "(debt, " "$P"
read -r px py pz <<< "$(echo "$P" | grep -oE -- '-?[0-9]+ -?[0-9]+ -?[0-9]+$')"
R "item replace entity $A hotbar.0 with minecraft:diamond 64" "$OW tp $A $px.5 $py $((pz+3)).5 180 5" >/dev/null; sleep 3; shot portal
CL click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "a right-click on the portal opens the stake window" "ante open" "$(since $ALOG $AL)"; shot ante
K ENTER; sleep 1; shot start
check "Challenge starts a match at level 0" "challenges .* (level 0, stake 0" "$(since $LOG $L)"
SP="408 157"; PY="408 190"; act(){ R "nxile debt act $A $1" >/dev/null; }; col(){ field grid | tr -d '[]' | cut -d, -f$(($1*3+1))-$(($1*3+3)); }

echo "=== real clicks"
at $SP; shot turning; same "a click on Spin spins" "1 5" "$(field spins) $(field left)"; sleep 1.6; shot landed
R "nxile debt coins $A 20" >/dev/null; sleep 0.3; G0=$(col 0); G1=$(col 1); HC=$(field hold)
at 70 180; at 123 180; at 176 180; shot held; K SPACE; sleep 0.3
same "held columns stay (a third isn't taken)" "$G0 $G1" "$(col 0) $(col 1)"; same "and are paid for" $((20-2*HC+$(field pay))) "$(field coins)"; sleep 1.6
L2=$(lines $LOG); R "nxile debt coins $A 3" >/dev/null; for a in 7 99 -1 33 36 32; do act $a; done; sleep 0.2
same "three columns, unknown actions, no offer, no coins: all refused" 6 "$(since $LOG $L2 | grep -ac 'refused')"; same "and nothing was spun" 2 "$(field spins)"
H=$(R "data get entity $A Health" | tail -1); R "damage $A 6" >/dev/null; sleep 0.5; same "the player can't be hurt in a match" "$H" "$(R "data get entity $A Health" | tail -1)"
L2=$(lines $LOG); R "nxile debt time $A 800" >/dev/null; sleep 2; check "out of time: the machine spins" "out of time" "$(since $LOG $L2)"; same "one more spin, nothing held" "3 0" "$(field spins) $(field held)"; sleep 1.5

echo "=== paying early and charms"
R "nxile debt coins $A 500" >/dev/null; sleep 0.3; OW1=$(field owed); shot canpay; at $PY; sleep 0.8
same "the debt is paid, three spins become tokens" "CHARM $((500-OW1)) 3" "$(field phase) $(field coins) $(field tokens)"; shot offer
at 90 120; same "one charm for free" 1 "$(field charms | tr -cd A-Z, | tr , '\n' | grep -c .)"; same "no token spent" 3 "$(field tokens)"
at 176 120; same "a second for two tokens" "2 1" "$(field charms | tr -cd A-Z, | tr , '\n' | grep -c .) $(field tokens)"; at 262 120; same "no tokens, no third" 1 "$(field tokens)"
at 176 176; same "on to the next debt" "2 SPIN 6" "$(field debt) $(field phase) $(field left)"; CL click $(python3 -c 'print("0.15 0.83")') --hover >/dev/null; sleep 0.4; shot charms
L=$(lines $LOG); CL key ESC --hold 2 >/dev/null; sleep 0.5; check "holding Esc doesn't forfeit" "duel=[0-9]" "$(info)"
sleep 3; K ESC; CL key ESC --hold 2 >/dev/null; sleep 0.5; check "Esc twice forfeits" "$A: forfeit" "$(since $LOG $L)"; shot forfeit; K ESC; sleep 0.5

echo "=== the stake becomes charms, a forfeit gives back half"
begin; check "64 diamonds give a strong charm" "^\[\(ECHO\|TWO_FACED\|GRAVE_DUST\|BLUE_SHARD\|SLANT\)\]$" "$(field charms)"
K ESC; K ESC; sleep 1; same "a forfeit gives back half" 32 "$(gems)"; K ESC

echo "=== a win and a loss, 64 diamonds at stake"
R "nxile debt level $A 0" >/dev/null; L=$(lines $LOG); begin; R "nxile debt coins $A 900" >/dev/null
for d in 1 2 3; do act 0; sleep 0.2; act 32; sleep 0.2; [ $d -lt 3 ] && act 36; sleep 0.2; done
check "three debts paid: won" "$A: win" "$(since $LOG $L)"; sleep 3.5; shot win
same "the stake is back" 64 "$(gems)"; same "the ladder goes up one" 1 "$(field level)"; K ESC
T0=$(field trophies); L=$(lines $LOG)
for t in 1 2 3; do begin; for i in $(seq 1 20); do info | grep -q "phase=SPIN" || break; R "nxile debt coins $A 0" "nxile debt act $A 0" >/dev/null; sleep 0.1; done; since $LOG $L | grep -q ": lose" && break; K ESC; K ESC; K ESC; T0=$(field trophies); done
check "a missed debt loses" "$A: lose" "$(since $LOG $L)"; sleep 3.5; shot lose
same "the stake is gone" 0 "$(gems)"; same "it is the boss's trophy" $((T0+1)) "$(field trophies)"; same "the ladder stays" 1 "$(field level)"; K ESC

echo "=== a big stake's reward is capped (level 1)"
AL=$(lines $ALOG); R "clear $A" "item replace entity $A hotbar.0 with minecraft:enchanted_golden_apple 64" "nxile debt ante $A" >/dev/null; sleep 2
CL click 0.331 0.804 --shift >/dev/null; sleep 1; shot cap
check "the reward counts 2,000 Shards of the stake at most" "value 16384 reward 1205$" "$(since $ALOG $AL | grep -a "ante shows" | tail -1)"; K ESC; sleep 0.5

echo "=== level 10, a jammed column, server time"
tick(){ R "tick query" | grep -aoE 'P50: [0-9.]+ms|P95: [0-9.]+ms|P99: [0-9.]+ms|[Aa]verage[^:]*: [0-9.]+' | tr '\n' ' '; }
sleep 5; echo "before: $(tick)"; R "nxile debt level $A 10" >/dev/null; begin
for i in $(seq 1 6); do [ "$(field jam)" != -1 ] && break; act 0; sleep 0.2; done; J=$(field jam); sleep 2; shot jam; L2=$(lines $LOG); R "nxile debt coins $A 50" >/dev/null; act $((1<<J)); check "a jammed column can't be held" "refused" "$(since $LOG $L2)"
act 0; same "it shows nothing" "-1,-1,-1" "$(col $J)"; sleep 2; shot jammed; echo "during: $(tick)"
echo "\"behind\" lines in the whole run: $(grep -ac "Can't keep up" $LOG)"

echo "=== kicked in mid-match"
L=$(lines $LOG); R "kick $A" >/dev/null; sleep 3
check "leaving is a forfeit" "$A: forfeit" "$(since $LOG $L)"
same "errors of ours in the server log" 0 "$(grep -aE 'Exception.*nxile|at dev\.nxile' $LOG | wc -l)"
same "errors of ours in the client log" 0 "$(grep -aE 'at .*dev\.nxile' $ALOG | wc -l)"
R "$OW forceload remove all" >/dev/null
echo "DEBT DONE, $FAILS failed"
