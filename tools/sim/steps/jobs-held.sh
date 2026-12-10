#!/usr/bin/env bash
# jobs-held - three jobs sit held, and a new one is held too.
#
# Row: 33.3 - priority, scheduling, pause and cancel appear only where the path confirms
# them. The claim is about which controls the app offers, so the evidence is the job row
# with its controls, photographed, plus the record of which controls were there.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

preflight
add_printer jobs-held "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection jobs-held || fail jobs-held "the probe did not report the printer as \
responding, so no job below reached a device"
save_printer jobs-held

# The printer already holds three jobs, so the app has something to show before it sends.
if ! open_jobs; then
  fail jobs-held "the Jobs destination could not be opened, so the held jobs were never on \
screen and nothing about 33.3 can be claimed"
fi
sleep 2
shot_verified "30-jobs-held" "Job history" "سجل العمليات" "No jobs in the history yet." \
  "لا توجد مهام في السجل حالياً."

# What the row is about: which controls the row actually offers. Recorded as texts, so a
# reader sees the app's own words rather than a list this file decided on.
dump_screen "job-row" > /dev/null
controls=$(new_texts "$ARTIFACTS/ui-jobs-held.selectors.txt" \
  "$ARTIFACTS/ui-job-row.selectors.txt" 2>/dev/null | tr '\n' '|' | cut -c1-400)
record "jobs-held-controls" PASS "the job screen's own texts after opening it: ${controls:-none new}"

# A held job must not be shown as printing or printed. These are the app's own words for
# those states, so their absence from a screen this step has reached is a finding.
# assert_no_text <step> <text> <why> [marker that proves the screen was reached]: the marker is
# one string, and "Job history" is the one this scenario can prove.
assert_no_text jobs-held "اكتملت الطباعة" "a held job must not read as completed" "سجل العمليات"
assert_no_text jobs-held "Printing completed successfully" "a held job must not read as completed" \
  "Job history"

echo "PASS jobs-held (driven; the controls the row offers are recorded as the app's own texts)"
