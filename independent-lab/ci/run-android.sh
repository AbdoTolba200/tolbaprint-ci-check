#!/usr/bin/env bash
set -euo pipefail
OUT=independent-lab/evidence/android
APK=apk-public/app-debug-a604742a-x86_64-green.apk
mkdir -p "$OUT"
# All app-derived stdout goes to encrypted evidence only. No APK or screenshots are publicly uploaded.
exec > "$OUT/runner.log" 2>&1
adb devices -l > "$OUT/devices.txt"
adb shell getprop sys.boot_completed > "$OUT/boot.txt"
adb shell getprop ro.build.version.sdk > "$OUT/api.txt"
adb shell getprop ro.product.cpu.abi > "$OUT/abi.txt"
sha256sum "$APK" > "$OUT/apk-sha256.txt"
adb install -t "$APK" > "$OUT/install.txt"
BASE=$(adb shell pm path com.mtolba.printerhubpro | tr -d '\r' | sed -n 's/^package:\(.*base.apk\)$/\1/p' | head -1)
test -n "$BASE"
adb pull "$BASE" "$RUNNER_TEMP/installed-base.apk" > "$OUT/pull-installed.txt"
sha256sum "$RUNNER_TEMP/installed-base.apk" > "$OUT/installed-apk-sha256.txt"
cmp "$APK" "$RUNNER_TEMP/installed-base.apk"
rm -f "$RUNNER_TEMP/installed-base.apk"
adb shell monkey -p com.mtolba.printerhubpro -c android.intent.category.LAUNCHER 1 > "$OUT/launch.txt"
sleep 15
adb exec-out screencap -p > "$OUT/initial.png"
adb logcat -d -t 1000 > "$OUT/initial.log"
adb shell wm size 1280x800
adb shell wm density 160
sleep 5
# Prior exact PDF Print-Job, dropped reply, same-name previews and SNMP
# diagnostics are independently verified. Test explicit mixed Arabic page selection, copies and duplex.
overall=0
for mode in alternative-incompatible alternative-compatible; do
  adb shell pm clear com.mtolba.printerhubpro > "$OUT/reset-for-lifecycle-$mode.txt"
  adb shell monkey -p com.mtolba.printerhubpro -c android.intent.category.LAUNCHER 1 > "$OUT/relaunch-lifecycle-$mode.txt"
  # On this disposable emulator only, ensure the synthetic Wi-Fi is enabled.
  adb shell svc wifi enable
  sleep 45
  adb shell cmd wifi status > "$OUT/wifi-$mode.txt" || true
  if [[ "$mode" == state-sweep ]]; then
    case_dir="$OUT/STATE-SWEEP"; mode_args=(--state-sweep)
  elif [[ "$mode" == v3-required ]]; then
    case_dir="$OUT/SNMP-DIAGNOSTICS-V3-REQUIRED"; mode_args=(--snmp-mode v3-required)
  elif [[ "$mode" == raw-unknown ]]; then
    case_dir="$OUT/RAW-UNKNOWN"; mode_args=(--raw-unknown)
  elif [[ "$mode" == pcl || "$mode" == ps ]]; then
    case_dir="$OUT/FORMAT-${mode^^}"; mode_args=(--format-mode "$mode")
  else
    case_dir="$OUT/LIFECYCLE-${mode^^}"; mode_args=(--lifecycle "$mode")
  fi
  python independent-lab/src/ipp_app_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$case_dir" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695 "${mode_args[@]}"
  adb logcat -d -t 1000 > "$OUT/after-lifecycle-$mode.log"
  if ! python - "$case_dir/result.json" <<'PY4'
import sys,json
r=json.load(open(sys.argv[1]))
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY4
  then overall=1; fi
done
# D06: actual Android registered PrintService visibility and Settings
# screen, not a full Android system print journey. Do not enable or
# configure unrelated print services or send a document.
adb shell cmd package query-services --brief --user 0 -a android.printservice.PrintService -p com.mtolba.printerhubpro > "$OUT/d06-printservice-query.txt" 2>&1 || true
adb shell am start -a android.settings.ACTION_PRINT_SETTINGS > "$OUT/d06-print-settings-start.txt" 2>&1 || true
sleep 4
adb exec-out screencap -p > "$OUT/d06-print-settings.png"
adb shell uiautomator dump /data/local/tmp/tolba-lab-d06.xml > "$OUT/d06-print-settings-dump.txt" 2>&1 || true
adb shell cat /data/local/tmp/tolba-lab-d06.xml > "$OUT/d06-print-settings.xml" 2>/dev/null || true
adb shell dumpsys print > "$OUT/d06-print-services.txt" 2>&1 || true
exit "$overall"
