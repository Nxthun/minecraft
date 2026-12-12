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
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Shards.*/\1/p'; }
commas(){ echo "$1" | sed ':a;s/\B[0-9]\{3\}\>/,&/;ta'; }
TR(){ R "nxile treasury" | sed -n 's/.*Treasury: \([0-9]*\) Shards.*/\1/p'; }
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
# Combat check (Phase 11, 2026-12-09): Better Combat sword swing, Combat Roll on R, an Iron's Spells scroll cast by
# right-click (scrolls cost no mana; mana is logged only), all through real client input. Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
X=-420; Z=380; Y=120; O="execute in minecraft:overworld run"
R "$O forceload add $X $Z" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:stone_bricks" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" >/dev/null
here(){ R "$O tp $A $(h $X) $Y $(h $Z) ${1:-180} ${2:-0}" >/dev/null; sleep 2; }
POS(){ R "data get entity $A Pos" | grep -o '\[[-0-9].*\]'; }
hp(){ R "data get entity @e[type=minecraft:zombie,tag=$1,limit=1] Health" | grep -o 'data: [0-9.]*' | grep -o '[0-9.]*$'; }
R "gamemode survival $A" "deop $A" "effect clear $A" "clear $A" "kill @e[type=minecraft:zombie,tag=ct]" \
  "effect give $A minecraft:saturation 5 10" "effect give $A minecraft:instant_health 1 10" "time set 18000" "gamerule doMobSpawning false" "kill @e[type=!minecraft:player,x=$((X-24)),y=$((Y-30)),z=$((Z-24)),dx=48,dy=60,dz=48]" >/dev/null
here 270 0; CLA wait-ready --settle 3 >/dev/null

echo "=== Combat Roll (R)"
P0=$(POS); calm; CLA key r >/dev/null; sleep 2; P1=$(POS)
D=$(python3 -c "
import re; a=[float(v) for v in re.findall(r'-?[0-9.]+', '$P0')]; b=[float(v) for v in re.findall(r'-?[0-9.]+', '$P1')]
print('%.1f' % ((a[0]-b[0])**2 + (a[2]-b[2])**2) ** 0.5)")
echo "INFO roll: $P0 -> $P1 ($D blocks)"
if python3 -c "import sys; sys.exit(0 if $D >= 2 else 1)"; then echo "PASS R rolls the player (moved $D blocks)"; else echo "FAIL R did not roll the player (moved $D blocks)"; FAILS=$((FAILS+1)); fi

echo "=== Better Combat sword swing"
here 180 10
# night with mob spawning off: the sun would burn the zombies and fake a hit (fire resistance would also block the
# firebolt), and night mobs would get in the way. A control zombie behind A must stay at 100, so any drop is a hit.
R "$O summon minecraft:zombie $(h $X) $Y $((Z+3)) {NoAI:1b,PersistenceRequired:1b,Silent:1b,Tags:[\"ct\",\"ctz\"],attributes:[{id:\"minecraft:generic.max_health\",base:100}],Health:100f}" >/dev/null
for t in a b; do dx=$([ $t = a ] && echo 0.1 || echo 0.9)
  R "$O summon minecraft:zombie $(awk "BEGIN{print $X+$dx}") $Y $(awk "BEGIN{print $Z-1.2}") {NoAI:1b,PersistenceRequired:1b,Silent:1b,Tags:[\"ct\",\"ct$t\"],attributes:[{id:\"minecraft:generic.max_health\",base:100}],Health:100f}" >/dev/null; done
sleep 2; R "item replace entity $A weapon.mainhand with minecraft:diamond_sword" >/dev/null; sleep 1; calm
for i in 1 2 3; do CLA click 0.5 0.5 --no-move >/dev/null; sleep 1.2; done
HA=$(hp cta); HB=$(hp ctb); echo "INFO zombie health after 3 swings: $HA, $HB (of 100)"
HZ=$(hp ctz); echo "INFO control zombie (not hit): $HZ"
check "the sword swing hits (first zombie hurt)" "." "$(awk "BEGIN{if (\"$HA\" != \"\" && $HA < 100) print \"hurt\"}")"
check "the swing arc hits both zombies side by side" "." "$(awk "BEGIN{if (\"$HA\" != \"\" && \"$HB\" != \"\" && $HA < 100 && $HB < 100) print \"both\"}")"
check "nothing else hurts the zombies (control zombie still at 100)" "^100" "$HZ"
check "Better Combat attributes on the client" "." "$(grep -a -i -m1 "better.\?combat" $CLOG)"
R "kill @e[type=minecraft:zombie,tag=ct]" >/dev/null

echo "=== Iron's Spells scroll (right-click)"
R "$O summon minecraft:zombie $(h $X) $Y $((Z-4)) {NoAI:1b,PersistenceRequired:1b,Silent:1b,Tags:[\"ct\",\"ctc\"],attributes:[{id:\"minecraft:generic.max_health\",base:100}],Health:100f}" \
  "clear $A" "mana set $A 100" "execute as $A run createScroll irons_spellbooks:firebolt 1" >/dev/null; sleep 1
R "item replace entity $A weapon.mainhand from entity $A hotbar.0" >/dev/null 2>&1
here 180 8; calm; M0=$(R "mana get $A" | grep -o 'has [0-9]*' | grep -o '[0-9]*')
CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3
M1=$(R "mana get $A" | grep -o 'has [0-9]*' | grep -o '[0-9]*'); HC=$(hp ctc)
# the scroll is always used, but the bolt missed the target once in three runs: one more scroll, one more cast
if [ "$HC" = "100.0" ]; then echo "INFO the bolt missed, casting once more"
  R "execute as $A run createScroll irons_spellbooks:firebolt 1" >/dev/null; sleep 1; here 180 8; calm
  CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3; HC=$(hp ctc); fi
echo "INFO mana $M0 -> $M1, target health $HC; scrolls left: $(R "clear $A irons_spellbooks:scroll 0" | grep -o 'Found [0-9]*\|No items')"
check "the firebolt scroll cast hurts the target" "." "$(awk "BEGIN{if (\"$HC\" != \"\" && $HC < 100) print \"hurt\"}")"
check "the scroll is used up" "No items" "$(R "clear $A irons_spellbooks:scroll 0")"
R "kill @e[type=minecraft:zombie,tag=ct]" "clear $A" "$O forceload remove $X $Z" "gamerule doMobSpawning true" "time set 6000" >/dev/null
echo "combat FAILS: $FAILS"
