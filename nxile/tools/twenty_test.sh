#!/usr/bin/env bash
# Twenty's rules, boss and win rates, no Minecraft. Usage: JDK=<jdk folder> bash tools/twenty_test.sh
cd "$(dirname "$0")/.."; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
"$JDK/bin/javac" -d "$O" mod/src/main/java/dev/nxile/duel/Twenty.java tools/TwentyTest.java && "$JDK/bin/java" -cp "$O" TwentyTest
