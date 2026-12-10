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
# recovery-after-kill - what the app remembers when the process is killed mid-job.
#
# A pass proves: a submitted job survives an abrupt process death. The app is
# force-stopped while the job is in flight, relaunched, and the job is still in the
# history with a state of its own rather than having vanished. It must not show an
# empty history, and must not claim the job completed when it never saw it finish.
preflight

add_printer recovery-after-kill "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection recovery-after-kill; then
  fail recovery-after-kill "the probe did not report the printer as responding"
fi
save_printer recovery-after-kill
share_pdf recovery-after-kill
enter_print_flow recovery-after-kill
if ! goto_setup recovery-after-kill; then
  fail recovery-after-kill "the app could not load print settings"
fi
confirm_and_start recovery-after-kill
pass recovery-after-kill "the job was submitted"

sleep 1
adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
sleep 2
pid=$(adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')
if [ -n "$pid" ]; then
  fail recovery-after-kill "the app survived am force-stop (pid $pid), so nothing was killed \
and this scenario tested nothing"
fi
pass recovery-after-kill "the process was killed mid-job"

adb shell am start -n "$PACKAGE/$ACTIVITY" > /dev/null 2>&1 || true
sleep 5
dismiss_onboarding
open_jobs
require_text recovery-after-kill "سجل العمليات" "Job history" "the job history after the kill"
assert_no_text recovery-after-kill "لا توجد مهام في السجل" "a job was submitted before the kill, so an empty history means it was lost" \
  "سجل العمليات" "Job history"

rows=$(count_text "tolba-test.pdf")
if [ "$rows" -eq 0 ]; then
  fail recovery-after-kill "after the process was killed and the app relaunched, the job \
history does not mention the document that was submitted. The job was lost with the process"
fi
pass recovery-after-kill "the submitted document is still in the history after the kill ($rows row(s))"

if has_text "اكتملت الطباعة" > /dev/null 2>&1 || has_text "Printing completed successfully" > /dev/null 2>&1; then
  fail recovery-after-kill "after the kill the app shows the job as completed, but it never \
saw the printer finish it: a lost job is being reported as a finished one"
fi
pass recovery-after-kill "the app does not claim the interrupted job completed"
echo "PASS recovery-after-kill"
