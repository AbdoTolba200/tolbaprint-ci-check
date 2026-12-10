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
# queue-duplicate - one submission, one row. The app must not list the same job twice,
# and the history must stop being empty once a job exists.
preflight

add_printer queue-duplicate "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection queue-duplicate; then
  fail queue-duplicate "the probe did not report the printer as responding"
fi
save_printer queue-duplicate
share_pdf queue-duplicate
enter_print_flow queue-duplicate
if ! goto_setup queue-duplicate; then
  fail queue-duplicate "the app could not load print settings"
fi
confirm_and_start queue-duplicate
outcome=$(wait_job_outcome queue-duplicate 120)
pass queue-duplicate "the job ended as \"$outcome\""

open_jobs
require_text queue-duplicate "سجل العمليات" "Job history" "the job history screen"
rows=$(count_text "tolba-test.pdf")
if [ "$rows" -eq 0 ]; then
  fail queue-duplicate "the job history does not list the document that was just submitted"
fi
if [ "$rows" -eq 1 ]; then
  pass queue-duplicate "exactly one history row names the submitted document"
else
  fail queue-duplicate "$rows history rows name the same document: one submission produced \
duplicate entries"
fi
assert_no_text queue-duplicate "لا توجد مهام في السجل" "a job was submitted, so the history cannot be empty"
echo "PASS queue-duplicate"
