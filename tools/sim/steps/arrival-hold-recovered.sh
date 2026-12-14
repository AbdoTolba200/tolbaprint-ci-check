#!/usr/bin/env bash
# arrival-hold-recovered - the printer comes back: the first Print-Job goes out once, and the job
# leaves the queue instead of going out again on the next pump.
#
# Rows 50.32-50.37. Two claims, kept apart:
#   * nothing was sent while the backend was unavailable (the recorder's own record: no payload
#     attempt outside the final phase);
#   * after the printer is back and a fresh condition signal fires, exactly one Print-Job is handed
#     to the device, it is accepted once, and a further tick adds nothing.
# The device's own count is the second witness for the second claim: a screen that says "sent once"
# is the app's opinion about itself.
#
# Assumed app behaviour, stated because it is changing under this file: 51.87d turns the refusal
# branch of claimArrivalHold from "claimRefused(); rearm();" into a refusal that does not re-arm.
# This scenario assumes the NEW behaviour, so the second signal comes from a second hold armed by
# the person, not from the app re-arming itself. On the old tree the second hold would be armed for
# it and the "exactly one Print-Job" count is what would move.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_arrival.sh"

STEP=arrival-hold-recovered
require_instrument "$STEP"
preflight
wire_phase before
add_printer "$STEP" "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection "$STEP" || fail "$STEP" "the probe could not reach the printer before the outage"
save_printer "$STEP"
start=$(print_jobs_received) || blocked "$STEP" "the device would not report its Print-Job count"

# 1. First hold, backend unavailable when it fires: nothing goes out.
arm_time_hold "$STEP" 25 || blocked "$STEP" "the first hold could not be armed, so nothing here is \
about a hold"
wire_phase outage
sleep 30
during=$(print_jobs_received) || blocked "$STEP" "the device would not report its count during the \
outage"
if [ "$during" != "$start" ]; then
  fail "$STEP" "a Print-Job was handed to the device during the outage (${start} -> ${during})"
fi
pass "$STEP" "no Print-Job during the outage (${start} -> ${during})"

# 2. The backend comes back. Nothing may go out on its own: a recovery is not a condition signal.
wire_phase recovered
sleep 15
after_recovery=$(print_jobs_received) || blocked "$STEP" "the device would not report its count \
after recovery"
if [ "$after_recovery" != "$start" ]; then
  fail "$STEP" "the job went out when the printer came back, without a condition signal: \
${start} -> ${after_recovery}. That is the quiet send this row exists to prevent"
fi
pass "$STEP" "recovery alone sent nothing (${start} -> ${after_recovery})"

# 3. A fresh condition signal, with the printer reachable: one Print-Job, accepted once.
arm_time_hold "$STEP" 20 || blocked "$STEP" "the second hold could not be armed, so the 'first \
Print-Job goes out once' claim cannot be made"
wire_phase refired
sleep 25
sent=$(print_jobs_received) || blocked "$STEP" "the device would not report its count after the \
second signal"
if [ "$sent" = "$start" ]; then
  fail "$STEP" "the second condition signal sent nothing: the device still reports ${sent} Print-Job \
request(s). A hold that never releases is not the feature working"
fi
if [ "$sent" -gt $((start + 1)) ] 2>/dev/null; then
  fail "$STEP" "the second signal sent more than one job: ${start} -> ${sent}"
fi
pass "$STEP" "exactly one Print-Job went out after the second signal (${start} -> ${sent})"

# A further pump must not repeat it: the job has left the queue.
sleep 20
again=$(print_jobs_received) || blocked "$STEP" "the device would not report its count on the \
settle check"
if [ "$again" != "$sent" ]; then
  fail "$STEP" "the job went out again on the next pump: ${sent} -> ${again}. The job was not \
removed from the queue after its first send"
fi
pass "$STEP" "the job did not go out again on a later pump (still ${again})"

verdict=$(wire_verdict)
case "$verdict" in
  PASS*) pass "$STEP" "recorder: ${verdict#PASS }" ;;
  BLOCKED*) blocked "$STEP" "recorder could not read its own log: ${verdict#BLOCKED }" ;;
  *) fail "$STEP" "recorder: ${verdict#FAIL }" ;;
esac

echo "PASS $STEP (driven; the device's own count and the recorder's own record are the evidence)"
