#!/usr/bin/env bash
# Divergent swipe duel checks (realms loop step 6a), run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# A loses one duel standing still, then wins the next with real mouse drags (divergent_bot.py reads the client log and
# drags before each hit, then slashes through the opening). Screenshots: lclient/shots/divergent-*.png
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA
LOG=$S/logs/latest.log
ALOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-220)"; FAILS=$((FAILS+1)); fi; }
nocheck(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "FAIL $1 (did not want: $2) got: $(printf '%s' "$3" | grep -- "$2" | tail -1 | cut -c1-220)"; FAILS=$((FAILS+1)); else echo "PASS $1"; fi; }
K(){ CLA key "$@" --hold 0.25 >/dev/null; sleep 0.6; }
lines(){ wc -l < "$1"; }
since(){ tail -n +$(( $2 + 1 )) "$1"; }
waitfor(){ local i; for i in $(seq 1 $(( $4 * 2 ))); do since "$1" "$2" | grep -a -m1 -- "$3" && return 0; sleep 0.5; done; return 1; }
OW="execute in minecraft:overworld run"
BOT(){ NX_DISPLAY=79 python3 -I $T/divergent_bot.py --lclient $T/lclient --log $ALOG "$@"; }
info(){ R "nxile divergent info $A"; }
# ends the duel running since log line $L (Esc twice yields), then closes the result screen
end_duel(){ if ! since $LOG $L | grep -aq "$A: \(win\|lose\|cancel\)"; then K ESC; K ESC; waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 20 >/dev/null; fi; K ESC; sleep 1; }
start_duel(){ L=$(lines $LOG); AL=$(lines $ALOG); R "nxile divergent duel $A" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; }
outcome(){ since $LOG $L | grep -a "$A: \(win\|lose\|cancel\)" | tail -1; }

CLA wait-ready --expect-load 10 >/dev/null
echo "=== arena"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" >/dev/null; sleep 1
R "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null
R "$OW tp $A 420.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile divergent reset $A" "effect clear $A" >/dev/null; sleep 3
R "nxile divergent test hunts $A 0" >/dev/null   # no ambush or hunt in the middle of these checks
CLA wait-ready >/dev/null 2>&1; sleep 2
check "a fresh Divergent: Bloodline 0, nothing taken" "bloodline=0 trophies=0" "$(info)"

echo "=== a loss: A stands still"
R "nxile blade $A" "give $A minecraft:enchanted_golden_apple 1" >/dev/null; sleep 1
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile divergent duel $A 0" >/dev/null
waitfor $ALOG $AL "duel .* vs" 15 >/dev/null
check "the duel opens on the client" "duel .* vs the" "$(since $ALOG $AL)"
check "the Divergent stands in front of A" "count: 1" "$(R "execute if entity @e[type=nxile:divergent]")"
sleep 1.5; CLA screenshot divergent-intro.png >/dev/null
waitfor $ALOG $AL "attack 0" 20 >/dev/null; sleep 0.4; CLA screenshot divergent-windup.png >/dev/null
H0=$(R "data get entity $A Health" | grep -o '[0-9.]*f'); R "damage $A 4 minecraft:generic" >/dev/null; sleep 1
check "A can't be hurt by the world during the duel" "$H0" "$(R "data get entity $A Health" | grep -o '[0-9.]*f')"
BOT --skip $AL --mode idle --timeout 240
RES=$(waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 30)
echo "  server: $(printf '%s' "$RES" | sed 's/.*\[nxile-divergent\] //')"
check "standing still loses" ": lose" "$RES"
check "it takes the most valuable item (the apple, not the Blade)" "took 1x Enchanted Golden Apple" "$RES"
check "the apple is gone" "No items were found\|Found 0" "$(R "clear $A minecraft:enchanted_golden_apple 0")"
check "Bloodline 1, one trophy" "bloodline=1 trophies=1\[enchanted_golden_apple" "$(info)"
check "the Divergent is gone after the duel" "Test failed\|count: 0" "$(R "execute if entity @e[type=nxile:divergent]")"
check "the client shows the result" "result .*: lost" "$(since $ALOG $AL)"
CLA screenshot divergent-lost.png >/dev/null
K ESC; sleep 1

echo "=== a win: real mouse drags against Bloodline 1"
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile divergent duel $A" >/dev/null
waitfor $ALOG $AL "duel .* vs" 15 >/dev/null
check "it wields the trophy it took" "enchanted_golden_apple" "$(R "data get entity @e[type=nxile:divergent,limit=1] HandItems[0].id")"
( sleep 12; CLA screenshot divergent-fight.png >/dev/null ) &
BOT --skip $AL --mode play --timeout 300
RES=$(waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 30)
echo "  server: $(printf '%s' "$RES" | sed 's/.*\[nxile-divergent\] //')"
check "drags at the right time beat it" ": win" "$RES"
SS=$(printf '%s' "$RES" | grep -o 'slashes [0-9]*' | cut -d' ' -f2)
CS=$(since $ALOG $AL | grep -ac "event slash")
check "server and client count the same slashes ($SS / $CS)" "^$SS\$" "$CS"
nocheck "some dodges or parries landed" "dodges 0 parries 0" "$RES"
nocheck "the win message names the unit once" "Shards Shards" "$(since $ALOG $AL | grep -a 'result ')"
check "the trophy comes back" "Found 1" "$(R "clear $A minecraft:enchanted_golden_apple 0")"
check "Bloodline 2, nothing held" "bloodline=2 trophies=0" "$(info)"
CLA screenshot divergent-won.png >/dev/null
K ESC; sleep 1

echo "=== forged gestures and yielding"
# the Blade (in hand) enchanted is worth more than the bottle: it must still not be taken
R "clear $A minecraft:enchanted_golden_apple" "give $A minecraft:experience_bottle 1" "enchant $A minecraft:sharpness 1" >/dev/null
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile divergent duel $A" >/dev/null
waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 0.5
R "nxile divergent test slashes $A 200" >/dev/null; sleep 0.5
check "200 slashes sent at once outside an opening do nothing" "slashes=0" "$(info)"
K ESC; K ESC; sleep 2
RES=$(waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 20)
check "Esc twice yields: it wins" ": lose" "$RES"
check "it never takes the Blade (the bottle instead)" "took 1x Bottle o' Enchanting" "$RES"
check "A still has the Blade" "Found 1\|Found [1-9]" "$(R "clear $A minecraft:iron_sword 0")"
K ESC; sleep 1

echo "=== review fixes"
OUT=$(since $LOG 0 | wc -l)
# a modified client throws its best stack away mid-fight: what it takes was set aside when the duel began
R "give $A minecraft:enchanted_golden_apple 1" "give $A minecraft:experience_bottle 1" >/dev/null; sleep 1
L=$(lines $LOG); AL=$(lines $ALOG); R "nxile divergent duel $A" >/dev/null
waitfor $ALOG $AL "duel .* vs" 15 >/dev/null; sleep 1
check "the stake is on disk as the duel starts" "held" "$(zcat $S/world/data/nxile_divergent.dat 2>/dev/null | strings)"
waitfor $LOG $L "fight clock started" 20 >/dev/null
R "nxile divergent test toss $A 1" >/dev/null; sleep 1
end_duel
check "throwing the best item away mid-duel doesn't save it" "took 1x Enchanted Golden Apple" "$(outcome)"
R "$OW kill @e[type=item,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" "clear $A minecraft:experience_bottle" >/dev/null

# a client that says its screen was closed once the fight is on loses
start_duel; waitfor $ALOG $AL "attack 0" 20 >/dev/null
R "nxile divergent test interrupt $A 1" >/dev/null; sleep 2
check "closing the screen mid-fight is a loss, not a cancel" ": lose" "$(outcome)"
end_duel

# 150 ms ping: a correct dodge made as the ring closes arrives 150 ms after the hit time
start_duel
R "nxile divergent test pingdodge $A 150" >/dev/null
check "a correct dodge at 150 ms ping counts" "event dodge" "$(waitfor $ALOG $AL "event dodge" 15)"
end_duel

# a drag on a feint that arrives after it was called off (stamped 100 ms before its hit) isn't punished
start_duel
R "nxile divergent test feint $A 1" >/dev/null
waitfor $LOG $L "test gesture on attack" 20 >/dev/null; sleep 0.3   # not just any feint: the one the drag was on
check "a drag after the feint is called off isn't a mistime" "mistimes=0" "$(info)"
end_duel

# when it holds all it can carry it takes nothing (a 28th would push the oldest out for good)
R "nxile divergent test fill $A 27" "give $A minecraft:enchanted_golden_apple 1" >/dev/null; sleep 1
start_duel; end_duel
check "holding 27 trophies it takes nothing" "Found 1" "$(R "clear $A minecraft:enchanted_golden_apple 0")"
check "and no trophy is lost" "trophies=27" "$(info)"
R "nxile divergent reset $A" "clear $A minecraft:enchanted_golden_apple" >/dev/null

# before the client says READY the player is held in place, and the wait is 10 s
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile divergent test stall $A 1" >/dev/null; sleep 2
R "tp $A 426.5 200 -380.5" >/dev/null; sleep 2.5
check "held in place before the fight starts" "420\.[0-9]*d" "$(R "data get entity $A Pos[0]")"
check "a duel never readied is called off within 12 s" "$A: cancel" "$(waitfor $LOG $L "$A: cancel" 8)"
end_duel
R "tp $A 420.5 200 -380.5 -90 0" >/dev/null; sleep 1

# an item with a very long name: losing it mustn't disconnect the player
NM=$(printf 'Q%.0s' $(seq 1 300))
R "give $A minecraft:enchanted_golden_apple[minecraft:custom_name='\"$NM\"'] 1" >/dev/null; sleep 1
start_duel; end_duel
check "losing a long-named item: still a loss" ": lose" "$(outcome)"
check "and A is still online" "$A" "$(R list)"
R "clear $A minecraft:enchanted_golden_apple" >/dev/null
nocheck "no encoder errors" "EncoderException" "$(since $LOG $OUT)"

echo "=== leaving mid-duel: it wins"
L=$(lines $LOG)
R "nxile divergent duel $A" >/dev/null
waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1
R "kick $A" >/dev/null; sleep 3
check "a kicked player loses the duel" "$A: lose" "$(since $LOG $L)"
check "and no Divergent is left behind" "Test failed\|count: 0" "$(R "execute if entity @e[type=nxile:divergent]")"

echo "=== logs"
nocheck "no Divergent errors in the server log" "ERROR.*divergent\|Exception.*[Ss]wipe" "$(grep -a "nxile" $LOG)"
nocheck "no Divergent errors in the client log" "ERROR.*divergent\|Exception.*[Ss]wipe" "$(grep -a "nxile" $ALOG)"
R "$OW forceload remove 392 -408 464 -352" >/dev/null
echo "divergent FAILS: $FAILS"
