#!/usr/bin/env bash
# Debt's rules and win rates, no Minecraft. Usage: JDK=<jdk folder> bash tools/debt_test.sh
cd "$(dirname "$0")/.."; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
"$JDK/bin/javac" -d "$O" mod/src/main/java/dev/nxile/duel/Debt.java tools/DebtTest.java && "$JDK/bin/java" -cp "$O" DebtTest
