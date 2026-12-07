#!/usr/bin/env bash
# Playthrough 2: an experienced player trying advanced tricks. Run after play_newbie.sh on the same server.
# Commands are typed in the real client (so permission limits apply); rcon only sets up and reads state.
set -u
T=~/nxile-test; export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
P=NxileNewbie; OUT=$T/play; mkdir -p $OUT; NOTE=$OUT/advanced.txt; : > $NOTE
CLOG=$T/lclient/game/logs/latest.log
note(){ echo "$*" | tee -a $NOTE; }
shot(){ CLA screenshot "ad-$1.png" >/dev/null; note "[shot ad-$1] $2"; }
chatmark(){ wc -l < $CLOG; }
chatsince(){ tail -n +$(( $1 + 1 )) $CLOG | grep -a '\[CHAT\]' | sed 's/.*\[CHAT\] //' | tee -a $NOTE; }
say(){ unmenu; CLA key t >/dev/null; sleep 0.6; CLA key "text:$1" >/dev/null; sleep 0.3; CLA key ENTER >/dev/null; }
blurred(){ CLA screenshot _probe.png >/dev/null; python3 -c "
from PIL import Image, ImageStat; im=Image.open('$T/lclient/shots/_probe.png').convert('L'); w,h=im.size
print(1 if ImageStat.Stat(im.crop((0,0,w,h//6))).stddev[0] < 15 else 0)"; }
unmenu(){ for i in 1 2 3; do [ "$(blurred)" = 1 ] || return 0; CLA key ESC >/dev/null; sleep 1; done; }
try(){ local m; m=$(chatmark); note "> $1"; say "$1"; sleep ${2:-2}; chatsince $m >/dev/null; }
bal(){ R "nxile wallet $P" | sed -n 's/.* wallet \([0-9]*\) Nx Coins.*/\1/p'; }

R "time set day" "weather clear" >/dev/null; unmenu
note "== who am I: profile, rank, wallet"
try "/nxile profile"; try "/nxile wallet"; try "/nxile rank"
note "== command surface a power user tries"
for c in "/sethome a" "/sethome b" "/sethome c" "/homes" "/home a" "/back" "/rtp" "/tpa NxileNewbie" "/spawn" "/warp" "/setwarp test" "/kit" "/msg NxileNewbie hi" "/party" "/guild" "/claim" "/openpac" "/waystones" "/trade" "/shop" "/sell" "/pay NxileNewbie 1" "/bal" "/daily" "/quests" "/ftbquests" "/nxile help" "/nxile rift" "/nxile farm" "/nxile banner"; do try "$c"; done
unmenu

note "== economy: sell loot? buy materials?"
R "give $P minecraft:rotten_flesh 32" "give $P minecraft:bone 16" "give $P minecraft:diamond 2" >/dev/null
note "wallet before selling attempts: $(bal)"
try "/sell"; try "/nxile sell"; try "/nxile treasury"
note "wallet after: $(bal)"

note "== XP farming exploits"
X0=$(R "execute as $P run nxile profile" | grep -o 'Level [0-9]*\|XP [0-9]*' | tr '\n' ' ')
R "execute at $P run summon minecraft:zombie ~ ~ ~3 {NoAI:1b}" >/dev/null; sleep 1
R "execute as $P at $P run tp $P ~ ~ ~ 0 0" >/dev/null
R "kill @e[type=minecraft:zombie,limit=1,sort=nearest]" >/dev/null; sleep 1
note "XP before $X0 after a /kill (no player hit): $(R "execute as $P run nxile profile" | grep -o 'Level [0-9]*\|XP [0-9]*' | tr '\n' ' ')"
note "mining XP cap: break 40 stone placed by the player"
for i in $(seq 1 40); do R "execute at $P run setblock ~ ~ ~2 minecraft:stone" >/dev/null; CLA click 0.5 0.6 --no-move --hold 1 >/dev/null; done
note "after 40 stone: $(R "execute as $P run nxile profile" | grep -o 'Non-combat XP left today: [0-9]*\|Level [0-9]*')"

note "== rank locks: higher-rank gear and gates"
R "give $P minecraft:netherite_sword" >/dev/null; CLA key 1 >/dev/null
try "/nxile rift enter" 4
shot 01-riftlock "trying a rift above my rank"

note "== coin dupe attempts"
W0=$(bal)
R "give $P numismatics:sun 1" >/dev/null; sleep 3
note "wallet after receiving 1 sun item: $W0 -> $(bal) (sun item left: $(R "clear $P numismatics:sun 0" | grep -o 'Found [0-9]*\|No items'))"
note "drop coins and pick up again (Q)"; R "give $P numismatics:cog 5" >/dev/null; sleep 2; CLA key q >/dev/null; sleep 3
note "wallet now: $(bal)"

note "== claims and griefing"
try "/openpac claim" 3; try "/openpac-claims" 3
note "== death rules: does /back work after death and does a grave appear?"
R "damage $P 1000 minecraft:generic" >/dev/null; sleep 4; CLA click 0.5 0.4625 >/dev/null; CLA wait-ready --expect-load 10 --settle 4 >/dev/null
try "/back" 4
note "graves near death spot: $(R "execute at $P if entity @e[type=!minecraft:player,distance=..60,tag=]" | tail -1)"
note "== done"
