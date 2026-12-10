#!/usr/bin/env bash
# power-cut-mid-job - the device disappears mid-job, and the app must not reprint what it
# cannot know printed.
#
# Rows 38.13 (crash recovery: the job survives a restart in the state it had) and 38.19 (the
# app separates certain from uncertain and does not reprint what is certain).
#
# 38.19 is settled by counting Print-Job requests at the printer, not by anything on screen:
# a screen that says "sent once" is the app's opinion about itself. If the count cannot be
# read, this file fails rather than passing on absence.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SIM_CONTROL_PORT:=18631}"; : "${PACKAGE:=com.mtolba.printerhubpro}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL SIM_CONTROL_PORT PACKAGE
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

count_jobs() {
  python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --key print_jobs_received
}

preflight
add_printer power-cut-mid-job "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection power-cut-mid-job || fail power-cut-mid-job "the probe did not report the \
printer as responding"
save_printer power-cut-mid-job

before=$(count_jobs)
if [ -z "$before" ]; then
  fail power-cut-mid-job "the simulator's control surface did not report a Print-Job count, so \
'it did not print twice' cannot be measured. Failing rather than passing on absence"
fi

share_pdf power-cut-mid-job
enter_print_flow power-cut-mid-job
confirm_and_start power-cut-mid-job
# The device stops answering 1.5s after accepting, with the job in processing.
sleep 4
shot_verified "50-after-power-cut" "State uncertain" "الحالة غير مؤكدة" \
  "الخطوة" "Step"

# 38.13: kill the app and bring it back. The job must still be there, in the state it had.
adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
sleep 2
adb shell am start -W -n "$PACKAGE/.FlutterFrontendActivity" > "$ARTIFACTS/relaunch.log" 2>&1 || \
  fail power-cut-mid-job "the app could not be relaunched, so crash recovery was never observed"
sleep 6
if ! open_jobs; then
  fail power-cut-mid-job "the Jobs screen could not be opened after the restart, so 38.13 \
(crash recovery) was never observed"
fi
shot_verified "51-job-after-restart" "Job history" "سجل العمليات" "State uncertain" "الحالة غير مؤكدة"

# 38.19: the count. One request before, one after: the app may not send it again.
sleep 3
after=$(count_jobs)
if [ -z "$after" ]; then
  fail power-cut-mid-job "the Print-Job count could not be read after the restart, so a second \
send cannot be ruled out. Failing rather than passing on absence"
fi
if [ "$after" -eq "$before" ]; then
  pass power-cut-mid-job "the printer received $before Print-Job request(s) before the crash and \
$after after the restart: nothing was resent"
else
  fail power-cut-mid-job "the printer received $before Print-Job request(s) before the crash and \
$after after the restart, so the app resent a job whose fate it could not know"
fi

echo "PASS power-cut-mid-job (counted at the printer, not read off a screen)"
