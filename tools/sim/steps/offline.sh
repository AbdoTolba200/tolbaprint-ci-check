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
# offline - nothing listens on any port. The address is known and the device is not
# there. The app must say so, must not show cached capabilities as current, and must
# not report a job as sent.
preflight

add_printer offline "$SIM_HOST" "$SIM_PORT" IPP
probe_rc=0
test_connection offline || probe_rc=$?
if [ "$probe_rc" -eq 0 ]; then
  fail offline "the probe reported the printer as responding, but this scenario closes \
every port on purpose, so the probe is not actually reaching a socket"
fi
if [ "$probe_rc" -eq 2 ]; then
  fail offline "the probe reported itself unavailable on this build, so this scenario \
cannot tell an unreachable printer from a missing feature"
fi
pass offline "the probe reported the device did not respond"

# Saving an unreachable printer is allowed to succeed or to be refused; both are
# verdicts about the app, so neither is a failure here. What matters is that nothing
# downstream presents the device as usable.
if try_save_printer offline; then
  pass offline "the app kept the address even though nothing answered"
else
  pass offline "the app refused to keep an address that never answered"
fi

if [ "$SAVED" = yes ]; then
  pass offline "the app kept the unreachable printer"
else
  pass offline "the app refused to keep an unreachable printer"
fi

if [ "$SAVED" = yes ]; then
  open_capabilities offline
  if has_text "لا توجد معلومات عن القدرات" > /dev/null 2>&1 \
     || has_text "No capability information" > /dev/null 2>&1 \
     || has_text "غير متصل" > /dev/null 2>&1 \
     || has_text "Offline" > /dev/null 2>&1; then
    pass offline "the capability panel says it has nothing current for this printer"
  else
    fail offline "the capability panel shows a printer with every port closed without \
saying it is offline or that it has no capability information: cached values presented \
as current"
  fi
  f=$(screen_selectors offline-capabilities)
  if grep -qE '\-?[0-9]+%' "$f" 2>/dev/null; then
    fail offline "the capability panel shows a percentage for a printer that answered \
nothing, so a stored value is being presented as a reading"
  fi
  pass offline "no supply percentage is shown for a device that answered nothing"

  share_pdf offline
  enter_print_flow offline
  if goto_setup offline; then
    confirm_and_start offline
    outcome=$(wait_job_outcome offline 120)
    if [ "$outcome" = completed ]; then
      fail offline "the app reported the job completed on a printer with every port closed"
    fi
    if [ "$outcome" = unreachable ] || [ "$outcome" = timeout ]; then
      pass offline "the job ended as \"$outcome\", which is what a closed port gives"
    else
      fail offline "expected the job to end unreachable or timed out, got \"$outcome\""
    fi
  else
    pass offline "the app refused to configure a job for the unreachable printer and \
said so, so nothing was sent"
  fi
else
  pass offline "no job path was offered for a printer the app would not keep, so \
nothing was sent"
fi
assert_no_text offline "$JOB_COMPLETED_AR" "a closed printer can never produce a completed job"
echo "PASS offline"
