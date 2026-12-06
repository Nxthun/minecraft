#!/usr/bin/env bash
# In-game checks for phases 1-4, run on altair after `ingame_check.sh up` (player NxileTest joined).
# Prints a short summary per check; screenshots go to ~/nxile-test/lclient/shots/.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268 NX_DISPLAY=79
CL="python3 $T/lclient/client_linux.py"
R(){ python3 $T/rcon.py "$@"; }
P=${NAME:-NxileTest}
sec(){ echo; echo "=== $*"; }
FAILS=0
# check <label> <expected substring> <command output>
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2)"; FAILS=$((FAILS+1)); fi; }
LOG=$S/logs/latest.log

sec "server log"
grep -m1 "Nxile loaded" $LOG | cut -c1-140
grep "Nxile stat cap" $LOG | sed 's/.*Nxile stat cap/cap/' | cut -c1-120
grep -i "mixin" $LOG | grep -i "nxile" | grep -i "error\|fail\|warn" | head -5 | cut -c1-200
grep -i "puffish" $LOG | grep -i "warn\|error" | head -8 | cut -c1-220
grep -i "ftbquests\|ftb quests" $LOG | grep -i "error\|fail" | head -5 | cut -c1-220
grep "nxile-haven" $LOG | cut -c1-200
grep -c "\[nxile-coins\]" $LOG | sed 's/^/coin log lines: /'

sec "haven"
R "nxile haven status"
R "data get entity $P Dimension" "data get entity $P Pos"
sleep 3; $CL screenshot haven.png >/dev/null

sec "hunter xp + level up (P2)"
R "nxile xp $P 3000"
sleep 0.5; $CL screenshot levelup.png >/dev/null
R "execute as $P run nxile profile"
R "nxile xp $P 600 noncombat" "nxile xp $P 600 noncombat"
check "skill points = levels-1" "has 5 points" "$(R "puffish_skills points get $P puffish_skills:hunter")"
R "nxile xp $P 700" >/dev/null   # 727/1426 -> exactly level 7
check "level-up adds 1 point, no regrant" "has 6 points" "$(R "puffish_skills points get $P puffish_skills:hunter")"
R "nxile xp $P 5 noncombat" "execute as $P run nxile profile"

sec "daily claim + treasury (P2)"
R "execute as $P run nxile daily" "execute as $P run nxile daily"
R "nxile treasury"
check "daily pays once (1 cog carried)" "Found 1 matching" "$(R "clear $P numismatics:cog 0")"
R "clear $P numismatics:sun 0" "clear $P numismatics:crown 0" "clear $P numismatics:cog 0" "clear $P numismatics:sprocket 0" "clear $P numismatics:bevel 0" "clear $P numismatics:spur 0"

sec "wardrobe (P4)"
R "give $P numismatics:cog 12"
for i in 1 2 3 4 5 6 7 8 9 10; do R "execute as $P run nxile wardrobe" >/dev/null; done
grep "nxile-gacha" $LOG | tail -10 | sed 's/.*nxile-gacha\] //'
R "nxile treasury"

sec "stable + mount (P4)"
R "execute as $P run nxile mount choose ground"
R "execute as $P run nxile mount choose climber"
sleep 1; $CL screenshot mount.png >/dev/null

sec "farm realm (P4)"
R "execute as $P run nxile farm"
sleep 4; R "data get entity $P Dimension"; $CL screenshot farm.png >/dev/null
R "execute as $P run hub"
sleep 2; R "data get entity $P Dimension"

sec "wilds -> overworld (P4)"
R "execute as $P run nxile wilds random"
for i in $(seq 1 200); do sleep 1; R "data get entity $P Dimension" | grep -q overworld && break; done
echo "rtp wait ${i}s"; check "wilds RTP lands in overworld" "overworld" "$(R "data get entity $P Dimension")"; R "data get entity $P Pos"
grep "Can't keep up" $LOG | tail -2 | cut -c1-160

sec "rift (P3)"
R "time set day"
R "execute as $P at $P run nxile rift open"
R "nxile rift list"
sleep 3; $CL screenshot rift.png >/dev/null
R "execute as $P run nxile rifts"

sec "rift run (P3): click to enter, clear waves, reward"
R "execute as $P at $P run tp $P ~ ~ ~ 0 0" "nxile rift closeall"
sleep 1
R "execute as $P at $P run nxile rift open" >/dev/null; sleep 1
OUT=$(grep "nxile-rift\] opened" $LOG | tail -1); echo "${OUT##*] }"   # the reply goes to the player, so read the log
read RX RY RZ <<< "$(echo "$OUT" | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
[ -n "$RZ" ] && R "fill $((RX-1)) $RY $((RZ-3)) $((RX+1)) $((RY+2)) $((RZ-1)) air" "tp $P $(awk "BEGIN{print $RX+0.5}") $RY $(awk "BEGIN{print $RZ-1.5}") 0 0"   # stand 3 blocks north of the rift, facing it
$CL key 9 >/dev/null; sleep 2; $CL click 0.5 0.5 --button right >/dev/null; sleep 3   # empty slot: starter books open on right-click
check "click enters rift" "nxile:rifts" "$(R "data get entity $P Dimension")"
$CL screenshot rift-inside.png >/dev/null
for i in $(seq 1 7); do sleep 8; R "kill @e[tag=nxile_rift_mob]" | tr -d '\r' | tail -1; done
sleep 3; $CL screenshot rift-cleared.png >/dev/null
grep "nxile-rift" $LOG | tail -6 | sed 's/.*\[nxile-rift\] //'
R "execute as $P run nxile rift leave"
sleep 2; check "back out of rift" "overworld" "$(R "data get entity $P Dimension")"
check "game mode restored" "1" "$(R "execute if entity @a[name=$P,gamemode=survival]")"

sec "explosions (P1)"
R "execute at $P run fill ~10 ~-1 ~-2 ~14 ~-1 ~2 minecraft:stone_bricks"
R "execute at $P run summon creeper ~12 ~ ~ {Fuse:0s,ignited:1b}"
sleep 2
check "creeper breaks no blocks" "Test passed" "$(R "execute at $P run execute if block ~12 ~-1 ~ minecraft:stone_bricks")"
R "execute at $P run fill ~10 ~-1 ~6 ~14 ~-1 ~10 minecraft:stone_bricks"
R "execute at $P run summon tnt ~12 ~ ~8 {fuse:0s}"
sleep 2
echo "unowned TNT (intended to break blocks): $(R "execute at $P run execute if block ~12 ~-1 ~8 minecraft:stone_bricks" | tr -d '
' | tail -1)"

sec "stress: 120 mobs + spark (P1)"
for i in $(seq 1 40); do R "execute at $P run summon zombie ~$((RANDOM%40-20)) ~ ~$((RANDOM%40-20))" "execute at $P run summon skeleton ~$((RANDOM%40-20)) ~ ~$((RANDOM%40-20))" "execute at $P run summon spider ~$((RANDOM%40-20)) ~ ~$((RANDOM%40-20))" >/dev/null; done
R "effect give $P resistance 120 4 true" "gamemode creative $P"
sleep 40
R "spark tps" | tr -d '\r' | head -12
R "kill @e[type=zombie]" "kill @e[type=skeleton]" "kill @e[type=spider]" "gamemode survival $P"

sec "client"
$CL status | head -5
$CL key F3; sleep 1; $CL screenshot f3.png >/dev/null; $CL key F3
$CL key ESC; sleep 1; $CL screenshot pause-darkpack.png >/dev/null; $CL key ESC
grep "Can't keep up" $LOG | awk '{print $(NF-4)}' | sort -n | tail -1 | sed 's/^/worst stall ms: /'
echo "done: $FAILS failed check(s)"
