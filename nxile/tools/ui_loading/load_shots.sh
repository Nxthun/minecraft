set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log; CLOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
# Loading screen check: F3+T reloads resources, which shows the Drippy overlay; shoot it every ~1.5 s, twice.
for run in 1 2; do
  CLA key ESC >/dev/null; sleep 1; CLA key ESC >/dev/null; sleep 1
  CLA key F3+T >/dev/null
  for i in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 0.7; CLA screenshot load-$run-$i.png >/dev/null; done
  sleep 20
done
grep -a -i "fancymenu.*\(error\|fail\|nxile_loading\)\|drippy.*\(error\|fail\)" $CLOG | tail -8 | cut -c1-220
echo done
