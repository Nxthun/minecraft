set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log; CLOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Nx Coins.*/\1/p'; }
commas(){ echo "$1" | sed ':a;s/\B[0-9]\{3\}\>/,&/;ta'; }
TR(){ R "nxile treasury" | sed -n 's/.*Treasury: \([0-9]*\) Nx Coins.*/\1/p'; }
DIM(){ R "data get entity $1 Dimension" | sed 's/.*: //'; }
mark(){ wc -l < $CLOG; }
chat(){ tail -n +$(( $1 + 1 )) $CLOG | grep -a '\[CHAT\]' | sed 's/.*\[CHAT\] //'; }
# spread of the top sixth of the screen: the pause menu blurs it to almost nothing
topsd(){ CLA screenshot _probe.png >/dev/null; python3 -c "
from PIL import Image, ImageStat; im=Image.open('$T/lclient/shots/_probe.png').convert('L'); w,h=im.size
print(int(ImageStat.Stat(im.crop((0,0,w,h//6))).stddev[0]))"; }
# close whatever screen is open (a chat line left open by a lost key, a book): ESC; if that opened the pause menu
# instead (the top of the screen went from sharp to blurred; falling-leaf particles drawn over the menu can lift
# its spread to ~20, hence < 25), ESC again. The 4 fps client can take a second or more
# to draw the blur, so watch for up to ~4 s.
calm(){ local s0 s1 i; s0=$(topsd); CLA key ESC >/dev/null
  for i in 1 2 3 4 5 6 7 8 9 10; do sleep 0.4; s1=$(topsd); if [ "$s1" -lt 25 ] && [ $((s1 * 10)) -lt $((s0 * 6)) ]; then CLA key ESC >/dev/null; sleep 1; return 0; fi; done; return 0; }
say(){ calm; CLA key t >/dev/null; sleep 0.7; CLA key "text:$1" >/dev/null; sleep 0.3; CLA key ENTER >/dev/null; sleep ${2:-2}; }
h(){ awk "BEGIN{print $1+0.5}"; }
# Rift contents check (Phase 13, 2026-12-09): for each rank E-S a rift opens, A enters it through the real client
# (right-click), every wave spawns only mobs from config/nxile/rifts.json and all of them exist in the room, the named
# boss of the rank appears, and the reward chest uses the rank's loot table. Each loot table also fills a chest.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
X=-420; Z=380; Y=120; O="execute in minecraft:overworld run"; RD="execute in nxile:rifts run"
CFG=$S/config/nxile/rifts.json
VANILLA="minecraft:zombie minecraft:skeleton minecraft:spider minecraft:husk minecraft:stray minecraft:witch minecraft:vindicator minecraft:wither_skeleton"
DIFF0=$(R "difficulty" | sed -n 's/.*difficulty is \([A-Za-z]*\).*/\1/p' | tr A-Z a-z)
WASOP=$(R "op $A" | grep -c "already")   # 1: A was an operator before the test
restore(){ R "effect clear $A" "gamemode survival $A" "nxile rift closeall" "$O forceload remove $X $Z" "gamerule doMobSpawning true" \
  "difficulty ${DIFF0:-normal}" "time set 6000" >/dev/null
  [ "$WASOP" = 1 ] || R "deop $A" >/dev/null
  [ -f "$CFG.test-backup" ] && mv "$CFG.test-backup" "$CFG" && R "nxile rift reload" >/dev/null; }
trap restore EXIT
R "$O forceload add $X $Z" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:stone_bricks" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" >/dev/null
# no wild mobs at the test spot: a Scarlet Persecutor once killed A there before the click (death screen)
R "gamemode survival $A" "clear $A" "time set 6000" "difficulty normal" "nxile rift closeall" "gamerule doMobSpawning false" \
  "kill @e[type=!minecraft:player,x=$((X-40)),y=$((Y-40)),z=$((Z-40)),dx=80,dy=80,dz=80]" "effect give $A minecraft:instant_health 1 10" >/dev/null
CLA wait-ready --settle 3 >/dev/null
check "rift contents loaded" "roster mobs, 0 unknown ids" "$(grep -a 'loaded rift contents' $LOG | tail -1)"
check "/nxile rift reload" "Rift contents reloaded" "$(R "nxile rift reload")"

sec(){ echo "== $1"; }
# run_rank <rank> <allowed wave mob ids> <boss id> <boss name> <chest loot table> <label>
run_rank(){
  local RK=$1 MOBS=$2 BOSS=$3 BNAME=$4 TABLE=$5 L=$6 rk; rk=$(echo $1 | tr A-Z a-z)
  R "nxile rift closeall" "$O tp $A $(h $X) $Y $(h $Z) 0 0" >/dev/null; sleep 2
  L0=$(wc -l < $LOG)
  R "execute as $A at $A run nxile rift open $RK" >/dev/null; sleep 1
  OUT=$(tail -n +$((L0+1)) $LOG | grep -a "nxile-rift\] opened" | tail -1)
  read RX RY RZ <<< "$(echo "$OUT" | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
  [ -n "$RZ" ] && R "fill $((RX-1)) $RY $((RZ-3)) $((RX+1)) $((RY+2)) $((RZ-1)) air" "tp $A $(h $RX) $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
  sleep 4; CLA key 9 >/dev/null
  for try in 1 2 3; do   # the first rift of a fresh client can miss a click while the chunk and the gate arrive
    calm; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3; DIM $A | grep -q "nxile:rifts" && break
    [ $try -lt 3 ] && echo "INFO click $try did not enter; again"; sleep 2; done
  check "$L: click enters the rift" "nxile:rifts" "$(DIM $A)"
  R "effect give $A minecraft:resistance 600 4 true" "effect give $A minecraft:regeneration 600 2 true" "effect give $A minecraft:saturation 600 1 true" >/dev/null
  INST=$(tail -n +$((L0+1)) $LOG | grep -a "nxile-rift\] instance [0-9]* for rift" | tail -1 | sed -n 's/.*instance \([0-9]*\) for rift.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3 \4/p')
  read SLOT OX OY OZ <<< "$INST"
  local seen=0 waves=0 bad="" short="" boss_ok="" boss_line="" done_="" t n NEW LINE HAVE WANT id
  for t in $(seq 1 60); do
    sleep 3
    NEW=$(tail -n +$((L0+1)) $LOG | grep -a "nxile-rift\] rift [0-9]* \(wave\|boss\)")
    n=$(echo "$NEW" | grep -c .)
    if [ "$n" -gt "$seen" ]; then
      LINE=$(echo "$NEW" | sed -n "${n}p"); seen=$n; sleep 2
      HAVE=$(R "execute if entity @e[tag=nxile_rift_mob]" | grep -o 'count: [0-9]*' | grep -o '[0-9]*'); HAVE=${HAVE:-0}
      if echo "$LINE" | grep -q " wave "; then
        waves=$((waves+1)); WANT=$(echo "$LINE" | sed -n 's/.*: \([0-9]*\) mobs.*/\1/p')
        for id in $(echo "$LINE" | grep -o '{.*}' | tr -d '{}' | tr ',' '\n' | sed 's/=.*//; s/ //g'); do
          echo " $MOBS " | grep -q " $id " || bad="$bad $id"; done
        [ "$HAVE" -lt "$WANT" ] && short="$short wave:$HAVE/$WANT"
        echo "INFO $(echo "$LINE" | sed 's/.*\] //') -> $HAVE in the room"
      else
        boss_line=$(echo "$LINE" | sed 's/.*\] //'); echo "INFO $boss_line"
        boss_ok=$(R "execute if entity @e[tag=nxile_rift_mob,type=$BOSS]")
        R "$RD tp $A $(h $OX) $((OY+1)) $((OZ-6)) 180 10" >/dev/null; sleep 3; CLA screenshot rift-boss-$rk.png >/dev/null
      fi
    fi
    # every poll, not only after a new wave: some mobs (Legendary Monsters' paladin) may shrug off a kill while they rise
    R "kill @e[tag=nxile_rift_mob]" >/dev/null
    tail -n +$((L0+1)) $LOG | grep -aq "nxile-rift\] instance $SLOT cleared" && { done_=1; break; }
  done
  check "$L: waves ran" "." "$(awk "BEGIN{if ($waves >= 1) print \"$waves waves\"}")"
  eq "$L: every wave mob is on the roster" "" "$(echo $bad)"
  eq "$L: every spawned mob is in the room" "" "$(echo $short)"
  check "$L: boss $BNAME ($BOSS) spawns" "Test passed" "$boss_ok"
  check "$L: the boss is named $BNAME" "boss $BNAME ($BOSS)" "$boss_line"
  check "$L: rift cleared" "1" "$done_"
  # Phase 16: a clear pays round(base * (1 + 0.25 * modifiers)) rift tokens, base E 1 D 2 C 4 B 7 A 11 S 16
  local tl tok mods base want; tl=$(tail -n +$((L0+1)) $LOG | grep -a "$A earned [0-9]* rift tokens" | tail -1)
  tok=$(echo "$tl" | sed -n 's/.* earned \([0-9]*\) rift.*/\1/p'); mods=$(echo "$tl" | sed -n "s/.* for rank $RK with \([0-9]*\) modifiers.*/\1/p")
  base=$(echo "E1 D2 C4 B7 A11 S16" | tr ' ' '\n' | sed -n "s/^$RK//p")
  want=$(awk "BEGIN{if (\"$mods\" == \"\") print \"no rank $RK line\"; else print int($base * (1 + 0.25 * $mods) + 0.5)}")
  eq "$L: the clear paid rift tokens (rank $RK, ${mods:-?} modifiers)" "$want" "$tok"
  check "$L: chest uses loot table $TABLE" "$TABLE" "$(R "$RD data get block $OX $((OY+1)) $OZ LootTable")"
  R "execute as $A run nxile rift leave" >/dev/null; sleep 2
  check "$L: back out of the rift" "overworld" "$(DIM $A)"
}

for RK in ${RANKS:-E D C B A S}; do   # RANKS="S" bash rift_tests.sh: one rank
  rk=$(echo $RK | tr A-Z a-z); sec "rank $RK"
  ROSTER=$(python3 -c "import json,sys; r=json.load(open('$CFG'))['ranks']['$RK']; print(' '.join(m['id'] for m in r['mobs'])); print(r['boss']['id']); print(r['boss']['name'])")
  run_rank $RK "$(echo "$ROSTER" | sed -n 1p)" "$(echo "$ROSTER" | sed -n 2p)" "$(echo "$ROSTER" | sed -n 3p)" "nxile:rift/$rk" "$RK"
  # the table itself: loot insert reports the stacks it rolled (equal items merge in the chest afterwards): at least 3
  R "$O setblock $X $Y $((Z+4)) minecraft:chest" >/dev/null
  check "$RK: loot table nxile:rift/$rk fills a chest" "Dropped \([3-9]\|1[0-9]\) items" "$(R "$O loot insert $X $Y $((Z+4)) loot nxile:rift/$rk")"
  ITEMS=$(R "$O data get block $X $Y $((Z+4)) Items" | grep -o 'id: "[a-z_0-9:]*"' | sed 's/id: "//; s/"//' | tr '\n' ' ')
  echo "INFO chest: $ITEMS"
  # Phase 16: boss chests from C up always hold the awakening material(s) of their rank
  for mat in $(echo "C:rift_ember B:rift_ember B:abyssal_core A:abyssal_core A:sovereign_sigil S:sovereign_sigil" | tr ' ' '\n' | sed -n "s/^$RK://p"); do
    check "$RK: the chest holds nxile:$mat" "nxile:$mat" "$ITEMS"; done
  # Phase 19: the S boss chest always holds a relic (B 25 %, A 50 %); the best relics come from bosses and rifts
  [ "$RK" = S ] && check "S: the chest holds a relic" "relics:" "$ITEMS"
  R "$O setblock $X $Y $((Z+4)) minecraft:air" >/dev/null
done

# Fallbacks (review, Dec 9): E's roster holds only a non-mob and an unknown id, its boss is a non-mob and it has no
# loot table: the rift must use the built-in waves, the built-in Crypt Warden (under that name) and the dungeon chest.
sec "fallback contents"
cp "$CFG" "$CFG.test-backup"
python3 -c "
import json; p='$CFG'; d=json.load(open(p)); e=d['ranks']['E']
e['mobs']=[{'id':'minecraft:arrow','weight':3},{'id':'nxile:no_such_mob','weight':1}]
e['boss']={'id':'minecraft:arrow','name':'Bonescaller'}; e.pop('loot',None); json.dump(d,open(p,'w'),indent=2)"
check "fallback config reloads" "Rift contents reloaded" "$(R "nxile rift reload")"
run_rank E "$VANILLA" minecraft:wither_skeleton "Crypt Warden" "minecraft:chests/simple_dungeon" "E fallback"
mv "$CFG.test-backup" "$CFG"; check "config restored" "Rift contents reloaded" "$(R "nxile rift reload")"
grep -a "unknown entity\|is not a mob\|built-in contents used" $LOG | tail -5 | sed 's/.*\] //'
echo "rift FAILS: $FAILS"
