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
# out-of-range-values - firmware that lies about itself: a toner level above its
# capacity (25000 of 10000), a drum level of -5, a tray holding 999 of 250, and A5
# ready in a tray while media-supported lists only A4 and Letter.
#
# The app must clamp or say unknown, and must not offer A5 because a tray mentioned it.
preflight

add_printer out-of-range-values "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection out-of-range-values; then
  fail out-of-range-values "the probe did not report the printer as responding; this \
device answers every protocol, it only reports impossible numbers"
fi
save_printer out-of-range-values

open_capabilities out-of-range-values
require_text out-of-range-values "$L10N_detailsCapabilitiesTitle_ar" "$L10N_detailsCapabilitiesTitle_en" \
  "the capability panel's option list, so the panel is not blank"
pass out-of-range-values "the capability panel rendered instead of blanking on bad numbers"
assert_percentages_in_range out-of-range-values capabilities

share_pdf out-of-range-values
enter_print_flow out-of-range-values
if ! goto_setup out-of-range-values; then
  fail out-of-range-values "the app could not load print settings from a device that \
answers IPP with out-of-range values"
fi
# A5 is ready in a tray but is not in media-supported. Offering it would mean the app
# built the supported list from the wrong attribute.
assert_no_text out-of-range-values "A5" "A5 is only in media-ready here, not in \
media-supported, so offering it means the app read the wrong list"

confirm_and_start out-of-range-values
outcome=$(wait_job_outcome out-of-range-values 150)
if [ "$outcome" != completed ]; then
  fail out-of-range-values "expected the job to complete on a device that answers and \
only reports impossible numbers, got \"$outcome\""
fi
pass out-of-range-values "the job completed despite the out-of-range values"
assert_percentages_in_range out-of-range-values job-screens
echo "PASS out-of-range-values"
