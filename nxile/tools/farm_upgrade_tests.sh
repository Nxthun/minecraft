#!/usr/bin/env bash
# Farm realm biome + upgrade checks: biome pick (free, then paid), favoured-crop growth, greenhouse, border tiers with
# protection, dig tiers, weather lock (clear sky, no snow), no ice, coins refused when short, persistence over a restart.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up` with a fresh farm realm (no plots yet). Client A only.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
h(){ awk "BEGIN{print $1+0.5}"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; F=nxile:farm_realm
LOG=$S/logs/latest.log
SHOTS=$T/lclient/shots
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
blk(){ R "execute in $F if block $1 $2"; }
biome(){ R "execute in $F if biome $1 $2"; }
waitlog(){ for i in $(seq 1 $2); do grep -q "$1" $LOG && return 0; sleep 1; done; return 1; }
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Nx Coins.*/\1/p'; }
stats(){ R "nxile farm cropstats $A"; }
# summed growth stage per crop, x100, for open sky (field 1) or glass roof (field 2)
avg(){ stats | awk -v k=$1 '{ if (match($0, k" [0-9]+ age [0-9]+")) { split(substr($0,RSTART,RLENGTH),a," "); if (a[2]>0) print int(a[4]*100/a[2]); else print 0 } }'; }
SHOVEL='minecraft:diamond_shovel[enchantments={levels:{"minecraft:efficiency":5}}]'

echo "=== plot 0 for A"
R "effect give $A resistance 2400 4 true" "effect give $A night_vision 2400 0 true" "clear $A" >/dev/null
R "execute as $A run nxile farm" >/dev/null
waitlog "nxile-farm\] built plot 0" 240 || { echo "FAIL plot 0 never built"; exit 1; }
sleep 2
H=$(grep -o 'built plot 0 at y [0-9]*' $LOG | tail -1 | awk '{print $NF}')
read CX CZ <<< "$(grep -o 'plot 0 site [-0-9]* [-0-9]*' $LOG | tail -1 | awk '{print $4, $5}')"
X(){ echo "$((CX+$1))"; }; Z(){ echo "$((CZ+$1))"; }
echo "INFO plot centre $CX $CZ, H=$H"

echo "=== coins: refused when short"
R "numismatics deduct $A $(W $A)" >/dev/null; sleep 1
w0=$(W $A)
R "execute as $A run nxile farm buy dig" >/dev/null; sleep 1
check "dig refused with an empty wallet (wallet $w0)" "dig 12;" "$(stats)"

echo "=== biome: first pick free, change costs 128"
R "give $A numismatics:sun 2" >/dev/null; sleep 2; w1=$(W $A); echo "INFO wallet after 2 suns: $w1"
R "execute as $A run nxile farm biome desert" >/dev/null
waitlog "plot 0 biome desert" 30 && echo "PASS desert painted" || { echo "FAIL desert never painted"; FAILS=$((FAILS+1)); }
check "plot centre is desert" "Test passed" "$(biome "$(X 0) $H $(Z 0)" minecraft:desert)"
check "blend ring edge is desert" "Test passed" "$(biome "$(X 42) $H $(Z 0)" minecraft:desert)"
check "far outside is not desert" "Test failed" "$(biome "$(X 80) $H $(Z 0)" minecraft:desert)"
check "first pick was free" "^$w1$" "$(W $A)"
R "execute as $A run nxile farm biome meadow" >/dev/null
waitlog "plot 0 biome meadow" 30 || true
check "plot is meadow" "Test passed" "$(biome "$(X 0) $H $(Z 0)" minecraft:meadow)"
check "change cost 128" "^$((w1-128))$" "$(W $A)"

echo "=== favoured crops: wheat in meadow vs desert (randomTickSpeed 40, 60 s each)"
R "gamerule randomTickSpeed 40" "execute in $F run tp $A $(h $(X -10)) $((H+1)) $(h $(Z 8)) 180 40" >/dev/null
FIELD="$(X -14) $((H+1)) $(Z -4) $(X -6) $((H+1)) $(Z 4)"
grow(){ R "execute in $F run fill $FIELD minecraft:wheat[age=0] replace minecraft:wheat" >/dev/null; sleep 60; avg open; }
R "execute as $A run nxile farm biome desert" >/dev/null; sleep 3
DES=$(grow)
R "execute as $A run nxile farm biome meadow" >/dev/null; sleep 3
MEA=$(grow)
echo "INFO wheat stage x100 per crop after 60 s: desert $DES, meadow $MEA"
check "meadow wheat grows at least 1.6x desert wheat" "^ok$" "$(awk -v a=$MEA -v b=$DES 'BEGIN{print (b>0 && a>=1.6*b)?"ok":"no"}')"

echo "=== greenhouse: half the field under glass (meadow, 60 s)"
R "execute as $A run nxile farm buy greenhouse" >/dev/null; sleep 1
R "execute in $F run fill $(X -14) $((H+4)) $(Z -4) $(X -6) $((H+4)) $(Z -1) minecraft:glass" >/dev/null
R "execute in $F run fill $FIELD minecraft:wheat[age=0] replace minecraft:wheat" >/dev/null; sleep 60
OPEN=$(avg open); GL=$(avg glass)
echo "INFO meadow wheat stage x100: open $OPEN, under glass $GL ($(stats))"
check "glass-roofed wheat grows at least 1.25x open wheat" "^ok$" "$(awk -v a=$GL -v b=$OPEN 'BEGIN{print (b>0 && a>=1.25*b)?"ok":"no"}')"
R "execute in $F run fill $(X -14) $((H+4)) $(Z -4) $(X -6) $((H+4)) $(Z -1) minecraft:air" "gamerule randomTickSpeed 3" >/dev/null

echo "=== border: owner may not build at x+40 before, may after; fence moves; inside untouched"
R "clear $A" "give $A $SHOVEL" >/dev/null; CLA key 1 >/dev/null
digat(){ R "execute in $F run setblock $(X $1) $H $(Z $2) minecraft:dirt" "execute in $F run tp $A $(h $(X $1)) $((H+1)) $(h $(Z $2)) 0 90" >/dev/null; sleep 2
  for i in 1 2 3; do CLA click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1; blk "$(X $1) $H $(Z $2)" minecraft:air | grep -q passed && break; done; blk "$(X $1) $H $(Z $2)" minecraft:air; }
check "before: owner cannot dig at x+40 (outside the 65 plot)" "Test failed" "$(digat 40 5)"
R "execute in $F run setblock $(X 20) $((H+1)) $(Z 20) minecraft:gold_block" >/dev/null
w2=$(W $A)
R "execute as $A run nxile farm buy border" >/dev/null
check "border cost 768 (taken at purchase)" "^$((w2-768))$" "$(W $A)"
restart(){ CLA stop >/dev/null
  python3 $T/rcon.py stop >/dev/null 2>&1; PID=$(cat $S/server.pid); for i in $(seq 1 60); do kill -0 $PID 2>/dev/null || break; sleep 2; done
  KEEP=1 bash $T/altair_boot.sh >/dev/null 2>&1 || echo "FAIL server restart"
  for i in $(seq 1 120); do R "list" | grep -q "players online" && break; sleep 2; done
  CLA launch --name $A --server 127.0.0.1:25941 --xmx 6G >/dev/null; CLA wait-title --timeout 1200 >/dev/null; CLA wait-joined --timeout 900 >/dev/null || echo "FAIL A rejoin"
  R "effect give $A resistance 2400 4 true" "effect give $A night_vision 2400 0 true" >/dev/null; }
echo "INFO stopping the server right after the purchase (growth must resume after the restart)"
grep -q "expanded plot 0 from 65 to 97" $LOG && echo "INFO growth finished before the stop (resume check not meaningful)"
restart
waitlog "expanded plot 0 from 65 to 97" 120 && echo "PASS $(grep -o 'expanded plot 0 from 65 to 97 in [0-9]* ticks' $LOG | tail -1)" || { echo "FAIL border never grew"; FAILS=$((FAILS+1)); }
check "biome kept over the restart" "Test passed" "$(biome "$(X 0) $H $(Z 0)" minecraft:meadow)"
R "clear $A" "give $A $SHOVEL" >/dev/null; CLA key 1 >/dev/null
check "new east gate at x+48" "Test passed" "$(blk "$(X 48) $((H+1)) $(Z 0)" minecraft:oak_fence_gate)"
check "new corner fence" "Test passed" "$(blk "$(X 48) $((H+1)) $(Z 48)" minecraft:oak_fence)"
check "old fence removed" "Test passed" "$(blk "$(X 32) $((H+1)) $(Z 10)" minecraft:air)"
check "old gate removed" "Test passed" "$(blk "$(X 32) $((H+1)) $(Z 0)" minecraft:air)"
check "new ground flat at x+40" "Test passed" "$(blk "$(X 40) $H $(Z -30)" minecraft:grass_block)"
check "player build inside kept" "Test passed" "$(blk "$(X 20) $((H+1)) $(Z 20)" minecraft:gold_block)"
check "wheat field kept" "Test passed" "$(blk "$(X -11) $((H+1)) $(Z 1)" minecraft:wheat)"
check "new area takes the plot biome" "Test passed" "$(biome "$(X 55) $H $(Z 0)" minecraft:meadow)"
check "after: owner digs at x+40" "Test passed" "$(digat 40 5)"
R "execute as $A run nxile farm buy border" >/dev/null
waitlog "expanded plot 0 from 97 to 129" 120 && echo "PASS 129 tier" || { echo "FAIL 129 tier"; FAILS=$((FAILS+1)); }
check "129 gate at x+64" "Test passed" "$(blk "$(X 64) $((H+1)) $(Z 0)" minecraft:oak_fence_gate)"
R "execute as $A run nxile farm buy border" >/dev/null; sleep 1
check "no fourth tier, nothing charged" "^$((w2-768-2048))$" "$(W $A)"

echo "=== dig tiers"
pit(){ R "execute in $F run fill $(X $1) $((H-$2+1)) $(Z $1) $(X $1) $H $(Z $1) air" "execute in $F run setblock $(X $1) $((H-$2)) $(Z $1) minecraft:dirt" "execute in $F run tp $A $(h $(X $1)) $((H-$2+1)) $(h $(Z $1)) 0 90" >/dev/null; sleep 2
  for i in 1 2 3; do CLA click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1; blk "$(X $1) $((H-$2)) $(Z $1)" minecraft:air | grep -q passed && break; done; blk "$(X $1) $((H-$2)) $(Z $1)" minecraft:air; }
check "before: owner cannot dig at H-20" "Test failed" "$(pit 24 20)"
R "execute as $A run nxile farm buy dig" >/dev/null; sleep 1
check "after 24: owner digs at H-20" "Test passed" "$(pit 26 20)"
check "after 24: owner cannot dig at H-30" "Test failed" "$(pit 28 30)"
R "execute as $A run nxile farm buy dig" >/dev/null; sleep 1
check "after 40: owner digs at H-38" "Test passed" "$(pit 30 38)"

echo "=== weather lock + snow biome: clear sky, no snow, water stays water"
R "execute as $A run nxile farm biome snow" >/dev/null; waitlog "plot 0 biome snow" 30 || true
R "execute as $A run nxile farm buy weather" >/dev/null; sleep 1
check "weather lock bought, clear on" "clear true" "$(stats)"
R "execute in $F run fill $(X -64) $((H+1)) $(Z -64) $(X 64) $((H+1)) $(Z 64) minecraft:air replace minecraft:snow" "weather rain" "gamerule randomTickSpeed 40" >/dev/null
R "execute in $F run tp $A $(h $(X 0)) $((H+1)) $(h $(Z 10)) 180 -10" >/dev/null; sleep 30
CLA screenshot farm-weather-clear-inside.png >/dev/null
check "no snow fell in the clear plot" "No blocks were filled\|Successfully filled 0" "$(R "execute in $F run fill $(X -60) $((H+1)) $(Z -60) $(X 60) $((H+1)) $(Z 60) minecraft:air replace minecraft:snow")"
R "execute as $A run nxile farm weather natural" >/dev/null; sleep 30
CLA screenshot farm-weather-natural-inside.png >/dev/null
SN=$(R "execute in $F run fill $(X -60) $((H+1)) $(Z -60) $(X 60) $((H+1)) $(Z 60) minecraft:air replace minecraft:snow")
echo "INFO natural weather, snow layers in 30 s: $SN"
check "natural weather lets snow fall (control)" "Successfully filled [1-9]" "$SN"
check "field water not frozen in the snow plot" "Test passed" "$(blk "$(X -10) $H $(Z 0)" minecraft:water)"
R "execute as $A run nxile farm weather clear" "gamerule randomTickSpeed 3" >/dev/null

echo "=== restart: biome and upgrades persist"
restart
check "snow biome kept" "Test passed" "$(R "execute in $F if biome $(X 0) $H $(Z 0) minecraft:snowy_plains")"
check "upgrades kept" "half 64; dig 40; clear true" "$(stats)"
R "weather clear" >/dev/null
echo "farm upgrade FAILS: $FAILS"
