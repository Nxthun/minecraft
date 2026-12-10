#!/usr/bin/env bash
# portal + gacha, then farm, then party/wallet + travel, each from a fresh `up`; summary lines only; everything stopped at the end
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
down; rm -rf server/world/dimensions/nxile/farm_realm server/world/data/nxile_farm_realm.dat server/config/nxile/banners.json server/config/nxile/shop.json server/config/nxile/rifts.json
NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; echo "## portal (up: $(tail -1 up.log))"; bash portal_tests.sh > portal.log 2>&1; clean portal.log | grep -v "^PASS"; echo "portal PASS: $(grep -c ^PASS portal.log)"
echo "## gacha"; bash gacha_tests.sh > gacha.log 2>&1; clean gacha.log | grep -v "^PASS"; echo "gacha PASS: $(grep -c ^PASS gacha.log)"
grep -h "nxile-farm\] plot\|unknown item\|loaded 4 banners" server/logs/latest.log | cut -c60-200
down; rm -rf server/world/dimensions/nxile/farm_realm server/world/data/nxile_farm_realm.dat; NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; echo "## farm (up: $(tail -1 up.log))"; bash farm_tests.sh > farm.log 2>&1; clean farm.log | grep -v "^PASS"; echo "farm PASS: $(grep -c ^PASS farm.log)"
grep -h "nxile-farm\] plot" server/logs/latest.log | cut -c60-200
down; clear_back; NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; echo "## party/wallet (up: $(tail -1 up.log))"; SKIP_DAILY=1 bash party_tests.sh > party.log 2>&1; clean party.log | grep -v "^PASS"; echo "party PASS: $(grep -c ^PASS party.log)"
echo "## travel/ultimine/graves"; bash travel_tests.sh > travel.log 2>&1; clean travel.log | grep -v "^PASS"; echo "travel PASS: $(grep -c ^PASS travel.log)"
echo "## combat (roll, Better Combat, Iron's scroll)"; bash combat_tests.sh > combat.log 2>&1; clean combat.log | grep -v "^PASS"; echo "combat PASS: $(grep -c ^PASS combat.log)"
echo "## rifts (contents per rank)"; bash rift_tests.sh > rift.log 2>&1; clean rift.log | grep -v "^PASS"; echo "rift PASS: $(grep -c ^PASS rift.log)"
echo "## hud (System window: XP, level-up, rift alert, rift tracker)"; bash hud_tests.sh > hud.log 2>&1; clean hud.log | grep -v "^PASS"; echo "hud PASS: $(grep -c ^PASS hud.log)"
echo "## awakening (rift shop, tokens, Hunter's Blade C to B)"; bash awaken_tests.sh > awaken.log 2>&1; clean awaken.log | grep -v "^PASS"; echo "awaken PASS: $(grep -c ^PASS awaken.log)"
echo "## rift rules (claims gap, E-C top-up, lifetimes, fake players)"; bash rules_tests.sh > rules.log 2>&1; clean rules.log | grep -v "^PASS"; echo "rules PASS: $(grep -c ^PASS rules.log)"
echo "## party sync (rank reach alone/in a party, catch-up XP)"; bash sync_tests.sh > sync.log 2>&1; clean sync.log | grep -v "^PASS"; echo "sync PASS: $(grep -c ^PASS sync.log)"
echo "## loot weights (relics and RPG gear thinned in chests, boss loot kept)"; bash loot_tests.sh > loot.log 2>&1; clean loot.log | grep -v "^PASS"; echo "loot PASS: $(grep -c ^PASS loot.log)"
echo "## Better Combat coverage (every melee weapon has attributes)"; bash weapon_tests.sh > weapon.log 2>&1; clean weapon.log | grep -v "^PASS"; echo "weapon PASS: $(grep -c ^PASS weapon.log)"
echo "## hostile density (night, near the vanilla cap)"; bash spawn_tests.sh > spawn.log 2>&1; clean spawn.log | grep -v -e "^PASS" -e "^INFO spot"; echo "spawn PASS: $(grep -c ^PASS spawn.log)"
echo "## backups (hourly, 7 days; live speed-up check)"; bash backup_tests.sh > backup.log 2>&1; clean backup.log | grep -v "^PASS"; echo "backup PASS: $(grep -c ^PASS backup.log)"
echo "## quests (questbook hooks, titles, Reassessment)"; bash quest_tests.sh > quest.log 2>&1; clean quest.log | grep -v "^PASS"; echo "quest PASS: $(grep -c ^PASS quest.log)"
down; echo "all stopped"
