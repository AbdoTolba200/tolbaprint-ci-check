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
python independent-lab/src/raw_app_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$OUT/RAW-001" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695
adb logcat -d -t 1000 > "$OUT/after-raw.log"
python - "$OUT/RAW-001/result.json" <<'PY'
import sys,json
r=json.load(open(sys.argv[1]))
# Review remains necessary; CI outcome cannot constitute application acceptance.
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY
