#!/usr/bin/env bash
# Every regression suite, one after the other on one server; summary lines only; everything stopped at the end.
# ONLY="travel combat" runs just those (to go on after a pause). The live server comes first (owner): before each suite it waits for
# MINFREE MB of available memory, and ~/nxile-test/PAUSE stops the run after the current suite.
# farm_tests.sh is not in the list any more: the Farm Realm was replaced by /farm in the player's Domain (domains_run.sh f2).
cd ~/nxile-test
clean(){ grep -a -v "^Traceback\|^  \|^Connection\|^socket\|^ConnectionRefused" "$1" | tr -d "\000"; }
down(){ NX_DISPLAY=80 NX_LCLIENT=~/nxile-test/lclient2 python3 lclient/client_linux.py stop >/dev/null 2>&1; bash ingame_check.sh down >/dev/null 2>&1
  for i in $(seq 1 90); do [ -f server/server.pid ] && kill -0 "$(cat server/server.pid)" 2>/dev/null || break; sleep 2; done; }   # wait until the server is really gone
# FTB Essentials keeps /back history in the world: earlier runs' deaths would make "/back before death" move A
clear_back(){ python3 - <<'PY'
import glob,re
for f in glob.glob("server/world/ftbessentials/playerdata/*.snbt"):
    s=open(f).read(); t=re.sub(r"teleport_history: \[.*?\n\t\]|teleport_history: \[[^\n]*\]","teleport_history: [ ]",s,flags=re.S)
    if t!=s: open(f,"w").write(t)
PY
}
ALL="portal gacha party travel combat rift hud awaken rules sync loot weapon spawn backup quest"
for x in ${ONLY:-}; do case " $ALL " in *" $x "*) ;; *) echo "unknown suite '$x'; there are: $ALL"; exit 2;; esac; done
want(){ case " ${ONLY:-$ALL} " in *" $1 "*) return 0;; *) return 1;; esac; }
free_mb(){ awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo; }
UP=0; FRESH=0; BAD=0
# divergent and rules tests leave a stone floor at y 199 over the spots at y 120: it makes them dark, and monsters kill the test player there (Dec 12)
clear_roofs(){ local o="execute in minecraft:overworld run" b
  for b in "392 -408 464 -352" "-464 336 -376 424"; do set -- $b
    python3 rcon.py "$o forceload add $1 $2 $3 $4" >/dev/null; sleep 8
    python3 rcon.py "$o fill $1 199 $2 $3 202 $4 air" "$o fill $1 203 $2 $3 206 $4 air" "$o forceload remove $1 $2 $3 $4" | grep -i "filled\|not loaded" | sed "s/^/(roof at $1 $2: /; s/$/)/"; done; }
start(){ down; clear_back; NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; local rc=$?; echo "(up: $(tail -1 up.log))"; [ $rc = 0 ] && { UP=1; clear_roofs; } || UP=0; return $rc; }
norun(){ echo "## $1: NOT RUN ($2)"; BAD=$((BAD+1)); }
suite(){ # name, title, script, log [, keep-these-out pattern]
  want $1 || return 0
  local need=${MINFREE:-32000} i; [ $UP = 1 ] && need=$(( need - 16000 ))   # our own server and client already count
  for i in $(seq 1 240); do
    [ -f PAUSE ] && { norun $1 PAUSE; return 0; }
    [ "$(free_mb)" -ge $need ] && break
    [ $i = 1 ] && echo "waiting for memory: $(free_mb) of $need MB"
    [ $i = 240 ] && { norun $1 "memory stayed short"; return 0; }
    sleep 15; done
  echo "## $1: $2"
  if [ $UP = 0 ] || [ $FRESH = 1 ]; then FRESH=0; start || { norun $1 "server or client did not start"; return 0; }; fi
  SKIP_DAILY=1 bash $3 > $4 2>&1; local rc=$?; clean $4 | grep -v -e "^PASS" ${5:+-e "$5"}
  local p=$(grep -c ^PASS $4) f=$(grep -c ^FAIL $4)
  echo "$1 PASS: $p  FAIL: $f  exit $rc"
  grep -q "^done: \|FAILS: [0-9]\|: [0-9]* failures$" $4 || { echo "$1 DID NOT FINISH"; BAD=$((BAD+1)); }
  [ $p -gt 0 ] || { echo "$1 CHECKED NOTHING"; BAD=$((BAD+1)); }; }
want portal && { down; rm -f server/config/nxile/banners.json server/config/nxile/shop.json server/config/nxile/rifts.json; }
suite portal "Nexus gates" portal_tests.sh portal.log
suite gacha "banners, bound prizes" gacha_tests.sh gacha.log
want gacha && FRESH=1
suite party "party/wallet" party_tests.sh party.log
suite travel "travel/ultimine/graves" travel_tests.sh travel.log
suite combat "roll, Better Combat, Iron's scroll" combat_tests.sh combat.log
suite rift "contents per rank" rift_tests.sh rift.log
suite hud "System window: XP, level-up, rift alert, rift tracker" hud_tests.sh hud.log
suite awaken "rift shop, tokens, Hunter's Blade C to B" awaken_tests.sh awaken.log
suite rules "claims gap, E-C top-up, lifetimes, fake players" rules_tests.sh rules.log
suite sync "rank reach alone/in a party, catch-up XP" sync_tests.sh sync.log
suite loot "relics and RPG gear thinned in chests, boss loot kept" loot_tests.sh loot.log
suite weapon "every melee weapon has attributes" weapon_tests.sh weapon.log
suite spawn "hostile density (night, near the vanilla cap)" spawn_tests.sh spawn.log "^INFO spot"
suite backup "hourly, 7 days; live speed-up check" backup_tests.sh backup.log
suite quest "questbook hooks, titles, Reassessment" quest_tests.sh quest.log
down; echo "all stopped; suites not run or cut off: $BAD"
