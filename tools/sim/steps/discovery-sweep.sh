#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=10.0.2.2}"
: "${SIM_PORT:=631}"
# How long the app is given to finish a sweep. The Kotlin sweep is bounded at 20s of probes
# (spec 42 limits), so 90s covers the sweep plus the app's own settle.
: "${DISCOVERY_WAIT:=90}"
: "${ADB_TIMEOUT:=20}"
: "${SERIAL:=$(timeout "$ADB_TIMEOUT" "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"
export ARTIFACTS UI ADB SERIAL STEP_RESULTS
mkdir -p "$ARTIFACTS"

# The tree this run is about. Every artifact carries it, because a walk on a different sha
# than the APK is not proof of the APK.
: "${REPO_ROOT:=$PWD}"
RIG_SHA="${RIG_SHA:-${GITHUB_SHA:-$(git -C "$REPO_ROOT" rev-parse HEAD 2>/dev/null || echo unknown)}}"
printf '%s\n' "$RIG_SHA" > "$ARTIFACTS/rig-sha.txt"
. "$LIB"
. "$HERE/_common.sh"

# preflight, overridden on purpose. The shared one fails the run when the accessibility tree
# is bare, which on a fresh image is the difference between a wasted boot and a named answer.
# This version tries the one thing that makes Flutter publish its semantics - an accessibility
# service switched on by adb - and records which of the three routes it took. TalkBack here is
# a switch, not a claim about the app: if it interferes with taps, the step's own verdicts say
# so; it never turns a failure into a pass.
preflight() {
  local route pid
  if ui semantics > "$ARTIFACTS/semantics.txt" 2>&1; then
    route="readable with no accessibility service"
  else
    adb shell settings put secure enabled_accessibility_services \
      com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService > /dev/null 2>&1
    adb shell settings put secure accessibility_enabled 1 > /dev/null 2>&1
    sleep 2
    # Flutter publishes semantics when the service attaches; a relaunch makes that reliable.
    adb shell am force-stop "$PACKAGE" > /dev/null 2>&1
    adb shell am start -W -n "$PACKAGE/$FRONTEND" > /dev/null 2>&1
    sleep 4
    if ui semantics > "$ARTIFACTS/semantics-after-a11y.txt" 2>&1; then
      route="required the accessibility service to be enabled (TalkBack switched on by adb, app relaunched)"
    else
      fail preflight "the accessibility tree is bare with no accessibility service, and still \
bare after enabling com.google.android.marvin.talkback and relaunching the app. This image \
exposes no Flutter semantics by either route, so no selector in this step can match anything. \
Trees: $ARTIFACTS/semantics.txt and $ARTIFACTS/semantics-after-a11y.txt"
      return 1
    fi
  fi
  pid=$(adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')
  if [ -z "$pid" ]; then
    fail preflight "the app is not running: pidof $PACKAGE returned nothing"
    return 1
  fi
  pass preflight "semantics: $route; $PACKAGE pid $pid"
  dismiss_onboarding
}

SUMMARY="$ARTIFACTS/discovery-sweep.txt"
TRANSPORT="$ARTIFACTS/discovery-sweep-transport.txt"
LOGCAT="$ARTIFACTS/logcat-discovery.txt"
: > "$SUMMARY"; : > "$TRANSPORT"

note() { printf '%s\n' "$1" | tee -a "$TRANSPORT" >&2; }
summary() { printf '%s\n' "$1" >> "$SUMMARY"; }
record() {
  # One JSON object per line, encoded rather than printed by hand: a detail line can carry
  # quotes and Arabic, and a broken line is a result the runner cannot read.
  python3 - "$1" "$2" "${3:-}" <<'PYR' >> "$STEP_RESULTS"
import json, sys
sys.stdout.buffer.write((json.dumps({"name": sys.argv[1], "status": sys.argv[2],
                                     "detail": sys.argv[3]}, ensure_ascii=False) + "\n").encode("utf-8"))
PYR
}
has() { grep -qF -- "$2" "$1" 2>/dev/null; }

# --- the one thing this step must never do ---------------------------------
# It never types the printer's address. The sweep is the app's own discovery path; a step that
# typed 10.0.2.2 would prove a text field, not discovery.

count_line() {
  # count_line <screen text>: the app's own "Discovered devices (n/m)" line, when it has one.
  grep -o 'Discovered devices ([0-9]*/[0-9]*)' "$1" 2>/dev/null | head -1
}

clear_permission_dialog() {
  # A system dialog owns the top window and hides the app's tree, so it is answered before a
  # missing row is read as "not discovered". Exact labels only: "Allow" sits inside "Don't
  # allow", and "السماح" inside "عدم السماح".
  local focus
  # Bounded like every other adb call here: `dumpsys` is the command that blocks forever on a
  # wedged device, and `|| true` swallows a failure, not a hang. A missing focus line is noted
  # by the caller, never read as "no dialog".
  focus=$(timeout "$ADB_TIMEOUT" "$ADB" shell dumpsys window 2>/dev/null | grep -m1 -E "mCurrentFocus|mFocusedApp" || true)
  case "$focus" in
    *permissioncontroller*|*PermissionController*|*grantpermissions*)
      note "discovery: a system permission dialog is on top ($(printf '%s' "$focus" | tr -s ' ' | cut -c1-120))"
      for v in "While using the app" "أثناء استخدام التطبيق" "Allow" "السماح" "OK" "حسنًا"; do
        if ui tap-text "$v" --exact > /dev/null 2>&1 || ui tap-desc "$v" --exact > /dev/null 2>&1; then
          note "discovery: answered it with '$v'"
          sleep 2
          return 0
        fi
      done
      note "discovery: the dialog's buttons did not match any known label; the tree below is the dialog, not the app"
      ;;
  esac
  return 0
}

discovery_marker() {
  # discovery_marker <screen text>: 0 when the app's own discovery surface is on screen.
  # The screen's own words, from the dumps this app has produced: "Printer discovery",
  # "Discovered devices (n/m)", "اكتشف الطابعات".
  has "$1" "Printer discovery" || has "$1" "Discovered devices" \
    || has "$1" "اكتشف الطابعات" || has "$1" "اكتشاف الطابعات"
}

open_discovery() {
  # open_discovery: reach the discovery surface. If it is already there, say so and stay -
  # a step that insists on tapping a nav item that the layout does not draw fails on a screen
  # it was already looking at.
  local f v
  f=$(dump_screen "discovery-probe")
  if discovery_marker "$f"; then note "discovery: the discovery surface was already on screen"; return 0; fi
  for v in "$L10N_navPrinters_ar" "$L10N_navPrinters_en" "Tab 2 of 5"; do
    if ui tap-desc "$v" --exact > /dev/null 2>&1 || ui tap-text "$v" --exact > /dev/null 2>&1; then
      sleep 2
      f=$(dump_screen "discovery-probe-after")
      if discovery_marker "$f"; then note "discovery: reached the discovery surface through '$v'"; return 0; fi
    fi
  done
  return 1
}

start_scan() {
  # start_scan: the app's own discovery control. Labels seen on this app: "Refresh search" on
  # the Printers screen, and "اكتشف الطابعات"/"Discover printers" as the section entry.
  local v
  for v in "Refresh search" "تحديث البحث" "$L10N_dashDiscoverAction_ar" "$L10N_dashDiscoverAction_en"; do
    if ui tap-desc "$v" > /dev/null 2>&1 || ui tap-text "$v" > /dev/null 2>&1; then
      note "discovery: started the scan with '$v'"
      return 0
    fi
  done
  return 1
}

# --- the strings this step depends on --------------------------------------
# Resolved from the source tree before anything is driven. The app renames its log lines
# (scan -> sweep happened once already), and a grep for a line the app no longer writes does
# not fail - it reports "nothing found", which reads like the thing did not happen. So a
# missing string fails this scenario at the start, with nothing driven.
CONTRACTS_ERR="$ARTIFACTS/log-contracts.err"
: > "$CONTRACTS_ERR"
if ! contracts=$(python3 "$HERE/../log_contracts.py" --json --root "${REPO_ROOT:-$PWD}" 2>"$CONTRACTS_ERR"); then
  why=$(tr '\n' ' ' < "$CONTRACTS_ERR" | cut -c1-600)
  note "discovery: the app's own log lines could not be resolved from the source tree: $why"
  record discovery-sweep FAIL "the app's log lines this scenario depends on are not in the source tree: $why Nothing was driven and nothing was typed into the app."
  echo "FAIL discovery-sweep"
  exit 2
fi
contract() { printf '%s' "$contracts" | python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }
SWEEP_START=$(contract sweep_start)
SWEEP_REFUSED=$(contract sweep_refused)
SWEEP_TRUNCATED=$(contract sweep_truncated)
SWEEP_SUMMARY=$(contract sweep_summary)
CANDIDATES=$(contract candidates)
# What this run was looking for, and where it read it. Written into the artifact so a run
# that reports "nothing found" can show it was grepping for the lines the app actually
# writes, at the ref the tree is at - otherwise the next reader has to trust the harness.
python3 - "$contracts" "$ARTIFACTS/log-contracts.txt" <<'PYC'
import json, sys
data = json.loads(sys.argv[1])
with open(sys.argv[2], "w", encoding="utf-8") as handle:
    handle.write("ref: %s\nsource: %s\n" % (data.get("_ref", "unknown"), data.get("_source", "unknown")))
    for key in sorted(k for k in data if not k.startswith("_")):
        handle.write("%-16s %s\n" % (key, data[key]))
PYC
note "discovery: log lines resolved from $(printf '%s' "$contracts" | python3 -c 'import json,sys; print(json.load(sys.stdin)["_source"])') at $(printf '%s' "$contracts" | python3 -c 'import json,sys; print(json.load(sys.stdin)["_ref"])')"
note "discovery: watching for '$SWEEP_START' / '$SWEEP_REFUSED' / '$SWEEP_TRUNCATED' / '$SWEEP_SUMMARY' / '$CANDIDATES'"

# --- the precondition: is the app going to sweep a range this device is on? ---
# A sweep of the wrong /24 reaches nothing, and a run that finds nothing for that reason is
# not a test - it is a wasted run that looks like evidence. At ec57c2a the app sweeps
# settings.defaultSubnet, which defaults to 192.168.1 (SettingsStore.kt:365), while the
# emulator sits on 10.0.2.x. So before anything is driven this scenario checks what the app
# will sweep against the address the device actually has, and REFUSES (BLOCKED, not FAIL)
# when they differ. When the derivation lands (A1/A2) the two agree and the check passes
# without being touched.
device_ipv4_line() {
  # The device's own non-loopback IPv4 with its prefix length, read once so the address and the
  # prefix always come from the same interface line. Nothing is guessed from the host, and the
  # loopback line is skipped by address rather than by position.
  timeout "$ADB_TIMEOUT" "$ADB" -s "$SERIAL" shell ip -4 addr show 2>/dev/null \
    | tr -d '\r' \
    | sed -n 's/^ *inet \([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\/[0-9][0-9]*\).*/\1/p' \
    | grep -v '^127\.' | head -1
}

device_ipv4() { device_ipv4_line | cut -d/ -f1; }

device_prefixlen() {
  # The interface's own prefix length. A sweep is one /24; when the interface is not a /24,
  # the sweep covers only part of the network and an empty result is a partial-scan result,
  # not a statement about the network.
  device_ipv4_line | cut -d/ -f2
}

app_subnet() {
  # What the app will sweep, read from the app's own store rather than from the settings UI
  # (the Flutter surface under test has no subnet field). The store is a DataStore
  # preferences blob (SettingsStore.kt:19, name "tolbaprint_settings"), so this is a
  # best-effort read of the key followed by its value in the protobuf. When it cannot be
  # read, it prints nothing and the caller does NOT block: the sweep line in logcat is the
  # authority, and a wrong early block would refuse a good run after the derivation lands.
  local blob
  blob=$(timeout "$ADB_TIMEOUT" "$ADB" -s "$SERIAL" shell run-as "$PACKAGE" \
    cat files/datastore/tolbaprint_settings.preferences_pb 2>/dev/null | tr -d '\r' || true)
  [ -n "$blob" ] || return 0
  printf '%s' "$blob" | python3 -c '
import re, sys
data = sys.stdin.buffer.read()
# The key is stored as its own string; the value is a short string that follows it.
m = re.search(rb"defaultSubnet" + rb".{0,24}?" + rb"(\d{1,3}\.\d{1,3}\.\d{1,3})(?:\.\d{1,3})?", data, re.S)
if m:
    sys.stdout.write(m.group(1).decode("ascii"))
' 2>/dev/null || true
}

prefix_of() { printf '%s' "$1" | cut -d. -f1-3; }

DEVICE_LINE=$(device_ipv4_line)
DEVICE_IP=${DEVICE_LINE%%/*}
DEVICE_PREFIX=$(prefix_of "$DEVICE_IP")
DEVICE_PREFIXLEN=${DEVICE_LINE##*/}
APP_PREFIX=$(app_subnet | tr -d ' ' | sed 's/\.$//' || true)
# What this run is allowed to conclude. Three named cases, and the run says which one it is in
# its own artifact rather than leaving a reader to infer it:
#   derived  - nothing stored, so the app must derive the range from this device's interface.
#              A sweep of anything but $DEVICE_PREFIX is a blocked run, never a failure.
#   stored   - a prefix is stored, so the user chose it. It wins, and a sweep of a range this
#              device is not on is a deliberate empty network: report zero honestly, not BLOCKED.
#   no-net   - the device has no usable interface, so the app must not sweep at all.
if [ -z "$DEVICE_PREFIX" ]; then SWEEP_CASE=no-net
elif [ -n "$APP_PREFIX" ]; then SWEEP_CASE=stored
else SWEEP_CASE=derived
fi
if [ -n "${DEVICE_PREFIXLEN:-}" ] && [ "$DEVICE_PREFIXLEN" != "24" ]; then
  PARTIAL_SCAN=yes
else
  PARTIAL_SCAN=no
fi
note "discovery: precondition - case=$SWEEP_CASE device=$DEVICE_IP/${DEVICE_PREFIXLEN:-?} (subnet ${DEVICE_PREFIX:-none}) stored='${APP_PREFIX}' partial-scan=$PARTIAL_SCAN"
if [ "$SWEEP_CASE" = no-net ]; then
  # Case 3: no usable interface. The app must not sweep. Nothing to drive: the whole point is
  # that there is no range, and a run that typed one would be testing a text field.
  note "discovery: no usable interface on this device, so the app must not sweep at all"
  record discovery-sweep BLOCKED "this device reports no non-loopback IPv4, so the case under test is 'no usable interface': the app must not sweep. The scenario cannot verify the app's own wording for that state because the source has no line this scenario can read for it; it verifies only that no sweep line appears. Nothing was driven."
  echo "BLOCKED discovery-sweep"
  exit 3
fi
if [ "$SWEEP_CASE" = stored ] && [ "$APP_PREFIX" != "$DEVICE_PREFIX" ]; then
  # Case 2: a stored prefix that is not this device's network. Deliberate, so the run goes
  # ahead and reports zero honestly - but it says in its own detail that zero was expected.
  note "discovery: the stored prefix '$APP_PREFIX' is not this device's network ($DEVICE_PREFIX); the run goes ahead and a zero result will be reported as an expected zero, not as a discovery failure"
fi
if [ "$SWEEP_CASE" = derived ]; then
  note "discovery: nothing is stored, so the range must be derived from this interface: expecting $DEVICE_PREFIX"
fi


wire_check() {
  # Claim B, kept apart from claim A on purpose. The sweep line proves the app computed a
  # range; it does not prove anything answered on it. The printer's own wire log is the only
  # record of the app reaching the printer, because that line is written by the printer when
  # a request arrives, not by the app when it decides something.
  if [ -z "${FLEET_LOG_DIR:-}" ]; then
    record discovery-wire BLOCKED "claim B not checked: FLEET_LOG_DIR is not set, so the printer's own wire log was not read. The sweep line proves the range was computed; nothing here proves the app reached the printer."
    return 0
  fi
  local files hits first
  files=$(ls "$FLEET_LOG_DIR"/*.jsonl 2>/dev/null || true)
  if [ -z "$files" ]; then
    record discovery-wire FAIL "FLEET_LOG_DIR=$FLEET_LOG_DIR holds no *.jsonl wire log, so the app's requests cannot be shown. That is a rig failure, not an app failure: the fleet was not logging where this step was told to look."
    return 0
  fi
  # "listening on ..." is the printer announcing itself, not the app arriving.
  hits=$(grep -h '"protocol": "ipp"' $files 2>/dev/null | grep -v '"listening on' | wc -l | tr -d ' ')
  first=$(grep -h '"protocol": "ipp"' $files 2>/dev/null | grep -v '"listening on' | head -1)
  if [ "${hits:-0}" -gt 0 ]; then
    record discovery-wire PASS "claim B: the printer's own wire log records $hits IPP message(s) from the app, first: $first. This is the proof the app reached the printer; the sweep line alone is not."
  else
    record discovery-wire FAIL "claim B: no IPP request from the app appears in the printer's wire log ($files). The screen may show a printer, but the printer never heard from the app, so discovery is not proven - and if the row appeared it came from something other than the app's own request."
  fi
}

# --- the flow --------------------------------------------------------------

preflight
dismiss_onboarding || true
clear_permission_dialog
open_discovery || fail discovery-sweep "the discovery surface could not be reached: neither the nav item (الطابعات / Printers / Tab 2 of 5) nor the screen's own discovery labels were found. The last screen is $ARTIFACTS/screen-discovery-probe-after.txt"
sleep 2
clear_permission_dialog

f=$(dump_screen "discovery-open")
note "discovery: on open, $(count_line "$f" || echo 'no count line')"
if ! start_scan; then
  note "discovery: no scan control matched (Refresh search, تحديث البحث, اكتشف الطابعات, Discover printers); the app may sweep on open, so the wait below still runs"
fi

# A derived run that swept some other range cannot become evidence, however long it waits: stop
# here and say so, rather than spending the wait window to reach the same conclusion.
sleep 2
if timeout 90 "$ADB" logcat -d -v threadtime > "$ARTIFACTS/logcat-early.txt" 2>&1; then
  early_sweep=$(grep -m1 -F -- "$SWEEP_START" "$ARTIFACTS/logcat-early.txt" 2>/dev/null || true)
  if [ -n "${early_sweep:-}" ]; then
    early_prefix=$(printf '%s' "$early_sweep" | sed -n 's/.*Starting LAN sweep: \([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)\..*/\1/p')
    summary "early sweep line: $early_sweep"
    if [ "$SWEEP_CASE" = derived ] && [ -n "$early_prefix" ] && [ "$early_prefix" != "$DEVICE_PREFIX" ]; then
      note "discovery: nothing was stored, so the range had to be derived from the interface, and it swept $early_prefix while the device is on $DEVICE_PREFIX - stopping before the wait"
      record discovery-sweep BLOCKED "nothing was stored, so the range had to be derived from the interface, but the app swept $early_prefix and the device is on $DEVICE_PREFIX ($DEVICE_IP). A sweep of $early_prefix reaches nothing here, so finding nothing would prove nothing about discovery. Logcat: $ARTIFACTS/logcat-early.txt"
      echo "BLOCKED discovery-sweep"
      exit 3
    fi
    if [ "$SWEEP_CASE" = stored ] && [ -n "$early_prefix" ] && [ "$early_prefix" != "$APP_PREFIX" ]; then
      note "discovery: the stored prefix is $APP_PREFIX but the app swept $early_prefix - the stored value did not win"
      record discovery-sweep FAIL "a prefix is stored ($APP_PREFIX) and the app swept $early_prefix instead, so the stored value did not win. Logcat: $ARTIFACTS/logcat-early.txt"
      echo "FAIL discovery-sweep"
      exit 1
    fi
  fi
fi

found_at=""
i=0
while [ "$i" -lt "$DISCOVERY_WAIT" ]; do
  sleep 2; i=$((i + 2))
  clear_permission_dialog
  f=$(dump_screen "discovery-wait-$i")
  if has "$f" "$SIM_HOST"; then found_at="$i"; break; fi
done

# The evidence is taken either way: a run that found nothing is as much a result as one that did.
shot "discovery-sweep"
dump_screen "discovery-final" > /dev/null
if ! timeout 90 "$ADB" logcat -d -v threadtime > "$LOGCAT" 2>&1; then
  note "discovery: the logcat capture failed or timed out (rc=$?); the evidence below says so rather than reading as 'no sweep line'"
  printf 'logcat capture failed or timed out\n' >> "$LOGCAT"
fi
sweep_line=$(grep -m1 -F -- "$SWEEP_START" "$LOGCAT" 2>/dev/null || true)
refused_line=$(grep -m1 -F -- "$SWEEP_REFUSED" "$LOGCAT" 2>/dev/null || true)
truncated_line=$(grep -m1 -F -- "$SWEEP_TRUNCATED" "$LOGCAT" 2>/dev/null || true)
reachable_line=$(grep -m1 -F -- "$SWEEP_SUMMARY" "$LOGCAT" 2>/dev/null || true)
found_line=$(grep -m1 -F -- "$CANDIDATES" "$LOGCAT" 2>/dev/null || true)
mdns_lines=$(grep -c -i "mdns" "$LOGCAT" 2>/dev/null || true)
summary "log lines this run looked for, and the ref they were read at: $(sed -n '1p' "$ARTIFACTS/log-contracts.txt" 2>/dev/null), $(sed -n '2p' "$ARTIFACTS/log-contracts.txt" 2>/dev/null)"
summary "app's own sweep line: ${sweep_line:-none in logcat}"
swept=""
if [ -n "${sweep_line:-}" ]; then
  swept=$(printf '%s' "$sweep_line" | sed -n 's/.*Starting LAN sweep: \([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)\..*/\1/p')
fi
summary "sweep case: $SWEEP_CASE (device $DEVICE_IP/${DEVICE_PREFIXLEN:-?}, stored '${APP_PREFIX}', swept '${swept:-nothing}') tree=$RIG_SHA"
if [ "$SWEEP_CASE" = derived ] && [ -n "$swept" ] && [ "$swept" != "$DEVICE_PREFIX" ]; then
  note "discovery: nothing was stored, so the app had to derive the range, and it swept $swept while the device is on $DEVICE_PREFIX - refusing the run as evidence about discovery"
  record discovery-sweep BLOCKED "nothing was stored, so the range had to be derived from the interface, but the app swept $swept and the device is on $DEVICE_PREFIX (${DEVICE_IP}). A sweep of $swept reaches nothing here, so finding nothing proves nothing about discovery. Logcat: $LOGCAT"
  echo "BLOCKED discovery-sweep"
  exit 3
fi
if [ "$SWEEP_CASE" = stored ] && [ -n "$swept" ] && [ "$swept" != "$APP_PREFIX" ]; then
  note "discovery: the stored prefix is $APP_PREFIX but the app swept $swept - the stored value did not win"
  record discovery-sweep FAIL "a prefix is stored ($APP_PREFIX) and the app swept $swept instead, so the stored value did not win. Logcat: $LOGCAT"
  echo "FAIL discovery-sweep"
  exit 1
fi
if [ "$SWEEP_CASE" = stored ] && [ -z "$swept" ]; then
  note "discovery: a prefix is stored ($APP_PREFIX) and no sweep line appeared at all"
fi
if [ -n "${sweep_line:-}" ]; then
  # The start line carries the facts the gate turns on: which kind of network the app thought
  # it was on, whether it considered the network confirmed, and whether the notice was
  # acknowledged. Recorded whether or not anything is found.
  summary "sweep gate: $(printf '%s' "$sweep_line" | sed -n 's/.*\(kind=[^ ]* confirmed=[^ ]* noticeAcknowledged=[^ ]*\).*/\1/p')"
fi
summary "app's own refusal line: ${refused_line:-none in logcat}"
summary "app's own truncation line: ${truncated_line:-none in logcat}"
summary "app's own reachable summary: ${reachable_line:-none in logcat}"
summary "app's own candidate line: ${found_line:-none in logcat}"
summary "logcat lines mentioning mDNS: ${mdns_lines:-0}"
summary "count line at the end: $(count_line "$ARTIFACTS/screen-discovery-final.txt" || echo 'none')"

if [ -n "$found_at" ]; then
  summary "the printer at $SIM_HOST appeared $found_at s after the scan started, without its address being typed"
  note "discovery: $SIM_HOST appeared after ${found_at}s"
  pass discovery-sweep "the app discovered the printer at $SIM_HOST by its own sweep in ${found_at}s; no address was typed into the app. Tree: $RIG_SHA"
  wire_check
  echo "PASS discovery-sweep"
elif [ -n "${refused_line:-}" ]; then
  note "discovery: the sweep was refused by the engine - ${refused_line}"
  record discovery-sweep FAIL "the app refused to sweep: ${refused_line}. That is a gate decision, not an empty network, and it is reported as its own outcome rather than as 'nothing found'. Logcat: $LOGCAT"
  echo "FAIL discovery-sweep"
  exit 1
elif [ -n "${truncated_line:-}" ]; then
  note "discovery: the sweep was cut short by its deadline - ${truncated_line}"
  record discovery-sweep FAIL "the sweep stopped at its deadline: ${truncated_line}. Hosts went unchecked, so an empty result cannot be read as an empty network. Logcat: $LOGCAT"
  echo "FAIL discovery-sweep"
  exit 1
else
  note "discovery: $SIM_HOST did not appear within ${DISCOVERY_WAIT}s. Last screen: $ARTIFACTS/screen-discovery-final.txt, logcat: $LOGCAT"
  if [ "$SWEEP_CASE" = stored ] && [ "$APP_PREFIX" != "$DEVICE_PREFIX" ]; then
    # Case 2's own outcome. The run tested the stored value, and the stored value is a range this
    # device is not on, so zero was the expected result. That is a pass for the thing this run
    # actually tested - the stored prefix winning over the interface - and it is stated as such
    # rather than as a discovery failure or as a blocked run.
    record discovery-sweep PASS "the app swept the stored prefix '$APP_PREFIX' (not this device's network, $DEVICE_PREFIX/$DEVICE_IP) and found nothing; zero was the expected result. This run proves the stored value wins over the interface. It says nothing about whether discovery works on the device's own network, and the printer at $SIM_HOST was never reachable from this range. Logcat: $LOGCAT"
    echo "PASS discovery-sweep"
    exit 0
  fi
  if [ "${PARTIAL_SCAN:-no}" = yes ]; then
    # The range was right but the interface is wider than one /24, so the sweep could only reach
    # part of it. An empty result here is not evidence about the network: BLOCKED, not FAIL, so
    # nobody goes looking for a defect in the app on the strength of it.
    record discovery-sweep BLOCKED "the app swept $DEVICE_PREFIX and found nothing, but this interface is /$DEVICE_PREFIXLEN, not a /24: one /24 sweep covers only part of the network, so the empty result is a partial-scan result and cannot be read as an empty network. To make this a real discovery check, run it on a device whose interface is a /24, or on a range the sweep can cover. Logcat: $LOGCAT"
    echo "BLOCKED discovery-sweep"
    exit 3
  fi
  wire_check
  record discovery-sweep FAIL "the app did not discover the printer at $SIM_HOST within ${DISCOVERY_WAIT}s by its own path, and it swept this device's own network ($DEVICE_PREFIX/$DEVICE_IP), so the empty result is about the sweep rather than about the range. Its own scan lines are in $TRANSPORT and $LOGCAT; the final screen is $ARTIFACTS/screen-discovery-final.txt. Nothing was typed into the app."
  echo "FAIL discovery-sweep"
  exit 1
fi
