#!/usr/bin/env bash
# Drive the app to the simulated printer, then leave evidence behind.
#
#   drive-app.sh <scenario> <artifact-dir>
#
# The printer is reachable from the emulator at 10.0.2.2 (the host's loopback),
# so nothing here depends on mDNS or on subnet scanning: the app is pointed at
# the address directly wherever the flow allows it.
#
# HOW THE APP IS DRIVEN
#   If tools/sim/steps/<scenario>.sh exists, it runs with two variables set:
#     SIM_HOST  (default 10.0.2.2)
#     SIM_PORT  (the scenario's IPP port, default 631)
#   Otherwise this script only launches the app and says so. It never invents a
#   tap: a wrong coordinate that happens to open the right screen once is worse
#   than no step at all, because the next run looks like a regression.
#
# Write a steps file from what the screenshots actually show, one file per
# scenario, then flip the workflow to mode=assert.
set -uo pipefail

SCENARIO="${1:?scenario key required}"
ARTIFACTS="${2:-artifacts}"
PACKAGE="com.mtolba.printerhubpro"
HERE="$(cd "$(dirname "$0")" && pwd)"
export SIM_HOST="${SIM_HOST:-10.0.2.2}"
export SIM_PORT="${SIM_PORT:-631}"
export SIM_SCENARIO="$SCENARIO"

mkdir -p "$ARTIFACTS"

# Memory stream (temp-repo CI diagnostic): the workflow starts tools/sim/memlog.sh
# before the emulator boots, writing MEMLOG_STREAM. Tail it into this step's stdout
# so samples up to a runner kill survive in the job log (a file artifact would not).
MEMLOG_STREAM="${MEMLOG_STREAM:-$ARTIFACTS/memlog-stream.txt}"
TAIL_PID=""
if [ -f "$MEMLOG_STREAM" ]; then
  tail -n +1 -f "$MEMLOG_STREAM" &
  TAIL_PID=$!
fi
trap 'if [ -n "$TAIL_PID" ]; then kill "$TAIL_PID" 2>/dev/null || true; fi' EXIT

say() { echo "[drive-app] $*"; }

step() {
  # step <label> <command...>: a screenshot before and after each action, so a
  # failure is visible as a picture and not as a guess.
  local label="$1"; shift
  say "$label"
  adb exec-out screencap -p > "$ARTIFACTS/step-$(date +%H%M%S)-$label.png" 2>/dev/null || true
  "$@"
  sleep 2
  adb exec-out screencap -p > "$ARTIFACTS/step-$(date +%H%M%S)-$label-after.png" 2>/dev/null || true
}

if ! adb shell pidof "$PACKAGE" >/dev/null 2>&1; then
  say "launching $PACKAGE"
  adb shell am start -W -n "$PACKAGE/.MainActivity" || true
  sleep 6
fi

STEPS="$HERE/steps/$SCENARIO.sh"
if [ -f "$STEPS" ]; then
  say "running $STEPS against $SIM_HOST:$SIM_PORT"
  # Temp CI diagnostic: the hog is this shell, spinning with no I/O and no
  # children; xtrace to fd1 (fd2 is /dev/null under the emulator runner) so the
  # job log names the exact line. Not for upstream.
  exec 9>&1
  BASH_XTRACEFD=9
  PS4='+${BASH_SOURCE##*/}:${LINENO}: '
  set -x
  # shellcheck disable=SC1090
  . "$STEPS"
  say "steps finished"
  exit 0
fi

say "no steps file at $STEPS: the app was launched but not driven."
say "The app is up; the printer is at $SIM_HOST:$SIM_PORT for scenario $SCENARIO."
say "Take the screenshots, write the steps file, then re-run with mode=assert."
exit 3
