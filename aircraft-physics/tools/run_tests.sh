#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
sh "$ROOT/tools/build.sh"

cd "$ROOT"
count=0
for file in $(find "$ROOT/test" -type f -name '*Test.java' | sort); do
    cls=${file#"$ROOT/test/"}
    cls=${cls%.java}
    cls=$(printf '%s' "$cls" | tr '/' '.')
    echo "== $cls"
    java -cp "$ROOT/out" "$cls"
    count=$((count + 1))
done

if [ "$count" -eq 0 ]; then
    echo "no tests found" >&2
    exit 1
fi
echo "ALL TESTS OK ($count)"
