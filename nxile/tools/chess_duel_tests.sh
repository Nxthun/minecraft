#!/usr/bin/env bash
# Chess duel checks in game, run on altair after `NAME=NxileTestA bash ingame_check.sh up`: the portal, the stake window,
# real clicks and drags on the board, a whole game to mate, loss, draw, time-out, forfeit by Esc, refusals, the shield,
# server tick time while the boss thinks, and last a kick in mid-game (the player is gone after it).
# Screenshots: lclient/shots/chess-*.png
set -u
T=~/nxile-test; S=$T/server; A=NxileTestA
export NX_NEOFORGE=21.1.268
CL(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
LOG=$S/logs/latest.log; ALOG=$T/lclient/game/logs/latest.log; FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-220)"; FAILS=$((FAILS+1)); fi; }
same(){ if [ "$2" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $3"; FAILS=$((FAILS+1)); fi; }
lines(){ wc -l < "$1"; }
since(){ tail -n +$(( $2 + 1 )) "$1"; }
waitfor(){ local i; for i in $(seq 1 $(( $4 * 2 ))); do since "$1" "$2" | grep -a -m1 -- "$3" && return 0; sleep 0.5; done; return 1; }
OW="execute in minecraft:overworld run"
info(){ R "nxile chess info $A" | grep -v '^>'; }
field(){ info | grep -oE "$1=[^ ]*" | head -1 | cut -d= -f2; }
gems(){ R "clear $A minecraft:diamond 0" | grep -oE '[0-9]+ matching' | cut -d' ' -f1 | grep . || echo 0; }
purse(){ R "nxile coins $A" 2>/dev/null | grep -oE '[0-9,]+' | tail -1; }
myturn(){ local i; for i in $(seq 1 40); do info | grep -qE "turn=player|duel=none" && return; sleep 0.25; done; }
K(){ CL key "$@" --hold 0.2 >/dev/null; sleep 0.5; }
shot(){ CL screenshot chess-$1.png >/dev/null; }
# a real click on a square like e2, from where the client says the board is
sq(){ python3 -c '
import sys; x,y,w=map(float,sys.argv[1:4]); s=sys.argv[4]; h=w*16/9
print("%.4f %.4f" % (x+(ord(s[0])-97+.5)*w, y+(8-int(s[1])+.5)*h))' $(grep -a "board at" $ALOG | tail -1 | sed 's/.*board at//; s/square//') $1; }
click(){ CL click $(sq $1) >/dev/null; sleep 0.4; }
stake(){ R "clear $A" "item replace entity $A weapon.mainhand with minecraft:diamond 64" >/dev/null; sleep 0.3; }
begin(){ stake; R "nxile chess start $A${1:+ $1}" >/dev/null; sleep 1.5; }

CL wait-ready --expect-load 10 >/dev/null
fixes(){
echo "=== review fixes: held Esc, clock on show, refusals, bad position, crash copies"
local L C
R "$OW tp $A 428.5 200 -380.5 -90 0" "gamemode survival $A" >/dev/null; sleep 2
L=$(lines $LOG); begin; CL key ESC --hold 2 >/dev/null; sleep 1
check "holding Esc doesn't forfeit" "duel=[0-9]" "$(info)"
sleep 3; K ESC; K ESC; K ESC; begin
for i in $(seq 1 70); do echo "nxile chess move $A e4e5"; done > /tmp/nxc.$$; mapfile -t M < /tmp/nxc.$$; rm -f /tmp/nxc.$$; L=$(lines $LOG); R "${M[@]}" >/dev/null
C=$(since $LOG $L | grep -c "refused"); [ "$C" -le 50 ] && echo "PASS refusals stop filling the log ($C lines for 70 tries)" || { echo "FAIL refusals fill the log: $C lines for 70 tries"; FAILS=$((FAILS+1)); }
# an autosave in mid-game, then the end of the game and no save: what a crash would leave on disk
R "save-all" >/dev/null; sleep 4; local D0 T0; D0=$(ondisk); T0=${D0##* }; same "mid-game the stake is in the saved escrow, not on the player" "0 64 $T0" "$D0"
K ESC; K ESC; sleep 1; same "after the game no copy stays in the saved escrow" "32 0 $((T0+32))" "$(ondisk)"; K ESC
stake; R "nxile chess start $A nonsense" >/dev/null; sleep 0.5; same "a bad position leaves the hand alone" 64 "$(gems)"
L=$(lines $LOG); begin; R "nxile chess clock $A 4000" "nxile chess move $A e2e4" >/dev/null; myturn; R "nxile chess clock $A 1500" >/dev/null; sleep 3; shot timeout; K ESC
}
# diamonds saved on disk: the player's file, the escrow, the trophies
ondisk(){ python3 $T/nbt_stake.py $S/world $(python3 -c 'import hashlib,uuid,sys; b=bytearray(hashlib.md5(("OfflinePlayer:"+sys.argv[1]).encode()).digest()); b[6]=b[6]&15|48; b[8]=b[8]&63|128; print(uuid.UUID(bytes=bytes(b)))' $A); }
echo "=== the portal and the stake window"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" "gamerule sendCommandFeedback true" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null; sleep 1
R "$OW tp $A 428.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile chess level $A 0" "nxile minigame expire $A" >/dev/null; sleep 3
CL wait-ready >/dev/null 2>&1; sleep 2
fixes; [ "${ONLY:-}" = fixes ] && { echo "FIXES DONE, $FAILS failed"; exit; }
R "nxile chess level $A 0" "clear $A" >/dev/null
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile minigame open $A chess" >/dev/null; sleep 2
P=$(since $LOG $L | grep -a "portal .* (chess" | tail -1); check "a chess portal opens" "(chess, " "$P"
read -r px py pz <<< "$(echo "$P" | grep -oE -- '-?[0-9]+ -?[0-9]+ -?[0-9]+$')"
R "item replace entity $A hotbar.0 with minecraft:diamond 64" "$OW tp $A $px.5 $py $((pz+3)).5 180 5" >/dev/null; sleep 3; shot portal
CL click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "a right-click on the portal opens the stake window" "ante open" "$(since $ALOG $AL)"; shot ante
K ENTER; sleep 2
check "Challenge starts a game at level 0" "challenges .* (level 0, stake 0" "$(since $LOG $L)"
sleep 1; check "the portal closes" "closed: the duel started" "$(since $LOG $L)"
same "the start: your turn, no moves" "player" "$(field turn)"; shot start

echo "=== real clicks"
click e2; shot picked; click e4
check "clicking e2 then e4 moves the pawn" "moves=e2e4" "$(info)"; shot thinking
myturn; same "the boss answers" 2 "$(info | grep -o 'moves=.*' | tr -cd , | wc -c)"
L2=$(lines $LOG); R "nxile chess move $A b1c3" "nxile chess move $A h2h3" >/dev/null; sleep 0.3   # two at once: the second comes while the boss thinks
check "a move out of turn is refused" "refused .*not their turn" "$(since $LOG $L2)"; myturn
R "nxile chess move $A e4e6" >/dev/null; sleep 0.3
check "an illegal move is refused" "refused .*not legal" "$(since $LOG $L)"
same "and the game stands as it was" 4 "$(info | grep -o 'moves=.*' | tr -cd , | wc -c)"
H=$(R "data get entity $A Health" | tail -1); R "damage $A 6" >/dev/null; sleep 0.5
same "the player can't be hurt in a game" "$H" "$(R "data get entity $A Health" | tail -1)"
K ESC; K ESC; sleep 1; check "Esc twice forfeits" "$A: forfeit" "$(since $LOG $L)"; shot forfeit
K ESC; sleep 1

echo "=== a whole game to a win at level 0, 64 diamonds at stake"
V0=$(field level); L=$(lines $LOG); begin
check "the stake is worth something" "stake [1-9]" "$(since $LOG $L)"
same "the stake leaves the hand" 0 "$(gems)"
for i in $(seq 1 130); do myturn; info | grep -q duel=none && break; R "nxile chess auto $A" >/dev/null; [ $i = 12 ] && shot middle; sleep 0.3; done
check "checkmate wins" "$A: win after" "$(since $LOG $L)"; since $LOG $L | grep -a "nxile-chess.*win" | cut -c1-200
shot win; same "the stake is back" 64 "$(gems)"; same "the ladder goes up one" $((V0+1)) "$(field level)"
check "the client shows the win" "result .*: won .*Your stake is back. +" "$(tail -30 $ALOG | tr '\n' ' ')"; K ESC

echo "=== loss, draw, time"
R "nxile chess level $A 9" >/dev/null; T0=$(field trophies); L=$(lines $LOG); begin "r5k1/8/8/8/8/8/1P4PP/7K w - - 0 1"; click b2; click b3
check "the boss mates: a loss" "$A: lose .*Checkmate" "$(waitfor $LOG $L ': lose' 15)"; shot lose; same "the stake is gone" 0 "$(gems)"; same "it is the boss's trophy" $((T0+1)) "$(field trophies)"; same "the ladder stays" 9 "$(field level)"; K ESC
L=$(lines $LOG); begin "7k/8/6K1/8/8/8/8/5Q2 w - - 0 1"; click f1; click f7; sleep 1
check "stalemate is a draw" "$A: draw .*stalemate" "$(since $LOG $L)"; shot draw; same "a draw gives the stake back" 64 "$(gems)"; same "no ladder step for a draw" 9 "$(field level)"; K ESC
L=$(lines $LOG); begin; R "nxile chess clock $A 9000" >/dev/null; sleep 3; shot lowtime
check "the clock runs out: a loss" "$A: lose .*Out of time" "$(waitfor $LOG $L ': lose' 15)"; same "the stake is gone" 0 "$(gems)"; K ESC
L=$(lines $LOG); begin; R "nxile chess clock $A 60000" "nxile chess move $A e2e4" >/dev/null; C1=$(field clock); sleep 0.4; C2=$(field clock)
same "the clock stands while the boss thinks" "$C1" "$C2"
check "a move adds 2 seconds" "^6[12][0-9][0-9][0-9]$" "$C1"
myturn; K ESC; K ESC; sleep 1; same "forfeit gives back half" 32 "$(gems)"; K ESC

echo "=== promotion by clicks, a drag"
L=$(lines $LOG); begin "8/P6k/8/8/8/8/8/K7 w - - 0 1"; click a7; click a8; sleep 0.3; shot promotion
same "nothing is sent before a piece is chosen" 0 "$(info | grep -o 'moves=.*' | tr -cd , | wc -c)"
click a7; sleep 0.5; check "the second choice is a rook" "moves=a7a8r" "$(info)"; myturn; shot promoted
K ESC; K ESC; sleep 1; K ESC

echo "=== server time while the boss thinks (level 9)"
tick(){ R "tick query" | grep -aoE 'P50: [0-9.]+ms|P95: [0-9.]+ms|P99: [0-9.]+ms|[Aa]verage[^:]*: [0-9.]+' | tr '\n' ' '; }
sleep 6; echo "before: $(tick)"
begin "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10"; for i in 1 2 3 4; do myturn; R "nxile chess auto $A" >/dev/null; sleep 0.2; done; echo "during: $(tick)"
since $LOG 0 | grep -ac "Can't keep up" | sed 's/^/"behind" lines in the whole run: /'
myturn; R "nxile chess move $A a3a4" >/dev/null

echo "=== kicked in mid-game"
L=$(lines $LOG); R "kick $A" >/dev/null; sleep 3
check "leaving is a forfeit" "$A: forfeit" "$(since $LOG $L)"
same "errors of ours in the server log" 0 "$(grep -aE 'nxile-chess.*(could not|has no move)|Exception.*nxile|at dev\.nxile' $LOG | wc -l)"
same "errors of ours in the client log" 0 "$(grep -aE 'at .*dev\.nxile' $ALOG | wc -l)"
R "$OW forceload remove all" >/dev/null
echo "CHESS DONE, $FAILS failed"
