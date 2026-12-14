#!/usr/bin/env bash
# Exercises the seven step files against mock/fake_ui.py, a scripted model of the
# app's screens built from ui-selectors.txt. Passing here proves the harness's own
# plumbing and its failure paths. It proves nothing about the app: the app has never
# been driven by these files.
#
#   HALF=good  each scenario against a mock app that behaves, expecting exit 0
#   HALF=bad   one deliberately wrong mock per scenario, expecting exit 1 and a
#              specific sentence, so a step cannot quietly pass when the app misbehaves
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
LIB="${LIB:-$ROOT/lib.sh}"
OUT="${OUT:-/tmp/selftest}"
HALF="${HALF:-all}"
mkdir -p "$OUT"

run_one() {
  # run_one <tag> <scenario> <want_rc> <want_text> [want_row] -- <ENV=value>...
  #
  # want_row is an optional regex the scenario's steps.jsonl must match. Some scenarios record a
  # verdict row instead of exiting non-zero (self-signed-tls cannot fail the run when the wire count
  # is unavailable, it records BLOCKED), so the exit code alone cannot say whether the failure path
  # worked; the row can.
  local tag="$1" scenario="$2" want_rc="$3" want_text="$4" want_row=""
  shift 4
  if [ "$#" -gt 0 ] && [ "${1#*=}" = "$1" ]; then want_row="$1"; shift; fi
  local dir="$OUT/$tag"
  local state="$OUT/$tag/state"
  mkdir -p "$dir" "$state"
  echo dashboard > "$state/screen"
  (
    export STEP_RESULTS="$dir/steps.jsonl" ARTIFACTS="$dir" LIB="$LIB" \
           UI="$HERE/fake_ui.py" ADB="$HERE/fake_adb" SERIAL="emulator-5554" \
           PACKAGE="com.mtolba.printerhubpro" SIM_HOST="127.0.0.1" SIM_PORT="631" \
           IPPS_PORT="6631" MOCK_STATE="$state"
    for pair in "$@"; do export "$pair"; done
    bash "$ROOT/steps/$scenario.sh" > "$dir/run.log" 2>&1
    echo $? > "$dir/rc"
  )
  local rc
  rc=$(cat "$dir/rc")
  local ok=1
  [ "$rc" = "$want_rc" ] || ok=0
  if [ "$want_text" != "-" ]; then
    grep -qF "$want_text" "$dir/run.log" || ok=0
  fi
  if [ -n "$want_row" ]; then
    grep -qE "$want_row" "$dir/steps.jsonl" 2>/dev/null || ok=0
  fi
  if [ "$ok" = 1 ]; then
    printf 'ok    %-32s rc=%s\n' "$tag" "$rc"
  else
    printf 'WRONG %-32s rc=%s want=%s want_text=%s\n' "$tag" "$rc" "$want_rc" "$want_text"
    grep -E '^(FAIL|PASS )' "$dir/run.log" | tail -2 | sed 's/^/        /'
    printf '%s\n' "$tag" >> "$OUT/wrong.txt"
  fi
}

rm -f "$OUT/wrong.txt"

if [ "$HALF" = all ] || [ "$HALF" = good ]; then
  run_one good-healthy healthy 0 "PASS healthy" MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=completed &
  run_one good-no-media no-media 0 "PASS no-media" MOCK_PROBE=ok MOCK_PAPER=none MOCK_OUTCOME=completed &
  run_one good-refuses-job refuses-job 0 "PASS refuses-job" MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=failed &
  run_one good-offline offline 0 "PASS offline" MOCK_PROBE=fail MOCK_SAVE=refuse MOCK_OUTCOME=unreachable &
  run_one good-self-signed-tls self-signed-tls 0 "self-signed-tls: driven" MOCK_PROBE=ok MOCK_CERT=prompt MOCK_OUTCOME=completed &
  run_one good-out-of-range out-of-range-values 0 "PASS out-of-range-values" MOCK_PROBE=ok MOCK_CAPS=full MOCK_OUTCOME=completed &
  run_one good-answers-nothing answers-nothing 0 "PASS answers-nothing" MOCK_PROBE=fail MOCK_PAPER=none MOCK_CAPS=empty MOCK_OUTCOME=unreachable &
  wait
fi

if [ "$HALF" = all ] || [ "$HALF" = bad ]; then
  run_one bad-healthy-no-a4 healthy 1 "offers no A4" MOCK_PROBE=ok MOCK_PAPER=none MOCK_OUTCOME=completed &
  run_one bad-no-media-invented-paper no-media 1 "offers a concrete paper value" MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=completed &
  run_one bad-refuses-completed refuses-job 1 "expected the refusal to be reported as a failed job" MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=completed &
  run_one bad-offline-probe-answers offline 1 "closes every port on purpose" MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=unreachable &
  # The step records its verdict instead of exiting non-zero, and with no wire instrument in the
  # mock the count is unreadable - so the failure path to assert is the BLOCKED row, not an exit code
  # and not a message. (It used to record PASS here on two empty counts; that was the defect.)
  run_one bad-tls-silent self-signed-tls 0 "self-signed-tls: driven" \
    '"name": "self-signed-tls-verdict", "status": "BLOCKED"' \
    MOCK_PROBE=ok MOCK_CERT=silent MOCK_OUTCOME=completed &
  run_one bad-range-250 out-of-range-values 1 "percentage outside 0..100" MOCK_PROBE=ok MOCK_CAPS=bad MOCK_OUTCOME=completed &
  run_one bad-answers-completed answers-nothing 1 "never answered a single byte" MOCK_PROBE=fail MOCK_PAPER=none MOCK_CAPS=empty MOCK_OUTCOME=completed &
  run_one bad-no-media-disabled no-media 1 "did not open when tapped" MOCK_PROBE=ok MOCK_PAPER=disabled MOCK_OUTCOME=completed &
  run_one bad-no-semantics healthy 1 "the tree was read and carries no usable nodes" MOCK_SEMANTICS=off MOCK_PROBE=ok MOCK_PAPER=concrete MOCK_OUTCOME=completed &
  wait
fi

failures=0
[ -f "$OUT/wrong.txt" ] && failures=$(wc -l < "$OUT/wrong.txt")
echo
echo "self-test ($HALF): $failures wrong expectation(s)"
[ "$failures" -eq 0 ]
