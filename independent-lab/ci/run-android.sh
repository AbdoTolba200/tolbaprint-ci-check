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
# RAW discovery failed on this exact APK in a prior isolated run. Do not
# consume more CI re-running an unchanged product defect. Exercise independent IPP.
python independent-lab/src/ipp_app_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$OUT/IPP-PRINT-001" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695
adb logcat -d -t 1000 > "$OUT/after-ipp.log"
overall=0
# Only proceed to loss-of-response scenario if the app actually submitted the expected document.
if python - "$OUT/IPP-PRINT-001/result.json" <<'PY1'
import sys,json
r=json.load(open(sys.argv[1]))
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY1
then
  # Reset only the isolated installed app and synthetic files; no user device or data.
  adb shell pm clear com.mtolba.printerhubpro > "$OUT/reset-for-lost-reply.txt"
  adb shell monkey -p com.mtolba.printerhubpro -c android.intent.category.LAUNCHER 1 > "$OUT/relaunch.txt"
  sleep 15
  python independent-lab/src/ipp_app_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$OUT/IPP-REPLY-LOSS-001" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695 --fault drop_after_accept
  adb logcat -d -t 1000 > "$OUT/after-reply-loss.log"
  if ! python - "$OUT/IPP-REPLY-LOSS-001/result.json" <<'PY2'
import sys,json
r=json.load(open(sys.argv[1]))
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY2
  then overall=1; fi
else
  printf 'Not run: independent baseline print did not complete.\n' > "$OUT/reply-loss-not-run.txt"
  overall=1
fi
# Distinct-address saved identity was verified in the prior run; do not repeat it here.
# Compare same-named PDFs independently of printer network or final submission.
adb shell pm clear com.mtolba.printerhubpro > "$OUT/reset-for-file-identity.txt"
adb shell monkey -p com.mtolba.printerhubpro -c android.intent.category.LAUNCHER 1 > "$OUT/relaunch-files.txt"
sleep 12
python independent-lab/src/same_filename_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$OUT/FILES-SAME-NAME-001" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695
adb logcat -d -t 1000 > "$OUT/after-file-identity.log"
if ! python - "$OUT/FILES-SAME-NAME-001/result.json" <<'PY4'
import sys,json
r=json.load(open(sys.argv[1]))
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY4
then overall=1; fi
# Independent invalid PDF preflight even when the positive control is blocked.
for kind in encrypted truncated; do
  adb shell pm clear com.mtolba.printerhubpro > "$OUT/reset-for-negative-$kind.txt"
  adb shell monkey -p com.mtolba.printerhubpro -c android.intent.category.LAUNCHER 1 > "$OUT/relaunch-negative-$kind.txt"
  sleep 12
  case_id="PDF-PREFLIGHT-${kind^^}"
  python independent-lab/src/ipp_app_case.py --adb "$(command -v adb)" --serial emulator-5554 --out "$OUT/$case_id" --apk "$APK" --commit a604742a9870b652275ce187e16c6dc5d44c4695 --negative-input "$kind"
  adb logcat -d -t 1000 > "$OUT/after-negative-$kind.log"
  if ! python - "$OUT/$case_id/result.json" <<'PY5'
import sys,json
r=json.load(open(sys.argv[1]))
sys.exit(0 if r["app_acceptance"]=="REVIEW_REQUIRED" else 1)
PY5
  then overall=1; fi
done
exit "$overall"
