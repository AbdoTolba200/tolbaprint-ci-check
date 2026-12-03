#!/usr/bin/env bash
# Sourced by a steps file. A steps file drives one app flow and records what
# happened; it never decides that a scenario passed on its own.
#
# Selectors first. `ui tap-text "Add printer"` finds the widget by what it says,
# so a layout change does not invalidate the file. A raw coordinate is available
# as tap_xy and refuses to run unless the runner was started with
# --allow-coordinates, because a coordinate is only reproducible on the pinned
# device profile (pixel_5, 1080x2340, 440dpi).
#
# Available: step, shot, record, blocked, adb (already pointed at this run's
# device), ui (the accessibility-tree helper), tap_text, tap_desc, tap_id,
# wait_text, has_text, tap_xy, PACKAGE, ACTIVITY, ARTIFACTS, SIM_HOST, SIM_PORT.

record() {
  # record <name> <PASS|FAIL|BLOCKED> <detail>
  printf '{"name": "%s", "status": "%s", "detail": "%s"}\n' "$1" "$2" "$3" >> "$STEP_RESULTS"
}

shot() {
  # shot <label>: a full screenshot in the artifact directory.
  "$ADB" -s "$SERIAL" exec-out screencap -p > "$ARTIFACTS/$1.png" 2>/dev/null || true
}

adb() {
  "$ADB" -s "$SERIAL" "$@"
}

ui() {
  # ui <action> ...: see runner/ui.py. Exit 3 means nothing matched, 4 means the
  # tree could not be read at all.
  python3 "$UI" "$@"
}

tap_text() { ui tap-text "$1"; }
tap_desc() { ui tap-desc "$1"; }
tap_id()   { ui tap-id "$1"; }
wait_text() { ui wait-text "$1" --timeout "${2:-20}"; }
has_text() { ui has-text "$1"; }
tap_xy()   { ui tap-xy "$1" "$2"; }

step() {
  # step <label> <command...>: screenshot, run with a timeout, screenshot, record.
  local label="$1"; shift
  echo "  step: $label"
  shot "step-$label-before"
  timeout "$STEP_TIMEOUT" "$@" > "$ARTIFACTS/step-$label.log" 2>&1
  local rc=$?
  sleep 2
  shot "step-$label-after"
  if [ $rc -eq 0 ]; then
    record "$label" PASS ""
  elif [ $rc -eq 124 ]; then
    record "$label" FAIL "timed out after ${STEP_TIMEOUT}s"
  elif [ $rc -eq 3 ]; then
    record "$label" FAIL "selector matched nothing, see step-$label.log"
  else
    record "$label" FAIL "exit $rc, see step-$label.log"
  fi
  return $rc
}

blocked() {
  # blocked <reason>: this scenario cannot be driven yet. Never a pass.
  record "drive" BLOCKED "$1"
  echo "BLOCKED: $1"
  exit 0
}
