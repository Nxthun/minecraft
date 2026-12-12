#!/usr/bin/env bash
# Party sync check (Phase 18, design/party-sync-v1.md): alone a player may enter rifts 1 rank above their own, with an
# online OPAC party member 2; the rift alert agrees; a 2-player clear pays the lower-ranked player catch-up XP.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`. Starts client B (lclient2, display :80), stops it.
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
lines(){ wc -l < $1; }
since(){ tail -n +$(( $2 + 1 )) $1; }
level(){ R "execute as $1 run nxile profile" | sed -n 's/.*Level \([0-9]*\).*/\1/p' | head -1; }
dim(){ R "data get entity $1 Dimension" | grep -v "^>" | grep . | tail -1; }

LVA=$(level $A); LVB=""; BUP=0; LINKED=0
WASOP=$(R "op $A" | grep -c "already")
restore(){ R "nxile rift closeall" >/dev/null
  for p in $A $B; do R "execute as $p run nxile rift leave" >/dev/null; done
  [ "$LINKED" = 1 ] && R "nxile rift testparty $A $B false" >/dev/null   # B may be offline: a game profile works
  [ -n "$LVA" ] && R "nxile level $A $LVA" >/dev/null; [ "$BUP" = 1 ] && restoreB
  [ "$BUP" = 1 ] && CLB stop >/dev/null
  if [ "$WASOP" = 1 ]; then R "op $A" >/dev/null; else R "deop $A" >/dev/null; fi; }
restoreB(){ [ -n "$LVB" ] && R "nxile level $B $LVB" >/dev/null; [ "${WASOPB:-0}" = 1 ] && R "op $B" >/dev/null; LVB=""; }   # needs B online
trap restore EXIT

echo "=== second client (B) starting in the background"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 4G >/dev/null && BUP=1 || echo "FAIL B launch"
for i in $(seq 1 120); do R "list" | grep -q $B && break; sleep 5; done
check "B is online" "$B" "$(R list)"
LVB=$(level $B); WASOPB=$(R "op $B" | grep -c "already")

# ranks: A level 12 = D (1); B level 40 = A (4). Ops bypass the rule, so both play as non-ops here.
R "deop $A" "deop $B" "nxile level $A 12" "nxile level $B 40" "nxile rift closeall" "nxile rift testparty $A $B false" "nxile rift testparty $B $A false" >/dev/null   # parties left over from earlier runs, either way round
R "effect give $A minecraft:resistance 900 4 true" "effect give $B minecraft:resistance 900 4 true" >/dev/null

# open_rift <rank>: a rift of that rank in front of A (and B), path cleared; RX RY RZ = its block
open_rift(){
  # closeall skips a rift whose room is still running (a player just left it): wait until every old rift is gone,
  # or the old rift at the same spot takes the click instead of the new one
  local i; for i in $(seq 1 15); do R "nxile rift closeall" >/dev/null; R "nxile rift list" | grep -q "#[0-9]" || break; sleep 2; done
  R "execute in minecraft:overworld run tp $A -67.5 103 -299.5 0 0" >/dev/null; sleep 2
  local L; L=$(lines $LOG); R "execute as $A at $A run nxile rift open $1" >/dev/null; sleep 1
  OUT=$(since $LOG $L | grep -a "nxile-rift\] opened" | tail -1); RID=$(echo "$OUT" | sed -n 's/.*opened #\([0-9]*\).*/\1/p')
  read RX RY RZ <<< "$(echo "$OUT" | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
  R "fill $((RX-2)) $RY $((RZ-3)) $((RX+2)) $((RY+2)) $((RZ-1)) air" >/dev/null
  R "execute in minecraft:overworld run tp $A $(awk "BEGIN{print $RX+0.1}") $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" \
    "execute in minecraft:overworld run tp $B $(awk "BEGIN{print $RX+0.9}") $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
  sleep 2; CLA wait-ready >/dev/null; [ "$BUP" = 1 ] && CLB wait-ready >/dev/null
}
alert(){ grep -a "nxile-rift\] alert #$RID to $1:" $LOG | tail -1 | sed 's/.*: //'; }
# try_enter <player client fn> <player>: right-click the rift until inside, or 5 tries (refused stays outside)
try_enter(){ local i; for i in 1 2 3 4 5; do dim $2 | grep -q rifts && return; $1 click 0.5 0.5 --button right --no-move >/dev/null; sleep 3; done; }
refusal(){ since $CLOG $1 | grep -a '\[CHAT\].*too dangerous' | tail -1; }
leave(){ R "execute as $1 run nxile rift leave" >/dev/null; sleep 2; }
CLA key 9 >/dev/null; CLB key 9 >/dev/null

echo "=== alone (no party): D-rank A may enter C (+1), not B (+2)"
open_rift C
check "alert: A can enter the C rift" "can enter" "$(alert $A)"
try_enter CLA $A; check "A (D) entered the C rift alone" "rifts" "$(dim $A)"; leave $A
open_rift B
check "alert: A alone is warned off the B rift" "too dangerous" "$(alert $A)"
M=$(lines $CLOG); try_enter CLA $A
check "A (D) alone is kept out of the B rift" "overworld" "$(dim $A)"
check "the refusal says to join a party" "join a party for 2" "$(refusal $M)"

echo "=== in a party with B online: A may enter B (+2), not A (+3)"
check "A and B share an OPAC party" "reach +2" "$(R "nxile rift testparty $A $B true")"
check "a second party for a partied player is refused (OPAC crashes on such data)" "join failed" "$(R "nxile rift testparty $B $A true")"
LINKED=1
open_rift B
check "alert: A in a party can enter the B rift" "can enter" "$(alert $A)"
try_enter CLA $A; check "A (D) in a party entered the B rift" "rifts" "$(dim $A)"; leave $A
open_rift A
check "alert: A is still warned off the A rift" "too dangerous" "$(alert $A)"
M=$(lines $CLOG); try_enter CLA $A
check "A (D) in a party is kept out of the A rift (+3)" "overworld" "$(dim $A)"
check "the refusal says even a party stops at 2" "even in a party" "$(refusal $M)"

echo "=== catch-up XP: A (D) and B (A) clear a B rift together"
open_rift B
L=$(lines $LOG); M=$(lines $CLOG)
try_enter CLA $A; try_enter CLB $B
eq "both inside" 2 "$(R "execute in nxile:rifts if entity @a[name=$A]" "execute in nxile:rifts if entity @a[name=$B]" | grep -c passed)"
for i in $(seq 1 30); do sleep 6; R "kill @e[tag=nxile_rift_mob]" >/dev/null
  since $LOG $L | grep -aq "nxile-rift\] instance .* cleared by" && break; done
check "cleared by 2 players" "cleared by 2 player" "$(since $LOG $L | grep -a 'nxile-rift\] instance .* cleared by' | tail -1)"
check "A (2 ranks under B) gets catch-up x2.0" "$A catch-up x2.0" "$(since $LOG $L | grep -a "catch-up" | grep $A)"
eq "B (above the rift) gets no catch-up" "" "$(since $LOG $L | grep -a "catch-up" | grep $B)"
check "A's clear message shows the bonus" "+100 % catch-up" "$(since $CLOG $M | grep -a '\[CHAT\].*Rift cleared' | tail -1)"
leave $A; leave $B

echo "=== solo clear: no catch-up"
R "nxile rift testparty $A $B false" >/dev/null; LINKED=0
open_rift C
L=$(lines $LOG)
try_enter CLA $A
for i in $(seq 1 30); do sleep 6; R "kill @e[tag=nxile_rift_mob]" >/dev/null
  since $LOG $L | grep -aq "nxile-rift\] instance .* cleared by" && break; done
check "A cleared the C rift alone" "cleared by 1 player" "$(since $LOG $L | grep -a 'nxile-rift\] instance .* cleared by' | tail -1)"
eq "no catch-up alone" "" "$(since $LOG $L | grep -a "catch-up")"
leave $A

echo "=== party member offline: back to +1"
R "nxile rift testparty $A $B true" >/dev/null; LINKED=1
restoreB; CLB stop >/dev/null; BUP=0
for i in $(seq 1 30); do R "list" | grep -q $B || break; sleep 2; done
open_rift B
check "alert: with B offline A is warned off the B rift" "too dangerous" "$(alert $A)"
try_enter CLA $A; check "A is kept out of the B rift with B offline" "overworld" "$(dim $A)"
echo "SYNC: $FAILS failures"
