#!/usr/bin/env bash
# Farm realm checks (valley plot, visiting, trust, open/close, dig limit, animal protection, no hostiles, no structures).
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up` with a fresh farm realm (no plots yet).
# Starts a second client (NxileTestB, ~/nxile-test/lclient2, display :80) and stops it at the end.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
h(){ awk "BEGIN{print $1+0.5}"; }   # block centre; "$x.5" is the wrong block when x is negative
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB; F=nxile:farm_realm
LOG=$S/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-140)"; FAILS=$((FAILS+1)); fi; }
posy(){ R "data get entity $1 Pos" | sed -n 's/.*\[[-0-9.]*d, \([-0-9.]*\)d.*/\1/p' | cut -d. -f1; }
dimof(){ R "data get entity $1 Dimension"; }
blk(){ R "execute in $F if block $1 $2"; }   # "Test passed" / "Test failed"
waitlog(){ for i in $(seq 1 $2); do grep -q "$1" $LOG && return 0; sleep 1; done; return 1; }
SHOVEL='minecraft:diamond_shovel[enchantments={levels:{"minecraft:efficiency":5}}]'

echo "=== second client (B) starting in the background"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 6G >/dev/null || echo "FAIL B launch"

echo "=== A's first visit builds the valley plot"
R "effect give $A resistance 1200 4 true" "effect give $A night_vision 1200 0 true" >/dev/null
T0=$(date +%s)
R "execute as $A run nxile farm" >/dev/null
waitlog "nxile-farm\] built plot 0" 240 && echo "PASS plot 0 built in $(( $(date +%s)-T0 ))s: $(grep -o 'built plot 0 at y [0-9]* in [0-9]* ticks' $LOG | tail -1)" || { echo "FAIL plot 0 never built"; FAILS=$((FAILS+1)); }
sleep 2
check "A arrived in the farm realm" "$F" "$(dimof $A)"
H=$(grep -o 'built plot 0 at y [0-9]*' $LOG | tail -1 | awk '{print $NF}')
read CX CZ <<< "$(grep -o 'plot 0 site [-0-9]* [-0-9]*' $LOG | tail -1 | awk '{print $4, $5}')"
echo "INFO plot 0 site: $(grep -o 'plot 0 site .*' $LOG | tail -1)"
X(){ echo "$((CX+$1))"; }; Z(){ echo "$((CZ+$1))"; }   # plot-relative coordinates
echo "plot height H=$H, A stands at y $(posy $A)"
check "A stands on the plot surface" "^$((H+1))$" "$(posy $A)"
check "grass at the plot centre" "Test passed" "$(blk "$(X 0) $H $(Z 0)" minecraft:grass_block)"
check "north gate" "Test passed" "$(blk "$(X 0) $((H+1)) $(Z -32)" minecraft:oak_fence_gate)"
check "east gate" "Test passed" "$(blk "$(X 32) $((H+1)) $(Z 0)" minecraft:oak_fence_gate)"
check "corner fence" "Test passed" "$(blk "$(X 32) $((H+1)) $(Z 32)" minecraft:oak_fence)"
check "wheat in the field" "Test passed" "$(blk "$(X -11) $((H+1)) $(Z 1)" minecraft:wheat)"
check "no cabin (old cabin spot is open air)" "Test passed" "$(blk "$(X 10) $((H+2)) $(Z 0)" minecraft:air)"
CLEAR=0
for q in "-31 -31 -1 -1" "0 -31 31 -1" "-31 0 -1 31" "0 0 31 31"; do set -- $q
  R "execute in $F if blocks $(X $1) $((H+2)) $(Z $2) $(X $3) $((H+21)) $(Z $4) $(X $1) 300 $(Z $2) all" | grep -q "Test passed" && CLEAR=$((CLEAR+1)); done
check "plot is clear: nothing 1-20 blocks above the surface inside the fence (4 quarters)" "^4$" "$CLEAR"

echo "=== scenery screenshots"
CLA key F1 >/dev/null
R "gamemode spectator $A" >/dev/null
R "execute in $F run tp $A $(h $(X 0)) $((H+22)) $(h $(Z 52)) 180 22" >/dev/null; CLA wait-ready --expect-load 15 --settle 12 >/dev/null; CLA screenshot farm-valley-south.png >/dev/null
R "execute in $F run tp $A $(h $(X 70)) $((H+40)) $(h $(Z 70)) 135 25" >/dev/null; sleep 2; CLA wait-ready --settle 12 >/dev/null; CLA screenshot farm-valley-corner.png >/dev/null
R "execute in $F run tp $A $(h $((CX-1))) $((H+80)) $(h $((CZ-1))) 0 89" >/dev/null; sleep 2; CLA wait-ready --settle 12 >/dev/null; CLA screenshot farm-valley-top.png >/dev/null
R "execute in $F run tp $A $(h $(X -90)) $((H+30)) $(h $(Z -60)) -60 15" >/dev/null; sleep 2; CLA wait-ready --settle 12 >/dev/null; CLA screenshot farm-valley-west.png >/dev/null
R "gamemode survival $A" >/dev/null
R "execute in $F run tp $A $(h $(X 0)) $((H+1)) $(h $(Z 6)) 180 0" >/dev/null; sleep 4; CLA screenshot farm-arrival.png >/dev/null
CLA key F1 >/dev/null

echo "=== no hostiles, no structures"
R "execute in $F run summon minecraft:zombie $(X 3) $((H+1)) $(Z 3)" >/dev/null
R "execute in $F run summon born_in_chaos_v1:maggot $(X 4) $((H+1)) $(Z 3)" >/dev/null
R "execute in nxile:haven run summon born_in_chaos_v1:maggot 0 70 0" >/dev/null; sleep 1
check "summoned zombie refused in the farm realm" "Test failed" "$(R "execute in $F if entity @e[type=minecraft:zombie,x=0,y=0,z=0,distance=..400]")"
check "no Born in Chaos mob in the farm realm" "Test failed" "$(R "execute in $F if entity @e[type=born_in_chaos_v1:maggot,x=0,y=0,z=0,distance=..400]")"
check "no Born in Chaos mob in the Haven" "Test failed" "$(R "execute in nxile:haven if entity @e[type=born_in_chaos_v1:maggot]")"
UND=$(R "execute in $F if entity @e[type=#minecraft:undead,x=0,y=0,z=0,distance=..3000]")
echo "INFO undead-tagged entities in the farm realm: $UND"
R "execute in $F as @e[type=#minecraft:undead,x=0,y=0,z=0,distance=..3000,limit=8] run say undead-here" >/dev/null; sleep 1
grep "undead-here" $LOG | tail -8 | sed 's/.*\]: /INFO   /'
check "no monster spawned in the farm realm (hostile categories)" "Test failed" "$(R "execute in $F if entity @e[type=#c:hostile_mobs,x=0,y=0,z=0,distance=..3000]" "execute in $F if entity @e[type=minecraft:zombie,x=0,y=0,z=0,distance=..3000]" | grep -m1 'Test passed' || echo 'Test failed')"
# /locate scans hundreds of chunks on the main thread and trips the watchdog: check the loaded land instead
check "no villagers or golems in the loaded farm land (no villages)" "Test failed" "$(R "execute in $F if entity @e[type=minecraft:villager,x=0,y=0,z=0,distance=..3000]" "execute in $F if entity @e[type=minecraft:iron_golem,x=0,y=0,z=0,distance=..3000]" | grep -m1 'Test passed' || echo 'Test failed')"

echo "INFO mob kinds near the plot (sampled): $(for i in $(seq 1 25); do R "execute in $F run data get entity @e[type=!player,type=!item,type=!minecraft:block_display,x=$CX,y=$H,z=$CZ,distance=..160,limit=1,sort=random] id"; done | grep -o '"[a-z_]*:[a-z_/]*"' | sort | uniq -c | tr '
' ' ')"
echo "=== B visits A's realm (open by default)"
CLB wait-title --timeout 1200 >/dev/null; CLB wait-joined --timeout 900 >/dev/null || { echo "FAIL B never joined"; FAILS=$((FAILS+1)); }
R "execute as $B run hub" "effect give $B resistance 1200 4 true" "clear $B" "give $B $SHOVEL" >/dev/null; sleep 2
R "execute as $B run nxile farm visit $A" >/dev/null; sleep 3; CLB wait-ready --expect-load 15 >/dev/null
check "B arrived in A's realm" "$F" "$(dimof $B)"
check "B is inside A's plot" "Test passed" "$(R "execute in $F if entity @a[name=$B,x=$(X -32),y=-64,z=$(Z -32),dx=64,dy=400,dz=64]")"
CLB key 1 >/dev/null
R "execute in $F run setblock $(X 5) $H $(Z 10) minecraft:grass_block" "execute in $F run tp $B $(h $(X 5)) $((H+1)) $(h $(Z 10)) 0 90" >/dev/null; sleep 2
CLB click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1
check "visitor cannot break blocks" "Test passed" "$(blk "$(X 5) $H $(Z 10)" minecraft:grass_block)"
R "execute in $F run summon minecraft:cow $(h $(X 5)) $((H+1)) $(h $(Z 7)) {NoAI:1b,Rotation:[0f,0f],Tags:[\"nx_cow\"]}" "execute in $F run tp $B $(h $(X 5)) $((H+1)) $(h $(Z 9)) 180 25" >/dev/null; sleep 2
CLB click 0.5 0.5 --no-move >/dev/null; sleep 1
check "visitor cannot hurt A's animals" "10.0f" "$(R "data get entity @e[tag=nx_cow,limit=1] Health")"
CLB screenshot farm-visitor.png >/dev/null
R "execute in $F run setblock $(X 0) $((H+1)) $(Z 32) minecraft:oak_fence_gate[facing=south,open=false]" "execute in $F run tp $B $(h $(X 0)) $((H+1)) $(h $(Z 30)) 0 25" >/dev/null; sleep 2
for i in 1 2 3; do CLB click 0.5 0.5 --button right --no-move >/dev/null; sleep 1; blk "$(X 0) $((H+1)) $(Z 32)" "minecraft:oak_fence_gate[open=true]" | grep -q passed && break; done
blk "$(X 0) $((H+1)) $(Z 32)" "minecraft:oak_fence_gate[open=true]" | grep -q passed || CLB screenshot fail-gate.png >/dev/null
check "visitor can open a fence gate (to walk out of the pen)" "Test passed" "$(blk "$(X 0) $((H+1)) $(Z 32)" "minecraft:oak_fence_gate[open=true]")"
T1=$(date +%s%N); R "execute as $B run nxile farm visit NoSuchPlayerXyz" >/dev/null; T2=$(date +%s%N)
check "unknown name answers at once (no web lookup), ms" "^[0-9]\{1,3\}$" "$(( (T2-T1)/1000000 ))"

echo "=== A trusts B"
R "execute as $A run nxile farm trust $B" >/dev/null; sleep 1
R "execute in $F run tp $B $(h $(X 5)) $((H+1)) $(h $(Z 10)) 0 90" >/dev/null; sleep 2
for i in 1 2 3; do CLB click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1; blk "$(X 5) $H $(Z 10)" minecraft:air | grep -q passed && break; done
blk "$(X 5) $H $(Z 10)" minecraft:air | grep -q passed || CLB screenshot fail-trusted-break.png >/dev/null
check "trusted B can break blocks" "Test passed" "$(blk "$(X 5) $H $(Z 10)" minecraft:air)"
R "execute in $F run tp $B $(h $(X 5)) $((H+1)) $(h $(Z 9)) 180 25" >/dev/null; sleep 2
CLB click 0.5 0.5 --no-move >/dev/null; sleep 1
check "trusted B can hit the cow (health below 10)" "[0-9]f$" "$(R "data get entity @e[tag=nx_cow,limit=1] Health" | grep -v '10.0f')"
R "kill @e[tag=nx_cow]" >/dev/null

echo "=== dig limit (owner): 12 blocks below the surface"
R "clear $A" "give $A $SHOVEL" >/dev/null; CLA key 1 >/dev/null
R "execute in $F run fill $(X 20) $((H-11)) $(Z 20) $(X 20) $((H-10)) $(Z 20) air" "execute in $F run setblock $(X 20) $((H-12)) $(Z 20) minecraft:dirt" "execute in $F run tp $A $(h $(X 20)) $((H-11)) $(h $(Z 20)) 0 90" >/dev/null; sleep 2
for i in 1 2 3; do CLA click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1; blk "$(X 20) $((H-12)) $(Z 20)" minecraft:air | grep -q passed && break; done
blk "$(X 20) $((H-12)) $(Z 20)" minecraft:air | grep -q passed || CLA screenshot fail-owner-dig.png >/dev/null
check "owner digs at H-12" "Test passed" "$(blk "$(X 20) $((H-12)) $(Z 20)" minecraft:air)"
R "execute in $F run fill $(X 24) $((H-13)) $(Z 24) $(X 24) $((H-12)) $(Z 24) air" "execute in $F run setblock $(X 24) $((H-14)) $(Z 24) minecraft:dirt" "execute in $F run tp $A $(h $(X 24)) $((H-13)) $(h $(Z 24)) 0 90" >/dev/null; sleep 2
CLA click 0.5 0.5 --no-move --hold 0.6 >/dev/null; sleep 1
check "owner cannot dig at H-14" "Test passed" "$(blk "$(X 24) $((H-14)) $(Z 24)" minecraft:dirt)"

echo "=== close: untrusted players cannot visit"
R "execute as $A run nxile farm untrust $B" "execute as $A run nxile farm close" "execute as $B run hub" >/dev/null; sleep 2
R "execute as $B run nxile farm visit $A" >/dev/null; sleep 2
check "B refused while closed" "nxile:haven" "$(dimof $B)"
R "execute as $A run nxile farm trust $B" >/dev/null; sleep 1
R "execute as $B run nxile farm visit $A" >/dev/null; sleep 2
check "trusted B may visit a closed realm" "$F" "$(dimof $B)"
R "execute as $A run nxile farm open" "execute as $A run nxile farm untrust $B" >/dev/null

echo "=== restart in the middle of B's first build: the plot must rebuild, not load as an old flat plot"
R "execute as $B run hub" >/dev/null; sleep 1
R "execute as $B run nxile farm" >/dev/null; sleep 1
grep -q "nxile-farm\] built plot 1" $LOG && echo "INFO plot 1 finished before the stop (restart check not meaningful)"
CLA stop >/dev/null; CLB stop >/dev/null
python3 $T/rcon.py stop >/dev/null 2>&1; PID=$(cat $S/server.pid); for i in $(seq 1 60); do kill -0 $PID 2>/dev/null || break; sleep 2; done
KEEP=1 bash $T/altair_boot.sh >/dev/null 2>&1 || echo "FAIL server restart"
CLB launch --name $B --server 127.0.0.1:25941 --xmx 6G >/dev/null; CLB wait-title --timeout 1200 >/dev/null; CLB wait-joined --timeout 900 >/dev/null || echo "FAIL B rejoin"
R "effect give $B resistance 1200 4 true" "execute as $B run hub" >/dev/null; sleep 2

echo "=== B's own plot"
R "execute as $B run nxile farm" >/dev/null
waitlog "nxile-farm\] built plot 1" 240 && echo "PASS plot 1 built after the restart: $(grep -o 'built plot 1 at y [0-9]* in [0-9]* ticks' $LOG | tail -1)" || { echo "FAIL plot 1 not rebuilt after the restart"; FAILS=$((FAILS+1)); }
sleep 2
H1=$(grep -o 'built plot 1 at y [0-9]*' $LOG | tail -1 | awk '{print $NF}')
read BX BZ <<< "$(grep -o 'plot 1 site [-0-9]* [-0-9]*' $LOG | tail -1 | awk '{print $4, $5}')"
echo "INFO plot 1 site: $(grep -o 'plot 1 site .*' $LOG | tail -1)"
check "B is on its own plot (site of plot 1)" "Test passed" "$(R "execute in $F if entity @a[name=$B,x=$((BX-32)),y=-64,z=$((BZ-32)),dx=64,dy=400,dz=64]")"
check "B stands on its plot surface" "^$((H1+1))$" "$(posy $B)"
R "gamemode spectator $B" >/dev/null; R "execute in $F run tp $B $(h $BX) $((H1+24)) $(h $((BZ+52))) 180 22" >/dev/null; sleep 2; CLB wait-ready --settle 12 >/dev/null; CLB key F1 >/dev/null; CLB screenshot farm-valley-b.png >/dev/null; CLB key F1 >/dev/null; R "gamemode survival $B" >/dev/null

echo "=== station board (chat list with Visit links)"
R "execute as $B run hub" >/dev/null; CLB wait-ready --expect-load 15 >/dev/null
R "execute as $B run nxile farm list" >/dev/null; sleep 1
CLB key t >/dev/null; sleep 1; CLB screenshot farm-board.png >/dev/null; CLB key ESC >/dev/null
check "errors in the log from nxile-farm" "^0$" "$(grep -c 'building plot .* failed' $LOG)"

CLB stop >/dev/null
echo "done: $FAILS failed check(s)"
