#!/usr/bin/env bash
# lpd-drops-final-ack - the printer accepts the data and never sends the final ack.
#
# Row 38.22. The job is over the wire and complete; the only thing missing is the last byte
# of the protocol. The app must not call that a failure and must not resend. The evidence is
# the printer's own count of accepted jobs plus what the app says, kept as two records: a
# disagreement between them is the finding.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_LPD_PORT:=515}"
: "${SIM_CONTROL_PORT:=18631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL SIM_CONTROL_PORT
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

preflight
add_printer lpd-drops-final-ack "$SIM_HOST" "$SIM_LPD_PORT" LPD probe
test_connection lpd-drops-final-ack || fail lpd-drops-final-ack "the LPD probe did not report \
the printer as responding on port $SIM_LPD_PORT, so nothing was sent over LPD"
save_printer lpd-drops-final-ack

share_pdf lpd-drops-final-ack
enter_print_flow lpd-drops-final-ack
confirm_and_start lpd-drops-final-ack

# The printer has the whole job and withholds the final ack for its own pacing. Give it the
# full window before reading anything, so a slow-but-correct app is not called broken.
sleep 30

# Claim B: the printer's own count. This is the record that the job arrived.
accepted=$(python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --key jobs_accepted 2>/dev/null)
if [ -z "$accepted" ]; then
  record "lpd-drops-final-ack-printer" BLOCKED "the simulator's control surface did not report \
an accepted-job count, so whether the job arrived cannot be stated. Rig fault, not a pass"
elif [ "$accepted" -ge 1 ]; then
  record "lpd-drops-final-ack-printer" PASS "the printer accepted $accepted job(s) over LPD"
else
  fail lpd-drops-final-ack "the printer accepted no job over LPD, so the data never arrived and \
there is nothing for the missing ack to be about"
fi

# Claim A: the app's own account, kept separate from claim B.
shot_verified "60-after-lpd" "Job history" "سجل العمليات" "Confirmed by printer" \
  "مؤكدة من الطابعة"
dump_screen "lpd-result" > /dev/null
app_words=$(tail -c 400 "$ARTIFACTS/ui-lpd-result.selectors.txt" | tr '\n' '|')
record "lpd-drops-final-ack-app" PASS "what the app says with the data delivered and the final \
ack withheld: $app_words"

echo "lpd-drops-final-ack: the printer's count and the app's account are recorded separately above; a count that could not be read is BLOCKED and its row stays open"
