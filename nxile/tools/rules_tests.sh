set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log; CLOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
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
# Rift tokens and awakening check (Phase 16, design/awakening-v1.md): the rift shop sells materials for tokens and
# refuses without enough; a C-rank Hunter's Blade one kill short becomes ready on a real kill, refuses to awaken
# without 3 Rift Embers and awakens to B (netherite) with them. Rift clears paying tokens and boss chests holding the
# materials are checked in rift_tests.sh. Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
X=-420; Z=380; Y=120; O="execute in minecraft:overworld run"
# Rift rules check (Phase 17, locked FIX list): natural rifts stay 64+ blocks from OPAC claims; a minimum of E-C rifts
# is topped up automatically and low ranks stay open longer; rift mobs and bosses take no damage from fake players.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up` (which turns natural rifts off with /nxile rift auto off).
O="execute in minecraft:overworld run"; PY=200
P1X=-420; P1Z=380        # rank E ring (about 580 blocks from spawn)
P2X=4100; P2Z=380        # rank B ring (3500-5000)
WASOP=$(R "op $A" | grep -c "already")
CLAIMED=0; CUR=""; U0=""
restore(){ R "nxile rift auto off" "nxile rift closeall" "kill @e[tag=rrt]" >/dev/null
  [ "$CLAIMED" = 1 ] && R "$O tp $A $(h $P1X) $((PY+1)) $(h $P1Z)" "nxile rift testclaim $A false" >/dev/null
  [ -n "$CUR" ] && plat $CUR air
  [ "$U0" = 0 ] && R "nxile ultimine lock $A" >/dev/null   # Ultimine was locked before the rift section
  [ "$WASOP" = 1 ] || R "deop $A" >/dev/null; }
trap restore EXIT
# a stone floor at y 200, 226 x 226 around (x, z): every natural spot (48-112 blocks out) lands on it. Four fills
# (the fill limit is 32768 blocks), retried while the chunks are still loading around the player.
plat(){ local x=$1 z=$2 b=$3 i out
  for q in "-113 -113 -1 -1" "0 -113 112 -1" "-113 0 -1 112" "0 0 112 112"; do set -- $q
    for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
      out=$(R "$O fill $((x+$1)) $PY $((z+$2)) $((x+$3)) $PY $((z+$4)) minecraft:$b")
      echo "$out" | grep -qi "not loaded" || break; sleep 5; done; done; }
goto(){ [ -n "$CUR" ] && plat $CUR air; CUR="$1 $2"; R "$O tp $A $(h $1) $((PY+1)) $(h $2) 0 10" "effect give $A minecraft:resistance 600 4 true" "effect give $A minecraft:slow_falling 600 0 true" >/dev/null
  sleep 15; plat $1 $2 stone; sleep 2; }
opened(){ tail -n +$(( $1 + 1 )) $LOG | grep -a "nxile-rift\] opened #"; }
lines(){ wc -l < $LOG; }

R "nxile rift auto off" "nxile rift closeall" "gamemode survival $A" >/dev/null
CLA wait-ready --settle 3 >/dev/null

echo "== claims: no natural rift within 64 blocks of a claim"
goto $P1X $P1Z
# goto builds the platform after the player has already dropped (seen Dec 9: A at y 120, one chunk south, so the
# claim landed on another chunk). Stand on the platform first, and clear claims an earlier run left in the 3 x 3
# chunks around it (the testclaim command claims the chunk under the player).
for ox in -16 0 16; do for oz in -16 0 16; do
  R "$O tp $A $(h $((P1X+ox))) $((PY+1)) $(h $((P1Z+oz)))" "nxile rift testclaim $A false" >/dev/null; done; done
R "$O tp $A $(h $P1X) $((PY+1)) $(h $P1Z)" >/dev/null; sleep 2
CLAIMED=1; check "the chunk under the player is claimed (OPAC API)" "ok" "$(R "nxile rift testclaim $A true")"
CX=$(( P1X >> 4 )); CZ=$(( P1Z >> 4 ))
L0=$(lines); near=""; n=0
for i in 1 2 3 4 5 6 7 8 9 10; do
  R "nxile rift closeall" >/dev/null; L1=$(lines)
  R "nxile rift natural" >/dev/null; sleep 1
  pos=$(opened $L1 | tail -1 | sed -n 's/.* at \(-\?[0-9]*\), -\?[0-9]*, \(-\?[0-9]*\) .*(open.*/\1 \2/p')
  [ -z "$pos" ] && continue
  n=$((n+1)); set -- $pos; dx=$(( ($1 >> 4) - CX )); dz=$(( ($2 >> 4) - CZ ))
  [ ${dx#-} -le 4 ] && [ ${dz#-} -le 4 ] && near="$near ($1,$2)"
done
echo "INFO $n natural rifts opened around the claim"
check "natural rifts opened at all (>= 5 of 10)" "ok" "$([ $n -ge 5 ] && echo ok || echo "only $n")"
eq "no rift within 4 chunks of the claimed chunk" "" "$(echo $near)"
check "spots near the claim were skipped" "within 64 blocks of a claim" "$(tail -n +$((L0+1)) $LOG | grep -a 'skipped a spot' | tail -1)"
R "nxile rift closeall" "nxile rift testclaim $A false" >/dev/null; CLAIMED=0

echo "== lifetimes and the E-C cap"
L1=$(lines); R "nxile rift natural" >/dev/null; sleep 1
check "E rift near spawn stays 120 min" "rank E at .*(open 120 min)" "$(opened $L1 | tail -1)"
R "nxile rift closeall" >/dev/null
goto $P2X $P2Z
L1=$(lines); R "nxile rift natural" >/dev/null; sleep 1
check "B ring: a normal natural rift is rank B, 60 min" "rank B at .*(open 60 min)" "$(opened $L1 | tail -1)"
R "nxile rift closeall" >/dev/null
L1=$(lines); R "nxile rift natural low" >/dev/null; sleep 1
check "B ring: a top-up rift is capped at C, 90 min" "rank C at .*(open 90 min)" "$(opened $L1 | tail -1)"
R "nxile rift closeall" >/dev/null

echo "== automatic top-up keeps 2 E-C rifts open"
L1=$(lines); R "nxile rift auto on" >/dev/null
for i in $(seq 1 56); do [ "$(opened $L1 | grep -c 'rank [EDC] at')" -ge 2 ] && break; sleep 5; done
eq "two E-C rifts opened by themselves (within 2 top-up rounds)" 2 "$(opened $L1 | grep -c 'rank [EDC] at')"
sleep 125
eq "no third one while two are open" 2 "$(opened $L1 | wc -l)"
R "nxile rift auto off" "nxile rift closeall" >/dev/null

echo "== fake players can't hurt rift mobs or bosses"
R "$O summon minecraft:husk $(h $P2X) $((PY+1)) $((P2Z+4)) {NoAI:1b,PersistenceRequired:1b,Tags:[\"rrt\",\"nxile_rift_mob\",\"rrt_mob\"]}" \
  "$O summon minecraft:husk $(h $((P2X+3))) $((PY+1)) $((P2Z+4)) {NoAI:1b,PersistenceRequired:1b,Tags:[\"rrt\",\"rrt_plain\"]}" \
  "$O summon minecraft:wither $(h $((P2X-6))) $((PY+1)) $((P2Z+8)) {NoAI:1b,Invul:0,PersistenceRequired:1b,Tags:[\"rrt\",\"rrt_boss\"]}" >/dev/null
sleep 1
hp(){ R "data get entity @e[tag=$1,limit=1] Health" | sed -n 's/.*: \([0-9.]*\)f.*/\1/p'; }
lt(){ awk "BEGIN{print ($1 + 0 < $2 + 0) ? \"lower\" : \"same\"}"; }   # lower when $1 < $2
M0=$(hp rrt_mob); B0=$(hp rrt_boss); Z0=$(hp rrt_plain); echo "INFO health before: mob $M0 boss $B0 plain $Z0"
check "the fake player hurt only the plain husk" "hurt 1 target" "$(R "nxile rift fakehit @e[tag=rrt]")"; sleep 1
eq "plain husk: a fake player does hurt it (control)" lower "$(lt "$(hp rrt_plain)" "$Z0")"
eq "rift mob: no damage from a fake player" same "$(lt "$(hp rrt_mob)" "$M0")"
eq "wither (c:bosses): no damage from a fake player" same "$(lt "$(hp rrt_boss)" "$B0")"
R "damage @e[tag=rrt_mob,limit=1] 6 minecraft:player_attack by $A" >/dev/null; sleep 1
eq "rift mob: a real player still hurts it" lower "$(lt "$(hp rrt_mob)" "$M0")"
R "kill @e[tag=rrt]" >/dev/null
echo "== no Ultimine inside rifts (line 53)"
# A (Ultimine unlocked) enters an E rift: Ultimine is off there; it works again outside (travel_tests.sh checks it in use).
U0=$(R "nxile ultimine status $A" | grep -c " unlocked$")
R "nxile ultimine unlock $A" "gamemode survival $A" >/dev/null
for i in $(seq 1 15); do R "nxile rift closeall" >/dev/null; R "nxile rift list" | grep -q "#[0-9]" || break; sleep 2; done
R "$O tp $A -67.5 103 -299.5 0 0" >/dev/null; sleep 2
L=$(lines); R "execute as $A at $A run nxile rift open E" >/dev/null; sleep 1
OUT=$(tail -n +$((L + 1)) $LOG | grep -a "nxile-rift\] opened" | tail -1)
read RX RY RZ <<< "$(echo "$OUT" | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
R "$O fill $((RX-2)) $RY $((RZ-3)) $((RX+2)) $((RY+2)) $((RZ-1)) air" "$O tp $A $(h $RX) $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
sleep 2; CLA wait-ready >/dev/null
DHM=$(mark)   # client log mark: Distant Horizons in the rift (Phase 23)
for i in 1 2 3 4 5; do DIM $A | grep -q rifts && break; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3; done
D=$(DIM $A | grep -v '^>' | grep . | tail -1 | tr -d '"'); check "A is inside the rift" "^nxile:rifts$" "$D"
# players are in adventure mode in rifts (the first barrier); the Ultimine gate is checked on its own: the same
# allowed() test the Ultimine hook and the key release use, read through /nxile ultimine status. (A click test in the
# rift room was tried four times on Dec 9: wave mobs walk into the line of sight and take the click.)
check "rift players are in adventure mode" ": 2$" "$(R "data get entity $A playerGameType" | grep .)"
check "inside a rift Ultimine is off for an unlocked player" "unlocked, off here (rift)" "$(R "nxile ultimine status $A" | grep -v "^>" | grep .)"
R "gamemode survival $A" >/dev/null
check "still off in survival inside the rift" "unlocked, off here (rift)" "$(R "nxile ultimine status $A" | grep -v "^>" | grep .)"
R "item replace entity $A weapon.mainhand with minecraft:air" "execute as $A run nxile rift leave" >/dev/null; sleep 2
sleep 3
# Distant Horizons threw "lightMap is null" on every rift entry and then stayed off (Dec 9); now it is switched off
# for the rift level and handed back after
DHL=$(tail -n +$((DHM + 1)) $CLOG)
check "Distant Horizons is switched off in the rift" "nxile-dh\] off in nxile:rifts: rendering now false" "$DHL"
eq "no Distant Horizons render error in the rift" 0 "$(printf '%s' "$DHL" | grep -a -c 'lightMap" is null')"
# handed back: the setting after the rift is the one the player had before it (logged as the overworld loaded)
DV0=$(head -n $DHM $CLOG | grep -a "nxile-dh\] back on after" | tail -1 | sed -n 's/.*rendering now \([a-z]*\).*/\1/p')
DV1=$(printf '%s\n' "$DHL" | grep -a "nxile-dh\] back on after minecraft:overworld" | tail -1 | sed -n 's/.*rendering now \([a-z]*\).*/\1/p')
check "Distant Horizons setting known before the rift" "^\(true\|false\)$" "$DV0"
eq "Distant Horizons is handed back after the rift (as before: $DV0)" "$DV0" "$DV1"
check "back outside, Ultimine is on again" " unlocked$" "$(R "nxile ultimine status $A" | grep -v "^>" | grep .)"
echo "RULES: $FAILS failures"
