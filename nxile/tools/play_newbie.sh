#!/usr/bin/env bash
# Playthrough 1: a new player who knows nothing. Fresh world, fresh non-op player, mostly real keys and clicks.
# Screenshots in lclient/shots/nb-*.png, chat in ~/nxile-test/play/newbie-chat.txt, notes in play/newbie.txt.
# Run on altair after `NAME=NxileNewbie bash ingame_check.sh up` on a fresh world.
set -u
T=~/nxile-test; S=$T/server; export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
h(){ awk "BEGIN{print $1+0.5}"; }
P=NxileNewbie; OUT=$T/play; mkdir -p $OUT; NOTE=$OUT/newbie.txt; : > $NOTE
CLOG=$T/lclient/game/logs/latest.log
note(){ echo "$*" | tee -a $NOTE; }
shot(){ CLA screenshot "nb-$1.png" >/dev/null; note "[shot nb-$1] $2"; }
chatmark(){ wc -l < $CLOG; }
chatsince(){ tail -n +$(( $1 + 1 )) $CLOG | grep -a '\[CHAT\]' | sed 's/.*\[CHAT\] //' | tee -a $NOTE; }
say(){ unmenu; CLA key t >/dev/null; sleep 0.6; CLA key "text:$1" >/dev/null; sleep 0.3; CLA key ENTER >/dev/null; }
# a blurred top strip means a menu (pause menu, most screens) is open: close it. Daytime only (a night sky is flat too).
blurred(){ CLA screenshot _probe.png >/dev/null; python3 -c "
from PIL import Image, ImageStat; im=Image.open('$T/lclient/shots/_probe.png').convert('L'); w,h=im.size
print(1 if ImageStat.Stat(im.crop((0,0,w,h//6))).stddev[0] < 15 else 0)"; }
unmenu(){ for i in 1 2 3; do [ "$(blurred)" = 1 ] || return 0; CLA key ESC >/dev/null; sleep 1; done; }

if [ "${PART:-1}" = 1 ]; then
note "== first join"
CLA wait-ready --timeout 300 --settle 8 >/dev/null
m=$(chatmark)
shot 01-join "what a new player sees first"
sleep 25; shot 02-after25s "25 s later: any guide, toast or quest pop-up?"
note "chat since join:"; chatsince $m
note "where: $(R "data get entity $P Dimension") pos $(R "data get entity $P Pos" | grep -o '\[[-0-9].*\]')"
note "inventory: $(R "data get entity $P Inventory" | cut -c1-400)"

note "== opens the inventory (E)"
CLA key e >/dev/null; sleep 2; shot 03-inventory "inventory screen"; CLA key ESC >/dev/null; sleep 1

note "== asks for help"
m=$(chatmark); say "/help"; sleep 2; shot 04-help "/help"; chatsince $m | head -20 >/dev/null
m=$(chatmark); say "/nxile"; sleep 2; shot 05-nxile "/nxile with no arguments"; chatsince $m >/dev/null
fi

note "== walks forward and looks around"
R "time set day" "weather clear" >/dev/null; unmenu
CLA key w --hold 4 >/dev/null; sleep 1; shot 06-walk "after walking 4 s"
for y in 0 90 180 270; do R "execute as $P at $P run tp $P ~ ~ ~ $y 0" >/dev/null; sleep 3; shot 07-look$y "looking yaw $y"; done

note "== punches a tree (log placed in front) - in the Haven, where nothing breaks"
R "execute as $P at $P run tp $P ~ ~ ~ 0 0" "execute at $P run setblock ^ ^1 ^1 minecraft:oak_log" >/dev/null; sleep 2
CLA click 0.5 0.5 --no-move --hold 4 >/dev/null; sleep 2
note "logs in inventory: $(R "clear $P minecraft:oak_log 0" | grep -o 'Found [0-9]*\|No items')"


note "== goes to the hub"
m=$(chatmark); say "/hub"; CLA wait-ready --expect-load 15 --settle 6 >/dev/null
shot 11-haven "arrival in the Haven"; chatsince $m >/dev/null
for y in 0 90 180 270; do R "execute as $P at $P run tp $P ~ ~ ~ $y 10" >/dev/null; sleep 3; shot 12-haven$y "Haven yaw $y"; done

note "== clicks every station"
for st in bank rifts wardrobe stable farm wilds armory guild companions premium; do
  POS=$(R "execute in nxile:haven run data get entity @e[tag=nxst_$st,type=minecraft:interaction,limit=1] Pos" | grep -o '\[[-0-9].*\]' | tr -d '[]d ')
  [ -z "$POS" ] && { note "station $st: NOT FOUND"; continue; }
  IFS=, read SX SY SZ <<< "$POS"
  # stand 2.2 blocks from the station on the plaza side (stations face the centre, spawn 0.5 x 0.5)
  read TX TZ <<< "$(awk "BEGIN{dx=0.5-($SX); dz=0.5-($SZ); n=sqrt(dx*dx+dz*dz); if(n<0.01){n=1;dz=1}; printf \"%.2f %.2f\", $SX+2.2*dx/n, $SZ+2.2*dz/n}")"
  R "execute in nxile:haven run tp $P $TX $SY $TZ" >/dev/null; sleep 1
  R "execute as $P at $P run tp $P ~ ~ ~ facing $SX $(awk "BEGIN{print $SY+0.8}") $SZ" >/dev/null; sleep 2
  m=$(chatmark)
  CLA key 9 >/dev/null; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3   # empty hand: the starter books in slots 1-2 would open instead
  shot 13-st-$st "after right-clicking the $st station"
  note "station $st chat:"; chatsince $m >/dev/null
  unmenu
  R "execute as $P run hub" >/dev/null 2>&1; [ "$(R "data get entity $P Dimension" | grep -c haven)" = 1 ] || { CLA wait-ready --expect-load 15 >/dev/null; R "execute as $P run hub" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null; }
done

note "== tries to break the Haven floor and place a block"
R "execute as $P at $P run tp $P ~ ~ ~ 0 90" "give $P minecraft:dirt 4" >/dev/null; sleep 2
B0=$(R "execute at $P run data get block ~ ~-1 ~" | head -2)
CLA click 0.5 0.5 --no-move --hold 3 >/dev/null; sleep 1
note "floor after punching: $(R "execute at $P if block ~ ~-1 ~ minecraft:air" | tail -1)"
unmenu; CLA key 1 >/dev/null; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 1
note "dirt left after trying to place: $(R "clear $P minecraft:dirt 0" | grep -o 'Found [0-9]*')"

note "== walks into the Farm Realm arch"
L=$(R "nxile haven portal list" | grep -o "portal farm at [-0-9]*, [-0-9]*, [-0-9]* facing [a-z]*")
read PX PY PZ PF <<< "$(printf '%s' "$L" | sed 's/.* at \([-0-9]*\), \([-0-9]*\), \([-0-9]*\) facing \([a-z]*\)/\1 \2 \3 \4/')"
case $PF in north) SX=0; SZ=-1; YAW=0;; south) SX=0; SZ=1; YAW=180;; east) SX=1; SZ=0; YAW=90;; west) SX=-1; SZ=0; YAW=-90;; esac
R "execute in nxile:haven run tp $P $(h $((PX+SX*4))) $((PY+1)) $(h $((PZ+SZ*4))) $YAW 0" >/dev/null; sleep 3
m=$(chatmark); CLA key w --hold 3 >/dev/null; sleep 5
CLA wait-ready --expect-load 30 --settle 8 >/dev/null; shot 14-farm "after walking into the Farm Realm arch"; chatsince $m >/dev/null
note "dimension now: $(R "data get entity $P Dimension")"

note "== dies in the wilds (overworld), respawns"
R "execute in minecraft:overworld run tp $P 300 200 300" >/dev/null; sleep 2
R "execute in minecraft:overworld run spreadplayers 300 300 0 5 false $P" "time set day" >/dev/null; CLA wait-ready --expect-load 20 --settle 4 >/dev/null
m=$(chatmark); R "give $P minecraft:iron_sword" "give $P minecraft:bread 5" >/dev/null; sleep 1
R "damage $P 1000 minecraft:generic" >/dev/null; sleep 4; shot 09-death "death screen"
CLA click 0.5 0.4625 >/dev/null; sleep 2; CLA click 0.5 0.4625 >/dev/null; CLA wait-ready --expect-load 10 --settle 5 >/dev/null
shot 10-respawn "after respawn"; chatsince $m >/dev/null
note "respawned in: $(R "data get entity $P Dimension")"
note "inventory after death: $(R "data get entity $P Inventory" | cut -c1-300)"
note "items near the death spot: $(R "execute in minecraft:overworld positioned 300 100 300 if entity @e[type=item,distance=..200]" | grep -o 'count: [0-9]*\|failed')"

note "== back to the overworld through /hub and the Wilds"
R "execute as $P run hub" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null
m=$(chatmark); say "/rtp"; sleep 4; chatsince $m >/dev/null
m=$(chatmark); say "/home"; sleep 2; chatsince $m >/dev/null
m=$(chatmark); say "/sethome"; sleep 2; chatsince $m >/dev/null
m=$(chatmark); say "/spawn"; sleep 2; chatsince $m >/dev/null
note "== done"
