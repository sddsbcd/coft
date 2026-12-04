#!/usr/bin/env bash
# COFT self-test matrix: compile formal source + all _selftests, then run every *SelfTest.
# Exit code is non-zero if any test fails; performance-budget failures are reported as failures.
set -euo pipefail
cd "$(dirname "$0")/.."

OUT=out
TEST_OUT=$(mktemp -d /tmp/coft-selftests.XXXXXX)
trap 'rm -rf "$TEST_OUT"' EXIT

echo "== compile src =="
javac --release 21 -Xlint:all -d "$OUT" $(find src -name '*.java' | sort)

echo "== compile selftests =="
javac -encoding UTF-8 -cp "$OUT" -d "$TEST_OUT" $(find _selftests/tools -name '*.java' | sort)

FAIL=0
PASS=0
for f in $(find _selftests/tools -name '*SelfTest.java' -printf '%f\n' | sed 's/\.java$//' | sort); do
    if LC_ALL=C.UTF-8 timeout 90 java -Dfile.encoding=UTF-8 -cp "$OUT:$TEST_OUT" "coft.tools.$f" >/tmp/coft-selftest.$$.log 2>&1; then
        PASS=$((PASS+1))
        printf 'PASS %s\n' "$f"
    else
        FAIL=$((FAIL+1))
        printf 'FAIL %s\n' "$f"
        grep -E '失败项|FAIL|Exception|Error|结果|PASS=' /tmp/coft-selftest.$$.log | tail -8 | sed 's/^/  /' || true
    fi
done
rm -f /tmp/coft-selftest.$$.log

echo "== matrix: $PASS passed, $FAIL failed =="
[ "$FAIL" -eq 0 ]
