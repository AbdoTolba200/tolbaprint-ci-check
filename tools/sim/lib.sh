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

# --- selectors by l10n key ---------------------------------------------------
# A step names the key the app uses; the words come from the ARB files the app itself builds from
# (tools/sim/l10n.py). The step files used to carry the words, so a label change in the app left the
# harness waiting for words nothing renders any more - a harness defect that read as an app finding.
#
# A key that is missing, empty or templated stops the step with exit 78 and says so, and the
# registry below is loaded once when this file is sourced: a selector is never an empty string,
# because an empty selector matches nothing and the step would report a control the app draws.
L10N_PY="${L10N_PY:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/l10n.py}"
declare -A _L10N_CACHE_AR=() _L10N_CACHE_EN=()

_l10n_get() {
  # _l10n_get <ar|en> <key>: the app's string for this key, or a non-zero exit and no output.
  # Cached per process: a step re-reads the same few keys in a polling loop and must not fork
  # python on every poll.
  local lang="$1" key="$2" value rc
  local -n cache="_L10N_CACHE_${lang^^}"
  if [ -n "${cache[$key]+set}" ]; then printf '%s' "${cache[$key]}"; return 0; fi
  value=$(python3 "$L10N_PY" "$lang" "$key" 2>/dev/null); rc=$?
  if [ "$rc" -ne 0 ] || [ -z "$value" ]; then return "$([ "$rc" -ne 0 ] && printf '%s' "$rc" || printf 1)"; fi
  cache[$key]="$value"
  printf '%s' "$value"
}

l10n_ar() { _l10n_get ar "$1"; }
l10n_en() { _l10n_get en "$1"; }

_l10n_die() {
  # _l10n_die <key> <lang> <resolver's own words>: stop the harness, loudly.
  # Not an app result: a run that said "the control is missing" because a key did not resolve
  # would send someone looking for an app defect that is not there.
  printf 'harness error: l10n key %s (%s) does not resolve: %s\n' "$1" "$2" "$3" >&2
  printf 'harness error: fix the key or the ARB file it comes from and rerun; this is the harness, not the app.\n' >&2
  exit 78
}

_l10n_assign() {
  # _l10n_assign <varname> <ar|en> <key>: set the variable in this shell, or stop the harness.
  # printf -v, not a command substitution, so a failure here can end the step instead of leaving
  # an empty selector behind.
  local var="$1" lang="$2" key="$3" out rc
  local -n cache="_L10N_CACHE_${lang^^}"
  out=$(python3 "$L10N_PY" "$lang" "$key" 2>&1); rc=$?
  if [ "$rc" -ne 0 ]; then _l10n_die "$key" "$lang" "$out"; fi
  if [ -z "$out" ]; then _l10n_die "$key" "$lang" "the resolver returned nothing"; fi
  cache[$key]="$out"
  printf -v "$var" '%s' "$out"
}

_l10n_assign_prefix() {
  # _l10n_assign_prefix <varname> <ar|en> <key> <words>: the first <words> words of the app's
  # string. The absence assertions want a shorter selector - "this completed job must not also
  # show a failure line" - and the words are still the app's; only the count is the harness's,
  # and it is stated at the call.
  local var="$1" lang="$2" key="$3" words="$4" out rc
  out=$(python3 "$L10N_PY" prefix "$key" --lang "$lang" --words "$words" 2>&1); rc=$?
  if [ "$rc" -ne 0 ]; then _l10n_die "$key" "$lang" "$out"; fi
  if [ -z "$out" ]; then _l10n_die "$key" "$lang" "the resolver returned nothing"; fi
  printf -v "$var" '%s' "$out"
}

_l10n_load_registry() {
  # Resolve every registered key in one python start (not one per selector) and assign it in this
  # shell. printf -v, not eval: the values are the app's strings and go nowhere near a parser.
  local out rc var value
  out=$(python3 "$L10N_PY" emit --keys "${_L10N_REGISTRY[@]}" 2>&1); rc=$?
  if [ "$rc" -ne 0 ]; then _l10n_die "(registry)" "ar+en" "$out"; fi
  if [ -z "$out" ]; then _l10n_die "(registry)" "ar+en" "the resolver returned nothing"; fi
  while IFS=$'\t' read -r var value; do
    [ -n "$var" ] || continue
    printf -v "$var" '%s' "$value"
  done <<< "$out"
}

# >>> l10n registry
# Every key the step files name, resolved from flutter_ui/lib/l10n/app_{ar,en}.arb when
# this file is sourced, so a step reads the app's own words and never a copy of them.
# Generated by tools/sim/l10n-registry.py --write from the $L10N_<key>_<lang> references
# in tools/sim/steps/*.sh; tools/sim/check-step-strings.py fails when this list and the
# steps disagree, or when a key here is missing, empty or a template.
declare -a _L10N_REGISTRY=(
  aboutTitle
  alertsTitle
  confirmStartPrint
  confirmTitle
  dashDiscoverAction
  dashEmptyPrintersTitle
  detailsCapabilitiesTitle
  detailsTabCapabilities
  diagTitle
  friendlyNameLabel
  helpTitle
  hostLabel
  jobHistoryTitle
  manualAddSave
  manualAddTitle
  navAbout
  navAlerts
  navDiagnostics
  navDiscovery
  navFiles
  navHelp
  navHome
  navJobs
  navManualAdd
  navPresets
  navPreview
  navPrintConfirm
  navPrintSetup
  navPrinterDetails
  navPrinters
  navSavedPrinters
  navSettings
  navWebService
  portLabel
  presetsScreenTitle
  previewContinueToPrint
  previewTitle
  savedTitle
  settingsTitle
  setupConfirmPrint
  setupPaperSize
  setupPaperSource
  sourceContinuePreview
  sourceTitle
  testConnection
  webServiceTitle
)
_l10n_load_registry
# <<< l10n registry

# The step indicators two screens lead with: "الخطوة 5:" / "Step 5:" on the confirmation screen and
# "الخطوة 1:" / "Step 1:" on the source screen. The app renumbered the confirmation step 5 -> 4 -> 5
# in one afternoon and each renumbering was a hand-edit of four harness files; two words of the
# app's own confirmTitle and sourceTitle follow the ARB instead. The preview screen's "Step 2 of 5"
# is built in code (see _common.sh, enter_print_flow) and is not an l10n string, so it stays literal.
_l10n_assign_prefix CONFIRM_STEP_AR ar confirmTitle 2
_l10n_assign_prefix CONFIRM_STEP_EN en confirmTitle 2
_l10n_assign_prefix SOURCE_STEP_AR ar sourceTitle 2
_l10n_assign_prefix SOURCE_STEP_EN en sourceTitle 2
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
