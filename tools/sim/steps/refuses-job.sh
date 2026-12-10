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
# refuses-job - printer-is-accepting-jobs=false, Print-Job answered with
# client-error-not-possible (0x0406). A refusal is an answer, so the app has to
# report a refusal and must not dress it up as a network failure or a queue.
preflight

add_printer refuses-job "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection refuses-job; then
  fail refuses-job "the probe did not report the printer as responding; this device \
answers on every transport and only refuses jobs"
fi
save_printer refuses-job

share_pdf refuses-job
enter_print_flow refuses-job
if ! goto_setup refuses-job; then
  fail refuses-job "the app could not load print settings from a device that answers \
IPP and refuses only Print-Job"
fi
confirm_and_start refuses-job

outcome=$(wait_job_outcome refuses-job 150)
if [ "$outcome" != failed ]; then
  fail refuses-job "expected the refusal to be reported as a failed job (\"تعذر إكمال \
المهمة\"), got \"$outcome\". A device that answered 0x0406 did not fail to be reached"
fi
pass refuses-job "the refusal is reported as a failed job"
assert_no_text refuses-job "$JOB_COMPLETED_AR" "a refused job must never be shown as completed" \
  "$JOB_FAILED_AR" "$JOB_FAILED_EN"
assert_no_text refuses-job "$JOB_UNREACHABLE_AR" "the device answered, so the app must not report it as unreachable" \
  "$JOB_FAILED_AR" "$JOB_FAILED_EN"
assert_no_text refuses-job "$JOB_UNREACHABLE_EN" "the device answered, so the app must not report it as unreachable" \
  "$JOB_FAILED_AR" "$JOB_FAILED_EN"
echo "PASS refuses-job"
