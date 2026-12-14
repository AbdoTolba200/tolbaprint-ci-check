#!/usr/bin/env bash
# Offline control for where repeat-print reads the printer's capture of each request. No emulator.
#
# Why this exists. Run 49208258003's round 1 sent a real Print-Job (job 100, completed, copies=2) and
# the step still recorded the round's copies row BLOCKED, because CAPTURE_DIR was empty: the
# printer-sim workflow never sets it (only androidtest and instrumented-rig do) and the capture was
# sitting in sim-capture/ the whole time. A BLOCKED row for a missing variable is not a finding about
# the app, and it hid the one piece of evidence the round had produced.
#
# What this proves: the directory is found from the simulator's own /state when it answers, from
# CAPTURE_DIR when that is set, and from the path the workflow gives the simulator when neither
# answers - and that "not found" is a refusal, not an empty string passed on to the round.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-10s %-18s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-10s %-18s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

mkdir -p "$OUT/run/sim-capture/ipp" "$OUT/elsewhere/ipp"
: > "$OUT/run/sim-capture/ipp/031-Print-Job.json"
: > "$OUT/elsewhere/ipp/001-Print-Job.json"
: > "$OUT/run/sim-logs.txt"

# A control surface that cannot answer, and no adb: the resolver has to fall back, not hang.
export SIM_CONTROL_PORT=1
export REPEAT_PRINT_LIB_ONLY=1
export ARTIFACTS="$OUT/run"
cd "$OUT/run" || exit 1
CAPTURE_DIR=""
. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/repeat-print.sh" 2>/dev/null

echo "== the path the workflow gives the simulator"
got=$( resolve_capture_dir 2>/dev/null )
check workflow found 1 "$([ -n "$got" ] && echo 1 || echo 0)"
check workflow path "$OUT/run/sim-capture" "$got"

echo "== CAPTURE_DIR, when it is set to a real capture"
CAPTURE_DIR="$OUT/elsewhere"
got=$( resolve_capture_dir 2>/dev/null )
check env found 1 "$([ -n "$got" ] && echo 1 || echo 0)"
check env path "$OUT/elsewhere" "$got"

echo "== nothing to read: a refusal, not an empty answer"
CAPTURE_DIR=""
rm -rf "$OUT/run/sim-capture"
got=$( resolve_capture_dir 2>/dev/null ); rc=$?
check missing rc 1 "$rc"
check missing empty 0 "$([ -n "$got" ] && echo 1 || echo 0)"

echo
if [ "$FAILS" -eq 0 ]; then echo "all capture-dir controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
