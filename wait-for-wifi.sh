#!/usr/bin/env bash
# Executed before package installation, only on this job's disposable Android emulator.
set -euo pipefail
[[ "$ANDROID_SERIAL" == emulator-5554 ]]
actual=$(adb emu avd name | tr -d '\r' | head -1)
[[ "$actual" == WS02P1128_* ]]
grep -Fxq "$actual" "$RUN/accel/name.txt"
adb shell 'getprop qemu.sf.back_camera_hal; wm size; wm density'
adb shell 'svc data disable; svc wifi enable'
for i in {1..60}; do
  route=$(adb shell 'ip -4 route get 10.0.2.2' 2>&1 || true)
  echo "$route"
  if [[ "$route" == *'dev wlan0'* && "$route" == *'src 10.0.2.16'* ]]; then
    adb shell 'ip -4 addr show wlan0; service check package; service check input'
    exit 0
  fi
  if [[ "$i" == 20 ]]; then adb shell 'svc wifi disable; sleep 2; svc wifi enable'; fi
  sleep 2
done
exit 2
