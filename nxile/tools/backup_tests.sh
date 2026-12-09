#!/usr/bin/env bash
# Backups (Phase 22, locked FIX line 107: hourly backups kept 7 days). Checks the shipped Simple Backups settings,
# then speeds the live config up (NeoForge reloads a changed config file) to one backup a minute, 3 kept, and watches
# the backup folder for 5 minutes. Restores the config after. Run on altair with the test server up and a player on.
set -u
T=~/nxile-test; S=$T/server
C=$S/config/simplebackups-common.toml
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
le(){ if [ "${2:-999}" -le "$3" ] 2>/dev/null; then echo "PASS $1 ($2 <= $3)"; else echo "FAIL $1 (${2:-none} > $3)"; FAILS=$((FAILS+1)); fi; }
ge(){ if [ "${2:-0}" -ge "$3" ] 2>/dev/null; then echo "PASS $1 ($2 >= $3)"; else echo "FAIL $1 (${2:-none} < $3)"; FAILS=$((FAILS+1)); fi; }
CFG=$(grep -v "^\s*#" $C)
check "a backup every 60 minutes" "^\s*timer = 60$" "$CFG"
check "168 kept (7 days of hourly backups)" "backupsToKeep = 168" "$CFG"
check "hourly backups hold the changes since a daily full one" 'backupType = "MODIFIED_SINCE_FULL"' "$CFG"
check "a full backup every day" "fullBackupTimer = 1440" "$CFG"
check "backups are on" "enabled = true" "$CFG"
OUTDIR=$S/$(sed -n 's/^\s*outputPath = "\(.*\)"/\1/p' $C)
cp $C $T/simplebackups-common.toml.keep
trap 'cp $T/simplebackups-common.toml.keep $C' EXIT
n0=$(find $OUTDIR -name "*.zip" 2>/dev/null | wc -l)
touch $T/.backup_test_start   # only zips made after this count as new
sed -i 's/^\(\s*\)timer = .*/\1timer = 1/; s/^\(\s*\)backupsToKeep = .*/\1backupsToKeep = 3/' $C
sleep 300
n=$(find $OUTDIR -name "*.zip" 2>/dev/null | wc -l)
new=$(find $OUTDIR -name "*.zip" -newer $T/.backup_test_start 2>/dev/null | wc -l)
echo "INFO backups before $n0, after 5 min at 1/min with 3 kept: $n ($new made during the test)"; find $OUTDIR -name "*.zip" -printf "INFO %f %s bytes\n" 2>/dev/null | sort | tail -4
ge "new backups are made while a player is on (5 min at 1 a minute)" "$new" 2
le "old backups are deleted past the kept count (3)" "$n" 3
echo "BACKUP: $FAILS failures"
