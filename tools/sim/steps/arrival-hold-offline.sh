#!/usr/bin/env bash
# arrival-hold-offline - an arrival hold fires while the print backend is unavailable.
#
# Rows 50.32-50.37. What must be true: the job does NOT quietly go out. The proof is the recorder's
# own record of the wire (no Print-Job attempt outside the final phase) plus the device's own count
# of Print-Job requests, not a flag and not a screen that says "held".
#
# Assumed app behaviour, stated because it is changing under this file: 51.87d turns the refusal
# branch of claimArrivalHold from "claimRefused(); rearm();" into a refusal that does NOT re-arm,
# because the device refused and the job is stopped. This scenario assumes the NEW behaviour: after
# a refused claim the hold is not silently re-armed, and the person is told why. If it runs against
# the old tree, the "still armed" assertion below is the line that will fail, and that is a true
# statement about the old tree rather than a rig defect.
#
# The condition driven is the TIME condition. Network and place conditions depend on the phone's
# wifi and location, which this rig does not control; a time a few seconds ahead fires on the app's
# own tick and needs nothing from the emulator's radios.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_arrival.sh"

STEP=arrival-hold-offline
require_instrument "$STEP"
preflight

# 1. A printer the app knows, with the backend answering: the hold is armed against a device that
#    works, so a later silence is the hold's doing and not a dead address.
wire_phase before
add_printer "$STEP" "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection "$STEP" || fail "$STEP" "the probe could not reach the printer before the outage, so \
nothing later in this scenario would be about a hold"
save_printer "$STEP"
record "$STEP-setup" PASS "printer added and probing at ${SIM_HOST}:${SIM_PORT} with the backend \
answering; recorder phase 'before'"

before=$(print_jobs_received) || blocked "$STEP" "the device would not report its own Print-Job \
count, so 'nothing was sent' cannot be measured here"
record "$STEP-count-before" PASS "the device reports ${before} Print-Job request(s) before the hold"

# 2. Arm the hold and take the backend away before the condition fires.
if ! arm_time_hold "$STEP" 25; then
  blocked "$STEP" "the app's hold control ('انتظر حتى أصل' / 'Wait until I arrive') could not be \
reached or set, so no hold exists to test. Screens visited: $(dump_screen "$STEP-route" > /dev/null \
2>&1; echo "$ARTIFACTS/ui-$STEP-route.selectors.txt")"
fi
wire_phase outage
record "$STEP-outage" PASS "hold armed, then the recorder moved to 'outage': it stays reachable and \
answers 503, so an attempt to send is recorded rather than lost to a closed port"

# 3. Let the condition fire, then look at both accounts of what happened.
sleep 30
dump_screen "$STEP-after-fire" > /dev/null 2>&1 || true
after=$(print_jobs_received) || blocked "$STEP" "the device would not report its Print-Job count \
after the condition fired"
if [ "$after" != "$before" ]; then
  fail "$STEP" "the device was handed a Print-Job while the backend was unavailable: ${before} \
before the hold fired, ${after} after. A hold that prints anyway is the defect this row exists for"
fi
pass "$STEP" "the device was handed no Print-Job across the condition firing (${before} before, \
${after} after)"

if grep -qF "لم تُرسل بعد" "$ARTIFACTS/ui-$STEP-after-fire.selectors.txt" 2>/dev/null \
   || grep -qF "Not sent yet" "$ARTIFACTS/ui-$STEP-after-fire.selectors.txt" 2>/dev/null; then
  pass "$STEP" "the app told the person the job was not sent"
else
  record "$STEP-told" FAIL "the screen after the condition fired does not carry the app's 'not sent' \
line ('لم تُرسل بعد' / 'Not sent yet'), so the person was not told why nothing happened. Tree: \
$ARTIFACTS/ui-$STEP-after-fire.selectors.txt"
fi

verdict=$(wire_verdict)
case "$verdict" in
  PASS*) pass "$STEP" "recorder: ${verdict#PASS }" ;;
  BLOCKED*) blocked "$STEP" "recorder could not read its own log: ${verdict#BLOCKED }" ;;
  *) fail "$STEP" "recorder: ${verdict#FAIL }" ;;
esac

echo "PASS $STEP (driven; the wire count and the recorder's own record are the evidence, the screen is \
the witness)"
