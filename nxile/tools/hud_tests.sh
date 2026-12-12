set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log; CLOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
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
# Nxile HUD check (Phase 15): the System window at the left edge stays hidden until an event, then shows the right card
# for real kills (XP), a level-up, a rift alert and the pinned rift tracker, and goes away after leaving the rift.
# "shown" = the window's stone edge (#4F5B6E) runs down column x 16 (GUI x 5 at scale 3) below the round minimap (y 345-505).
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`. Screenshots: lclient/shots/hud-*.png
X=-420; Z=380; Y=120; O="execute in minecraft:overworld run"
DIFF0=$(R "difficulty" | sed -n 's/.*difficulty is \([A-Za-z]*\).*/\1/p' | tr A-Z a-z)
WASOP=$(R "op $A" | grep -c "already")
LV0=$(R "execute as $A run nxile profile" | sed -n 's/.*Level \([0-9]*\).*/\1/p' | head -1)   # put the Hunter Level back afterwards
MOB0=$(R "gamerule doMobSpawning" | sed -n 's/.*set to: \([a-z]*\).*/\1/p')
TIME0=$(R "time query daytime" | sed -n 's/.*time is \([0-9]*\).*/\1/p')
GM0=$(R "data get entity $A playerGameType" | sed -n 's/.*: \([0-9]\).*/\1/p'); GMS=(survival creative adventure spectator)
restore(){ R "effect clear $A" "gamemode ${GMS[${GM0:-0}]} $A" "nxile rift closeall" "$O forceload remove $X $Z" "gamerule doMobSpawning ${MOB0:-true}" \
  "difficulty ${DIFF0:-normal}" "time set ${TIME0:-6000}" >/dev/null; [ -n "$LV0" ] && R "nxile level $A $LV0" >/dev/null; [ "$WASOP" = 1 ] || R "deop $A" >/dev/null; }
trap restore EXIT
shot(){ CLA screenshot hud-$1.png >/dev/null; python3 -c "
from PIL import Image
im=Image.open('$T/lclient/shots/hud-$1.png').convert('RGB')
print(sum(1 for y in range(345,505) if sum(abs(a-b) for a,b in zip(im.getpixel((16,y)),(79,91,110)))<30))"; }
# card <name>: "H G Y A R" = edge px (window height x3), then pixels in the window of GOOD green, STAR yellow,
# ASTRAL cyan and BAD red: the colours that tell the cards apart
card(){ CLA screenshot hud-$1.png >/dev/null; python3 -c "
from PIL import Image
im=Image.open('$T/lclient/shots/hud-$1.png').convert('RGB')
near=lambda p,c: sum(abs(a-b) for a,b in zip(p,c))<40
h=sum(1 for y in range(345,505) if near(im.getpixel((16,y)),(79,91,110)))
px=[im.getpixel((x,y)) for x in range(18,330) for y in range(355,505)]
print(h, *[sum(1 for p in px if near(p,c)) for c in [(126,230,140),(255,200,87),(127,211,255),(255,110,110)]])"; }
is(){ local name=$1 want=$2 got; got=$(card $name); local H G Y Ac Rd; read H G Y Ac Rd <<< "$got"
  if eval "$want"; then echo "PASS $name: $3 (h=$H g=$G y=$Y a=$Ac r=$Rd)"; else echo "FAIL $name: $3 (h=$H g=$G y=$Y a=$Ac r=$Rd)"; FAILS=$((FAILS+1)); fi; }
shown(){ local n; n=$(shot $1); if [ "$n" -ge 30 ]; then echo "PASS $1: window shown ($n edge px)"; else echo "FAIL $1: window not shown ($n edge px)"; FAILS=$((FAILS+1)); fi; }
hidden(){ local n; n=$(shot $1); if [ "$n" -lt 30 ]; then echo "PASS $1: window hidden ($n edge px)"; else echo "FAIL $1: window shown when it should be hidden ($n edge px)"; FAILS=$((FAILS+1)); fi; }
R "$O forceload add $X $Z" "nxile level $A 12" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:stone_bricks" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" >/dev/null
R "gamemode survival $A" "clear $A" "time set 6000" "difficulty normal" "nxile rift closeall" "gamerule doMobSpawning false" \
  "kill @e[type=!minecraft:player,x=$((X-40)),y=$((Y-40)),z=$((Z-40)),dx=80,dy=80,dz=80]" "effect give $A minecraft:resistance 900 4 true" \
  "effect give $A minecraft:instant_health 1 10" "$O tp $A $(h $X) $Y $(h $Z) 0 10" >/dev/null
CLA wait-ready --settle 3 >/dev/null; calm; CLA key F3+D >/dev/null; sleep 9
hidden idle
# real kills by the player: two kinds, so two merged rows
for m in zombie zombie skeleton; do
  R "$O summon minecraft:$m $(h $X) $Y $((Z+4)) {NoAI:1b,Tags:[\"hudt\"]}" >/dev/null
  R "damage @e[tag=hudt,limit=1,sort=nearest,x=$X,y=$Y,z=$Z] 500 minecraft:player_attack by $A" >/dev/null; sleep 0.6
done
sleep 0.5; is xp '[ $H -ge 138 ] && [ $H -le 148 ] && [ $G -gt 50 ] && [ $Y -eq 0 ] && [ $Rd -eq 0 ]' "XP card, two merged sources"
sleep 6; hidden xp-gone
# level-up: enough admin XP for at least one level
R "nxile level $A 12" >/dev/null; R "nxile xp $A 4400" >/dev/null; sleep 0.8; is levelup '[ $Y -gt 50 ] && [ $H -lt 138 ] && [ $Rd -eq 0 ]' "level-up card (yellow skill point)"   # level 12 needs 4,285
check "the XP made a level" "Level 13" "$(R "execute as $A run nxile profile")"
sleep 7
# rift alert, then enter and see the pinned tracker
L0=$(wc -l < $LOG); R "execute as $A at $A run nxile rift open D" >/dev/null; sleep 1; is alert '[ $Ac -gt 10 ] && [ $G -gt 50 ] && [ $Rd -eq 0 ]' "rift alert card (direction, can enter)"
read RX RY RZ <<< "$(tail -n +$((L0+1)) $LOG | grep -a 'nxile-rift\] opened' | tail -1 | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
sleep 8
R "fill $((RX-1)) $RY $((RZ-3)) $((RX+1)) $((RY+2)) $((RZ-1)) air" "tp $A $(h $RX) $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
sleep 4; CLA key 9 >/dev/null; CLA screenshot hud-before-click.png >/dev/null
inrift(){ DIM $A | grep -q "nxile:rifts"; }
for try in 1 2 3; do   # a slow client can take several seconds to carry the click through: poll before clicking again
  # stand 1.5 blocks in front of the gate, facing it, every try (once the player stood on the gate, out of view)
  R "tp $A $(h $RX) $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null; sleep 2
  calm; CLA click 0.5 0.5 --button right --no-move >/dev/null
  for w in 1 2 3 4 5 6 7 8; do sleep 1; inrift && break; done; inrift && break; done
check "entered the rift" "nxile:rifts" "$(DIM $A)"
if inrift; then
is rift-ready '[ $H -ge 60 ] && [ $Rd -lt 800 ]' "get-ready tracker while the party gathers (no bar yet)"
sleep 9; is rift-wave '[ $Rd -gt 800 ] && [ $H -ge 138 ]' "rift tracker (red mobs-left bar)"
# the first wave dies: the tracker moves to wave 2 (only mobs, never the room's display or interaction entities)
R "execute as $A at $A run kill @e[type=!minecraft:player,type=!minecraft:item_display,type=!minecraft:text_display,type=!minecraft:block_display,type=!minecraft:interaction,type=!minecraft:item,distance=..40]" >/dev/null; sleep 4; is rift-next '[ $Rd -gt 800 ]' "rift tracker after the first wave"
check "wave 2 spawned" "wave 2:" "$(grep -a 'nxile-rift\] rift .* wave' $LOG | tail -1)"
WL=$(python3 -c "
from PIL import Image, ImageChops
a,b=[Image.open('$T/lclient/shots/hud-'+n+'.png').convert('RGB').crop((15,392,200,419)) for n in ('rift-wave','rift-next')]
print('changed' if ImageChops.difference(a,b).getbbox() else 'same')")
check "tracker wave line changed" "changed" "$WL"
else echo "FAIL rift tracker checks skipped: not inside a rift"; FAILS=$((FAILS+3)); fi
R "execute as $A run nxile rift leave" >/dev/null 2>&1; sleep 3; hidden after-rift
R "$O forceload remove $X $Z" >/dev/null
echo "HUD: $FAILS failures"
