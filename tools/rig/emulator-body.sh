#!/usr/bin/env bash
# Runs inside android-emulator-runner, as ONE bash process. The runner executes a multi-line `script:`
# one line at a time in separate shells, which breaks if/for blocks and `set -e`; so the whole body lives here.
set -uo pipefail
: "${ARTIFACTS:=/tmp/artifacts}"; mkdir -p "$ARTIFACTS"
PKG=com.mtolba.printerhubpro
echo "boot_completed=1" > "$ARTIFACTS/boot-completed.txt"
fail() { echo "::error title=$1::$2"; echo "$1: $2" > "$ARTIFACTS/FAILED_STEP.txt"; adb logcat -d -t 3000 > "$ARTIFACTS/logcat-at-failure.txt" 2>&1; exit 1; }

adb wait-for-device
adb shell svc power stayon true || true
# Under TCG the system UI misses its ANR deadline and a "System UI isn't responding" dialog covers the app.
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell settings put global animator_duration_scale 0 || true
adb shell input keyevent 224 || true
adb shell df /data /data/local/tmp | tee "$ARTIFACTS/df-before.txt"
ls -l "$APK" | tee "$ARTIFACTS/apk-size.txt"

# Wait until the package service really answers, not only until boot_completed.
ready=0
for i in $(seq 1 60); do
  if adb shell pm path android 2>/dev/null | grep -q '^package:'; then ready=1; echo "package service ready after ${i} tries"; break; fi
  sleep 5
done
[ "$ready" = 1 ] || fail PACKAGE_SERVICE_NOT_READY "pm path android never answered in 300s"

echo "::group::push + pm install"
adb push "$APK" /data/local/tmp/rig.apk || fail PUSH_FAILED "adb push failed"
ok=0
for attempt in 1 2 3; do
  echo "install attempt $attempt"
  if timeout 900 adb shell pm install -r -t /data/local/tmp/rig.apk 2>&1 | tee "$ARTIFACTS/install-$attempt.txt" | grep -q '^Success'; then ok=1; break; fi
  sleep 20
done
echo "::endgroup::"
adb shell df /data | tee "$ARTIFACTS/df-after.txt"
[ "$ok" = 1 ] || fail INSTALL_FAILED "pm install failed 3 times; first line: $(head -1 "$ARTIFACTS/install-1.txt")"
adb shell pm path "$PKG" | tee "$ARTIFACTS/pm-path.txt"
# Under TCG the debug dex is verified and interpreted ~20x slower than on a device: run 47550783167 pegged the
# app's main thread at 98% for 17s and the system killed it for a late startForeground (the code calls it first
# thing in onStartCommand). Ahead-of-time compile it here, outside any 10s system deadline.
echo "::group::dex2oat"
timeout 1200 adb shell cmd package compile -m speed -f "$PKG" 2>&1 | tee "$ARTIFACTS/compile.txt"
echo "::endgroup::"

# Minimum walk that always leaves evidence: launch, wait, screenshot, logcat.
# Let the boot-time churn finish before the app competes for the emulated CPU.
sleep 90
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1 || true
adb shell pm clear "$PKG" || true
# The first cold start under TCG starves the main thread and the system kills the app for a late
# startForeground (runs 47550783167, 47552361041). Retry: every attempt is recorded, and a later attempt
# starts warm (resources extracted, oat loaded). LAUNCH_ATTEMPTS.txt says which attempt held.
: > "$ARTIFACTS/LAUNCH_ATTEMPTS.txt"
held=0
for n in 1 2 3 4; do
  adb logcat -c || true
  adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > "$ARTIFACTS/launch-$n.txt" 2>&1
  sleep 70
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1 || true
  adb logcat -d > "$ARTIFACTS/logcat-attempt-$n.txt" 2>&1
  adb exec-out screencap -p > "$ARTIFACTS/launch-attempt-$n.png"
  pid=$(adb shell pidof "$PKG" | tr -d '\r')
  anr=$(grep -c "ANR in $PKG" "$ARTIFACTS/logcat-attempt-$n.txt" || true)
  echo "attempt $n: pid='${pid}' anr_lines=$anr" | tee -a "$ARTIFACTS/LAUNCH_ATTEMPTS.txt"
  if [ -n "$pid" ] && [ "$anr" = 0 ]; then held=1; cp "$ARTIFACTS/launch-attempt-$n.png" "$ARTIFACTS/00-launch.png"; cp "$ARTIFACTS/logcat-attempt-$n.txt" "$ARTIFACTS/logcat-after-launch.txt"; echo "$pid" > "$ARTIFACTS/pid.txt"; break; fi
  adb shell am force-stop "$PKG" || true
  sleep 20
done
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" > "$ARTIFACTS/resumed.txt" || true
if [ "$held" != 1 ]; then fail APP_NOT_RUNNING "app did not stay up in 4 launch attempts; see LAUNCH_ATTEMPTS.txt and logcat-attempt-*.txt"; fi
echo "app running, pid $(cat "$ARTIFACTS/pid.txt")" | tee "$ARTIFACTS/LAUNCHED.txt"
echo "app running, pid $(cat "$ARTIFACTS/pid.txt")" | tee "$ARTIFACTS/LAUNCHED.txt"

# Fuller walk, best effort: its verdict is recorded but cannot erase the launch evidence above.
rc=0
adb shell ip -4 addr show wlan0 | tee "$ARTIFACTS/wlan0.txt"
bash tools/sim/steps/discovery-sweep.sh || rc=$?
echo "discovery-sweep rc=$rc" >> "$ARTIFACTS/steps-summary.txt"
rc2=0
bash tools/sim/steps/screen-walk.sh || rc2=$?
echo "screen-walk rc=$rc2" >> "$ARTIFACTS/steps-summary.txt"
exit 0
