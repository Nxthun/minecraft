#!/usr/bin/env bash
# Rhythm duel checks (realms loop step 5), run on altair after `NAME=NxileTestA bash ingame_check.sh up`, with the songs
# imported by rhythm_import.py into server/nxile-rhythm (never into the pack or the repo). Client A opens the Ante by a
# real right-click on Hibiki, challenges with Enter, forfeits with Esc twice; the metronome map is played with real Z
# presses at its beat times (rhythm_keys.py). Screenshots: lclient/shots/rhythm-*.png
# MAIN=0 skips to the last step; LEAVE picks it (one per run, the player is gone after it): duelkick (default), antekick, stop.
set -u
MAIN=${MAIN:-1}; LEAVE=${LEAVE:-duelkick}
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA
LOG=$S/logs/latest.log
ALOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-200)"; FAILS=$((FAILS+1)); fi; }
nocheck(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "FAIL $1 (did not want: $2) got: $(printf '%s' "$3" | grep -- "$2" | tail -1 | cut -c1-200)"; FAILS=$((FAILS+1)); else echo "PASS $1"; fi; }
K(){ CLA key "$@" --hold 0.25 >/dev/null; sleep 0.6; }
lines(){ wc -l < "$1"; }
since(){ tail -n +$(( $2 + 1 )) "$1"; }
# waitfor <file> <from line> <pattern> <seconds>: the first matching line after <from line>, or nothing
waitfor(){ local i; for i in $(seq 1 $(( $4 * 2 ))); do since "$1" "$2" | grep -a -m1 -- "$3" && return 0; sleep 0.5; done; return 1; }
OW="execute in minecraft:overworld run"
TIMES=$(seq -s, 3000 1000 20000)

CLA wait-ready --expect-load 10 >/dev/null
echo "=== arena, songs, boss"
R "$OW forceload add 392 -408 464 -352" "gamerule doMobSpawning false" "time set day" >/dev/null; sleep 6
R "$OW fill 392 199 -408 464 199 -352 minecraft:smooth_stone" "$OW fill 392 200 -408 464 206 -352 minecraft:air" >/dev/null; sleep 1
R "$OW kill @e[type=!player,x=392,y=190,z=-408,dx=72,dy=30,dz=56]" >/dev/null
R "$OW tp $A 420.5 200 -380.5 -90 0" "gamemode survival $A" "clear $A" "nxile duel level $A 0" >/dev/null; sleep 3
# trophies pile up across runs: checks compare with the count now
trophies(){ R "nxile duel info $A" | grep -o 'trophies=[0-9]*' | cut -d= -f2; }
CLA wait-ready >/dev/null 2>&1; sleep 2
# grep -c of a pattern in every saved player file and in bound mail (after save-all)
saved(){ python3 -c 'import gzip,sys,glob; print(sum(gzip.open(f).read().count(sys.argv[1].encode()) for f in glob.glob(sys.argv[2] + "/world/playerdata/*.dat") + [sys.argv[2] + "/world/data/nxile_bound_mail.dat"]))' "$1" $S; }
if [ "$MAIN" = 1 ]; then
check "songs are listed (test-metronome among them)" "test-metronome" "$(R "nxile duel songs")"
check "no song files in the pack" "^0$" "$(find $T/pack \( -iname '*.ogg' -o -iname '*.osu' -o -iname '*.osz' -o -iname '*.mp3' \) | wc -l)"
R "execute as $A at $A positioned 422.5 200 -380.5 run nxile duel spawn" >/dev/null; sleep 2
check "Hibiki stands in the arena" "count: 1" "$(R "execute if entity @e[tag=nxile_rhythm_boss]")"

rm -f $T/lclient/game/nxile-rhythm-cache/*.ogg   # so that the song has to be sent
echo "=== the Ante by a real right-click, Challenge with Enter"
L=$(lines $LOG); AL=$(lines $ALOG)
R "$OW tp $A 420.5 200 -380.5 -90 0" >/dev/null; sleep 2
CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
check "right-clicking Hibiki opens the Ante" "ante open (.*)" "$(since $ALOG $AL)"
CLA screenshot rhythm-ante.png >/dev/null
K ENTER; sleep 2
check "Challenge starts a duel (level 0, nothing staked)" "challenges .* (level 0" "$(since $LOG $L)"
waitfor $ALOG $AL "song clock started" 90 >/dev/null
check "the song is sent to the client" "sending .* bytes" "$(since $LOG $L)"
check "the client's song clock starts" "song clock started" "$(since $ALOG $AL)"
K ESC; K ESC; sleep 2
check "Esc twice forfeits" "$A: forfeit" "$(since $LOG $L)"
K ESC; sleep 1

echo "=== the metronome by real Z presses, a diamond sword at stake"
L=$(lines $LOG); AL=$(lines $ALOG)
R "item replace entity $A weapon.mainhand with minecraft:diamond_sword" >/dev/null; sleep 0.5
TR0=$(trophies)
R "nxile duel rhythm $A test-metronome stakehand" >/dev/null
check "the stake leaves A's hands" "Found 0\|No items were found" "$(R "clear $A minecraft:diamond_sword 0")"
( sleep 9; CLA screenshot rhythm-play.png >/dev/null ) &
NX_DISPLAY=79 python3 -I $T/rhythm_keys.py --lclient $T/lclient --log $ALOG --skip $AL --times $TIMES --wait 90
RES=$(waitfor $LOG $L "$A: \(win\|lose\|rejected\)" 60)
echo "  server: $(printf '%s' "$RES" | sed 's/.*\[nxile-rhythm\] //')"
echo "  client: $(since $ALOG $AL | grep -a "song over" | tail -1 | sed 's/.*\[nxile-rhythm\] //')"
# the duel can end early (boss beaten or A out of HP): server and client must agree on how many circles were judged
SJ=$(printf '%s' "$RES" | grep -o 'judged [0-9]*' | cut -d' ' -f2)
CJ=$(since $ALOG $AL | grep -a "song over" | tail -1 | grep -o 'judged [0-9]*' | cut -d' ' -f2)
check "server and client judged the same circles ($SJ / $CJ)" "^$SJ\$" "$CJ"
nocheck "some presses were hits" "acc 0.00" "$RES"
SACC=$(printf '%s' "$RES" | grep -o 'acc [0-9.]*' | cut -d' ' -f2)
CACC=$(since $ALOG $AL | grep -a "song over" | tail -1 | grep -o 'acc [0-9.]*' | cut -d' ' -f2)
check "server and client agree on the accuracy ($SACC / $CACC)" "^$SACC\$" "$CACC"
if printf '%s' "$RES" | grep -q ": win"; then
  check "a win gives the sword back" "Found 1" "$(R "clear $A minecraft:diamond_sword 0")"
  check "and raises the ladder level" "level=1" "$(R "nxile duel info $A")"
else
  check "a loss: the sword stays with Hibiki" "Found 0\|No items were found" "$(R "clear $A minecraft:diamond_sword 0")"
  check "as a trophy ($TR0 before)" "^$((TR0 + 1))$" "$(trophies)"
fi
check "the cached song isn't sent again" "^0$" "$(since $LOG $L | grep -c "sending test-metronome")"
CLA screenshot rhythm-result.png >/dev/null
K ESC; sleep 1

echo "=== a forged perfect log is rejected"
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile duel rhythm $A test-metronome" >/dev/null
waitfor $LOG $L "song started" 60 >/dev/null; sleep 1
R "nxile duel forge $A" >/dev/null; sleep 2
check "a perfect log sent at once is rejected" "rejected: hit log from the future" "$(since $LOG $L)"
K ESC; sleep 1

echo "=== review fixes (each check fails on the build before them)"
L=$(lines $LOG)
R "nxile duel rhythm $A test-metronome" >/dev/null
waitfor $LOG $L "song started" 60 >/dev/null; sleep 5
# a slider held over the next circle logs that circle first: a log out of object order is honest
R "nxile duel test hits $A 1,4000,-1,256,192" "nxile duel test hits $A 0,3000,-1,256,192" >/dev/null
check "a hit log out of object order is accepted" "hits=2 rejected=no" "$(R "nxile duel info $A")"
R "nxile duel test hits $A 0,3000,-1,256,192" >/dev/null
check "an object logged twice is rejected" "rejected=object_0_logged_twice" "$(R "nxile duel info $A")"
R "tp $A 425.5 200 -380.5" >/dev/null; sleep 2.5
check "a shielded player is put back where the duel started" "^420" "$(R "data get entity $A Pos[0]" | grep -o '[-0-9.][-0-9.]*d' | head -1)"
R "nxile duel test end $A 2" >/dev/null; sleep 1
check "a duel screen closed by something else calls the duel off" "$A: cancel" "$(since $LOG $L)"
K ESC; sleep 1

L=$(lines $LOG)
R "nxile duel rhythm $A test-metronome" "nxile duel test end $A 1" >/dev/null; sleep 2
check "a forfeit before the song starts is a cancel" "$A: cancel" "$(since $LOG $L)"
K ESC; sleep 1

L=$(lines $LOG)
R "nxile duel rhythm $A test-metronome" "nxile duel test ready $A 0" "nxile duel test ready $A 0" >/dev/null; sleep 2
check "the song is sent once however often it's asked for" "^1$" "$(since $LOG $L | grep -c "sending test-metronome")"
R "nxile duel test end $A 2" >/dev/null; sleep 1; K ESC; sleep 1

IDX=$S/nxile-rhythm/index.json; cp $IDX $IDX.bak
python3 -c 'import json,sys; p=sys.argv[1]; d=json.load(open(p)); m=[x for x in d["songs"] if x["id"]=="test-metronome"][0]; d["songs"].append(dict(m, id="test-stale", sha1="0"*40, size=1)); json.dump(d, open(p, "w"))' $IDX
R "nxile duel reload" >/dev/null
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile duel rhythm $A test-stale" >/dev/null
waitfor $ALOG $AL "song clock started\|failed" 30 >/dev/null
check "a song whose index.json entry is stale still plays" "song clock started" "$(since $ALOG $AL)"
R "nxile duel test end $A 2" >/dev/null; sleep 1; K ESC; sleep 1
mv $IDX.bak $IDX; R "nxile duel reload" >/dev/null

L=$(lines $LOG); AL=$(lines $ALOG)
R "clear $A" "nxile duel test ante $A" >/dev/null; sleep 3
SV=$(since $LOG $L | grep -a -o "test ante: value [0-9]*" | tail -1 | grep -o "[0-9]*$")
check "the Ante shows a big stake's real value ($SV)" "ante shows value $SV " "$(since $ALOG $AL)"
R "gamerule doImmediateRespawn true" "spawnpoint $A 420 200 -380" "kill $A" >/dev/null; sleep 9
R "$OW tp $A 420.5 200 -380.5 -90 0" >/dev/null; sleep 1
check "dying with the Ante open: the stake comes back by bound mail" "Found 576" "$(R "clear $A minecraft:enchanted_golden_apple 0")"
R "gamerule doImmediateRespawn false" "clear $A" >/dev/null

echo "=== forfeit gives half back"
L=$(lines $LOG)
R "item replace entity $A weapon.mainhand with minecraft:diamond 2" >/dev/null; sleep 0.5
R "nxile duel rhythm $A test-metronome stakehand" >/dev/null
waitfor $LOG $L "song started" 60 >/dev/null; sleep 1
K ESC; K ESC; sleep 2
check "forfeit is logged" "$A: forfeit" "$(since $LOG $L)"
check "one of two diamonds comes back" "Found 1" "$(R "clear $A minecraft:diamond 0")"
K ESC; sleep 1

fi

case $LEAVE in
duelkick)
echo "=== leaving mid-duel is a forfeit"
L=$(lines $LOG)
R "nxile duel rhythm $A test-metronome" >/dev/null
waitfor $LOG $L "song started" 60 >/dev/null; sleep 1
H0=$(R "data get entity $A Health" | grep -o '[0-9.]*f'); R "damage $A 4 minecraft:generic" >/dev/null; sleep 1
check "A can't be hurt during a duel" "$H0" "$(R "data get entity $A Health" | grep -o '[0-9.]*f')"
check "the duel shows in info" "duel=" "$(R "nxile duel info $A")"
R "kick $A" >/dev/null; sleep 3
check "a kicked player forfeits" "$A: forfeit" "$(since $LOG $L)"
check "no escrow left behind" "escrow=0\|No player was found" "$(R "nxile duel info $A")"
;;
hitch)
echo "=== a server hitch while the client starts the song doesn't reject an honest log"
L=$(lines $LOG); AL=$(lines $ALOG)
R "nxile duel test hitch $A test-metronome 4000" >/dev/null
NX_DISPLAY=79 python3 -I $T/rhythm_keys.py --lclient $T/lclient --log $ALOG --skip $AL --times $TIMES --wait 90
RES=$(waitfor $LOG $L "$A: \(win\|lose\|rejected\)" 60)
echo "  server: $(printf '%s' "$RES" | sed 's/.*\[nxile-rhythm\] //')"
check "the hitch duel is judged, not rejected" ": win\|: lose" "$RES"
nocheck "no hit 'from the future'" "rejected" "$RES"
;;
antekick)
echo "=== leaving with the Ante open: the stake isn't lost"
R "clear $A" "nxile duel test ante $A" >/dev/null; sleep 2
R "kick $A" >/dev/null; sleep 3
R "save-all flush" >/dev/null; sleep 3
check "the staked apples are in A's saved inventory or bound mail" "^[1-9]" "$(saved enchanted_golden_apple)"
;;
stop)
echo "=== the server stopping mid-duel calls it off"
L=$(lines $LOG)
R "clear $A" "item replace entity $A weapon.mainhand with minecraft:diamond_sword" "nxile duel rhythm $A test-metronome stakehand" >/dev/null
waitfor $LOG $L "song started" 60 >/dev/null; sleep 1
R "stop" >/dev/null
waitfor $LOG $L "All dimensions are saved" 120 >/dev/null; sleep 2
check "a server stop mid-duel is a cancel" "$A: cancel" "$(since $LOG $L)"
check "the staked sword is back in A's saved inventory" "^[1-9]" "$(saved diamond_sword)"
;;
esac

echo "=== logs"
nocheck "no rhythm errors in the server log" "ERROR.*rhythm\|Exception.*duel" "$(grep -a "nxile" $LOG)"
nocheck "no rhythm errors in the client log" "ERROR.*rhythm\|Exception.*duel" "$(grep -a "nxile" $ALOG)"
[ "$LEAVE" = stop ] || R "$OW forceload remove 392 -408 464 -352" >/dev/null
echo "rhythm FAILS: $FAILS"
