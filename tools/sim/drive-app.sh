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
#     SIM_DEVICE_HOST (default 127.0.0.1 - where the RUNNER itself reaches the device)
#   Otherwise this script only launches the app and says so. It never invents a
#   tap: a wrong coordinate that happens to open the right screen once is worse
#   than no step at all, because the next run looks like a regression.
#
# Write a steps file from what the screenshots actually show, one file per
# scenario, then flip the workflow to mode=assert.
set -uo pipefail

SCENARIO="${1:?scenario key required}"
# Diagnostic mode fails closed at the boundary: the workflow sets PREFLIGHT_MODE=1 and a stop token,
# and a missing or unknown token stops the run here rather than walking on into a print. This is the
# only place the environment crosses into the scenario, so it is the only place worth checking.
if [ "${PREFLIGHT_MODE:-}" = "1" ]; then
  case "${PREFLIGHT_STOP:-}" in
    test-connection|copies) echo "preflight: diagnostic mode, stopping at '${PREFLIGHT_STOP}'" ;;
    "") echo "preflight: diagnostic mode with no PREFLIGHT_STOP - refusing to run the walk"; exit 7 ;;
    *)  echo "preflight: diagnostic mode with unknown PREFLIGHT_STOP='${PREFLIGHT_STOP}' - refusing"; exit 7 ;;
  esac
fi
ARTIFACTS="${2:-artifacts}"
PACKAGE="com.mtolba.printerhubpro"
HERE="$(cd "$(dirname "$0")" && pwd)"
export SIM_HOST="${SIM_HOST:-10.0.2.2}"
export SIM_PORT="${SIM_PORT:-631}"
# Two addresses, because there are two readers. SIM_HOST is what the app is told: 10.0.2.2 is the
# host's loopback as the EMULATOR sees it, and only the emulator can use it. The runner reading the
# device back itself has to use its own loopback. Gate run 48218091749 passed SIM_HOST to
# device-state.py, so all 150 polls of the device column read "no answer (timed out)" while the same
# device was answering the app - a column that cannot answer is not evidence about the printer.
export SIM_DEVICE_HOST="${SIM_DEVICE_HOST:-127.0.0.1}"
export SIM_SCENARIO="$SCENARIO"

mkdir -p "$ARTIFACTS"

# A clean directory before every scenario, so a picture in the zip is a picture from this run.
# Without this, a capture left by an earlier attempt at the same scenario sits beside this one
# under the name the manifest looks for, and a row closes on a screen this run never reached.
# The gate does not check timestamps and should not have to: it reads a directory that is clean.
find "$ARTIFACTS" -maxdepth 1 -name '*.png' -delete 2>/dev/null || true
rm -f "$ARTIFACTS"/steps.jsonl "$ARTIFACTS"/logcat-stream.txt "$ARTIFACTS"/logcat-stream-tail.txt 2>/dev/null || true

# Memory stream (temp-repo CI diagnostic): the workflow starts tools/sim/memlog.sh before the
# emulator boots, writing MEMLOG_STREAM. It used to be tailed into this step's stdout so the samples
# survived a runner kill in the job log, and by run 49208258003 that had made artifacts/drive.log
# 54 305 lines: a sample every 2 s of free(1), ps, ss and /proc, interleaved with the steps' own
# output until the harness could no longer be read in it - the run's per-look records and the step
# that found the control were both buried. The samples still go to MEMLOG_STREAM and that file is
# uploaded with the artifacts, so nothing is lost by not mirroring them here.
MEMLOG_STREAM="${MEMLOG_STREAM:-$ARTIFACTS/memlog-stream.txt}"

say() { echo "[drive-app] $*"; }

step() {
  # step <label> <command...>: a screenshot before and after each action, so a
  # failure is visible as a picture and not as a guess.
  local label="$1"; shift
  say "$label"
  timeout 20 adb exec-out screencap -p > "$ARTIFACTS/step-$(date +%H%M%S)-$label.png" 2>/dev/null || true
  "$@"
  sleep 2
  timeout 20 adb exec-out screencap -p > "$ARTIFACTS/step-$(date +%H%M%S)-$label-after.png" 2>/dev/null || true
}

# The launcher activity is FlutterFrontendActivity, not MainActivity: the manifest puts
# MAIN/LAUNCHER on the Flutter shell and MainActivity carries only the VIEW filters. Starting
# the wrong one gives a screen tree the steps files were not written for, which reads as a
# missing selector three steps later instead of as "the app is not up".
require_app() {
  # Bounded wait, then a failure with a reason. Never a silent continue.
  local waited=0
  while [ "$waited" -lt 60 ]; do
    if timeout 10 adb shell pidof "$PACKAGE" >/dev/null 2>&1; then
      say "the app is up (pid $(timeout 10 adb shell pidof "$PACKAGE" | tr -d '\r'))"
      return 0
    fi
    if [ "$waited" -eq 0 ]; then
      say "the app is not running; launching $PACKAGE/.FlutterFrontendActivity"
      timeout 30 adb shell am start -W -n "$PACKAGE/.FlutterFrontendActivity" 2>&1 | sed 's/^/[am] /' || true
    fi
    sleep 5
    waited=$((waited + 5))
  done
  say "FAIL: the app never came up - pidof was empty for 60s after launching .FlutterFrontendActivity"
  say "      the launch output above is the only evidence; a crash here means logcat, not this script"
  return 1
}

require_app || exit 3

STEPS="$HERE/steps/$SCENARIO.sh"
if [ -f "$STEPS" ]; then
  say "running $STEPS against $SIM_HOST:$SIM_PORT"
  # Temp CI diagnostic: the hog is this shell, spinning with no I/O and no
  # children; xtrace to fd1 (fd2 is /dev/null under the emulator runner) so the
  # job log names the exact line. Not for upstream.
  exec 9>&1
  BASH_XTRACEFD=9
  PS4='+${BASH_SOURCE##*/}:${LINENO}: '
  # shellcheck disable=SC1090
  . "$STEPS"
  say "steps finished"
  exit 0
fi

say "no steps file at $STEPS: the app was launched but not driven."
say "The app is up; the printer is at $SIM_HOST:$SIM_PORT for scenario $SCENARIO."
say "Take the screenshots, write the steps file, then re-run with mode=assert."
exit 3
