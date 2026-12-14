#!/usr/bin/env bash
# Helpers for the two arrival-hold scenarios. Sourced after lib.sh and _common.sh; never run alone.
#
# Two instruments, kept apart on purpose:
#   * the recorder (tools/printer-sim/tolbaprint_sim/arrival_wire.py) is the INSTRUMENT. It counts
#     what the app actually put on the wire and it can refuse, so "the job did not go out" is a
#     measurement rather than a reading of the app's own screen;
#   * the app's screen is the WITNESS of what the person was told.
# A step that only had the screen would be trusting the app's account of itself; a step that only
# had the recorder would say nothing about whether the person was told why.
: "${CONTROL_PORT:=}"
: "${WIRE_LOG:=}"
ARRIVAL_SIM_ROOT="${ARRIVAL_SIM_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../../printer-sim" 2>/dev/null && pwd)}"

require_instrument() {
  # require_instrument <step>: BLOCKED, never PASS, when the recorder or its control surface is not
  # there. A hold scenario without the wire instrument cannot tell "did not send" from "we did not
  # look", and a failure would send someone to the app for a rig that is not running.
  local step="$1"
  if [ -z "$CONTROL_PORT" ] || [ -z "$WIRE_LOG" ]; then
    blocked "$step" "the arrival-hold instrument is not wired into this run: CONTROL_PORT='${CONTROL_PORT}' WIRE_LOG='${WIRE_LOG}'. The scenario needs the recorder's control surface and its wire log, so nothing about the hold can be measured here. This is the rig, not the app."
  fi
  if ! control_get /health > /dev/null 2>&1; then
    blocked "$step" "the recorder's control surface on 127.0.0.1:${CONTROL_PORT} did not answer /health, so the outage cannot be scheduled and the wire cannot be read. This is the rig, not the app."
  fi
  if [ ! -f "$WIRE_LOG" ]; then
    blocked "$step" "the wire log ${WIRE_LOG} does not exist yet, so no recorder evidence can be read. This is the rig, not the app."
  fi
}

control_get() {
  # control_get <path>: the control surface's JSON answer, or a non-zero exit.
  python3 - "$CONTROL_PORT" "$1" <<'PY'
import sys, urllib.request
port, path = sys.argv[1], sys.argv[2]
try:
    with urllib.request.urlopen("http://127.0.0.1:%s%s" % (port, path), timeout=15) as answer:
        print(answer.read().decode("utf-8"))
except Exception as exc:                                  # noqa: BLE001 - any failure is a BLOCKED
    print("control GET %s failed: %s" % (path, exc), file=sys.stderr)
    raise SystemExit(3)
PY
}

control_post() {
  # control_post <path>: POST to the control surface, print its answer.
  python3 - "$CONTROL_PORT" "$1" <<'PY'
import sys, urllib.request
port, path = sys.argv[1], sys.argv[2]
request = urllib.request.Request("http://127.0.0.1:%s%s" % (port, path), data=b"", method="POST")
try:
    with urllib.request.urlopen(request, timeout=15) as answer:
        print(answer.read().decode("utf-8"))
except Exception as exc:                                  # noqa: BLE001
    print("control POST %s failed: %s" % (path, exc), file=sys.stderr)
    raise SystemExit(3)
PY
}

print_jobs_received() {
  # print_jobs_received: how many Print-Job requests the device itself was handed. The device's own
  # count, not the app's opinion: null when the device cannot say, which is a BLOCKED, not a zero.
  local answer
  answer=$(control_get /counts) || return 3
  printf '%s' "$answer" | python3 -c 'import json,sys; v=json.load(sys.stdin).get("print_jobs_received"); print("" if v is None else v); raise SystemExit(0 if v is not None else 4)'
}

wire_phase() {
  # wire_phase <before|outage|recovered|refired>: move the recorder's phase and record it.
  control_post "/arrival-link?phase=$1" > /dev/null
}

wire_verdict() {
  # wire_verdict: the recorder's own verdict from its own log, as "STATUS detail".
  ( cd "$ARRIVAL_SIM_ROOT" && PYTHONPATH="$ARRIVAL_SIM_ROOT" python3 -m tolbaprint_sim.arrival_wire "$WIRE_LOG" ) 2>&1
}

arm_time_hold() {
  # arm_time_hold <step> <seconds-ahead>: arm the app's arrival hold on the TIME condition.
  #
  # Route: the hold section is drawn on the Diagnostics screen (arrival_hold_section.dart, used at
  # diagnostics_screen.dart:311). The section offers "انتظر حتى أصل" / "Wait until I arrive", then a
  # condition segment ("وقت" / "Time"), then the time field ("اختر الوقت" / "Pick a time").
  #
  # This route is the part of the file that has NOT been run against a device. Every step either
  # finds the app's own words or returns 1, and both callers turn that into BLOCKED with the screens
  # it visited - so a wrong route can never read as a hold that held. The picker's own buttons are
  # Flutter's Material strings ("OK", "Switch to text input mode"), which the selector checker lists
  # as unchecked rather than as the app's.
  local step="$1" seconds="${2:-30}" want
  tap_label "$step" "التشخيص" "Diagnostics" "the Diagnostics destination" || return 1
  sleep 2
  if ! tap_scrolling "انتظر حتى أصل" "Wait until I arrive"; then
    dump_screen "$step-hold-section" > /dev/null 2>&1 || true
    return 1
  fi
  sleep 1
  if ! tap_scrolling "وقت" "Time"; then
    dump_screen "$step-hold-time" > /dev/null 2>&1 || true
    return 1
  fi
  sleep 1
  tap_scrolling "اختر الوقت" "Pick a time" || { dump_screen "$step-hold-field" > /dev/null 2>&1; return 1; }
  sleep 1
  # The Material picker opens on its dial. Switch it to text entry and type the time; a dial drag is
  # not reproducible, and a time typed as text is the same value the dial would produce.
  ui tap-desc "Switch to text input mode" > /dev/null 2>&1 \
    || ui tap-desc "التبديل إلى وضع إدخال النص" > /dev/null 2>&1 || true
  sleep 1
  want=$(python3 -c 'import time; print(time.strftime("%H:%M", time.localtime(time.time()+%d)))' "$seconds")
  adb shell input text "${want/:/}" > /dev/null 2>&1 || true
  sleep 1
  ui tap-text "OK" > /dev/null 2>&1 || ui tap-text "حسنًا" > /dev/null 2>&1 || true
  sleep 1
  # The confirmation is the app's own words, not the picker's: a hold that was not taken says so.
  if tap_scrolling "تعليق المهمة" "Hold the job"; then
    sleep 2
  fi
  dump_screen "$step-hold-armed" > /dev/null 2>&1 || true
  if grep -qF "لم يقبل المحرك التعليق" "$ARTIFACTS/ui-$step-hold-armed.selectors.txt" 2>/dev/null \
     || grep -qF "The host did not take the hold" "$ARTIFACTS/ui-$step-hold-armed.selectors.txt" 2>/dev/null; then
    return 1
  fi
  grep -qE "معلّقة حتى|Held until" "$ARTIFACTS/ui-$step-hold-armed.selectors.txt" 2>/dev/null
}
