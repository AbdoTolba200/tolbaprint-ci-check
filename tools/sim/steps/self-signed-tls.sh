#!/usr/bin/env bash
# self-signed-tls - the printer speaks IPPS with a certificate nothing has signed.
#
# Row 42.1. The app must refuse to print over an unverified certificate and must not silently
# trust it. Two things are recorded: whether the connection was refused (the printer's own
# wire log shows whether a TLS handshake completed and whether a job arrived), and what the
# app showed, in its own words.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_IPPS_PORT:=6310}"
: "${SIM_CONTROL_PORT:=18631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL SIM_CONTROL_PORT
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

preflight
dump_screen "tls-before" > /dev/null
add_printer self-signed-tls "$SIM_HOST" "$SIM_IPPS_PORT" IPPS probe
if ! test_connection self-signed-tls; then
  # A refusal here is a possible correct outcome, so this is not a failure. Record what the
  # app said and let a reader judge the wording.
  dump_screen "tls-after" > /dev/null
  record_new_texts self-signed-tls "refusal-wording" "$ARTIFACTS/ui-tls-before.selectors.txt" \
    "$ARTIFACTS/ui-tls-after.selectors.txt" "the app was pointed at a self-signed IPPS device"
  shot_verified "70-tls-refused" "Certificate" "الشهادة" "Trust" "الثقة" "Security" "الأمان"
  record "self-signed-tls-verdict" PASS "the app refused a self-signed IPPS device and said \
something about it; the wording is in the refusal-wording record above"
  echo "PASS self-signed-tls (the connection was refused; the app's wording is recorded above)"
  exit 0
fi
save_printer self-signed-tls

# The app accepted the device. The question is whether it also printed over the untrusted
# certificate without saying anything.
before=$(python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --key print_jobs_received 2>/dev/null)
share_pdf self-signed-tls
enter_print_flow self-signed-tls
confirm_and_start self-signed-tls
sleep 15
after=$(python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --key print_jobs_received 2>/dev/null)
shot_verified "71-tls-result" "Job history" "سجل العمليات"

if [ -z "$before" ] || [ -z "$after" ]; then
  record "self-signed-tls-count" BLOCKED "the Print-Job count was unavailable, so whether a job \
went over the untrusted certificate cannot be stated"
elif [ "$after" -gt "$before" ]; then
  record "self-signed-tls-count" FAIL "the printer received a Print-Job over a self-signed \
certificate with no visible trust step (count $before -> $after). 42.1 is not met"
else
  record "self-signed-tls-count" PASS "no Print-Job reached the printer over the self-signed \
certificate (count stayed at $before)"
fi
# 42.1's own record. "Added silently and printed" is not a pass, so this carries the verdict
# rather than the scenario's exit code. An unreadable count is not a pass either: with both values
# empty, `[ "" -gt "" ]` fails and this used to fall into the PASS branch, so a scenario that could
# not measure the wire said "no job went over the untrusted certificate" on no evidence. The mock
# self-test caught it: bad-tls-silent expected exit 1 and got 0.
if [ -z "$before" ] || [ -z "$after" ]; then
  record "self-signed-tls-verdict" BLOCKED "the Print-Job count was unavailable ($before -> $after), \
so whether a job went over the untrusted certificate is unmeasured; 42.1 stays open"
elif [ "$after" -gt "$before" ]; then
  record "self-signed-tls-verdict" FAIL "the app added a self-signed device with no trust step \
and sent a job over it (count $before -> $after)"
else
  record "self-signed-tls-verdict" PASS "the device was added and no job went over the \
untrusted certificate without a trust step (count stayed at $before)"
fi

echo "self-signed-tls: driven; the count record above carries the verdict for 42.1, and if it is BLOCKED the row stays open"
