#!/usr/bin/env bash
# Divergent hunts and the first meeting (realms loop step 6b), run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# The first ambush at night at Rank D (lights out, scripted duel, says its name), the quiet rule, a hunt's flee window,
# deferral, escape by distance and by another dimension, getting caught, the shrinking window, adapting from stats,
# leaving mid-hunt. Screenshots: lclient/shots/hunt-*.png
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
TH(){ R "nxile divergent test $1 $A ${2:-1}" >/dev/null; }
ents(){ R "execute if entity @e[type=nxile:divergent]"; }
yield_duel(){ K ESC; K ESC; waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 20 >/dev/null; K ESC; sleep 1; }
home(){ R "$OW tp $A 420.5 200 -380.5 -90 0" >/dev/null; sleep 1; }

CLA wait-ready --expect-load 10 >/dev/null
echo "=== arena"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "gamerule doDaylightCycle false" "time set day" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" >/dev/null; sleep 1
R "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null
home; R "gamemode survival $A" "clear $A" "nxile divergent reset $A" "effect clear $A" "effect give $A minecraft:resistance infinite 4 true" >/dev/null; sleep 2
TH hunts 1
# torches around A: the lights that go out
for d in "3 0" "-3 0" "0 3" "0 -3"; do set -- $d; R "$OW setblock $((420 + $1)) 200 $((-381 + $2)) minecraft:torch" >/dev/null; done
R "$OW setblock 417 199 -381 minecraft:sea_lantern" "$OW setblock 420 200 -376 minecraft:campfire" >/dev/null
CLA wait-ready >/dev/null 2>&1; sleep 1

echo "=== the first meeting"
R "nxile level $A 5" "give $A minecraft:enchanted_golden_apple 1" >/dev/null
L=$(lines $LOG); TH ambushnow; R "time set 18000" >/dev/null; sleep 4
check "not at Rank E" "met=false.*ambush=false" "$(info)"
R "time set day" "nxile level $A 15" >/dev/null; sleep 4; TH quiet
check "not by day" "met=false.*ambush=false" "$(info)"
L=$(lines $LOG); AL=$(lines $ALOG)
R "time set 18000" >/dev/null
check "at night at Rank D: lights out" "lights out ([1-9][0-9]* lights" "$(waitfor $LOG $L "lights out" 10)"
check "the client: music off, no signal" "lights out (90 s)" "$(waitfor $ALOG $AL "lights out" 10)"
sleep 1; CLA screenshot hunt-lightsout.png >/dev/null
check "the torches stay in the world" "passed" "$(R "$OW execute if block 423 200 -381 minecraft:torch")"
check "a solid light (sea lantern) stays on: you could stand on it" "1 left on" "$(since $LOG $L | grep -a "lights out")"
check "it appears behind and the duel starts, its name hidden" "duel .* vs ???" "$(waitfor $ALOG $AL "duel .* vs" 15)"
sleep 3; CLA screenshot hunt-ambush.png >/dev/null
BOT --skip $AL --mode idle --timeout 120
RES=$(waitfor $LOG $L "ambush \(over\|called\)" 30)
echo "  server: $(printf '%s' "$RES" | sed 's/.*\[nxile-divergent\] //')"
check "the ambush ends with its name" "over, it said its name" "$RES"
check "standing still, it can't lose badly (hp at least 1)" "hp [1-9][0-9.]*/10" "$RES"
check "the client shows its name" "result .*: met .*I am the" "$(since $ALOG $AL)"
CLA screenshot hunt-met.png >/dev/null
check "the signal is back when it has gone" "signal back" "$(since $ALOG $AL)"
K ESC; sleep 1
check "it took nothing" "Found 1" "$(R "clear $A minecraft:enchanted_golden_apple 0")"
check "met, Bloodline 0, nothing held" "bloodline=0 trophies=0.*met=true" "$(info)"
check "the next hunt is about 6 hours of play away" "due_in=\(19[89][0-9][0-9]\|2[0-3][0-9][0-9][0-9]\) " "$(sleep 2; info)"
check "and no Divergent is left" "Test failed\|count: 0" "$(ents)"
K UP; sleep 1; CLA screenshot hunt-nosignal.png >/dev/null; K ESC
R "time set day" "clear $A minecraft:enchanted_golden_apple" "nxile level $A 60" >/dev/null

echo "=== review: the ambush when you've left"
TH met 0; L=$(lines $LOG); AL=$(lines $ALOG); TH quiet; TH ambushnow; R "time set 18000" >/dev/null
waitfor $LOG $L "lights out" 10 >/dev/null
R "execute in minecraft:the_nether run tp $A 0.5 128 0.5" >/dev/null; sleep 5
check "gone to the Nether before it appears: no ambush there" "could not start (moved away)" "$(since $LOG $L)"
nocheck "no duel opened" "duel .* vs" "$(since $ALOG $AL)"
home; R "time set day" >/dev/null; TH met 1; sleep 1
echo "=== review: stats reset"
TH far; sleep 2
check "a next hunt 1000 h away is brought back within ~6 h" "due_in=\(1[0-9]\{1,4\}\|2[0-3][0-9][0-9][0-9]\) " "$(info)"

echo "=== the quiet rule"
TH recent; TH due; sleep 4
check "no hunt within 10 minutes of the last event" "hunt=none.*quiet=recent" "$(info)"
L=$(lines $LOG)
TH quiet
check "free again: the hunt starts, 60 s" "hunt starts, window 60 s" "$(waitfor $LOG $L "hunt starts" 8)"
check "it is out there" "count: 1" "$(ents)"
sleep 1; CLA screenshot hunt-warning.png >/dev/null

echo "=== putting it off once"
L=$(lines $LOG)
R "execute as $A run divergent defer" >/dev/null; sleep 1
check "deferred" "deferred the hunt" "$(since $LOG $L)"
check "it leaves" "Test failed\|count: 0" "$(ents)"
check "back in half an hour" "deferred=true due_in=1[78][0-9][0-9] " "$(info)"
L=$(lines $LOG); TH due; TH quiet; waitfor $LOG $L "hunt starts" 8 >/dev/null
R "execute as $A run divergent defer" >/dev/null; sleep 1
check "only once" "hunt=60s" "$(info)"

echo "=== escaping: out of its sight"
L=$(lines $LOG)
R "$OW tp $A 620.5 200 -380.5" >/dev/null; sleep 2; TH endsoon 2; sleep 4
check "far away when the window ends: escaped" "escaped the hunt (out of sight), escapes 1" "$(since $LOG $L)"
check "next time 30 s" "hunt=none escapes=1" "$(info)"
check "it leaves" "Test failed\|count: 0" "$(ents)"
home

echo "=== caught: it can see you"
L=$(lines $LOG); AL=$(lines $ALOG)
R "give $A minecraft:enchanted_golden_apple 1" >/dev/null
TH due; TH quiet
check "the window is 30 s now" "hunt starts, window 30 s" "$(waitfor $LOG $L "hunt starts" 8)"
sleep 3; TH endsoon 1
check "caught in the open" "caught (" "$(waitfor $LOG $L "caught (" 10)"
check "the duel starts" "duel .* vs the" "$(waitfor $ALOG $AL "duel .* vs" 15)"
L=$(lines $LOG); sleep 3; yield_duel
check "yielding: it takes the apple" "took 1x Enchanted Golden Apple" "$(since $LOG $L)"
check "after a fight: Bloodline 1, window back to 60 s, deferral back, next hunt in ~6 h" "bloodline=1.*escapes=0 deferred=false due_in=\(19[89][0-9][0-9]\|2[0-3][0-9][0-9][0-9]\) " "$(sleep 2; info)"

echo "=== escaping: another world"
L=$(lines $LOG)
TH due; TH quiet; waitfor $LOG $L "hunt starts, window 60" 8 >/dev/null
R "execute in minecraft:the_nether run tp $A 0.5 128 0.5" >/dev/null; sleep 3; TH endsoon 1; sleep 3
check "in the Nether when the window ends: escaped" "escaped the hunt (another world), escapes 1" "$(since $LOG $L)"
home

echo "=== no window after two escapes"
L=$(lines $LOG); AL=$(lines $ALOG)
TH window 2; TH due; TH quiet
check "window 0: straight into the duel" "hunt starts, window 0 s" "$(waitfor $LOG $L "hunt starts" 8)"
check "the duel starts at once" "duel .* vs the" "$(waitfor $ALOG $AL "duel .* vs" 10)"
sleep 3; yield_duel

echo "=== it adapts between fights"
L=$(lines $LOG)
TH stat 1
R "nxile divergent duel $A" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
check "a lot of mining since the last fight: it becomes a miner" "adapts: miner" "$(since $LOG $L)"
check "and takes a name word" "traits=miner" "$(info)"
check "the Burrowing ..." "Burrowing" "$(info)"
L=$(lines $LOG)
R "nxile divergent duel $A" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
nocheck "nothing new without new habits" "adapts:" "$(since $LOG $L)"

echo "=== review: switching hunts off ends a running one"
L=$(lines $LOG); TH due; TH quiet; waitfor $LOG $L "hunt starts" 8 >/dev/null
R "execute at @e[type=nxile:divergent,limit=1] run summon minecraft:boat ~ ~ ~" >/dev/null; sleep 1
nocheck "it can't be put in a boat" "started riding" "$(R "ride @e[type=nxile:divergent,limit=1] mount @e[type=minecraft:boat,limit=1,sort=nearest]")"
R "$OW kill @e[type=minecraft:boat]" >/dev/null
TH hunts 0; sleep 2
check "hunts off: the running hunt ends" "hunt=none" "$(info)"
check "and its stalker goes" "Test failed\|count: 0" "$(ents)"
TH hunts 1

echo "=== review: dying mid-hunt is not an escape"
L=$(lines $LOG); TH due; TH quiet; waitfor $LOG $L "hunt starts" 8 >/dev/null
R "gamerule doImmediateRespawn true" "effect clear $A" "kill $A" >/dev/null; sleep 2; TH endsoon 1; sleep 3
check "dying ends the hunt" "died mid-hunt" "$(since $LOG $L)"
nocheck "respawning is neither an escape nor a catch" "escaped the hunt\|caught (" "$(since $LOG $L)"
check "no hunt running" "hunt=none" "$(info)"
R "gamerule doImmediateRespawn false" "effect give $A minecraft:resistance infinite 4 true" >/dev/null; home

echo "=== review: nowhere for it to stand"
R "$OW fill 418 230 -383 422 234 -379 minecraft:stone hollow" "$OW tp $A 420.5 231 -380.5" >/dev/null; sleep 2
L=$(lines $LOG); AL=$(lines $ALOG); TH window 0; TH due; TH quiet; waitfor $LOG $L "hunt starts" 8 >/dev/null
check "sealed in: no stalker" "hunt=60s/nobody" "$(info)"
R "$OW tp $A 463.5 200 -353.5" >/dev/null; sleep 2; TH endsoon 1
check "60 blocks isn't enough without a stalker: caught" "caught (" "$(waitfor $LOG $L "caught (\|escaped the hunt" 10)"
waitfor $ALOG $AL "duel .* vs" 15 >/dev/null; sleep 2; L=$(lines $LOG); yield_duel
R "$OW fill 418 230 -383 422 234 -379 minecraft:air" >/dev/null; home

echo "=== review: a hunt duel can't be called off by the client"
L=$(lines $LOG); AL=$(lines $ALOG); TH huntstall
check "a hunt duel never readied is lost, not called off" "$A: lose" "$(waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 16)"
K ESC; sleep 1

echo "=== review: stopping the server mid-hunt"
TH window 0; L=$(lines $LOG); TH due; TH quiet; waitfor $LOG $L "hunt starts, window 60" 8 >/dev/null
R "save-all" "stop" >/dev/null
for i in $(seq 1 60); do [ -f $S/server.pid ] && kill -0 "$(cat $S/server.pid)" 2>/dev/null || break; sleep 2; done
bash $T/ingame_check.sh down >/dev/null 2>&1
NAME=$A bash $T/ingame_check.sh up > $T/up-hunt.log 2>&1; tail -1 $T/up-hunt.log
CLA wait-ready --expect-load 10 >/dev/null 2>&1; sleep 2
check "stopped mid-hunt: no window next time" "escapes=2" "$(info)"
R "nxile divergent test window $A 0" "$OW forceload add 392 -408 464 -352" >/dev/null; home

echo "=== leaving mid-hunt"
L=$(lines $LOG)
TH due; TH quiet; waitfor $LOG $L "hunt starts" 8 >/dev/null
TH hunts 0; R "effect clear $A" >/dev/null
R "kick $A" >/dev/null; sleep 3
check "left mid-hunt is recorded" "left mid-hunt" "$(since $LOG $L)"
check "it doesn't stay behind" "Test failed\|count: 0" "$(ents)"

echo "=== logs"
nocheck "no Divergent errors in the server log" "ERROR.*divergent\|Exception.*[Ss]wipe\|Exception.*Hunts" "$(grep -a "nxile" $LOG)"
nocheck "no Divergent errors in the client log" "ERROR.*divergent\|Exception.*[Ss]wipe\|Exception.*LightsOut" "$(grep -a "nxile" $ALOG)"
R "gamerule doDaylightCycle true" "$OW forceload remove 392 -408 464 -352" >/dev/null
echo "divergent_hunt FAILS: $FAILS"
