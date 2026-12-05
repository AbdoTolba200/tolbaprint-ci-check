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
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
: "${STEP_RESULTS:=$ARTIFACTS/steps.jsonl}"
export ARTIFACTS UI ADB SERIAL STEP_RESULTS
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"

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
  focus=$(adb shell dumpsys window 2>/dev/null | grep -m1 -E "mCurrentFocus|mFocusedApp" || true)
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
  for v in "الطابعات" "Printers" "Tab 2 of 5"; do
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
  for v in "Refresh search" "تحديث البحث" "اكتشف الطابعات" "Discover printers"; do
    if ui tap-desc "$v" > /dev/null 2>&1 || ui tap-text "$v" > /dev/null 2>&1; then
      note "discovery: started the scan with '$v'"
      return 0
    fi
  done
  return 1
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
adb logcat -d -v threadtime > "$LOGCAT" 2>&1 || true
sweep_line=$(grep -m1 "Starting LAN scan" "$LOGCAT" 2>/dev/null || true)
found_line=$(grep -m1 "LAN scan found" "$LOGCAT" 2>/dev/null || true)
mdns_lines=$(grep -c -i "mdns" "$LOGCAT" 2>/dev/null || true)
summary "app's own scan line: ${sweep_line:-none in logcat}"
summary "app's own result line: ${found_line:-none in logcat}"
summary "logcat lines mentioning mDNS: ${mdns_lines:-0}"
summary "count line at the end: $(count_line "$ARTIFACTS/screen-discovery-final.txt" || echo 'none')"

if [ -n "$found_at" ]; then
  summary "the printer at $SIM_HOST appeared $found_at s after the scan started, without its address being typed"
  note "discovery: $SIM_HOST appeared after ${found_at}s"
  pass discovery-sweep "the app discovered the printer at $SIM_HOST by its own sweep in ${found_at}s; no address was typed into the app"
  echo "PASS discovery-sweep"
else
  note "discovery: $SIM_HOST did not appear within ${DISCOVERY_WAIT}s. Last screen: $ARTIFACTS/screen-discovery-final.txt, logcat: $LOGCAT"
  record discovery-sweep FAIL "the app did not discover the printer at $SIM_HOST within ${DISCOVERY_WAIT}s by its own path. Its own scan lines are in $TRANSPORT and $LOGCAT; the final screen is $ARTIFACTS/screen-discovery-final.txt. Nothing was typed into the app."
  echo "FAIL discovery-sweep"
  exit 1
fi
