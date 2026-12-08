#!/usr/bin/env bash
# Owner-approval screenshots on a fresh farm realm: arrival prompt and upgrades menu with prices, then A's plot in each
# biome (from above the south fence) and the field close up. Run on altair after `ingame_check.sh up` with the farm
# realm reset (no plots yet). Client A only. Leaves the plot in meadow.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
h(){ awk "BEGIN{print $1+0.5}"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; F=nxile:farm_realm; LOG=$S/logs/latest.log
waitlog(){ for i in $(seq 1 $2); do grep -q "$1" $LOG && return 0; sleep 1; done; return 1; }
R "effect give $A resistance 2400 4 true" "effect give $A night_vision 2400 0 true" "clear $A" "weather clear" "time set noon" >/dev/null
R "numismatics deduct $A $(R "nxile wallet $A" | sed -n 's/.* wallet \([0-9]*\) Nx Coins.*/\1/p')" "give $A numismatics:crown 6" >/dev/null
R "execute as $A run nxile farm" >/dev/null
waitlog "nxile-farm\] built plot 0" 240 || { echo "plot never built"; exit 1; }
sleep 3; CLA screenshot farm-arrival-prompt.png >/dev/null && echo "shot arrival"
H=$(grep -o 'built plot 0 at y [0-9]*' $LOG | tail -1 | awk '{print $NF}')
read CX CZ <<< "$(grep -o 'plot 0 site [-0-9]* [-0-9]*' $LOG | tail -1 | awk '{print $4, $5}')"
X(){ echo "$((CX+$1))"; }; Z(){ echo "$((CZ+$1))"; }
echo "plot $CX $CZ H=$H"
sleep 8; R "execute as $A run nxile farm upgrades" >/dev/null; sleep 1
CLA screenshot farm-upgrades-menu.png >/dev/null && echo "shot menu"
R "gamemode spectator $A" >/dev/null
CLA key F1 >/dev/null
for b in meadow desert swamp snow cherry; do
  R "execute as $A run nxile farm biome $b" >/dev/null; sleep 3
  R "execute in $F run tp $A $(h $(X 0)) $((H+26)) $(h $(Z 84)) 180 24" >/dev/null
  CLA wait-ready --expect-load 10 --settle 10 >/dev/null; CLA screenshot farm-biome-$b.png >/dev/null && echo "shot $b"
done
R "execute in $F run tp $A $(h $(X -10)) $((H+4)) $(h $(Z 9)) 180 30" >/dev/null; sleep 3
CLA wait-ready --settle 6 >/dev/null; CLA screenshot farm-biome-cherry-field.png >/dev/null
CLA key F1 >/dev/null
R "execute as $A run nxile farm biome meadow" "gamemode survival $A" >/dev/null; sleep 1
echo "shots done"
