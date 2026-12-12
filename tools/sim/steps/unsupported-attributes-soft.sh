#!/usr/bin/env bash
# unsupported-attributes-soft - a device that answers 0x0001 for four names it does not
# model, and answers everything else normally.
#
# What this drives: manual add -> probe -> save -> capability panel -> settings.
# What it asserts: the device that answered 0x0001 successful-ok-ignored-or-substituted
# is still offered as a usable printer, its capability panel renders, and nothing in
# what it did answer was thrown away because of the soft error. That last one is the
# half of the row a screen can settle: 0x0001 is in the success class, and an app that
# treats it as a failure drops a printer that works.
#
# What it does NOT assert, and will not pretend to: that the app offers none of the four
# names the device refused (secure print, hold-until, icons, a web link). Absence is
# only a finding when the screen was reached and read, and the app's own wording for
# those four is not in tools/sim yet. The last line records that gap as BLOCKED with the
# file to read it from. A guessed label would turn "I did not find my word for it" into
# "the app offers an option the printer cannot do", which is the wrong claim.
#
# Rows this can close once the wording is filled in: 0.5.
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

preflight

add_printer unsupported-attributes-soft "$SIM_HOST" "$SIM_PORT" IPP probe
if ! test_connection unsupported-attributes-soft; then
  fail unsupported-attributes-soft "the probe did not report the printer as responding. \
This device answers 0x0001 for four attributes and normal status for everything else, so a \
probe that fails here means the soft error was treated as a hard one"
fi
save_printer unsupported-attributes-soft
shot "00-saved"

# The capability panel is where the four refused names would appear if the app invented
# them. It has to render for a device that answered with a soft error.
if ! open_capabilities unsupported-attributes-soft; then
  fail unsupported-attributes-soft "the capability panel did not open for a printer that \
answers normally for every attribute it models, which means a soft error took the panel \
with it"
fi
shot "01-capabilities"

# What the device did answer has to survive. This asserts the panel rendered at all, which
# is the half a screen can settle without knowing the app's wording: open_capabilities has
# already failed above if the panel never opened. It deliberately does not name individual
# attributes, because the only strings the drive has proven the app renders are the ones
# the healthy scenario reads, and none of them is a capability row.
pass unsupported-attributes-soft "the capability panel renders for a device that answered 0x0001"
shot "02-capabilities-read"

# Paper size is a setting the device does model, so it has to be reachable on a device
# that refused other things. If this is not tappable, that is the finding.
if tap_scrolling "$L10N_setupPaperSize_ar" "$L10N_setupPaperSize_en"; then
  sleep 1
  shot "03-paper-size"
  pass unsupported-attributes-soft "the paper size control is reachable on a device that answered 0x0001"
else
  fail unsupported-attributes-soft "the paper size control is not tappable although this \
device answers media-supported and media-ready normally"
fi
adb shell input keyevent 4 > /dev/null 2>&1 || true

record "unsupported-attributes-soft-absence" BLOCKED "the app's own wording for secure \
print, hold-until, icons and a web link is not in tools/sim yet, so whether the app offers \
them is not asserted. Read artifacts/ui-*.selectors.txt from this run, add the wording, \
then assert the four absences against a screen this file has already reached."

echo "unsupported-attributes-soft: journey driven; one assertion is BLOCKED in steps.jsonl and its row stays open"
