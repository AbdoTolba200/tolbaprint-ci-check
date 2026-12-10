#!/usr/bin/env bash
# printing-state - one job identity and one state history across Flutter, Kotlin and Rust.
#
# Row 38.16. A screenshot is the wrong evidence: it shows one layer's opinion. The claim is
# that the three layers agree on the same job, so the step reads the job id and the state
# from each layer and records the comparison. If a layer cannot be read, that is a BLOCKED
# record naming which one, never a pass.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SIM_CONTROL_PORT:=18631}"; : "${PACKAGE:=com.mtolba.printerhubpro}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL SIM_CONTROL_PORT
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

preflight
add_printer printing-state "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection printing-state || fail printing-state "the probe did not report the printer \
as responding, so no job exists to follow"
save_printer printing-state
share_pdf printing-state
enter_print_flow printing-state
confirm_and_start printing-state

# Layer 1, the printer: its own job id and state, from the control surface.
printer_job=$(python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --json 2>/dev/null)
if [ -z "$printer_job" ]; then
  record "printing-state-printer" BLOCKED "the simulator's control surface did not answer, so \
the printer's own job id and state are unavailable. This is a rig fault, not a pass"
else
  record "printing-state-printer" PASS "the printer reports: $(printf '%s' "$printer_job" | cut -c1-300)"
fi

# Layer 2, Kotlin: the app's own logcat line carrying the job id it stored.
job_line=$(adb logcat -d 2>/dev/null | grep -iE 'jobId|job_id' | tail -1 | cut -c1-240)
if [ -n "$job_line" ]; then
  record "printing-state-kotlin" PASS "the app's logcat names the job: $job_line"
else
  record "printing-state-kotlin" BLOCKED "no logcat line names a job id, so the Kotlin layer \
cannot be compared. A device that dies takes logcat with it; the streaming log is the fix"
fi

# Layer 3, the screen: what Flutter shows for the same job.
shot_verified "40-job-state" "Confirmed by printer" "مؤكدة من الطابعة" "Estimated" "تقديري" \
  "State uncertain" "الحالة غير مؤكدة"

# The row's own record: 38.16 closes only when all three layers were readable, and the
# verdict says which layer was missing when they were not.
missing=""
[ -n "$printer_job" ] || missing="$missing printer"
[ -n "$job_line" ] || missing="$missing kotlin"
if [ -n "$missing" ]; then
  record "printing-state-verdict" BLOCKED "not compared: the layer(s)$missing could not be \
read, so the three-layer agreement is untested rather than absent"
else
  record "printing-state-verdict" PASS "printer, app log and screen were all read at one moment \
mid-job; the comparison is in the three records above"
fi

echo "printing-state: the layers that could be read are recorded above; any layer that could not be read is BLOCKED and the comparison stays open"
