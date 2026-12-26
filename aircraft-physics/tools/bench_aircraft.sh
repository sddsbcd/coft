#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"
sh "$ROOT/tools/build.sh"
PACK="${1:-}"
if [ -z "$PACK" ]; then
  if [ -d "$ROOT/../aircraft/c172" ]; then
    PACK="$ROOT/../aircraft/c172"
  else
    PACK="$ROOT/test/fixtures/test_pack"
  fi
fi
exec java -cp "$ROOT/out" coft.flight.aircraft.AircraftPerformanceTest "$PACK"
