#!/usr/bin/env bash
# portal + travel only, from a fresh up (helpers copied from run_all.sh)
cd ~/nxile-test
clean(){ grep -a -v "^Traceback\|^  \|^Connection\|^socket\|^ConnectionRefused" "$1" | tr -d "\000"; }
down(){ NX_DISPLAY=80 NX_LCLIENT=~/nxile-test/lclient2 python3 lclient/client_linux.py stop >/dev/null 2>&1; bash ingame_check.sh down >/dev/null 2>&1
  for i in $(seq 1 90); do [ -f server/server.pid ] && kill -0 "$(cat server/server.pid)" 2>/dev/null || break; sleep 2; done; }
eval "$(sed -n "/^clear_back()/,/^}/p" run_all.sh)"
down; clear_back; rm -f server/config/nxile/shop.json
NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; echo "## portal (up: $(tail -1 up.log)) load $(cut -d" " -f1-3 /proc/loadavg)"; bash portal_tests.sh > portal.log 2>&1; clean portal.log | grep -a "^FAIL"; echo "portal PASS: $(grep -c ^PASS portal.log)"
echo "## travel load $(cut -d" " -f1-3 /proc/loadavg)"; bash travel_tests.sh > travel.log 2>&1; clean travel.log | grep -a "^FAIL"; echo "travel PASS: $(grep -c ^PASS travel.log) load $(cut -d" " -f1-3 /proc/loadavg)"
down; echo "all stopped"
