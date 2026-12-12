#!/usr/bin/env bash
# /trade checks (realms loop step 3), run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# Starts client B (lclient2, display :80) and stops it at the end. Most steps are driven by op commands that act
# exactly like the window's buttons (/nxile trade ask|accept|offer|button); A's Accept is a real mouse click.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-140)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Shards.*/\1/p'; }
has(){ R "clear $1 $2 0" | grep -o 'Found [0-9]*' | grep -o '[0-9]*' || echo 0; }
since(){ tail -n +$(( $1 + 1 )) $LOG; }
lines(){ wc -l < $LOG; }
# button ids (Trades.java)
ACCEPT=0; CANCEL=1; LEND=2; SH_ADD=10; IOU_ADD=20

echo "=== second client (B)"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 4G >/dev/null || echo "FAIL B launch"
CLB wait-joined >/dev/null 2>&1; CLB wait-ready >/dev/null 2>&1
# clear B first: a loan left from an earlier run ends and mails its item back to A, then clear A
R "clear $B" >/dev/null; sleep 2
R "execute as $A run hub" "execute as $B run hub" "clear $A" "effect give $A resistance 600 4 true" "effect give $B resistance 600 4 true" \
  "nxile wallet $A set 1000" "nxile wallet $B set 1000" "gamemode survival $B" >/dev/null; sleep 2

echo "=== items for Shards, both accept (A's Accept is a mouse click)"
R "give $A minecraft:diamond 3" >/dev/null; sleep 1
L=$(lines)
R "nxile trade ask $A $B" >/dev/null; sleep 1
check "B gets a trade request" "$A asked $B to trade" "$(since $L)"
R "nxile trade accept $B $A" >/dev/null; sleep 3
check "both trade windows open" "trade window open" "$(since $L)"
R "nxile trade offer $A 0" >/dev/null                      # the diamonds (hotbar slot 0)
R "nxile trade button $B $((SH_ADD+2))" >/dev/null           # +100 Shards
sleep 3; CLA screenshot trade-open.png >/dev/null   # accepts within 2 s of the partner's change are refused
R "nxile trade button $B $ACCEPT" >/dev/null; sleep 1
eq "one accept alone doesn't swap" 0 "$(since $L | grep -c 'trade done\|<-> .*: items')"
CLA click 0.5 0.2208 >/dev/null; sleep 3                  # A clicks Accept (GUI scale 3: window top 24, Accept centre 29 below it)
check "A's mouse click on Accept completes the trade" "$A <-> $B: items 3 / 0, shards 0 / 100" "$(since $L)"
eq "B has the diamonds" 3 "$(has $B minecraft:diamond)"
eq "A has no diamonds" 0 "$(has $A minecraft:diamond)"
eq "A's wallet +100" 1100 "$(W $A)"
eq "B's wallet -100" 900 "$(W $B)"
CLA screenshot trade-done.png >/dev/null

echo "=== a change clears both accepts"
L=$(lines)
R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2
R "give $A minecraft:emerald 5" >/dev/null; sleep 1
R "nxile trade offer $A 0" "nxile trade button $A $ACCEPT" "nxile trade button $B $((SH_ADD+1))" "nxile trade button $B $ACCEPT" >/dev/null; sleep 2
eq "B changing the offer after A accepted doesn't swap" 0 "$(since $L | grep -c ': items')"
echo "=== cancel gives each side its own offer back"
R "nxile trade button $B $CANCEL" >/dev/null; sleep 2
check "cancel is logged" "cancelled: $B cancelled the trade" "$(since $L)"
eq "A has its 5 emeralds back" 5 "$(has $A minecraft:emerald)"
eq "B got no emeralds" 0 "$(has $B minecraft:emerald)"

echo "=== no trading in combat"
# PvP doesn't land in the Nexus: step out to the overworld test spot (as travel_tests does), hit, come back
R "execute in minecraft:overworld run tp $A 420.5 120 -379.5" "execute in minecraft:overworld run tp $B 421.5 120 -379.5" >/dev/null; sleep 3
R "effect clear $A" "effect give $A minecraft:instant_health 1 5" "damage $A 6 minecraft:player_attack by $B" >/dev/null; sleep 1
L=$(lines)
R "nxile trade ask $A $B" >/dev/null; sleep 1
eq "a combat-tagged player can't open a trade" 0 "$(since $L | grep -c "$A asked $B")"
R "effect give $A resistance 600 4 true" "execute as $A run hub" "execute as $B run hub" >/dev/null
sleep 16

echo "=== loan: A lends a sword to B for 1 hour"
R "clear $A" "give $A minecraft:iron_sword 1" >/dev/null; sleep 1   # an empty inventory: the sword lands in slot 0
L=$(lines)
R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2
R "nxile trade offer $A 0" "nxile trade button $A $LEND" >/dev/null; sleep 2.5
R "nxile trade button $A $ACCEPT" "nxile trade button $B $ACCEPT" >/dev/null; sleep 2
check "the loan trade went through" "lend 1h / 0h" "$(since $L)"
eq "B holds the sword" 1 "$(has $B minecraft:iron_sword)"
check "the ledger shows the loan" "borrowed Iron Sword" "$(R "nxile trade ledger $B")"
CLB screenshot trade-loan-b.png >/dev/null 2>&1
L=$(lines)
R "nxile trade expire $B" >/dev/null; sleep 2
eq "when the time is up the sword leaves B" 0 "$(has $B minecraft:iron_sword)"
eq "and comes back to A" 1 "$(has $A minecraft:iron_sword)"
check "the loan is closed" "loan .* ended (the loan time ran out)" "$(since $L)"

echo "=== loan: the borrower dies, the item goes home (not into the grave)"
L=$(lines)
R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2
R "nxile trade offer $A 0" "nxile trade button $A $LEND" >/dev/null; sleep 2.5
R "nxile trade button $A $ACCEPT" "nxile trade button $B $ACCEPT" >/dev/null; sleep 2
eq "B borrowed it again" 1 "$(has $B minecraft:iron_sword)"
# nobody can die in the Nexus: B steps out to the overworld test spot first
R "execute in minecraft:overworld run tp $B 421.5 120 -379.5" >/dev/null; sleep 3
R "gamerule doImmediateRespawn true" "effect clear $B" "kill $B" >/dev/null; sleep 3
check "B's death ends the loan" "ended (the borrower died)" "$(since $L)"
eq "A has the sword back" 1 "$(has $A minecraft:iron_sword)"
eq "no loaned sword lies on the ground" "" "$(R "execute if entity @e[type=item,nbt={Item:{id:\"minecraft:iron_sword\"}}]" | grep -o 'count: [0-9]*')"
R "gamerule doImmediateRespawn false" >/dev/null
R "execute as $B run hub" "effect give $B resistance 600 4 true" >/dev/null; sleep 2

echo "=== IOU: B owes A 100; half of B's income goes to A until paid"
L=$(lines)
R "nxile trade forgive $B" >/dev/null; D0=0   # earlier runs may have left a debt
R "nxile wallet $A set 1000" "nxile wallet $B set 1000" >/dev/null
R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2
R "nxile trade button $B $((IOU_ADD+2))" >/dev/null; sleep 2.5
R "nxile trade button $A $ACCEPT" "nxile trade button $B $ACCEPT" >/dev/null; sleep 2
check "the IOU trade went through" "iou 0 / 100" "$(since $L)"
owed(){ R "nxile trade ledger $B" | sed -n "s/.* owes \([0-9]*\) to $A.*/\1/p"; }
eq "the ledger shows B owes 100 more" $((D0+100)) "$(owed)"
R "give $B nxile:nx_coin 60" >/dev/null; sleep 2           # 60 Shards of income for B
eq "B keeps half of the 60" 1030 "$(W $B)"
eq "A gets the other half" 1030 "$(W $A)"
eq "B now owes 30 less" $((D0+70)) "$(owed)"
# the phone Bank lists the IOU (fresh client: the phone opens on System; down + right = Bank)
CLA key UP --hold 0.35 >/dev/null; sleep 0.6; CLA key DOWN RIGHT ENTER --hold 0.35 >/dev/null; sleep 2
CLA screenshot trade-bank.png >/dev/null
CLA key ESC ESC --hold 0.35 >/dev/null; sleep 1

echo "=== review fixes (each failed on the build before the fix)"
OUT="execute in minecraft:overworld run tp"
trade(){ R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2; }
both(){ sleep 2.5; R "nxile trade button $A $ACCEPT" "nxile trade button $B $ACCEPT" >/dev/null; sleep 2; }
R "clear $A" "clear $B" "nxile wallet $A set 1000" "nxile wallet $B set 1000" >/dev/null; sleep 1

# 1: a loan into a full inventory crashed the server (drop -> toss event -> put back -> drop ...)
L=$(lines)
R "give $B minecraft:dirt 2304" "give $A minecraft:iron_sword 1" >/dev/null; sleep 1
trade; R "nxile trade offer $A 0" "nxile trade button $A $LEND" >/dev/null; both
check "server still up after lending into a full inventory" "There are" "$(R list)"
check "the loan ends at once and the sword goes home" "ended (no room in the borrower's inventory)" "$(since $L)"
eq "A has the sword back" 1 "$(has $A minecraft:iron_sword)"

# 8: a gift into a full inventory dropped on the ground; now it waits in bound mail
L=$(lines)
R "clear $A" "give $A minecraft:emerald 1" >/dev/null; sleep 1
trade; R "nxile trade offer $A 0" >/dev/null; both
check "the emerald went to B's bound mail, not the ground" "Emerald for $B went to bound mail" "$(since $L)"
eq "no emerald lies on the ground" "" "$(R "execute if entity @e[type=item,nbt={Item:{id:\"minecraft:emerald\"}}]" | grep -o 'count: [0-9]*')"
R "clear $B" >/dev/null; sleep 7
eq "B gets the emerald once there is room" 1 "$(has $B minecraft:emerald)"
R "clear $A" "clear $B" >/dev/null

# 2: stacks (and food, drinks, totems) can't be lent: split or used-up stacks came back wrong
L=$(lines)
R "give $A minecraft:diamond 3" >/dev/null; sleep 1
trade; R "nxile trade offer $A 0" "nxile trade button $A $LEND" >/dev/null; both
eq "lending 3 diamonds is refused" 0 "$(since $L | grep -c ': items')"
R "nxile trade button $A $CANCEL" >/dev/null; sleep 2
eq "A keeps the diamonds" 3 "$(has $A minecraft:diamond)"
R "clear $A" >/dev/null

# 7: an accept within 2 s of the partner's change is refused (no switching an offer under a click)
L=$(lines)
R "give $A minecraft:emerald 2" >/dev/null; sleep 1
trade; R "nxile trade button $B $((SH_ADD+1))" >/dev/null; sleep 2.5
R "nxile trade offer $A 0" "nxile trade button $B $ACCEPT" "nxile trade button $A $ACCEPT" >/dev/null; sleep 2
eq "B's accept right after A's change doesn't count" 0 "$(since $L | grep -c ': items')"
R "nxile trade button $B $ACCEPT" >/dev/null; sleep 2
check "B's accept 2 s later does" "items 2 / 0, shards 0 / 10" "$(since $L)"
R "clear $A" "clear $B" >/dev/null

# 3: dying mid-trade left the session open and the dead player's offer was lost
L=$(lines)
R "give $A minecraft:gold_ingot 3" "gamerule doImmediateRespawn true" >/dev/null; sleep 1
# a change of dimension closes the window, and nobody dies in the Nexus: both step out first, then trade
R "$OUT $A 420.5 120 -379.5" "$OUT $B 421.5 120 -379.5" >/dev/null; sleep 3
trade; R "nxile trade offer $A 0" >/dev/null; sleep 1
R "effect clear $A" "kill $A" >/dev/null; sleep 3
check "A's death cancels the trade" "cancelled: $A died" "$(since $L)"
eq "B got no gold" 0 "$(has $B minecraft:gold_ingot)"
R "gamerule doImmediateRespawn false" "execute as $A run hub" "execute as $B run hub" "effect give $A resistance 600 4 true" >/dev/null; sleep 3

# 4: crafting with a borrowed item (here: the repair recipe, loaned sword + own sword)
L=$(lines)
R "clear $A" "clear $B" "give $A minecraft:iron_sword[damage=100] 1" >/dev/null; sleep 1
trade; R "nxile trade offer $A 0" "nxile trade button $A $LEND" >/dev/null; both
R "give $B minecraft:iron_sword[damage=100] 1" >/dev/null; sleep 1
check "no crafting result while a borrowed item is in the grid" "craft result: none" "$(R "nxile trade craftcheck $B")"
R "nxile trade expire $B" >/dev/null; sleep 2
R "give $B minecraft:iron_sword[damage=100] 1" >/dev/null; sleep 1
check "control: two plain swords do repair" "craft result: 1 minecraft:iron_sword" "$(R "nxile trade craftcheck $B")"

# 9: two creditors took 75% of income; now half in total
R "clear $A" "clear $B" "nxile wallet $B set 1000" >/dev/null
R "nxile trade forgive $B" "nxile trade iou $B 00000000-0000-0000-0000-00000000c0de 1000" "nxile trade iou $B 00000000-0000-0000-0000-00000000beef 1000" >/dev/null
R "give $B nxile:nx_coin 60" >/dev/null; sleep 2
eq "B keeps half of income with two creditors" 1030 "$(W $B)"
R "nxile trade forgive $B" "clear $B" >/dev/null

echo "=== a player leaving mid-trade gets their offer back"
L=$(lines)
R "give $B minecraft:gold_ingot 4" >/dev/null; sleep 1
R "nxile trade ask $A $B" "nxile trade accept $B $A" >/dev/null; sleep 2
R "nxile trade offer $B 0" >/dev/null; sleep 1
CLB stop >/dev/null 2>&1; sleep 5
check "the trade is cancelled when B leaves" "cancelled: $B left the game" "$(since $L)"
eq "A got no gold" 0 "$(has $A minecraft:gold_ingot)"
check "no trade errors in the server log" "^0$" "$(grep -c "nxile-trade.*\(ERROR\|bad\)\|Exception.*trade" $LOG)"

R "clear $A" "nxile wallet $A set 1000" >/dev/null
echo "trade FAILS: $FAILS"
