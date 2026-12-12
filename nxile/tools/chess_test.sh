#!/usr/bin/env bash
# chess rules and engine checks, no Minecraft. Usage: JDK=<jdk folder> bash tools/chess_test.sh
cd "$(dirname "$0")/.."; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
"$JDK/bin/javac" -d "$O" mod/src/main/java/dev/nxile/duel/Chess.java tools/ChessTest.java && "$JDK/bin/java" -cp "$O" ChessTest
