set -u
# Main questline check (Phase 25, design/questline-v1.md): the story chapters load and name real mobs and
# dimensions; the mod grants the questbook's hidden advancements (rank reached by real XP, rift cleared, mount);
# the Reassessment quest completes from them; titles are granted, announced, worn in chat, listed and revoked.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
T=~/nxile-test; S=$T/server
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r' | grep -v '^>' ; }
A=NxileTestA
LOG=$S/logs/latest.log; CLOG=$T/lclient/game/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
nocheck(){ if printf '%s' "$3" | grep -qi -- "$2"; then echo "FAIL $1 (did not want: $2) got: $(printf '%s' "$3" | grep -i -- "$2" | head -1 | cut -c1-160)"; FAILS=$((FAILS+1)); else echo "PASS $1"; fi; }
mark(){ wc -l < $CLOG; }
chat(){ tail -n +$(( $1 + 1 )) $CLOG | grep -a '\[CHAT\]' | sed 's/.*\[CHAT\] //'; }
h(){ awk "BEGIN{print $1+0.5}"; }
has(){ R "execute if entity @a[name=$A,advancements={nxile:$1=true}]"; }
qid(){ python3 -c "import hashlib;print('%016X' % (int(hashlib.sha1(('nxile:'+'$1').encode()).hexdigest()[:16],16) & 0x7FFFFFFFFFFFFFFF))"; }
CH=$S/config/ftbquests/quests/chapters
X=-420; Z=380; Y=120; O="execute in minecraft:overworld run"
LV0=60   # test player A normally sits at level 60
ADV="rank/e rank/d rank/c rank/b rank/a rank/s rift/clear_e rift/clear_d rift/clear_c rift/clear_b rift/clear_a rift/clear_s"
TITLES="rank_e rank_d rank_c rank_b rank_a rank_s thornbreaker"
# wearing a title clears "hidden" (/nxile title off), so A ends and starts with titles shown
unhide(){ R "nxile title grant $A rank_e" "execute as $A run nxile title equip rank_e" >/dev/null; }
restore(){ R "nxile rift closeall" "effect clear $A" "gamemode survival $A" "$O forceload remove $X $Z" "gamerule doMobSpawning true" >/dev/null
  unhide
  for t in $TITLES; do R "nxile title revoke $A $t" >/dev/null; done
  R "nxile level $A $LV0" >/dev/null; }
trap restore EXIT

echo "== mount advancement (granted on login for a player who already has a mount, or on choosing one)"
R "execute as $A run nxile mount choose ground" >/dev/null; sleep 1
check "mount chosen -> nxile:mount/chosen" "Test passed" "$(has mount/chosen)"

echo "== chapters"
check "story chapters on the server" "story_d.snbt.*story_e.snbt.*twilight.snbt" "$(ls $CH | tr '\n' ' ')"
nocheck "no quest file errors in the server log" "ftbquests.*\(error\|exception\|failed\)" "$(grep -a -i ftbquests $LOG)"
for id in $(cat $CH/story_*.snbt $CH/twilight.snbt | grep -o 'entity: "[^"]*"' | sed 's/entity: "//; s/"//' | sort -u); do
  nocheck "kill task mob exists: $id" "unknown\|invalid\|incorrect" "$(R "execute if entity @e[type=$id,limit=1]")"
done
for d in $(cat $CH/story_*.snbt $CH/twilight.snbt | grep -o 'dimension: "[^"]*"' | sed 's/dimension: "//; s/"//' | sort -u); do
  nocheck "dimension task exists: $d" "unknown\|invalid\|incorrect" "$(R "execute in $d run time query gametime")"
done
DUP=$(cat $CH/*.snbt | grep -o 'id: "[0-9A-F]\{16\}"' | sort | uniq -d | tr '\n' ' ')
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
eq "every quest, task and reward id is unique" "" "$(echo $DUP)"
for a in $(cat $CH/*.snbt | grep -o 'advancement: "nxile:[^"]*"' | sed 's/advancement: "nxile://; s/"//' | grep -v '^mount/' | sort -u); do
  nocheck "advancement task exists: nxile:$a" "no advancement\|unknown\|invalid" "$(R "advancement revoke $A only nxile:$a")"
done

echo "== rank advancements follow real Hunter XP"
for a in $ADV; do R "advancement revoke $A only nxile:$a" >/dev/null; done
unhide
for t in $TITLES; do R "nxile title revoke $A $t" >/dev/null; done
R "nxile level $A 9" >/dev/null; sleep 1
check "level 9: nxile:rank/e" "Test passed" "$(has rank/e)"
nocheck "level 9: no nxile:rank/d yet" "Test passed" "$(has rank/d)"
# the Reassessment's earlier quests done (as a player would have them), so it is open and waiting
R "ftbquests change_progress $A reset $(qid e_reassess)" >/dev/null   # a rerun starts with it open
echo "INFO $(R "ftbquests change_progress $A complete $(qid e_forge)" "ftbquests change_progress $A complete $(qid e_naga)" | tr '\n' ' ')"
M=$(mark)
R "nxile xp $A 3000" >/dev/null; sleep 2
check "3000 XP: nxile:rank/d" "Test passed" "$(has rank/d)"
check "rank-up broadcast" "reached Rank D" "$(chat $M)"

echo "== a D-rank rift clear grants nxile:rift/clear_d"
R "$O forceload add $X $Z" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:stone_bricks" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" >/dev/null
R "gamemode survival $A" "time set 6000" "difficulty normal" "nxile rift closeall" "gamerule doMobSpawning false" \
  "kill @e[type=!minecraft:player,x=$((X-40)),y=$((Y-40)),z=$((Z-40)),dx=80,dy=80,dz=80]" "$O tp $A $(h $X) $Y $(h $Z) 0 0" >/dev/null
CLA wait-ready --settle 3 >/dev/null; sleep 2
L0=$(wc -l < $LOG)
R "execute as $A at $A run nxile rift open D" >/dev/null; sleep 1
read RX RY RZ <<< "$(tail -n +$((L0+1)) $LOG | grep -a "nxile-rift\] opened" | tail -1 | sed -n 's/.* at \(-\?[0-9]*\), \(-\?[0-9]*\), \(-\?[0-9]*\).*/\1 \2 \3/p')"
[ -n "${RZ:-}" ] && R "fill $((RX-1)) $RY $((RZ-3)) $((RX+1)) $((RY+2)) $((RZ-1)) air" "tp $A $(h $RX) $RY $(awk "BEGIN{print $RZ-1.5}") 0 0" >/dev/null
sleep 4; CLA key 9 >/dev/null
for try in 1 2 3 4; do CLA key ESC >/dev/null; sleep 1; CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 3
  R "data get entity $A Dimension" | grep -q "nxile:rifts" && break; done
check "entered the D rift" "nxile:rifts" "$(R "data get entity $A Dimension")"
R "effect give $A minecraft:resistance 600 4 true" "effect give $A minecraft:regeneration 600 2 true" >/dev/null
SLOT=$(tail -n +$((L0+1)) $LOG | grep -a "nxile-rift\] instance [0-9]* for rift" | tail -1 | sed -n 's/.*instance \([0-9]*\) for rift.*/\1/p')
for t in $(seq 1 60); do sleep 3; R "kill @e[tag=nxile_rift_mob]" >/dev/null
  tail -n +$((L0+1)) $LOG | grep -aq "nxile-rift\] instance ${SLOT:-x} cleared" && break; done
check "the D rift cleared" "instance ${SLOT:-x} cleared" "$(tail -n +$((L0+1)) $LOG | grep -a 'cleared')"
sleep 1
check "clear -> nxile:rift/clear_d" "Test passed" "$(has rift/clear_d)"
nocheck "no nxile:rift/clear_e (no E rift cleared)" "Test passed" "$(has rift/clear_e)"

echo "== the Reassessment quest completes from the two advancements"
sleep 3; R "save-all flush" >/dev/null; sleep 3
# progress is saved per FTB team (A's team id is not A's player id): the file that holds A's completed e_forge
QF=$(grep -l "$(qid e_forge): " $S/world/ftbquests/*.snbt | head -1)
check "Reassessment: Rank D completed in $A's quest data" "$(qid e_reassess):" "$(grep -o '[0-9A-F]\{16\}:' ${QF:-/dev/null} | tr '\n' ' ')"

echo "== titles"
M=$(mark)
R "nxile title grant $A rank_e" >/dev/null; sleep 1
R "nxile title grant $A rank_d" >/dev/null; sleep 2
check "rank title announced to the server" "NxileTestA has been reassessed: D-Rank Hunter" "$(chat $M)"
check "rank_d replaces the worn rank_e" "wearing rank_d" "$(R "nxile title of $A")"
M=$(mark)
R "execute as $A run say title check" >/dev/null; sleep 2
check "chat name carries the title" "D-Rank Hunter\].*NxileTestA" "$(chat $M)"
NAMEJSON=$(R "nxile title of $A" | sed -n 's/.* name //p')
CLR=$(printf '%s' "$NAMEJSON" | python3 -c "
import json, sys
def walk(n, col):
    if isinstance(n, str): n = {'text': n}
    col = n.get('color', col)
    if n.get('text') == '$A': print('name colour:', col or 'none'); return True
    return any(walk(x, col) for x in n.get('extra', []))
j = sys.stdin.read().strip()
walk(json.loads(j), None) or print('name not found in', j[:200])")
check "the name is found in the display name" "name colour:" "$CLR"
nocheck "the name keeps its own colour (not the bracket's gray; a team colour is fine)" "dark_gray" "$CLR"
R "nxile title grant $A thornbreaker" >/dev/null
check "a named title does not replace a rank title" "wearing rank_d" "$(R "nxile title of $A")"
R "execute as $A run nxile title equip thornbreaker" >/dev/null
check "/nxile title equip" "wearing thornbreaker" "$(R "nxile title of $A")"
R "execute as $A run nxile title off" >/dev/null
check "/nxile title off" "wearing -" "$(R "nxile title of $A")"
R "nxile title grant $A rank_c" >/dev/null
check "a new title does not undo /nxile title off" "wearing -" "$(R "nxile title of $A")"
R "nxile title revoke $A rank_c" >/dev/null
M=$(mark)
R "execute as $A run say no title" >/dev/null; sleep 2
nocheck "no title in chat when hidden" "Hunter\] NxileTestA\|Thornbreaker\] NxileTestA" "$(chat $M)"
R "nxile title revoke $A thornbreaker" >/dev/null
check "revoke" "titles \[rank_e, rank_d\]" "$(R "nxile title of $A")"
CLA screenshot quest-titles.png >/dev/null

echo "QUESTS: $FAILS failures"
