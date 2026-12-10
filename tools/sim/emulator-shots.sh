#!/usr/bin/env bash
# Capture the app's own screens on the emulator: home, printer list, files,
# settings, and the wide layout that exposes the secondary destinations
# (print setup lives there).
#
#   emulator-shots.sh [artifact-dir]
#
# Every tap is derived from the screen size the device reports, so nothing here
# depends on a hardcoded pixel that only fits one emulator profile.
set -uo pipefail

A="${1:-artifacts}"
PKG="com.mtolba.printerhubpro"
mkdir -p "$A"

shot() { adb exec-out screencap -p > "$A/$1.png" 2>/dev/null || true; echo "[shots] $1"; }

SZ=$(adb shell wm size 2>/dev/null | tr -d '\r' | sed 's/.*: //')
W=${SZ%x*}
H=${SZ#*x}
echo "[shots] screen ${W}x${H}"
case "$W" in ''|*[!0-9]*) W=1080; H=1920 ;; esac

# A refused start used to be swallowed here, and the script then photographed the launcher and
# reported success. Fail with the reason instead: no screenshot is better than a wrong one.
if ! adb shell am start -W -n "$PKG/.FlutterFrontendActivity" >/dev/null; then
  echo "[shots] the app did not start: am start refused $PKG/.FlutterFrontendActivity" >&2
  exit 1
fi
sleep 15
shot 01-home

# Four primary tabs on the compact layout, evenly spaced along the bottom bar:
# Home, Printers, Jobs, More. There is no print tab and no files tab any more: printing is the
# Flutter flow every door opens, so the bar has four doors and this divides the width by four.
tap_tab() {
  local idx="$1" name="$2"
  local x=$(( W * (2 * idx + 1) / 8 ))
  adb shell input tap "$x" $(( H - 40 )) >/dev/null 2>&1 || true
  sleep 5
  shot "$name"
}

tap_tab 1 02-printers
tap_tab 2 03-jobs
tap_tab 3 04-more
tap_tab 0 05-home

# A wide layout swaps the bottom bar for a rail plus a secondary destinations
# panel, which is where print setup (the print options screen) is listed.
adb shell settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
adb shell settings put system user_rotation 1 >/dev/null 2>&1 || true
sleep 6
shot 06-wide

adb shell dumpsys activity activities > "$A/activity.txt" 2>/dev/null || true
adb logcat -d > "$A/logcat.txt" 2>/dev/null || true
echo "[shots] done"
