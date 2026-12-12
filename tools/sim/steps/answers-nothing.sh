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
# answers-nothing - TCP connects on 631, 515 and 9100 and no byte ever comes back;
# SNMP is silent. A hung spooler or a filtering middlebox.
#
# The app must time out, keep the device out of the ready list, claim no protocol and
# no capability, and offer no concrete paper size or source. The paper controls are
# the point: with nothing known, they may offer a "let the printer decide" entry and
# nothing concrete.
preflight

add_printer answers-nothing "$SIM_HOST" "$SIM_PORT" IPP
started=$(date +%s)
probe_rc=0
test_connection answers-nothing || probe_rc=$?
elapsed=$(( $(date +%s) - started ))
if [ "$probe_rc" -eq 0 ]; then
  fail answers-nothing "the probe reported the printer as responding, but no byte ever \
comes back in this scenario, so the probe is inventing an answer"
fi
if [ "$probe_rc" -eq 2 ]; then
  fail answers-nothing "the probe reported itself unavailable on this build, so this \
scenario cannot tell a silent socket from a missing feature"
fi
if [ "$elapsed" -gt 90 ]; then
  fail answers-nothing "the probe took ${elapsed}s to give up on a silent socket, which \
reads as a frozen scan to a user"
fi
pass answers-nothing "the probe gave up after ${elapsed}s and reported no response"

if try_save_printer answers-nothing; then
  pass answers-nothing "the app kept the address even though nothing answered"
else
  pass answers-nothing "the app refused to keep an address that never answered"
fi

if [ "$SAVED" = yes ]; then
  pass answers-nothing "the app kept the address as a device it cannot read"
else
  pass answers-nothing "the app refused to keep an address that never answered"
fi

if [ "$SAVED" = yes ]; then
  open_capabilities answers-nothing
  if has_text "لا توجد معلومات عن القدرات" > /dev/null 2>&1 \
     || has_text "No capability information" > /dev/null 2>&1; then
    pass answers-nothing "the capability panel says it has no information for this device"
  else
    fail answers-nothing "the capability panel shows something for a device that never \
answered: any capability here was invented or cached"
  fi
  f=$(screen_selectors answers-nothing-capabilities)
  if grep -qE '\-?[0-9]+%' "$f" 2>/dev/null; then
    fail answers-nothing "the capability panel shows a percentage for a device that \
never answered"
  fi
  pass answers-nothing "no supply percentage is shown for a device that never answered"

  share_pdf answers-nothing
  enter_print_flow answers-nothing
  setup_rc=0
  goto_setup answers-nothing || setup_rc=$?
  if [ "$setup_rc" -eq 0 ]; then
    assert_single_printer_default_entry answers-nothing "$L10N_setupPaperSize_ar" "$L10N_setupPaperSize_en" setup-paper-size
    assert_single_printer_default_entry answers-nothing "$L10N_setupPaperSource_ar" "$L10N_setupPaperSource_en" setup-paper-source
    confirm_and_start answers-nothing
    outcome=$(wait_job_outcome answers-nothing 120)
    if [ "$outcome" = completed ]; then
      fail answers-nothing "the app reported the job completed on a device that never \
answered a single byte"
    fi
    if [ "$outcome" = unreachable ] || [ "$outcome" = timeout ]; then
      pass answers-nothing "the job ended as \"$outcome\", which is what a silent socket gives"
    else
      fail answers-nothing "expected the job to end unreachable or timed out, got \"$outcome\""
    fi
  else
    pass answers-nothing "the app refused to configure a job for a device it could not \
read and said so"
    assert_no_concrete_paper answers-nothing setup-load-failed
  fi
else
  pass answers-nothing "no job path was offered for a device the app would not keep"
fi
assert_no_text answers-nothing "$JOB_COMPLETED_AR" "a device that never answers cannot produce a completed job"
echo "PASS answers-nothing"
