#!/usr/bin/env bash
# The Divergent's body in game (design/divergent-form-v1.md), run on altair after `NAME=NxileTestA bash ingame_check.sh up`:
# each adaptation's part alone and all five, the name, its moves, the stolen weapon, how it learns, an old save, an onlooker's view.
# Screenshots: lclient/shots/form-*.png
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
H(){ R "nxile divergent test $1 $A $2" >/dev/null; }
shot(){ CLA screenshot form-$1.png >/dev/null; }
yield_duel(){ K ESC; K ESC; waitfor $LOG $L "$A: \(win\|lose\|cancel\)" 20 >/dev/null; K ESC; sleep 1; }

CLA wait-ready --expect-load 10 >/dev/null
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set noon" "weather clear" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null
R "$OW tp $A 420.5 200 -380.5 180 0" "gamemode survival $A" "clear $A" "nxile divergent reset $A" "effect clear $A" >/dev/null; sleep 3
H hunts 0; CLA wait-ready >/dev/null 2>&1; sleep 2

echo "=== the parts (it stands and waits: the client never starts the fight)"
i=0; for w in Burrowing Far-Sighted Drowned Many-Handed Reaping; do
  H traits $((1<<i)); L=$(lines $LOG); H stall 0; sleep 2.5; check "$w: in its name" "the_$w" "$(info)"; shot part-$i; K ESC; K ESC; sleep 1; K ESC; sleep 1; i=$((i+1))
done
H traits 0; L=$(lines $LOG); H stall 0; sleep 2.5; shot bare; H traits 31; sleep 1; shot all
check "all five words, the newest first" "the_Reaping_Many-Handed_Drowned_Far-Sighted_Burrowing" "$(info)"; K ESC; K ESC; sleep 1; K ESC; sleep 1

echo "=== a loss: it wields what it took; the moves"
H traits 8; R "give $A minecraft:netherite_sword 1" >/dev/null; sleep 1; L=$(lines $LOG); R "nxile divergent duel $A 0" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
check "it took the sword" "netherite_swordx1" "$(info)"
H traits 0; H stall 0; sleep 2.5; shot sword; H move 400; shot stagger; K ESC; K ESC; sleep 1; K ESC; sleep 1
for k in 0 1 2 3; do H stall 0; sleep 2; H move $((k*100+30)); sleep 1.6; shot wind-$k; K ESC; K ESC; sleep 1; K ESC; sleep 1; done
H stall 0; sleep 2
K ESC; K ESC; sleep 1; K ESC; sleep 1

echo "=== what it must not take"
R "clear $A" "give $A minecraft:netherite_sword[minecraft:custom_data={nxile_bind:{bound:[I;947856258,1488076551,-1574163764,-95269376]}}] 1" >/dev/null; sleep 1; L=$(lines $LOG); R "nxile divergent duel $A 0" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
check "a bound sword stays" "Found 1 matching" "$(R "clear $A minecraft:netherite_sword 0")"; R "clear $A" >/dev/null

echo "=== it learns the two new habits"
R "nxile divergent reset $A" >/dev/null; H hunts 0
L=$(lines $LOG); R "nxile divergent duel $A 0" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
nocheck "the first fight teaches it nothing" "adapts:" "$(since $LOG $L)"
for n in "4 fighter Many-Handed" "5 farmer Reaping"; do set -- $n
  L=$(lines $LOG); H stat $1; R "nxile divergent duel $A" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
  check "it becomes a $2" "adapts: $2" "$(since $LOG $L)"; check "and says so by name" "the_.*$3" "$(info)"
done

R "nxile divergent reset $A" >/dev/null; H hunts 0
L=$(lines $LOG); H stat 4; H stat 6; R "nxile divergent duel $A" >/dev/null; waitfor $LOG $L "fight clock started" 20 >/dev/null; sleep 1; yield_duel
nocheck "a save from before the new habits: a lifetime of fighting isn't held against you" "adapts:" "$(since $LOG $L)"

where(){ R "data get entity @e[type=nxile:divergent,limit=1] Pos" | grep -o "\[[^]]*d\]"; }
echo "=== a hunter you can see coming (as an onlooker sees it)"
H traits 5; R "nxile divergent info $A" | grep -o "traits=[a-z,]*"
H hunts 1; L=$(lines $LOG); H met 1; H window 0; H due 1; H quiet 1; waitfor $LOG $L "hunt starts" 10 >/dev/null; sleep 1
check "the stalker is there" "count: 1" "$(R "execute if entity @e[type=nxile:divergent]")"
shot stalk-far; D0=$(where)
R "execute at $A run tp $A ~ ~ ~ facing entity @e[type=nxile:divergent,limit=1] eyes" >/dev/null; sleep 2; shot walk-1; sleep 0.4; shot walk-2; echo "  it walked from $D0 to $(where)"
R "execute at @e[type=nxile:divergent,limit=1] run tp $A ^1 ^ ^6 facing entity @e[type=nxile:divergent,limit=1,sort=nearest] eyes" >/dev/null; sleep 1; shot stalker
H hunts 0; sleep 1; R "save-all flush" >/dev/null; sleep 2
check "the traits are in the save file" "miner" "$(python3 - "$S" <<'PY'
import gzip,sys,glob
for f in glob.glob(sys.argv[1]+"/world/data/nxile_divergent.dat"): print("miner" if b"miner" in gzip.open(f).read() else "none")
PY
)"
check "errors of ours in the server log: none" "^0$" "$(grep -aE 'Exception.*nxile|at dev\.nxile' $LOG | wc -l)"
check "errors of ours in the client log: none" "^0$" "$(grep -aE 'at .*dev\.nxile' $ALOG | wc -l)"
R "nxile divergent reset $A" "$OW forceload remove all" >/dev/null; H hunts 0
echo "FORM DONE, $FAILS failed"
