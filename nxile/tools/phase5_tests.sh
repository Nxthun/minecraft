#!/usr/bin/env bash
# Phase 5 in-game checks (evolving blade, Armory, rank locks, S-rank rift), run on altair after phase_tests.sh.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268 NX_DISPLAY=79
CL="python3 $T/lclient/client_linux.py"
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
P=${NAME:-NxileTest}
LOG=$S/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-120)"; FAILS=$((FAILS+1)); fi; }

echo "=== evolving blade"
R "gamemode survival $P" "execute as $P run hub" >/dev/null; sleep 2   # Haven: solid ground, Armory works there
R "clear $P" "effect give $P resistance 120 4 true" >/dev/null
$CL key 1 >/dev/null
R "nxile blade $P" >/dev/null
check "blade in main hand" "nxile_evolving" "$(R "data get entity $P SelectedItem")"
for i in 1 2 3; do
  R "execute at $P run summon zombie ~2 ~ ~ {Tags:[\"nxt\"],NoAI:1b}" >/dev/null
  R "damage @e[tag=nxt,limit=1] 1000 minecraft:player_attack by $P" >/dev/null
done
check "owner kills counted (3)" "3" "$(R "data get entity $P SelectedItem.components.\"minecraft:custom_data\".nxile_evolving.kills")"

echo "=== armory"
R "give $P numismatics:cog 4" >/dev/null
R "execute as $P run nxile armory" "execute as $P run nxile armory" >/dev/null
grep "armory tier" $LOG | tail -2 | sed 's/.*nxile-gacha\] //'
check "armory pulls logged (2)" "2" "$(grep -c "$P armory tier" $LOG)"
check "armory took 4 cogs" "No items" "$(R "clear $P numismatics:cog 0")"

echo "=== rank locks"
R "execute in minecraft:the_nether run tp $P 0 100 0" >/dev/null; sleep 2
check "rank E blocked from the Nether" "nxile:haven" "$(R "data get entity $P Dimension")"
for i in 1 2 3 4; do R "nxile xp $P 100000" >/dev/null; done
R "execute as $P run nxile profile" | grep -o "Rank [A-Z]  Level [0-9]*"
R "execute in minecraft:the_nether run tp $P 0 100 0" >/dev/null; sleep 3
check "rank D+ may enter the Nether" "the_nether" "$(R "data get entity $P Dimension")"
R "execute as $P run hub" >/dev/null; sleep 2

echo "=== S-rank rift"
R "execute in minecraft:overworld run tp $P -67.5 103 -299.5" >/dev/null; sleep 3
R "execute as $P at $P run nxile rift open S" >/dev/null; sleep 1
check "S rift opens" "rank S" "$(grep "nxile-rift\] opened" $LOG | tail -1)"
R "nxile rift closeall" >/dev/null
echo "done: $FAILS failed check(s)"
