#!/usr/bin/env bash
# Pet command checks (realms loop step 4), run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
# Client A uses the wheel with real keys and a mouse click; the rest is ordered with /nxile pet order (same server path
# as the wheel's packet). A stone arena at y=199 in the overworld keeps terrain out of it. Screenshot: lclient/shots/pet-*.png
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA
LOG=$S/logs/latest.log
ALOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); state; fi; }
# on a failure: what is in the arena (counts per tag, other mobs) and every pet's state
state(){ local c="" t; for t in nxpet nxpet2 nxhorse nxfoe; do c="$c $t=$(R "execute in minecraft:overworld if entity @e[tag=$t]" | grep -o 'count: [0-9]*' | cut -d' ' -f2)"; done
  echo "  STATE$c others=$(R "execute in minecraft:overworld if entity @e[type=!player,tag=!nxpet,tag=!nxpet2,tag=!nxhorse,tag=!nxfoe,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" | grep -o 'count: [0-9]*' | cut -d' ' -f2) A=$(apos)"
  echo "  STATE $(R "nxile pet info $A" | grep pets | cut -c1-400)"; }
nocheck(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "FAIL $1 (did not want: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); else echo "PASS $1"; fi; }
K(){ CLA key "$@" --hold 0.25 >/dev/null; sleep 0.6; }
since(){ tail -n +$(( $1 + 1 )) $LOG; }
lines(){ wc -l < $LOG; }
OW="execute in minecraft:overworld run"
info(){ R "nxile pet info $A"; }
# one pet's field from /nxile pet info, by entity type (first match)
field(){ info | grep -o "\[$1 [^]]*\]" | head -1 | grep -o "$2=[^ ]*" | cut -d= -f2; }
# rcon.py echoes each command ("> ..."): read only the answer line, or the selector's brackets get parsed
pos(){ R "data get entity @e[tag=$1,limit=1] Pos" | grep "entity data" | grep -o '\[[-0-9].*\]' | tr -d '[]d' | tr ',' ' '; }
dist(){ awk -v a="$1" -v b="$2" 'BEGIN{if(a==""||b==""){print 999;exit};split(a,p," ");split(b,q," ");print int(sqrt((p[1]-q[1])^2+(p[3]-q[3])^2)+0.5)}'; }
apos(){ R "data get entity $A Pos" | grep "entity data" | grep -o '\[[-0-9].*\]' | tr -d '[]d' | tr ',' ' '; }
hp(){ R "data get entity @e[tag=$1,limit=1] Health" | grep "entity data" | grep -o '[0-9.]*f' | tr -d f; }

CLA wait-ready --expect-load 10 >/dev/null   # a teleport while the client still loads is undone ("moved too quickly")
echo "=== arena"
# forceload first and wait: a fill on chunks that are not loaded yet does nothing
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" >/dev/null; sleep 1
check "the arena floor is there" "passed" "$(R "execute in minecraft:overworld if block 420 199 -380 minecraft:smooth_stone")"
R "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null
R "$OW tp $A 420.5 200 -380.5 -90 30" "effect give $A resistance 900 4 true" "gamemode survival $A" >/dev/null; sleep 3
CLA wait-ready >/dev/null 2>&1; sleep 2
[ "$(dist "$(apos)" "420.5 200 -380.5")" -le 2 ] || { R "$OW tp $A 420.5 200 -380.5 -90 30" >/dev/null; sleep 4; }
check "A is in the arena" "^[012]$" "$(dist "$(apos)" "420.5 200 -380.5")"
U=$(R "data get entity $A UUID" | grep -o '\[I;[^]]*\]')
check "A's UUID read" "I;" "$U"

echo "=== the wheel (real keys)"
check "pet key is registered as Y" "key_key.nxile.pets:key.keyboard.y" "$(cat $T/lclient/game/options.txt)"
R "$OW summon minecraft:wolf 422.5 200 -378.5 {Owner:$U,Tags:[\"nxpet\"],PersistenceRequired:1b}" >/dev/null; sleep 2
n0=$(grep -c "wheel opened" $ALOG)
K y; sleep 0.5   # lower case: "Y" would be Shift+Y
check "Y opens the wheel with the wolf in it" "wheel opened (1 pets)" "$(grep 'wheel opened' $ALOG | tail -1)"
[ "$(grep -c "wheel opened" $ALOG)" -gt "$n0" ] || { echo "FAIL the wheel did not open"; FAILS=$((FAILS+1)); }
CLA screenshot pet-wheel.png >/dev/null
L=$(lines); K 2; sleep 1
check "key 2 orders Stay" "$A: Stay -> 1 pet" "$(since $L)"
check "the wolf is on Stay" "stay" "$(field wolf mode)"
check "the order is saved with the wolf" "nxile:pet_orders" "$(R "data get entity @e[tag=nxpet,limit=1]")"
# mouse: the wheel's top-left slice (Follow) at GUI scale 3 on 1280x720
L=$(lines); K y; sleep 0.5; CLA click 0.352 0.379 >/dev/null; sleep 1
check "a mouse click on Follow orders Follow" "$A: Follow -> 1 pet" "$(since $L)"

echo "=== stay holds, follow comes, wander keeps to its area"
R "nxile pet order $A stay" >/dev/null; sleep 1
W0=$(pos nxpet)
R "$OW tp $A 450.5 200 -380.5" >/dev/null; sleep 8
check "a staying wolf doesn't follow (moved $(dist "$W0" "$(pos nxpet)"))" "^[01]$" "$(dist "$W0" "$(pos nxpet)")"
R "nxile pet order $A follow @e[tag=nxpet]" >/dev/null; sleep 10
D=$(dist "$(pos nxpet)" "$(apos)")
check "Follow brings it to A (now $D away; vanilla wolves stop within 10)" "^\([0-9]\|10\)$" "$D"
R "$OW tp $A 420.5 200 -380.5" >/dev/null; sleep 6
R "nxile pet order $A wander" >/dev/null; sleep 1
W0=$(pos nxpet)
R "$OW tp $A 450.5 200 -380.5" >/dev/null; sleep 14
DA=$(dist "$(pos nxpet)" "$(apos)"); DW=$(dist "$(pos nxpet)" "$W0")
check "a wandering wolf doesn't follow A ($DA away)" "^\(1[6-9]\|[2-9][0-9]\)$" "$DA"
check "and stays within 13 of where it was told ($DW)" "^\([0-9]\|1[0-3]\)$" "$DW"

echo "=== stances (a still husk next to A)"
R "$OW tp $A 420.5 200 -380.5" "nxile pet order $A follow @e[tag=nxpet]" >/dev/null; sleep 6
foe(){ R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "$OW summon minecraft:husk 425.5 200 -383.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"nxfoe\"]}" >/dev/null; sleep 1; }
foe; R "nxile pet order $A defend" >/dev/null; sleep 3
check "Defend: a husk that does nothing is left alone" "none" "$(field wolf target)"
R "damage $A 1 minecraft:mob_attack by @e[tag=nxfoe,limit=1]" >/dev/null; sleep 1
check "Defend: the husk that hit A becomes the target" "husk" "$(field wolf target)"
foe; HP0=$(hp nxfoe); R "nxile pet order $A passive" >/dev/null; sleep 1
R "damage $A 1 minecraft:mob_attack by @e[tag=nxfoe,limit=1]" >/dev/null; sleep 2
check "Passive: the wolf ignores the husk that hit A" "none" "$(field wolf target)"
check "and the husk is unhurt ($HP0)" "^$HP0$" "$(hp nxfoe)"
# the wolf trails A by up to 10 blocks: put it within the 12-block Aggressive range first, then give it up to 5 s
R "$OW tp @e[tag=nxpet] 422.5 200 -381.5" >/dev/null; foe; R "nxile pet order $A aggressive" >/dev/null
for i in 1 2 3 4 5 6 7 8 9 10; do AG=$(field wolf target); [ "$AG" = husk ] && break; sleep 0.5; done
check "Aggressive: the wolf goes for a husk that did nothing" "husk" "$AG"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "nxile pet order $A defend" >/dev/null

echo "=== a mount (horse): follow and stay"
R "$OW summon minecraft:horse 424.5 200 -376.5 {Tame:1b,Owner:$U,Tags:[\"nxhorse\"],PersistenceRequired:1b}" >/dev/null; sleep 2
R "nxile pet order $A stay @e[tag=nxpet]" >/dev/null   # the wolf stays out of it
R "$OW tp $A 440.5 200 -380.5" >/dev/null; sleep 2
H0=$(pos nxhorse)
R "nxile pet order $A follow @e[tag=nxhorse]" >/dev/null; sleep 14
D=$(dist "$(pos nxhorse)" "$(apos)")
check "the horse follows A ($D away, started $(dist "$H0" "$(apos)"))" "^[0-6]$" "$D"
R "nxile pet order $A stay @e[tag=nxhorse]" >/dev/null; sleep 1
H0=$(pos nxhorse)
R "$OW tp $A 410.5 200 -380.5" >/dev/null; sleep 12
check "a staying horse holds still (moved $(dist "$H0" "$(pos nxhorse)"))" "^[01]$" "$(dist "$H0" "$(pos nxhorse)")"

echo "=== review fixes (each failed on the build before the fix)"
R "$OW tp $A 420.5 200 -380.5" "nxile pet order $A follow" >/dev/null; sleep 5
# 3: Stay on a tameable keeps it sitting (our hold goal used to cancel vanilla's sit pose)
R "nxile pet order $A stay @e[tag=nxpet]" >/dev/null; sleep 2
check "a staying wolf sits" "sit" "$(field wolf pose)"
# 1: targets were only picked on ticks that never came for odd entity ids: two wolves, both must go for the husk
R "$OW summon minecraft:wolf 421.5 200 -378.5 {Owner:$U,Tags:[\"nxpet2\"],PersistenceRequired:1b}" "nxile pet order $A follow @e[tag=nxpet]" >/dev/null; sleep 2
R "nxile pet order $A follow @e[tag=nxpet2]" >/dev/null; sleep 2
foe; R "nxile pet order $A aggressive @e[tag=nxpet]" "nxile pet order $A aggressive @e[tag=nxpet2]" >/dev/null
# the niced test server lags: give both up to 5 s (before the fix the odd-id wolf never picked one)
for i in 1 2 3 4 5 6 7 8 9 10; do N2=$(info | grep -o '\[wolf [^]]*target=husk' | wc -l); [ "$N2" = 2 ] && break; sleep 0.5; done
check "Aggressive works for both wolves (odd and even ids)" "^2$" "$N2"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "$OW kill @e[tag=nxpet2]" "nxile pet order $A defend @e[tag=nxpet]" >/dev/null; sleep 1
# 7: Aggressive leaves creepers alone (as vanilla wolves do)
R "nxile pet order $A aggressive @e[tag=nxpet]" "$OW summon minecraft:creeper 425.5 200 -383.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"nxfoe\"]}" >/dev/null; sleep 2
check "Aggressive skips a creeper" "none" "$(field wolf target)"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" >/dev/null
echo "=== second review fixes (each failed on the build before the fix)"
# r5: Aggressive left neutral mobs alone only if they weren't Enemy: a calm zombified piglin set off a horde
R "nxile pet order $A aggressive @e[tag=nxpet]" "$OW summon minecraft:zombified_piglin 425.5 200 -383.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"nxfoe\"]}" >/dev/null; sleep 3
check "Aggressive leaves a calm zombified piglin alone" "none" "$(field wolf target)"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" >/dev/null
# r7: a staying pet on Aggressive took targets it could never reach
foe; R "nxile pet order $A stay @e[tag=nxpet]" >/dev/null; sleep 3
check "a staying wolf on Aggressive takes no target" "none" "$(field wolf target)"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "nxile pet order $A follow @e[tag=nxpet]" >/dev/null
# r6: an owned llama (no attack damage) still targeted (and spat at) what hurt it
R "$OW summon minecraft:llama 418.5 200 -384.5 {Owner:$U,Tame:1b,Tags:[\"nxllama\"],PersistenceRequired:1b}" >/dev/null; sleep 1
foe; R "damage @e[tag=nxllama,limit=1] 1 minecraft:mob_attack by @e[tag=nxfoe,limit=1]" >/dev/null; sleep 2
check "an owned llama takes no target" "none" "$(field llama target)"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "$OW kill @e[tag=nxllama]" >/dev/null
R "nxile pet order $A defend @e[tag=nxpet]" >/dev/null
# 2: a mount (no attack) took the owner's victim as a target and never followed again
R "$OW summon minecraft:cow 422.5 200 -384.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"nxfoe\"]}" "nxile pet order $A follow @e[tag=nxhorse]" >/dev/null; sleep 1
R "damage @e[tag=nxfoe,limit=1] 1 minecraft:player_attack by $A" >/dev/null; sleep 1
check "the horse doesn't take a target" "none" "$(field horse target)"
R "$OW tp $A 436.5 200 -380.5" >/dev/null; sleep 12
D=$(dist "$(pos nxhorse)" "$(apos)")
check "and still follows after A hit something ($D away)" "^[0-6]$" "$D"
R "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" >/dev/null
# 4: a staying horse pushed into water used to sink (the hold goal held JUMP); now it floats
R "$OW fill 438 195 -400 444 195 -394 minecraft:stone" "$OW fill 439 196 -399 443 199 -395 minecraft:water" >/dev/null
R "$OW tp @e[tag=nxhorse] 441.5 199 -396.5" "nxile pet order $A stay @e[tag=nxhorse]" >/dev/null; sleep 8
HY=$(pos nxhorse | awk '{print int($2)}')
check "a staying horse in deep water floats (y=$HY)" "^\(198\|199\|200\)$" "$HY"
R "$OW fill 439 196 -399 443 199 -395 minecraft:air" "$OW fill 439 199 -399 443 199 -395 minecraft:smooth_stone" >/dev/null
# 5: a wandering pet carried to another dimension jumped to its anchor's coordinates there
R "$OW tp $A 420.5 200 -380.5" "nxile pet order $A wander @e[tag=nxpet]" "execute in minecraft:the_nether run forceload add 300 -300" >/dev/null; sleep 4
R "execute in minecraft:the_nether run fill 296 99 -304 304 99 -296 minecraft:netherrack" "execute in minecraft:the_nether run fill 296 100 -304 304 103 -296 minecraft:air" >/dev/null
R "execute in minecraft:the_nether run tp @e[tag=nxpet] 300.5 100 -300.5" >/dev/null; sleep 6
NX=$(pos nxpet | awk '{print int($1)}')
check "a wandering wolf in the Nether stays there (x=$NX, not jumping to 420)" "^\(29[0-9]\|30[0-9]\|31[0-9]\)$" "$NX"
R "$OW tp @e[tag=nxpet] 421.5 200 -379.5" >/dev/null; sleep 4   # back to the overworld (a new entity)
R "execute in minecraft:the_nether run forceload remove 300 -300" "nxile pet order $A follow @e[tag=nxpet]" >/dev/null; sleep 2
check "the wolf is back next to A" "wolf mode=follow" "$(info)"
# 9: orders are rate-limited (8 a second)
L=$(lines)
flood=(); for i in $(seq 1 20); do flood+=("nxile pet order $A defend @e[tag=nxpet]"); done
R "${flood[@]}" >/dev/null; sleep 1
n=$(since $L | grep -c "$A: Defend")
check "20 orders at once: at most 8 go through ($n)" "^[1-8]$" "$n"

echo "=== someone else's pet"
R "$OW summon minecraft:wolf 412.5 200 -380.5 {Owner:[I;1,2,3,4],Tags:[\"nxother\"],PersistenceRequired:1b}" >/dev/null; sleep 1
L=$(lines)
R "nxile pet order $A stay @e[tag=nxother]" >/dev/null; sleep 1
nocheck "ordering another player's wolf does nothing" "$A: Stay" "$(since $L)"
nocheck "and it gets no orders" "pet_orders" "$(R "data get entity @e[tag=nxother,limit=1]")"
check "no pet errors in the server log" "^0$" "$(grep -c "nxile-pet.*\(ERROR\|Exception\)\|Exception.*dev.nxile.pet" $LOG)"

R "$OW kill @e[tag=nxpet]" "$OW kill @e[tag=nxpet2]" "$OW kill @e[tag=nxhorse]" "$OW kill @e[tag=nxother]" "$OW tp @e[tag=nxfoe] 420.5 -150 -380.5" "$OW kill @e[type=born_in_chaos_v1:maggot]" "gamerule doMobSpawning true" \
  "$OW forceload remove 392 -408 464 -352" "execute as $A run hub" >/dev/null
echo "pet FAILS: $FAILS"
