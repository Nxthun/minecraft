#!/usr/bin/env bash
# Better Combat coverage (Phase 20, locked FIX line 66): every melee weapon in the pack has weapon attributes.
# Before the fix /nxile bcaudit found 39 weapons without (Dungeons Delight cleavers, Eternal Starlight, Legendary
# Monsters, ...). Run on altair with the test server up.
set -u
T=~/nxile-test
FAILS=0
R(){ python3 $T/rcon.py "$@" | tr -d '\r' | grep -v "^>" | grep .; }
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-200)"; FAILS=$((FAILS+1)); fi; }
OUT=$(R "nxile bcaudit" | tail -1)
echo "INFO $OUT"
check "the audit sees the pack's weapons (400+)" "audit: [4-9][0-9][0-9] weapons" "$OUT"
check "every melee weapon has Better Combat attributes" " 0 missing" "$OUT"
echo "WEAPON: $FAILS failures"
