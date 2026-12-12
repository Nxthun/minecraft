#!/usr/bin/env bash
# Phone checks (realms loop step 2), run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# Drives client A with the keyboard (up arrow opens the phone), starts client B for messages, restarts the server
# once to prove messages survive it, and leaves A running and B stopped at the end. Screenshots: lclient/shots/phone-*.png
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log
ALOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-120)"; FAILS=$((FAILS+1)); fi; }
K(){ CLA key "$@" --hold 0.35 >/dev/null; sleep 0.6; }
mails(){ R "nxile phone mail" | sed -n 's/.*mail threads \([0-9]*\) messages \([0-9]*\).*/\1 \2/p'; }
unread(){ R "nxile phone mail" | sed -n 's/.*unread-online \([0-9]*\).*/\1/p'; }
nmsg(){ grep -ac "message $1 -> $2 " $LOG; }

R "execute as $A run hub" "effect give $A resistance 600 4 true" "nxile title grant $A thornbreaker" "execute as $A run nxile title off" >/dev/null; sleep 3
CLA wait-ready --expect-load 10 >/dev/null

echo "=== key and home screen"
check "phone key is registered as the up arrow" "key_key.nxile.phone:key.keyboard.up" "$(cat $T/lclient/game/options.txt)"
n0=$(grep -c "phone opened" $ALOG)
K UP
n1=$(grep -c "phone opened" $ALOG)
[ "$n1" -gt "$n0" ] && echo "PASS up arrow opens the phone" || { echo "FAIL up arrow did not open the phone"; FAILS=$((FAILS+1)); }
sleep 1; CLA screenshot phone-home.png >/dev/null

echo "=== System > Identity: wear a title from the phone"
K ENTER; K RIGHT; K DOWN
CLA screenshot phone-identity.png >/dev/null
K ENTER; sleep 1
CLA screenshot phone-identity-worn.png >/dev/null
check "Enter on a title wears it (keyboard -> packet -> /nxile title equip)" "wearing thornbreaker" "$(R "nxile title of $A")"
K ESC; K ESC; sleep 1   # app -> home -> closed (a third Esc would open the pause menu)

echo "=== banner"
R "nxile phone notify $A A rift is opening near you" >/dev/null; sleep 1
CLA screenshot phone-banner.png >/dev/null

echo "=== messages between A and B"
m0=$(mails); echo "INFO mail before: $m0"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 4G >/dev/null || echo "FAIL B launch"
CLB wait-joined >/dev/null 2>&1; CLB wait-ready >/dev/null 2>&1
R "nxile phone send $B $A hello from B" >/dev/null; sleep 1
check "a message is stored" "message $B -> $A" "$(tail -50 $LOG)"
K UP; K RIGHT; K ENTER   # home opens on the last app (System); one right is Messages; Enter opens it
CLA screenshot phone-messages.png >/dev/null
K ENTER; sleep 1   # open the thread with B (newest first)
CLA screenshot phone-thread.png >/dev/null
K ENTER; K "text:hi B, from my phone"; K ENTER; sleep 1
check "typed reply sent from the phone" "message $A -> $B (19 chars)" "$(tail -50 $LOG)"
CLA screenshot phone-sent.png >/dev/null
R "nxile phone open $B $A" >/dev/null; sleep 1
CLA screenshot phone-read.png >/dev/null
# review fix: a message arriving in the thread A has open shows up there and is read at once
R "nxile phone send $B $A live update" >/dev/null; sleep 3
check "a message into the open thread is read at once (unread 0)" "^0$" "$(unread)"
CLA screenshot phone-live.png >/dev/null
# review fix: T opens the message box without typing a "t" into it
K ESC; sleep 1; K T; K "text:x"; K ENTER; sleep 1
check "T then x sends just x (1 char)" "message $A -> $B (1 chars)" "$(tail -30 $LOG)"
K ESC; K ESC; K ESC; K ESC   # writing -> thread -> list -> home -> closed
CLB stop >/dev/null 2>&1; sleep 3
# review fix: names come only from players seen here (no Mojang lookup); made-up names are refused
mu=$(mails); R "nxile phone send $A Nobody_Here_77 hello" "nxile phone send $A NxileTestNever hello" >/dev/null; sleep 2
check "messages to never-seen names are refused (mail unchanged)" "^$mu\$" "$(mails)"
# review fix: a flood of message requests stores at most one
sleep 2; f0=$(nmsg $A $B); R "nxile phone flood $A $B 30" >/dev/null; sleep 2
check "30 requests at once store 1 message" "^1$" "$(( $(nmsg $A $B) - f0 ))"
sleep 2
R "nxile phone send $A $B are you there" >/dev/null; sleep 1
check "message to an offline player is kept" "message $A -> $B" "$(tail -20 $LOG)"
m1=$(mails); echo "INFO mail after: $m1"

echo "=== messages survive a server restart"
R "save-all flush" >/dev/null; sleep 2
bash $T/ingame_check.sh down >/dev/null 2>&1
for i in $(seq 1 90); do [ -f $S/server.pid ] && kill -0 "$(cat $S/server.pid)" 2>/dev/null || break; sleep 2; done
NAME=$A bash $T/ingame_check.sh up > $T/up-phone.log 2>&1; tail -1 $T/up-phone.log
m2=$(mails)
[ -n "$m1" ] && [ "$m1" = "$m2" ] && echo "PASS threads and messages the same after restart ($m2)" || { echo "FAIL mail before restart '$m1' after '$m2'"; FAILS=$((FAILS+1)); }
echo "=== Bank and Camera"
CLA wait-ready --expect-load 10 >/dev/null
K UP; K DOWN; K RIGHT; K ENTER; sleep 1   # home opens on System (0) after a restart: down 3, right 4 = Bank
CLA screenshot phone-bank.png >/dev/null
K ESC; K RIGHT; K ENTER; sleep 1           # back home on Bank, right = Camera
CLA screenshot phone-camera.png >/dev/null
s0=$(ls $T/lclient/game/screenshots 2>/dev/null | wc -l)
K ENTER; sleep 4                           # Take photo: the phone closes, the HUD hides for the shot
check "Take photo saves a screenshot" "^$((s0+1))\$" "$(ls $T/lclient/game/screenshots 2>/dev/null | wc -l)"
CLA screenshot phone-after-photo.png >/dev/null
check "no phone errors in the server log" "^0$" "$(grep -c "nxile-phone.*\(bad\|could not\|doesn't allow\)" $LOG)"

R "execute as $A run nxile title off" "nxile title revoke $A thornbreaker" >/dev/null   # a worn title prefixes the name in later tests
echo "phone FAILS: $FAILS"
