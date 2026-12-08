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
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"
# healthy - the control case. A well-mannered printer, so anything that fails in
# the other six is a real difference and not the harness.
#
# What this drives: manual add of the runner's address -> probe -> save -> hand the
# app a PDF through the share intake -> preview -> setup -> confirm -> live job.
# What it asserts: the device answers the probe; the paper size control is enabled
# and offers the device's own A4; the job reaches completed and the screen says the
# state came from the printer rather than estimating it.
preflight
# One measured line about the app's own accessibility, before anything else: see
# assert_labeltext_is_exposed. It records a PASS or a FAIL row and leaves the walk on the Printers tab.
assert_labeltext_is_exposed healthy

# Before the printer is named: the probe must run on a form that has no name yet (Main, 08:00).
probe_without_a_name healthy
add_printer healthy "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection healthy; then
  fail healthy "the probe did not report the printer as responding, and every other \
assertion in this scenario assumes a healthy device answered"
fi
save_printer healthy

share_pdf healthy
enter_print_flow healthy
if ! goto_setup healthy; then
  fail healthy "the app could not load print settings from a healthy printer: \
setupLoadFailed was shown for a device that answers IPP on $SIM_HOST:$SIM_PORT"
fi

# The paper size control has to be live and carry the device's own label.
if ! tap_any "حجم الورق" && ! tap_any "Paper size"; then
  fail healthy "the paper size control is not tappable on a healthy printer, so it is \
disabled for a device that reported A4 ready"
fi
sleep 1
if ! has_text "A4" > /dev/null 2>&1; then
  fail healthy "the paper size control opened but offers no A4, and this device reports \
A4 in media-supported and ready in Tray 1"
fi
pass healthy "the paper size control offers the device's A4"
adb shell input keyevent 4 > /dev/null 2>&1 || true
sleep 1

confirm_and_start healthy
outcome=$(wait_job_outcome healthy 150)
if [ "$outcome" != completed ]; then
  fail healthy "expected the job to reach a completed state on a healthy printer, got \
\"$outcome\""
fi
pass healthy "the job reached the completed state"
if ! has_text "$JOB_CONFIRMED_AR" > /dev/null 2>&1 && ! has_text "$JOB_CONFIRMED_EN" > /dev/null 2>&1; then
  fail healthy "the job completed but the screen does not say the state came from the \
printer (no \"مؤكدة من الطابعة\" / \"Confirmed by printer\"), so a user cannot tell a \
printer-confirmed result from an estimate"
fi
pass healthy "the completed state is labelled as confirmed by the printer"
assert_no_text healthy "$JOB_FAILED_AR" "a completed job must not also show a failure line" \
  "$JOB_CONFIRMED_AR" "$JOB_CONFIRMED_EN"
echo "PASS healthy"
