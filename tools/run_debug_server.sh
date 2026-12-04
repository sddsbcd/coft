#!/usr/bin/env bash
set -euo pipefail
cd /home/coft
export LANG=C.UTF-8 LC_ALL=C.UTF-8
mkdir -p out
find src -name '*.java' > /tmp/coft-srcs.txt
javac --release 21 -Xlint:all -d out @/tmp/coft-srcs.txt
PACK="${1:-/home/coft/vehicles/_external/t34_85}"
MAP="${2:-}"
if [ -n "$MAP" ]; then
  exec java -Xmx256m -XX:+UseSerialGC -Dcoft.map="$MAP" -cp out coft.debug.DebugServer "$PACK"
fi
exec java -Xmx256m -XX:+UseSerialGC -cp out coft.debug.DebugServer "$PACK"
