#!/usr/bin/env bash
# Rerun after the step 1 review fixes + the phone (step 2): travel (combat-tag list changed), combat, rifts and awakening
# (flaky or stale in the last run), then the phone checks. Run niced: nice -n 19 ionice -c3 bash run_step2.sh
cd ~/nxile-test
clean(){ grep -a -v "^Traceback\|^  \|^Connection\|^socket\|^ConnectionRefused" "$1" | tr -d "\000"; }
down(){ NX_DISPLAY=80 NX_LCLIENT=~/nxile-test/lclient2 python3 lclient/client_linux.py stop >/dev/null 2>&1; bash ingame_check.sh down >/dev/null 2>&1
  for i in $(seq 1 90); do [ -f server/server.pid ] && kill -0 "$(cat server/server.pid)" 2>/dev/null || break; sleep 2; done; }
clear_back(){ python3 - <<'PY'
import glob,re
for f in glob.glob("server/world/ftbessentials/playerdata/*.snbt"):
    s=open(f).read(); t=re.sub(r"teleport_history: \[.*?\n\t\]|teleport_history: \[[^\n]*\]","teleport_history: [ ]",s,flags=re.S)
    if t!=s: open(f,"w").write(t)
PY
}
down; clear_back; NAME=NxileTestA bash ingame_check.sh up > up.log 2>&1; echo "## up: $(tail -1 up.log)"
for t in ${STEPS:-phone travel combat rift awaken sync}; do
  echo "## $t"; bash ${t}_tests.sh > $t.log 2>&1; clean $t.log | grep -a -e "^FAIL" -e "FAILS" -e "failed"; echo "$t PASS: $(grep -ac ^PASS $t.log)"
done
down; echo "all stopped"
