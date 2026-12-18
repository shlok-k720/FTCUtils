#!/usr/bin/env bash
# Desktop simulator for UtilDashboard: compiles the real logger +
# dashboard sources against tiny SDK stubs (stubs/) and runs them with
# mock robot data. Nothing here is shipped: tools/ is not a Gradle
# module (see settings.gradle.kts) and no artifact includes it.
#
# Usage: tools/dashboard-sim/run.sh [port] [locked]   (default 20373)
# "locked" starts the dashboard layout-locked (no drag rearranging).
# Then open http://127.0.0.1:20373/
set -euo pipefail

cd "$(dirname "$0")/../.."
PORT="${1:-20373}"
OUT="tools/dashboard-sim/build"
mkdir -p "$OUT/classes"

JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"

# Real library sources: :logger (Java only) + the dashboard package.
# The Kotlin logger extensions are skipped — the dashboard does not
# use them and a desktop JDK has no kotlinc requirement this way.
find logger/src/main/java -name '*.java' > "$OUT/sources.txt"
find ftc/src/main/java/com/rmsftc/utils/ftc/dashboard -name '*.java' >> "$OUT/sources.txt"
find tools/dashboard-sim/stubs tools/dashboard-sim/src -name '*.java' >> "$OUT/sources.txt"

"$JAVAC" -d "$OUT/classes" @"$OUT/sources.txt"
exec "$JAVA" -cp "$OUT/classes" DashboardSim "$@"
