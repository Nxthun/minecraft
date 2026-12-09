#!/usr/bin/env bash
# Chest loot weights check (Phase 19, locked line 69): Lootr gives every player their own roll, so relics and RPG
# Series gear are thinned in structure chests; boss drops and rift boss chests keep the best. Baseline measured on
# 2026-12-09 before the change (200 rolls each, rolled as a player): relics 58-68 per table; RPG gear desert pyramid
# 200, bastion treasure 396, simple dungeon 103. Expected after: relics ~22, desert ~100, bastion ~200.
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up` (needs NxileTestA online).
set -u
T=~/nxile-test
FAILS=0
le(){ if [ "$2" -le "$3" ]; then echo "PASS $1 ($2 <= $3)"; else echo "FAIL $1 ($2 > $3)"; FAILS=$((FAILS+1)); fi; }
ge(){ if [ "$2" -ge "$3" ]; then echo "PASS $1 ($2 >= $3)"; else echo "FAIL $1 ($2 < $3)"; FAILS=$((FAILS+1)); fi; }
OUT=$(bash $T/loot_measure.sh 200 minecraft:chests/simple_dungeon minecraft:chests/desert_pyramid minecraft:chests/bastion_treasure bosses_of_mass_destruction:chests/gauntlet terralith:spire/treasure minecraft:chests/trial_chambers/reward_rare)
echo "$OUT" | sed 's/^/INFO /'
# a missing value reads "missing" (the -le/-ge test then fails), so one lost line never aborts the script
get(){ v=$(echo "$OUT" | grep "^$1 " | sed -n "s/.* $2 \([0-9]*\).*/\1/p"); echo "${v:-missing}"; }
num(){ v=$(get "$@"); [ "$v" = missing ] && v=0; echo "$v"; }
le "relics in 200 dungeon chests (was 68)" "$(get minecraft:chests/simple_dungeon relics)" 40
le "relics in 200 desert pyramids (was 61)" "$(get minecraft:chests/desert_pyramid relics)" 40
ge "relics still drop from chests at all" "$(( $(num minecraft:chests/simple_dungeon relics) + $(num minecraft:chests/desert_pyramid relics) ))" 8
le "RPG gear in 200 desert pyramids (was 200)" "$(get minecraft:chests/desert_pyramid rpg)" 140
le "RPG gear in 200 bastion treasures (was 396)" "$(get minecraft:chests/bastion_treasure rpg)" 280
ge "boss chest (BoMD gauntlet) keeps its gear rolls (2 a chest)" "$(get bosses_of_mass_destruction:chests/gauntlet rpg)" 300
le "RPG gear in 200 Terralith spire treasures (rolls 0.5 -> 0.25, ~50)" "$(get terralith:spire/treasure rpg)" 80
ge "trial chamber vault reward keeps its gear roll (1 a chest, ~200)" "$(get minecraft:chests/trial_chambers/reward_rare rpg)" 150
echo "LOOT: $FAILS failures"
