#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
COFT_HOME=${COFT_HOME:-/home/coft}
OUT=${OUT:-"$ROOT/out"}

mkdir -p "$OUT"
SOURCES="$OUT/.sources.txt"
find "$ROOT/src" "$ROOT/test" -type f -name '*.java' | sort > "$SOURCES"

for extra in \
    "$COFT_HOME/src/coft/config/Json.java" \
    "$COFT_HOME/src/coft/content/Manifest.java" \
    "$COFT_HOME/src/coft/loop/Command.java" \
    "$COFT_HOME/src/coft/loop/CommandRing.java" \
    "$COFT_HOME/src/coft/loop/Hub.java" \
    "$COFT_HOME/src/coft/loop/PhysicsUnit.java"; do
    if [ -f "$extra" ]; then
        printf '%s\n' "$extra" >> "$SOURCES"
    else
        echo "build.sh: 缺少依赖源文件 $extra" >&2
        exit 1
    fi
done

javac --release 21 -sourcepath "$COFT_HOME/src" -d "$OUT" @"$SOURCES"
echo "build OK -> $OUT"
