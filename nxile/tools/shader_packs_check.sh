#!/usr/bin/env bash
# Loads each shader pack in ~/nxile-test/shaders on the test client beside the whole mod list and takes a day, a sunset
# and a night picture. Run on altair: nice -n 19 ionice -c3 bash shader_packs_check.sh. Waits while another client runs.
set -u
T=~/nxile-test; G=$T/lclient/game; O=$T/shader-shots; N=NxileTestA; mkdir -p $O; rm -f $O/*.png
export NX_NEOFORGE=21.1.268 NX_DISPLAY=79
CL(){ python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
busy(){ for p in $(pgrep -x java); do readlink /proc/$p/cwd; done | grep -q "lclient/game"; }
for i in $(seq 1 120); do busy || break; sleep 20; done; busy && { echo "another client is still running"; exit 3; }
ss -ltn | grep -qE ':(25941|25942|25951) ' && { echo "a Nxile test server is in use"; exit 3; }
use(){ printf 'enableShaders=true\nshaderPack=%s\nmaxShadowRenderDistance=32\n' "$1" > $G/config/iris.properties; }
cat > $O/prestart.sh <<EOP
mkdir -p $G/shaderpacks; cp $T/shaders/*.zip $G/shaderpacks/
sed -i "s/^key_iris.keybind.reload:.*/key_iris.keybind.reload:key.keyboard.delete/" $G/options.txt $G/config/defaultoptions/keybindings.txt
printf 'enableShaders=false\n' > $G/config/iris.properties
EOP
cd $T; CLIENT_PRESTART="bash $O/prestart.sh" NAME=$N bash ingame_check.sh up 2>&1 | tail -4
R "gamemode spectator $N" "gamerule doDaylightCycle false" "gamerule doWeatherCycle false" "weather clear" >/dev/null
R "execute in minecraft:overworld run forceload add -32 -32 120 120" >/dev/null; sleep 30
R "execute in minecraft:overworld run tp $N 90.5 115 90.5 135 18" >/dev/null; sleep 60
CL screenshot $O/_off.png >/dev/null
L=$G/logs/latest.log
for z in $G/shaderpacks/*.zip; do
  f=$(basename "$z"); k=$(echo "$f" | cut -c1-14 | tr -dc A-Za-z)
  from=$(wc -l < $L); use "$f"; CL key DELETE >/dev/null; sleep 45
  echo "== $f"; tail -n +$((from+1)) $L | grep -aiE "shaderpack|shader pack|failed|error|exception" | cut -c1-260 | sort | uniq -c | head -12
  for t in 1000 12600 18000; do R "time set $t" >/dev/null; sleep 12; CL screenshot $O/$k-$t.png >/dev/null; done
  nvidia-smi --query-gpu=memory.used --format=csv,noheader
done
R "execute in minecraft:overworld run forceload remove all" "gamerule doDaylightCycle true" "gamerule doWeatherCycle true" >/dev/null
[ -n "${KEEP:-}" ] && { use ""; CL key DELETE >/dev/null; echo "DONE"; exit 0; }
bash ingame_check.sh down 2>&1 | tail -2
for z in $T/shaders/*.zip; do rm -f "$G/shaderpacks/$(basename "$z")"; done
printf 'enableShaders=false\n' > $G/config/iris.properties
echo "DONE"
