#!/usr/bin/env bash
# Phase 9 (tech swap) check on altair: a showroom of the new tech blocks + aircraft on a platform above spawn,
# looked at with shaders off, then Complementary Reimagined on (F9), walking around for a while; then the HUD
# overlap scene (boss bars, effects, toast, Jade target, chat). Reports client crashes / render errors.
# Output: lclient/shots/tech-*.png, wg/tech-check.txt. Usage: bash tech_shader_check.sh (starts and stops everything)
set -u
T=~/nxile-test; G=$T/lclient/game; OUT=$T/wg; RES=$OUT/tech-check.txt
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; SP=ComplementaryReimagined_r5.10.1.zip
CLIENT_PREP="sed -i /scalablelux/d $G/config/fml.toml; mkdir -p $G/shaderpacks && cp -n $OUT/$SP $G/shaderpacks/ && sed -i '/^enableShaders=/d; /^shaderPack=/d' $G/config/iris.properties && sed -i '\$a enableShaders=false' $G/config/iris.properties && sed -i '\$a shaderPack=$SP' $G/config/iris.properties && sed -i 's/^key_iris.keybind.toggleShaders:.*/key_iris.keybind.toggleShaders:key.keyboard.f9/' $G/config/defaultoptions/keybindings.txt && grep -q '^version:' $G/options.txt || sed -i '1i version:3955' $G/options.txt ; sed -i '/^key_iris.keybind.toggleShaders:/d' $G/options.txt && sed -i '\$a key_iris.keybind.toggleShaders:key.keyboard.f9' $G/options.txt"
log(){ echo "$*" | tee -a $RES; }
: > $RES
cd $T
CLIENT_PRESTART="$CLIENT_PREP" NAME=$A bash ingame_check.sh up > $OUT/tech-up.log 2>&1
tail -1 $OUT/tech-up.log | grep -qi "fail" && { log "up failed: $(tail -3 $OUT/tech-up.log)"; bash ingame_check.sh down; exit 1; }
R "gamemode spectator $A" "time set 6000" "weather clear" "gamerule doDaylightCycle false" "effect clear $A" >/dev/null

# showroom: 21x13 platform at y 200 above 0,0 (open sky, away from terrain)
Y=200
R "execute in minecraft:overworld run forceload add -16 -16 16 16" >/dev/null
R "execute in minecraft:overworld run tp $A 0 $((Y+1)) -8 0 15" >/dev/null; CLA wait-ready --settle 5 >/dev/null
R "fill -10 $Y -6 10 $Y 6 minecraft:smooth_stone" "fill -10 $((Y+1)) -6 10 $((Y+6)) 6 minecraft:air" >/dev/null
x=-9; placed=0; missing=""
for b in oritech:pulverizer_block oritech:basic_generator_block oritech:assembler_block oritech:centrifuge_block oritech:machine_core_1 \
         mekanism:metallurgic_infuser mekanism:enrichment_chamber mekanism:basic_energy_cube mekanism:qio_drive_array mekanism:crusher \
         pneumaticcraft:air_compressor pneumaticcraft:pressure_tube pneumaticcraft:pressure_chamber_wall refinedstorage:controller \
         refinedstorage:disk_drive refinedstorage:grid immersiveengineering:dynamo immersiveengineering:capacitor_lv \
         toms_storage:storage_terminal framedblocks:framed_cube; do
  out=$(R "setblock $x $((Y+1)) 0 $b")
  if echo "$out" | grep -qi "changed the block"; then placed=$((placed+1)); else missing="$missing $b"; fi
  x=$((x+1))
done
R "fill -9 $((Y+1)) 2 9 $((Y+1)) 2 pipez:item_pipe" "fill -9 $((Y+1)) 3 9 $((Y+1)) 3 pneumaticcraft:pressure_tube" >/dev/null
for i in -8 -4 0 4 8; do R "setblock $i $((Y+1)) -2 minecraft:torch" "setblock $i $((Y+1)) 4 minecraft:lantern" >/dev/null; done
R "summon immersive_aircraft:biplane -5 $((Y+1)) -4" "summon immersive_aircraft:airship 5 $((Y+1)) -4" "summon immersive_aircraft:gyrodyne 0 $((Y+1)) 5" >/dev/null
log "blocks placed: $placed/20  missing:${missing:- none}"
log "aircraft: $(R "execute if entity @e[type=immersive_aircraft:biplane]") / $(R "execute if entity @e[type=immersive_aircraft:airship]")"

shot(){ CLA screenshot tech-$1.png >/dev/null; }
R "gamemode spectator $A" >/dev/null
R "tp $A 0 $((Y+3)) -10 0 20" >/dev/null; sleep 6; shot off-front
R "tp $A 0 $((Y+6)) 9 180 35" >/dev/null; sleep 4; shot off-back
CLA key F9 >/dev/null; sleep 25
R "tp $A 0 $((Y+3)) -10 0 20" >/dev/null; sleep 8; shot on-front
R "tp $A 0 $((Y+6)) 9 180 35" >/dev/null; sleep 5; shot on-back
R "time set 18000" >/dev/null; sleep 6; shot on-night
# walk around the showroom with shaders on for ~90 s (rendering every block from all sides)
for a in $(seq 0 15 345); do R "execute positioned 0 $((Y+3)) 0 rotated $a 15 run tp $A ^ ^ ^-9 ~ ~" "execute as $A at @s facing 0 $((Y+1)) 0 run tp @s ~ ~ ~ ~ ~" >/dev/null; sleep 3.5; done
R "time set 6000" >/dev/null
alive=$(CLA status 2>/dev/null | head -1)
log "client after shader walk: ${alive:-unknown}"
log "client crash reports: $(ls $G/crash-reports 2>/dev/null | wc -l)"
log "client log errors (render/shader/exception): $(grep -a -c -i 'ERROR.*\(render\|shader\|iris\|exception\)' $G/logs/latest.log)"
grep -a -i 'ERROR.*\(render\|shader\|iris\|exception\)' $G/logs/latest.log | cut -c1-200 | sort | uniq -c | sort -rn | head -8 >> $RES
CLA key F9 >/dev/null; sleep 8

# HUD overlap scene (shaders off): two boss bars, effects, a toast, Jade target, chat lines
R "tp $A 0 $((Y+2)) -3 0 30" >/dev/null
R "bossbar add nx:a \"Test Boss One\"" "bossbar set nx:a players $A" "bossbar add nx:b \"Test Boss Two\"" "bossbar set nx:b players $A" >/dev/null
R "gamemode survival $A" "effect give $A speed 120 1" "effect give $A strength 120 1" "effect give $A regeneration 120 0" >/dev/null
for i in 1 2 3 4 5 6; do R "tellraw $A {\"text\":\"chat line $i: the quick brown fox jumps over the lazy dog\"}" >/dev/null; done
R "advancement revoke $A only minecraft:story/mine_stone" "advancement grant $A only minecraft:story/mine_stone" >/dev/null; sleep 1.5
shot hud-overlap
log "gui scale: $(grep '^guiScale' $G/options.txt)  window: $(grep -a -o 'Window size[^,]*' $G/logs/latest.log | tail -1)"
R "bossbar remove nx:a" "bossbar remove nx:b" "gamemode spectator $A" >/dev/null
R "execute in minecraft:overworld run forceload remove -16 -16 16 16" >/dev/null
bash ingame_check.sh down >/dev/null 2>&1
log "tech check done"
