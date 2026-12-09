#!/usr/bin/env bash
# Travel rules, Ultimine lock and graves (locked decisions 72, 74, 96, 97, 105).
# Homes (2), /back after death only, /rtp only in the Haven, combat tag, 4 personal warps (cost, cooldown, refusals),
# Ultimine locked until unlocked + block allowlist, owner-only grave with XP loss.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`. Starts client B (lclient2, display :80), stops it at the end.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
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
CLOGB=$T/lclient2/game/logs/latest.log
markb(){ wc -l < $CLOGB; }
chatb(){ tail -n +$(( $1 + 1 )) $CLOGB | grep -a '\[CHAT\]' | sed 's/.*\[CHAT\] //'; }
# B opens chat and clicks the newest green "Accept" of an FTB /tpa request
accept_b(){ local xy; CLB key t >/dev/null; sleep 1.5; CLB screenshot _b.png >/dev/null
  xy=$(python3 -c "
from PIL import Image; im=Image.open('$T/lclient2/shots/_b.png').convert('RGB'); w,h=im.size; px=im.load(); pts=[]
for y in range(int(h*0.08), int(h*0.83)):   # chat lines only, above the hotbar
  for x in range(0, int(w*0.6)):
    r,g,b=px[x,y]
    if g>200 and r<130 and b<130: pts.append((x,y))
if pts:
  ym=max(p[1] for p in pts); row=[p for p in pts if p[1]>ym-14]
  print('%.4f %.4f'%(sum(p[0] for p in row)/len(row)/w, sum(p[1] for p in row)/len(row)/h))")
  [ -n "$xy" ] && CLB click $xy >/dev/null; sleep 0.5; CLB key ESC >/dev/null
  [ -n "$xy" ] || { cp $T/lclient2/shots/_b.png $T/lclient2/shots/noaccept-$(date +%s).png; echo "INFO B found no Accept to click (screenshot kept)"; }; }

echo "=== second client (B) starting in the background"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 6G >/dev/null || echo "FAIL B launch"

# test floor far from spawn, rifts and the plaza
X=420; Z=-380; Y=$(R "execute in minecraft:overworld run forceload add $X $Z" >/dev/null; sleep 2; echo 120)
R "execute in minecraft:overworld run fill $((X-6)) $((Y-1)) $((Z-6)) $((X+6)) $((Y-1)) $((Z+6)) minecraft:stone_bricks" \
  "execute in minecraft:overworld run fill $((X-6)) $Y $((Z-6)) $((X+6)) $((Y+6)) $((Z+6)) minecraft:air" >/dev/null
# teleport A to the floor; after a dimension change wait out the loading screen (keys pressed during it are lost)
here(){ local d; d=$(DIM $A); R "execute in minecraft:overworld run tp $A $(h $X) $Y $(h $Z) ${1:-180} ${2:-0}" >/dev/null
  if [ "$d" = '"minecraft:overworld"' ]; then sleep 2; else CLA wait-ready --expect-load 15 --settle 2 >/dev/null; fi; }
# empty the test area in front of A; fill it with glass first so the client really gets the change (a block the
# client still shows after the server removed it would catch the clicks)
# B hits A (A healed first, so repeated hits never kill)
# yaw/pitch from a player standing at feet position $1 $2 $3 to the point $4 $5 $6 (`tp ... facing` does not turn the client)
aim(){ python3 -c "
import math,sys; x,y,z,a,b,c=map(float,sys.argv[1:]); dx,dy,dz=a-x,b-(y+1.62),c-z
print('%.1f %.1f'%(math.degrees(math.atan2(-dx,dz)), -math.degrees(math.atan2(dy,math.hypot(dx,dz)))))" "$@"; }
hit(){ R "effect give $A minecraft:instant_health 1 5" >/dev/null; sleep 0.5; R "damage $A 6 minecraft:player_attack by $B" >/dev/null; }
clearfront(){ R "execute in minecraft:overworld run fill $((X-3)) $Y $((Z-4)) $((X+3)) $((Y+4)) $((Z-1)) minecraft:glass" >/dev/null; sleep 1
  R "execute in minecraft:overworld run fill $((X-3)) $Y $((Z-4)) $((X+3)) $((Y+4)) $((Z-1)) minecraft:air" "kill @e[type=minecraft:item]" >/dev/null; sleep 2; }
hub(){ R "execute as $A run hub" >/dev/null; CLA wait-ready --expect-load 15 --settle 2 >/dev/null; }
R "gamemode survival $A" "kill @e[type=minecraft:item]" "deop $A" "effect clear $A" "effect give $A minecraft:instant_health 1 10" "effect give $A minecraft:saturation 1 10" >/dev/null   # ops skip cooldowns: A plays as a normal player here
POS(){ R "data get entity $A Pos" | grep -o '\[.*\]'; }
here

p0=$(topsd); CLA key ESC >/dev/null; sleep 2.5; p1=$(topsd); CLA key ESC >/dev/null; sleep 1.5; p2=$(topsd)
echo "INFO top-of-screen spread: in the world $p0, pause menu $p1, after closing it $p2 (calm needs pause < 25 and under 60% of the world)"
echo "=== homes: 2 per player"
m=$(mark); say "/sethome one"; say "/sethome two"; R "execute in minecraft:overworld run tp $A $(h $((X+2))) $Y $(h $Z)" >/dev/null; sleep 1; say "/sethome three" 3
OUT=$(chat $m); echo "INFO home replies: $(printf '%s' "$OUT" | tr '\n' '|' | cut -c1-300)"
check "third home refused" "max\|can't\|cannot\|limit\|too many" "$(printf '%s' "$OUT" | tail -1)"
m=$(mark); say "/playerspawn" 2
check "/playerspawn is off (it was a free third home: a trip to your bed)" "nknown" "$(chat $m)"

echo "=== /back only after death"
P0=$(POS); m=$(mark); say "/back" 3; OUT=$(chat $m); echo "INFO /back before death: $OUT | at $P0 -> $(POS)"
eq "/back does nothing before dying (A did not move)" "$P0" "$(POS)"

echo "=== /rtp only in the Haven"
m=$(mark); say "/rtp" 3
check "/rtp refused outside the Haven" "wild portal is in the Haven" "$(chat $m)"
hub
check "A in the Haven" "nxile:haven" "$(DIM $A)"
m=$(mark); say "/rtp" 4
check "/rtp works in the Haven" "looks for a spot" "$(chat $m)"
for i in $(seq 1 30); do [ "$(DIM $A)" = '"minecraft:overworld"' ] && break; sleep 2; done
check "/rtp landed in the overworld" "minecraft:overworld" "$(DIM $A)"
CLA wait-ready --expect-load 20 --settle 3 >/dev/null
m=$(mark); hub; say "/rtp" 3
check "/rtp shares the wild portal's cooldown" "recharge" "$(chat $m)"

echo "=== combat tag blocks /hub, /home, /tpa for 15 s after PvP"
CLB wait-title --timeout 1200 >/dev/null; CLB wait-joined --timeout 900 >/dev/null || { echo "FAIL B never joined"; FAILS=$((FAILS+1)); }
hub
here; R "execute in minecraft:overworld run tp $B $(h $X) $Y $(h $((Z-2)))" "gamemode survival $B" >/dev/null; sleep 3
CLB wait-ready --settle 1 >/dev/null
R "attribute $A minecraft:generic.knockback_resistance base set 1" "deop $B" >/dev/null   # B's hits must not push A off the floor; B not op (no command feedback flooding its chat)
# 1) a /tpa sent before the fight (FTB requests expire, so this check goes first)
m=$(mark); say "/tpa $B" 2; echo "INFO A's /tpa before the fight: $(chat $m | tail -1)"
echo "INFO A before the hit: $(R "data get entity $A Health" | grep -o '[0-9.]*f$') hp, $(R "attribute $A minecraft:generic.max_health get" | grep -o '[0-9.]*$') max"
R "damage $A 6 minecraft:player_attack by $B" >/dev/null; sleep 1   # a high-rank hunter soaks up most of a small hit
echo "INFO A after the hit: $(R "data get entity $A Health" | grep -o '[0-9.]*f$') hp, dim $(DIM $A)"; CLA screenshot tr-combat.png >/dev/null
P0=$(POS); mb=$(markb); accept_b; sleep 3
check "B can't accept the /tpa A sent before the fight" "is in combat" "$(chatb $mb)"
eq "A was not pulled out of the fight by that old /tpa" "$P0" "$(POS)"
sleep 14
mb=$(markb); accept_b; sleep 4
P1=$(POS); echo "INFO control accept: $(chatb $mb | tail -1) | A $P0 -> $P1"
if [ -n "$P1" ] && [ "$P1" != "$P0" ]; then echo "PASS control: with the tag gone, B accepting the same /tpa does move A"; else echo "FAIL control: with the tag gone, B accepting the same /tpa does move A (A stayed at $P1)"; FAILS=$((FAILS+1)); fi
# 2) commands and waystones, each right after a fresh hit (each check gets the full 15 s)
here; hit; sleep 1
m=$(mark); say "/hub" 3
check "/hub refused while in combat" "You are in combat" "$(chat $m)"
check "A still in the overworld" "minecraft:overworld" "$(DIM $A)"
hit
m=$(mark); say "/home one" 2
check "/home refused while in combat" "You are in combat" "$(chat $m)"
R "item replace entity $A weapon.mainhand with waystones:warp_scroll" >/dev/null; sleep 1; calm
hit
m=$(mark); CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "waystone warp scroll refused while in combat" "Waystone travel works again" "$(chat $m)"
R "item replace entity $A weapon.mainhand with minecraft:air" >/dev/null; calm
sleep 16
m=$(mark); say "/hub" 4
check "/hub works once the tag runs out" "nxile:haven" "$(DIM $A)"
here
R "execute in minecraft:overworld run tp $B $(h $((X+5))) $Y $(h $((Z+5)))" "gamemode spectator $B" "attribute $A minecraft:generic.knockback_resistance base set 0" >/dev/null   # B out of the way: A's clicks pass through a spectator
R "damage $A 6 minecraft:generic" >/dev/null; m=$(mark); say "/hub" 2
eq "non-PvP damage does not tag" 0 "$(chat $m | grep -ci combat)"

echo "=== personal warps: 4, never in the Haven, near a rift or in a locked dimension; cost + cooldown"
here
for w in w1 w2 w3 w4; do R "execute as $A run setwarp $w" >/dev/null; done
m=$(mark); say "/warps" 2
check "4 warps listed" "(4/4): " "$(chat $m)"
m=$(mark); say "/setwarp w5" 2
check "5th warp refused" "4 warps already" "$(chat $m)"
hub
m=$(mark); say "/setwarp haven" 2
check "no warp in the Haven" "warps are for the world outside" "$(chat $m)"
R "execute as $A run delwarp w4" >/dev/null
here; R "execute as $A run nxile rift open E" >/dev/null; sleep 2
m=$(mark); say "/setwarp nearrift" 2
check "no warp within 128 blocks of an open rift" "Too close to an open rift" "$(chat $m)"
R "execute in minecraft:overworld run fill $((X-1)) $((Y-133)) $((Z-1)) $((X+1)) $((Y-130)) $((Z+1)) minecraft:air" "execute in minecraft:overworld run tp $A $(h $X) $((Y-132)) $(h $Z)" >/dev/null; sleep 2
m=$(mark); say "/setwarp deep" 2
check "no warp 130 blocks straight below an open rift (distance measured flat)" "Too close to an open rift" "$(chat $m)"
here
RIFTS=$(R "nxile rift list"); echo "INFO $(printf '%s' "$RIFTS" | tail -2 | tr '\n' ' ')"
R "nxile rift closeall" >/dev/null 2>&1
R "execute in minecraft:overworld run tp $A $(h $((X+40))) $Y $(h $Z)" >/dev/null; sleep 2
R "nxile pay $A 100" >/dev/null; w0=$(W $A); t0=$(TR)
m=$(mark); say "/warp w1" 3
eq "warp costs 16 Nx Coins" $((w0-16)) "$(W $A)"
eq "warp cost goes to the treasury" $((t0+16)) "$(TR)"
P=$(R "data get entity $A Pos" | grep -o '\[.*\]'); echo "INFO after /warp w1: $P"
check "warped back to the w1 spot" "^\[4[12][0-9]\." "$P"
m=$(mark); say "/warp w2" 2
check "second warp within 60 s refused" "recharge" "$(chat $m)"

echo "=== /pay between players"
wa=$(W $A); wb=$(W $B); m=$(mark); say "/pay $B 10" 2
eq "/pay takes 10 from A" $((wa-10)) "$(W $A)"
eq "/pay gives 10 to B" $((wb+10)) "$(W $B)"
R "execute as $A run pay $B 999999999" >/dev/null; eq "can't pay more than the wallet holds" $((wa-10)) "$(W $A)"
m=$(mark); say "/homes" 2; check "/homes lists the homes" "one" "$(chat $m)"

echo "=== treasury shop: buys finds and boss parts, a daily limit per item, never bound items, only in the Haven"
AU=$(R "data get entity $A UUID" | grep -o '\[I; [-0-9, ]*\]')
here; R "item replace entity $A weapon.mainhand with minecraft:heart_of_the_sea" >/dev/null; CLA screenshot tr-shop.png >/dev/null; m=$(mark); say "/nxile sell" 2
check "selling outside the Haven refused" "Sell at the bank in the Haven" "$(chat $m)"
R "nxile shop resetday $A" >/dev/null; hub; w0=$(W $A); t0=$(TR)
R "item replace entity $A weapon.mainhand with minecraft:nether_star 3" >/dev/null; sleep 1; m=$(mark); say "/nxile sell" 3
w1=$(W $A); sold=$(chat $m | tail -1); echo "INFO sell 3 nether stars: $sold (wallet $w0 -> $w1)"
eq "players see one number in Nx Coins (paid, then wallet)" "paid $(commas $((w1-w0))) Nx Coins. Wallet: $(commas $w1) Nx Coins" "$(echo "$sold" | grep -o "paid [0-9,]* Nx Coins\. Wallet: [0-9,]* Nx Coins")"
check "nether stars: 2 bought a day, the third stays" "Found 1" "$(R "clear $A minecraft:nether_star 0")"
if [ -n "$w1" ] && [ "$w1" -gt "$w0" ]; then echo "PASS the wallet got paid"; else echo "FAIL the wallet got paid ($w0 -> $w1)"; FAILS=$((FAILS+1)); fi
eq "the treasury paid exactly what the wallet got" $((t0-(w1-w0))) "$(TR)"
R "clear $A minecraft:nether_star" "item replace entity $A weapon.mainhand with minecraft:heart_of_the_sea[custom_data={nxile_bind:{bound:$AU,bound_name:\"$A\"}}]" >/dev/null; sleep 1
m=$(mark); say "/nxile sell" 2
check "bound items are never sold" "doesn't buy" "$(chat $m)"
check "the bound heart is still held" "Found 1" "$(R "clear $A minecraft:heart_of_the_sea 0")"
R "clear $A minecraft:heart_of_the_sea" >/dev/null
# owner 2026-12-07: a lot of items are bought, farm goods cheap with a shared daily limit per group; the rest is worth 0
R "item replace entity $A weapon.mainhand with minecraft:cobblestone 16" >/dev/null; sleep 1; m=$(mark); say "/nxile sell" 2
check "an unlisted item is worth 0 and stays in hand" "Worth 0 Nx Coins" "$(chat $m)"
check "the cobblestone is still held" "Found 16" "$(R "clear $A minecraft:cobblestone 0")"
R "clear $A minecraft:cobblestone" "item replace entity $A weapon.mainhand with minecraft:wheat 64" >/dev/null; sleep 1; w0=$(W $A); say "/nxile sell" 3
eq "64 wheat pay 1 Nx Coin each (farm goods are cheap)" $((w0+64)) "$(W $A)"
R "item replace entity $A weapon.mainhand with minecraft:carrot 8" >/dev/null; sleep 1; m=$(mark); say "/nxile sell" 2
check "carrots share the crops' daily limit, already used by the wheat" "Nothing sold" "$(chat $m)"
check "the carrots stay" "Found 8" "$(R "clear $A minecraft:carrot 0")"
R "clear $A minecraft:carrot" "give $A minecraft:iron_ingot 5" "give $A minecraft:diamond 1" "give $A starcatcher:joel 1" >/dev/null; sleep 1; R "execute as $A at $A run nxile sell all" >/dev/null; sleep 1   # console: the typed command got lost under load
check "sell all keeps materials (iron ingots)" "Found 5" "$(R "clear $A minecraft:iron_ingot 0")"
check "sell all keeps diamonds" "Found 1" "$(R "clear $A minecraft:diamond 0")"
check "sell all sells rare fish" "No items were found" "$(R "clear $A starcatcher:joel 0")"
R "clear $A minecraft:iron_ingot" "clear $A minecraft:diamond" "item replace entity $A weapon.mainhand with minecraft:iron_ingot 5" >/dev/null; sleep 1; w0=$(W $A); say "/nxile sell" 3
w1=$(W $A); if [ -n "$w1" ] && [ "$w1" -gt "$w0" ]; then echo "PASS held iron ingots sell ($w0 -> $w1)"; else echo "FAIL held iron ingots sell ($w0 -> $w1)"; FAILS=$((FAILS+1)); fi
R "clear $A minecraft:iron_ingot" >/dev/null
grep -a "nxile-shop\] loaded" $T/server/logs/latest.log | tail -1 | sed 's/.*\] //;s/^/INFO /'

echo "=== Ultimine: locked until the Many Hands quest; allowlist only"
here 180 0
col(){ R "execute in minecraft:overworld run fill $X $Y $((Z-2)) $X $((Y+4)) $((Z-2)) $1" >/dev/null; sleep 2; }
left(){ R "execute in minecraft:overworld run fill $X $Y $((Z-2)) $X $((Y+4)) $((Z-2)) minecraft:air replace $1" | grep -o 'filled [0-9]*' | grep -o '[0-9]*' || echo 0; }
mine(){ R "item replace entity $A weapon.mainhand with minecraft:diamond_pickaxe" >/dev/null; here 180 0; calm; CLA click 0.5 0.5 --no-move --with-key grave --hold 2.5 >/dev/null; sleep 2; }
R "execute in minecraft:overworld run tp $A $(h $X) $Y $(h $Z) 180 0" "nxile ultimine lock $A" >/dev/null
check "a player who never did the quest (B) is locked" " locked$" "$(R "nxile ultimine status $B")"
check "A locked again for the test" " locked$" "$(R "nxile ultimine status $A")"
# a click that changes nothing at all was lost (a menu still open): no Ultimine outcome leaves the whole column or
# makes no path, so those results get one more try
mine_left(){ local n; col $1; mine; n=$(left $1)
  [ "$n" = 5 ] && { echo "INFO nothing broke (click lost?), trying once more" >&2; col $1; mine; n=$(left $1); }; echo $n; }
n=$(mine_left minecraft:stone); echo "INFO stone left after locked ultimine: $n"
eq "locked: Ultimine breaks only the one block" 4 "$n"
paths(){ R "execute in minecraft:overworld run fill $((X-1)) $((Y-1)) $((Z-2)) $((X+1)) $((Y-1)) $((Z-2)) minecraft:grass_block" "item replace entity $A weapon.mainhand with minecraft:diamond_shovel" >/dev/null
  R "execute in minecraft:overworld run fill $X $Y $((Z-2)) $X $((Y+4)) $((Z-2)) minecraft:air" >/dev/null; here 180 40; calm
  CLA click 0.5 0.5 --button right --no-move --with-key grave --hold 0.3 >/dev/null; sleep 2
  R "execute in minecraft:overworld run fill $((X-1)) $((Y-1)) $((Z-2)) $((X+1)) $((Y-1)) $((Z-2)) minecraft:stone_bricks replace minecraft:dirt_path" | grep -o 'filled [0-9]*' | grep -o '[0-9]*' || echo 0; }
n=$(paths); [ "$n" = 0 ] && { echo "INFO no path made (click lost?), trying once more"; n=$(paths); }; echo "INFO paths made while locked: $n"
eq "locked: Ultimine right-click (shovel paths) makes just one path" 1 "$n"
R "nxile ultimine unlock $A" >/dev/null
check "Ultimine now unlocked" "unlocked" "$(R "nxile ultimine status $A")"
n=$(mine_left minecraft:stone); echo "INFO stone left after unlocked ultimine: $n"
eq "unlocked: the whole 5-block stone column goes" 0 "$n"
n=$(paths); [ "$n" = 0 ] && { echo "INFO no path made (click lost?), trying once more"; n=$(paths); }; echo "INFO paths made unlocked: $n"
eq "unlocked: Ultimine right-click makes the whole row of paths" 3 "$n"
chop(){ col minecraft:oak_planks; R "item replace entity $A weapon.mainhand with minecraft:diamond_axe" >/dev/null; here 180 0; calm
  CLA click 0.5 0.5 --no-move --with-key grave --hold 2.5 >/dev/null; sleep 2; left minecraft:oak_planks; }
n=$(chop); [ "$n" = 5 ] && { echo "INFO no plank broke (click lost?), trying once more"; n=$(chop); }; echo "INFO planks left: $n"
eq "planks are not on the allowlist (only one breaks)" 4 "$n"
check "Ultimine limit is 32" "max_blocks: 32" "$(grep -o 'max_blocks: [0-9]*' $S/config/ftbultimine-server.snbt)"
check "Many Hands quest unlocks Ultimine" "nxile ultimine unlock {p}" "$(cat $S/config/ftbquests/quests/chapters/welcome.snbt)"

echo "=== Carry On: storage, spawners and Lootr chests can't be carried"
carry(){ R "execute in minecraft:overworld run fill $X $Y $((Z-2)) $X $((Y+4)) $((Z-2)) minecraft:air" "execute in minecraft:overworld run setblock $X $Y $((Z-2)) $1" "item replace entity $A weapon.mainhand with minecraft:air" "item replace entity $A weapon.offhand with minecraft:air" >/dev/null
  here 180 29; calm; CLA click 0.5 0.5 --button right --shift --no-move >/dev/null; sleep 2
  R "execute in minecraft:overworld if block $X $Y $((Z-2)) $1"; }
clearfront
OUT=$(carry minecraft:furnace)
# one retry: a menu left open by a missed ESC swallows the click (seen Dec 9 with leaf particles over the pause menu)
printf '%s' "$OUT" | grep -q failed || { echo "INFO furnace not carried on the first click, trying once more"; OUT=$(carry minecraft:furnace); }
check "control first (same aim): a furnace can be carried" "failed" "$OUT"
here 180 60; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3   # put it down on the floor
check "control: the carried furnace was put down" "filled 1" "$(R "execute in minecraft:overworld run fill $((X-6)) $Y $((Z-6)) $((X+6)) $((Y+3)) $((Z+6)) minecraft:air replace minecraft:furnace")"
for b in minecraft:chest minecraft:barrel minecraft:spawner; do
  clearfront; OUT=$(carry $b); check "Carry On can't pick up $b" "passed" "$OUT"
done
# a placed backpack: Sophisticated Backpacks' own sneak-pickup may put it back in the inventory as an item (contents
# kept, normal for that mod); what must not happen is Carry On carrying it as a block
clearfront; bp0=$(R "clear $A sophisticatedbackpacks:backpack 0" | grep -o 'Found [0-9]*' | grep -o '[0-9]*' || echo 0)
OUT=$(carry sophisticatedbackpacks:backpack); bp1=$(R "clear $A sophisticatedbackpacks:backpack 0" | grep -o 'Found [0-9]*' | grep -o '[0-9]*' || echo 0)
if printf '%s' "$OUT" | grep -q passed || [ "$bp1" -gt "$bp0" ]; then echo "PASS Carry On doesn't carry a placed backpack (block stays, or the backpack mod picked it up as an item)"
else echo "FAIL Carry On carried a placed backpack (block gone, not in the inventory)"; FAILS=$((FAILS+1)); fi
clearfront

echo "=== waystones are found, not crafted"
check "no waystone recipe" "unknown\|no such\|invalid\|couldn" "$(R "recipe give $A waystones:waystone")"
check "no sharestone recipe" "unknown\|no such\|invalid\|couldn" "$(R "recipe give $A waystones:red_sharestone")"
R "recipe take $A waystones:warp_scroll" >/dev/null
check "warp scroll recipe still there" "Unlocked" "$(R "recipe give $A waystones:warp_scroll")"

echo "=== graves: owner-only, small XP loss"
clearfront; here 180 0
# graves left by earlier runs (or a failed claim) would be found instead of this run's grave
R "execute in minecraft:overworld run fill $((X-3)) $((Y-1)) $((Z-3)) $((X+3)) $((Y+3)) $((Z+3)) minecraft:air replace yigd:grave" >/dev/null
R "clear $A" "xp set $A 0 levels" "xp set $A 0 points" "xp add $A 30 levels" "give $A minecraft:golden_apple 3" "give $A minecraft:iron_pickaxe" >/dev/null; sleep 1
XP0=$(R "xp query $A points" | grep -o '[0-9]*' | tail -1); L0=$(R "xp query $A levels" | grep -o '[0-9]*' | tail -1)
R "kill $A" >/dev/null; sleep 3
CLA click 0.5 0.4625 >/dev/null; sleep 2; CLA click 0.5 0.4625 >/dev/null; CLA wait-ready --expect-load 10 --settle 3 >/dev/null
GR=$(R "execute in minecraft:overworld positioned $(h $X) $Y $(h $Z) run data get block ~ ~ ~" | head -1); echo "INFO block at death spot: $(printf '%s' "$GR" | cut -c1-120)"
FOUND=""; for dy in 0 1 -1 2; do for dx in 0 1 -1; do for dz in 0 1 -1; do
  [ -z "$FOUND" ] && R "execute in minecraft:overworld if block $((X+dx)) $((Y+dy)) $((Z+dz)) yigd:grave" | grep -q passed && FOUND="$((X+dx)) $((Y+dy)) $((Z+dz))"; done; done; done   # nearest first
check "a grave stands where A died" "[0-9]" "$FOUND"
check "A's apples went into the grave (not on the floor)" "^0$" "$(R "execute in minecraft:overworld positioned $X $Y $Z run execute if entity @e[type=minecraft:item,distance=..6]" | grep -o 'count: [0-9]*' | grep -o '[0-9]*' || echo 0)"
GX=$(h ${FOUND%% *}); GY=$(echo $FOUND | cut -d' ' -f2); GZ=$(h ${FOUND##* }); GT=$(awk "BEGIN{print $GY+0.3}")
R "gamemode survival $B" "execute in minecraft:overworld run tp $B $(h $X) $Y $(h $((Z+2))) $(aim $(h $X) $Y $(h $((Z+2))) $GX $GT $GZ)" >/dev/null; sleep 3
CLB click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "B gets nothing from A's grave" "^0$" "$(R "clear $B minecraft:golden_apple 0" | grep -o 'Found [0-9]*' | grep -o '[0-9]*' || echo 0)"
check "grave still there after B tried" "passed" "$(R "execute in minecraft:overworld if block $FOUND yigd:grave")"
R "execute in minecraft:overworld run tp $B $(h $((X+5))) $Y $(h $((Z+5)))" "gamemode spectator $B" >/dev/null   # out of A's way
R "execute in minecraft:overworld run tp $A $(h $X) $Y $(h $((Z+2))) $(aim $(h $X) $Y $(h $((Z+2))) $GX $GT $GZ)" >/dev/null; CLA wait-ready --expect-load 8 --settle 2 >/dev/null; calm
CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3
check "A got the apples back from the grave" "Found 3" "$(R "clear $A minecraft:golden_apple 0")"
L1=$(R "xp query $A levels" | grep -o '[0-9]*' | tail -1); echo "INFO levels before death $L0, after the grave $L1"
if [ -n "$L1" ] && [ "$L1" -lt "$L0" ] && [ "$L1" -ge $((L0/2)) ]; then echo "PASS small XP loss ($L0 -> $L1 levels)"; else echo "FAIL small XP loss (wanted fewer but most of $L0 levels, got ${L1:-none})"; FAILS=$((FAILS+1)); fi
m=$(mark); R "execute in minecraft:overworld run tp $A 0 200 0" >/dev/null; sleep 2; CLA wait-ready --expect-load 10 --settle 2 >/dev/null
say "/back" 4; OUT=$(chat $m); P1=$(POS); echo "INFO /back after death: $OUT | now at $P1"
check "/back after death returns to the death spot" "^\[4[12][0-9]\." "$P1"
check "no Nxile errors" "^0$" "$(grep -c 'nxile.*\(ERROR\|Exception\)\|ERROR.*nxile' $LOG)"

R "gamemode survival $B" "op $B" >/dev/null; CLB stop >/dev/null
R "op $A" "execute in minecraft:overworld run forceload remove $X $Z" >/dev/null
echo "done: $FAILS failed check(s)"
