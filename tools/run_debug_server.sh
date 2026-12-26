#!/usr/bin/env bash
set -euo pipefail
if [ $# -lt 1 ]; then
  echo "用法: $0 <载具包目录> [地图包目录]" >&2
  exit 2
fi
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
export LANG=C.UTF-8 LC_ALL=C.UTF-8
mkdir -p out
find src -name '*.java' > /tmp/coft-srcs.txt
javac --release 21 -Xlint:all -d out @/tmp/coft-srcs.txt
PACK="$1"
MAP="${2:-}"
if [ -n "$MAP" ]; then
  exec java -Xmx256m -XX:+UseSerialGC -Dcoft.map="$MAP" -cp out coft.debug.DebugServer "$PACK"
fi
exec java -Xmx256m -XX:+UseSerialGC -cp out coft.debug.DebugServer "$PACK"
