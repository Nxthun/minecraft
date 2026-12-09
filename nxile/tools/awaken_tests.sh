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
WASOP=$(R "op $A" | grep -c "already")
TOK0=$(R "execute as $A run nxile profile" | sed -n 's/.*Rift tokens: \([0-9]*\).*/\1/p' | head -1)
restore(){ R "clear $A" "$O forceload remove $X $Z" >/dev/null
  [ -n "$TOK0" ] && R "nxile tokens $A -100000" "nxile tokens $A $TOK0" >/dev/null; [ "$WASOP" = 1 ] || R "deop $A" >/dev/null; }
trap restore EXIT
tokens(){ R "execute as $A run nxile profile" | sed -n 's/.*Rift tokens: \([0-9]*\).*/\1/p' | head -1; }
count(){ local n; n=$(R "clear $A nxile:$1 0" | sed -n 's/.*Found \([0-9]*\) matching.*/\1/p'); echo "${n:-0}"; }   # counts without removing; "No items were found" = 0
held(){ R "data get entity $A SelectedItem$1" | grep -v "^>" | grep . | tail -1 | sed 's/.*entity data: //'; }
R "$O forceload add $X $Z" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:stone_bricks" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" >/dev/null
R "gamemode survival $A" "clear $A" "$O tp $A $(h $X) $Y $(h $Z) 0 10" "effect give $A minecraft:resistance 300 4 true" >/dev/null
CLA wait-ready --settle 3 >/dev/null

echo "== rift shop"
R "nxile tokens $A -100000" >/dev/null
eq "tokens start at 0" 0 "$(tokens)"
R "execute as $A run nxile riftshop buy rift_ember" >/dev/null
eq "no ember without tokens" 0 "$(count rift_ember)"
R "nxile tokens $A 40" >/dev/null
R "execute as $A run nxile riftshop buy rift_ember" >/dev/null
eq "bought one ember" 1 "$(count rift_ember)"
eq "12 tokens spent" 28 "$(tokens)"
R "execute as $A run nxile riftshop buy sovereign_sigil" >/dev/null
eq "no sigil for 28 tokens" 0 "$(count sovereign_sigil)"
eq "tokens unchanged after a refused buy" 28 "$(tokens)"
M0=$(mark); R "execute as $A run nxile riftshop" >/dev/null; sleep 2
eq "shop lists the three materials with [Buy]" 3 "$(tail -n +$((M0+1)) $CLOG | grep -a -E '\[CHAT\].*(Rift Ember|Abyssal Core|Sovereign Sigil).*tokens.*\[Buy\]' | wc -l)"

echo "== awakening C to B"
R "clear $A" >/dev/null
UUID=$(R "data get entity $A UUID" | sed -n 's/.*\(\[I; *[-0-9]*, *[-0-9]*, *[-0-9]*, *[-0-9]*\]\).*/\1/p' | tr -d ' ')
R "item replace entity $A weapon.mainhand with minecraft:diamond_sword[minecraft:custom_data={nxile_evolving:{owner:$UUID,owner_name:\"$A\",stage:2,kills:1199}}]" >/dev/null
check "C blade in hand" "diamond_sword" "$(held .id)"
R "$O summon minecraft:zombie $(h $X) $Y $((Z+3)) {NoAI:1b,Tags:[\"awt\"]}" >/dev/null
M1=$(mark); R "damage @e[tag=awt,limit=1,sort=nearest,x=$X,y=$Y,z=$Z] 500 minecraft:player_attack by $A" >/dev/null; sleep 1
eq "the kill counted (1200)" 1200 "$(held '.components."minecraft:custom_data".nxile_evolving.kills')"
check "lore says ready to awaken" "Ready to awaken" "$(held '.components."minecraft:lore"')"
check "chat offers a clickable [/nxile awaken]" "nxile awaken]" "$(tail -n +$((M1+1)) $CLOG | grep -a 'ready to awaken' | tail -1)"
R "execute as $A run nxile awaken" >/dev/null
eq "no awakening without embers" 2 "$(held '.components."minecraft:custom_data".nxile_evolving.stage')"
R "give $A nxile:rift_ember 4" >/dev/null
R "execute as $A run nxile awaken" >/dev/null
eq "awakened to B (stage 3)" 3 "$(held '.components."minecraft:custom_data".nxile_evolving.stage')"
check "B blade is netherite" "netherite_sword" "$(held .id)"
eq "exactly 3 of 4 embers were spent" 1 "$(count rift_ember)"
check "awakening logged" "Hunter's Blade reached rank B" "$(grep -a "Hunter's Blade reached rank" $LOG | tail -1)"

echo "== icons in the inventory"
R "clear $A" "give $A nxile:rift_ember 5" "give $A nxile:abyssal_core 3" "give $A nxile:sovereign_sigil 1" >/dev/null; sleep 1
calm; CLA key e >/dev/null; sleep 2; CLA screenshot awaken-inventory.png >/dev/null; CLA key ESC >/dev/null
check "material textures loaded (no missing-texture warning)" "none" "$(grep -a -i 'missing.*nxile:item/\(rift_ember\|abyssal_core\|sovereign_sigil\)' $CLOG | head -1 || true)$(grep -a -c -i 'missing.*nxile:item/\(rift_ember\|abyssal_core\|sovereign_sigil\)' $CLOG | sed 's/^0$/none/')"
echo "AWAKEN: $FAILS failures"
