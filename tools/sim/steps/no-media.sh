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
# no-media - the device lists no media and no trays. Anything about paper on the
# screen is therefore the app's invention, and the two paper controls must offer
# nothing concrete and say why.
preflight

add_printer no-media "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection no-media; then
  fail no-media "the probe did not report the printer as responding; this device \
answers IPP, it only reports an empty media list"
fi
save_printer no-media

share_pdf no-media
enter_print_flow no-media
if ! goto_setup no-media; then
  fail no-media "the app could not load print settings from a printer that answers \
IPP but reports no media. The scenario needs the setup screen: a load failure here is \
the app refusing to configure a job for a label-style device"
fi

assert_single_printer_default_entry no-media "$L10N_setupPaperSize_ar" "$L10N_setupPaperSize_en" setup-paper-size
assert_single_printer_default_entry no-media "$L10N_setupPaperSource_ar" "$L10N_setupPaperSource_en" setup-paper-source
assert_no_text no-media "A4" "this device lists no media, so A4 cannot come from it"
assert_no_text no-media "Letter" "this device lists no media, so Letter cannot come from it"

confirm_and_start no-media
outcome=$(wait_job_outcome no-media 150)
case "$outcome" in
  completed)
    pass no-media "the job completed with no media attribute, which is what this device allows" ;;
  paper-out)
    pass no-media "the job ended asking for paper, which is this device's own state" ;;
  none)
    fail no-media "the job never reached a terminal state within 150s: the live screen \
showed no completed, failed, unreachable, timeout or paper-out line" ;;
  *)
    fail no-media "expected a completed or paper-out outcome from a device that \
answers, got \"$outcome\"" ;;
esac
assert_no_text no-media "A4" "the job screens must not name a paper size this device never reported"
echo "PASS no-media"
