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
# print-options - the controls the seven scenarios touch only through paper. This one
# changes copies and asserts the change survives to the confirmation screen.
preflight

add_printer print-options "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection print-options; then
  fail print-options "the probe did not report the printer as responding"
fi
save_printer print-options
share_pdf print-options
enter_print_flow print-options
if ! goto_setup print-options; then
  fail print-options "the app could not load print settings, so the option controls cannot be driven"
fi
# The finishing control is the one the runs could not photograph: every other shot this
# harness takes stops before the setup screen, and a green run leaves no image of it. Taken
# here, after the screen has loaded and before anything is tapped, so the picture is of the
# control as it arrives rather than after a value was chosen.
shot "setup-finishing" || true

for pair in "عدد النسخ|Copies" "الطباعة على الوجهين|Duplex printing" "الألوان|Color" "الجودة|Quality" "اتجاه الطباعة|Orientation" "التشطيب|Finishing"; do
  ar=${pair%%|*}; en=${pair##*|}
  if has_text "$ar" > /dev/null 2>&1 || has_text "$en" > /dev/null 2>&1; then
    pass print-options "the $en control is on the setup screen"
  else
    fail print-options "the $en control is missing from the setup screen"
  fi
done

# Copies: focus the field and type 2, then read it back off the screen.
if ! tap_any "عدد النسخ" && ! tap_any "Copies"; then
  fail print-options "the copies control could not be focused"
fi
sleep 1
adb shell input keyevent 123 > /dev/null 2>&1 || true   # move to end
adb shell input keyevent 67 > /dev/null 2>&1 || true    # delete the existing digit
adb shell input text "2" > /dev/null 2>&1 || true
sleep 1
adb shell input keyevent 111 > /dev/null 2>&1 || true
sleep 1
if ! has_text "2" > /dev/null 2>&1; then
  fail print-options "typing 2 into the copies field left no 2 on screen"
fi
pass print-options "the copies field took the value 2"

confirm_and_start print-options
if has_text "2" > /dev/null 2>&1; then
  pass print-options "the confirmation screen carries the copies value the user set"
else
  fail print-options "the confirmation screen does not show the copies value that was set \
on the setup screen, so the summary does not reflect the job"
fi
echo "PASS print-options"
