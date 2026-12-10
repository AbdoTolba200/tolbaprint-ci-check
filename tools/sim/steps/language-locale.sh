#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${IPPS_PORT:=6631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"
FIXTURE_PNG="${FIXTURE_PNG:-$HERE/../fixtures/tolba-test.png}"
# language-locale - the app runs in Arabic by default. This asks whether it can run in
# anything else at all.
#
# At 7489efe the bridge hardcodes languageCode 'ar' (tolba_bridge.dart:114) and neither
# string table has a language control, so the expected outcome today is a failure that
# says exactly that. A pass would prove the app follows the device locale.
preflight

original=$(adb shell settings get system system_locales 2>/dev/null | tr -d '\r\n')
pass locale-baseline "device system_locales before the test: \"$original\""

adb shell settings put system system_locales en-US > /dev/null 2>&1 || true
sleep 1
adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
sleep 1
adb shell am start -n "$PACKAGE/$ACTIVITY" > /dev/null 2>&1 || true
sleep 4
dismiss_onboarding

# Restore the device before deciding, so a failure does not leave the emulator changed.
if [ -n "$original" ] && [ "$original" != "null" ]; then
  adb shell settings put system system_locales "$original" > /dev/null 2>&1 || true
else
  adb shell settings delete system system_locales > /dev/null 2>&1 || true
fi
adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
pass locale-restored "device system_locales restored to \"$original\""

f=$(dump_screen locale-after)
if grep -qE "Quick print|Home|Printers" "$f" 2>/dev/null; then
  pass language-locale "the app rendered English chrome after the device locale changed"
  echo "PASS language-locale"
  exit 0
fi
if grep -qE "طباعة سريعة|الرئيسية|الطابعات" "$f" 2>/dev/null; then
  fail language-locale "the app stayed in Arabic with the device locale set to en-US, and \
there is no language control anywhere in either string table at 7489efe. The language is \
fixed by tolba_bridge.dart:114 (languageCode 'ar'), so a user who reads English cannot use \
this app in English and no UI test can change that"
fi
fail language-locale "after the locale change the screen shows neither Arabic nor English \
app chrome, so the relaunch did not reach the app"
