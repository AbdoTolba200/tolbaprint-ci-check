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
# device), adb_long (same, for a command that legitimately takes minutes),
# ui (the accessibility-tree helper), tap_text, tap_desc, tap_id,
# wait_text, has_text, tap_xy, PACKAGE, ACTIVITY, ARTIFACTS, SIM_HOST, SIM_PORT.
#
# Every adb call is bounded. A wedged device must not be able to hang a screenshot, a tap
# or a capture inside this library, because that hangs every scenario, not one - and it
# hangs it silently, after the scenario's own checks have already reported. `timeout`
# returns 124 on a hang, which every caller here already treats as a failure.

record() {
  # record <name> <PASS|FAIL|BLOCKED> <detail>
  #
  # The result file is JSON Lines, one object per line, and sim_runner skips a line it
  # cannot parse (`json.loads` fails, `continue`). So a detail carrying a double quote
  # used to delete its own record: a step that failed with "the probe did not respond"
  # in its message produced no result at all, and the scenario ended as "the steps file
  # recorded no result" with the real reason gone. Escape the three fields before they
  # are written, so every line stays one object whatever a step writes.
  printf '{"name": "%s", "status": "%s", "detail": "%s"}\n' \
      "$(_json_escape "$1")" "$(_json_escape "$2")" "$(_json_escape "$3")" \
      >> "$STEP_RESULTS"
}

_json_escape() {
  # _json_escape <text>: backslash, quote and the control characters JSON forbids.
  # Pure bash on purpose: record() must not need a subprocess, and this file is sourced
  # on a device where every fork costs time.
  local text="$1"
  text=${text//\\/\\\\}
  text=${text//\"/\\\"}
  text=${text//$'\n'/\\n}
  text=${text//$'\r'/\\r}
  text=${text//$'\t'/\\t}
  printf '%s' "$text"
}

: "${ADB_TIMEOUT:=20}"
: "${ADB_LONG_TIMEOUT:=120}"

# record() writes here. Five step files export it themselves; the other thirteen scenario steps
# never did, and under `set -u` the first record() killed the step with
# "STEP_RESULTS: unbound variable" - so thirteen scenarios failed as harness errors with no verdict
# about the app at all, and the one line that said why was buried under a qemu process dump. A
# default here means a step file that forgets the export loses nothing.
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"

shot() {
  # shot <label>: a full screenshot in the artifact directory. Bounded like every other adb
  # call: a wedged device leaves a missing file and a 124, not a scenario that never ends.
  timeout "$ADB_TIMEOUT" "$ADB" -s "$SERIAL" exec-out screencap -p > "$ARTIFACTS/$1.png" 2>/dev/null || true
}

adb() {
  # Bounded. A tap or a dump that does not answer in $ADB_TIMEOUT seconds is a wedged
  # device, not a slow one.
  timeout "$ADB_TIMEOUT" "$ADB" -s "$SERIAL" "$@"
}

adb_long() {
  # For a command that legitimately takes longer than a tap: a full logcat dump, an
  # install, a pull. Still bounded - "long" is 120 seconds, not forever.
  timeout "$ADB_LONG_TIMEOUT" "$ADB" -s "$SERIAL" "$@"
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
# Exact-match variant: the screen subtitle "Enter an IP or hostname, protocol and port" contains the
# words of the field label, so a substring check cannot tell a named field from a mention of it.
has_text_exact() { ui has-text "$1" --exact; }
tap_xy()   { ui tap-xy "$1" "$2"; }
tap_class() { ui tap-class "$1" --index "${2:-0}"; }
has_class() { ui has-class "$1" --index "${2:-0}"; }

screen_size() {
  # screen_size: "<width> <height>" of the display as it is now.
  #
  # `wm size` prints the panel's own size and, when the rig has resized the display, a second
  # "Override size:" line - and the override is what the app renders in and what uiautomator reports.
  # This read the physical line only, so on the phone window (use_phone_window sets 1080x1920) every
  # percentage-based swipe in the harness was computed against the panel's 320x640: three times too
  # short, and in the wrong part of the screen. That is why nine swipes on the preview moved nothing
  # (gate run 48173072327) while the step blamed the fold, and why its failure line said "this
  # 320x640 screen" about a 1080x1920 window.
  local out override physical
  out=$(adb shell wm size 2>/dev/null | tr -d '\r')
  override=$(printf '%s\n' "$out" | sed -n 's/.*Override size: \([0-9]*x[0-9]*\).*/\1/p' | head -1)
  physical=$(printf '%s\n' "$out" | sed -n 's/.*Physical size: \([0-9]*x[0-9]*\).*/\1/p' | head -1)
  [ -n "${override:-}" ] || override="$physical"
  printf '%s' "$override" | tr 'x' ' '
}

swipe_up_in_sheet() {
  # swipe_up_in_sheet <times>: bring rows below the fold of a bottom sheet into view.
  #
  # This is the one gesture in the harness that uses coordinates, and it has to: the
  # accessibility tree only ever shows what is on screen, so a row scrolled out of view has no
  # node to select and there is no scroll action to name. Run 42 measured the cost of not
  # having it - the All sections sheet opened, showed six of its fourteen rows, and Manual add
  # is the eleventh, so the step failed looking for a row that was one swipe away.
  #
  # The numbers are fractions of the size the device reports, inside the lower part of the
  # screen where a modal bottom sheet sits, so the same step works on any profile the rig runs.
  # Returns 1 (and swipes nothing) if the device does not report a size.
  local times="${1:-1}" w h x y_from y_to i
  read -r w h <<< "$(screen_size)"
  if [ -z "${w:-}" ] || [ -z "${h:-}" ]; then return 1; fi
  x=$((w / 2))
  y_from=$((h * 88 / 100))
  y_to=$((h * 40 / 100))
  for ((i = 0; i < times; i++)); do
    adb shell input swipe "$x" "$y_from" "$x" "$y_to" 260 > /dev/null 2>&1 || true
    sleep 1
  done
  return 0
}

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
