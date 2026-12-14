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
# healthy - the control case. A well-mannered printer, so anything that fails in
# the other six is a real difference and not the harness.
#
# What this drives: manual add of the runner's address -> probe -> save -> hand the
# app a PDF through the share intake -> preview -> setup -> confirm -> live job.
# What it asserts: the device answers the probe; the paper size control is enabled
# and offers the device's own A4; the job reaches completed and the screen says the
# state came from the printer rather than estimating it.
preflight

# Before the printer is named: the probe must run on a form that has no name yet (Main, 08:00), and
# Main, 16:18, that probe lives inside the add form, so the form opens once - probe with the name
# empty, then name it. Two openings of the same form was a leftover from when the probe needed its
# own visit, and run 64 spent minutes in the second one.
add_printer healthy "$SIM_HOST" "$SIM_PORT" IPP probe
shot "00-add-form"
# The reach that failed in 49100629266 was this one - the probe after the friendly name is typed - not
# the unnamed probe inside add_printer, which passed. The cut point sits here, on the exact call.
if [ "${PREFLIGHT_STOP:-}" = "test-connection" ]; then
  preflight_drag_and_stop test-connection "$L10N_testConnection_ar" "$L10N_testConnection_en" \
    "IP أو Hostname" "IP or hostname"
fi
if ! test_connection healthy; then
  fail healthy "the probe did not report the printer as responding, and every other \
assertion in this scenario assumes a healthy device answered"
fi
save_printer healthy
shot "01-printer-saved"

share_pdf healthy
shot "02-shared-pdf"
enter_print_flow healthy
shot "03-preview"
if ! goto_setup healthy; then
  fail healthy "the app could not load print settings from a healthy printer: \
setupLoadFailed was shown for a device that answers IPP on $SIM_HOST:$SIM_PORT"
fi
shot "04-setup"

# The paper size control has to be live and carry the device's own label.
#
# reach_control, not tap_scrolling: on this screen the control is several hundred pixels below the
# fold, and tap_scrolling counted a drag as progress without measuring anything, so it never got
# there and the failure sentence blamed the app for it. 49116599255 reported "not tappable ... so it
# is disabled" from a page that had never been scrolled as far as the control, while the summary on
# the same screen read "Paper A4, LEGAL and LETTER" - the app had read the capability fine.
# reach_control measures each drag, keeps the furthest forward screen, and fails with what it
# measured: absent, not clickable, the page stopped moving, or the movement could not be measured.
# The assertion is unchanged - the control must be tappable, and the A4 check below must still pass.
reach_control healthy "the paper size control" "$L10N_setupPaperSize_ar" "$L10N_setupPaperSize_en"
sleep 1
if ! has_text "A4" > /dev/null 2>&1; then
  fail healthy "the paper size control opened but offers no A4, and this device reports \
A4 in media-supported and ready in Tray 1"
fi
pass healthy "the paper size control offers the device's A4"
shot "05-paper-size"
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
shot "06-job-completed"
assert_no_text healthy "$JOB_FAILED_AR" "a completed job must not also show a failure line" \
  "$JOB_CONFIRMED_AR" "$JOB_CONFIRMED_EN"

# Measurements that are not on the print path go here, after the print. Main, 16:15: the labeltext
# row sat in front of the print path, so every run died measuring accessibility and the send was
# never reached - run 64 spent its whole thirty-minute budget before the printer was even saved.
# A FAIL row still fails the run, but it can no longer come before the thing the run exists to show.
# One measured line about the app's own accessibility: does labelText reach the tree on its own?
assert_labeltext_is_exposed healthy
echo "PASS healthy"
