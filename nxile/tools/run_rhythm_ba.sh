#!/usr/bin/env bash
# Rhythm duel review fixes: the checks on the build before the fixes (pack-old, test hooks only), then on the fixed build
# (pack). Each LEAVE step ends the player's session, so each gets its own run. Run niced: nice -n 19 ionice -c3 bash run_rhythm_ba.sh
cd ~/nxile-test
one(){ STEPS=rhythm MAIN=$2 LEAVE=$3 bash run_step2.sh > ba_$1_$3.out 2>&1; cp rhythm.log rhythm-$1-$3.log; }
mv pack pack-new && mv pack-old pack
one before 1 antekick; one before 0 stop
mv pack pack-old && mv pack-new pack
one after 1 antekick; one after 0 stop; one after 0 duelkick
for f in rhythm-before-*.log rhythm-after-*.log; do echo "## $f"; grep -a "^FAIL\|FAILS\|server:\|client:" $f | cut -c1-220; echo "PASS $(grep -ac ^PASS $f)"; done
