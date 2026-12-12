#!/usr/bin/env bash
# The Rot's rules and boss, no Minecraft. Usage: JDK=<jdk folder> bash tools/rot_test.sh
cd "$(dirname "$0")/.."; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
"$JDK/bin/javac" -d "$O" mod/src/main/java/dev/nxile/duel/Rot.java tools/RotTest.java && "$JDK/bin/java" -cp "$O" RotTest
