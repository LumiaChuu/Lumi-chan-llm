#!/bin/sh
# Builds (when missing or stale) and runs the Phase 4H fixture generator.
# Kotlin/JDK only; no network access and no Gradle/Android SDK are used.
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SRC_DIR="$SCRIPT_DIR/src"
BUILD_DIR="$SCRIPT_DIR/build"
JAR="$BUILD_DIR/fixtures.jar"

need_build=0
if [ ! -f "$JAR" ]; then
    need_build=1
else
    for src in "$SRC_DIR"/*.kt; do
        if [ "$src" -nt "$JAR" ]; then
            need_build=1
        fi
    done
fi

if [ "$need_build" = "1" ]; then
    mkdir -p "$BUILD_DIR"
    kotlinc -J-Xmx512m -include-runtime -d "$JAR" "$SRC_DIR"/*.kt
fi

# Conservative heap cap for low-RAM Android devices; the generator streams
# all large payloads, so 128 MiB is ample.
exec java -Xmx128m -jar "$JAR" "$@"
