#!/usr/bin/env bash
# Wallet + two-player rift party checks, run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# Starts a second client (NxileTestB, own game dir ~/nxile-test/lclient2, display :80) and stops it at the end.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-120)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Shards.*/\1/p'; }
nocoin(){ R "clear $1 nxile:nx_coin 0" "clear $1 nxile:nx_coin 0" "clear $1 nxile:nx_coin 0" | grep -c "No items"; }

echo "=== second client (B) starting in the background"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 4G >/dev/null || echo "FAIL B launch"

echo "=== wallet (A)"
R "execute as $A run hub" "clear $A" "effect give $A resistance 600 4 true" >/dev/null; sleep 2
w=$(W $A); echo "start wallet $w"
R "give $A nxile:nx_coin 192" >/dev/null; sleep 1
n=$(W $A); eq "/give 3 cogs -> wallet +192" 192 $((n-w)); w=$n
eq "no coin items carried after /give" 3 "$(nocoin $A)"
R "execute at $A run summon item ~ ~ ~ {Item:{id:\"nxile:nx_coin\",count:32},PickupDelay:0s}" >/dev/null; sleep 2
n=$(W $A); eq "ground pickup 2 sprockets -> +32" 32 $((n-w)); w=$n
R "give $A minecraft:cobblestone 2304" >/dev/null; sleep 1
R "execute at $A run summon item ~ ~ ~ {Item:{id:\"nxile:nx_coin\",count:5},PickupDelay:0s}" >/dev/null; sleep 2
n=$(W $A); eq "pickup with a full inventory -> +5" 5 $((n-w)); w=$n
eq "no coin item left on the ground" "" "$(R "execute if entity @e[type=item,nbt={Item:{id:\"nxile:nx_coin\"}}]" | grep -o 'count: [0-9]*')"
R "clear $A minecraft:cobblestone" >/dev/null
R "give $A minecraft:shulker_box[container=[{slot:0,item:{id:\"nxile:nx_coin\",count:64}},{slot:4,item:{id:\"minecraft:diamond\",count:1}}]]" >/dev/null; sleep 3
n=$(W $A); eq "coins inside a carried shulker -> +64" 64 $((n-w)); w=$n
INV=$(R "data get entity $A Inventory"); check "shulker keeps its diamond" "minecraft:diamond" "$INV"; eq "shulker has no cogs left" 0 "$(printf '%s' "$INV" | grep -c nx_coin)"
R "clear $A" >/dev/null
R "execute as $A run nxile daily" >/dev/null; sleep 1
n=$(W $A); if [ -n "${SKIP_DAILY:-}" ]; then echo "SKIP daily claim"; else [ $((n-w)) -gt 0 ] && echo "PASS daily claim paid into the wallet (+$((n-w)))" || { echo "FAIL daily claim (+$((n-w)))"; FAILS=$((FAILS+1)); }; fi; w=$n
eq "daily left no coin items" 3 "$(nocoin $A)"
R "give $A nxile:nx_coin 128" >/dev/null; sleep 1; w=$(W $A)
R "execute as $A run nxile armory" >/dev/null; sleep 1
n=$(W $A); eq "Armory pull takes 128 from the wallet" -128 $((n-w)); w=$n

echo "=== take coins out of a barrel with the mouse (A)"
R "execute in minecraft:overworld run tp $A -67.5 103 -299.5 0 0" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null
R "execute at $A run fill ~-2 ~ ~1 ~2 ~2 ~3 air" >/dev/null
# a barrel, not a chest: its open=true block state tells us the click really opened it (the slow test client drops clicks)
R "execute at $A run setblock ~ ~1 ~2 minecraft:barrel[facing=north]{Items:[{Slot:0b,id:\"nxile:nx_coin\",count:64},{Slot:1b,id:\"nxile:nx_coin\",count:48}]}" >/dev/null
CLA key 9 >/dev/null; sleep 1
for i in 1 2 3 4 5; do CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
  R "execute at $A if block ~ ~1 ~2 minecraft:barrel[open=true]" | grep -q passed && break; done
check "barrel opened by a right-click" "Test passed" "$(R "execute at $A if block ~ ~1 ~2 minecraft:barrel[open=true]")"
CLA screenshot chest-open.png >/dev/null
CLA click 0.331 0.2625 --shift >/dev/null; sleep 1      # shift-click slot 0 into the inventory
CLA click 0.373 0.2625 >/dev/null; sleep 1              # pick slot 1 up onto the cursor
CLA screenshot chest-after.png >/dev/null
CLA key ESC >/dev/null; sleep 1
n=$(W $A); eq "coins taken from a barrel (shift-click + cursor) -> +112" 112 $((n-w)); w=$n
check "barrel is empty" "data: \[\]" "$(R "execute at $A run data get block ~ ~1 ~2 Items")"
R "execute at $A run setblock ~ ~1 ~2 air" >/dev/null

echo "=== B joins"
CLB wait-title --timeout 1200 >/dev/null && CLB wait-joined --timeout 900 >/dev/null || echo "FAIL B did not join"
R "op $B" "gamemode survival $B" "effect give $B resistance 900 4 true" "effect give $A resistance 900 4 true" "time set day" >/dev/null
CLB wait-ready --timeout 300 --settle 5 >/dev/null || echo "FAIL B still loading terrain"
check "both players online" "2 of" "$(R list)"

echo "=== wallet edge cases (fresh review fixes)"
UA=$(R "data get entity $A UUID" | sed -n 's/.*\[I; *\([-0-9, ]*\)\].*/\1/p')
w=$(W $B)
R "execute at $B run summon item ~ ~ ~ {Item:{id:\"nxile:nx_coin\",count:64},PickupDelay:0s,Owner:[I;$UA]}" >/dev/null; sleep 2
eq "coin meant for A is not paid to B" 0 $(( $(W $B) - w ))
R "kill @e[type=item,nbt={Item:{id:\"nxile:nx_coin\"}}]" >/dev/null
R "gamemode creative $A" >/dev/null; w=$(W $A)
R "give $A nxile:nx_coin 4096" >/dev/null; sleep 1
eq "creative coins are not money" 0 $(( $(W $A) - w ))
R "gamemode survival $A" >/dev/null; sleep 1
eq "creative coins still not money after going back to survival" 0 $(( $(W $A) - w ))
eq "creative coins removed on leaving creative" 1 "$(R "clear $A nxile:nx_coin 0" | grep -c "No items")"

open_rift(){
  R "nxile rift closeall" "execute in minecraft:overworld run tp $A -67.5 103 -299.5 0 0" >/dev/null; sleep 2
  R "execute as $A at $A run nxile rift open" >/dev/null; sleep 1
  OUT=$(grep "nxile-rift\] opened" $LOG | tail -1)
  read RX RY RZ <<< "$(echo "$OUT" | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
  R "fill $((RX-2)) $RY $((RZ-3)) $((RX+2)) $((RY+2)) $((RZ-1)) air" >/dev/null
  R "execute in minecraft:overworld run tp $A $(awk "BEGIN{print $RX+0.1}") $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" \
    "execute in minecraft:overworld run tp $B $(awk "BEGIN{print $RX+0.9}") $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
  sleep 2; CLA wait-ready >/dev/null; CLB wait-ready >/dev/null
}

enter_both(){   # the slow test clients drop clicks now and then: click until each player is inside
  for i in 1 2 3 4 5; do
    R "data get entity $A Dimension" | grep -q rifts || CLA click 0.5 0.5 --button right --no-move >/dev/null
    R "data get entity $B Dimension" | grep -q rifts || CLB click 0.5 0.5 --button right --no-move >/dev/null
    sleep 3; [ "$(R "execute in nxile:rifts if entity @a[name=$A]" "execute in nxile:rifts if entity @a[name=$B]" | grep -c passed)" = 2 ] && break
  done
}
echo "=== party run 1: both enter, clear, both paid"
wa=$(W $A); wb=$(W $B)
open_rift
CLA key 9 >/dev/null; CLB key 9 >/dev/null; sleep 1
enter_both
check "A in the rift" "nxile:rifts" "$(R "data get entity $A Dimension")"
check "B in the rift" "nxile:rifts" "$(R "data get entity $B Dimension")"
check "both in adventure mode" "count: 2" "$(R "execute if entity @a[gamemode=adventure]")"
CLA wait-ready --expect-load 10 >/dev/null; CLB wait-ready --expect-load 10 >/dev/null
CLA screenshot party-A.png >/dev/null; CLB screenshot party-B.png >/dev/null
# what was spawned (a mob can already be dead by now: skeleton arrows, a witch)
check "wave 1 scaled for 2 players (7 mobs)" "wave 1: 7 mobs for a party of 2" "$(grep -a 'nxile-rift\] rift .* wave 1:' $S/logs/latest.log | tail -1)"
for i in $(seq 1 7); do sleep 8; R "kill @e[tag=nxile_rift_mob]" >/dev/null; done
sleep 3
check "cleared by 2 players" "cleared by 2 player" "$(grep "nxile-rift\] instance .* cleared" $LOG | tail -1)"
na=$(W $A); nb=$(W $B)
[ $((na-wa)) -gt 0 ] && [ $((nb-wb)) -gt 0 ] && echo "PASS both paid into wallets (A +$((na-wa)), B +$((nb-wb)))" || { echo "FAIL rewards A +$((na-wa)) B +$((nb-wb))"; FAILS=$((FAILS+1)); }
R "execute as $A run nxile rift leave" "execute as $B run nxile rift leave" >/dev/null; sleep 2
check "A back in the overworld" "overworld" "$(R "data get entity $A Dimension")"
check "B back in the overworld" "overworld" "$(R "data get entity $B Dimension")"
check "both back in survival" "count: 2" "$(R "execute if entity @a[gamemode=survival]")"

echo "=== party run 2: B dies inside, A tries /hub, then leaves"
R "gamerule doImmediateRespawn true" >/dev/null
open_rift
enter_both
check "both entered again" "count: 2" "$(R "execute if entity @a[gamemode=adventure]")"
R "effect clear $B" "kill $B" >/dev/null; sleep 4
check "dead B is out of the rift" "overworld\|haven" "$(R "data get entity $B Dimension")"
check "dead B back in survival" "count: 1" "$(R "execute if entity @a[name=$B,gamemode=survival]")"
R "execute as $A run hub" >/dev/null; sleep 2
check "/hub is refused inside a rift" "nxile:rifts" "$(R "data get entity $A Dimension")"
R "execute as $A run nxile rift leave" >/dev/null; sleep 3
check "A out via rift leave" "overworld" "$(R "data get entity $A Dimension")"
check "A back in survival" "count: 1" "$(R "execute if entity @a[name=$A,gamemode=survival]")"
sleep 8
check "empty instance cleaned up" "cleaned up" "$(grep "nxile-rift\] instance" $LOG | tail -1)"
R "gamerule doImmediateRespawn false" "nxile rift closeall" >/dev/null

echo "=== one key to first person (F4 toggles over-the-shoulder and first person)"
CLA key F5 >/dev/null; sleep 1; CLA screenshot view-shoulder.png >/dev/null   # into the over-the-shoulder view
CLA key F4 --hold 0.2 >/dev/null; sleep 1; CLA screenshot view-f4-first.png >/dev/null                        # F4: back to first person (F5 twice is the front view, and F4 from there left every later suite over the shoulder)

echo "=== dimension titles (??? fix)"
R "execute as $A run nxile farm" >/dev/null; sleep 2; CLA screenshot title-farm.png >/dev/null
R "execute as $A run hub" >/dev/null; sleep 2; CLA screenshot title-haven.png >/dev/null

CLB stop >/dev/null
echo "done: $FAILS failed check(s)"
