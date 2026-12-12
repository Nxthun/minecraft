#!/usr/bin/env bash
# World-gen x shaders comparison on altair. Each candidate gets a fresh world on the same seed, a Chunky pregen
# (radius 320), a 9x9 surface scan (step 96) that finds its own peak and a typical land spot, then stills from four
# camera spots and one fly-through clip, all twice: shaders off, then Complementary Reimagined on (Iris, F9 toggles; K belongs to Puffish Skills).
# Output: lclient/shots/wg2-<V>-<spot>-<off|on>.png, wg/clips/<V>-fly-<off|on>.mp4, wg/stats-<V>.txt, wg/summary2.txt.
# Backs up server/world first and restores it at the end. Usage: bash wg_compare.sh [variant ...]  (default: all)
set -u
T=~/nxile-test; S=$T/server; G=$T/lclient/game
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; O=minecraft:overworld
OUT=$T/wg; mkdir -p $OUT/clips
SUM=$OUT/summary2.txt
TC=config/tectonic.json
JJ=$T/dl/jjthunder/JJThunder_v0.6.0.zip
SP=ComplementaryReimagined_r5.10.1.zip

pre_for(){ echo -n "cp $OUT/tectonic.json.orig $TC; "; case $1 in
  A_current) echo "true";;
  B_tect_tall) echo "sed -i 's/\"max_y\": 320/\"max_y\": 640/; s/\"vertical_scale\": 1.125/\"vertical_scale\": 2.0/; s/\"elevation_boost\": 0.0/\"elevation_boost\": 0.25/' $TC";;
  C_tect_wide) echo "sed -i 's/\"continents_scale\": 0.09/\"continents_scale\": 0.05/; s/\"erosion_scale\": 0.18/\"erosion_scale\": 0.10/; s/\"ridge_scale\": 0.19/\"ridge_scale\": 0.12/; s/\"vertical_scale\": 1.125/\"vertical_scale\": 1.4/' $TC";;
  D_jjthunder) echo "mkdir -p world/datapacks && cp $JJ world/datapacks/";;
  E_terralith) echo "true";;
esac; }
exc_for(){ case $1 in D_jjthunder|E_terralith) echo "tectonic";; *) echo "";; esac; }
tick_for(){ case $1 in D_jjthunder) echo "-1";; *) echo "60000";; esac; }   # 2096-tall world: spawn gen outlasts the 60 s watchdog

# client files, after ingame_check installs the client: shader pack present, selected but off, F9 bound to Iris "toggle shaders"
# Clouds off in both states: high cameras sit above the shader cloud layer and see only cloud.
# (Default Options re-applies keybindings.txt; options.txt needs a version line or the 1.12 key datafixer chokes on key names)
CLIENT_PREP="mkdir -p $G/shaderpacks && cp -n $OUT/$SP $G/shaderpacks/ && sed -i '/^enableShaders=/d; /^shaderPack=/d' $G/config/iris.properties && sed -i '\$a enableShaders=false' $G/config/iris.properties && sed -i '\$a shaderPack=$SP' $G/config/iris.properties && sed -i 's/^key_iris.keybind.toggleShaders:.*/key_iris.keybind.toggleShaders:key.keyboard.f9/' $G/config/defaultoptions/keybindings.txt && grep -q '^version:' $G/options.txt || sed -i '1i version:3955' $G/options.txt ; sed -i '/^key_iris.keybind.toggleShaders:/d' $G/options.txt && sed -i '\$a key_iris.keybind.toggleShaders:key.keyboard.f9' $G/options.txt && sed -i 's/^renderClouds:.*/renderClouds:\"false\"/' $G/options.txt"

[ -f $OUT/tectonic.json.orig ] || cp $S/$TC $OUT/tectonic.json.orig
[ -d $S/world-main ] || { [ -d $S/world ] && mv $S/world $S/world-main && echo "backed up world -> world-main"; }

# "positioned over" needs the column loaded: go there first, retry until it is
over(){ # x z heightmap above yaw pitch
  R "execute in $O run tp $A $1 320 $2" >/dev/null
  for k in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 1; R "execute in $O positioned $1 0 $2 positioned over $3 run tp $A ~ ~$4 ~ $5 $6" | grep -q "not loaded" || return 0; done
  echo "column $1 $2 never loaded" >&2; return 1; }
posy(){ R "data get entity $A Pos" | sed -n 's/.*\[[-0-9.]*d, \([-0-9.]*\)d.*/\1/p' | cut -d. -f1; }
cam(){ R "execute in $O run tp $A $1 $2 $3 facing $4 $5 $6" >/dev/null; }
shoot(){ # spot state
  set -- $1 $2 ${SPOT[$1]}
  [ $1 = sunset ] && R "time set 12700" >/dev/null || R "time set 6000" >/dev/null
  cam $3 $4 $5 $6 $7 $8; sleep 2
  CLA wait-ready --settle 18 >/dev/null; CLA screenshot wg2-$V-$1-$2.png >/dev/null; }
fly(){ # state: 9.5 s clip, flying north toward the peak by rcon teleports (same path both times; wg_video.py
  # lines the two clips up on their first moving frame)
  R "time set 6000" >/dev/null; cam ${FLY[@]}; sleep 2; CLA wait-ready --settle 15 >/dev/null
  DISPLAY=:79 ffmpeg -loglevel error -y -f x11grab -framerate 30 -video_size 1280x720 -i :79.0+0,0 -t 9.5 \
    -c:v libx264 -preset veryfast -crf 16 -pix_fmt yuv420p $OUT/clips/$V-fly-$1.mp4 < /dev/null & FP=$!
  sleep 1; python3 $T/rcon_fly.py $A 150 0.55 >/dev/null; wait $FP; }

for V in ${@:-A_current B_tect_tall C_tect_wide D_jjthunder E_terralith}; do
  echo "=== $V $(date +%T)"
  NAME=$A bash $T/ingame_check.sh down >/dev/null 2>&1
  CLIENT_PRESTART="$CLIENT_PREP" MAXTICK=$(tick_for $V) FRESH=1 EXCLUDE="$(exc_for $V)" PRESTART="$(pre_for $V)" NAME=$A bash $T/ingame_check.sh up > $OUT/$V-up.log 2>&1
  grep -q "joined" $OUT/$V-up.log || { echo "$V: up failed: $(tail -2 $OUT/$V-up.log | tr '\n' ' ')"; echo "$V | up failed" >> $SUM; continue; }
  BOOT=$(grep -o "result: done after [0-9]* s" $OUT/$V-up.log | grep -o "[0-9]*")
  grep -h "prestart\|excluded" $OUT/$V-up.log | head -3; grep -h "max_y\|vertical_scale" $S/$TC | tr -s ' ' | tr '\n' ' '; echo
  DP=$(R "datapack list enabled" | grep -o "file/[^]]*" | tr '\n' ' ')
  R "gamemode spectator $A" "effect clear $A" "time set 6000" "weather clear" "gamerule doDaylightCycle false" "gamerule doWeatherCycle false" >/dev/null
  R "execute in $O run tp $A 0 200 0" >/dev/null; sleep 5
  P0=$(date +%s)
  R "chunky world $O" "chunky center 0 0" "chunky radius 320" "chunky start" >/dev/null
  until grep -q "Task finished for $O" $S/logs/latest.log 2>/dev/null; do sleep 5; [ $(( $(date +%s) - P0 )) -gt 2400 ] && { echo "pregen timeout"; break; }; done
  PG=$(( $(date +%s) - P0 ))
  CH=$(grep -o "Task finished for $O. Processed: [0-9]* chunks" $S/logs/latest.log | grep -o "[0-9]* chunks" | tail -1)
  sleep 10; TPS=$(R "tick query" | grep -oE "Average time per tick: [0-9.]+ms|P95: [0-9.]+ms" | grep -oE "[0-9.]+ms" | tr -d m | tr -d s | tr '\n' ' ')
  # surface scan: height of motion_blocking_no_leaves, water if the block under it is water, floating if air 6 below
  : > $OUT/scan-$V.txt
  for i in -4 -3 -2 -1 0 1 2 3 4; do for j in -4 -3 -2 -1 0 1 2 3 4; do
    x=$((i*96)); z=$((j*96))
    over $x $z motion_blocking_no_leaves 0 0 90 || continue
    y=$(posy); w=0
    R "execute in $O positioned $x 0 $z positioned over motion_blocking_no_leaves if block ~ ~-1 ~ minecraft:water" | grep -q "passed" && w=1
    # floating islands / sky structures: air 6 blocks under the top block -> not ground (w=2, left out of land stats)
    [ $w = 0 ] && R "execute in $O positioned $x 0 $z positioned over motion_blocking_no_leaves if block ~ ~-6 ~ minecraft:air" | grep -q "passed" && w=2
    echo "$x $z $y $w" >> $OUT/scan-$V.txt
  done; done
  NS=$(wc -l < $OUT/scan-$V.txt); NW=$(awk '$4==1' $OUT/scan-$V.txt | wc -l)
  read PX PZ PY < <(awk '$4==0' $OUT/scan-$V.txt | sort -k3,3n | tail -1 | awk '{print $1, $2, $3}')
  [ -z "${PY:-}" ] && { PX=0; PZ=0; PY=64; }
  LMED=$(awk '$4==0{print $3}' $OUT/scan-$V.txt | sort -n | awk '{a[NR]=$1} END{print (NR? a[int((NR+1)/2)] : 64)}')
  LMIN=$(awk '$4==0{print $3}' $OUT/scan-$V.txt | sort -n | head -1)
  # typical land spot: land height nearest the median, at least 150 blocks from the peak
  read LX LZ LY < <(awk -v m=$LMED -v px=$PX -v pz=$PZ '$4==0 && ($1-px)^2+($2-pz)^2 > 22500 {d=$3-m; if(d<0)d=-d; print d, $1, $2, $3}' $OUT/scan-$V.txt | sort -n | head -1 | awk '{print $2, $3, $4}')
  [ -z "${LY:-}" ] && { LX=$PX; LZ=$PZ; LY=$PY; }
  OY=$(( PY + 90 > 250 ? PY + 90 : 250 ))
  declare -A SPOT=(
    [peak]="$PX $((PY+15)) $((PZ+150)) $PX $((PY-10)) $PZ"
    [land]="$((LX+50)) $((LY+30)) $((LZ+50)) $LX $LY $LZ"
    [overview]="0 $OY 330 0 $LMED -40"
    [sunset]="$((PX+160)) $((PY+15)) $PZ $PX $((PY-5)) $PZ" )
  FLY=($PX $((PY+30)) $((PZ+210)) $PX $((PY+15)) $PZ)
  REG=$(du -sh $S/world/region | cut -f1)
  CLA key F1 >/dev/null
  for s in peak land overview sunset; do shoot $s off; done; fly off
  CLA key F9 >/dev/null; sleep 30; CLA wait-ready --settle 5 >/dev/null
  for s in peak land overview sunset; do shoot $s on; done; fly on
  CLA key F9 F1 >/dev/null
  cat > $OUT/stats-$V.txt <<EOF
boot=$BOOT
pregen_s=$PG
chunks=${CH% chunks}
tick_ms=$TPS
peak=$PY
land_median=$LMED
land_min=${LMIN:-}
water=$NW/$NS
region=$REG
datapacks=$DP
EOF
  LINE="$V | boot ${BOOT}s | pregen r320 $CH in ${PG}s | peak $PY at $PX,$PZ, land median $LMED, water $NW of $NS | region $REG | tick avg/p95 $TPS ms | datapacks $DP"
  echo "$LINE"; echo "$LINE" >> $SUM
  ls $T/lclient/shots/wg2-$V-* $OUT/clips/$V-* 2>/dev/null | wc -l | sed 's/^/files: /'
done
NAME=$A bash $T/ingame_check.sh down >/dev/null 2>&1
cp $OUT/tectonic.json.orig $S/$TC
rm -rf $S/world; [ -d $S/world-main ] && mv $S/world-main $S/world && echo "restored main world"
echo "wg done"
